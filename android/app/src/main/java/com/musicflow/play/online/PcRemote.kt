package com.musicflow.play.online

import com.musicflow.play.Td
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Control the paired computer from the phone, and the phone from the computer, as with Spotify Connect. While the app
 * is open (or plays), the phone tells the computer what it plays every few seconds, gets back what the computer
 * plays, and does the orders the computer left for it (play, pause, next, previous, a song…). Only with a computer
 * paired by its QR code, on the same Wi-Fi; when the computer does not answer, it asks less often.
 */
object PcRemote {
    /** What the computer plays now (title, artist, playing, pos, dur, vol), or null when it is not there. */
    val pc = MutableStateFlow<JSONObject?>(null)
    /** The app is on the screen. */
    @Volatile var visible = false
    /** The computer plays songs of this phone (see [playOnComputer]): the small server stays on. */
    @Volatile var streaming = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private fun link(): String? = Td.prefs.pcLink.value.takeIf { it.isNotBlank() && Td.prefs.pcPaired.value && !Td.prefs.pcPaused.value }

    /** Started when the app shows or starts playing; stops by itself when neither (nothing runs for nothing). */
    @Synchronized
    fun start() {
        if (link() == null || job?.isActive == true) return
        job = scope.launch {
            var misses = 0
            while (isActive) {
                val playing = Td.player.state.value.playing
                // Also while the computer plays songs of this phone (they are read from here).
                if (!visible && !playing && !streaming) break
                val ok = try { beat(); true } catch (e: Exception) { false }
                misses = if (ok) 0 else misses + 1
                // The computer was closed while it played the phone's songs: no longer looked for all day.
                if (misses > 10) streaming = false
                if (!ok) pc.value = null
                delay(if (misses > 2) 30_000L else if (visible) 2_500L else 6_000L)
            }
        }
    }

    private suspend fun beat() {
        val l = link() ?: throw Exception("Not paired")
        val ps = Td.player.state.value
        val song = Td.repo.library.value.byUri[ps.uri]
        val am = Td.app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val state = JSONObject().put("title", song?.title ?: com.musicflow.play.PlaybackService.title)
            .put("artist", song?.artist ?: com.musicflow.play.PlaybackService.artist).put("album", song?.album.orEmpty())
            .put("playing", ps.playing).put("pos", Td.player.position).put("dur", ps.durationMs)
            .put("vol", am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max)
        val r = PcLink.call(l, "/api/remote/phone", state) ?: throw Exception("No answer")
        pc.value = r.optJSONObject("other")
        val orders = r.optJSONArray("orders") ?: return
        for (i in 0 until orders.length()) {
            val o = orders.getJSONObject(i)
            kotlinx.coroutines.withContext(Dispatchers.Main) { act(o, am, max) }
        }
    }

    private fun act(o: JSONObject, am: android.media.AudioManager, max: Int) {
        val p = Td.player
        when (o.optString("a")) {
            "toggle" -> p.toggle()
            "play" -> if (!p.state.value.playing) p.toggle()
            "pause" -> p.pause()
            "next" -> p.next()
            "prev" -> p.previous()
            "seek" -> p.seekTo(o.optLong("ms"))
            "vol" -> am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (o.optInt("v") * max / 100).coerceIn(0, max), 0)
            "song" -> PcLink.find(o.optString("title"), o.optString("artist"))?.let { p.play(listOf(it)) }
            // Songs of the computer on this phone's speakers, read from the computer as they play (nothing copied).
            "stream" -> {
                val a = o.optJSONArray("items") ?: return
                val songs = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("url").startsWith("http") }.map { x ->
                    RemoteTrack(x.optString("title"), x.optString("artist"), x.optString("album"), (x.optLong("dur") / 1000).toInt(),
                        x.optString("cover"), "pc:" + x.optString("url").substringAfterLast('/').substringBefore('?'), x.optString("url"),
                        "mp3").asSong()
                }
                if (songs.isEmpty()) return
                p.play(songs, o.optInt("i").coerceIn(0, songs.size - 1))
                val ms = o.optLong("ms")
                if (ms > 0) scope.launch { delay(1200); kotlinx.coroutines.withContext(Dispatchers.Main) { p.seekTo(ms) } }
            }
        }
    }

    /**
     * The sound on the computer, the files staying on the phone: [songs] (from [start], at [atMs]) play on the
     * computer's speakers, read from the phone over the Wi-Fi as they play (the same small server as Cast and
     * "send to a friend"). The phone pauses and stays the remote (Home card). Returns an error to show, or null.
     */
    fun playOnComputer(songs: List<com.musicflow.play.data.Song>, start: Int = 0, atMs: Long = 0L): String? {
        if (link() == null) return "Pair the computer first: scan its QR code (Tunedrift on the computer › Settings)."
        if (pc.value == null) return "The computer does not answer: is Tunedrift open on it, on the same Wi-Fi?"
        val local = songs.filter { it.path.isNotEmpty() && !Remote.isRemote(it.uri) }.take(300)
        val first = songs.getOrNull(start)?.let { local.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        if (local.isEmpty()) return "Only songs on the phone can play on the computer."
        try { FriendLink.start(Td.app, "Computer", local) } catch (e: Exception) { return e.message }
        val items = org.json.JSONArray()
        for (s in local) items.put(JSONObject().put("url", FriendLink.urlOf(s.uri)).put("cover", FriendLink.coverOf(s.uri).orEmpty())
            .put("title", s.title).put("artist", s.artist).put("album", s.album).put("dur", s.durationMs))
        Td.player.pause()
        streaming = true
        send(JSONObject().put("a", "stream").put("items", items).put("i", first).put("ms", atMs))
        return null
    }

    /** What plays on the phone now goes on to play on the computer, at the same place. */
    fun moveToComputer(): String? {
        val ps = Td.player.state.value
        val lib = Td.repo.library.value
        val songs = ps.queue.mapNotNull { lib.byUri[it] }
        val cur = lib.byUri[ps.uri] ?: return "Play a song of the phone first."
        return playOnComputer(songs, songs.indexOf(cur).coerceAtLeast(0), Td.player.position)
    }

    /** An order for the computer (play, pause, next, previous, seek, vol, or a song by title and artist). */
    fun send(order: JSONObject) {
        val l = link() ?: return
        scope.launch {
            PcLink.call(l, "/api/remote/pc/order", order)
            delay(400)
            try { beat() } catch (e: Exception) { }
        }
    }
}
