package com.musicflow.play.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Live radios (iRadio) that can go back in time: while a radio plays, its sound is kept on the phone (about 45 minutes
 * at 128 kbps, in the app's cache, removed when the radio stops). The player reads from there, so it can go back
 * 15 s, forward 15 s, come back to the live, and a pause goes on where it stopped.
 *
 * Only radios that send one endless stream (most of them). Radios in HLS (.m3u8) use the player's own window.
 * The song titles a radio sends (ICY) are kept with the sound and given back at the right moment.
 */
object TimeShift {
    /** Room kept on the phone: about 50 min at 128 kbps, 20 min at 320 kbps. */
    private const val CAP = 48L shl 20
    /** Bytes never read near the oldest end (they may be written over at any moment). */
    private const val MARGIN = 256L shl 10
    /** "Live" starts this far behind the newest sound: the player starts at once, without waiting. */
    private const val LIVE_MS = 3000L
    /** A radio paused this long stops being kept (no data spent for nothing); it comes back live. */
    private const val IDLE_STOP_MS = 20 * 60_000L
    /** Song titles are given back to the player every this many bytes. */
    private const val META = 16000

    private val radios = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var dir: File? = null
    @Volatile private var rec: Recorder? = null
    /** Where the next opening of the radio starts (a byte of the kept sound), -1 = live. */
    @Volatile private var startAt = -1L
    /** The byte of the kept sound the player started from: its position counts from there. */
    @Volatile private var servedPos = 0L
    private var count = 0

    fun init(cacheDir: File) {
        dir = cacheDir
        // Left by a version that was stopped hard: removed.
        cacheDir.listFiles { f -> f.name.startsWith("timeshift-") }?.forEach { it.delete() }
    }

    /** This address is a live radio that can be kept (not HLS). */
    fun mark(url: String) { if (url.startsWith("http")) radios += url }

    /** The player's sources: radios through the kept sound, everything else as before. */
    fun factory(up: DataSource.Factory): DataSource.Factory = DataSource.Factory { Tap(up) }

    /** No radio any more: the kept sound is dropped. */
    fun stop() {
        val r = synchronized(this) { val r = rec; rec = null; startAt = -1; r }
        r?.stop()
    }

    // ---- For the player screen (main thread) ----

    private fun current(exo: ExoPlayer): Recorder? {
        val r = rec ?: return null
        return r.takeIf { it.alive && it.url == exo.currentMediaItem?.localConfiguration?.uri?.toString() }
    }

    /** How far behind the live the radio is, in ms (0 when live or not a radio). */
    fun behindMs(): Long {
        val exo = com.musicflow.play.PlaybackService.exo ?: return 0
        if (!Items.isRadio(exo.currentMediaItem)) return 0
        val r = current(exo)
        if (r != null) {
            val rate = r.rate()
            val heard = servedPos + exo.currentPosition * rate
            return ((r.edge() - heard) / rate - LIVE_MS).toLong().coerceAtLeast(0)
        }
        // HLS: the player's own live window.
        if (!exo.isCurrentMediaItemLive || !exo.isCurrentMediaItemSeekable || exo.currentTimeline.isEmpty) return 0
        val w = exo.currentTimeline.getWindow(exo.currentMediaItemIndex, Timeline.Window())
        return (w.defaultPositionMs - exo.currentPosition).coerceAtLeast(0)
    }

    /** True when the radio playing can go back in time. */
    fun canShift(): Boolean {
        val exo = com.musicflow.play.PlaybackService.exo ?: return false
        if (!Items.isRadio(exo.currentMediaItem)) return false
        return current(exo) != null || (exo.isCurrentMediaItemLive && exo.isCurrentMediaItemSeekable)
    }

    /** Back (negative) or forward in the radio. False when it can't go further. */
    fun jump(deltaMs: Long): Boolean {
        val exo = com.musicflow.play.PlaybackService.exo ?: return false
        if (!Items.isRadio(exo.currentMediaItem)) return false
        val r = current(exo)
        if (r != null) {
            val rate = r.rate()
            val heard = (servedPos + exo.currentPosition * rate).toLong()
            val target = heard + (deltaMs * rate).toLong()
            if (deltaMs > 0 && target >= r.edge() - (LIVE_MS * rate).toLong()) return live()
            val to = target.coerceAtLeast(r.oldest())
            if (deltaMs < 0 && heard - to < (2000 * rate)) return false
            startAt = to
            restart(exo)
            return true
        }
        if (!exo.isCurrentMediaItemLive || !exo.isCurrentMediaItemSeekable || exo.currentTimeline.isEmpty) return false
        val w = exo.currentTimeline.getWindow(exo.currentMediaItemIndex, Timeline.Window())
        val to = exo.currentPosition + deltaMs
        if (deltaMs > 0 && to >= w.defaultPositionMs) { exo.seekToDefaultPosition(); return true }
        if (deltaMs < 0 && exo.currentPosition <= 1000) return false
        exo.seekTo(to.coerceAtLeast(0))
        return true
    }

    /** Back to the live of the radio. */
    fun live(): Boolean {
        val exo = com.musicflow.play.PlaybackService.exo ?: return false
        if (!Items.isRadio(exo.currentMediaItem)) return false
        if (current(exo) != null) { startAt = -1; restart(exo) } else exo.seekToDefaultPosition()
        return true
    }

    /** The radio opened again from another moment of the kept sound (it plays on if it was playing). */
    private fun restart(exo: ExoPlayer) {
        val play = exo.playWhenReady
        exo.stop()
        exo.seekToDefaultPosition()
        exo.prepare()
        exo.playWhenReady = play
    }

    private fun takeStart(): Long = synchronized(this) { val s = startAt; startAt = -1; s }

    private fun recorderFor(url: String, spec: DataSpec, up: DataSource.Factory): Recorder {
        rec?.takeIf { it.alive && it.url == url }?.let { return it }
        val d = dir ?: throw IOException("No room to keep the radio")
        // Opened here, like before: a radio that does not answer fails the same way (its other addresses are tried).
        val src = up.createDataSource()
        src.open(spec)
        val r = Recorder(url, src, File(d, "timeshift-${++count}.bin"), spec)
        val old = synchronized(this) { val o = rec; rec = r; startAt = -1; o }
        old?.stop()
        r.start()
        return r
    }

    /** What the player reads: the kept sound of a radio, or the usual source for anything else. */
    private class Tap(private val up: DataSource.Factory) : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var plain: DataSource? = null
        private var r: Recorder? = null
        private var spec: DataSpec? = null
        private var pos = 0L
        private var icy = false
        private var untilMeta = META
        private var meta: ByteArray? = null
        private var metaAt = 0
        private var lastTitle: ByteArray? = null

        override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }

        override fun open(dataSpec: DataSpec): Long {
            val url = dataSpec.uri.toString()
            if (url !in radios || dataSpec.position != 0L) {
                val p = up.createDataSource()
                listeners.forEach { p.addTransferListener(it) }
                plain = p
                return p.open(dataSpec)
            }
            spec = dataSpec
            val rr = recorderFor(url, dataSpec, up)
            r = rr
            pos = rr.startPosition(takeStart(), LIVE_MS)
            servedPos = pos
            icy = dataSpec.httpRequestHeaders.entries.any { it.key.equals("Icy-MetaData", true) && it.value == "1" }
            untilMeta = META; meta = null; metaAt = 0; lastTitle = null
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            plain?.let { return it.read(buffer, offset, length) }
            val rr = r ?: return C.RESULT_END_OF_INPUT
            if (length == 0) return 0
            if (icy) {
                meta?.let { m ->
                    val n = minOf(length, m.size - metaAt)
                    System.arraycopy(m, metaAt, buffer, offset, n)
                    metaAt += n
                    if (metaAt >= m.size) { meta = null; untilMeta = META }
                    return n
                }
                if (untilMeta == 0) { meta = block(rr.titleAt(pos)); metaAt = 0; return read(buffer, offset, length) }
            }
            val want = if (icy) minOf(length, untilMeta) else length
            val from = rr.waitFor(pos, spec!!)
            // Paused so long that this part was written over: on from the oldest sound kept.
            if (from > pos) servedPos += from - pos
            val n = rr.copy(from, buffer, offset, want, spec!!)
            pos = from + n
            if (icy) untilMeta -= n
            return n
        }

        /** A title block as the radio sends it (only when the title changed; else an empty one). */
        private fun block(t: ByteArray?): ByteArray {
            if (t == null || (lastTitle != null && t.contentEquals(lastTitle))) return byteArrayOf(0)
            lastTitle = t
            val n = minOf(255, (t.size + 15) / 16)
            return ByteArray(1 + n * 16).also { it[0] = n.toByte(); System.arraycopy(t, 0, it, 1, minOf(t.size, n * 16)) }
        }

        override fun getUri(): Uri? = plain?.uri ?: spec?.uri

        override fun getResponseHeaders(): Map<String, List<String>> {
            plain?.let { return it.responseHeaders }
            val h = r?.headers ?: return emptyMap()
            val out = LinkedHashMap<String, List<String>>()
            for ((k, v) in h) if (!k.isNullOrEmpty() && !k.equals("icy-metaint", true) && !k.equals("content-length", true)) out[k] = v
            if (icy) out["icy-metaint"] = listOf(META.toString())
            return out
        }

        override fun close() {
            plain?.close(); plain = null
            r = null
        }
    }

    /** Reads the radio without stop and keeps its sound in a file of the cache, used as a ring. */
    private class Recorder(val url: String, private val src: DataSource, private val file: File, private val spec: DataSpec) {
        private val raf = RandomAccessFile(file, "rw")
        private val lock = Object()
        @Volatile var alive = true
        private var failure: Exception? = null
        private var w = 0L
        val headers: Map<String, List<String>> = try { src.responseHeaders } catch (e: Exception) { emptyMap() }
        private val metaint = header("icy-metaint")?.trim()?.toIntOrNull() ?: 0
        private val bitrate = header("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull()?.takeIf { it in 16..640 }
        /** (byte, time it came) about 4 times a second. */
        private val stamps = ArrayDeque<LongArray>()
        private val titles = ArrayDeque<Pair<Long, ByteArray>>()
        private val born = System.currentTimeMillis()
        @Volatile private var lastRead = born
        private val thread = Thread({ run() }, "Tunedrift radio")

        private fun header(k: String) = headers.entries.firstOrNull { it.key.equals(k, true) }?.value?.firstOrNull()

        fun start() = thread.start()

        fun stop() {
            alive = false
            synchronized(lock) { lock.notifyAll() }
            thread.interrupt()
        }

        private fun run() {
            val buf = ByteArray(16384)
            var audioLeft = metaint
            var metaLeft = -1 // -1: sound, -2: the length byte comes, > 0: title bytes left
            val metaBuf = ByteArrayOutputStream()
            try {
                while (alive) {
                    if (System.currentTimeMillis() - lastRead > IDLE_STOP_MS) break
                    val n = src.read(buf, 0, buf.size)
                    if (n == C.RESULT_END_OF_INPUT) throw IOException("The radio stopped sending")
                    if (n <= 0) continue
                    if (metaint <= 0) { append(buf, 0, n); continue }
                    var i = 0
                    while (i < n) {
                        when {
                            metaLeft == -2 -> {
                                metaLeft = (buf[i].toInt() and 0xFF) * 16; i++
                                metaBuf.reset()
                                if (metaLeft == 0) { metaLeft = -1; audioLeft = metaint }
                            }
                            metaLeft > 0 -> {
                                val k = minOf(metaLeft, n - i)
                                metaBuf.write(buf, i, k); i += k; metaLeft -= k
                                if (metaLeft == 0) { title(metaBuf.toByteArray()); metaLeft = -1; audioLeft = metaint }
                            }
                            else -> {
                                val k = minOf(audioLeft, n - i)
                                append(buf, i, k); i += k; audioLeft -= k
                                if (audioLeft == 0) metaLeft = -2
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (alive) { failure = e; android.util.Log.w("Tunedrift", "Radio kept sound stopped", e) }
            } finally {
                alive = false
                try { src.close() } catch (e: Exception) { }
                synchronized(lock) {
                    try { raf.close() } catch (e: Exception) { }
                    lock.notifyAll()
                }
                file.delete()
            }
        }

        private fun title(raw: ByteArray) {
            val end = raw.indexOfLast { it != 0.toByte() } + 1
            if (end <= 0) return
            synchronized(lock) {
                titles.addLast(w to raw.copyOf(end))
                while (titles.size > 1 && titles.elementAt(1).first <= oldestLocked()) titles.removeFirst()
            }
        }

        private fun append(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            synchronized(lock) {
                if (!alive) return
                val now = System.currentTimeMillis()
                if (stamps.isEmpty() || now - stamps.last()[1] >= 250) stamps.addLast(longArrayOf(w, now))
                val p = w % CAP
                val first = minOf(len.toLong(), CAP - p).toInt()
                raf.seek(p); raf.write(b, off, first)
                if (len > first) { raf.seek(0); raf.write(b, off + first, len - first) }
                w += len
                while (stamps.size > 2 && stamps.elementAt(1)[0] <= oldestLocked()) stamps.removeFirst()
                lock.notifyAll()
            }
        }

        private fun oldestLocked() = (w - CAP + MARGIN).coerceAtLeast(0)

        fun oldest(): Long = synchronized(lock) { oldestLocked() }
        fun edge(): Long = synchronized(lock) { w }

        /** Bytes per ms of the radio: the bitrate it says, else measured once the first burst is past. */
        fun rate(): Double {
            bitrate?.let { return it / 8.0 }
            synchronized(lock) {
                val now = System.currentTimeMillis()
                val s = stamps.firstOrNull { it[1] >= born + 5000 }
                if (s != null && now - s[1] >= 8000 && w > s[0]) return ((w - s[0]).toDouble() / (now - s[1])).coerceIn(2.0, 80.0)
            }
            return 16.0
        }

        /** Where a player starts: the place asked for, else just behind the newest sound. */
        fun startPosition(asked: Long, liveMs: Long): Long {
            val rate = rate()
            synchronized(lock) {
                val o = oldestLocked()
                return if (asked >= 0) asked.coerceIn(o, w) else (w - (liveMs * rate).toLong()).coerceIn(o, maxOf(o, w))
            }
        }

        /** The title the radio was sending at this byte. */
        fun titleAt(at: Long): ByteArray? = synchronized(lock) { titles.lastOrNull { it.first <= at }?.second ?: titles.firstOrNull()?.second }

        private fun lost(dataSpec: DataSpec, why: String) = HttpDataSource.HttpDataSourceException(
            failure?.message ?: why, dataSpec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_READ)

        /** Waits for sound at this byte; gives the byte to read from (later when this one was written over). */
        fun waitFor(at: Long, dataSpec: DataSpec): Long {
            synchronized(lock) {
                lastRead = System.currentTimeMillis()
                val until = lastRead + 20_000
                while (alive && w <= at) {
                    val left = until - System.currentTimeMillis()
                    if (left <= 0) throw lost(dataSpec, "The radio sends nothing")
                    try { lock.wait(minOf(left, 500)) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException() }
                }
                if (!alive) throw lost(dataSpec, "The radio stopped")
                return at.coerceAtLeast(oldestLocked())
            }
        }

        fun copy(at: Long, b: ByteArray, off: Int, len: Int, dataSpec: DataSpec): Int {
            synchronized(lock) {
                if (!alive) throw lost(dataSpec, "The radio stopped")
                val n = minOf(len.toLong(), w - at).toInt()
                if (n <= 0) return 0
                val p = at % CAP
                val first = minOf(n.toLong(), CAP - p).toInt()
                raf.seek(p); raf.readFully(b, off, first)
                if (n > first) { raf.seek(0); raf.readFully(b, off + first, n - first) }
                return n
            }
        }
    }
}
