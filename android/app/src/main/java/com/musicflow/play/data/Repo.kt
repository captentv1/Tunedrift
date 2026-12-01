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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Playlist(val row: PlaylistRow, val songs: List<Song>, val smart: SmartRules? = null) {
    val id: Long get() = row.id
    val name: String get() = row.name
    val isSmart: Boolean get() = smart != null
}

data class ScanState(val running: Boolean = false, val found: Int = 0, val error: String = "", val lastMs: Long = 0L)

/** The library: songs from the phone (MediaStore), the person's favorites, plays and playlists (Room). */
class Repo(private val ctx: Context, val db: TdDatabase, val prefs: Prefs) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanLock = Mutex()
    /** One change of a playlist's order at a time (quick taps on the arrows). */
    private val orderLock = Mutex()

    val library: StateFlow<Library> = db.tracks().observeSongs()
        .map { Library(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, Library.EMPTY)

    val playlists: StateFlow<List<Playlist>> = combine(db.playlists().observePlaylists(), db.playlists().observeItems(), library) { rows, items, lib ->
        val byList = items.groupBy { it.playlistId }
        rows.map { r ->
            val rules = SmartRules.decode(r.source)
            if (rules != null) Playlist(r, Smart.songs(lib, rules), rules)
            else Playlist(r, byList[r.id].orEmpty().sortedBy { it.position }.mapNotNull { lib.byUri[it.uri] })
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    val scan = MutableStateFlow(ScanState())
    /** True once the first reading of the database is done (the library may really be empty). */
    val loaded = MutableStateFlow(false)

    private var observer: ContentObserver? = null
    private var pending: Job? = null

    init {
        scope.launch { db.tracks().rows(); loaded.value = true }
    }

    fun scanNow() {
        scope.launch {
            scanLock.withLock {
                scan.value = scan.value.copy(running = true, error = "")
                try {
                    val found = Scanner.scan(ctx, prefs.folders.value, prefs.minDurationSec.value) { n -> scan.value = scan.value.copy(found = n) }
                    val old = db.tracks().rows().associateBy { it.id }
                    val gone = old.keys - found.map { it.id }.toSet()
                    val changed = found.filter { old[it.id] != it }
                    db.withTransaction {
                        if (gone.isNotEmpty()) gone.toList().chunked(500).forEach { db.tracks().delete(it) }
                        if (changed.isNotEmpty()) changed.chunked(500).forEach { db.tracks().upsert(it) }
                    }
                    scan.value = ScanState(running = false, found = found.size, lastMs = System.currentTimeMillis())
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
    }

    fun recordSkip(uri: String) = scope.launch { editMeta(uri) { it.copy(skipCount = it.skipCount + 1) } }

    // ---- Playlists ----

    suspend fun createPlaylist(name: String, uris: List<String> = emptyList(), source: String = ""): Long {
        val id = db.playlists().insert(PlaylistRow(name = name.ifBlank { "New playlist" }, source = source))
        if (uris.isNotEmpty()) db.playlists().setItems(id, uris)
        return id
    }

    fun addToPlaylist(id: Long, uris: List<String>) = scope.launch {
        val now = db.playlists().items(id).map { it.uri }
        db.playlists().setItems(id, now + uris.filter { it !in now })
    }

    fun setPlaylist(id: Long, uris: List<String>) = scope.launch { db.playlists().setItems(id, uris) }
    fun renamePlaylist(id: Long, name: String) = scope.launch { db.playlists().rename(id, name) }
    fun deletePlaylist(id: Long) = scope.launch { db.playlists().remove(id) }

    fun removeFromPlaylist(id: Long, uri: String) = scope.launch {
        db.playlists().setItems(id, db.playlists().items(id).map { it.uri }.filter { it != uri })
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

    suspend fun rowOf(id: Long): TrackRow? = db.tracks().rows().firstOrNull { it.id == id }
}
