package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.online.Online
import com.musicflow.play.online.OnlineSong
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.press
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Kicker
import com.musicflow.play.ui.Prompt
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.SongRow
import com.musicflow.play.ui.Tile
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlaylistsScreen(m: AppModel) {
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Search in the playlists, by their name.
    var find by remember { mutableStateOf("") }
    val sortRaw by Td.prefs.playlistsSort.state.collectAsStateWithLifecycle()
    val flipRaw by Td.prefs.playlistsSortFlip.state.collectAsStateWithLifecycle()
    // The sorts of 3.6.3 (new, old, az, za) read as a sort and its direction.
    val (sortBy, sortFlip) = when (sortRaw) { "new" -> "added" to false; "old" -> "added" to true; "az" -> "name" to false; "za" -> "name" to true; else -> sortRaw to flipRaw }
    // Delete mode: a tap on a playlist asks to delete it (the songs stay on the phone).
    var deleting by remember { mutableStateOf(false) }
    val shownLists = remember(lists, find, sortBy, sortFlip) {
        val f = com.musicflow.play.data.Library.fold(find.trim())
        val found = if (f.isEmpty()) lists else lists.filter { com.musicflow.play.data.Library.fold(it.name).contains(f) }
        when (sortBy) {
            "added" -> found.sortedByDescending { it.row.createdAt }
            "name" -> found.sortedBy { com.musicflow.play.data.Library.fold(it.name) }
            else -> found
        }.let { if (sortFlip) it.asReversed() else it }
    }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = contentPadding(),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Head("Your music", "Playlists", plural(lists.size, "playlist"))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn("New playlist", {
                        m.prompt = Prompt("New playlist", "", "Create", "Name") { name -> scope.launch { val id = Td.repo.createPlaylist(name); m.go(Route.Playlist(id)) } }
                    }, icon = Ic.plus, kind = BtnKind.Primary, big = true)
                    Btn("Smart", { m.smartEdit = com.musicflow.play.ui.SmartEdit(null, "", com.musicflow.play.data.SmartRules()) }, icon = Ic.star)
                    if (!Td.isPlay) Btn("Import", { m.tab(Route.Import) }, icon = Ic.download)
                }
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Favorites", plural(lib.favorites.size + webFavs.size, "song"), Ic.heartFilled, { m.go(Route.Smart("favorites")) }, Modifier.weight(1f), song = lib.favorites.firstOrNull())
                    Tile("Most played", "Top songs", Ic.chart, { m.go(Route.Smart("top")) }, Modifier.weight(1f), song = lib.mostPlayed.firstOrNull())
                }
                // The automatic mixes (as in 1.x): only those with songs.
                val mixes = remember(lib) { com.musicflow.play.data.Library.MIXES.filter { it.kind != "top" && it.kind != "played" }.map { it to it.songs(lib) }.filter { it.second.isNotEmpty() } }
                if (mixes.isNotEmpty()) {
                    Section("Mixes")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(mixes, key = { it.first.kind }) { (mix, songs) ->
                            Card(mix.name, plural(songs.size, "song"), songs.firstOrNull(), { m.go(Route.Smart(mix.kind)) }, { Td.player.play(songs) },
                                icon = Ic.shuffle, width = 140.dp, mosaic = songs.distinctBy { it.albumKey }.take(4))
                        }
                    }
                }
                // The playlists of the Spotify and YouTube accounts (GitHub version: the Play version has no import).
                if (!Td.isPlay) AccountPlaylists(m, lists)
                Section("Your playlists")
                if (lists.size >= 4) Field(find, { find = it }, "Search in your playlists", Modifier.padding(bottom = 4.dp), icon = Ic.search)
                if (lists.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    item(key = "sort") { com.musicflow.play.ui.SortButton(PLAYLIST_SORTS, sortBy, sortFlip, { id, f -> Td.prefs.playlistsSort.value = id; Td.prefs.playlistsSortFlip.value = f }) }
                    item(key = "delete") { com.musicflow.play.ui.Chip(if (deleting) "Done" else "Delete…", deleting, { deleting = !deleting }) }
                }
                if (deleting) Txt("Tap a playlist to delete it. The songs stay on the phone.", Type.t2, LocalTd.current.muted, Modifier.padding(start = 4.dp, bottom = 4.dp))
                if (find.isNotBlank() && shownLists.isEmpty()) Txt("No playlist named “${find.trim()}”", Type.t2, LocalTd.current.muted, Modifier.padding(start = 4.dp))
            }
        }
        if (lists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Empty(Ic.list, "No playlist yet. Create one and add songs from their menu (⋮), or make a smart playlist that fills itself with rules.") }
        items(shownLists, key = { it.id }) { p ->
            // An imported playlist: the source's cover, every song counted, the ones not on the phone play online.
            val web = p.dynamic && Online.supported
            val all = if (web) p.entries.map { it.song } else p.songs
            Card(p.name, (if (p.isSmart) "Smart · " else "") + plural(all.size, "song") + if (web) " · synced" else "", p.songs.firstOrNull(), {
                if (deleting) m.confirm = com.musicflow.play.ui.Confirm("Delete “${p.name}”?", "The songs stay on the phone.", "Delete", true) { Td.repo.deletePlaylist(p.id) { u -> m.sayUndo("“${p.name}” deleted", u) } }
                else m.go(Route.Playlist(p.id))
            }, if (deleting) null else ({ Td.player.play(all) }),
                icon = if (p.isSmart) Ic.star else Ic.list, width = 400.dp, mosaic = p.songs.distinctBy { it.albumKey }.take(4),
                url = p.shownCover(web))
        }
    }
}

