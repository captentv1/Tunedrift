package com.musicflow.play.online

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.musicflow.play.Td
import java.io.File

/**
 * What makes a song from the internet start at once the next time:
 *  - its YouTube page, kept for a month (no search any more);
 *  - the address of its sound, kept until YouTube makes it expire (about 6 hours), also when the app is closed;
 *  - the sound already heard, in the app's cache (150 MB, the oldest goes first, Android can empty it).
 */
object Sounds {
    /** The sound of a song: its YouTube [page] and the [url] to read. */
    class Sound(val page: String, val url: String) {
        private fun q(name: String) = try { Uri.parse(url).getQueryParameter(name).orEmpty() } catch (e: Exception) { "" }
        /** Its size in bytes, 0 when not known. */
        val size: Long by lazy { q("clen").toLongOrNull() ?: 0L }
        /**
         * The file itself, whatever address leads to it. The format, the size and the date of the file are part of it:
         * pieces of two different files are never mixed. "" when they are not known: that sound is not kept.
         */
        val file: String by lazy { if (size <= 0 || q("itag").isEmpty() || q("lmt").isEmpty()) "" else listOf(page.substringAfter("v=").substringBefore('&'), q("itag"), q("lmt"), size).joinToString("-") }
        /** Ten minutes before YouTube's own time, so a song that starts can also finish loading. */
        val expired: Boolean get() = (q("expire").toLongOrNull() ?: 0L) * 1000 - 10 * 60_000L < System.currentTimeMillis()
    }

    private const val ROOM = 150L shl 20
    /** The start of a song made ready before it is asked for: about 15 seconds. */
    private const val HEAD = 256L shl 10
    private const val MONTH = 30 * 24 * 3600_000L

    private val urls by lazy { Td.app.getSharedPreferences("online_sounds", Context.MODE_PRIVATE) }
    private val pages by lazy { Td.app.getSharedPreferences("online_pages", Context.MODE_PRIVATE) }

    /** A song was already played from the internet on this phone. */
    fun used(): Boolean = pages.all.isNotEmpty()

    fun page(key: String): String? {
        val v = pages.getString(key, null) ?: return null
        val at = v.substringBefore('\n').toLongOrNull() ?: 0L
        return v.substringAfter('\n').takeIf { System.currentTimeMillis() - at < MONTH && it.isNotEmpty() }
    }

    /** The sound of this song, when it can be played now: its address still works, or all of it is in the cache. */
    fun get(key: String): Sound? {
        val v = urls.getString(key, null)?.split('\n') ?: return null
        val s = Sound(v.getOrNull(1) ?: return null, v.getOrNull(2) ?: return null)
        return s.takeIf { !it.expired || whole(it) }
    }

    @Synchronized
    fun put(key: String, s: Sound) {
        val now = System.currentTimeMillis()
        keep(urls, key, "$now\n${s.page}\n${s.url}", 300)
        keep(pages, key, "$now\n${s.page}", 3000)
    }

    /** The address no longer works. Its page stays, unless [page] is true (the video itself is gone). */
    fun forget(key: String, page: Boolean = false) {
        urls.edit().remove(key).apply()
        if (page) pages.edit().remove(key).apply()
    }

    /** Written, and the oldest quarter dropped when there are more than [max]. */
    private fun keep(p: android.content.SharedPreferences, key: String, value: String, max: Int) {
        val e = p.edit().putString(key, value)
        val all = p.all
        if (all.size > max) all.entries.sortedBy { it.value.toString().substringBefore('\n').toLongOrNull() ?: 0L }.take(max / 4).forEach { e.remove(it.key) }
        e.apply()
    }

    // ---- The sound itself ----

    private val cache: SimpleCache? by lazy {
        try {
            SimpleCache(File(Td.app.cacheDir, "online-sound"), LeastRecentlyUsedCacheEvictor(ROOM), androidx.media3.database.StandaloneDatabaseProvider(Td.app))
        } catch (e: Throwable) { android.util.Log.w("Tunedrift", "No cache for the online sound", e); null }
    }

    private val web by lazy { OkHttpDataSource.Factory(Online.quick).setUserAgent(Online.UA) }

    /** Reads [s] from the cache, and from the internet for what is not there yet. */
    fun source(s: Sound): androidx.media3.datasource.DataSource {
        val c = cache
        return if (c == null || s.file.isEmpty()) web.createDataSource()
        else CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory(web).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
    }

    /**
     * What to ask for. The end is always given: YouTube slows down a request without an end ("send me everything")
     * nearly to the speed of the music itself.
     */
    fun spec(s: Sound, from: DataSpec): DataSpec = from.buildUpon().setUri(Uri.parse(s.url)).setKey(s.file.ifEmpty { null })
        .apply { if (s.size > from.position && from.length < 0) setLength(s.size - from.position) }.build()

    private fun whole(s: Sound) = s.file.isNotEmpty() && try { cache?.isCached(s.file, 0, s.size) == true } catch (e: Exception) { false }

    /** The first seconds of [s] put in the cache, on Wi-Fi only (nothing spent on mobile data for a song maybe never played). */
    fun head(s: Sound) {
        val c = cache ?: return
        if (s.file.isEmpty() || Td.prefs.offline.value || Online.onMobileData()) return
        val n = minOf(HEAD, s.size)
        if (c.isCached(s.file, 0, n)) return
        try { CacheWriter(source(s) as CacheDataSource, DataSpec.Builder().setUri(Uri.parse(s.url)).setKey(s.file).setLength(n).build(), null, null).cache() } catch (e: Exception) { }
    }
}
