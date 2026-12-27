package com.musicflow.play.online

import android.net.Uri
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * A song of an imported playlist that is not on the phone. It is kept in the playlist itself, as an address
 * ("tdstream://song?…") in place of a file: the playlist keeps the order of the source, shows the cover, plays the
 * song from the internet (see PlaybackService's resolver) and swaps in the file once it is downloaded.
 */
data class RemoteTrack(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Int = 0,
    val cover: String = "",
    /** The id at the source ("sp:spotify:track:…", "dz:…", a YouTube address…), to know it again at the next sync. */
    val id: String = "",
    /** A direct address of the sound (a computer's Tunedrift), or a YouTube page. */
    val url: String = "",
    /** The file's extension, for a song copied from a computer. */
    val ext: String = "",
) {
    val uri: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        Uri.Builder().scheme(SCHEME).authority("song")
            .appendQueryParameter("t", title).appendQueryParameter("a", artist)
            .apply {
                if (album.isNotEmpty()) appendQueryParameter("al", album)
                if (durationSec > 0) appendQueryParameter("d", durationSec.toString())
                if (cover.isNotEmpty()) appendQueryParameter("c", cover)
                if (id.isNotEmpty()) appendQueryParameter("id", id)
                if (url.isNotEmpty()) appendQueryParameter("u", url)
                if (ext.isNotEmpty()) appendQueryParameter("x", ext)
            }.build().toString()
    }

    /** Same song, whatever the source wrote around it. Worked out once. */
    val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) { Remote.key(title, artist) }

    fun toOnline() = OnlineSong(id.ifEmpty { "rt:" + key }, title, artist, album, durationSec, cover,
        url = if (id.startsWith("pc:") || url.contains("youtu")) url else "", ext = ext, ref = uri)

    /** As a song of the library, for the screens that show songs (the uri is the tdstream address). */
    fun asSong(): Song = Song(uri.hashCode().toLong(), uri, "", title, artist, album, "", "", 0, 0, durationSec * 1000L, "", "", 0, 0, false, 0, 0, 0)

    companion object {
        const val SCHEME = "tdstream"

        fun of(s: OnlineSong) = RemoteTrack(s.title, s.artist, s.album, s.durationSec, s.cover, s.id, s.url, s.ext)
    }
}

object Remote {
    fun isRemote(uri: String?) = uri != null && uri.startsWith(RemoteTrack.SCHEME + "://")

    /** The addresses already read: the lists ask for the same ones again and again (each row, each download step). */
    private val parsed = android.util.LruCache<String, RemoteTrack>(8000)

    fun parse(uri: String?): RemoteTrack? {
        if (uri == null || !isRemote(uri)) return null
        return parsed.get(uri) ?: read(uri)?.also { parsed.put(uri, it) }
    }

    private fun read(uri: String): RemoteTrack? {
        return try {
            val u = Uri.parse(uri)
            RemoteTrack(
                title = u.getQueryParameter("t").orEmpty(), artist = u.getQueryParameter("a").orEmpty(),
                album = u.getQueryParameter("al").orEmpty(), durationSec = u.getQueryParameter("d")?.toIntOrNull() ?: 0,
                cover = u.getQueryParameter("c").orEmpty(), id = u.getQueryParameter("id").orEmpty(), url = u.getQueryParameter("u").orEmpty(), ext = u.getQueryParameter("x").orEmpty(),
            )
        } catch (e: Exception) { null }
    }

    fun key(title: String, artist: String): String {
        val t = Library.compact(com.musicflow.play.media.LyricsStore.cleanTitle(title))
        val a = Library.compact(Library.mainArtistOf(artist))
        return "$a|$t"
    }

    /** The songs of the phone by title and artist, to find the ones of a playlist quickly (big libraries too). */
    class LocalIndex(lib: Library) {
        private val byKey = HashMap<String, Song>()
        private val byTitle = HashMap<String, MutableList<Song>>()
        init {
            for (s in lib.songs) {
                byKey.putIfAbsent(key(s.title, s.artist), s)
                byTitle.getOrPut(Library.fold(s.title)) { ArrayList() }.add(s)
            }
        }
        private val same = com.musicflow.play.data.SameSong.of(lib)
        /** [sec]: the length of the song wanted (0: not known). */
        fun find(title: String, artist: String, sec: Int = 0): Song? {
            same.find(title, artist, sec)?.let { return it }
            byKey[key(title, artist)]?.let { return it }
            val ta = Library.fold(Library.mainArtistOf(artist))
            return byTitle[Library.fold(title)]?.firstOrNull { ta.isEmpty() || Library.fold(it.artist).contains(ta) }
        }
    }

