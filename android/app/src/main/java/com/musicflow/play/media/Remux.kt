package com.musicflow.play.media

import android.content.ContentUris
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Songs downloaded from YouTube come as "fragmented" M4A (made for streaming: many small pieces). Some phones and
 * players decode them badly (a strange sound in the first minutes, a wrong length), and writing tags into them can
 * break them. They are rewritten here as a normal M4A, same sound (nothing is re-encoded), with their info kept.
 */
object Remux {
    /** A fragmented MP4: a "moof" box at the top level. */
    fun isFragmented(f: File): Boolean = try {
        RandomAccessFile(f, "r").use { r ->
            var pos = 0L
            val len = r.length()
            var found = false
            var n = 0
            while (pos + 8 <= len && n++ < 4000) {
                r.seek(pos)
                var size = r.readInt().toLong() and 0xffffffffL
                val type = ByteArray(4).also { r.readFully(it) }.toString(Charsets.ISO_8859_1)
                if (size == 1L) size = r.readLong() else if (size == 0L) size = len - pos
                if (type == "moof" || type == "mvex") { found = true; break }
                if (type == "moov") {
                    // mvex inside moov also means fragmented.
                    val end = pos + size; var p = pos + 8
                    while (p + 8 <= end) {
                        r.seek(p); val s = r.readInt().toLong() and 0xffffffffL
                        val t = ByteArray(4).also { r.readFully(it) }.toString(Charsets.ISO_8859_1)
                        if (t == "mvex") { found = true; break }
                        if (s < 8) break
                        p += s
                    }
                    if (found) break
                }
                if (size < 8) break
                pos += size
            }
            found
        }
    } catch (e: Exception) { false }

    /** [src] rewritten as a normal M4A in [dst] (the audio is copied as it is). */
    fun toPlainM4a(src: File, dst: File): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            if (fmt.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC) return false
            val m = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = m
            val out = m.addTrack(fmt)
            m.start()
            val size = if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024) else 256 * 1024
            val buf = ByteBuffer.allocate(size)
            val info = MediaCodec.BufferInfo()
            var count = 0
            while (true) {
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                m.writeSampleData(out, buf, info)
                count++
                ex.advance()
            }
            m.stop()
            return count > 100 && dst.length() > 10_000
        } catch (e: Throwable) {
            return false
        } finally {
            try { mux?.release() } catch (e: Throwable) { }
            ex.release()
        }
    }

    /** Rewrites [f] in place when it is fragmented, keeping its tags and cover. True when it was rewritten. */
    fun fix(f: File, cache: File): Boolean {
        if (!isFragmented(f)) return false
        val tmp = File(cache, "remux-${System.nanoTime()}.m4a")
        try {
            if (!toPlainM4a(f, tmp)) return false
            copyTags(f, tmp)
            tmp.copyTo(f, overwrite = true)
            return true
        } finally { tmp.delete() }
    }

    private val KEYS = listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.YEAR, FieldKey.TRACK, FieldKey.GENRE, FieldKey.LYRICS)

    private fun copyTags(from: File, to: File) {
        try {
            val old = AudioFileIO.read(from).tag ?: return
            val af = AudioFileIO.read(to)
            val tag = af.tagOrCreateAndSetDefault
            for (k in KEYS) try { old.getFirst(k)?.takeIf { it.isNotBlank() }?.let { tag.setField(k, it) } } catch (e: Exception) { }
            try { old.firstArtwork?.let { tag.setField(it) } } catch (e: Exception) { }
            af.commit()
        } catch (e: Throwable) { }
    }

    /**
     * Once: the songs the app downloaded before (its own files, so no permission is asked) are checked and the
     * fragmented ones rewritten. Returns how many were fixed.
     */
    fun repairDownloads(ctx: Context): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        var fixed = 0
        val col = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val sel = "${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Audio.Media.MIME_TYPE} = ?"
        try {
            ctx.contentResolver.query(col, arrayOf(MediaStore.Audio.Media._ID), sel, arrayOf(ctx.packageName, "audio/mp4"), null)?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(col, c.getLong(0))
                    val tmp = File(ctx.cacheDir, "repair-${c.getLong(0)}.m4a")
                    try {
                        ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: continue
                        if (fix(tmp, ctx.cacheDir)) {
                            ctx.contentResolver.openOutputStream(uri, "wt")?.use { o -> tmp.inputStream().use { it.copyTo(o) } }
                            fixed++
                        }
                    } catch (e: Throwable) { } finally { tmp.delete() }
                }
            }
        } catch (e: Throwable) { }
        return fixed
    }
}
