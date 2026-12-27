package com.musicflow.play.data

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.room.withTransaction
import com.musicflow.play.media.Scanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A line of a playlist: a song of the phone, or a song of an imported playlist not downloaded ([remote]). */
data class Entry(val song: Song, val remote: com.musicflow.play.online.RemoteTrack? = null)

/** [songs]: the ones on the phone. [entries]: every line in order, the songs to play from the internet too. */
data class Playlist(val row: PlaylistRow, val songs: List<Song>, val entries: List<Entry> = songs.map { Entry(it) }, val smart: SmartRules? = null) {
    val id: Long get() = row.id
    val name: String get() = row.name
    val isSmart: Boolean get() = smart != null
    val remoteCount: Int get() = entries.count { it.remote != null }
    /** Follows its source (Spotify, Deezer, YouTube): synced again, plays and downloads in full. */
    val dynamic: Boolean get() = com.musicflow.play.online.Dynamic.isDynamic(row.source)
    /** A cover found online: the source's, or the first song's. */
    val coverUrl: String get() = com.musicflow.play.online.Dynamic.coverOf(id).ifEmpty { entries.firstOrNull { it.remote?.cover?.isNotEmpty() == true }?.remote?.cover.orEmpty() }
    /** The cover chosen by the person (a picture of the phone, a link, or found on Spotify, YouTube, Deezer). */
    val customCover: String get() = com.musicflow.play.online.PlaylistCovers.of(id)
    /** The picture to show: the one chosen, else the source's (imported playlist, or no song on the phone). */
    fun shownCover(web: Boolean): String = customCover.ifEmpty { if (web || songs.isEmpty()) coverUrl else "" }
    /** One picture rather than the 4 covers of its songs. */
    fun singleCover(web: Boolean): Boolean = customCover.isNotEmpty() || (web && coverUrl.isNotEmpty())
}

data class ScanState(val running: Boolean = false, val found: Int = 0, val error: String = "", val lastMs: Long = 0L)

