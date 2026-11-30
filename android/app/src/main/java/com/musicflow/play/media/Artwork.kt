package com.musicflow.play.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Covers: the picture in the file, else cover.jpg / folder.jpg next to it. Kept in memory once loaded. */
object Artwork {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())
    private val colors = LruCache<String, Int>(400)
    private val gate = Semaphore(4)

    fun cached(key: String, size: Int): Bitmap? = cache.get("$key@$size")
    fun isMissing(key: String, size: Int) = "$key@$size" in missing

    suspend fun load(ctx: Context, uri: String, path: String, size: Int): Bitmap? {
        val key = "$uri@$size"
        cache.get(key)?.let { return it }
        if (key in missing) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                cache.get(key) ?: (decode(ctx, uri, path, size)?.also { cache.put(key, it) } ?: run { missing.add(key); null })
            }
        }
    }

    suspend fun loadUrl(url: String, size: Int): Bitmap? {
        if (url.isBlank()) return null
        val key = "$url@$size"
        cache.get(key)?.let { return it }
        if (key in missing) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 10000
                    val bytes = c.inputStream.use { it.readBytes() }
                    decodeBytes(bytes, size)?.also { cache.put(key, it) }
                } catch (e: Exception) { missing.add(key); null }
            }
        }
    }

    fun clear() { cache.evictAll(); missing.clear() }

    fun forget(uri: String) {
        val snap = cache.snapshot().keys.filter { it.startsWith("$uri@") }
        snap.forEach { cache.remove(it) }
        missing.removeAll { it.startsWith("$uri@") }
    }

    private fun decode(ctx: Context, uri: String, path: String, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return ctx.contentResolver.loadThumbnail(Uri.parse(uri), Size(size, size), null)
            } catch (e: Exception) { }
        }
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(uri))
                r.embeddedPicture?.let { b -> decodeBytes(b, size)?.let { return it } }
            } finally { r.release() }
        } catch (e: Exception) { }
        if (path.isNotEmpty()) {
            val dir = File(path).parentFile
            for (n in listOf("cover.jpg", "folder.jpg", "front.jpg", "cover.png", "Cover.jpg", "Folder.jpg", "AlbumArt.jpg")) {
                val f = File(dir, n)
                try {
                    if (f.canRead()) decodeBytes(f.readBytes(), size)?.let { return it }
                } catch (e: Exception) { }
            }
        }
        return null
    }

    fun decodeBytes(b: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= size && o.outHeight / (s * 2) >= size) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    /** A bright color of the cover, for the backgrounds of the player. */
    fun mainColor(key: String, bmp: Bitmap): Int {
        colors.get(key)?.let { return it }
        val small = Bitmap.createScaledBitmap(bmp, 24, 24, true)
        var best = 0f; var pick = Color.GRAY
        val hsv = FloatArray(3)
        val counts = HashMap<Int, Float>()
        for (x in 0 until 24) for (y in 0 until 24) {
            val c = small.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            if (hsv[2] < 0.15f) continue
            val bucket = (hsv[0] / 20f).toInt()
            counts[bucket] = (counts[bucket] ?: 0f) + hsv[1] * hsv[2] + 0.05f
        }
        val top = counts.maxByOrNull { it.value }?.key
        for (x in 0 until 24) for (y in 0 until 24) {
            val c = small.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            if (top != null && (hsv[0] / 20f).toInt() != top) continue
            val score = hsv[1] * 0.7f + hsv[2] * 0.3f
            if (score > best) { best = score; pick = c }
        }
        Color.colorToHSV(pick, hsv)
        hsv[1] = (hsv[1] * 1.15f).coerceIn(0.25f, 0.9f); hsv[2] = hsv[2].coerceIn(0.55f, 0.95f)
        val out = Color.HSVToColor(hsv)
        colors.put(key, out)
        if (small != bmp) small.recycle()
        return out
    }
}
