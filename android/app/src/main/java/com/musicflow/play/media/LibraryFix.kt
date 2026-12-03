package com.musicflow.play.media

import android.content.Context
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.online.Deezer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The whole library fixed at once, in the background, with its progress and a Stop button (Settings → Library):
 * albums (name, album artist, year, genre, track numbers), the albums' original covers, a cover for the songs that
 * have none, and synced lyrics. One task at a time; what is written goes into the files themselves.
 */
object LibraryFix {
    enum class Task(val label: String) {
        ALBUMS("Fixing the albums"),
        ORIGINAL_COVERS("Putting the albums' original covers"),
        MISSING_COVERS("Adding the missing covers"),
        LYRICS("Syncing the lyrics"),
        CHECK_ALL("Checking every song"),
        REPLACE("Replacing the covers and info"),
    }

    data class State(
        val task: Task? = null, val running: Boolean = false, val done: Int = 0, val total: Int = 0,
        /** Songs changed (or lyrics found). */
        val changed: Int = 0,
        /** Nothing found online for them. */
        val notFound: Int = 0,
        /** Android refused to change the file. */
        val failed: Int = 0,
    )

    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** The library's rows, read once per task (reading them for each song was slow with a big library). */
    private var rows: Map<Long, com.musicflow.play.data.TrackRow>? = null

    val running get() = job?.isActive == true

    fun stop() { job?.cancel(); state.value = state.value.copy(running = false) }

    fun start(ctx: Context, task: Task, songs: List<Song>) {
        if (running) return
        val app = ctx.applicationContext
        val list = songs.filter { !com.musicflow.play.online.Remote.isRemote(it.uri) }
        rows = null
        job = scope.launch {
            state.value = State(task, true, 0, if (task == Task.LYRICS || task == Task.MISSING_COVERS || task == Task.CHECK_ALL || task == Task.REPLACE) list.size else albums(list).size)
            try {
                when (task) {
                    Task.ALBUMS -> fixAlbums(app, list)
                    Task.ORIGINAL_COVERS -> albumCovers(app, list, onlyMissing = false)
                    Task.MISSING_COVERS -> albumCovers(app, list, onlyMissing = true)
                    Task.LYRICS -> syncLyrics(app, list)
                    Task.CHECK_ALL -> checkAll(app, list)
                    Task.REPLACE -> replaceAll(app, list)
                }
            } finally {
                state.value = state.value.copy(running = false)
                Td.repo.scanNow()
            }
        }
    }

    private fun key(s: String) = Library.fold(LyricsStore.cleanTitle(s)).replace(Regex("""[^\p{L}\p{N}]"""), "")

    /** The songs by album (name and album artist), the songs without an album left out. */
    private fun albums(songs: List<Song>): List<List<Song>> =
        songs.filter { it.album.isNotBlank() && Library.fold(it.album) != "tunedrift" }
            .groupBy { Library.fold(it.album) + "|" + Library.fold(it.albumArtist.ifBlank { it.mainArtist }) }.values.toList()

    private fun step(changed: Int = 0, notFound: Int = 0, failed: Int = 0) {
        val s = state.value
        state.value = s.copy(done = s.done + 1, changed = s.changed + changed, notFound = s.notFound + notFound, failed = s.failed + failed)
    }

    /** Writes into a song, and the library follows. False when Android refused. */
    private suspend fun write(ctx: Context, s: Song, e: TagEdit): Boolean {
        return when (Tags.write(ctx, s, e)) {
            is TagResult.Ok -> {
                (rows ?: Td.db.tracks().rows().associateBy { it.id }.also { rows = it })[s.id]?.let { row ->
                    Td.repo.updateRow(row.copy(title = e.title, artist = e.artist, album = e.album, albumArtist = e.albumArtist,
                        genre = e.genre, year = e.year.toIntOrNull() ?: 0, trackNo = e.track.filter { it.isDigit() }.toIntOrNull() ?: 0))
                }
                if (e.cover != null) Artwork.forget(s.uri)
                true
            }
            else -> false
        }
    }

    /** Album, album artist, year, genre and track numbers from the album found online (most of its songs on it). */
    private suspend fun fixAlbums(ctx: Context, songs: List<Song>) {
        for (group in albums(songs)) {
            if (!scope.isActive || job?.isActive != true) return
            val first = group.first()
            val found = try {
                Deezer.searchAlbums(AlbumNames.short(first.album), first.albumArtist.ifBlank { first.mainArtist }).take(3)
                    .mapNotNull { a -> try { Deezer.album(a.id) } catch (e: Exception) { null } }
                    .maxByOrNull { a -> group.count { s -> a.tracks.any { key(it.title) == key(s.title) } } }
            } catch (e: Exception) { null }
            val matched = found?.let { a -> group.count { s -> a.tracks.any { key(it.title) == key(s.title) } } } ?: 0
            if (found == null || matched == 0 || matched * 2 < group.size) { step(notFound = group.size); delay(150); continue }
            val name = AlbumNames.written(found.title)
            var changed = 0; var failed = 0
            for (s in group) {
                val hit = found.tracks.firstOrNull { key(it.title) == key(s.title) } ?: continue
                val old = Tags.read(ctx, s)
                val ed = old.copy(album = name, albumArtist = found.artist.ifBlank { old.albumArtist }, year = found.year.ifBlank { old.year },
                    genre = found.genre.ifBlank { old.genre }, track = if (hit.trackNo > 0) "${hit.trackNo}" else old.track, lyrics = null)
                if (ed == old.copy(lyrics = null)) continue
                if (write(ctx, s, ed)) changed++ else failed++
            }
            step(changed = changed, failed = failed)
            delay(150)
        }
    }

