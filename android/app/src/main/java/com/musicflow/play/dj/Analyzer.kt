package com.musicflow.play.dj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.LruCache
import com.musicflow.play.Td
import com.musicflow.play.data.DjAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What the DJ mode knows about a song: its waveform (peak, bass and treble of each ~12 ms block),
 * its tempo and where the first beat falls. Found once by decoding the file, then kept.
 */
class Analysis(
    val bpm: Float,
    val firstBeatMs: Long,
    val durationMs: Long,
    val blockMs: Float,
    val peaks: FloatArray,
    val lows: FloatArray,
    val highs: FloatArray,
) {
    val beatMs: Float get() = if (bpm > 0) 60000f / bpm else 0f

    /** The beat nearest to a position (for cues and loops that land on the beat). */
    fun snap(ms: Long): Long {
        if (bpm <= 0) return ms
        val b = beatMs
        val n = ((ms - firstBeatMs) / b).roundToInt()
        return (firstBeatMs + n * b).toLong().coerceAtLeast(0)
    }
}

object Analyzer {
    private const val VERSION = 3
    private val memory = LruCache<String, Analysis>(6)

    suspend fun get(ctx: Context, uri: String, onProgress: (Float) -> Unit = {}): Analysis? = withContext(Dispatchers.Default) {
        memory.get(uri)?.let { return@withContext it }
        val file = File(ctx.filesDir, "dj/" + hash(uri) + ".wf")
        read(file)?.let { memory.put(uri, it); return@withContext it }
        val a = try { analyze(ctx, uri, onProgress) } catch (e: Exception) { null } ?: return@withContext null
        memory.put(uri, a)
        try { file.parentFile?.mkdirs(); write(file, a) } catch (e: Exception) { }
        try {
            val old = Td.db.dj().analysis(uri)
            Td.db.dj().putAnalysis(DjAnalysis(uri, a.bpm, a.firstBeatMs, old?.cues.orEmpty()))
        } catch (e: Exception) { }
        a
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun write(f: File, a: Analysis) {
        DataOutputStream(f.outputStream().buffered()).use { o ->
            o.writeInt(VERSION); o.writeFloat(a.bpm); o.writeLong(a.firstBeatMs); o.writeLong(a.durationMs); o.writeFloat(a.blockMs)
            o.writeInt(a.peaks.size)
            for (i in a.peaks.indices) { o.writeByte((a.peaks[i] * 255).toInt()); o.writeByte((a.lows[i] * 255).toInt()); o.writeByte((a.highs[i] * 255).toInt()) }
        }
    }

    private fun read(f: File): Analysis? = try {
        if (!f.exists()) null else DataInputStream(f.inputStream().buffered()).use { i ->
            if (i.readInt() != VERSION) return@use null
            val bpm = i.readFloat(); val fb = i.readLong(); val dur = i.readLong(); val bms = i.readFloat()
            val n = i.readInt()
            val p = FloatArray(n); val l = FloatArray(n); val h = FloatArray(n)
            for (k in 0 until n) { p[k] = i.readUnsignedByte() / 255f; l[k] = i.readUnsignedByte() / 255f; h[k] = i.readUnsignedByte() / 255f }
            Analysis(bpm, fb, dur, bms, p, l, h)
        }
    } catch (e: Exception) { null }

    private fun analyze(ctx: Context, uri: String, onProgress: (Float) -> Unit): Analysis? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, Uri.parse(uri), null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var float = false
            val codec = MediaCodec.createDecoderByType(mime)
            // Always given back to Android, even on an error: decoders are few, a lost one breaks the player's sound.
            try {
            codec.configure(fmt, null, null, 0)
            codec.start()

            // Blocks of ~11.6 ms (512 frames at 44.1 kHz): fine enough for the tempo and a sharp waveform.
            var block = 512
            val peaks = FloatArrayList(); val lows = FloatArrayList(); val highs = FloatArrayList(); val onset = FloatArrayList()
            var lp = 0.0; var lp2 = 0.0
            var kLow = 1 - exp(-2 * Math.PI * 160 / rate); var kHigh = 1 - exp(-2 * Math.PI * 2500 / rate)
            var n = 0; var pk = 0.0; var sLow = 0.0; var sHigh = 0.0; var sAll = 0.0
            var prevLow = 0.0; var prevAll = 0.0
            val maxFrames = 12L * 60 * 48000
            var frames = 0L

            fun sample(x: Double) {
                lp += (x - lp) * kLow
                lp2 += (x - lp2) * kHigh
                val hi = x - lp2
                val a = abs(x); if (a > pk) pk = a
                sLow += lp * lp; sHigh += hi * hi; sAll += x * x
                if (++n >= block) {
                    val low = sqrt(sLow / n); val high = sqrt(sHigh / n); val all = sqrt(sAll / n)
                    peaks.add(pk.toFloat()); lows.add(low.toFloat()); highs.add(high.toFloat())
                    onset.add((max(0.0, low - prevLow) * 1.6 + max(0.0, all - prevAll)).toFloat())
                    prevLow = low; prevAll = all
                    n = 0; pk = 0.0; sLow = 0.0; sHigh = 0.0; sAll = 0.0
                }
            }

            val info = MediaCodec.BufferInfo()
            var inDone = false; var outDone = false
            var lastReport = 0L
            while (!outDone && frames < maxFrames) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    if (float) {
                        val fb = buf.asFloatBuffer()
                        while (fb.remaining() >= channels) {
                            var s = 0.0; repeat(channels) { s += fb.get() }; sample(s / channels); frames++
                        }
                    } else {
                        val sb = buf.asShortBuffer()
                        while (sb.remaining() >= channels) {
                            var s = 0.0; repeat(channels) { s += sb.get() / 32768.0 }; sample(s / channels); frames++
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    if (durUs > 0 && info.presentationTimeUs - lastReport > 2_000_000) {
                        lastReport = info.presentationTimeUs; onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                    }
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    if (peaks.size == 0) {
                        block = (rate / 86.0).roundToInt().coerceAtLeast(64)
                        kLow = 1 - exp(-2 * Math.PI * 160 / rate); kHigh = 1 - exp(-2 * Math.PI * 2500 / rate)
                    }
                }
            }
            try { codec.stop() } catch (e: Exception) { }
            if (peaks.size < 200) return null

            val blockMs = block * 1000f / rate
            val p = peaks.toArray(); val l = lows.toArray(); val h = highs.toArray()
            normalize(p); normalize(l); normalize(h)
            val (bpm, first) = tempo(onset.toArray(), blockMs)
            return Analysis(bpm, first, (frames * 1000L / rate), blockMs, p, l, h)
            } finally {
                try { codec.stop() } catch (e: Exception) { }
                try { codec.release() } catch (e: Exception) { }
            }
        } finally {
            ex.release()
        }
    }

    private fun normalize(a: FloatArray) {
        val sorted = a.copyOf().also { it.sort() }
        val top = sorted[(sorted.size * 0.995).toInt().coerceAtMost(sorted.size - 1)].coerceAtLeast(1e-6f)
        for (i in a.indices) a[i] = (a[i] / top).coerceIn(0f, 1f)
    }

    /** Tempo by autocorrelation of the onsets (bass hits), then the phase of the beat grid. */
    private fun tempo(o: FloatArray, blockMs: Float): Pair<Float, Long> {
        val n = o.size
        val mean = o.average().toFloat()
        val x = FloatArray(n) { (o[it] - mean).coerceAtLeast(0f) }
        val perSec = 1000f / blockMs
        val minLag = (perSec * 60 / 190).toInt().coerceAtLeast(2)
        val maxLag = (perSec * 60 / 65).toInt() + 1
        val use = minOf(n, (perSec * 120).toInt()) // two minutes are enough
        val start = if (n > use) (n - use) / 3 else 0
        val r = FloatArray(maxLag * 2 + 2)
        for (lag in minLag..maxLag * 2) {
            if (lag >= r.size) break
            var s = 0.0
            var i = start
            val end = start + use - lag
            while (i < end) { s += x[i] * x[i + lag]; i++ }
            r[lag] = s.toFloat()
        }
        var best = -1f; var bestLag = 0
        for (lag in minLag..maxLag) {
            val bpm = 60 * perSec / lag
            // Most dance and pop music sits between 85 and 160 BPM: a gentle weight in that range.
            val w = if (bpm in 85f..160f) 1.0f else 0.82f
            val v = (r[lag] + 0.5f * r.getOrElse(lag * 2) { 0f }) * w
            if (v > best) { best = v; bestLag = lag }
        }
        if (bestLag == 0 || best <= 0f) return 0f to 0L
        // Parabolic fit around the peak for a finer tempo.
        val y0 = r[bestLag - 1]; val y1 = r[bestLag]; val y2 = r[bestLag + 1]
        val d = (y0 - 2 * y1 + y2).let { if (abs(it) < 1e-9f) 0f else 0.5f * (y0 - y2) / it }.coerceIn(-0.5f, 0.5f)
        var bpm = 60 * perSec / (bestLag + d)
        while (bpm < 78) bpm *= 2
        while (bpm > 172) bpm /= 2
        bpm = (bpm * 10).roundToInt() / 10f

        val beat = 60 * perSec / bpm
        var bestPhase = 0; var bestSum = -1.0
        for (ph in 0 until beat.toInt().coerceAtLeast(1)) {
            var s = 0.0; var k = 0
            while (true) {
                val idx = (ph + k * beat).roundToInt()
                if (idx >= n || k > 400) break
                s += x[idx]; k++
            }
            if (s > bestSum) { bestSum = s; bestPhase = ph }
        }
        return bpm to (bestPhase * blockMs).toLong()
    }

    private class FloatArrayList {
        private var a = FloatArray(4096); var size = 0; private set
        fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
        fun toArray() = a.copyOf(size)
    }
}
