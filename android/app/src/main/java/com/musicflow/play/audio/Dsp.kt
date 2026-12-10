package com.musicflow.play.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** One second-order filter (RBJ cookbook), one state per channel. */
class Biquad(private val channels: Int = 2) {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private val x1 = DoubleArray(channels); private val x2 = DoubleArray(channels)
    private val y1 = DoubleArray(channels); private val y2 = DoubleArray(channels)
    var bypass = true
        private set

    fun flat() { bypass = true }

    private fun set(nb0: Double, nb1: Double, nb2: Double, a0: Double, na1: Double, na2: Double) {
        b0 = nb0 / a0; b1 = nb1 / a0; b2 = nb2 / a0; a1 = na1 / a0; a2 = na2 / a0; bypass = false
    }

    fun peaking(rate: Int, f: Double, q: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) { bypass = true; return }
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val al = sin(w) / (2 * q)
        set(1 + al * a, -2 * cos(w), 1 - al * a, 1 + al / a, -2 * cos(w), 1 - al / a)
    }

    fun lowShelf(rate: Int, f: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) { bypass = true; return }
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val s = sin(w); val c = cos(w)
        val al = s / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
        set(a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
            (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa)
    }

    fun highShelf(rate: Int, f: Double, gainDb: Double) {
        if (abs(gainDb) < 0.05) { bypass = true; return }
        val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val s = sin(w); val c = cos(w)
        val al = s / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
        set(a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
            (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa)
    }

    fun lowPass(rate: Int, f: Double, q: Double = 0.9) {
        val w = 2 * PI * f.coerceIn(20.0, rate * 0.45) / rate; val al = sin(w) / (2 * q); val c = cos(w)
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun highPass(rate: Int, f: Double, q: Double = 0.9) {
        val w = 2 * PI * f.coerceIn(20.0, rate * 0.45) / rate; val al = sin(w) / (2 * q); val c = cos(w)
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun reset() { x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0) }

    fun process(x: Double, ch: Int): Double {
        if (bypass) return x
        var y = b0 * x + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
        // A filter that blew up (NaN or huge) would make the rest of the song silent or broken: it starts again.
        if (y.isNaN() || abs(y) > 64.0) { reset(); y = x }
        x2[ch] = x1[ch]; x1[ch] = x; y2[ch] = y1[ch]; y1[ch] = y
        return y
    }
}

/**
 * Settings of one [SoundProcessor], changed from the screens (any thread) and read by the audio thread.
 * Every gain is in dB; the effects are 0 (off) … 1 (full).
 */
class SoundSettings {
    @Volatile var version = 0
        private set

    /** Equalizer of the player: 10 bands (31 Hz … 16 kHz). */
    @Volatile var eq = FloatArray(10)
    @Volatile var eqOn = false
    @Volatile var bassBoostDb = 0f
    @Volatile var preampDb = 0f

    /** DJ mixer: 3 bands with kill (−∞ below −24 dB). */
    @Volatile var low = 0f
    @Volatile var mid = 0f
    @Volatile var high = 0f
    @Volatile var djEq = false

    /** −1 (low-pass) … 0 (off) … +1 (high-pass). */
    @Volatile var filter = 0f
    @Volatile var echo = 0f
    @Volatile var echoMs = 375f
    @Volatile var flanger = 0f
    @Volatile var crush = 0f
    @Volatile var gate = 0f
    @Volatile var gateMs = 125f
    @Volatile var reverb = 0f
    /** Karaoke: the center (the voice) is removed, the bass kept. */
    @Volatile var karaoke = false
    /** "Same volume": every song is brought to about the same loudness (slowly, without pumping). */
    @Volatile var sameVolume = false
    /** Mute: the sound fades to nothing in a few ms; the song goes on (silently). */
    @Volatile var muted = false

    fun changed() { version++ }
}

/** Sound level and beats of what plays, for the backgrounds that move with the music and the VU meters. */
class LevelMeter {
    @Volatile var level = 0f
        private set
    @Volatile var bass = 0f
        private set
    @Volatile var beat = 0L
        private set
    @Volatile var peak = 0f
        private set
    private var avg = 0.0
    private var lowState = 0.0

    fun feed(rms: Double, low: Double, pk: Double) {
        level = (rms * 3.2).coerceIn(0.0, 1.0).toFloat()
        bass = (low * 4.0).coerceIn(0.0, 1.0).toFloat()
        peak = pk.coerceIn(0.0, 1.0).toFloat()
        avg = avg * 0.93 + low * 0.07
        val now = System.currentTimeMillis()
        if (low > avg * 1.45 && low > 0.03 && now - beat > 240) beat = now
    }

    fun lowPassStep(x: Double, k: Double): Double { lowState += (x - lowState) * k; return lowState }

    /**
     * The loudest sample of the song itself (before the equalizer, the effects and "Mute"), since it was last read,
     * and when sound last went through: used to find songs that play without any sound (see PlaybackService).
     */
    @Volatile private var inPeak = 0
    @Volatile var fedAt = 0L
        private set

    fun feedInput(peak: Int) {
        if (peak > inPeak) inPeak = peak
        fedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** The loudest input sample (0 … 32768) since the last call. */
    fun takeInputPeak(): Int { val p = inPeak; inPeak = 0; return p }

    fun silence() { level = 0f; bass = 0f; peak = 0f }
}

/**
 * The app's own sound chain, inside ExoPlayer (16-bit PCM): equalizer, DJ equalizer, filter and effects,
 * then the level meter. Nothing here allocates while playing.
 */
class SoundProcessor(val settings: SoundSettings, val meter: LevelMeter) : BaseAudioProcessor() {
    private var rate = 44100
    private var channels = 2
    private var seen = -1
    private val eqBands = Array(10) { Biquad() }
    private val bass = Biquad(); private val low = Biquad(); private val mid = Biquad(); private val high = Biquad()
    private val filt = Biquad(); private val filt2 = Biquad()
    private var delay = FloatArray(1); private var delayPos = 0
    private var flang = FloatArray(1); private var flangPos = 0; private var flangPhase = 0.0
    private val comb = Array(4) { FloatArray(1) }; private val combPos = IntArray(4); private val combStore = DoubleArray(4)
    private var crushHold = DoubleArray(2); private var crushCount = 0
    private var gateClock = 0L
    private var preamp = 1.0
    private val karaLow = Biquad(1)
    private var karaL = 0.0; private var karaR = 0.0
    /** After a seek or a loop jump: a few milliseconds of fade in, so the sound does not start with a click. */
    private var fadeLeft = 0
    private var fadeLen = 1
    /** "Same volume": loudness measured over about half a second, and the gain that brings it to the target. */
    private var levelEnv = 0.0
    private var levelGain = 1.0
    /** Mute, smoothed (no click). */
    private var muteGain = 1.0

    companion object {
        val EQ_FREQS = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        /** Loudness every song is brought to with "Same volume" (RMS, about -16 dBFS: loud enough, room for peaks). */
        const val LEVEL_TARGET = 0.16
    }

    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT || input.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        rate = input.sampleRate; channels = input.channelCount
        delay = FloatArray(rate * 2 * channels); delayPos = 0
        flang = FloatArray((rate * 0.02).toInt() * channels + 8); flangPos = 0
        val lens = intArrayOf(1557, 1617, 1491, 1422)
        for (i in 0 until 4) { comb[i] = FloatArray((lens[i] * rate / 44100) * channels); combPos[i] = 0 }
        seen = -1
        clearState()
        return input
    }

    /** Nothing of the song before is kept: filters, echoes, karaoke, effects. */
    private fun clearState() {
        eqBands.forEach { it.reset() }; bass.reset(); low.reset(); mid.reset(); high.reset(); filt.reset(); filt2.reset(); karaLow.reset()
        delay.fill(0f); delayPos = 0; flang.fill(0f); flangPos = 0; flangPhase = 0.0
        comb.forEach { it.fill(0f) }; combPos.fill(0); combStore.fill(0.0)
        crushHold.fill(0.0); crushCount = 0; gateClock = 0; karaL = 0.0; karaR = 0.0
    }

    private fun refresh() {
        val s = settings
        if (seen == s.version) return
        seen = s.version
        if (s.eqOn) for (i in 0 until 10) eqBands[i].peaking(rate, EQ_FREQS[i].coerceAtMost(rate * 0.45), 1.1, s.eq.getOrElse(i) { 0f }.toDouble())
        else eqBands.forEach { it.flat() }
        bass.lowShelf(rate, 90.0, s.bassBoostDb.toDouble())
        if (s.djEq) {
            // At the bottom of a knob the band is killed (removed), as on a DJ mixer.
            if (s.low <= -24f) low.highPass(rate, 260.0, 0.8) else low.lowShelf(rate, 220.0, s.low.toDouble())
            mid.peaking(rate, 1200.0, 0.7, (if (s.mid <= -24f) -40f else s.mid).toDouble())
            if (s.high <= -24f) high.lowPass(rate, 3200.0, 0.8) else high.highShelf(rate, 4200.0, s.high.toDouble())
        } else { low.flat(); mid.flat(); high.flat() }
        val f = s.filter
        when {
            f < -0.02f -> { val hz = 18000.0 * (1.0 - (-f).toDouble()).pow(2.2) + 120.0; filt.lowPass(rate, hz, 1.2); filt2.lowPass(rate, hz, 0.7) }
            f > 0.02f -> { val hz = 20.0 + 7000.0 * f.toDouble().pow(2.0); filt.highPass(rate, hz, 1.2); filt2.highPass(rate, hz, 0.7) }
            else -> { filt.flat(); filt2.flat() }
        }
        preamp = 10.0.pow(s.preampDb / 20.0)
        karaLow.lowPass(rate, 160.0, 0.7)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        refresh()
        val s = settings
        val out = replaceOutputBuffer(remaining - remaining % (2 * channels))
        val inBuf = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        run {
            var p = 0
            var i = inBuf.position()
            val end = inBuf.limit() - 1
            while (i < end) { val v = abs(inBuf.getShort(i).toInt()); if (v > p) p = v; i += 2 }
            meter.feedInput(p)
        }
        val frames = remaining / (2 * channels)
        if (frames == 0) { inputBuffer.position(inputBuffer.limit()); return }
        var sum = 0.0; var lowSum = 0.0; var pk = 0.0
        val echoAmt = s.echo.toDouble(); val echoLen = ((s.echoMs / 1000.0) * rate).toInt().coerceIn(1, rate * 2 - 1) * channels
        val flAmt = s.flanger.toDouble(); val crush = s.crush.toDouble(); val gate = s.gate.toDouble()
        val gateLen = ((s.gateMs / 1000.0) * rate).toLong().coerceAtLeast(1)
        val rev = s.reverb.toDouble()
        val crushStep = 1 + (crush * 18).toInt()
        val crushBits = 16 - (crush * 11).toInt()
        val anyEq = !eqBands.all { it.bypass }
        val kara = s.karaoke && channels == 2
        val level = s.sameVolume
        if (!level) levelGain = 1.0
        val envK = 1.0 / (rate * 0.5)
        // The gain goes up slowly (4 s) and down faster (0.4 s): a loud song is never blasted at first.
        val upK = 1.0 / (rate * 4.0); val downK = 1.0 / (rate * 0.4)
        val muteK = 1.0 / (rate * 0.03)
        val muteWant = if (s.muted) 0.0 else 1.0
        // Nothing to change in the sound (no equalizer, no effect: the usual case): the short way, which costs the
        // phone much less while the music plays. The sound that comes out is the same.
        if (!anyEq && bass.bypass && !s.djEq && filt.bypass && filt2.bypass && crush <= 0.01 && flAmt <= 0.01 && echoAmt <= 0.01 &&
            rev <= 0.01 && gate <= 0.01 && !kara && !level && preamp == 1.0 && fadeLeft == 0 && !s.muted && muteGain > 0.9999) {
            plainPass(inBuf, out, frames)
            return
        }
        wasPlain = false
        for (fr in 0 until frames) {
            var power = 0.0
            var mono = 0.0
            val fade = if (fadeLeft > 0) { fadeLeft--; 1.0 - fadeLeft.toDouble() / fadeLen } else 1.0
            // Karaoke works on the two channels together: read both, write the side signal plus the bass.
            if (kara) {
                val l0 = inBuf.short.toDouble() / 32768.0; val r0 = inBuf.short.toDouble() / 32768.0
                val bassMid = karaLow.process((l0 + r0) / 2, 0)
                val side = (l0 - r0) * 0.75
                karaL = side + bassMid; karaR = -side + bassMid
            }
            for (ch in 0 until channels) {
                var x = if (kara) (if (ch == 0) karaL else karaR) else inBuf.short.toDouble() / 32768.0
                x *= preamp
                if (anyEq) for (b in eqBands) x = b.process(x, ch)
                x = bass.process(x, ch)
                if (s.djEq) { x = low.process(x, ch); x = mid.process(x, ch); x = high.process(x, ch) }
                x = filt2.process(filt.process(x, ch), ch)
                if (crush > 0.01) {
                    if (crushCount == 0) crushHold[ch.coerceAtMost(1)] = x
                    x = crushHold[ch.coerceAtMost(1)]
                    val q = (1 shl crushBits).toDouble()
                    x = Math.round(x * q) / q
                }
                if (flAmt > 0.01 && flang.size > 8) {
                    val lfo = (sin(flangPhase) + 1) / 2
                    val d = ((2 + lfo * (flang.size / channels - 4)).toInt()) * channels
                    var idx = flangPos - d + ch; while (idx < 0) idx += flang.size
                    val wet = flang[idx % flang.size].toDouble()
                    flang[(flangPos + ch) % flang.size] = (x + wet * 0.55).toFloat()
                    x = x * (1 - flAmt * 0.5) + wet * flAmt * 0.7
                }
                if (echoAmt > 0.01) {
                    var idx = delayPos - echoLen + ch; while (idx < 0) idx += delay.size
                    val wet = delay[idx % delay.size].toDouble()
                    delay[(delayPos + ch) % delay.size] = (x + wet * (0.35 + echoAmt * 0.4)).toFloat()
                    x += wet * echoAmt * 0.8
                } else delay[(delayPos + ch) % delay.size] = 0f
                if (rev > 0.01) {
                    var wet = 0.0
                    for (k in 0 until 4) {
                        val buf = comb[k]; if (buf.size < channels) continue
                        val p = (combPos[k] + ch) % buf.size
                        val y = buf[p].toDouble()
                        combStore[k] = y * 0.8 + combStore[k] * 0.2
                        buf[p] = (x + combStore[k] * (0.72 + rev * 0.2)).toFloat()
                        wet += y
                    }
                    x = x * (1 - rev * 0.35) + wet * 0.22 * rev
                }
                if (gate > 0.01) {
                    val phase = (gateClock % gateLen).toDouble() / gateLen
                    val g = if (phase < 0.5) 1.0 else 1.0 - gate * (1.0 - exp(-(phase - 0.5) * 40))
                    x *= g
                }
                if (level) { power += x * x; x *= levelGain }
                // Soft limit: smooth above 0.9 and never past 1. (The old "tanh above 0.98" jumped from 0.98 to
                // 0.76 at once: a crackle on every loud peak.)
                val ax = abs(x)
                if (ax > 0.9) x = (if (x < 0) -1.0 else 1.0) * (0.9 + 0.1 * tanh((ax - 0.9) / 0.1))
                x *= fade * muteGain
                val v = (x * 32767.0).toInt().coerceIn(-32768, 32767)
                out.putShort(v.toShort())
                mono += x
                val a = abs(x); if (a > pk) pk = a
            }
            mono /= channels
            if (level) {
                levelEnv += (power / channels - levelEnv) * envK
                val rms = sqrt(levelEnv)
                // Only while there is music (not in silences or fades: they would be pushed up).
                if (rms > 0.01) {
                    val want = (LEVEL_TARGET / rms).coerceIn(0.32, 3.2)
                    levelGain += (want - levelGain) * (if (want > levelGain) upK else downK)
                }
            }
            muteGain += (muteWant - muteGain) * muteK
            sum += mono * mono
            lowSum += meter.lowPassStep(mono, 0.02).let { it * it }
            delayPos = (delayPos + channels) % delay.size
            if (flang.size > 8) flangPos = (flangPos + channels) % flang.size
            flangPhase += 2 * PI * 0.25 / rate; if (flangPhase > 2 * PI) flangPhase -= 2 * PI
            for (k in 0 until 4) if (comb[k].size >= channels) combPos[k] = (combPos[k] + channels) % comb[k].size
            crushCount = (crushCount + 1) % crushStep
            gateClock++
        }
        // A piece of a frame at the end (never in a sane stream) is dropped rather than read as the next channel.
        inputBuffer.position(inputBuffer.limit())
        out.flip()
        meter.feed(sqrt(sum / max(1, frames)), sqrt(lowSum / max(1, frames)), pk)
    }

    /** Set while the short way is taken: the echoes and reverb start from silence when an effect is turned on. */
    private var wasPlain = false

    /** The sound as it is (with only the soft limit of the long way), and the level meter. */
    private fun plainPass(inBuf: ByteBuffer, out: ByteBuffer, frames: Int) {
        if (!wasPlain) {
            wasPlain = true
            delay.fill(0f); flang.fill(0f); comb.forEach { it.fill(0f) }; combStore.fill(0.0)
            muteGain = 1.0
        }
        var sum = 0.0; var lowSum = 0.0; var pk = 0.0
        for (fr in 0 until frames) {
            var mono = 0.0
            for (ch in 0 until channels) {
                var x = inBuf.short.toDouble() / 32768.0
                val ax = abs(x)
                if (ax > 0.9) x = (if (x < 0) -1.0 else 1.0) * (0.9 + 0.1 * tanh((ax - 0.9) / 0.1))
                out.putShort((x * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                mono += x
                val a = abs(x); if (a > pk) pk = a
            }
            mono /= channels
            sum += mono * mono
            lowSum += meter.lowPassStep(mono, 0.02).let { it * it }
        }
        inBuf.position(inBuf.limit())
        out.flip()
        meter.feed(sqrt(sum / max(1, frames)), sqrt(lowSum / max(1, frames)), pk)
    }

    override fun onFlush() {
        clearState()
        meter.silence()
        fadeLen = (rate * 0.006).toInt().coerceAtLeast(1); fadeLeft = fadeLen
    }

    override fun onReset() { seen = -1; clearState(); fadeLeft = 0 }
}
