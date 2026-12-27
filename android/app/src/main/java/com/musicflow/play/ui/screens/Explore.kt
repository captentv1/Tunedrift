package com.musicflow.play.ui.screens

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.online.Deezer
import com.musicflow.play.online.Online
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar

/** 30-second previews of songs found online (the main player pauses meanwhile). */
object Preview {
    val playing = MutableStateFlow("")
    private var mp: MediaPlayer? = null

    fun toggle(url: String) { if (playing.value == url) stop() else start(url) }

    private fun start(url: String) {
        stop()
        if (url.isBlank()) return
        Td.player.pause()
        playing.value = url
        try {
            mp = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(url)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); true }
                prepareAsync()
            }
        } catch (e: Exception) { stop() }
    }

    fun stop() {
        try { mp?.release() } catch (e: Exception) { }
        mp = null
        playing.value = ""
    }
}

/**
 * Plays a song that is not on the phone, in full, from YouTube (GitHub version only). The player shows it at once,
 * with its title and cover, while its sound is looked for.
 */
object Stream {
    fun play(title: String, artist: String, album: String, durationSec: Int, cover: String, url: String = "") =
        Td.player.play(listOf(com.musicflow.play.online.RemoteTrack(title, artist, album, durationSec, cover, url = url).asSong()))
}

/** What was already fetched from Deezer, so going back and forth does not ask again. */
internal object WebCache {
    private val map = HashMap<String, Any>()
    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> get(key: String, load: suspend () -> T): T = (map[key] as? T) ?: load().also { map[key] = it }
}

/** Followed artists, kept in the settings. */
object Follow {
    data class A(val id: Long, val name: String, val picture: String)
    fun parse(set: Set<String>): List<A> = set.mapNotNull { l -> l.split('\t').takeIf { it.size >= 2 }?.let { A(it[0].toLongOrNull() ?: return@mapNotNull null, it[1], it.getOrElse(2) { "" }) } }.sortedBy { it.name.lowercase() }
    fun isOn(id: Long) = parse(Td.prefs.followed.value).any { it.id == id }
    fun toggle(a: Deezer.Artist) {
        val set = Td.prefs.followed.value
        Td.prefs.followed.value = if (isOn(a.id)) set.filterNot { it.startsWith("${a.id}\t") }.toSet() else set + "${a.id}\t${a.name}\t${a.picture}"
    }
}

/**
 * The library by the start of its titles: finding whether a song found online is on the phone looks at a handful
 * of songs, not the whole library (that froze the Explore screen with a big library).
 */
private object LibIndex {
    private var songs: List<Song>? = null
    private var map: Map<String, List<Song>> = emptyMap()
    private val noise = Regex("[^\\p{L}\\p{N}]+")
    fun key(title: String) = com.musicflow.play.data.Library.fold(com.musicflow.play.media.LyricsStore.cleanTitle(title)).replace(noise, "").take(6)
    @Synchronized fun of(lib: List<Song>): Map<String, List<Song>> {
        if (songs !== lib) { map = lib.groupBy { key(it.title) }; songs = lib }
        return map
    }
}

/** The song of the phone that is this song found online, if any. */
internal fun inLibrary(lib: List<Song>, t: Deezer.Track): Song? =
    LibIndex.of(lib)[LibIndex.key(t.title)]?.firstOrNull { Deezer.same(t, it.title, it.artist, (it.durationMs / 1000).toInt()) }

/** The library's songs that are not online songs: what to discover. */
internal fun notOwned(lib: List<Song>, tracks: List<Deezer.Track>) = tracks.filter { inLibrary(lib, it) == null }

