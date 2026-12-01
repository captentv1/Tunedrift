package com.musicflow.play.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.musicflow.play.PlaybackService
import com.musicflow.play.Td
import com.musicflow.play.audio.LevelMeter
import com.musicflow.play.audio.SoundProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Tone in half steps → the pitch ExoPlayer wants (1 = unchanged). */
fun pitchOf(halfSteps: Int): Float = 2.0.pow(halfSteps.coerceIn(-6, 6) / 12.0).toFloat()

/**
 * Crossfade between songs (Settings → Sound). A few seconds before the end of a song, its end goes on in a second
 * player (same equalizer and effects) and fades out while the main player starts the next song and fades it in.
 * Nothing happens with repeat one, an A-B loop on the song, "stop at the end of the song", or very short songs.
 */
class Crossfade(
    private val ctx: Context, private val main: ExoPlayer, private val scope: CoroutineScope,
    /** Where the sound is read (the same as the main player: files, and songs of imported playlists). */
    private val sources: androidx.media3.exoplayer.source.MediaSource.Factory? = null,
) {
    private var tail: ExoPlayer? = null
    private var job: Job? = null
    /** A crossfade is running. */
    var busy = false
        private set

    /** Called often (every 100 ms) by the player service. */
    fun tick() {
        val sec = Td.prefs.crossfadeSec.value
        if (sec <= 0 || busy) return
        if (!main.isPlaying || main.repeatMode == Player.REPEAT_MODE_ONE || !main.hasNextMediaItem()) return
        if (PlaybackService.sleepAt.value == -1L) return
        val id = main.currentMediaItem?.mediaId ?: return
        if (AbLoop.playing?.first == id) return
        val dur = main.duration
        if (dur == C.TIME_UNSET || dur <= 0 || dur < (sec * 2 + 10) * 1000L) return
        val speed = main.playbackParameters.speed.coerceAtLeast(0.25f)
        val left = ((dur - main.currentPosition) / speed).toLong()
        if (left in 300..sec * 1000L) start(sec)
    }

    private fun start(sec: Int) {
        val item = main.currentMediaItem ?: return
        busy = true
        val t = tail ?: build().also { tail = it }
        t.setMediaItem(item, main.currentPosition + 60)
        t.playbackParameters = main.playbackParameters
        t.volume = 1f
        t.prepare()
        t.play()
        job = scope.launch {
            // The end of the song must really play before the next one starts (else: a silence instead of a fade).
            val t0 = System.currentTimeMillis()
            while (!t.isPlaying && System.currentTimeMillis() - t0 < 1500) delay(20)
            if (!t.isPlaying || !main.playWhenReady) { stopTail(); busy = false; return@launch }
            main.volume = 0f
            main.seekToNextMediaItem()
            val now = main.currentMediaItem?.mediaId
            val len = sec * 1000L
            val begin = System.currentTimeMillis()
            while (true) {
                val f = ((System.currentTimeMillis() - begin).toFloat() / len).coerceIn(0f, 1f)
                // Equal power: the sound stays as loud in the middle of the fade.
                main.volume = sin(f * PI / 2).toFloat()
                t.volume = cos(f * PI / 2).toFloat()
                // Paused, or another song chosen by hand: the fade ends at once.
                if (f >= 1f || !main.playWhenReady || main.currentMediaItem?.mediaId != now) break
                delay(40)
            }
            stopTail()
            main.volume = 1f
            busy = false
        }
    }

    private fun stopTail() {
        tail?.let { it.stop(); it.clearMediaItems() }
    }

    /** Stops a fade in progress (the next song plays at full volume). */
    fun cancel() {
        job?.cancel(); job = null
        stopTail()
        if (busy) main.volume = 1f
        busy = false
    }

    fun release() {
        cancel()
        tail?.release(); tail = null
    }

    private fun build(): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(
                        arrayOf(SoundProcessor(Td.sound, LevelMeter())),
                        androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor(),
                        androidx.media3.common.audio.SonicAudioProcessor()))
                    .setEnableFloatOutput(false)
                    .build()
        }.setEnableDecoderFallback(true)
        // No audio focus of its own: the main player has it.
        return ExoPlayer.Builder(ctx, renderers)
            .apply { sources?.let { setMediaSourceFactory(it) } }
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .build()
            .also { it.playbackParameters = PlaybackParameters(1f, 1f) }
    }
}

/**
 * "Resume when headphones are connected" (Settings → Playback): wired headphones, a USB or Bluetooth headset
 * that connects starts the music again, if a queue is there and it is paused.
 */
class HeadsetResume(ctx: Context, private val main: ExoPlayer) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    /** Android tells about the devices already connected right away: those are not new connections. */
    private var armed = false

    private val types = buildSet {
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET); add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP); add(AudioDeviceInfo.TYPE_USB_HEADSET)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (!armed || !Td.prefs.resumeOnHeadset.value) return
            if (added.none { it.isSink && it.type in types }) return
            if (main.mediaItemCount == 0 || main.playWhenReady) return
            // Bluetooth needs a moment before the sound really goes to the headset.
            handler.postDelayed({
                if (main.mediaItemCount == 0 || main.playWhenReady) return@postDelayed
                if (main.playbackState == Player.STATE_IDLE) main.prepare()
                if (main.playbackState == Player.STATE_ENDED) main.seekTo(main.currentMediaItemIndex, 0)
                main.play()
            }, 700)
        }
    }

    fun start() {
        am.registerAudioDeviceCallback(callback, handler)
        handler.postDelayed({ armed = true }, 1500)
    }

    fun stop() {
        armed = false
        handler.removeCallbacksAndMessages(null)
        try { am.unregisterAudioDeviceCallback(callback) } catch (e: Exception) { }
    }
}
