package com.musicflow.play.media

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.musicflow.play.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

data class TagEdit(
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val year: String,
    val track: String,
    val lyrics: String? = null,
    val cover: ByteArray? = null,
)

sealed class TagResult {
    object Ok : TagResult()
    class NeedPermission(val sender: IntentSender) : TagResult()
    class Failed(val message: String) : TagResult()
}

/** Song info written into the file itself (every format jaudiotagger knows: MP3, FLAC, M4A, OGG, Opus, WAV…). */
object Tags {
    init {
        try {
            Logger.getLogger("org.jaudiotagger").level = Level.OFF
            TagOptionSingleton.getInstance().isAndroid = true
        } catch (e: Throwable) { }
    }

    private fun readable(ctx: Context, song: Song): Pair<File, Boolean> {
        val direct = File(song.path)
        if (song.path.isNotEmpty() && direct.canRead()) return direct to false
        val tmp = File(ctx.cacheDir, "tags-read." + song.ext.ifEmpty { "mp3" })
        ctx.contentResolver.openInputStream(Uri.parse(song.uri))!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        return tmp to true
    }

    fun readLyrics(ctx: Context, song: Song): String? {
        if (song.size > 80L * 1024 * 1024) return null
        val (f, temp) = readable(ctx, song)
        try {
            val tag = AudioFileIO.read(f).tag ?: return null
            return tag.getFirst(FieldKey.LYRICS)?.takeIf { it.isNotBlank() }
        } finally { if (temp) f.delete() }
    }

    suspend fun read(ctx: Context, song: Song): TagEdit = withContext(Dispatchers.IO) {
        try {
            val (f, temp) = readable(ctx, song)
            try {
                val tag = AudioFileIO.read(f).tag
                fun g(k: FieldKey) = try { tag?.getFirst(k).orEmpty() } catch (e: Exception) { "" }
                TagEdit(g(FieldKey.TITLE).ifEmpty { song.title }, g(FieldKey.ARTIST).ifEmpty { song.artist }, g(FieldKey.ALBUM).ifEmpty { song.album },
                    g(FieldKey.ALBUM_ARTIST), g(FieldKey.GENRE).ifEmpty { song.genre }, g(FieldKey.YEAR).ifEmpty { if (song.year > 0) "${song.year}" else "" },
                    g(FieldKey.TRACK).ifEmpty { if (song.trackNo > 0) "${song.trackNo}" else "" }, g(FieldKey.LYRICS))
            } finally { if (temp) f.delete() }
        } catch (e: Throwable) {
            TagEdit(song.title, song.artist, song.album, song.albumArtist, song.genre, if (song.year > 0) "${song.year}" else "", if (song.trackNo > 0) "${song.trackNo}" else "")
        }
    }

    /**
     * The cover as jaudiotagger needs it on Android: its own Android picture refuses to give its size, so FLAC and
     * Ogg files silently got no cover. Here the size is read from the picture itself.
     */
    private class SizedArt(base: org.jaudiotagger.tag.images.Artwork) : org.jaudiotagger.tag.images.Artwork by base {
        override fun setImageFromData() = true
    }

    private fun mimeOf(b: ByteArray) = if (b.size > 3 && b[0] == 0x89.toByte()) "image/png" else "image/jpeg"

    private fun sizeOf(b: ByteArray): Pair<Int, Int> = try {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
        maxOf(o.outWidth, 0) to maxOf(o.outHeight, 0)
    } catch (e: Throwable) { 0 to 0 }

    private fun artwork(bytes: ByteArray): org.jaudiotagger.tag.images.Artwork {
        val art = ArtworkFactory.getNew()
        art.binaryData = bytes
        art.mimeType = mimeOf(bytes)
        art.pictureType = 3
        art.description = ""
        val (w, h) = sizeOf(bytes)
        art.width = w; art.height = h
        return SizedArt(art)
    }