/** The library: songs from the phone (MediaStore), the person's favorites, plays and playlists (Room). */
class Repo(private val ctx: Context, val db: TdDatabase, val prefs: Prefs) {
    companion object {
        /** The source of the "Listen later" playlist. */
        const val LATER = "later"
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanLock = Mutex()
    /** One change of a playlist's order at a time (quick taps on the arrows). */
    private val orderLock = Mutex()

    // conflate(): while a library is being built, the changes that come meanwhile (a fix of 500 songs, plays)
    // make one new library, not one each.
    val library: StateFlow<Library> = db.tracks().observeSongs()
        .conflate()
        .map { Library(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, Library.EMPTY)

    /** The lines of the playlists that play online, already read: a change (a play, a heart, a new playlist) reads only the new ones. */
    private var webEntries: Map<String, Entry> = emptyMap()

    val playlists: StateFlow<List<Playlist>> = combine(db.playlists().observePlaylists(), db.playlists().observeItems(), library) { rows, items, lib -> Triple(rows, items, lib) }
        .conflate().map { (rows, items, lib) ->
        val byList = items.groupBy { it.playlistId }
        val read = HashMap<String, Entry>()
        val lists = rows.map { r ->
            val rules = SmartRules.decode(r.source)
            if (rules != null) Playlist(r, Smart.songs(lib, rules), smart = rules)
            else {
                val entries = byList[r.id].orEmpty().mapNotNull { i ->
                    lib.byUri[i.uri]?.let { Entry(it) } ?: read[i.uri]
                        ?: (webEntries[i.uri] ?: com.musicflow.play.online.Remote.parse(i.uri)?.let { t -> Entry(t.asSong(), t) })?.also { read[i.uri] = it }
                }
                Playlist(r, entries.filter { it.remote == null }.map { it.song }, entries)
            }
        }
        webEntries = read
        lists
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * The favorites that are not on the phone (a song of an online playlist, or of Explore): shown with the other
     * favorites, and played from the internet. Once downloaded, the file takes the heart (see [adoptWebFavorite]).
     */
    val webFavorites: StateFlow<List<Song>> = db.tracks().observeWebFavorites()
        .map { list -> list.mapNotNull { m -> com.musicflow.play.online.Remote.parse(m.uri)?.asSong()?.copy(favorite = true) } }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Is this song of the internet ([title], [artist]) in the favorites? */
    fun isWebFavorite(title: String, artist: String): Boolean {
        val key = com.musicflow.play.online.Remote.key(title, artist)
        return webFavorites.value.any { com.musicflow.play.online.Remote.parse(it.uri)?.key == key }
    }

    /** A song of the internet in or out of the favorites ([uri]: its tdstream address). True: it is now a favorite. */
    fun toggleWebFavorite(uri: String): Boolean {
        val t = com.musicflow.play.online.Remote.parse(uri) ?: return false
        val key = t.key
        val same = webFavorites.value.filter { com.musicflow.play.online.Remote.parse(it.uri)?.key == key }.map { it.uri }
        if (same.isNotEmpty()) { scope.launch { for (u in same) editMeta(u) { it.copy(favorite = false, favoritedAt = 0L) } }; return false }
        setFavorite(uri, true)
        return true
    }

    /** A favorite of the internet now downloaded: the heart goes to its file ([newUri]). */
    fun adoptWebFavorite(title: String, artist: String, newUri: String) = scope.launch {
        val key = com.musicflow.play.online.Remote.key(title, artist)
        val same = db.tracks().allMeta().filter { it.favorite && com.musicflow.play.online.Remote.parse(it.uri)?.key == key }
        if (same.isEmpty()) return@launch
        editMeta(newUri) { it.copy(favorite = true, favoritedAt = it.favoritedAt.takeIf { f -> f > 0 } ?: same.maxOf { m -> m.favoritedAt }) }
        for (m in same) editMeta(m.uri) { it.copy(favorite = false, favoritedAt = 0L) }
    }

    val scan = MutableStateFlow(ScanState())
    /** True once the first reading of the database is done (the library may really be empty). */
    val loaded = MutableStateFlow(false)

    private var observer: ContentObserver? = null
    private var pending: Job? = null

    init {
        scope.launch { db.tracks().rows(); loaded.value = true }
    }

    /** A reading is already waiting for its turn: asked again meanwhile (each download, each fix), it is not repeated. */
    private val scanWaiting = java.util.concurrent.atomic.AtomicBoolean(false)

    private var relinked = false

    fun scanNow() {
        if (!scanWaiting.compareAndSet(false, true)) return
        scope.launch {
            scanLock.withLock {
                scanWaiting.set(false)
                scan.value = scan.value.copy(running = true, error = "")
                try {
                    val hf = prefs.hiddenFolders.value
                    val hs = prefs.hiddenSongs.value
                    val found = Scanner.scan(ctx, prefs.folders.value, prefs.minDurationSec.value) { n -> scan.value = scan.value.copy(found = n) }
                        .filter { r -> r.path !in hs && hf.none { r.folder.startsWith(it, ignoreCase = true) } }
                    val old = db.tracks().rows().associateBy { it.id }
                    val gone = old.keys - found.map { it.id }.toSet()
                    val changed = found.filter { old[it.id] != it }
                    db.withTransaction {
                        if (gone.isNotEmpty()) gone.toList().chunked(500).forEach { db.tracks().delete(it) }
                        if (changed.isNotEmpty()) changed.chunked(500).forEach { db.tracks().upsert(it) }
                    }
                    scan.value = ScanState(running = false, found = found.size, lastMs = System.currentTimeMillis())
                    // The songs without a length are looked at (see SongCheck), and the playlists use the files now here.
                    com.musicflow.play.media.SongCheck.start(ctx)
                    if (changed.isNotEmpty() || !relinked) { relinked = true; scope.launch { delay(3000); try { com.musicflow.play.online.Dynamic.relink() } catch (e: Exception) { } } }
                } catch (e: SecurityException) {
                    scan.value = ScanState(running = false, error = "Allow access to your music to see your songs.")
                } catch (e: Exception) {
                    scan.value = ScanState(running = false, error = e.message ?: "The library could not be read.")
                }
                loaded.value = true
            }
        }
    }

    /** New songs (a download, a copy from the computer): the library is read again a moment later. */
    fun watchMediaStore() {
        if (observer != null) return
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                // Songs being converted: each new file would read the whole library again; it is read once at the end.
                if (com.musicflow.play.online.Shrink.state.value.running) return
                pending?.cancel()
                pending = scope.launch { delay(2500); scanNow() }
            }
        }
        try {
            ctx.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, o)
            observer = o
        } catch (e: Exception) { }
    }

