package com.musicflow.play.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A-B loops of the song playing. From the "⋮" menu of the player, "Loop A-B" shows two buttons, A (start) and B
 * (end). Several loops can be made on one song (A1/B1, A2/B2…); one of them is played at a time, over and over.
 * They are kept per song for the session. The player service jumps back to A when the music reaches B, even
 * with the app closed.
 */
object AbLoop {
    data class Loop(val a: Long, val b: Long)

    data class State(
        val uri: String = "",
        val loops: List<Loop> = emptyList(),
        /** The loop playing, -1 for none. */
        val active: Int = -1,
        /** A is set, B is awaited (-1 when not). */
        val pendingA: Long = -1L,
        /** The A and B buttons are shown. */
        val editing: Boolean = false,
    ) {
        val current: Loop? get() = loops.getOrNull(active)
        /** The number of the loop being made: 1 for A1/B1, 2 for A2/B2… */
        val nextNumber: Int get() = loops.size + 1
    }

    private val perSong = HashMap<String, List<Loop>>()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** For the player service, read often: the loop to play now (null for none). */
    @Volatile var playing: Pair<String, Loop>? = null
        private set

    private fun set(s: State) {
        _state.value = s
        perSong[s.uri] = s.loops
        playing = s.current?.let { s.uri to it }
    }

    /** The song changed: show its loops (none play until one is picked again). */
    @Synchronized fun songChanged(uri: String) {
        val s = _state.value
        if (s.uri == uri) return
        set(State(uri = uri, loops = perSong[uri].orEmpty(), editing = false))
    }

    @Synchronized fun startEditing(uri: String) {
        songChanged(uri)
        set(_state.value.copy(editing = true, pendingA = -1L))
    }

    @Synchronized fun stopEditing() = set(_state.value.copy(editing = false, pendingA = -1L))

    @Synchronized fun setA(posMs: Long) = set(_state.value.copy(pendingA = posMs.coerceAtLeast(0), editing = true))

    /** B after A makes the loop and plays it. Returns a short message for the user. */
    @Synchronized fun setB(posMs: Long): String {
        val s = _state.value
        if (s.pendingA < 0) return "Set A first"
        val a = minOf(s.pendingA, posMs); val b = maxOf(s.pendingA, posMs)
        if (b - a < 500) return "B must be after A"
        val loops = s.loops + Loop(a, b)
        set(s.copy(loops = loops, active = loops.lastIndex, pendingA = -1L))
        return "Loop ${loops.size} on"
    }

    /** Plays loop [i], or stops looping when it was already playing. */
    @Synchronized fun toggle(i: Int) {
        val s = _state.value
        set(s.copy(active = if (s.active == i) -1 else i))
    }

    @Synchronized fun remove(i: Int) {
        val s = _state.value
        val loops = s.loops.filterIndexed { k, _ -> k != i }
        val active = when { s.active == i -> -1; s.active > i -> s.active - 1; else -> s.active }
        set(s.copy(loops = loops, active = active))
    }

    @Synchronized fun clear() = set(_state.value.copy(loops = emptyList(), active = -1, pendingA = -1L))
}