    /** All the song info, cover and lyrics written into the file itself, so every app and file manager sees them. */
    fun apply(f: File, e: TagEdit) {
        val ext = f.extension.lowercase()
        if (ext == "opus" || ext == "webm") { if (!applyWithFfmpeg(f, e)) throw Exception("Could not write the tags"); return }
        val af = AudioFileIO.read(f)
        val tag = af.tagOrCreateAndSetDefault
        fun set(k: FieldKey, v: String) {
            try { if (v.isBlank()) tag.deleteField(k) else tag.setField(k, v.trim()) } catch (x: Exception) { }
        }
        set(FieldKey.TITLE, e.title); set(FieldKey.ARTIST, e.artist); set(FieldKey.ALBUM, e.album)
        set(FieldKey.ALBUM_ARTIST, e.albumArtist); set(FieldKey.GENRE, e.genre); set(FieldKey.YEAR, e.year)
        set(FieldKey.TRACK, e.track.filter { it.isDigit() })
        e.lyrics?.let { set(FieldKey.LYRICS, it) }
        e.cover?.let { bytes ->
            try {
                val art = artwork(bytes)
                tag.deleteArtworkField()
                tag.setField(art)
            } catch (x: Exception) { }
        }
        af.commit()
    }

    /** The FLAC picture block (also how Ogg and Opus files carry their cover, in base64). */
    private fun pictureBlock(b: ByteArray): ByteArray {
        val (w, h) = sizeOf(b)
        val mime = mimeOf(b).toByteArray()
        val o = java.io.ByteArrayOutputStream()
        val d = java.io.DataOutputStream(o)
        d.writeInt(3); d.writeInt(mime.size); d.write(mime); d.writeInt(0)
        d.writeInt(w); d.writeInt(h); d.writeInt(24); d.writeInt(0)
        d.writeInt(b.size); d.write(b); d.flush()
        return o.toByteArray()
    }

    /** The picture inside a file, or null. */
    private fun pictureIn(f: File): ByteArray? = try {
        val r = android.media.MediaMetadataRetriever()
        try { r.setDataSource(f.absolutePath); r.embeddedPicture } finally { r.release() }
    } catch (x: Throwable) { null }

    private fun ffmpeg(args: List<String>, out: File): Boolean = try {
        val s = com.arthenica.ffmpegkit.FFmpegKit.executeWithArguments(args.toTypedArray())
        com.arthenica.ffmpegkit.ReturnCode.isSuccess(s.returnCode) && out.length() > 1024
    } catch (x: Throwable) { false }

    /** Opus (which jaudiotagger can't write): the file is copied as it is by FFmpeg, with its info, cover and lyrics. */
    private fun applyWithFfmpeg(f: File, e: TagEdit): Boolean {
        val out = File(f.parentFile, "tags-${System.nanoTime()}.${f.extension}")
        val args = arrayListOf("-y", "-hide_banner", "-loglevel", "error", "-i", f.absolutePath, "-map", "0:a", "-c", "copy", "-map_metadata", "0")
        fun meta(k: String, v: String?) { if (v != null) args += listOf("-metadata", "$k=${v.trim()}") }
        meta("title", e.title); meta("artist", e.artist); meta("album", e.album); meta("album_artist", e.albumArtist)
        meta("genre", e.genre); meta("date", e.year); meta("track", e.track.filter { it.isDigit() }); meta("LYRICS", e.lyrics)
        // No new cover: the one of the file is put back (FFmpeg drops it while copying).
        if (f.extension.lowercase() == "opus") (e.cover ?: pictureIn(f))?.let { meta("METADATA_BLOCK_PICTURE", android.util.Base64.encodeToString(pictureBlock(it), android.util.Base64.NO_WRAP)) }
        args += out.absolutePath
        return try {
            val ok = ffmpeg(args, out)
            if (ok) out.copyTo(f, overwrite = true)
            ok
        } catch (x: Throwable) { false } finally { out.delete() }
    }

