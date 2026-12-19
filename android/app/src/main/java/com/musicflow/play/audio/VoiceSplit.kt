package com.musicflow.play.audio

import android.net.Uri
import android.os.Build
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import com.musicflow.play.Td
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * AI karaoke (3.0): the voice and the music of a song are separated on the phone, without internet, by a small
 * neural network (Spleeter, 2 stems, run by sherpa-onnx). Then the song plays without the voice ("No voice") or with
 * the voice alone ("Voice only").
 *
 * The network and its native code are not in the APK (it would be 30 MB bigger for everyone): they are downloaded
 * once, the first time the feature is used (about 45 MB), from the "karaoke-ai-1" release of the repository (built
 * by .github/workflows/karaoke-pack.yml). The Google Play version hides the feature (Play forbids downloaded code).
 *
 * A song is separated once (about a minute for a 4-minute song), then its two parts are kept as small M4A files in
 * the app's own folder (the song itself is never changed). The player reads them instead of the song (see
 * [redirect], used by the player service).
 */
object VoiceSplit {
    const val OFF = 0
    const val NO_VOICE = 1
    const val VOICE_ONLY = 2

    private const val PACK_URL = "https://github.com/captentv1/Tunedrift/releases/download/karaoke-ai-1/karaoke-ai-%s.zip"
    private val FILES = listOf("libonnxruntime.so", "libsherpa-onnx-c-api.so", "libtdsep.so", "vocals.fp16.onnx", "accompaniment.fp16.onnx")
    private const val RATE = 44100
    /** Separated files kept at most (the oldest go first). */
    private const val KEEP_BYTES = 700L * 1024 * 1024