    // ---- What the person adds ----

    private suspend fun editMeta(uri: String, change: (TrackMeta) -> TrackMeta) {
        db.withTransaction { db.tracks().putMeta(change(db.tracks().meta(uri) ?: TrackMeta(uri))) }
    }

    fun setFavorite(uri: String, on: Boolean) = scope.launch {
        editMeta(uri) { it.copy(favorite = on, favoritedAt = if (on) System.currentTimeMillis() else 0L) }
    }

    fun toggleFavorite(uri: String) = scope.launch {
        editMeta(uri) { it.copy(favorite = !it.favorite, favoritedAt = if (!it.favorite) System.currentTimeMillis() else 0L) }
    }

    fun setRating(uri: String, stars: Int) = scope.launch { editMeta(uri) { it.copy(rating = stars.coerceIn(0, 5)) } }

    fun recordPlay(uri: String) = scope.launch {
        PlayLog.add(uri)
        editMeta(uri) { it.copy(playCount = it.playCount + 1, lastPlayedMs = System.currentTimeMillis()) }
        // Heard: it leaves "Listen later".
        db.playlists().bySource(LATER)?.let { l ->
            val now = db.playlists().items(l.id).map { it.uri }
            if (uri in now) db.playlists().setItems(l.id, now - uri)
        }
    }

    /**
     * Duplicates cleaned: the copy kept takes the place of the others in every playlist, and gets their favorite,
     * stars and plays (added up), before the others are deleted.
     */
    suspend fun mergeDuplicates(keep: String, gone: List<String>) {
        if (gone.isEmpty()) return
        db.withTransaction {
            val metas = (listOf(keep) + gone).mapNotNull { db.tracks().meta(it) }
            if (metas.isNotEmpty()) db.tracks().putMeta(TrackMeta(keep,
                favorite = metas.any { it.favorite }, favoritedAt = metas.maxOf { it.favoritedAt },
                rating = metas.maxOf { it.rating }, playCount = metas.sumOf { it.playCount },
                lastPlayedMs = metas.maxOf { it.lastPlayedMs }, skipCount = metas.sumOf { it.skipCount }))
            for (p in db.playlists().all()) {
                val list = db.playlists().items(p.id).map { it.uri }
                if (list.none { it in gone }) continue
                db.playlists().setItems(p.id, list.map { if (it in gone) keep else it }.distinct())
            }
        }
    }

    /**
     * A song converted into a new file: favorite, stars, plays, playlists, DJ analysis, saved lyrics and the
     * listening history move to the new file, so nothing is lost when the original is deleted.
     */
    suspend fun moveSong(old: String, new: String) {
        if (old == new) return
        mergeDuplicates(new, listOf(old))
        db.dj().analysis(old)?.let { if (db.dj().analysis(new) == null) db.dj().putAnalysis(it.copy(uri = new)) }
        com.musicflow.play.media.LyricsStore.moveCache(ctx, old, new)
        PlayLog.rename(old, new)
    }

    // ---- Listen later: a playlist like the others, filled from any song menu or from Explore ----

    fun listenLater(uris: List<String>) = scope.launch {
        val id = db.playlists().bySource(LATER)?.id ?: createPlaylist("Listen later", source = LATER)
        val now = db.playlists().items(id).map { it.uri }
        db.playlists().setItems(id, now + uris.filter { it !in now })
    }

    fun recordSkip(uri: String) = scope.launch { editMeta(uri) { it.copy(skipCount = it.skipCount + 1) } }