    /**
     * The album's original cover (HD) written into its songs: every song ([onlyMissing] false), or only the ones that
     * have none. A song without an album gets the cover of the song itself.
     */
    private suspend fun albumCovers(ctx: Context, songs: List<Song>, onlyMissing: Boolean) {
        val byAlbum = HashMap<String, ByteArray?>()
        val ordered = if (onlyMissing) songs else albums(songs).flatten()
        var lastAlbum = ""
        var changed = 0; var notFound = 0; var failed = 0
        for (s in ordered) {
            if (job?.isActive != true) return
            val albumKey = Library.fold(s.album) + "|" + Library.fold(s.albumArtist.ifBlank { s.mainArtist })
            if (!onlyMissing && albumKey != lastAlbum && lastAlbum.isNotEmpty()) { step(changed, notFound, failed); changed = 0; notFound = 0; failed = 0 }
            lastAlbum = albumKey
            if (onlyMissing && Artwork.hasOwnCover(ctx, s.uri, s.path)) { if (onlyMissing) step(); continue }
            val cover = byAlbum.getOrPut(albumKey) {
                if (s.album.isNotBlank()) Covers.albumBytes(ctx, s.album, s.albumArtist.ifBlank { s.mainArtist }) else null
            } ?: Covers.bytes(ctx, s.title, s.artist, s.album, (s.durationMs / 1000).toInt())
            if (cover == null) { if (onlyMissing) step(notFound = 1) else notFound++; continue }
            val ok = write(ctx, s, Tags.read(ctx, s).copy(lyrics = null, cover = cover))
            if (onlyMissing) step(changed = if (ok) 1 else 0, failed = if (ok) 0 else 1) else if (ok) changed++ else failed++
        }
        if (!onlyMissing && lastAlbum.isNotEmpty()) step(changed, notFound, failed)
    }

