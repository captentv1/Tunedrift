package com.musicflow.play.online

import android.content.Context
import com.musicflow.play.Td
import java.io.File

/**
 * The cover the person chose for a playlist: a picture of the phone (kept in the app), a link, or a playlist's
 * cover found on Spotify, YouTube or Deezer. Empty: the playlist shows its source's cover or its songs' covers.
 */
object PlaylistCovers {
    private fun key(id: Long) = "pl_cover:$id"
    private fun dir(ctx: Context) = File(ctx.filesDir, "plcovers").apply { mkdirs() }

    fun of(id: Long): String = try { Td.prefs.sp.getString(key(id), "").orEmpty() } catch (e: Exception) { "" }

    /** A picture found online (its address). */
    fun setUrl(id: Long, url: String) {
        dropFile(id)
        Td.prefs.sp.edit().putString(key(id), url.trim()).apply()
        Td.repo.touchPlaylist(id)
    }

    /** A picture of the phone (JPEG bytes), kept by the app: a new name each time, so the new one shows at once. */
    fun setImage(ctx: Context, id: Long, bytes: ByteArray) {
        dropFile(id)
        val f = File(dir(ctx), "$id-${System.currentTimeMillis()}.jpg")
        f.writeBytes(com.musicflow.play.media.CoverSources.square(bytes) ?: bytes)
        Td.prefs.sp.edit().putString(key(id), f.absolutePath).apply()
        Td.repo.touchPlaylist(id)
    }

    /** Back to the automatic cover. */
    fun clear(id: Long) {
        dropFile(id)
        Td.prefs.sp.edit().remove(key(id)).apply()
        Td.repo.touchPlaylist(id)
    }

    private fun dropFile(id: Long) {
        val now = of(id)
        if (now.startsWith("/")) try { File(now).delete() } catch (e: Exception) { }
    }
}
