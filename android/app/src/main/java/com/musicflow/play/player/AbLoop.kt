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
        /** Speed of the music while a loop plays (0.5…1, the voice keeps its pitch). */
        val speed: Float = 1f,
        /** Turns before the music goes on past B (0 = forever). */
        val times: Int = 0,
    ) {
        val current: Loop? get() = loops.getOrNull(active)
        /** The number of the loop being made: 1 for A1/B1, 2 for A2/B2… */
        val nextNumber: Int get() = loops.size + 1
    }

    private val perSong = HashMap<String, List<Loop>>()
    private var loaded = false

    /** The loops are kept in a small file, so they are still there after the app is closed. */
    private fun file() = java.io.File(com.musicflow.play.Td.app.filesDir, "loops.json")

    private fun loadOnce() {
        if (loaded) return
        loaded = true
        try {
            val f = file(); if (!f.isFile) return
            val o = org.json.JSONObject(f.readText())
            for (k in o.keys()) {
                val arr = o.getJSONArray(k)
                perSong[k] = (0 until arr.length()).map { arr.getJSONArray(it).let { p -> Loop(p.getLong(0), p.getLong(1)) } }
            }
        } catch (e: Exception) { }
    }

    private fun saveAll() {
        val snapshot = perSong.filterValues { it.isNotEmpty() }
        Thread {
            try {
                val o = org.json.JSONObject()
                for ((k, v) in snapshot) o.put(k, org.json.JSONArray(v.map { org.json.JSONArray(listOf(it.a, it.b)) }))
                file().writeText(o.toString())
            } catch (e: Exception) { }
        }.start()
    }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** For the player service, read often: the loop to play now (null for none). */
    @Volatile var playing: Pair<String, Loop>? = null
        private set

    private fun set(s: State) {
        loadOnce()
        val changed = perSong[s.uri].orEmpty() != s.loops
        _state.value = s
        perSong[s.uri] = s.loops
        playing = s.current?.let { s.uri to it }
        if (changed) saveAll()
    }

    /** The song changed: show its loops (none play until one is picked again). */
    @Synchronized fun songChanged(uri: String) {
        val s = _state.value
        if (s.uri == uri) return
        loadOnce()
        set(State(uri = uri, loops = perSong[uri].orEmpty(), editing = false, speed = s.speed, times = s.times))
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

    /** The loop reached its number of turns: the music goes on. */
    @Synchronized fun finished() = set(_state.value.copy(active = -1))

    @Synchronized fun setSpeed(v: Float) = set(_state.value.copy(speed = v.coerceIn(0.5f, 1f)))
    @Synchronized fun setTimes(n: Int) = set(_state.value.copy(times = n.coerceAtLeast(0)))

    /** Moves A or B of loop [i] (from the handles on the loop rail). */
    @Synchronized fun adjust(i: Int, a: Long, b: Long) {
        val s = _state.value
        if (i !in s.loops.indices || b - a < 300) return
        set(s.copy(loops = s.loops.mapIndexed { k, l -> if (k == i) Loop(a.coerceAtLeast(0), b) else l }))
    }
}