    /** The address of the sound of a song of a playlist (asked when the player reaches it). */
    suspend fun streamUrl(t: RemoteTrack): String = direct(t) ?: sound(t).url

    /** A song of a computer: its own address, nothing to look for. */
    fun direct(t: RemoteTrack): String? = t.url.takeIf { t.id.startsWith("pc:") && it.startsWith("http") }

    suspend fun sound(t: RemoteTrack): Sounds.Sound = Online.sound(t.title, t.artist, t.durationSec, page(t))

    /** Made ready before its turn (see Online.ready). */
    suspend fun ready(t: RemoteTrack) { if (direct(t) == null) Online.ready(t.title, t.artist, t.durationSec, page(t)) }

    /** Its address was refused: a fresh one is asked the next time. */
    fun forget(t: RemoteTrack) = Online.forgetStream(t.title, t.artist, page(t))

    private fun page(t: RemoteTrack) = if (t.url.contains("youtu")) t.url else ""

    // ---------------------------------------------------------------- covers

    private val coverHttp get() = Online.http

    /**
     * Songs without a cover get one: Spotify's own (its "oEmbed" page answers without an account), otherwise the
     * album found on Deezer (its album name too).
     */
    suspend fun withCovers(tracks: List<OnlineSong>, progress: (Int) -> Unit = {}): List<OnlineSong> = coroutineScope {
        val gate = Semaphore(6)
        var done = 0
        tracks.map { t ->
            async(Dispatchers.IO) {
                if (t.cover.isNotEmpty()) return@async t
                gate.withPermit {
                    val r = try { cover(t) } catch (e: Exception) { t }
                    synchronized(this@Remote) { done++ }
                    progress(done)
                    r
                }
            }
        }.awaitAll()
    }

    private suspend fun cover(t: OnlineSong): OnlineSong {
        val sp = Regex("""spotify:track:([A-Za-z0-9]{10,})""").find(t.id)?.groupValues?.get(1)
        if (sp != null) {
            val url = try {
                coverHttp.newCall(okhttp3.Request.Builder().url("https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F$sp").build()).execute().use { r ->
                    if (r.isSuccessful) JSONObject(r.body!!.string()).optString("thumbnail_url") else ""
                }
            } catch (e: Exception) { "" }
            if (url.startsWith("https://")) {
                if (t.album.isNotEmpty()) return t.copy(cover = url)
                val dz = deezer(t)
                return t.copy(cover = url, album = dz?.album.orEmpty())
            }
        }
        // Otherwise the app's shared cover search (the same as for the songs of the phone).
        val url = com.musicflow.play.media.Covers.url(t.title, t.artist, t.album, t.durationSec)
        return if (url.isNotEmpty()) t.copy(cover = url) else t
    }

    private suspend fun deezer(t: OnlineSong): Deezer.Track? = try {
        Deezer.searchTracks(t.title, t.artist, t.durationSec).firstOrNull { it.sure }
            ?: Deezer.searchTracks(t.title, t.artist, 0).firstOrNull { Deezer.same(it, t.title, t.artist, 0) }
    } catch (e: Exception) { null }
}

/**
 * Playlists that follow their source (a Spotify, Deezer or YouTube playlist, a Spotify account's list…): they show in
 * the library with their covers, play from the internet in order, download in full, and are synced again.
 */