    /**
     * [f] put again in a clean file [out]: same sound (nothing is encoded again), same info and cover. For files that
     * play but that Android can't measure (cut at the end, or "fragmented" M4A).
     */
    fun rebuild(f: File, out: File): Boolean {
        val ext = f.extension.lowercase()
        val args = arrayListOf("-y", "-hide_banner", "-loglevel", "error", "-i", f.absolutePath, "-map", "0:a:0", "-c", "copy", "-map_metadata", "0")
        val cover = pictureIn(f)
        if (ext == "opus") cover?.let { args += listOf("-metadata", "METADATA_BLOCK_PICTURE=" + android.util.Base64.encodeToString(pictureBlock(it), android.util.Base64.NO_WRAP)) }
        if (ext == "m4a") args += listOf("-movflags", "+faststart")
        args += out.absolutePath
        if (!ffmpeg(args, out)) return false
        if (ext != "opus" && ext != "webm") try {
            val old = AudioFileIO.read(f).tag
            val af = AudioFileIO.read(out)
            val tag = af.tagOrCreateAndSetDefault
            for (k in listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.YEAR, FieldKey.TRACK, FieldKey.GENRE, FieldKey.LYRICS))
                try { old?.getFirst(k)?.takeIf { it.isNotBlank() }?.let { tag.setField(k, it) } } catch (x: Exception) { }
            if (cover != null) { tag.deleteArtworkField(); tag.setField(artwork(cover)) }
            af.commit()
        } catch (x: Throwable) { }
        return true
    }

    /** One song written at a time (two at once shared their work file and could mix up). */
    private val writing = kotlinx.coroutines.sync.Mutex()

    /**
     * Writes [edit] into the song. Android may first ask the person (NeedPermission): then call again. The work is
     * done on a copy, which is checked, then put in the same file: a failure never damages the song.
     */
    suspend fun write(ctx: Context, song: Song, edit: TagEdit): TagResult = withContext(Dispatchers.IO) {
        writing.lock()
        val uri = Uri.parse(song.uri)
        val tmp = File(ctx.cacheDir, "tags-edit-${System.nanoTime()}." + song.ext.ifEmpty { "mp3" })
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val before = SongCheck.lengthMs(tmp)
            apply(tmp, edit)
            val after = SongCheck.lengthMs(tmp)
            if (before > 0 && kotlin.math.abs(after - before) > 2000) return@withContext TagResult.Failed("This file could not be changed safely: it stays as it was.")
            try {
                if (!SongFiles.overwrite(ctx, song.uri, song.path, tmp)) return@withContext TagResult.Failed("The file could not be written.")
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 30) {
                    return@withContext TagResult.NeedPermission(MediaStore.createWriteRequest(ctx.contentResolver, listOf(uri)).intentSender)
                }
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                    return@withContext TagResult.NeedPermission(e.userAction.actionIntent.intentSender)
                }
                return@withContext TagResult.Failed("Android does not let the app change this file.")
            }
            if (song.path.isNotEmpty()) MediaScannerConnection.scanFile(ctx, arrayOf(song.path), null, null)
            TagResult.Ok
        } catch (e: Throwable) {
            TagResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally { tmp.delete(); writing.unlock() }
    }

    /** Asks once for the right to change several songs (Android 11 and newer), before a batch of writes. */
    fun writeRequest(ctx: Context, songs: List<Song>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30 && songs.any { it.path.isEmpty() || !File(it.path).canWrite() })
            MediaStore.createWriteRequest(ctx.contentResolver, songs.map { Uri.parse(it.uri) }).intentSender else null

    /** Deletes songs (Android asks the person first on recent versions). */
    /** To the phone's trash ([on]) or back from it (Android 11 and later; null before). */
    fun trashRequest(ctx: Context, uris: List<String>, on: Boolean): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30) try { MediaStore.createTrashRequest(ctx.contentResolver, uris.map { Uri.parse(it) }, on).intentSender } catch (e: Exception) { null } else null

    fun deleteRequest(ctx: Context, uris: List<String>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createDeleteRequest(ctx.contentResolver, uris.map { Uri.parse(it) }).intentSender else null
}
