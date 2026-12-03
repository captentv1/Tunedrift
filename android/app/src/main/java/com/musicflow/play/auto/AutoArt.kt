package com.musicflow.play.auto

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.musicflow.play.Td
import com.musicflow.play.media.Artwork
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

/**
 * The covers for Android Auto (and the lock screen of recent Android): Auto only shows pictures given as a
 * content:// address it can open itself. Each address names a song, an album, an artist, a playlist or a picture
 * online; the picture is made once (the same cover as in the app) and kept in the cache.
 */
object AutoArt {
    const val AUTHORITY = "com.musicflow.play.art"
    private const val SIZE = 320

    fun b64(s: String): String = Base64.encodeToString(s.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    fun unb64(s: String): String = try { String(Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)) } catch (e: Exception) { "" }

    private fun make(kind: String, value: String): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(kind).appendPath(value).build()

    /** A song of the phone or of an imported playlist (its tdstream address). */
    fun song(uri: String): Uri = make("s", b64(uri))
    fun album(key: String): Uri = make("a", b64(key))
    fun artist(key: String): Uri = make("r", b64(key))
    fun playlist(id: Long): Uri = make("p", id.toString())
    /** A picture online (a mix, an artist of Deezer). */
    fun web(url: String): Uri? = if (url.isBlank()) null else make("u", b64(url))

    /** The app's own icon for a tab or a folder (monochrome vectors, as Auto wants for its tabs). */
    fun icon(ctx: Context, res: Int): Uri = Uri.parse("android.resource://${ctx.packageName}/$res")

    private fun dir(ctx: Context) = File(ctx.cacheDir, "auto-art").apply { mkdirs() }

    private fun hash(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The picture behind an address, as a JPEG file in the cache (null: none anywhere). */
    fun file(ctx: Context, uri: Uri): File? {
        val seg = uri.pathSegments
        if (seg.size < 2) return null
        val kind = seg[0]; val value = seg[1]
        val f = File(dir(ctx), hash("$kind/$value") + ".jpg")
        // Kept a week: a cover changed in the app comes back here after that (or at once after "Clear cache").
        if (f.length() > 0 && System.currentTimeMillis() - f.lastModified() < 7L * 86_400_000) return f
        val bmp = runBlocking { withTimeoutOrNull(12_000) { load(ctx, kind, value) } } ?: return null
        val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        tmp.renameTo(f)
        return f
    }

    private suspend fun load(ctx: Context, kind: String, value: String): Bitmap? {
        Td.init(ctx)
        val lib = Td.repo.library.value
        suspend fun ofSong(u: String): Bitmap? {
            lib.byUri[u]?.let { return Artwork.load(ctx, it.uri, it.path, SIZE) }
            val t = com.musicflow.play.online.Remote.parse(u) ?: return null
            return Artwork.forStream(ctx, t.cover, t.title, t.artist, t.album, SIZE)
        }
        // A group of songs: the first one with its own picture, else the first one's cover found online.
        suspend fun ofGroup(songs: List<com.musicflow.play.data.Song>): Bitmap? =
            songs.take(6).firstNotNullOfOrNull { Artwork.load(ctx, it.uri, it.path, SIZE, web = false) }
                ?: songs.firstOrNull()?.let { Artwork.load(ctx, it.uri, it.path, SIZE) }
        return when (kind) {
            "s" -> ofSong(unb64(value))
            "a" -> lib.album(unb64(value))?.let { ofGroup(it.songs) }
            "r" -> lib.artist(unb64(value))?.let { ofGroup(it.songs) }
            "p" -> {
                val p = Td.repo.playlists.value.firstOrNull { it.id == value.toLongOrNull() } ?: return null
                p.shownCover(true).takeIf { it.isNotEmpty() }?.let { Artwork.loadUrl(it, SIZE) }
                    ?: p.entries.take(4).firstNotNullOfOrNull { e -> ofSong(e.song.uri) }
            }
            "u" -> Artwork.loadUrl(unb64(value), SIZE)
            else -> null
        }
    }

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }
}

/** Gives Android Auto the covers (read only, pictures only). */
class AutoArtProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read only")
        val ctx = context ?: throw FileNotFoundException()
        val f = try { AutoArt.file(ctx, uri) } catch (e: Exception) { null } ?: throw FileNotFoundException("No cover")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
