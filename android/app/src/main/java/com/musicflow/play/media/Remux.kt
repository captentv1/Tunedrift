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
            m.release(); mux = null
            // Android writes the index (moov) after the sound: moved to the front, where the tag writer (and every
            // player) expects it, or the title, album and cover could not be written.
            return count > 100 && dst.length() > 10_000 && faststart(dst)
        } catch (e: Throwable) {
            return false
        } finally {
            try { mux?.release() } catch (e: Throwable) { }
            ex.release()
        }
    }

    private class Box(val type: String, val start: Long, val size: Long, val header: Int)

    private fun boxes(r: RandomAccessFile, from: Long, to: Long): List<Box> {
        val out = ArrayList<Box>()
        var pos = from
        while (pos + 8 <= to) {
            r.seek(pos)
            var size = r.readInt().toLong() and 0xffffffffL
            val type = ByteArray(4).also { r.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) { size = r.readLong(); header = 16 } else if (size == 0L) size = to - pos
            if (size < header) break
            out.add(Box(type, pos, size, header))
            pos += size
        }
        return out
    }

    /** "ftyp, mdat, moov" becomes "ftyp, moov, mdat", with the chunk offsets of the index moved by the size of moov. */
    fun faststart(f: File): Boolean = try {
        val tmp = File(f.path + ".fs")
        RandomAccessFile(f, "r").use { r ->
            val top = boxes(r, 0, r.length())
            val moov = top.firstOrNull { it.type == "moov" } ?: return false
            val mdat = top.firstOrNull { it.type == "mdat" } ?: return false
            if (moov.start < mdat.start) return true
            val mb = ByteArray(moov.size.toInt()); r.seek(moov.start); r.readFully(mb)
            val buf = ByteBuffer.wrap(mb)
            // Every stco / co64 inside moov: offsets + moov.size (moov now comes before the sound).
            fun walk(from: Int, to: Int) {
                var p = from
                while (p + 8 <= to) {
                    val size = buf.getInt(p).toLong() and 0xffffffffL
                    val type = String(mb, p + 4, 4, Charsets.ISO_8859_1)
                    if (size < 8 || p + size > to) return
                    when (type) {
                        "trak", "mdia", "minf", "stbl", "edts", "udta" -> walk(p + 8, (p + size).toInt())
                        "stco" -> { val n = buf.getInt(p + 12); for (i in 0 until n) { val o = p + 16 + i * 4; buf.putInt(o, ((buf.getInt(o).toLong() and 0xffffffffL) + moov.size).toInt()) } }
                        "co64" -> { val n = buf.getInt(p + 12); for (i in 0 until n) { val o = p + 16 + i * 8; buf.putLong(o, buf.getLong(o) + moov.size) } }
                    }
                    p += size.toInt()
                }
            }
            walk(moov.header, mb.size)
            tmp.outputStream().buffered().use { o ->
                for (b in top) {
                    if (b === moov) continue
                    if (b === mdat) o.write(mb)
                    val chunk = ByteArray(256 * 1024); var left = b.size; r.seek(b.start)
                    while (left > 0) { val n = r.read(chunk, 0, minOf(chunk.size.toLong(), left).toInt()); if (n <= 0) break; o.write(chunk, 0, n); left -= n }
                }
            }
        }
        // mdat must have been after everything moved: only then are the new offsets right.
        tmp.copyTo(f, overwrite = true); tmp.delete(); true
    } catch (e: Throwable) { false }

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
    /** Index (moov) after the sound (mdat): what Android's muxer writes. */
    private fun moovLast(f: File): Boolean = try {
        RandomAccessFile(f, "r").use { r -> val b = boxes(r, 0, r.length()); val mo = b.indexOfFirst { it.type == "moov" }; val md = b.indexOfFirst { it.type == "mdat" }; mo >= 0 && md >= 0 && mo > md }
    } catch (e: Exception) { false }

    /**
     * The songs the app downloaded (its own files, so no permission is asked) are checked: fragmented ones are
     * rewritten, ones whose index is at the end are put right, and when they have no title, album or cover, these
     * are found again (from the file name and the Deezer catalog). Returns how many were fixed.
     */
    suspend fun repairDownloads(ctx: Context): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        var fixed = 0
        val col = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val sel = "${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Audio.Media.MIME_TYPE} = ?"
        try {
            ctx.contentResolver.query(col, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME), sel, arrayOf(ctx.packageName, "audio/mp4"), null)?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(col, c.getLong(0))
                    val name = c.getString(1).orEmpty().substringBeforeLast('.')
                    val tmp = File(ctx.cacheDir, "repair-${c.getLong(0)}.m4a")
                    try {
                        ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: continue
                        var changed = fix(tmp, ctx.cacheDir)
                        if (!changed && moovLast(tmp)) changed = faststart(tmp)
                        if (retag(tmp, name)) changed = true
                        if (changed) {
                            ctx.contentResolver.openOutputStream(uri, "wt")?.use { o -> tmp.inputStream().use { it.copyTo(o) } }
                            ctx.contentResolver.update(uri, android.content.ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                            fixed++
                        }
                    } catch (e: Throwable) { } finally { tmp.delete() }
                }
            }
        } catch (e: Throwable) { }
        return fixed
    }

    /** A file with no album or no cover: title and artist from its name ("Artist - Title"), the rest from Deezer. */
    private suspend fun retag(f: File, fileName: String): Boolean = try {
        val af = AudioFileIO.read(f)
        val tag = af.tagOrCreateAndSetDefault
        val hasAlbum = tag.getFirst(FieldKey.ALBUM).isNotBlank()
        val hasCover = tag.firstArtwork != null
        if (hasAlbum && hasCover) false else {
            val named = if (" - " in fileName) com.musicflow.play.data.Library.fromFileName(fileName, com.musicflow.play.Td.prefs.dlNaming.value == "title-artist")
                else "" to fileName.trim()
            val artist = tag.getFirst(FieldKey.ARTIST).ifBlank { named.first }
            val title = tag.getFirst(FieldKey.TITLE).ifBlank { named.second }
            val sec = (af.audioHeader?.trackLength ?: 0)
            val hit = com.musicflow.play.online.Deezer.searchTracks(title, artist, sec).firstOrNull { it.sure }
                ?.let { com.musicflow.play.online.Deezer.full(it) }
            if (title.isNotBlank()) tag.setField(FieldKey.TITLE, title)
            if (artist.isNotBlank()) tag.setField(FieldKey.ARTIST, artist)
            if (hit != null) {
                if (!hasAlbum && hit.album.isNotBlank()) tag.setField(FieldKey.ALBUM, hit.album)
                if (hit.albumArtist.isNotBlank()) tag.setField(FieldKey.ALBUM_ARTIST, hit.albumArtist)
                if (hit.year.isNotBlank()) try { tag.setField(FieldKey.YEAR, hit.year) } catch (e: Exception) { }
                if (hit.trackNo > 0) try { tag.setField(FieldKey.TRACK, hit.trackNo.toString()) } catch (e: Exception) { }
                if (hit.genre.isNotBlank()) tag.setField(FieldKey.GENRE, hit.genre)
                if (!hasCover) com.musicflow.play.online.Deezer.bytes(hit.cover)?.let { b ->
                    val art = org.jaudiotagger.tag.images.ArtworkFactory.getNew(); art.binaryData = b; art.mimeType = "image/jpeg"; art.pictureType = 3
                    tag.setField(art)
                }
            }
            af.commit()
            true
        }
    } catch (e: Throwable) { false }
}