    /** Synced lyrics (LRCLIB) for every song that has none yet, kept by the app and next to the song (.lrc). */
    private suspend fun syncLyrics(ctx: Context, songs: List<Song>) {
        for (s in songs) {
            if (job?.isActive != true) return
            val have = try { LyricsStore.local(ctx, s) } catch (e: Exception) { null }
            if (have != null && have.synced) { step(); continue }
            val found = try { LyricsStore.online(s).firstOrNull { it.synced || (have == null && !Td.prefs.lyricsSyncedOnly.value) } } catch (e: Exception) { null }
            if (found == null) { step(notFound = 1); continue }
            try { LyricsStore.save(ctx, s, found, Td.prefs.dlLrcFile.value) } catch (e: Exception) { }
            // Also inside the file itself, so other apps show them.
            try { Tags.write(ctx, s, Tags.read(ctx, s).copy(lyrics = found.toLrc())) } catch (e: Throwable) { }
            step(changed = 1)
            delay(80)
        }
    }
    /**
     * Every song gets the cover of the source chosen (Spotify, YouTube Music, iTunes, Deezer), written into the file
     * even when it already has one, and its info filled from the same source: only the empty fields, or every field
     * ("Replace every field"). What the source does not say (genre, year…) is completed from Deezer. Only the same
     * song is used (title, artist, length), so a song is never given another one's cover.
     */
    private suspend fun replaceAll(ctx: Context, songs: List<Song>) {
        val p = Td.prefs
        val src = p.replaceSource.value
        val all = p.replaceFields.value == "all"
        val order = listOf(src) + (if (p.replaceFallback.value) CoverSources.ALL.filter { it != src } else emptyList())
        val pictures = HashMap<String, ByteArray?>()
        // Songs not found while a source was resting (asked too often): looked for again at the end.
        val later = ArrayList<Song>()
        var second = false
        var queue: List<Song> = songs
        while (true) {
        for (s in queue) {
            if (job?.isActive != true) return
            val old = try { Tags.read(ctx, s) } catch (e: Throwable) { step(failed = 1); continue }
            val sec = (s.durationMs / 1000).toInt()
            // The file's title and artist, else the library's (file name, folder…).
            val title = old.title.ifBlank { s.title }
            val artist = old.artist.ifBlank { s.artist }
            var f: Found? = null
            if (second) for (o in order) { val w = CoverSources.restLeft(o); if (w > 0) delay(minOf(w, 65_000L)) }
            for (o in order) {
                f = try { CoverSources.find(o, title, artist, old.album, sec) } catch (e: Throwable) { null }
                if (f != null) break
            }
            val hit = f
            if (hit == null && !second && order.any { CoverSources.resting(it) }) { later += s; continue }
            if (hit == null) { step(notFound = 1); delay(60); continue }
            // What the source does not have (YouTube has no album, Spotify no genre…): from Deezer.
            val more = if (hit.source != "deezer" && (hit.album.isBlank() || hit.year.isBlank() || hit.genre.isBlank() || hit.trackNo == 0))
                try { CoverSources.find("deezer", hit.title, hit.artist, hit.album.ifBlank { old.album }, sec) } catch (e: Throwable) { null } else null
            fun pick(mine: String, theirs: String, extra: String?): String {
                val found = theirs.ifBlank { extra.orEmpty() }.trim()
                return if (all) found.ifBlank { mine } else mine.ifBlank { found }
            }
            val album = pick(old.album, AlbumNames.written(hit.album), more?.album?.let { AlbumNames.written(it) })
            val track = (if (hit.trackNo > 0) hit.trackNo else more?.trackNo ?: 0).let { if (it > 0) "$it" else "" }
            val cover = pictures.getOrPut(hit.cover) { try { CoverSources.image(hit.cover) } catch (e: Throwable) { null } }
                ?: more?.cover?.let { u -> pictures.getOrPut(u) { try { CoverSources.image(u) } catch (e: Throwable) { null } } }
            val ed = old.copy(
                title = pick(old.title, hit.title, null), artist = pick(old.artist, hit.artist, null), album = album,
                albumArtist = pick(old.albumArtist, hit.albumArtist, more?.albumArtist),
                year = pick(old.year, hit.year, more?.year), genre = pick(old.genre, hit.genre, more?.genre),
                track = pick(old.track, track, null), lyrics = null, cover = cover)
            if (cover == null && ed == old.copy(lyrics = null)) { step(notFound = 1); continue }
            val ok = write(ctx, s, ed)
            step(changed = if (ok) 1 else 0, failed = if (ok) 0 else 1)
            delay(80)
        }
        if (second || later.isEmpty()) return
        second = true; queue = later.toList()
        }
    }

    /**
     * Every song checked: the ones without a cover, album, album artist, year, genre, track number or lyrics in the
     * file get what is missing (Deezer for the info, the app's cover search, LRCLIB for the lyrics), written into
     * the file. What the song already has is kept.
     */
    private suspend fun checkAll(ctx: Context, songs: List<Song>) {
        for (s in songs) {
            if (job?.isActive != true) return
            val old = try { Tags.read(ctx, s) } catch (e: Throwable) { step(failed = 1); continue }
            val hasCover = try { Artwork.hasOwnCover(ctx, s.uri, s.path) } catch (e: Throwable) { true }
            val needInfo = old.album.isBlank() || old.albumArtist.isBlank() || old.year.isBlank() || old.genre.isBlank() || old.track.isBlank()
            val needLyrics = old.lyrics.isNullOrBlank()
            if (hasCover && !needInfo && !needLyrics) { step(); continue }
            val sec = (s.durationMs / 1000).toInt()
            val dz = if (needInfo) try { Deezer.searchTracks(old.title, old.artist, sec).firstOrNull { it.sure }?.let { Deezer.full(it) } } catch (e: Throwable) { null } else null
            var ed = old
            if (dz != null) ed = ed.copy(
                album = old.album.ifBlank { AlbumNames.written(dz.album) },
                albumArtist = old.albumArtist.ifBlank { dz.albumArtist },
                year = old.year.ifBlank { dz.year }, genre = old.genre.ifBlank { dz.genre },
                track = old.track.ifBlank { if (dz.trackNo > 0) "${dz.trackNo}" else "" })
            val cover = if (hasCover) null else try {
                (if (ed.album.isNotBlank()) Covers.albumBytes(ctx, ed.album, ed.albumArtist.ifBlank { s.mainArtist }) else null)
                    ?: Covers.bytes(ctx, ed.title, ed.artist, ed.album, sec)
            } catch (e: Throwable) { null }
            val lyrics = if (!needLyrics) null else try {
                (LyricsStore.local(ctx, s) ?: LyricsStore.online(s).firstOrNull { it.synced || !Td.prefs.lyricsSyncedOnly.value })?.toLrc()
            } catch (e: Throwable) { null }
            ed = ed.copy(lyrics = lyrics, cover = cover)
            if (ed == old.copy(lyrics = null)) { step(notFound = 1); continue }
            val ok = write(ctx, s, ed)
            step(changed = if (ok) 1 else 0, failed = if (ok) 0 else 1)
            delay(80)
        }
    }
}
