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

    private fun apply(f: File, e: TagEdit) {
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
                val art = ArtworkFactory.getNew()
                art.binaryData = bytes
                art.mimeType = if (bytes.size > 3 && bytes[0] == 0x89.toByte()) "image/png" else "image/jpeg"
                art.pictureType = 3
                tag.deleteArtworkField()
                tag.setField(art)
            } catch (x: Exception) { }
        }
        af.commit()
    }

    /** Writes [edit] into the song. Android may first ask the person (NeedPermission): then call again. */
    suspend fun write(ctx: Context, song: Song, edit: TagEdit): TagResult = withContext(Dispatchers.IO) {
        try {
            val direct = File(song.path)
            if (song.path.isNotEmpty() && direct.canWrite()) {
                apply(direct, edit)
                MediaScannerConnection.scanFile(ctx, arrayOf(direct.absolutePath), null, null)
                return@withContext TagResult.Ok
            }
            val uri = Uri.parse(song.uri)
            val tmp = File(ctx.cacheDir, "tags-edit." + song.ext.ifEmpty { "mp3" })
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            apply(tmp, edit)
            try {
                ctx.contentResolver.openOutputStream(uri, "wt")!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            } catch (e: SecurityException) {
                tmp.delete()
                if (Build.VERSION.SDK_INT >= 30) {
                    return@withContext TagResult.NeedPermission(MediaStore.createWriteRequest(ctx.contentResolver, listOf(uri)).intentSender)
                }
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                    return@withContext TagResult.NeedPermission(e.userAction.actionIntent.intentSender)
                }
                return@withContext TagResult.Failed("Android does not let the app change this file.")
            }
            tmp.delete()
            if (song.path.isNotEmpty()) MediaScannerConnection.scanFile(ctx, arrayOf(song.path), null, null)
            TagResult.Ok
        } catch (e: Throwable) {
            TagResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Asks once for the right to change several songs (Android 11 and newer), before a batch of writes. */
    fun writeRequest(ctx: Context, songs: List<Song>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30 && songs.any { it.path.isEmpty() || !File(it.path).canWrite() })
            MediaStore.createWriteRequest(ctx.contentResolver, songs.map { Uri.parse(it.uri) }).intentSender else null

    /** Deletes songs (Android asks the person first on recent versions). */
    fun deleteRequest(ctx: Context, uris: List<String>): IntentSender? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createDeleteRequest(ctx.contentResolver, uris.map { Uri.parse(it) }).intentSender else null
}