object Dynamic {
    data class SyncResult(val added: Int, val removed: Int, val total: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    /** Playlist ids being synced now (the screens show it). */
    val syncing = MutableStateFlow<Set<Long>>(emptySet())

    fun isDynamic(source: String) = source.isNotEmpty() && !source.startsWith("pc:") && !source.startsWith("friend:") &&
        source != com.musicflow.play.data.Repo.LATER && source != Releases.SOURCE && !DailyMix.isDaily(source) && !source.startsWith(com.musicflow.play.data.SmartRules.PREFIX)

    fun coverOf(id: Long): String = Td.prefs.sp.getString("dyn_cover:$id", "").orEmpty()
    fun syncedAt(id: Long): Long = Td.prefs.sp.getLong("dyn_synced:$id", 0L)
    fun autoDownload(id: Long): Boolean = Td.prefs.sp.getBoolean("dyn_autodl:$id", false)
    fun setAutoDownload(id: Long, on: Boolean) { Td.prefs.sp.edit().putBoolean("dyn_autodl:$id", on).apply() }
    private fun mark(id: Long, cover: String) {
        val e = Td.prefs.sp.edit().putLong("dyn_synced:$id", System.currentTimeMillis())
        if (cover.isNotEmpty()) e.putString("dyn_cover:$id", cover)
        e.apply()
    }

    /** The index of the library is long to build with thousands of songs: kept until the library changes. */
    @Volatile private var lastIndex: Pair<com.musicflow.play.data.Library, Remote.LocalIndex>? = null
    private fun localIndex(lib: com.musicflow.play.data.Library): Remote.LocalIndex =
        lastIndex?.takeIf { it.first === lib }?.second ?: Remote.LocalIndex(lib).also { lastIndex = lib to it }

    /** The playlist's order: the songs on the phone by their file, the others by their tdstream address. */
    private fun uris(tracks: List<OnlineSong>, keep: Map<String, String>): List<String> {
        val index = localIndex(Td.repo.library.value)
        return tracks.map { t ->
            index.find(t.title, t.artist, t.durationSec)?.uri ?: keep[Remote.key(t.title, t.artist)] ?: RemoteTrack.of(t).uri
        }.distinct()
    }

    /** A new playlist from an import. [download] also downloads every song that is not on the phone. */
    suspend fun create(p: ImportPreview, name: String, download: Boolean): Pair<Long, Int> = withContext(Dispatchers.IO) {
        var fresh = false
        val made = lock.withLock {
            val existing = if (p.source.isNotEmpty()) Td.db.playlists().bySource(p.source) else null
            if (existing != null) return@withLock existing.id to apply(existing.id, p).added
            fresh = true
            val list = uris(p.tracks, emptyMap())
            val id = Td.repo.createPlaylist(name, list, p.source)
            mark(id, p.cover)
            id to list.count { Remote.isRemote(it) }
        }
        // Outside the lock: downloadMissing takes it too (relink). Inside, it waited for itself for ever, and every
        // playlist added or synced after that waited as well, until the app was restarted.
        if (download) { if (fresh) setAutoDownload(made.first, true); downloadMissing(made.first) }
        if (fresh) fillCovers(made.first)
        made
    }

    /**
     * A playlist of an account, added at once: it is there (name, cover) before its songs are read, see [fill].
     * Returns its id, and whether it is new (false: it was already in the app).
     */
    suspend fun start(source: String, name: String, cover: String): Pair<Long, Boolean> = withContext(Dispatchers.IO) {
        lock.withLock {
            Td.db.playlists().bySource(source)?.let { return@withLock it.id to false }
            val id = Td.repo.createPlaylist(name, source = source)
            // Not synced by itself meanwhile; if the app is closed before the songs are read, the next sync reads them.
            val e = Td.prefs.sp.edit().putLong("dyn_tried:$id", System.currentTimeMillis())
            if (cover.isNotEmpty()) e.putString("dyn_cover:$id", cover)
            e.apply()
            id to true
        }
    }

    /**
     * The songs of a playlist just added with [start]. [read] gives its first songs to the function it receives as soon
     * as they come: they show and play while the rest is read. Goes on if the screen is left. Nothing could be read:
     * the empty playlist is taken away. Gives the number of songs that play from the internet.
     */
    fun fill(id: Long, read: suspend (onPart: suspend (ImportPreview) -> Unit) -> ImportPreview): kotlinx.coroutines.Deferred<Int> = scope.async {
        syncing.update { it + id }
        try {
            // Deleted meanwhile by the person: nothing is written.
            suspend fun put(p: ImportPreview) = lock.withLock { if (Td.db.playlists().playlist(id) != null) apply(id, p) }
            val p = read { part -> put(part.copy(complete = false)) }
            put(p)
            noteRead(id, p)
            fillCovers(id)
            Td.db.playlists().items(id).count { Remote.isRemote(it.uri) }
        } catch (e: Exception) {
            if (Td.db.playlists().items(id).isEmpty()) Td.db.playlists().remove(id)
            else Td.prefs.sp.edit().putString("dyn_err:$id", e.message ?: "Some songs could not be read.").apply()
            throw e
        } finally { syncing.update { it - id } }
    }

    /** After a reading: no error left, or a word when the source stopped before the end. */
    private fun noteRead(id: Long, p: ImportPreview) {
        val e = Td.prefs.sp.edit().remove("dyn_gone:$id")
        if (p.complete) e.remove("dyn_err:$id") else e.putString("dyn_err:$id", "only a part of the list could be read. No song was removed; sync again to get the rest.")
        e.apply()
    }

    /** The songs of the playlist still without a cover get one, in the background. */
    fun fillCovers(id: Long) {
        scope.launch {
            val missing = Td.db.playlists().items(id).mapNotNull { Remote.parse(it.uri) }.filter { it.cover.isEmpty() }
            if (missing.isEmpty()) return@launch
            // By pieces, so the covers show while the rest is looked for.
            for (part in missing.chunked(24)) {
                val found = Remote.withCovers(part.map { it.toOnline() })
                val swap = HashMap<String, String>()
                part.zip(found).forEach { (t, f) -> if (f.cover.isNotEmpty()) swap[t.uri] = t.copy(cover = f.cover, album = t.album.ifEmpty { f.album }).uri }
                if (swap.isEmpty()) continue
                lock.withLock { Td.db.playlists().swapUris(id, swap) }
            }
        }
    }

    /**
     * The songs of the playlists that play from the internet but are now on the phone (downloaded for another list,
     * copied from the computer…) use the phone's file: no second download, and they play without a connection.
     */
    suspend fun relink() = withContext(Dispatchers.IO) {
        val lib = Td.repo.library.value
        if (lib.songs.isEmpty()) return@withContext
        val index = com.musicflow.play.data.SameSong.of(lib)
        lock.withLock {
            for (row in Td.db.playlists().all()) {
                val now = Td.db.playlists().items(row.id).map { it.uri }
                val linked = now.map { u -> Remote.parse(u)?.let { t -> index.find(t.title, t.artist, t.durationSec)?.uri } ?: u }.distinct()
                if (linked != now) Td.db.playlists().setItems(row.id, linked)
            }
        }
    }

    /**
     * The songs of the playlist that are not on the phone, downloaded (each takes its place once done).
     * [byItself]: nobody asked for it now, so the songs the person deleted stay deleted.
     */
    suspend fun downloadMissing(id: Long, byItself: Boolean = false): Int {
        relink()
        val deleted = if (byItself) Td.prefs.deletedSongs.value else emptySet()
        val items = Td.db.playlists().items(id).map { it.uri }
        val busy = Online.queue.value.filter { it.state == "queued" || it.state == "working" }.map { it.song.ref }.toSet()
        val todo = items.withIndex().mapNotNull { (i, u) -> Remote.parse(u)?.let { i to it } }.filter { it.second.uri !in busy && it.second.key !in deleted }
        val missing = todo.map { it.second.toOnline() }
        // Their places in the playlist: used to number the songs in its order when that option is on.
        Online.download(missing, id, todo.map { it.first })
        return missing.size
    }

    /** Reads the source again: new songs are added in their place, removed ones go, the downloaded files stay. */
    suspend fun sync(id: Long): SyncResult = withContext(Dispatchers.IO) {
        val row = Td.db.playlists().playlist(id) ?: throw Exception("This playlist no longer exists.")
        if (!isDynamic(row.source)) throw Exception("This playlist was not imported from a link.")
        syncing.update { it + id }
        try {
            val p = Importer.refetch(row.source)
            if (p.tracks.isEmpty()) throw Exception("The source showed no song: the playlist is kept as it is.")
            val r = lock.withLock { apply(id, p) }
            noteRead(id, p)
            if (autoDownload(id) && r.added > 0) downloadMissing(id, byItself = true)
            fillCovers(id)
            r
        } catch (e: Exception) {
            Td.prefs.sp.edit().putString("dyn_err:$id", e.message ?: "The sync did not work.").putBoolean("dyn_gone:$id", looksGone(e)).apply()
            throw e
        } finally { syncing.update { it - id } }
    }

    private suspend fun apply(id: Long, p: ImportPreview): SyncResult {
        val before = Td.db.playlists().items(id).map { it.uri }
        val lib = Td.repo.library.value
        // What is already there, by song: a downloaded song keeps its file even if its title is written differently.
        val keep = HashMap<String, String>()
        for (u in before) {
            val r = Remote.parse(u)
            if (r != null) keep[r.key] = u
            else lib.byUri[u]?.let { s -> keep[Remote.key(s.title, s.artist)] = u }
        }
        // Read only in part (the connection dropped, the source stopped): the new songs are added, none is taken away.
        val after = uris(p.tracks, keep).let { got -> if (p.complete) got else (before + got).distinct() }
        val beforeKeys = before.mapNotNull { u -> Remote.parse(u)?.key ?: lib.byUri[u]?.let { Remote.key(it.title, it.artist) } }.toSet()
        val afterKeys = p.tracks.map { Remote.key(it.title, it.artist) }.toSet()
        // Nothing new: nothing is written (each writing made every list be worked out again).
        if (after != before) Td.db.playlists().setItems(id, after)
        mark(id, p.cover)
        // Spotify playlists imported before 3.6.3 could be named after the web player's side panel ("Your Library"):
        // they get their real name back at the next sync. A name the person chose stays.
        val now = Td.repo.playlists.value.firstOrNull { it.id == id }?.name.orEmpty()
        if (now.equals("Your Library", true) && p.name.isNotBlank() && !p.name.equals("Your Library", true) && p.name != "Playlist") Td.repo.renamePlaylist(id, p.name)
        return SyncResult((afterKeys - beforeKeys).size, if (p.complete) (beforeKeys - afterKeys).size else 0, after.size)
    }

    /** The last time a sync was tried (worked or not): a failed one is not tried again at once. */
    private fun triedAt(id: Long): Long = Td.prefs.sp.getLong("dyn_tried:$id", 0L)
    /** Why the last sync of this playlist did not work ("" when it worked). */
    fun lastError(id: Long): String = Td.prefs.sp.getString("dyn_err:$id", "").orEmpty()

    /** The source is gone (deleted, made private, empty): the playlist is kept as it is and no longer synced by itself. */
    fun sourceGone(id: Long): Boolean = Td.prefs.sp.getBoolean("dyn_gone:$id", false)

    private fun looksGone(e: Exception): Boolean {
        val m = (e.message ?: "").lowercase()
        // No connection is not "gone": the source is tried again later.
        if (e is java.io.IOException || "connection" in m || "timeout" in m || "unable to resolve" in m) return false
        return listOf("404", "410", "not found", "no longer", "private", "deleted", "unavailable", "does not exist", "showed no song").any { it in m }
    }
    /** What the last "sync all" did, for the Import page. */
    val lastSummary = MutableStateFlow(Td.prefs.sp.getString("dyn_summary", "").orEmpty())

    private var loop: kotlinx.coroutines.Job? = null

    /**
     * The imported playlists follow their source by themselves: synced again when older than the time chosen
     * (Import → Sync, every 6 h, 12 h or day), at start and then while the app stays open.
     */
    fun syncStale() {
        if (!Online.supported || loop?.isActive == true) return
        loop = scope.launch {
            kotlinx.coroutines.delay(8_000)
            while (true) {
                val hours = Td.prefs.syncEveryHours.value
                if (hours > 0) try { syncAll(force = false) } catch (e: Exception) { }
                kotlinx.coroutines.delay(30 * 60_000L)
            }
        }
    }

    /**
     * Every imported playlist synced with its source, one after the other ([force]: even the ones synced lately).
     * Returns a sentence for the screen ("3 playlists synced: 5 new songs, 2 removed").
     */
    suspend fun syncAll(force: Boolean): String {
        val every = Td.prefs.syncEveryHours.value.coerceAtLeast(1) * 3600_000L
        var done = 0; var added = 0; var removed = 0; var failed = 0
        for (row in Td.db.playlists().all()) {
            if (!isDynamic(row.source)) continue
            if (row.source.startsWith("spotify:account:") && !SpotifyAccount.connected()) continue
            val now = System.currentTimeMillis()
            // Not synced lately, and (a failed one) not tried in the last hour.
            if (!force && (now - syncedAt(row.id) < every || now - triedAt(row.id) < 3600_000L || sourceGone(row.id))) continue
            Td.prefs.sp.edit().putLong("dyn_tried:${row.id}", now).apply()
            try {
                val r = sync(row.id)
                done++; added += r.added; removed += r.removed
            } catch (e: Exception) {
                failed++
                Td.prefs.sp.edit().putString("dyn_err:${row.id}", e.message ?: "The sync did not work.").putBoolean("dyn_gone:${row.id}", looksGone(e)).apply()
            }
        }
        if (done == 0 && failed == 0) return if (force) "No imported playlist to sync" else ""
        val text = (if (done > 0) "${done} playlist" + (if (done > 1) "s" else "") + " synced: $added new, $removed removed" else "") +
            (if (failed > 0) (if (done > 0) " · " else "") + "$failed could not be synced" else "")
        val stamp = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
        lastSummary.value = "$text ($stamp)"
        Td.prefs.sp.edit().putString("dyn_summary", lastSummary.value).apply()
        return text
    }
}