@Composable
fun ExploreScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val followedSet by Td.prefs.followed.state.collectAsStateWithLifecycle()
    val followed = remember(followedSet) { Follow.parse(followedSet) }
    var genres by remember { mutableStateOf<List<Deezer.Genre>>(emptyList()) }
    var genre by remember { mutableStateOf(0L) }
    var chart by remember { mutableStateOf<Triple<List<Deezer.Track>, List<Deezer.Artist>, List<Deezer.Album>>?>(null) }
    var error by remember { mutableStateOf("") }
    var fresh by remember { mutableStateOf<List<Deezer.Album>>(emptyList()) }
    var discover by remember { mutableStateOf<List<Deezer.Track>>(emptyList()) }
    var lists by remember { mutableStateOf<List<Deezer.WebList>>(emptyList()) }
    LaunchedEffect(genre) { lists = try { WebCache.get("lists:$genre") { Deezer.chartPlaylists(genre) } } catch (e: Exception) { emptyList() } }
    LaunchedEffect(Unit) { genres = try { WebCache.get("genres") { Deezer.genres() } } catch (e: Exception) { emptyList() } }
    // Mixes: ready-made mixes for each genre (Deezer), and a mix of each artist you follow or play the most
    // (Spotify's own mix when the account is connected, otherwise Deezer's).
    var mixesOn by remember { mutableStateOf(false) }
    var mixes by remember { mutableStateOf<List<Pair<String, List<Deezer.Mix>>>>(emptyList()) }
    LaunchedEffect(Unit) { if (Online.supported) mixes = try { WebCache.get("mixes") { Deezer.mixes() } } catch (e: Exception) { emptyList() } }
    LaunchedEffect(genre) {
        chart = null; error = ""
        chart = try { WebCache.get("chart:$genre") { Deezer.chart(genre) } } catch (e: Exception) { error = e.message ?: "No connection."; null }
        // The first songs are looked for at once: a tap on them plays without waiting.
        chart?.first?.let { l -> Online.prefetch(l.filter { inLibrary(lib.songs, it) == null }.map { Triple(it.title, it.artist, it.durationSec) }) }
    }
    // New releases of the followed artists (this year and last year).
    LaunchedEffect(followedSet) {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        fresh = try {
            coroutineScope {
                followed.take(12).map { f -> async { try { WebCache.get("albums:${f.id}") { Deezer.albums(f.id) }.map { it.copy(artist = f.name) } } catch (e: Exception) { emptyList() } } }
                    .awaitAll().flatten().filter { (it.year.toIntOrNull() ?: 0) >= year - 1 }.sortedByDescending { it.year }.take(16)
            }
        } catch (e: Exception) { emptyList() }
    }
    // Discover: popular songs of artists close to the ones you follow or play the most, that are not on the phone.
    LaunchedEffect(followedSet, lib.songs.size) {
        if (lib.songs.isEmpty() && followed.isEmpty()) return@LaunchedEffect
        discover = try {
            coroutineScope {
                val seeds = followed.take(3).map { it.id }.ifEmpty {
                    lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } }.take(3).mapNotNull { a -> WebCache.get("byname:${a.name}") { listOfNotNull(Deezer.artistByName(a.name)) }.firstOrNull()?.id }
                }
                val near = seeds.map { id -> async { try { WebCache.get("related:$id") { Deezer.related(id) }.take(4) } catch (e: Exception) { emptyList() } } }.awaitAll().flatten().distinctBy { it.id }.take(8)
                val tracks = near.map { a -> async { try { WebCache.get("top:${a.id}") { Deezer.topTracks(a.id, 3) } } catch (e: Exception) { emptyList() } } }.awaitAll().flatten()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { notOwned(lib.songs, tracks) }.distinctBy { it.id }.shuffled().take(15)
            }
        } catch (e: Exception) { emptyList() }
    }
    // Search inside the category shown (all music or a genre): its artists, albums, playlists and songs, then the
    // songs found online for the same words.
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Deezer.Track>>(emptyList()) }
    LaunchedEffect(q) {
        found = emptyList()
        if (q.trim().length < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        found = try { Deezer.searchTracks(q.trim(), "").take(15) } catch (e: Exception) { emptyList() }
    }
    fun hit(vararg texts: String): Boolean {
        val w = com.musicflow.play.data.Library.fold(q.trim())
        return w.isEmpty() || texts.any { com.musicflow.play.data.Library.fold(it).contains(w) }
    }
    val genreName = genres.firstOrNull { it.id == genre }?.name ?: "all music"
    // Your mixes: one per artist you follow or play the most.
    val mine = remember(followedSet, lib.songs.size) {
        (followed.map { it.name to it.picture } +
            lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } }.take(8).map { it.name to "" })
            .distinctBy { it.first.lowercase() }.take(10)
    }
    val spotify = remember { com.musicflow.play.online.SpotifyAccount.connected() }
    fun openMix(x: Deezer.Mix) = com.musicflow.play.ui.startMix(m, "Opening “${x.title}”…", "This mix could not be opened.") {
        com.musicflow.play.online.Importer.mix(x.id, x.title, x.cover)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item { Head("Explore", "Popular now", "Songs, artists and albums everyone listens to, new releases of the artists you follow, and what to discover") }
        if (genres.isNotEmpty()) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 6.dp)) {
                if (Online.supported) item { Chip("Mixes", mixesOn, { mixesOn = !mixesOn }, icon = Ic.wave) }
                item { Chip("All", genre == 0L && !mixesOn, { genre = 0L; mixesOn = false }, icon = Ic.chart) }
                items(genres.distinctBy { it.id }, key = { it.id }) { g -> Chip(g.name, genre == g.id && !mixesOn, { genre = g.id; mixesOn = false }) }
            }
        }
        item {
            com.musicflow.play.ui.Field(q, { q = it }, "Search in $genreName", icon = Ic.search)
            Spacer(Modifier.height(6.dp))
        }
        if (mixesOn) {
            // Decades: the 30s to the 2020s, each with its styles (Hits, Hip-hop, Funk, Raï…).
            if (q.isBlank()) {
                item { Section("Decades") }
                item { DecadesRow(m) }
            }
            if (mine.isNotEmpty()) {
                item { Section("Made for you") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(mine, key = { "my:" + it.first }) { (name, pic) ->
                            Card("$name Mix", if (spotify) "Spotify mix" else "Mix", if (pic.isEmpty()) lib.artists.firstOrNull { it.name == name }?.songs?.firstOrNull() else null,
                                { com.musicflow.play.ui.startRadio(m, "", name, true) }, null, icon = Ic.wave, width = 140.dp, url = pic)
                        }
                    }
                }
            }
            val shown = mixes.filter { (g, list) -> q.isBlank() || g.contains(q.trim(), true) || list.any { it.title.contains(q.trim(), true) } }
            for ((n, pair) in shown.withIndex()) {
                val (g, list) = pair
                item(key = "mixg:$n") { Section(g) }
                item(key = "mixr:$n") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(list, key = { "mx:" + it.id }) { x -> Card(x.title, "Mix · $g", null, { openMix(x) }, null, icon = Ic.wave, width = 140.dp, url = x.cover) }
                    }
                }
            }
            if (shown.isEmpty() && mine.isEmpty()) item { Txt(if (mixes.isEmpty()) "Loading…" else "No mix for “${q.trim()}”.", Type.body, look.muted, Modifier.padding(vertical = 20.dp)) }
        } else {
        // A few mixes on the main page: the ones of the genre chosen, or yours and some of every genre.
        if (q.isBlank() && Online.supported && mixes.isNotEmpty()) {
            val some = if (genre != 0L) mixes.filter { (g, _) -> g.equals(genreName, true) || g.contains(genreName, true) || genreName.contains(g, true) }.flatMap { it.second }
                else mixes.map { it.second.first() }.take(10)
            if (some.isNotEmpty()) {
                item { Section("Mixes", more = { mixesOn = true }) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(some.distinctBy { it.id }, key = { "ms:" + it.id }) { x -> Card(x.title, "Mix · ${x.genre}", null, { openMix(x) }, null, icon = Ic.wave, width = 130.dp, url = x.cover) }
                    }
                }
            }
        }
        if (q.isBlank() && followed.isNotEmpty()) {
            item { Section("Artists you follow") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(followed.distinctBy { it.id }, key = { it.id }) { a -> Card(a.name, "Followed", null, { m.go(Route.WebArtist(a.id, a.name)) }, null, round = true, icon = Ic.person, width = 110.dp, url = a.picture) }
                }
            }
            // Their new releases, even with the app closed (looked for twice a day).
            item {
                val alerts by Td.prefs.releaseAlerts.state.collectAsStateWithLifecycle()
                val auto by Td.prefs.releaseDownload.state.collectAsStateWithLifecycle()
                com.musicflow.play.ui.ToggleRow("Tell me about their new releases", "A notification for each new song or album; its songs go in the “New releases” playlist.", alerts, Ic.bolt) { Td.prefs.releaseAlerts.value = it }
                if (Online.supported) com.musicflow.play.ui.ToggleRow("Download them by itself", "The new songs download the next time you open Tunedrift.", auto, Ic.download) { Td.prefs.releaseDownload.value = it }
            }
        }
        if (q.isBlank() && fresh.isNotEmpty()) {
            item { Section("New from the artists you follow") }
            item { AlbumShelf(m, fresh) }
        }
        if (q.isBlank() && discover.isNotEmpty()) {
            item { Section("Discover") }
            items(discover, key = { "d:" + it.id }) { t -> WebTrackRow(m, t, lib.songs, list = discover) }
        }
        val c = chart
        when {
            error.isNotEmpty() && c == null -> item { Empty(Ic.wave, "Explore needs the internet. $error") { Btn("Try again", { val g = genre; genre = -1; genre = g }, icon = Ic.refresh) } }
            c == null -> item { Txt("Loading…", Type.body, look.muted, Modifier.padding(vertical = 20.dp)) }
            else -> {
                val artists = c.second.filter { hit(it.name) }
                val albums = c.third.filter { hit(it.title, it.artist) }
                val shownLists = lists.filter { hit(it.title, it.by) }
                if (artists.isNotEmpty()) {
                    item { Section("Popular artists") }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(artists.distinctBy { it.id }, key = { it.id }) { a -> Card(a.name, "Artist", null, { m.go(Route.WebArtist(a.id, a.name)) }, null, round = true, icon = Ic.person, width = 120.dp, url = a.picture) }
                        }
                    }
                }
                if (albums.isNotEmpty()) {
                    item { Section("Popular albums") }
                    item { AlbumShelf(m, albums) }
                }
                if (shownLists.isNotEmpty()) {
                    item { Section("Popular playlists") }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(shownLists.distinctBy { it.id }, key = { "pl:" + it.id }) { l ->
                                Card(l.title, listOf(l.by, if (l.count > 0) "${l.count} songs" else "").filter { it.isNotBlank() }.joinToString(" · "), null,
                                    { m.go(Route.WebPlaylist(l.id, l.title)) }, null, icon = Ic.list, width = 140.dp, url = l.cover)
                            }
                        }
                    }
                }
                val songs = c.first.distinctBy { it.id }.filter { hit(it.title, it.artist, it.album) }
                if (songs.isNotEmpty()) {
                    item { Section("Popular songs") }
                    items(songs, key = { "c:" + it.id }) { t -> WebTrackRow(m, t, lib.songs, rank = songs.indexOf(t) + 1, list = songs) }
                }
                if (q.isNotBlank()) {
                    val more = found.filter { f -> songs.none { it.id == f.id } }.distinctBy { it.id }
                    if (more.isNotEmpty()) {
                        item { Section("Found online") }
                        items(more, key = { "f:" + it.id }) { t -> WebTrackRow(m, t, lib.songs, list = more) }
                    } else if (songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && shownLists.isEmpty()) item { Empty(Ic.search, "Nothing for “${q.trim()}” here.") }
                }
            }
        }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
