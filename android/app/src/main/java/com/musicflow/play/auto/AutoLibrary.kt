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

/**
 * What Android Auto shows and plays (cable or wireless), and the voice ("Ok Google, play … on Tunedrift").
 *
 * Four tabs at the top (Home, Playlists, Library, Mixes), never more than 3 levels deep, a cover on every line, grids
 * for albums, playlists and mixes, lists for songs. Each list of songs starts with "Shuffle" and "Play all", and a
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
                folder("lists", "Playlists", art = AutoArt.icon(ctx, R.drawable.ic_auto_playlists), browse = GRID, play = LIST),
                folder("library", "Library", art = AutoArt.icon(ctx, R.drawable.ic_auto_library), browse = LIST, play = LIST),
                folder("mixes", "Mixes", art = AutoArt.icon(ctx, R.drawable.ic_auto_mixes), browse = GRID, play = GRID),
            )
            parent == RECENT_ROOT -> listOfNotNull(resume)
            parent == "home" -> buildList {
                if (resume != null) add(resume)
                if (lib.songs.isNotEmpty()) add(action(SHUFFLE_ALL, "Shuffle everything", "${lib.songs.size} songs", AutoArt.icon(ctx, R.drawable.ic_shuffle_on), "Continue"))
                val later = lists.firstOrNull { it.row.source == com.musicflow.play.data.Repo.LATER && it.entries.isNotEmpty() }
                if (lib.favorites.isNotEmpty()) add(folder("favorites", "Favorites", count(lib.favorites.size), AutoArt.icon(ctx, R.drawable.ic_w_heart_f), group = "For the road", play = LIST))
                // iRadio: the favorite radios (and the last ones played), live.
                val radios = radioList()
                if (radios.isNotEmpty()) add(folder("radios", "Your radios", if (radios.size == 1) "1 radio" else "${radios.size} radios", radios.firstOrNull { it.favicon.isNotEmpty() }?.let { AutoArt.web(it.favicon) } ?: AutoArt.icon(ctx, R.drawable.ic_auto_mixes), group = "For the road", play = LIST))
                if (later != null) add(folder("pl:${later.id}", "Listen later", count(later.entries.size), AutoArt.playlist(later.id), group = "For the road", play = LIST))
                if (lib.recentlyPlayed.isNotEmpty()) add(folder("played", "Played lately", count(lib.recentlyPlayed.size), lib.recentlyPlayed.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                if (lib.mostPlayed.isNotEmpty()) add(folder("top", "Most played", count(lib.mostPlayed.size), lib.mostPlayed.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                if (lib.recentlyAdded.isNotEmpty()) add(folder("recent", "Recently added", count(lib.recentlyAdded.size), lib.recentlyAdded.firstOrNull()?.let { AutoArt.song(it.uri) }, group = "For the road", play = LIST))
                for (p in lists.filter { it.entries.isNotEmpty() && it.row.source != com.musicflow.play.data.Repo.LATER }.take(4))
                    add(folder("pl:${p.id}", p.name, count(p.entries.size), AutoArt.playlist(p.id), type = MediaMetadata.MEDIA_TYPE_PLAYLIST, group = "Your playlists", play = LIST))
            }
            parent == "lists" -> lists.filter { it.entries.isNotEmpty() }.take(MAX).map {
                folder("pl:${it.id}", it.name, count(it.entries.size), AutoArt.playlist(it.id), type = MediaMetadata.MEDIA_TYPE_PLAYLIST, play = LIST)
            }
            parent == "library" -> listOf(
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
                actions(parent, a.songs.size, ctx) + albums + a.songs.take(MAX).map { songItem(it, parent, "Songs") }
            }
            parent == "mixes" -> mixes(ctx, lib)
            parent == "radios" -> radioList().map { radioItem(it) }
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

    /** The Mixes tab: your own mixes (played at once), then Deezer's mixes by genre. */
    private suspend fun mixes(ctx: Context, lib: Library): List<MediaItem> = buildList {
        for (m in Library.MIXES) {
            val songs = m.songs(lib)
            if (songs.size >= 3) add(action("mix:${m.kind}", m.name, m.sub, songs.firstOrNull()?.let { AutoArt.song(it.uri) }, "Your mixes"))
        }
        if (!Online.supported) return@buildList
        for (d in com.musicflow.play.online.Eras.DECADES.reversed())
            add(folder("era:${d.year}", d.title, "${com.musicflow.play.online.Eras.kindsOf(d).size} styles", AutoArt.icon(ctx, R.drawable.ic_auto_mixes), group = "Decades", browse = GRID))
        if (!online(ctx)) { add(offline()); return@buildList }
        val genres = try { Cache.get("dz:mixes", 6 * 3600_000L) { Deezer.mixes() } } catch (e: Exception) { emptyList() }
        for ((g, list) in genres) add(folder("dzg:" + AutoArt.b64(g), g, "${list.size} mixes", AutoArt.web(list.first().cover), group = "Mixes by genre", play = GRID))
    }

    private suspend fun genreMixes(ctx: Context, genre: String): List<MediaItem> {
        if (!online(ctx)) return listOf(offline())
        val genres = try { Cache.get("dz:mixes", 6 * 3600_000L) { Deezer.mixes() } } catch (e: Exception) { emptyList() }
        return genres.firstOrNull { it.first == genre }?.second.orEmpty().map { action("dzmix:${it.id}", it.title, "Mix · $genre", AutoArt.web(it.cover)) }
    }

    /** The songs of a list, by its id (also what "Shuffle" and "Play all" play). Null: not a list of songs. */
    suspend fun songsOf(id: String): List<Song>? {
        val lib = Td.repo.library.value
        return when {
            id == "favorites" -> lib.favorites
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
        id.startsWith("gen:") || id.startsWith("radio:") || id in setOf("favorites", "played", "top", "recent", "songs", "downloaded")

    /** The songs to play for what was tapped in Auto. Null: not one of Auto's ids. */
    suspend fun pick(id: String): Pick? {
        val lib = Td.repo.library.value
        fun items(l: List<Song>) = l.take(MAX).map { Items.of(it) }
        return when {
            id.startsWith("radio:") -> com.musicflow.play.online.Radios.known(AutoArt.unb64(id.removePrefix("radio:")))?.let { st ->
                com.musicflow.play.online.Radios.played(st)
                Pick(listOf(radioPlayable(st)))
            }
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
            else -> songsOf(id)?.takeIf { it.isNotEmpty() }?.let { Pick(items(it), 0, 0L, if (id.startsWith("mix:") || id.startsWith("dzmix:") || id.startsWith("eraf:")) false else null) }
        }
    }

    private fun single(lib: Library, uri: String): MediaItem? =
        lib.byUri[uri]?.let { Items.of(it) } ?: com.musicflow.play.online.Remote.parse(uri)?.let { Items.of(it.asSong()) }

    /** iRadio's radios for Auto: the favorites, then the last ones played. */
    private fun radioList(): List<com.musicflow.play.online.Radios.Station> {
        val favs = com.musicflow.play.online.Radios.favorites()
        return (favs + com.musicflow.play.online.Radios.recent().filter { r -> favs.none { it.url == r.url } }).take(40)
    }

    private fun radioItem(s: com.musicflow.play.online.Radios.Station): MediaItem =
        MediaItem.Builder().setMediaId("radio:" + AutoArt.b64(s.id.ifEmpty { s.url })).setMediaMetadata(MediaMetadata.Builder()
            .setTitle(s.name).setSubtitle(s.line.ifEmpty { null }).setArtist(s.country.ifEmpty { null }).setArtworkUri(AutoArt.web(s.favicon))
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()).build()

    /** The radio itself for the player, with a cover Auto can show. */
    private fun radioPlayable(s: com.musicflow.play.online.Radios.Station): MediaItem {
        val it = Items.radio(s)
        return it.buildUpon().setMediaMetadata(it.mediaMetadata.buildUpon().setArtworkUri(AutoArt.web(s.favicon)).build()).build()
    }

    /** One item of Auto, by id (Auto asks for it at times). */
    fun item(id: String): MediaItem? {
        if (id.startsWith("radio:")) return com.musicflow.play.online.Radios.known(AutoArt.unb64(id.removePrefix("radio:")))?.let { radioItem(it) }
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
        lib.artists.filter { Library.fold(it.name).contains(f) }.take(5)
            .forEach { out.add(folder("ar:" + AutoArt.b64(it.key), it.name, count(it.songs.size), AutoArt.artist(it.key), MediaMetadata.MEDIA_TYPE_ARTIST, group = "Artists", play = LIST)) }
        lib.albums.filter { Library.fold(it.title).contains(f) }.take(5)
            .forEach { out.add(folder("al:" + AutoArt.b64(it.key), it.title, it.artist, AutoArt.album(it.key), MediaMetadata.MEDIA_TYPE_ALBUM, group = "Albums", play = LIST)) }
        val songs = lib.search(q).take(50)
        songs.forEach { out.add(songItem(it, "q:$q", "Songs")) }
        // Few songs on the phone: the ones online too (they play from the internet).
        if (songs.size < 10 && Online.supported && online(ctx)) try {
            webSongs(lib, q).filter { s -> songs.none { it.uri == s.uri } }.take(15).forEach { out.add(songItem(it, "web:$q", "Online")) }
        } catch (e: Exception) { }
        return out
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
            return of(lib.favorites, true)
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
    private val noise = Regex("[^\\p{L}\\p{N}]+")
    private fun ownKey(title: String, artist: String) =
        Library.fold(LyricsStore.cleanTitle(title)).replace(noise, "") + "|" + Library.fold(Library.splitArtists(artist).firstOrNull() ?: artist).replace(noise, "")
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
