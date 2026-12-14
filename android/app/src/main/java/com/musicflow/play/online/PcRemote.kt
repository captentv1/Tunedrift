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
                if (!visible && !playing) break
                val ok = try { beat(); true } catch (e: Exception) { false }
                misses = if (ok) 0 else misses + 1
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
        }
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