    /** What plays: the song as it is, without its voice, or its voice alone. Not kept after the app closes. */
    val mode = MutableStateFlow(OFF)
    /** What is happening, for the player: "Downloading the voice remover 40 %", "Removing the voice 35 %"… or "". */
    val status = MutableStateFlow("")
    /** Goes up each time a song's parts are ready (the player then reloads the song if it is playing). */
    val ready = MutableStateFlow(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var job: Job? = null
    private var handle = 0L
    @Volatile private var loadFailed = false

    /** The phone can do it: GitHub version, and a processor the pack exists for. */
    val supported: Boolean get() = !Td.isPlay && abi() != null && !loadFailed

    private fun abi(): String? = Build.SUPPORTED_ABIS.firstOrNull { it in setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    private val dir: File get() = File(Td.app.filesDir, "karaoke")
    private val songs: File get() = File(dir, "songs")

    /** The voice remover is on the phone (downloaded before). */
    fun installed(): Boolean = FILES.all { File(dir, it).length() > 0 }

    /** Space taken by the separated songs, in bytes. */
    fun usedBytes(): Long = songs.listFiles()?.sumOf { it.length() } ?: 0L

    /** Deletes the separated songs (they are made again when needed). */
    fun clear() { songs.listFiles()?.forEach { it.delete() }; ready.value++ }

    private fun key(uri: String) = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    private fun music(uri: String) = File(songs, key(uri) + ".music.m4a")
    private fun voice(uri: String) = File(songs, key(uri) + ".voice.m4a")

    /** Only songs on the phone (a downloaded file); songs played from the internet are left as they are. */
    fun canSplit(uri: String): Boolean = uri.startsWith("content://") || uri.startsWith("file://") || uri.startsWith("/")

    /** The file the player reads for [uri] in the current mode, or null to read the song itself. */
    fun redirect(uri: String): Uri? {
        val m = mode.value
        if (m == OFF || !canSplit(uri)) return null
        val f = if (m == NO_VOICE) music(uri) else voice(uri)
        return if (f.length() > 0) Uri.fromFile(f) else null
    }

    /** The parts of this song are ready. */
    fun isReady(uri: String): Boolean = music(uri).length() > 0 && voice(uri).length() > 0

    /** Turns the AI karaoke on or off. On: the playing song (then the next one) is prepared if needed. */
    fun setMode(m: Int) {
        mode.value = m
        if (m == OFF) {
            job?.cancel(); status.value = ""
            // The voice remover (its models, more than 45 MB) leaves the memory once the song being prepared stops.
            scope.launch { lock.withLock { if (mode.value == OFF) release() } }
        }
        ready.value++
    }

    /** The songs waiting to be prepared, and the one being prepared. */
    @Volatile private var queue: List<String> = emptyList()
    @Volatile private var working: String? = null

    /**
     * Prepares [uris] in order (the playing song, then the next ones), in the background. A new call replaces the
     * songs still waiting; the song being separated goes on if it is still wanted.
     */
    fun want(uris: List<String>) {
        if (mode.value == OFF || !supported) return
        val todo = uris.filter { canSplit(it) && !isReady(it) }.distinct()
        queue = todo
        val w = working
        if (job?.isActive == true && (w == null || w in todo)) return
        job?.cancel()
        if (todo.isEmpty()) return
        job = scope.launch {
            lock.withLock {
                while (isActive && mode.value != OFF) {
                    val u = queue.firstOrNull { !isReady(it) } ?: break
                    queue = queue - u
                    working = u
                    val ok = try { split(u) } catch (e: kotlinx.coroutines.CancellationException) { working = null; throw e } catch (e: Throwable) { false }
                    working = null
                    if (ok) { status.value = ""; ready.value++ }
                    else if (!status.value.startsWith("Could not") && !status.value.startsWith("The voice")) status.value = "Could not remove the voice of this song"
                }
            }
        }
    }

    // ---- The voice remover: downloaded once, then loaded ----

    private suspend fun install(): Boolean {
        if (installed()) return true
        val abi = abi() ?: return false
        status.value = "Downloading the voice remover…"
        val zip = File(Td.app.cacheDir, "karaoke-ai.zip")
        try {
            if (!download(String.format(PACK_URL, abi), zip) { pct -> status.value = "Downloading the voice remover $pct %" }) {
                status.value = "Could not download the voice remover (check the internet)"
                return false
            }
            val tmp = File(dir, "new").apply { deleteRecursively(); mkdirs() }
            ZipInputStream(zip.inputStream().buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = File(e.name).name
                    if (e.isDirectory || name !in FILES) continue
                    File(tmp, name).outputStream().use { z.copyTo(it) }
                }
            }
            if (!FILES.all { File(tmp, it).length() > 0 }) { tmp.deleteRecursively(); status.value = "Could not install the voice remover"; return false }
            for (f in FILES) { File(dir, f).delete(); File(tmp, f).renameTo(File(dir, f)) }
            tmp.deleteRecursively()
            return installed()
        } finally { zip.delete() }
    }

    /** Native code from the app's own folder, in the order it needs (the runtime, sherpa-onnx, then our bridge). */
    @Synchronized
    private fun engine(): Long {
        if (handle != 0L) return handle
        try {
            System.load(File(dir, "libonnxruntime.so").absolutePath)
            System.load(File(dir, "libsherpa-onnx-c-api.so").absolutePath)
            System.load(File(dir, "libtdsep.so").absolutePath)
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            handle = nCreate(File(dir, "vocals.fp16.onnx").absolutePath, File(dir, "accompaniment.fp16.onnx").absolutePath, threads)
        } catch (e: Throwable) {
            loadFailed = true
            handle = 0L
        }
        return handle
    }

    /** Frees the voice remover; [engine] loads it again the next time it is needed. */
    @Synchronized
    private fun release() {
        val h = handle
        if (h == 0L) return
        handle = 0L
        try { nDestroy(h) } catch (e: Throwable) { }
    }

    /**
     * Emulator test (ci/native_test.py, "aitest"): downloads the remover, loads it, separates one second of sound,
     * then a whole song of the library. Returns a line for the log.
     */
    suspend fun selfTest(uri: String?): String {
        if (!supported) return "result=unsupported abi=${abi()} play=${Td.isPlay}"
        val t0 = System.currentTimeMillis()
        if (!install()) return "result=nodownload status=${status.value}"
        val h = engine()
        if (h == 0L) return "result=noload"
        val one = try { nProcess(h, FloatArray(RATE + 8192), FloatArray(RATE + 8192), RATE)?.size == 4 } catch (e: Throwable) { false }
        if (!one) return "result=noprocess"
        if (uri == null) return "result=ok song=none sec=${(System.currentTimeMillis() - t0) / 1000}"
        val t1 = System.currentTimeMillis()
        // NO_VOICE makes the player prepare the playing song too (KaraokeSwap → want): one song at a time, under the
        // same lock, else both share the work folder and wipe each other's files.
        mode.value = NO_VOICE
        val ok = lock.withLock { try { split(uri) } catch (e: Throwable) { false } }
        val r = redirect(uri)
        mode.value = OFF
        return "result=${if (ok && r != null) "ok" else "nosong"} install=${(t1 - t0) / 1000}s split=${(System.currentTimeMillis() - t1) / 1000}s status=${status.value}"
    }

    // ---- One song ----

    private suspend fun split(uri: String): Boolean {
        if (!install()) return false
        val h = engine()
        if (h == 0L) { status.value = "The voice remover does not work on this phone"; return false }
        songs.mkdirs()
        val song = Td.repo.library.value.byUri[uri]
        val title = song?.title.orEmpty()
        val label = if (title.isNotBlank()) "Removing the voice of “$title”" else "Removing the voice"
        status.value = "$label…"
        val work = File(Td.app.cacheDir, "karaoke").apply { deleteRecursively(); mkdirs() }
        try {
            // 1. The song as plain sound (stereo, 44.1 kHz), read by FFmpeg: every format the app plays.
            val raw = File(work, "in.raw")
            // Read through Android's media access first, then (if that is refused, as for some songs) straight from
            // the file itself: the app may read the music files.
            val inputs = buildList {
                if (uri.startsWith("content://")) {
                    try { add(FFmpegKitConfig.getSafParameterForRead(Td.app, Uri.parse(uri))) } catch (e: Throwable) { }
                    song?.path?.takeIf { it.isNotEmpty() && File(it).canRead() }?.let { add(it) }
                } else add(Uri.parse(uri).path ?: uri)
            }
            val read = inputs.any { input ->
                raw.delete()
                ffmpeg("-y", "-hide_banner", "-loglevel", "error", "-i", input, "-vn", "-ac", "2", "-ar", "$RATE", "-f", "f32le", raw.absolutePath) && raw.length() >= 8
            }
            if (!read) { status.value = "Could not read this song to remove its voice"; return false }
            // 2. Separated by pieces of 30 s that overlap by 2 s (blended), so a long mix never fills the memory.
            val outM = File(work, "music.raw"); val outV = File(work, "voice.raw")
            if (!separate(h, raw, outM, outV) { pct -> status.value = "$label $pct %" }) { status.value = "Could not remove the voice of this song (the voice remover stopped)"; return false }
            raw.delete()
            // 3. Kept as small M4A files.
            val m = File(work, "music.m4a"); val v = File(work, "voice.m4a")
            if (!encode(outM, m) || !encode(outV, v)) { status.value = "Could not save the song without its voice (is the phone full?)"; return false }
            coroutineContext.ensureActive()
            trim()
            if (!m.renameTo(music(uri))) m.copyTo(music(uri), true)
            if (!v.renameTo(voice(uri))) v.copyTo(voice(uri), true)
            return isReady(uri)
        } finally {
            work.deleteRecursively()
        }
    }

    private suspend fun separate(h: Long, raw: File, outM: File, outV: File, progress: (Int) -> Unit): Boolean {
        val total = raw.length() / 8  // frames (2 floats of 4 bytes)
        val chunk = 30L * RATE
        val overlap = 2 * RATE
        var prev: Array<FloatArray>? = null  // the last [overlap] frames of the piece before (4 channels)
        RandomAccessFile(raw, "r").use { inp ->
            outM.outputStream().buffered(1 shl 16).use { om ->
                outV.outputStream().buffered(1 shl 16).use { ov ->
                    var start = 0L
                    while (start < total) {
                        coroutineContext.ensureActive()
                        val n = minOf(chunk, total - start).toInt()
                        val bytes = ByteArray(n * 8)
                        inp.seek(start * 8); inp.readFully(bytes)
                        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                        // A little silence after: the network gives back the whole piece.
                        val l = FloatArray(n + 8192); val r = FloatArray(n + 8192)
                        for (i in 0 until n) { l[i] = fb.get(2 * i); r[i] = fb.get(2 * i + 1) }
                        val o = nProcess(h, l, r, RATE) ?: return false
                        if (o.size < 4 || o.any { it.size < n }) return false
                        // Blends the start of this piece into the end of the one before.
                        val p = prev
                        if (p != null) {
                            val k = minOf(overlap, n)
                            for (c in 0 until 4) for (i in 0 until k) { val w = i.toFloat() / k; o[c][i] = p[c][i] * (1 - w) + o[c][i] * w }
                        }
                        val last = start + n >= total
                        val keep = if (last) n else n - overlap
                        writePcm(ov, o[0], o[1], keep)
                        writePcm(om, o[2], o[3], keep)
                        prev = if (last) null else Array(4) { c -> o[c].copyOfRange(n - overlap, n) }
                        progress(((start + n) * 100 / total).toInt().coerceIn(0, 99))
                        if (last) break
                        start += n - overlap
                    }
                }
            }
        }
        return true
    }

    private fun writePcm(out: java.io.OutputStream, l: FloatArray, r: FloatArray, n: Int) {
        val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            b.putShort((l[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            b.putShort((r[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        out.write(b.array())
    }

    private fun encode(pcm: File, dst: File): Boolean =
        ffmpeg("-y", "-hide_banner", "-loglevel", "error", "-f", "s16le", "-ar", "$RATE", "-ac", "2", "-i", pcm.absolutePath,
            "-c:a", "aac", "-b:a", "192k", dst.absolutePath) && dst.length() > 1024

    private fun ffmpeg(vararg args: String): Boolean = try {
        ReturnCode.isSuccess(FFmpegKit.executeWithArguments(arrayOf(*args)).returnCode)
    } catch (e: Throwable) { false }

    /** The oldest separated songs go when they take too much space. */
    private fun trim() {
        val all = songs.listFiles()?.sortedBy { it.lastModified() } ?: return
        var size = all.sumOf { it.length() }
        for (f in all) { if (size <= KEEP_BYTES) break; size -= f.length(); f.delete() }
    }

    private fun download(url: String, dst: File, progress: (Int) -> Unit): Boolean {
        var address = url
        var hops = 0
        while (true) {
            val c = (java.net.URL(address).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 20000; readTimeout = 30000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Tunedrift")
            }
            val code = c.responseCode
            if (code in 300..399 && hops < 8) {
                val next = c.getHeaderField("Location") ?: return false
                c.disconnect()
                address = java.net.URL(java.net.URL(address), next).toString()
                if (!address.startsWith("https://")) return false
                hops++; continue
            }
            if (code != 200) { c.disconnect(); return false }
            val len = c.contentLengthLong
            var got = 0L; var shown = -1
            c.inputStream.use { i -> dst.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    o.write(buf, 0, n); got += n
                    if (len > 0) { val p = (got * 100 / len).toInt(); if (p != shown) { shown = p; progress(p) } }
                }
            } }
            return len <= 0 || got == len
        }
    }

    // The bridge (ci/karaoke/tdsep.c): [voice L, voice R, music L, music R] at 44.1 kHz.
    @JvmStatic private external fun nCreate(vocals: String, music: String, threads: Int): Long
    @JvmStatic private external fun nRate(h: Long): Int
    @JvmStatic private external fun nDestroy(h: Long)
    @JvmStatic private external fun nProcess(h: Long, left: FloatArray, right: FloatArray, rate: Int): Array<FloatArray>?
}