    // ---- Playlists ----

    suspend fun createPlaylist(name: String, uris: List<String> = emptyList(), source: String = ""): Long {
        val id = db.playlists().insert(PlaylistRow(name = name.ifBlank { "New playlist" }, source = source))
        if (uris.isNotEmpty()) db.playlists().setItems(id, uris)
        return id
    }

    /** Waits until the screens know this new playlist (2 seconds at most): its page then opens already named. */
    suspend fun ready(id: Long) { kotlinx.coroutines.withTimeoutOrNull(2000) { playlists.first { l -> l.any { it.id == id } } } }

    fun addToPlaylist(id: Long, uris: List<String>) = scope.launch {
        val now = db.playlists().items(id).map { it.uri }
        db.playlists().setItems(id, now + uris.filter { it !in now })
    }

    /** A song of an imported playlist, now downloaded: its file takes its place in every playlist. */
    fun replaceInPlaylists(old: String, new: String) = scope.launch {
        // By song, not only by address: its cover may have been added meanwhile (that changes the address).
        val key = com.musicflow.play.online.Remote.parse(old)?.key
        for (p in db.playlists().all()) {
            val list = db.playlists().items(p.id).map { it.uri }
            fun same(u: String) = u == old || (key != null && com.musicflow.play.online.Remote.parse(u)?.key == key)
            if (list.none { same(it) }) continue
            db.playlists().setItems(p.id, list.map { if (same(it)) new else it }.distinct())
        }
    }

    fun setPlaylist(id: Long, uris: List<String>) = scope.launch { db.playlists().setItems(id, uris) }
    fun renamePlaylist(id: Long, name: String) = scope.launch { db.playlists().rename(id, name) }
    /** [onUndo] gets what puts the playlist back (its songs in their order). */
    fun deletePlaylist(id: Long, onUndo: ((() -> Unit) -> Unit)? = null) = scope.launch {
        val row = db.playlists().playlist(id)
        val items = db.playlists().items(id).map { it.uri }
        db.playlists().remove(id)
        if (row != null && onUndo != null) onUndo { scope.launch { val back = db.playlists().insert(row); db.playlists().setItems(back, items) } }
    }

    fun removeFromPlaylist(id: Long, uri: String, onUndo: ((() -> Unit) -> Unit)? = null) = scope.launch {
        val before = db.playlists().items(id).map { it.uri }
        db.playlists().setItems(id, before.filter { it != uri })
        onUndo?.invoke { scope.launch { db.playlists().setItems(id, before) } }
    }

    /**
     * A new order for the songs of a playlist ([uris]: the songs shown, in their new order). The songs that are no
     * longer on the phone keep their place at the end, so they come back if the file returns.
     */
    fun reorderPlaylist(id: Long, uris: List<String>) = scope.launch { orderLock.withLock {
        val now = db.playlists().items(id).sortedBy { it.position }.map { it.uri }
        val shown = uris.toSet()
        db.playlists().setItems(id, uris.distinct() + now.filter { it !in shown })
    } }

    // ---- Smart playlists (rules) ----

    suspend fun createSmart(name: String, rules: SmartRules): Long =
        db.playlists().insert(PlaylistRow(name = name.ifBlank { "Smart playlist" }, source = rules.encode()))

    fun updateSmart(id: Long, name: String, rules: SmartRules) = scope.launch {
        val row = db.playlists().playlist(id) ?: return@launch
        db.playlists().setSmart(id, name.ifBlank { row.name }, rules.encode())
    }

    /** After an edit of the song info: the new values show at once (MediaStore updates later). */
    fun updateRow(row: TrackRow) = scope.launch { db.tracks().upsert(listOf(row)) }

    fun forget(ids: List<Long>) = scope.launch { db.tracks().delete(ids) }

    suspend fun rowOf(id: Long): TrackRow? = db.tracks().row(id)

    /** The playlist shows again (its cover changed). */
    fun touchPlaylist(id: Long) = scope.launch { db.playlists().touch(id) }
}