@Composable
fun SearchScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var debounced by remember { mutableStateOf("") }
    var online by remember { mutableStateOf<List<OnlineSong>?>(null) }
    var onlineBusy by remember { mutableStateOf(false) }
    var onlineError by remember { mutableStateOf("") }
    // Online: songs, music videos or podcasts.
    var kind by remember { mutableStateOf("songs") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(q) { delay(150); debounced = q; online = null; onlineError = "" }
    val songs = remember(lib, debounced) { lib.search(debounced).take(200) }
    // Artists online (Deezer): photo, popular songs, albums, follow.
    var webArtists by remember { mutableStateOf<List<com.musicflow.play.online.Deezer.Artist>>(emptyList()) }
    LaunchedEffect(debounced) {
        webArtists = emptyList()
        if (debounced.trim().length < 2) return@LaunchedEffect
        delay(450)
        webArtists = try { com.musicflow.play.online.Deezer.searchArtists(debounced.trim()).take(10) } catch (e: Exception) { emptyList() }
    }
    val artists = remember(lib, debounced) { if (debounced.isBlank()) emptyList() else lib.artists.filter { com.musicflow.play.data.Library.fold(it.name).contains(com.musicflow.play.data.Library.fold(debounced.trim())) }.take(12) }
    val allLists by Td.repo.playlists.collectAsStateWithLifecycle()
    val foundLists = remember(allLists, debounced) {
        val f = com.musicflow.play.data.Library.fold(debounced.trim())
        if (f.isEmpty()) emptyList() else allLists.filter { com.musicflow.play.data.Library.fold(it.name).contains(f) }.take(12)
    }
    // The last searches: kept a moment after typing stops (or at once with Enter), newest first, 20 at most.
    val historyText by Td.prefs.searchHistory.state.collectAsStateWithLifecycle()
    val history = remember(historyText) { historyText.lines().filter { it.isNotBlank() } }
    fun keep(text: String) {
        val t = text.trim()
        if (t.length < 2) return
        Td.prefs.searchHistory.value = (listOf(t) + history.filter { !it.equals(t, ignoreCase = true) }).take(20).joinToString("\n")
    }
    fun forget(text: String) { Td.prefs.searchHistory.value = history.filter { it != text }.joinToString("\n") }
    LaunchedEffect(debounced) { if (debounced.trim().length >= 2) { delay(2500); keep(debounced) } }
    val albums = remember(lib, debounced) { if (debounced.isBlank()) emptyList() else lib.albums.filter { com.musicflow.play.data.Library.fold(it.title + " " + it.artist).contains(com.musicflow.play.data.Library.fold(debounced.trim())) }.take(12) }
    var onlineJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun searchOnline(text: String = q) {
        if (!Online.supported || text.isBlank()) return
        keep(text)
        onlineJob?.cancel()
        onlineBusy = true; onlineError = ""
        onlineJob = scope.launch {
            try {
                val res = Online.search(text.trim(), kind = kind)
                online = res
                // The first results are made ready to play: a tap on them starts at once.
                Online.prefetchFound(res)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { onlineError = e.message ?: "The search did not work." }
            onlineBusy = false
        }
    }
    // Online results come by themselves a moment after typing stops (no need to press Enter any more).
    LaunchedEffect(debounced, kind) {
        if (!Online.supported || debounced.trim().length < 3) return@LaunchedEffect
        delay(450)
        searchOnline(debounced)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Head("Search", "Find a song", if (Online.supported) "In your music, or online with the search key" else "Songs, artists, albums")
            Field(q, { q = it }, if (Online.supported) "Search your music, or online with Enter" else "Songs, artists, albums", icon = Ic.search, onDone = { searchOnline() })
            Spacer(Modifier.height(14.dp))
        }
        if (debounced.isBlank()) {
            if (history.isEmpty()) item { Empty(Ic.search, "Type a title, an artist, an album or a playlist. Accents don't matter.") }
            else {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Section("Recent searches", Modifier.weight(1f))
                        Btn("Clear all", { m.confirm = com.musicflow.play.ui.Confirm("Clear the search history?", "Your recent searches are removed from the phone.", "Clear", true) { Td.prefs.searchHistory.value = "" } }, kind = BtnKind.Ghost)
                    }
                }
                items(history, key = { "h:$it" }) { h ->
                    Row(Modifier.fillMaxWidth().press({ q = h }).padding(vertical = 4.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        com.musicflow.play.ui.Ico(Ic.search, look.muted, 18.dp)
                        Txt(h, Type.body, look.ink, Modifier.weight(1f))
                        IconBtn(Ic.close, { forget(h) }, size = 36.dp, plain = true, tint = look.muted)
                    }
                }
            }
            return@LazyColumn
        }
        if (foundLists.isNotEmpty()) {
            item { Section("Playlists") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(foundLists, key = { "p:" + it.id }) { p ->
                        val web = p.dynamic && Online.supported
                        val all = if (web) p.entries.map { it.song } else p.songs
                        Card(p.name, plural(all.size, "song"), p.songs.firstOrNull(), { keep(debounced); m.go(Route.Playlist(p.id)) }, { Td.player.play(all) },
                            icon = if (p.isSmart) Ic.star else Ic.list, width = 130.dp, mosaic = p.songs.distinctBy { it.albumKey }.take(4), url = p.shownCover(web))
                    }
                }
            }
        }
        if (artists.isNotEmpty()) {
            item { Section("Artists") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(artists, key = { it.key }) { a -> Card(a.name, plural(a.songs.size, "song"), a.cover, { m.go(Route.Artist(a.key)) }, null, round = true, icon = Ic.person, width = 110.dp) }
                }
            }
        }
        if (albums.isNotEmpty()) {
            item { Section("Albums") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(albums, key = { it.key }) { a -> Card(a.title, a.artist, a.songs.firstOrNull(), { m.go(Route.Album(a.key)) }, { Td.player.play(a.songs) }, width = 130.dp) }
                }
            }
        }
        if (webArtists.isNotEmpty()) {
            item { Section("Artists online") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(webArtists, key = { "w:" + it.id }) { a -> Card(a.name, if (a.fans > 0) "${"%,d".format(a.fans)} fans" else "Artist", null, { m.go(Route.WebArtist(a.id, a.name)) }, null, round = true, icon = Ic.person, width = 110.dp, url = a.picture) }
                }
            }
        }
        item { Section(if (songs.isEmpty()) "No song found" else plural(songs.size, "song")) }
        items(songs, key = { it.uri }) { s -> SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(songs, songs.indexOf(s)) }, { m.menu(s) }) }
        if (Online.supported) {
            item {
                Section("Online")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    for ((id, name) in listOf("songs" to "Songs", "videos" to "Music videos", "podcasts" to "Podcasts"))
                        com.musicflow.play.ui.Chip(name, kind == id, { if (kind != id) { kind = id; online = null } })
                }
                if (online == null && !onlineBusy) Btn("Search “${q.trim()}” online", { searchOnline() }, icon = Ic.search, kind = BtnKind.Primary)
                if (onlineBusy) Txt("Searching…", Type.body, look.muted)
                if (onlineError.isNotEmpty()) Txt(onlineError, Type.body, look.p.err, maxLines = 3)
            }
            online?.let { res ->
                items(res, key = { "o:" + it.id }) { o -> OnlineRow(o, m, res) }
            }
        }
    }
}