private fun AlbumShelf(m: AppModel, albums: List<Deezer.Album>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(albums.distinctBy { it.id }, key = { it.id }) { a ->
            Card(a.title, listOf(a.artist, a.year).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { typeName(a.type) }, null, { m.go(Route.WebAlbum(a.id)) }, null, width = 140.dp, url = a.cover)
        }
    }
}

internal fun typeName(t: String) = when (t) { "single" -> "Single"; "ep" -> "EP"; "compile" -> "Compilation"; else -> "Album" }

/**
 * A song found online. On the phone already: tap plays it. Otherwise tap plays a 30-second preview, and the GitHub
 * version can download it.
 */
@Composable
fun WebTrackRow(m: AppModel, t: Deezer.Track, lib: List<Song>, rank: Int = 0, list: List<Deezer.Track> = emptyList()) {
    val look = LocalTd.current
    val owned = remember(t.id, lib.size) { inLibrary(lib, t) }
    val previewing by Preview.playing.collectAsStateWithLifecycle()
    val on = previewing.isNotEmpty() && previewing == t.preview
    val dl by Online.queue.collectAsStateWithLifecycle()
    val item = dl.lastOrNull { it.song.title == t.title && it.song.artist == t.artist }
    val scope = rememberCoroutineScope()
    val address = remember(t.id, owned) { owned?.uri ?: com.musicflow.play.online.RemoteTrack.of(t.toOnline()).uri }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).press({
            when {
                // The songs after this one go in the queue, as in the library: the ones on the phone play from the
                // phone, the others from the internet (each one is looked for before its turn).
                (owned != null || Online.supported) && list.size > 1 -> { Preview.stop(); playWebList(m, list, t, lib) }
                owned != null -> { Preview.stop(); Td.player.play(listOf(owned)) }
                // The whole song, streamed (GitHub version); the Play version plays the 30-second preview.
                Online.supported -> { Preview.stop(); Stream.play(t.title, t.artist, t.album, t.durationSec, t.cover) }
                t.preview.isNotEmpty() -> Preview.toggle(t.preview)
                else -> m.say("No preview for this song.")
            }
        }, onLong = { menuOf(m, t, owned) }).padding(vertical = 6.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (rank > 0) Txt("$rank", Type.t2, look.muted, Modifier.padding(end = 2.dp))
        Art(owned, 48.dp, url = if (owned == null) t.thumb else "")
        Column(Modifier.weight(1f)) {
            com.musicflow.play.ui.NowTitle(address, t.title)
            Txt(listOf(if (owned != null) "On your phone" else "", t.artist, t.album, if (t.durationSec > 0) fmtTime(t.durationSec * 1000L) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.t2, if (owned != null) look.accent else look.muted)
        }
        when {
            owned != null -> Ico(Ic.play, look.accent)
            on -> Ico(Ic.pause, look.accent)
            Online.supported && item == null -> IconBtn(Ic.download, {
                scope.launch {
                    m.say("Looking for “${t.title}”…")
                    val o = Online.find(t.title, t.artist, t.durationSec)
                    if (o == null) m.say("Not found to download.")
                    else { Online.download(listOf(o.copy(title = t.title, artist = t.artist, album = t.album.ifEmpty { o.album }, cover = t.cover.ifEmpty { o.cover }))); m.say("Downloading “${t.title}”") }
                }
            }, size = 38.dp)
            item != null && item.state == "done" -> Ico(Ic.check, look.accent)
            item != null && item.state !in listOf("error", "stopped") -> Txt(if (item.state == "working") "${item.pct}%" else "Waiting", Type.t2, look.accent)
            t.preview.isNotEmpty() -> Ico(Ic.play, look.muted)
        }
        // The song menu (⋮): playlist, queue, lyrics, favorite… as for the songs of the phone.
        IconBtn(Ic.more, { menuOf(m, t, owned) }, size = 38.dp)
    }
}

