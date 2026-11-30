package com.musicflow.play.dj

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Eight pads of sounds made by the app itself (no sample files): drums, horn, laser, riser… */
class Sampler {
    data class Pad(val name: String, val make: () -> FloatArray)

    private val rate = 44100
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracks = arrayOfNulls<AudioTrack>(8)
    @Volatile var volume = 0.8f

    val pads = listOf(
        Pad("KICK") { kick() }, Pad("SNARE") { snare() }, Pad("CLAP") { clap() }, Pad("HAT") { hat() },
        Pad("HORN") { horn() }, Pad("LASER") { laser() }, Pad("RISER") { riser() }, Pad("DROP") { drop() },
    )

    init {
        scope.launch { for (i in pads.indices) tracks[i] = build(pads[i].make()) }
    }

    fun play(i: Int) {
        val t = tracks.getOrNull(i) ?: return
        try {
            t.stop(); t.reloadStaticData()
            t.setVolume(volume)
            t.play()
        } catch (e: Exception) { }
    }

    fun release() {
        scope.cancel()
        tracks.forEach { try { it?.release() } catch (e: Exception) { } }
    }

    private fun build(f: FloatArray): AudioTrack {
        val pcm = ShortArray(f.size) { (f[it].coerceIn(-1f, 1f) * 32000).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        t.write(pcm, 0, pcm.size)
        return t
    }

    private fun len(sec: Double) = (sec * rate).toInt()
    private fun noise() = Random.nextFloat() * 2 - 1

    private fun kick() = FloatArray(len(0.45)) { i ->
        val t = i.toDouble() / rate
        // The pitch falls from 155 Hz to 45 Hz: the phase is the integral of that frequency.
        val ph = 2 * PI * (45 * t + 110 / 28.0 * (1 - exp(-t * 28)))
        val click = if (t < 0.004) noise() * 0.4f else 0f
        (sin(ph) * exp(-t * 7) * 1.1 + click).toFloat()
    }

    private fun snare(): FloatArray {
        var lp = 0f
        return FloatArray(len(0.3)) { i ->
            val t = i.toDouble() / rate
            val n = noise(); lp += (n - lp) * 0.55f
            ((n - lp) * exp(-t * 16) * 0.8 + sin(2 * PI * 190 * t) * exp(-t * 22) * 0.6).toFloat()
        }
    }

    private fun clap() = FloatArray(len(0.35)) { i ->
        val t = i.toDouble() / rate
        val bursts = listOf(0.0, 0.011, 0.023, 0.034)
        var e = 0.0
        for (b in bursts) if (t >= b) e = maxOf(e, exp(-(t - b) * (if (b == 0.034) 13.0 else 90.0)))
        (noise() * e * 0.8).toFloat()
    }

    private fun hat(): FloatArray {
        var prev = 0f
        return FloatArray(len(0.12)) { i ->
            val t = i.toDouble() / rate
            val n = noise(); val hp = n - prev; prev = n
            (hp * exp(-t * 45) * 0.6).toFloat()
        }
    }

    private fun horn(): FloatArray {
        val total = len(1.3)
        return FloatArray(total) { i ->
            val t = i.toDouble() / rate
            // Three short blasts, then a long one: a party horn.
            val env = when {
                t < 0.12 -> 1.0; t < 0.16 -> 0.0; t < 0.28 -> 1.0; t < 0.32 -> 0.0; t < 1.2 -> 1.0; else -> (1.3 - t) * 10
            }
            val f = 420.0 + 8 * sin(2 * PI * 6 * t)
            var s = 0.0
            for (h in 1..6) s += sin(2 * PI * f * h * t) / h * (if (h % 2 == 1) 1.0 else 0.6)
            (s * 0.32 * env).toFloat()
        }
    }

    private fun laser(): FloatArray {
        var ph = 0.0
        return FloatArray(len(0.5)) { i ->
            val t = i.toDouble() / rate
            val f = 2400 * exp(-t * 7) + 120
            ph += 2 * PI * f / rate
            (Math.signum(sin(ph)) * exp(-t * 4) * 0.35).toFloat()
        }
    }

    private fun riser(): FloatArray {
        var ph = 0.0
        var lp = 0f
        val total = len(2.2)
        return FloatArray(total) { i ->
            val t = i.toDouble() / rate
            val k = t / 2.2
            ph += 2 * PI * (180 + 1600 * k * k) / rate
            val n = noise(); lp += (n - lp) * (0.05f + 0.6f * k.toFloat())
            ((sin(ph) * 0.35 + lp * 0.5) * k * (if (t > 2.1) (2.2 - t) * 10 else 1.0)).toFloat()
        }
    }

    private fun drop(): FloatArray {
        var ph = 0.0
        return FloatArray(len(1.4)) { i ->
            val t = i.toDouble() / rate
            val f = 220 * exp(-t * 2.2) + 32
            ph += 2 * PI * f / rate
            ((sin(ph) + 0.3 * sin(ph * 2)) * exp(-t * 1.6) * 0.8).toFloat()
        }
    }
}
