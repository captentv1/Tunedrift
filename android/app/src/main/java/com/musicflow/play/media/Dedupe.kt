package com.musicflow.play.media

import android.content.Context
import android.os.Build
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Exact copies of a file: same folder, same type, same name (or the same name with " (1)", " (2)"… that Android adds
 * when a file of that name already exists), same title and artist, same length. They are not other versions of a
 * song (those are in Library → Duplicates): one file is kept, the others are deleted, and the one kept gets their
 * favorites, stars, plays and places in playlists.
 */
object Dedupe {
    data class State(
        /** Copies Android must allow to delete (one grouped request, asked by the main screen). */
        val pending: List<String> = emptyList(),
        val ask: Boolean = false,
        val deleted: Int = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    private val copySuffix = Regex("""\s*\(\d{1,3}\)$""")

    /** The groups of exact copies: the file kept first. */
    fun groups(songs: List<Song>): List<List<Song>> =
        songs.groupBy { s ->
            val base = java.io.File(s.path).nameWithoutExtension.replace(copySuffix, "").lowercase()
            listOf(s.folder.lowercase(), s.ext, base, Library.fold(s.title), Library.fold(s.artist)).joinToString("\u0000")
        }.values.flatMap { g ->
            if (g.size < 2) emptyList()
            else {
                // Same length (2 s apart at most): a different song of the same name is never touched.
                val sorted = g.sortedBy { it.durationMs }
                val out = ArrayList<MutableList<Song>>()
                // No length (0:00, a broken copy): it goes with the good copy of the same name.
                val broken = sorted.filter { it.durationMs <= 0 }
                for (s in sorted.filter { it.durationMs > 0 }) {
                    val last = out.lastOrNull()
                    if (last != null && s.durationMs - last.first().durationMs <= 2000) last += s else out += mutableListOf(s)
                }
                if (out.isEmpty()) out += broken.toMutableList() else out.first() += broken
                out.filter { it.size > 1 }
            }
        }.map { g ->
            // Kept: one that plays, the biggest file (a copy cut in the middle is smaller), then the name without " (1)", then the oldest.
            g.sortedWith(compareByDescending<Song> { it.durationMs > 0 }.thenByDescending { it.size }
                .thenBy { copySuffix.containsMatchIn(java.io.File(it.path).nameWithoutExtension) }
                .thenBy { it.dateAdded })
        }

    fun count(songs: List<Song>): Int = groups(songs).sumOf { it.size - 1 }

    /**
     * Copies merged into the file kept, then deleted: right away when Android lets the app, the others in one
     * request. Returns how many copies were found.
     */
    suspend fun clean(ctx: Context, songs: List<Song>): Int {
        val groups = groups(songs)
        if (groups.isEmpty()) return 0
        val left = ArrayList<String>()
        var deleted = 0
        for (g in groups) {
            val keep = g.first()
            val gone = g.drop(1)
            Td.repo.mergeDuplicates(keep.uri, gone.map { it.uri })
            for (s in gone) {
                val ok = SongFiles.deleteForGood(ctx, s.uri, s.path)
                if (ok) deleted++ else left += s.uri
            }
        }
        _state.update { State(pending = left, ask = left.isNotEmpty() && Build.VERSION.SDK_INT >= 30, deleted = it.deleted + deleted) }
        if (deleted > 0) Td.repo.scanNow()
        return groups.sumOf { it.size - 1 }
    }

    /** The grouped request was shown: not shown again. */
    fun asked() { _state.update { it.copy(ask = false) } }

    fun done() { _state.update { it.copy(deleted = it.deleted + it.pending.size, pending = emptyList(), ask = false) } }
}