/** The song menu: the song of the phone, or the song that plays from the internet. */
private fun menuOf(m: AppModel, t: Deezer.Track, owned: Song?) =
    m.menu(owned ?: com.musicflow.play.online.RemoteTrack(t.title, t.artist, t.album, t.durationSec, t.cover, t.toOnline().id).asSong())

/**
 * Plays [list] from [t] on: the songs on the phone from the phone, the others from the internet (GitHub version; the
 * Play version keeps only the ones on the phone). The next songs are looked for before their turn (PlaybackService).
 */
internal fun playWebList(m: AppModel, list: List<Deezer.Track>, t: Deezer.Track, lib: List<Song>) {
    val songs = list.distinctBy { it.id }.mapNotNull { x ->
        (inLibrary(lib, x) ?: if (Online.supported) com.musicflow.play.online.RemoteTrack.of(x.toOnline()).asSong() else null)?.let { x.id to it }
    }
    if (songs.isEmpty()) return
    val at = songs.indexOfFirst { it.first == t.id }.coerceAtLeast(0)
    Td.player.play(songs.map { it.second }, at)
}

/**
 * Plays every album of an artist found online (newest first, each in its order), in the queue: the songs on the phone
 * from the phone, the others from the internet. Singles only when the artist has no album.
 */
internal fun playArtistAlbums(m: AppModel, name: String, albums: List<Deezer.Album>, lib: List<Song>) {
    val chosen = albums.distinctBy { it.id }.filter { it.type == "album" || it.type == "ep" }.ifEmpty { albums.distinctBy { it.id } }.take(20)
    if (chosen.isEmpty()) { m.say("No album of $name found online."); return }
    m.say("Loading the albums of $name…")
    m.scope.launch {
        val tracks = coroutineScope {
            chosen.map { al -> async { try { WebCache.get("album:${al.id}") { Deezer.album(al.id) }.tracks } catch (e: Exception) { emptyList() } } }.awaitAll().flatten()
        }
        if (tracks.isEmpty()) { m.say("The albums of $name could not be loaded."); return@launch }
        Preview.stop()
        playWebList(m, tracks, tracks.first(), lib)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WebArtistScreen(m: AppModel, r: Route.WebArtist) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val followedSet by Td.prefs.followed.state.collectAsStateWithLifecycle()
    var artist by remember { mutableStateOf<Deezer.Artist?>(null) }
    var top by remember { mutableStateOf<List<Deezer.Track>>(emptyList()) }
    var albums by remember { mutableStateOf<List<Deezer.Album>>(emptyList()) }
    var related by remember { mutableStateOf<List<Deezer.Artist>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(r.id) {
        try {
            artist = WebCache.get("artist:${r.id}") { Deezer.artist(r.id) }
            top = try { WebCache.get("top10:${r.id}") { Deezer.topTracks(r.id, 10) } } catch (e: Exception) { emptyList() }
            Online.prefetch(top.filter { inLibrary(lib.songs, it) == null }.map { Triple(it.title, it.artist, it.durationSec) })
            albums = try { WebCache.get("albums:${r.id}") { Deezer.albums(r.id) } } catch (e: Exception) { emptyList() }
            related = try { WebCache.get("related:${r.id}") { Deezer.related(r.id) } } catch (e: Exception) { emptyList() }
        } catch (e: Exception) { error = e.message ?: "No connection." }
    }
    val a = artist
    val mine = remember(lib, a?.name) { a?.name?.let { n -> lib.artists.firstOrNull { com.musicflow.play.data.Library.fold(it.name) == com.musicflow.play.data.Library.fold(n) } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Art(null, 132.dp, shape = CircleShape, icon = Ic.person, url = a?.picture.orEmpty())
                Head("Artist", a?.name ?: r.name.ifEmpty { "…" }, a?.let { listOfNotNull(if (it.fans > 0) "${"%,d".format(it.fans)} fans" else null, if (it.albums > 0) "${it.albums} albums" else null).joinToString(" · ") }, Modifier.weight(1f))
            }
        }
        if (a != null) item {
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val on = remember(followedSet) { Follow.isOn(a.id) }
                // Their albums, one after the other, in the queue.
                if (albums.isNotEmpty() && (Online.supported || mine != null)) Btn("Play the albums", { playArtistAlbums(m, a.name, albums, lib.songs) }, icon = Ic.album, kind = BtnKind.Primary)
                Btn(if (on) "Following" else "Follow", { Follow.toggle(a); m.say(if (on) "You no longer follow ${a.name}" else "You follow ${a.name}: their new releases show in Explore") },
                    icon = if (on) Ic.check else Ic.plus, kind = if (on) BtnKind.Normal else BtnKind.Primary)
                if (mine != null) Btn("On your phone · ${mine.songs.size}", { m.go(Route.Artist(mine.key)) }, icon = Ic.library)
            }
        }
        if (error.isNotEmpty()) item { Empty(Ic.wave, "Could not load this artist. $error") }
        if (top.isNotEmpty()) {
            item { Section("Popular songs") }
            items(top.distinctBy { it.id }, key = { "t:" + it.id }) { t -> WebTrackRow(m, t, lib.songs, rank = top.indexOf(t) + 1, list = top) }
        }
        if (albums.isNotEmpty()) {
            item { Section("Albums and singles") }
            item { AlbumShelf(m, albums.map { it.copy(artist = "") }) }
        }
        // All their songs, album by album: choose one, or download all the missing ones.
        if (a != null) item(key = "all-songs") { ArtistOnline(m, a.name, a.id, showTop = false) }
        if (related.isNotEmpty()) {
            item { Section("Similar artists") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(related.distinctBy { it.id }, key = { it.id }) { x -> Card(x.name, "Artist", null, { m.go(Route.WebArtist(x.id, x.name)) }, null, round = true, icon = Ic.person, width = 110.dp, url = x.picture) }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
fun WebAlbumScreen(m: AppModel, r: Route.WebAlbum) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    var album by remember { mutableStateOf<Deezer.Album?>(null) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(r.id) { try { album = WebCache.get("album:${r.id}") { Deezer.album(r.id) } } catch (e: Exception) { error = e.message ?: "No connection." } }
    val a = album
    LaunchedEffect(a) { a?.let { x -> Online.prefetch(x.tracks.take(2).filter { inLibrary(lib.songs, it) == null }.map { Triple(it.title, it.artist, it.durationSec) }) } }
    val owned = remember(a, lib.songs.size) { a?.tracks?.mapNotNull { inLibrary(lib.songs, it) }.orEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Art(null, 132.dp, shape = RoundedCornerShape(look.radius), icon = Ic.album, url = a?.cover.orEmpty())
                Head(a?.let { typeName(it.type) } ?: "Album", a?.title ?: "…",
                    a?.let { listOf(it.artist, it.year, it.genre, "${it.tracks.size} songs").filter { s -> s.isNotBlank() }.joinToString(" · ") }, Modifier.weight(1f))
            }
        }
        if (a != null) item {
            Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (owned.isNotEmpty()) Btn("Play the ${owned.size} on your phone", { Preview.stop(); Td.player.play(owned) }, icon = Ic.play, kind = BtnKind.Primary)
                if (Online.supported && owned.size < a.tracks.size) Btn("Download the album", {
                    scope.launch {
                        m.say("Looking for the songs of “${a.title}”…")
                        val missing = a.tracks.filter { inLibrary(lib.songs, it) == null }
                        val found = missing.mapNotNull { t -> Online.find(t.title, t.artist, t.durationSec)?.copy(title = t.title, artist = t.artist, album = a.title, cover = a.cover) }
                        Online.download(found)
                        m.say("Downloading ${found.size} of ${missing.size} songs")
                    }
                }, icon = Ic.download)
            }
        }
        if (error.isNotEmpty()) item { Empty(Ic.wave, "Could not load this album. $error") }
        a?.let { al -> items(al.tracks.distinctBy { it.id }, key = { "t:" + it.id }) { t -> WebTrackRow(m, t, lib.songs, rank = t.trackNo, list = al.tracks) } }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

/** A popular playlist found online: every song with its cover, played from the internet, added to the library or downloaded. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WebPlaylistScreen(m: AppModel, r: Route.WebPlaylist) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    var p by remember { mutableStateOf<com.musicflow.play.online.ImportPreview?>(null) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(r.id) {
        try { p = WebCache.get("playlist:${r.id}") { com.musicflow.play.online.Importer.preview("https://www.deezer.com/playlist/${r.id}") } }
        catch (e: Exception) { error = e.message ?: "No connection." }
    }
    val pl = p
    // The first songs are made ready: "Play" starts at once.
    LaunchedEffect(pl) { pl?.let { x -> Online.prefetch(x.tracks.take(2).map { Triple(it.title, it.artist, it.durationSec) }) } }
    val songs = remember(pl) { pl?.tracks?.map { com.musicflow.play.online.RemoteTrack.of(it).asSong() }.orEmpty() }
    fun add(download: Boolean) {
        val x = pl ?: return
        scope.launch {
            try {
                val (id, _) = com.musicflow.play.online.Importer.start(x, x.name, download)
                m.say(if (download) "“${x.name}” added, downloading" else "“${x.name}” added to your playlists")
                m.go(Route.Playlist(id))
            } catch (e: Exception) { m.say(e.message ?: "It could not be added.") }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Art(null, 132.dp, shape = RoundedCornerShape(look.radius), icon = Ic.list, url = pl?.cover.orEmpty())
                Head("Popular playlist", pl?.name ?: r.title.ifEmpty { "…" }, pl?.let { "${it.tracks.size} songs" }, Modifier.weight(1f))
            }
        }
        if (pl != null) item {
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Online.supported) {
                    Btn("Play", { Preview.stop(); Td.player.play(songs) }, icon = Ic.play, kind = BtnKind.Primary)
                    Btn("Add to my library", { add(false) }, icon = Ic.plus)
                    Btn("Download all", { add(true) }, icon = Ic.download)
                } else Btn("Add to my library", { add(false) }, icon = Ic.plus, kind = BtnKind.Primary)
            }
        }
        if (error.isNotEmpty()) item { Empty(Ic.wave, "Could not load this playlist. $error") }
        items(songs.indices.toList(), key = { "s:$it" }) { i ->
            val s = songs[i]
            com.musicflow.play.ui.SongRow(s, s.uri == ps.uri, ps.playing, { if (Online.supported) { Preview.stop(); Td.player.play(songs, i) } }, { m.menu(s) })
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}
