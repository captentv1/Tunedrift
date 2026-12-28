package com.musicflow.play.auto

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import com.musicflow.play.R
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.media.LyricsStore
import com.musicflow.play.online.Deezer
import com.musicflow.play.online.Online
import com.musicflow.play.online.RemoteTrack
import com.musicflow.play.player.Items
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/**
 * What Android Auto shows and plays (cable or wireless), and the voice ("Ok Google, play … on Tunedrift").
 *
 * Four tabs at the top, the most Auto shows: Home, Library (with the playlists, Spotify and YouTube), Explore (radios of
 * a song or an artist, mixes, popular now) and iRadio. Only to listen: nothing here creates a playlist or a folder.
 * A cover on every line, grids for albums, playlists and mixes, lists for songs. Each list of songs starts with "Shuffle" and "Play all", and a
 * song tapped plays with the rest of its list after it (album, playlist, mix…).
 */
object AutoLibrary {
    const val ROOT = "root"
    /** The root asked by the system for "resume" (Android's media controls after a restart). */
    const val RECENT_ROOT = "recentroot"
    const val RESUME = "act:resume"
    private const val SHUFFLE_ALL = "act:shuffle"
    private const val SEP = "\u001F"
    private const val MAX = 500

    private const val LIST = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
    private const val GRID = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
    private const val CATEGORY_LIST = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM

    /** What to play: the songs, the one to start with, where, and whether shuffled. */
    class Pick(val items: List<MediaItem>, val start: Int = 0, val positionMs: Long = 0L, val shuffle: Boolean? = null)

    // ---- Root ----

