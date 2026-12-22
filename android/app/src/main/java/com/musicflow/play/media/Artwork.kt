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

/** Covers: the picture in the file, else cover.jpg / folder.jpg next to it, else found online. Kept in memory once loaded. */
object Artwork {
    // At most 48 MB, and an eighth of the app's memory on small phones (it was 48 MB everywhere).
    private val cache = object : LruCache<String, Bitmap>(minOf(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())
    private val colors = LruCache<String, Int>(400)
    private val gate = Semaphore(4)

    fun cached(key: String, size: Int): Bitmap? = cache.get("$key@$size")
    fun isMissing(key: String, size: Int) = "$key@$size".let { it in missing && !retryDue(it) }

    /**
     * The cover of a song of the phone: the picture in the file, else cover.jpg / folder.jpg next to it, else the one
     * found online for it (title and artist, kept on the phone). Null only when there is none anywhere.
     */
    suspend fun load(ctx: Context, uri: String, path: String, size: Int, web: Boolean = true): Bitmap? {
        val key = "$uri@$size"
        cache.get(key)?.let { return it }
        if (key in missing && !retryDue(key)) return null
        val local = gate.withPermit {
            withContext(Dispatchers.IO) { cache.get(key) ?: decode(ctx, uri, path, size) }
        }
        val bmp = local ?: online(ctx, uri, size, web)
        if (bmp == null && !web) return null
        if (bmp != null) { cache.put(key, bmp); missing.remove(key); failedAt.remove(key) } else { missing.add(key); failedAt[key] = System.currentTimeMillis() }
        return bmp
    }

    /** Whether the song has its own cover (in the file or next to it), without looking online. */
    suspend fun hasOwnCover(ctx: Context, uri: String, path: String): Boolean {
        if (cache.get("$uri@140") != null) return true
        return gate.withPermit { withContext(Dispatchers.IO) { decode(ctx, uri, path, 140)?.also { cache.put("$uri@140", it) } != null } }
    }

    /** The cover found online for a song of the library that has none in its file. */
    private suspend fun online(ctx: Context, uri: String, size: Int, web: Boolean = true): Bitmap? {
        val s = try { com.musicflow.play.Td.repo.library.value.byUri[uri] } catch (e: Exception) { null } ?: return null
        if (!web) return Covers.stored(ctx, s.title, s.artist)?.let { f -> withContext(Dispatchers.IO) { try { decodeBytes(f.readBytes(), size) } catch (e: Exception) { null } } }
        return Covers.find(ctx, s.title, s.artist, s.album, (s.durationMs / 1000).toInt(), size)
    }

    /**
     * The cover of a song that is not on the phone (played from the internet, a file opened from another app):
     * its own picture address first, else the one found online by title and artist.
     */
    suspend fun forStream(ctx: Context, url: String, title: String, artist: String, album: String = "", size: Int): Bitmap? {
        // A YouTube picture (16:9, black bars) only when the album's cover can't be found.
        val video = url.contains("ytimg.com") || url.contains("googleusercontent.com") || url.contains("ggpht.com")
        if (url.isNotBlank() && !video) loadUrl(url, size)?.let { return it }
        if (title.isNotBlank()) {
            val key = "web:" + Covers.key(title, artist) + "@$size"
            cache.get(key)?.let { return it }
            Covers.find(ctx, title, artist, album, 0, size)?.let { cache.put(key, it); return it }
        }
        return if (video) loadUrl(url, size) else null
    }

    /**
     * The cover for the notification, the lock screen, the widgets, Bluetooth and Android Auto: the song's picture,
     * whatever it comes from (its file, the internet).
     */
    suspend fun forMetadata(ctx: Context, md: androidx.media3.common.MediaMetadata, mediaId: String?, size: Int): Bitmap? {
        val uri = md.extras?.getString(com.musicflow.play.player.Items.EXTRA_URI) ?: mediaId
        val song = uri?.let { try { com.musicflow.play.Td.repo.library.value.byUri[it] } catch (e: Exception) { null } }
        if (song != null) load(ctx, song.uri, song.path, size)?.let { return it }
        // A file opened from another app: the picture in it.
        if (song == null && uri != null && (uri.startsWith("content:") || uri.startsWith("file:"))) load(ctx, uri, "", size)?.let { return it }
        md.artworkData?.let { b -> withContext(Dispatchers.IO) { decodeBytes(b, size) }?.let { return it } }
        val art = md.artworkUri?.toString().orEmpty()
        // A radio of iRadio: only its own logo (a cover looked for by the station's name would be some other one).
        if (md.extras?.getBoolean(com.musicflow.play.online.Radios.EXTRA_RADIO) == true)
            return (if (art.startsWith("http")) art else uri?.let { streamCovers[it] }.orEmpty()).takeIf { it.isNotEmpty() }?.let { loadUrl(it, size) }
        val web = if (art.startsWith("http")) art else uri?.let { streamCovers[it] ?: com.musicflow.play.online.Remote.parse(it)?.cover }.orEmpty()
        return forStream(ctx, web, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(), md.albumTitle?.toString().orEmpty(), size)
    }

    /** Covers of the songs played from the internet, by their address (set when a stream starts). */
    val streamCovers = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** When a cover could not be loaded: tried again after a while (no network, a server that was slow). */
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun retryDue(key: String) = System.currentTimeMillis() - (failedAt[key] ?: 0L) > 90_000L

    suspend fun loadUrl(url: String, size: Int): Bitmap? {
        if (url.isBlank()) return null
        val key = "$url@$size"
        cache.get(key)?.let { return it }
        if (key in missing && !retryDue(key)) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                cache.get(key) ?: try {
                    // A picture kept on the phone (a playlist's cover picked in the gallery).
                    if (url.startsWith("/")) return@withContext decodeBytes(File(url).readBytes(), size)?.also { cache.put(key, it); missing.remove(key) }
                    // Seen before: kept on the phone, so the playlists show their cover without a connection too.
                    val kept = webFile(url)
                    if (kept.isFile) decodeBytes(kept.readBytes(), size)?.let { cache.put(key, it); missing.remove(key); return@withContext it }
                    com.musicflow.play.online.Online.guard()
                    // The app's shared connections (kept open: the next cover of the same site comes faster).
                    val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").build()
                    val bytes = com.musicflow.play.online.Online.quick.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null } ?: throw java.io.IOException("cover")
                    decodeBytes(bytes, size)?.also { keepWeb(kept, bytes); cache.put(key, it); missing.remove(key) }
                } catch (e: Exception) { null } ?: run { missing.add(key); failedAt[key] = System.currentTimeMillis(); null }
            }
        }
    }

    private fun webDir() = File(com.musicflow.play.Td.app.cacheDir, "webcovers").apply { mkdirs() }
    private fun webFile(url: String) = File(webDir(), java.security.MessageDigest.getInstance("MD5").digest(url.toByteArray()).joinToString("") { "%02x".format(it) })
    private val webWrites = java.util.concurrent.atomic.AtomicInteger()

    /** Written aside then renamed (never half a picture); about 60 MB at most, the oldest go first. */
    private fun keepWeb(f: File, bytes: ByteArray) {
        try {
            val part = File(f.path + "." + System.nanoTime())
            part.writeBytes(bytes)
            if (!part.renameTo(f)) part.delete()
            if (webWrites.getAndIncrement() % 50 != 0) return
            var total = 0L
            for (x in webDir().listFiles().orEmpty().sortedByDescending { it.lastModified() }) { total += x.length(); if (total > 60_000_000L) x.delete() }
        } catch (e: Exception) { }
    }

    fun clear() { cache.evictAll(); missing.clear(); failedAt.clear() }

    /**
     * Songs whose cover was just changed: Android's own thumbnail of them can stay the old one for a while, so the
     * picture is read from the file itself.
     */
    private val edited = java.util.Collections.synchronizedSet(HashSet<String>())

    fun forget(uri: String) {
        edited.add(uri)
        val snap = cache.snapshot().keys.filter { it.startsWith("$uri@") }
        snap.forEach { cache.remove(it) }
        missing.removeAll { it.startsWith("$uri@") }
    }

    private fun decode(ctx: Context, uri: String, path: String, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29 && uri !in edited) {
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
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        // Never much bigger than asked: a 1000 px cover is 4 MB in memory, too big to hand to Android's notification.
        val side = maxOf(bmp.width, bmp.height)
        if (side <= size * 5 / 4) return bmp
        val k = size.toFloat() / side
        return Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * k).toInt()), maxOf(1, (bmp.height * k).toInt()), true).also { if (it !== bmp) bmp.recycle() }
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