@Composable
fun OnlineRow(o: OnlineSong, m: AppModel, list: List<OnlineSong> = emptyList()) {
    val look = LocalTd.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dl by Online.queue.collectAsStateWithLifecycle()
    val item = dl.lastOrNull { it.song.id == o.id }
    val asSong = { x: OnlineSong -> com.musicflow.play.online.RemoteTrack.of(x).asSong() }
    // A tap plays the whole song from the internet, without downloading it, and the next results after it (the
    // queue, each one looked for before its turn).
    Row(Modifier.fillMaxWidth().press({
        val all = list.distinctBy { it.id }
        if (all.size > 1) {
            m.say("Loading “${o.title}”…")
            Td.player.play(all.map(asSong), all.indexOfFirst { it.id == o.id }.coerceAtLeast(0))
        } else Stream.play(m, o.title, o.artist, o.album, o.durationSec, o.cover, o.url)
    }, onLong = { m.menu(asSong(o)) }).padding(vertical = 6.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Art(null, 48.dp, url = o.cover)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (o.kind.isNotEmpty() && o.kind != "Song") Txt(o.kind, Type.t2, look.accent,
                    Modifier.padding(end = 6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).background(look.accent.copy(alpha = .15f)).padding(horizontal = 6.dp, vertical = 1.dp))
                Txt(o.title, Type.t1, modifier = Modifier.weight(1f, fill = false))
            }
            Txt(listOf(o.artist, o.album, if (o.durationSec > 0) fmtTime(o.durationSec * 1000L) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
        }
        when (item?.state) {
            // A video or a podcast: the sound only (into the music) or the video (Movies/Tunedrift).
            null, "error", "stopped" -> IconBtn(Ic.download, {
                if (o.kind.isEmpty() || o.kind == "Song" || o.kind == "Remix") { Online.download(listOf(o)); m.say("Downloading “${o.title}”") }
                else m.confirm = com.musicflow.play.ui.Confirm("Download “${o.title}”", "The sound only goes with your music. The video goes to Movies/Tunedrift.", "Video", false, other = "Sound only", onOther = { Online.download(listOf(o)); m.say("Downloading “${o.title}”") }) {
                    m.scope.launch { try { Online.downloadVideo(ctx, o); m.say("Downloading the video") } catch (e: Exception) { m.say(e.message ?: "This video can't be downloaded.") } }
                }
            }, size = 38.dp)
            "done" -> com.musicflow.play.ui.Ico(Ic.check, look.accent)
            else -> Txt(if (item.state == "working") "${item.pct}%" else "Waiting", Type.t2, look.accent)
        }
        // The song menu (⋮): playlist, queue, lyrics, favorite…
        IconBtn(Ic.more, { m.menu(asSong(o)) }, size = 38.dp)
    }
}

/** The orders of the Playlists page ("recent": the last changed first, as before). */
private val PLAYLIST_SORTS = listOf(
    com.musicflow.play.ui.SortWay("recent", "Recent", ascFirst = false),
    com.musicflow.play.ui.SortWay("added", "Date added", ascFirst = false),
    com.musicflow.play.ui.SortWay("name", "Name"),
)