    fun rootParams(params: LibraryParams?): LibraryParams = LibraryParams.Builder()
        .setRecent(params?.isRecent == true)
        .setExtras(Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, GRID)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, LIST)
        }).build()

    fun root(params: LibraryParams?): MediaItem =
        if (params?.isRecent == true) folder(RECENT_ROOT, "Tunedrift") else folder(ROOT, "Tunedrift")

    // ---- Browsing ----

    suspend fun children(ctx: Context, parent: String, resume: MediaItem?): List<MediaItem> {
        val lib = Td.repo.library.value
        val lists = Td.repo.playlists.value
        return when {
            parent == ROOT -> listOf(
                folder("home", "Home", art = AutoArt.icon(ctx, R.drawable.ic_auto_home), browse = LIST, play = LIST),
                folder("library", "Library", art = AutoArt.icon(ctx, R.drawable.ic_auto_library), browse = LIST, play = LIST),
                folder("explore", "Explore", art = AutoArt.icon(ctx, R.drawable.ic_auto_mixes), browse = LIST, play = LIST),
                folder("radios", "iRadio", art = AutoArt.icon(ctx, R.drawable.ic_auto_radio), browse = LIST, play = LIST),
            )
            parent == RECENT_ROOT -> listOfNotNull(resume)
            parent == "home" -> buildList {
                if (resume != null) add(resume)
                if (lib.songs.isNotEmpty()) add(action(SHUFFLE_ALL, "Shuffle everything", "${lib.songs.size} songs", AutoArt.icon(ctx, R.drawable.ic_shuffle_on), "Continue"))
                Library.songOfTheDay(lib)?.let { add(action(TODAY, "Song of the day", "${it.title} · ${it.artist}", AutoArt.song(it.uri), "Continue")) }
                val later = lists.firstOrNull { it.row.source == com.musicflow.play.data.Repo.LATER && it.entries.isNotEmpty() }
                val favs = favorites(lib)
                if (favs.isNotEmpty()) add(folder("favorites", "Favorites", count(favs.size), AutoArt.icon(ctx, R.drawable.ic_w_heart_f), group = "For the road", play = LIST))
                if (later != null) add(folder("pl:${later.id}", "Listen later", count(later.entries.size), AutoArt.playlist(later.id), group = "For the road", play = LIST))
                if (lib.recentlyPlayed.isNotEmpty()) add(folder("played", "Played lately", count(lib.recentlyPlayed.size), lib.recentlyPlayed.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                if (lib.mostPlayed.isNotEmpty()) add(folder("top", "Most played", count(lib.mostPlayed.size), lib.mostPlayed.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                if (lib.recentlyAdded.isNotEmpty()) add(folder("recent", "Recently added", count(lib.recentlyAdded.size), lib.recentlyAdded.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                val full = lists.filter { it.entries.isNotEmpty() }
                for (p in full.filter { com.musicflow.play.online.DailyMix.isDaily(it.row.source) }.sortedBy { it.row.source })
                    add(playlist(p, "Your daily mixes", p.name.substringAfter("· ")))
                for (p in full.filter { it.row.source != com.musicflow.play.data.Repo.LATER && !com.musicflow.play.online.DailyMix.isDaily(it.row.source) }.take(4))
                    add(playlist(p, "Your playlists"))
                if (full.isNotEmpty()) add(folder("lists", "All playlists", if (full.size == 1) "1 playlist" else "${full.size} playlists", AutoArt.icon(ctx, R.drawable.ic_auto_playlists), group = "Your playlists", browse = GRID, play = LIST))
            }
            parent == "lists" -> lists.filter { it.entries.isNotEmpty() }.take(MAX).map { playlist(it) }
            parent == "library" -> listOfNotNull(
                folder("lists", "Playlists", lists.count { it.entries.isNotEmpty() }.let { if (it == 1) "1 playlist" else "$it playlists" }, AutoArt.icon(ctx, R.drawable.ic_auto_playlists), browse = GRID, play = LIST),
                accountFolder(ctx, "spotify"),
                accountFolder(ctx, "youtube"),
                folder("albums", "Albums", "${lib.albums.size} albums", AutoArt.icon(ctx, R.drawable.ic_auto_library), MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, browse = GRID),
                folder("artists", "Artists", "${lib.artists.size} artists", AutoArt.icon(ctx, R.drawable.ic_w_star), MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, browse = GRID),
                folder("downloaded", "Downloaded", count(downloaded(lib).size), AutoArt.icon(ctx, R.drawable.ic_w_new), play = LIST),
                folder("genres", "Genres", "", AutoArt.icon(ctx, R.drawable.ic_auto_mixes), MediaMetadata.MEDIA_TYPE_FOLDER_GENRES, browse = LIST),
                folder("songs", "All songs", count(lib.songs.size), AutoArt.icon(ctx, R.drawable.ic_w_note), play = LIST),
            )
            parent == "albums" -> lib.albums.take(MAX).map {
                folder("al:" + AutoArt.b64(it.key), it.title, it.artist, AutoArt.album(it.key), MediaMetadata.MEDIA_TYPE_ALBUM, play = LIST)
            }
            parent == "artists" -> lib.artists.take(MAX).map {
                folder("ar:" + AutoArt.b64(it.key), it.name, count(it.songs.size), AutoArt.artist(it.key), MediaMetadata.MEDIA_TYPE_ARTIST, browse = GRID, play = LIST)
            }
            parent == "genres" -> genres(lib).take(80).map { (g, songs) ->
                folder("gen:" + AutoArt.b64(g), g, count(songs.size), songs.firstOrNull()?.let { AutoArt.song(it.uri) }, MediaMetadata.MEDIA_TYPE_GENRE, play = LIST)
            }
            // An artist: shuffle, then their albums, then their songs.
            parent.startsWith("ar:") -> {
                val a = lib.artist(AutoArt.unb64(parent.removePrefix("ar:"))) ?: return emptyList()
                val albums = a.albums.filter { it.title.isNotBlank() && it.title != "Unknown album" }.take(30).map {
                    folder("al:" + AutoArt.b64(it.key), it.title, if (it.year > 0) it.year.toString() else it.artist, AutoArt.album(it.key), MediaMetadata.MEDIA_TYPE_ALBUM, group = "Albums", play = LIST)
                }
                val radio = if (Online.supported) listOf(radioOf("", a.name, true, AutoArt.artist(a.key))) else emptyList()
                actions(parent, a.songs.size, ctx) + radio + albums + a.songs.take(MAX).map { songItem(it, parent, "Songs") }
            }
            parent == "explore" -> explore(ctx, lib)
            parent == "mixes" -> yourMixes(lib)
            parent == "decades" -> com.musicflow.play.online.Eras.DECADES.reversed().map { d ->
                folder("era:${d.year}", d.title, "${com.musicflow.play.online.Eras.kindsOf(d).size} styles", AutoArt.icon(ctx, R.drawable.ic_auto_mixes), browse = GRID)
            }
            parent == "radios" -> radioTab(ctx)
            parent.startsWith("acc:") -> accountLists(ctx, parent.removePrefix("acc:"))
            // Everything below comes from the internet.
            parent in ONLINE || ONLINE_LISTS.any { parent.startsWith(it) } -> if (!online(ctx)) listOf(offline()) else try {
                onlineChildren(ctx, lib, parent).ifEmpty { listOf(note("Nothing here for now")) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("TdAuto", "online list $parent", e)
                listOf(note("This list can't be read now", e.message.orEmpty()))
            }
            parent.startsWith("dzg:") -> genreMixes(ctx, AutoArt.unb64(parent.removePrefix("dzg:")))
            // A decade: its styles. A style: the playlists and long mixes found for it (played at once).
            parent.startsWith("era:") -> {
                val d = com.musicflow.play.online.Eras.decade(parent.removePrefix("era:").toIntOrNull() ?: 0) ?: return emptyList()
                com.musicflow.play.online.Eras.kindsOf(d).map { k -> folder("erak:${d.year}:${k.id}", if (k.id == "hits") "${d.label} hits" else k.label, d.title, AutoArt.icon(ctx, R.drawable.ic_auto_mixes), play = GRID) }
            }
            parent.startsWith("erak:") -> {
                if (!online(ctx)) return listOf(offline())
                val parts = parent.split(':')
                val d = com.musicflow.play.online.Eras.decade(parts.getOrNull(1)?.toIntOrNull() ?: 0) ?: return emptyList()
                val k = com.musicflow.play.online.Eras.kind(parts.getOrNull(2).orEmpty())
                val found = try { com.musicflow.play.online.Eras.find(d, listOfNotNull(k?.takeIf { it.id != "hits" })) } catch (e: Exception) { emptyList() }
                found.take(40).map { f -> action("eraf:" + AutoArt.b64(f.json().toString()), f.title, if (f.mix) "Mix · ${f.line}" else f.line, AutoArt.web(f.cover)) }
            }
            else -> {
                val songs = songsOf(parent) ?: return emptyList()
                actions(parent, songs.size, ctx) + songs.take(MAX).map { songItem(it, parent) }
            }
        }
    }

    // ---- Explore ----

    private const val TODAY = "act:today"
    /** The lists read from the internet, by their id or the start of it. */
    private val ONLINE = setOf("made", "genremixes", "popular", "poplists", "popalbums", "popartists", "popgenres", "followed", "fresh", "rstyles", "rcountries")
    private val ONLINE_LISTS = listOf("acl:", "popular:", "wa:", "rtop:", "rstyle:")

    private suspend fun explore(ctx: Context, lib: Library): List<MediaItem> = buildList {
        val mixIcon = AutoArt.icon(ctx, R.drawable.ic_auto_mixes)
        if (Online.supported) {
            // The radio of what plays (Spotify's own with the account, otherwise Deezer's), played without keeping a playlist.
            nowPlaying()?.let { (uri, title, artist) ->
                add(radioOf(title, artist, false, AutoArt.song(uri), "Radios"))
                if (artist.isNotBlank()) add(radioOf("", Library.mainArtistOf(artist), true, AutoArt.song(uri), "Radios"))
            }
            if (madeFor(lib).isNotEmpty()) add(folder("made", "Made for you", if (com.musicflow.play.online.SpotifyAccount.connected()) "Spotify radios of your artists" else "Radios of your artists", mixIcon, group = "Radios", play = GRID))
        }
        add(folder("mixes", "Your mixes", "From what you listen to", mixIcon, group = "Mixes", play = GRID))
        if (!Online.supported) return@buildList
        add(folder("decades", "Decades", "The 30s to today", mixIcon, group = "Mixes", browse = GRID))
        add(folder("genremixes", "Mixes by genre", "Rap, pop, raï, lo-fi…", mixIcon, group = "Mixes", browse = GRID))
        if (!online(ctx)) { add(offline()); return@buildList }
        val star = AutoArt.icon(ctx, R.drawable.ic_w_star)
        add(folder("popular", "Popular songs", "Everywhere now", AutoArt.icon(ctx, R.drawable.ic_w_chart), group = "Popular now", play = LIST))
        add(folder("popgenres", "Popular by genre", "The hits of each genre", AutoArt.icon(ctx, R.drawable.ic_w_chart), group = "Popular now", browse = GRID))
        add(folder("poplists", "Popular playlists", "", AutoArt.icon(ctx, R.drawable.ic_auto_playlists), group = "Popular now", play = GRID))
        add(folder("popalbums", "Popular albums", "", AutoArt.icon(ctx, R.drawable.ic_auto_library), group = "Popular now", play = GRID))
        add(folder("popartists", "Popular artists", "", star, group = "Popular now", browse = GRID))
        if (followed().isNotEmpty()) {
            add(folder("followed", "Artists you follow", "", star, group = "Your artists", browse = GRID))
            add(folder("fresh", "New releases", "From the artists you follow", AutoArt.icon(ctx, R.drawable.ic_w_new), group = "Your artists", play = GRID))
        }
    }

    private suspend fun onlineChildren(ctx: Context, lib: Library, parent: String): List<MediaItem> = when {
        parent == "made" -> madeFor(lib).map { (name, art) -> radioOf("", name, true, art) }
        parent == "genremixes" -> genreFolders()
        parent == "poplists" -> Cache.get("dz:lists", HOURS) { Deezer.chartPlaylists() }.map { action("wl:${it.id}", it.title, listOf(it.by, if (it.count > 0) count(it.count) else "").filter { t -> t.isNotBlank() }.joinToString(" · "), AutoArt.web(it.cover)) }
        parent == "popalbums" -> chart(0).third.map { webAlbum(it) }
        parent == "popartists" -> chart(0).second.map { webArtist(it.id, it.name, it.picture) }
        parent == "popgenres" -> Cache.get("dz:genres", HOURS) { Deezer.genres() }.map { folder("popular:${it.id}", it.name, "Popular songs", AutoArt.web(it.picture), play = LIST) }
        parent == "followed" -> followed().map { webArtist(it.id, it.name, it.picture) }
        parent == "fresh" -> fresh().map { webAlbum(it) }
        parent == "rstyles" -> com.musicflow.play.online.Radios.STYLES.map { folder("rstyle:$it", com.musicflow.play.online.Radios.styleName(it), "Radios", AutoArt.icon(ctx, R.drawable.ic_auto_radio), play = LIST) }
        parent == "rcountries" -> {
            val mine = com.musicflow.play.online.Radios.phoneCountry()
            Cache.get("radio:countries", HOURS) { com.musicflow.play.online.Radios.countries() }.sortedByDescending { it.code == mine }
                .map { folder("rtop:${it.code}", it.name, "${it.count} radios", AutoArt.icon(ctx, R.drawable.ic_auto_radio), play = LIST) }
        }
        parent.startsWith("rtop:") -> stations(parent.removePrefix("rtop:"), "").let { l -> l.map { radioItem(it, l, ctx = ctx) } }
        // A style: your country's radios first, then the world's.
        parent.startsWith("rstyle:") -> {
            val style = parent.removePrefix("rstyle:")
            val cc = com.musicflow.play.online.Radios.country()
            val near = if (cc.isEmpty()) emptyList() else stations(cc, style).take(25)
            val far = stations("", style).filter { r -> near.none { it.url == r.url } }.take(50)
            val all = near + far
            near.map { radioItem(it, all, com.musicflow.play.online.Radios.countryName(cc), ctx) } + far.map { radioItem(it, all, "All the world", ctx) }
        }
        // An artist found online: their radio, their popular songs, then their albums (played at once).
        parent.startsWith("wa:") -> {
            val id = parent.removePrefix("wa:").toLongOrNull() ?: 0L
            val songs = songsOf(parent).orEmpty()
            val name = Cache.get("dz:artist:$id", HOURS) { Deezer.artist(id) }.name
            val albums = Cache.get("dz:albums:$id", HOURS) { Deezer.albums(id) }.take(30)
            actions(parent, songs.size, ctx) + radioOf("", name, true, null) + songs.map { songItem(it, parent, "Popular songs") } + albums.map { webAlbum(it.copy(artist = name), "Albums and singles") }
        }
        else -> songsOf(parent).orEmpty().let { l -> actions(parent, l.size, ctx) + l.take(MAX).map { songItem(it, parent) } }
    }

    private const val HOURS = 6 * 3600_000L
    private suspend fun chart(genre: Long) = Cache.get("dz:chart:$genre", HOURS) { Deezer.chart(genre) }
    private fun followed() = com.musicflow.play.ui.screens.Follow.parse(Td.prefs.followed.value)

    private fun webAlbum(a: Deezer.Album, group: String? = null) =
        action("wal:${a.id}", a.title, listOf(a.artist, a.year).filter { it.isNotBlank() }.joinToString(" · "), AutoArt.web(a.cover), group)
    private fun webArtist(id: Long, name: String, picture: String) =
        folder("wa:$id", name, "Artist", AutoArt.web(picture), MediaMetadata.MEDIA_TYPE_ARTIST, play = LIST)

    /** The last releases of the followed artists (this year and last year), as in Explore. */
    private suspend fun fresh(): List<Deezer.Album> {
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        return kotlinx.coroutines.coroutineScope {
            followed().take(12).map { f ->
                async { try { Cache.get("dz:albums:${f.id}", HOURS) { Deezer.albums(f.id) }.map { it.copy(artist = f.name) } } catch (e: Exception) { emptyList() } }
            }.awaitAll()
        }.flatten().filter { (it.year.toIntOrNull() ?: 0) >= year - 1 }.sortedByDescending { it.year }.take(20)
    }

    /** The artists followed, then the ones played the most, with their picture: a radio for each ("Made for you"). */
    private fun madeFor(lib: Library): List<Pair<String, Uri?>> =
        (followed().map { it.name to AutoArt.web(it.picture) } +
            lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } }.take(8).map { it.name to AutoArt.artist(it.key) })
            .distinctBy { it.first.lowercase() }.take(12)

    /** The song playing (address, title, artist); null for a radio or when nothing is there. */
    private fun nowPlaying(): Triple<String, String, String>? {
        val uri = com.musicflow.play.PlaybackService.uri
        val s = Td.repo.library.value.byUri[uri] ?: com.musicflow.play.online.Remote.parse(uri)?.asSong() ?: return null
        return Triple(uri, s.title, s.artist)
    }

    /** "Song radio" / "Artist radio": about 50 songs alike, played at once. */
    private fun radioOf(title: String, artist: String, ofArtist: Boolean, art: Uri?, group: String? = null): MediaItem =
        action("sr:" + AutoArt.b64(org.json.JSONArray(listOf(title, artist, ofArtist)).toString()),
            if (ofArtist) "$artist · Radio" else "Song radio", if (ofArtist) "Artist radio" else title, art, group)

    private fun favorites(lib: Library): List<Song> = lib.favorites + Td.repo.webFavorites.value

    private fun playlist(p: com.musicflow.play.data.Playlist, group: String? = null, name: String = p.name): MediaItem =
        folder("pl:${p.id}", name, count(p.entries.size), AutoArt.playlist(p.id), type = MediaMetadata.MEDIA_TYPE_PLAYLIST, group = group, play = LIST)

    // ---- The playlists of the Spotify and YouTube accounts ----

    private class AccList(val id: String, val name: String, val count: Int, val image: String)

    /** Work that goes on when the car stops waiting (a big playlist, a list read again). */
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun service(kind: String) = if (kind == "youtube") "YouTube" else "Spotify"
    private fun connected(kind: String) = Online.supported &&
        (if (kind == "youtube") com.musicflow.play.online.YouTubeAccount.connected() else com.musicflow.play.online.SpotifyAccount.connected())

    private fun inApp(kind: String) = Td.repo.playlists.value.filter { it.row.source.startsWith("$kind:") && it.entries.isNotEmpty() }

    private fun accountFolder(ctx: Context, kind: String): MediaItem? =
        if (!connected(kind) && inApp(kind).isEmpty()) null
        else folder("acc:$kind", service(kind), "Your ${service(kind)} playlists", AutoArt.icon(ctx, R.drawable.ic_auto_playlists), browse = GRID, play = LIST)

    private fun cachedLists(kind: String): List<AccList>? = when {
        !connected(kind) -> null
        kind == "youtube" -> com.musicflow.play.online.YouTubeAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image) }
        else -> com.musicflow.play.online.SpotifyAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image) }
    }

    private suspend fun readLists(kind: String): List<AccList> =
        if (kind == "youtube") com.musicflow.play.online.YouTubeAccount.playlists().map { AccList(it.id, it.name, it.count, it.image) }
        else com.musicflow.play.online.SpotifyAccount.playlists().map { AccList(it.id, it.name, it.count, it.image) }

    /** One service: its playlists already in Tunedrift, then the other ones of the account (played without adding them). */
    private suspend fun accountLists(ctx: Context, kind: String): List<MediaItem> {
        val here = inApp(kind)
        val mine = here.map { playlist(it, "In Tunedrift") }
        if (!connected(kind)) return mine
        if (!online(ctx)) return mine + offline()
        val at = if (kind == "youtube") com.musicflow.play.online.YouTubeAccount.cachedAt() else com.musicflow.play.online.SpotifyAccount.cachedAt()
        val kept = cachedLists(kind)
        // Shown at once from the last reading; read again meanwhile when it is old (for the next opening).
        val reading: kotlinx.coroutines.Deferred<List<AccList>?>? = if (kept == null || System.currentTimeMillis() - at > 2 * HOURS) bg.async { try { readLists(kind) } catch (e: Exception) { null } } else null
        val all = kept ?: kotlinx.coroutines.withTimeoutOrNull(30_000) { reading?.await() }
            ?: return mine + note("${service(kind)} did not answer", "Try again in a moment")
        val others = all.filter { l -> here.none { it.row.source == "$kind:account:${l.id}" || it.row.source == "$kind:playlist:${l.id}" } }
        return mine + others.take(MAX).map {
            folder("acl:$kind:${it.id}", it.name, if (it.count >= 0) count(it.count) else service(kind), AutoArt.web(it.image) ?: AutoArt.icon(ctx, R.drawable.ic_w_heart_f),
                MediaMetadata.MEDIA_TYPE_PLAYLIST, group = "In your ${service(kind)} account", play = LIST)
        }
    }

    /** A playlist of an account being read: its first songs come before the others. */
    private class Reading(val at: Long) {
        @Volatile var first: List<com.musicflow.play.online.OnlineSong> = emptyList()
        lateinit var all: kotlinx.coroutines.Deferred<List<com.musicflow.play.online.OnlineSong>>
    }
    private val readings = HashMap<String, Reading>()

    /** The songs of an account's playlist: all of them, or the first ones when the playlist is long to read. */
    private suspend fun accountSongs(kind: String, id: String): List<com.musicflow.play.online.OnlineSong> {
        val r = synchronized(readings) {
            readings["$kind:$id"]?.takeIf { System.currentTimeMillis() - it.at < 30 * 60_000L && !it.all.isCancelled } ?: Reading(System.currentTimeMillis()).also { n ->
                val part: suspend (com.musicflow.play.online.ImportPreview) -> Unit = { n.first = it.tracks }
                n.all = bg.async {
                    (if (kind == "youtube") com.musicflow.play.online.YouTubeAccount.preview(id, part) else com.musicflow.play.online.SpotifyAccount.preview(id, part)).tracks
                }
                readings["$kind:$id"] = n
            }
        }
        kotlinx.coroutines.withTimeoutOrNull(6_000) { r.all.await() }?.let { return it }
        kotlinx.coroutines.withTimeoutOrNull(30_000) { while (r.first.isEmpty() && !r.all.isCompleted) kotlinx.coroutines.delay(200) }
        return if (r.all.isCompleted) r.all.await() else r.first.ifEmpty { throw java.io.IOException("${service(kind)} is slow to answer. Try again in a moment.") }
    }

    /** Songs found online, the phone's own file instead when it is there. */
    private fun songs(lib: Library, l: List<com.musicflow.play.online.OnlineSong>): List<Song> = l.map { owned(lib, it.title, it.artist) ?: RemoteTrack.of(it).asSong() }

    /** Your own mixes (played at once). */
    private fun yourMixes(lib: Library): List<MediaItem> = buildList {
        for (m in Library.MIXES) {
            val songs = m.songs(lib)
            if (songs.size >= 3) add(action("mix:${m.kind}", m.name, m.sub, songs.firstOrNull()?.let { AutoArt.song(it.uri) }))
        }
        if (isEmpty()) add(note("No mix yet", "They come from what you listen to"))
    }

    /** Deezer's mixes, by genre. */
    private suspend fun genreFolders(): List<MediaItem> = Cache.get("dz:mixes", HOURS) { Deezer.mixes() }
        .map { (g, list) -> folder("dzg:" + AutoArt.b64(g), g, "${list.size} mixes", AutoArt.web(list.first().cover), play = GRID) }

    private suspend fun genreMixes(ctx: Context, genre: String): List<MediaItem> {
        if (!online(ctx)) return listOf(offline())
        val genres = try { Cache.get("dz:mixes", 6 * 3600_000L) { Deezer.mixes() } } catch (e: Exception) { emptyList() }
        return genres.firstOrNull { it.first == genre }?.second.orEmpty().map { action("dzmix:${it.id}", it.title, "Mix · $genre", AutoArt.web(it.cover)) }
    }

    /** The songs of a list, by its id (also what "Shuffle" and "Play all" play). Null: not a list of songs. */
    suspend fun songsOf(id: String): List<Song>? {
        val lib = Td.repo.library.value
        return when {
            id == "favorites" -> favorites(lib)
            id == "popular" -> songs(lib, chart(0).first.map { it.toOnline() })
            id.startsWith("popular:") -> songs(lib, chart(id.removePrefix("popular:").toLongOrNull() ?: 0L).first.map { it.toOnline() })
            id.startsWith("wa:") -> id.removePrefix("wa:").toLongOrNull()?.let { a -> songs(lib, Cache.get("dz:top:$a", HOURS) { Deezer.topTracks(a, 30) }.map { it.toOnline() }) }
            id.startsWith("wal:") -> id.removePrefix("wal:").toLongOrNull()?.let { a -> songs(lib, Cache.get("dz:album:$a", HOURS) { Deezer.album(a) }.tracks.map { it.toOnline() }) }
            id.startsWith("wl:") -> id.removePrefix("wl:").let { l -> songs(lib, Cache.get("dz:list:$l", HOURS) { com.musicflow.play.online.Importer.refetch("deezer:playlist:$l").tracks }) }
            id.startsWith("acl:") -> id.split(':', limit = 3).let { p -> if (p.size < 3) null else songs(lib, accountSongs(p[1], p[2])) }
            // The radio of a song or an artist: the same one for a while, then a new one.
            id.startsWith("sr:") -> org.json.JSONArray(AutoArt.unb64(id.removePrefix("sr:"))).let { a ->
                songs(lib, Cache.get(id, 30 * 60_000L) { com.musicflow.play.online.Importer.radio(a.optString(0), a.optString(1), a.optBoolean(2)).tracks })
            }
            id == "played" -> lib.recentlyPlayed
            id == "top" -> lib.mostPlayed
            id == "recent" -> lib.recentlyAdded
            id == "songs" -> lib.songs.sortedBy { Library.fold(it.title) }
            id == "downloaded" -> downloaded(lib)
            id.startsWith("pl:") -> Td.repo.playlists.value.firstOrNull { "pl:${it.id}" == id }?.let { p -> if (Online.supported) p.entries.map { it.song } else p.songs }
            id.startsWith("al:") -> lib.album(AutoArt.unb64(id.removePrefix("al:")))?.songs
            id.startsWith("ar:") -> lib.artist(AutoArt.unb64(id.removePrefix("ar:")))?.songs
            id.startsWith("gen:") -> AutoArt.unb64(id.removePrefix("gen:")).let { g -> genres(lib).firstOrNull { it.first == g }?.second }
            id.startsWith("mix:") -> Library.mix(id.removePrefix("mix:"))?.songs?.invoke(lib)
            id.startsWith("dzmix:") -> {
                val mixId = id.removePrefix("dzmix:").toLongOrNull() ?: return null
                Cache.get("dz:mix:$mixId", 30 * 60_000L) { Deezer.mixTracks(mixId) }.map { t -> owned(lib, t.title, t.artist) ?: RemoteTrack(t.title, t.artist, t.album, t.durationSec, t.cover, "dz:${t.id}").asSong() }
            }
            id.startsWith("q:") -> lib.search(id.removePrefix("q:")).take(100)
            id.startsWith("eraf:") -> com.musicflow.play.online.Eras.songs(com.musicflow.play.online.Eras.Found.of(org.json.JSONObject(AutoArt.unb64(id.removePrefix("eraf:")))))
            id.startsWith("web:") -> webSongs(lib, id.removePrefix("web:"))
            else -> null
        }
    }

    private suspend fun webSongs(lib: Library, q: String): List<Song> =
        Online.search(q, 15).map { s -> owned(lib, s.title, s.artist) ?: RemoteTrack.of(s).asSong() }

    // ---- Playing what was tapped ----

    /** Whether this id is one of Auto's (a list, an action, a song in its list), not a plain song. */
    fun isAutoId(id: String) = id.startsWith("c$SEP") || id.startsWith("all$SEP") || id.startsWith("shuf$SEP") || id.startsWith("act:") ||
        id.startsWith("mix:") || id.startsWith("dzmix:") || id.startsWith("eraf:") || id.startsWith("pl:") || id.startsWith("al:") || id.startsWith("ar:") ||
        id.startsWith("gen:") || id.startsWith("radio:") || id.startsWith("sr:") || id.startsWith("wl:") || id.startsWith("wal:") || id in setOf("favorites", "played", "top", "recent", "songs", "downloaded")

    /** The songs to play for what was tapped in Auto. Null: not one of Auto's ids. */
    suspend fun pick(id: String): Pick? {
        val lib = Td.repo.library.value
        fun items(l: List<Song>) = l.take(MAX).map { Items.of(it) }
        return when {
            id.startsWith("radio:") -> AutoArt.unb64(id.removePrefix("radio:")).let { key ->
                // The list it was chosen from: the order of the previous and next buttons.
                seen[key]?.let { com.musicflow.play.online.Radios.dial = it }
                station(key)?.let { Pick(listOf(tuneIn(it)), shuffle = false) }
            }
            id == TODAY -> Library.songOfTheDay(lib)?.let { Pick(listOf(Items.of(it))) }
            id == SHUFFLE_ALL -> lib.songs.takeIf { it.isNotEmpty() }?.shuffled()?.let { Pick(items(it), 0, 0L, true) }
            id.startsWith("c$SEP") -> {
                val parts = id.split(SEP)
                if (parts.size < 3) return null
                val uri = parts.drop(2).joinToString(SEP)
                val list = songsOf(parts[1]).orEmpty().take(MAX)
                val at = list.indexOfFirst { it.uri == uri }
                if (at < 0) single(lib, uri)?.let { Pick(listOf(it)) } else Pick(items(list), at)
            }
            id.startsWith("all$SEP") -> songsOf(id.substringAfter(SEP))?.takeIf { it.isNotEmpty() }?.let { Pick(items(it), 0, 0L, false) }
            id.startsWith("shuf$SEP") -> songsOf(id.substringAfter(SEP))?.takeIf { it.isNotEmpty() }?.let { l -> Pick(items(l), l.take(MAX).indices.random(), 0L, true) }
            // A whole list played at once (a mix, or a list asked by voice).
            else -> songsOf(id)?.takeIf { it.isNotEmpty() }?.let { Pick(items(it), 0, 0L, if (listOf("mix:", "dzmix:", "eraf:", "sr:", "wl:", "wal:").any { p -> id.startsWith(p) }) false else null) }
        }
    }

    private fun single(lib: Library, uri: String): MediaItem? =
        lib.byUri[uri]?.let { Items.of(it) } ?: com.musicflow.play.online.Remote.parse(uri)?.let { Items.of(it.asSong()) }

    /** iRadio's radios for Auto: the favorites, then the last ones played. */
    private fun radioList(): List<com.musicflow.play.online.Radios.Station> {
        val favs = com.musicflow.play.online.Radios.favorites()
        return (favs + com.musicflow.play.online.Radios.recent().filter { r -> favs.none { it.url == r.url } }).take(40)
    }

    /** The radios shown in the car, by their id, with the list each one was in. */
    private val seen = java.util.concurrent.ConcurrentHashMap<String, List<com.musicflow.play.online.Radios.Station>>()

    private fun keyOf(s: com.musicflow.play.online.Radios.Station) = s.id.ifEmpty { s.url }
    private fun station(key: String) = seen[key]?.firstOrNull { keyOf(it) == key } ?: com.musicflow.play.online.Radios.known(key)

    /** The iRadio tab: your radios, then the most listened of your country and of the world, the styles, the countries. */
    private fun radioTab(ctx: Context): List<MediaItem> = buildList {
        val icon = AutoArt.icon(ctx, R.drawable.ic_auto_radio)
        val mine = radioList()
        mine.take(12).forEach { add(radioItem(it, mine, "Your radios", ctx)) }
        if (!online(ctx)) { add(offline()); return@buildList }
        val cc = com.musicflow.play.online.Radios.country()
        if (cc.isNotEmpty()) add(folder("rtop:$cc", com.musicflow.play.online.Radios.countryName(cc), "The most listened radios", icon, group = "Find a radio", play = LIST))
        add(folder("rtop:", "All the world", "The most listened radios", icon, group = "Find a radio", play = LIST))
        add(folder("rstyles", "Styles", "Pop, news, jazz, classical…", icon, group = "Find a radio", browse = GRID))
        add(folder("rcountries", "Countries", "The radios of each country", icon, group = "Find a radio", browse = LIST))
    }

    /** The most listened radios of a country (empty: the world) and a style, the ones that did not work lately last. */
    private suspend fun stations(country: String, style: String): List<com.musicflow.play.online.Radios.Station> {
        val dead = com.musicflow.play.online.Radios.dead()
        return Cache.get("radio:$country:$style", 3600_000L) { com.musicflow.play.online.Radios.search("", country, style) }
            .sortedBy { com.musicflow.play.online.Radios.isDead(it, dead) }
    }

    /** A radio ready for the player, kept in "Played lately" and counted, as when it is chosen in the app. */
    fun tuneIn(s: com.musicflow.play.online.Radios.Station): MediaItem {
        if (s.favicon.isNotEmpty()) com.musicflow.play.media.Artwork.streamCovers[s.url] = s.favicon
        com.musicflow.play.online.Radios.played(s)
        bg.launch { com.musicflow.play.online.Radios.counted(s) }
        return radioPlayable(s)
    }

    private fun radioItem(s: com.musicflow.play.online.Radios.Station, from: List<com.musicflow.play.online.Radios.Station>? = null, group: String? = null, ctx: Context = Td.app): MediaItem =
        MediaItem.Builder().setMediaId("radio:" + AutoArt.b64(keyOf(s).also { if (from != null) seen[it] = from })).setMediaMetadata(MediaMetadata.Builder()
            .setTitle(s.name).setSubtitle(s.line.ifEmpty { null }).setArtist(s.country.ifEmpty { null }).setArtworkUri(AutoArt.web(s.favicon) ?: AutoArt.icon(ctx, R.drawable.ic_auto_radio))
            .setExtras(Bundle().apply { if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group) })
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()).build()

    /** The radio itself for the player, with a cover Auto can show. */
    private fun radioPlayable(s: com.musicflow.play.online.Radios.Station): MediaItem {
        val it = Items.radio(s)
        return it.buildUpon().setMediaMetadata(it.mediaMetadata.buildUpon().setArtworkUri(AutoArt.web(s.favicon)).build()).build()
    }

    /** One item of Auto, by id (Auto asks for it at times). */
    fun item(id: String): MediaItem? {
        if (id.startsWith("radio:")) return station(AutoArt.unb64(id.removePrefix("radio:")))?.let { radioItem(it) }
        val lib = Td.repo.library.value
        if (id.startsWith("c$SEP")) {
            val parts = id.split(SEP)
            val uri = parts.drop(2).joinToString(SEP)
            return (lib.byUri[uri] ?: com.musicflow.play.online.Remote.parse(uri)?.asSong())?.let { songItem(it, parts.getOrElse(1) { "" }) }
        }
        return single(lib, id)
    }

    // ---- Search (the search button of Auto) and the voice ----

    suspend fun search(ctx: Context, q: String): List<MediaItem> {
        val lib = Td.repo.library.value
        val f = Library.fold(q.trim())
        if (f.isEmpty()) return emptyList()
        val out = ArrayList<MediaItem>()
        Td.repo.playlists.value.filter { it.entries.isNotEmpty() && Library.fold(it.name).contains(f) }.take(5)
            .forEach { out.add(folder("pl:${it.id}", it.name, count(it.entries.size), AutoArt.playlist(it.id), MediaMetadata.MEDIA_TYPE_PLAYLIST, group = "Playlists", play = LIST)) }
        // The playlists of the accounts too.
        for (kind in listOf("spotify", "youtube")) cachedLists(kind).orEmpty().filter { Library.fold(it.name).contains(f) }.take(3)
            .forEach { out.add(folder("acl:$kind:${it.id}", it.name, service(kind), AutoArt.web(it.image), MediaMetadata.MEDIA_TYPE_PLAYLIST, group = "Playlists", play = LIST)) }
        lib.artists.filter { Library.fold(it.name).contains(f) }.take(5)
            .forEach { out.add(folder("ar:" + AutoArt.b64(it.key), it.name, count(it.songs.size), AutoArt.artist(it.key), MediaMetadata.MEDIA_TYPE_ARTIST, group = "Artists", play = LIST)) }
        lib.albums.filter { Library.fold(it.title).contains(f) }.take(5)
            .forEach { out.add(folder("al:" + AutoArt.b64(it.key), it.title, it.artist, AutoArt.album(it.key), MediaMetadata.MEDIA_TYPE_ALBUM, group = "Albums", play = LIST)) }
        // The radios, looked for while the songs are.
        val radios: kotlinx.coroutines.Deferred<List<com.musicflow.play.online.Radios.Station>>? = if (online(ctx)) bg.async { try { com.musicflow.play.online.Radios.search(q, limit = 10).take(5) } catch (e: Exception) { emptyList() } } else null
        val songs = lib.search(q).take(50)
        songs.forEach { out.add(songItem(it, "q:$q", "Songs")) }
        // Few songs on the phone: the ones online too (they play from the internet).
        if (songs.size < 10 && Online.supported && online(ctx)) try {
            webSongs(lib, q).filter { s -> songs.none { it.uri == s.uri } }.take(15).forEach { out.add(songItem(it, "web:$q", "Online")) }
        } catch (e: Exception) { }
        val live = radios?.let { r -> kotlinx.coroutines.withTimeoutOrNull(5_000) { r.await() } }.orEmpty()
        live.forEach { out.add(radioItem(it, live, "Radios", ctx)) }
        return out
    }

    /** "Play radio Mosaïque FM", "Jazz FM": a radio of iRadio, the ones of your country first. Null: not a radio's name. */
    private suspend fun radioByVoice(f: String): Pick? {
        val m = Regex("^(?:la |the |ma |my )?i?radio(?: (.+))?$").find(f)
        if (m == null && !f.endsWith(" fm")) return null
        fun play(l: List<com.musicflow.play.online.Radios.Station>) = l.firstOrNull()?.let { com.musicflow.play.online.Radios.dial = l; Pick(listOf(tuneIn(it)), shuffle = false) }
        val name = if (m == null) f else m.groupValues[1]
        val cc = com.musicflow.play.online.Radios.country()
        if (name.isEmpty()) return play(radioList()) ?: play(com.musicflow.play.online.Radios.search("", cc))
        radioList().filter { Library.fold(it.name).contains(name) }.let { l -> play(l)?.let { return it } }
        if (cc.isNotEmpty()) play(com.musicflow.play.online.Radios.search(name, cc))?.let { return it }
        return play(com.musicflow.play.online.Radios.search(name))
    }

    /**
     * "Ok Google, play … on Tunedrift": a playlist, an artist, an album, a genre or a song of the phone, else the song
     * found online. Empty: the music goes on where it was (the caller handles it).
     */
    suspend fun voice(ctx: Context, query: String, extras: Bundle?): Pick? {
        val lib = Td.repo.library.value
        val q = query.trim()
        val focus = extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS).orEmpty()
        val artistX = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST).orEmpty()
        val albumX = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM).orEmpty()
        val titleX = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE).orEmpty()
        val playlistX = extras?.getString("android.intent.extra.playlist").orEmpty()
        val genreX = extras?.getString(MediaStore.EXTRA_MEDIA_GENRE).orEmpty()
        val f = Library.fold(q).replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
        fun of(l: List<Song>?, shuffle: Boolean = false): Pick? {
            val list = l?.take(MAX)?.takeIf { it.isNotEmpty() } ?: return null
            return Pick(list.map { Items.of(it) }, if (shuffle) list.indices.random() else 0, 0L, shuffle)
        }
        fun playlist(name: String, exact: Boolean) = Td.repo.playlists.value.filter { it.entries.isNotEmpty() }.let { all ->
            val n = Library.fold(name)
            all.firstOrNull { Library.fold(it.name) == n } ?: if (exact || n.length < 3) null else all.firstOrNull { Library.fold(it.name).contains(n) }
        }?.let { p -> if (Online.supported) p.entries.map { it.song } else p.songs }
        fun artist(name: String, exact: Boolean) = lib.artist(name)?.songs
            ?: if (exact || name.length < 3) null else lib.artists.firstOrNull { Library.fold(it.name).contains(Library.fold(name)) }?.songs
        fun album(name: String, exact: Boolean) = Library.fold(name).let { n ->
            lib.albums.firstOrNull { Library.fold(it.title) == n } ?: if (exact || n.length < 3) null else lib.albums.firstOrNull { Library.fold(it.title).contains(n) }
        }?.songs
        fun genre(name: String) = Library.fold(name).let { n -> lib.songs.filter { it.genre.isNotBlank() && Library.fold(it.genre).contains(n) } }.takeIf { it.isNotEmpty() }

        if (f in setOf("favorites", "my favorites", "favourites", "my favourites", "favoris", "mes favoris", "liked songs", "my liked songs", "coups de coeur"))
            return of(favorites(lib), true)
        if (f in setOf("shuffle", "random", "music", "my music", "everything", "all my music", "all songs", "ma musique", "aleatoire", "toute ma musique", "tunedrift"))
            return of(lib.songs, true)
        when {
            focus.endsWith("playlist") -> of(playlist(playlistX.ifEmpty { q }, false))?.let { return it }
            focus.endsWith("artist") -> of(artist(artistX.ifEmpty { q }, false), true)?.let { return it }
            focus.endsWith("album") -> of(album(albumX.ifEmpty { q }, false))?.let { return it }
            focus.endsWith("genre") -> of(genre(genreX.ifEmpty { q }), true)?.let { return it }
        }
        // The exact name of a playlist, an artist or an album.
        of(playlist(q, true))?.let { return it }
        of(artist(q, true), true)?.let { return it }
        of(album(q, true))?.let { return it }
        // A radio (unless a song of the phone has exactly that name: "Radio Ga Ga").
        if (online(ctx) && lib.songs.none { Library.fold(it.title) == f }) try { radioByVoice(f)?.let { return it } } catch (e: Exception) { }
        // A decade ("play the 80s", "années 90 funk"): the songs of its first playlists.
        if (Online.supported) com.musicflow.play.online.Eras.spoken(q)?.let { (d, k) ->
            try {
                val found = com.musicflow.play.online.Eras.find(d, listOfNotNull(k))
                of(com.musicflow.play.online.Eras.playAll(found), true)?.let { return it }
            } catch (e: Exception) { }
        }
        // A song: the one found first, then the others found, then more of the same artist.
        val words = if (titleX.isNotEmpty()) "$titleX $artistX".trim() else q
        val found = lib.search(words).ifEmpty { if (titleX.isNotEmpty()) lib.search(titleX) else emptyList() }.take(50)
        if (found.isNotEmpty()) {
            val more = if (found.size < 5) lib.artist(found.first().mainArtist)?.songs.orEmpty().filter { s -> found.none { it.uri == s.uri } }.shuffled() else emptyList()
            return of(found + more)
        }
        // Close names, then online.
        of(playlist(q, false))?.let { return it }
        of(artist(q, false), true)?.let { return it }
        of(album(q, false))?.let { return it }
        if (genreX.isNotEmpty()) of(genre(genreX), true)?.let { return it }
        if (Online.supported && online(ctx)) try {
            return of(webSongs(lib, words).take(15))
        } catch (e: Exception) { }
        return null
    }

    // ---- Items ----

    private fun count(n: Int) = if (n == 1) "1 song" else "$n songs"

    private fun downloaded(lib: Library): List<Song> {
        val dir = "/" + Td.prefs.dlFolder.value.trim('/') + "/"
        return lib.songs.filter { it.path.contains(dir) }.sortedByDescending { it.dateAdded }
    }

    private var genresOf: Library? = null
    private var genresList: List<Pair<String, List<Song>>> = emptyList()
    @Synchronized private fun genres(lib: Library): List<Pair<String, List<Song>>> {
        if (genresOf !== lib) {
            genresList = lib.songs.filter { it.genre.isNotBlank() }.groupBy { it.genre.trim() }.entries
                .sortedByDescending { it.value.size }.map { it.key to it.value.sortedBy { s -> Library.fold(s.title) } }
            genresOf = lib
        }
        return genresList
    }

    /** The song of the phone that is this song found online (played from the file, not from the internet). */
    private var ownedOf: Library? = null
    private var ownedMap: Map<String, Song> = emptyMap()
    // The same key as the playlists use (it was a copy of it).
    private fun ownKey(title: String, artist: String) = com.musicflow.play.online.Remote.key(title, artist)
    @Synchronized private fun owned(lib: Library, title: String, artist: String): Song? {
        if (ownedOf !== lib) { ownedMap = lib.songs.associateBy { ownKey(it.title, it.artist) }; ownedOf = lib }
        return ownedMap[ownKey(title, artist)]
    }

    /** The "Resume" line: the song where the music stopped. */
    fun resumeItem(ctx: Context, title: String, artist: String, uri: String): MediaItem =
        MediaItem.Builder().setMediaId(RESUME).setMediaMetadata(MediaMetadata.Builder()
            .setTitle("Resume: $title").setArtist(artist.ifEmpty { "Where the music stopped" }).setDisplayTitle(null)
            .setArtworkUri(if (uri.isNotEmpty()) AutoArt.song(uri) else AutoArt.icon(ctx, R.drawable.ic_w_play))
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply {
                putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, "Continue")
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM, LIST)
            }).build()).build()

    private fun songItem(s: Song, parent: String, group: String? = null): MediaItem {
        val base = Items.of(s)
        val extras = Bundle(base.mediaMetadata.extras ?: Bundle()).apply { if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group) }
        return MediaItem.Builder().setMediaId("c$SEP$parent$SEP${s.uri}")
            .setMediaMetadata(base.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    /** "Shuffle" and "Play all" at the top of a list of songs. */
    private fun actions(parent: String, n: Int, ctx: Context): List<MediaItem> = if (n < 2) emptyList() else listOf(
        action("shuf$SEP$parent", "Shuffle", count(n), AutoArt.icon(ctx, R.drawable.ic_shuffle_on)),
        action("all$SEP$parent", "Play all", "In order", AutoArt.icon(ctx, R.drawable.ic_w_play)),
    )

    private fun action(id: String, title: String, subtitle: String, art: Uri?, group: String? = null): MediaItem =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder()
            .setTitle(title).setSubtitle(subtitle.ifEmpty { null }).setArtist(subtitle.ifEmpty { null }).setArtworkUri(art)
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
            .setExtras(Bundle().apply { if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group) })
            .build()).build()

    private fun folder(
        id: String, title: String, subtitle: String = "", art: Uri? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        browse: Int? = null, play: Int? = null, group: String? = null,
    ): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder()
        .setTitle(title).setSubtitle(subtitle.ifEmpty { null }).setArtist(subtitle.ifEmpty { null }).setArtworkUri(art)
        .setIsBrowsable(true).setIsPlayable(false).setMediaType(type)
        .setExtras(Bundle().apply {
            if (browse != null) putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, browse)
            if (play != null) putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, play)
            if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        }).build()).build()

    /** A line that only says something. */
    private fun note(title: String, subtitle: String = ""): MediaItem = folder("offline", title, subtitle)

    private fun offline(): MediaItem = folder("offline", "No internet connection", "Your downloaded music is in Library")

    fun online(ctx: Context): Boolean = if (Td.prefs.offline.value) false else try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) { true }

    /** What was fetched online for Auto, kept a while: the car opens it again at once. */
    object Cache {
        private val map = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Any>>()
        @Suppress("UNCHECKED_CAST")
        suspend fun <T : Any> get(key: String, ttlMs: Long, load: suspend () -> T): T {
            map[key]?.let { (at, v) -> if (System.currentTimeMillis() - at < ttlMs) return v as T }
            return try { load().also { map[key] = System.currentTimeMillis() to it } }
            catch (e: Exception) { (map[key]?.second as? T) ?: throw e }
        }
    }
}
