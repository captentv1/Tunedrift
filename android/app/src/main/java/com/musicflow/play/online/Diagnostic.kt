package com.musicflow.play.online

import android.content.Context
import android.os.StatFs
import com.musicflow.play.Td
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** MusicFlow's "diagnostic" and "clean": what works for downloading, and the unfinished files left behind. */
object Diagnostic {
    data class Line(val name: String, val ok: Boolean, val detail: String)

    suspend fun run(ctx: Context): List<Line> = withContext(Dispatchers.IO) {
        fun reach(name: String, url: String): Line {
            val t0 = System.currentTimeMillis()
            return try {
                Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").head().build()).execute().use { r ->
                    Line(name, r.code < 500, "answers in ${System.currentTimeMillis() - t0} ms" + if (r.code >= 400) " (${r.code})" else "")
                }
            } catch (e: Exception) { Line(name, false, "not reachable: " + (e.message ?: e.javaClass.simpleName).take(80)) }
        }
        val out = ArrayList<Line>()
        out += reach("Internet", "https://www.google.com/generate_204")
        out += try {
            val t0 = System.currentTimeMillis()
            val n = Online.search("Daft Punk One More Time", 3).size
            Line("YouTube Music (search and download)", n > 0, if (n > 0) "works (${System.currentTimeMillis() - t0} ms)" else "no answer")
        } catch (e: Exception) { Line("YouTube Music (search and download)", false, (e.message ?: "refused").take(100)) }
        out += reach("Deezer (covers and album info)", "https://api.deezer.com/genre")
        out += reach("LRCLIB (lyrics)", "https://lrclib.net/api/search?q=test")
        out += reach("SoundCloud (backup source)", "https://soundcloud.com")
        out += Line("FFmpeg (formats)", Convert.available, if (Convert.available) "ready: MP3, FLAC, ALAC, WAV, AAC, Opus" else "not usable on this phone: songs stay in their original format")
        val stat = try { StatFs(android.os.Environment.getExternalStorageDirectory().absolutePath) } catch (e: Exception) { null }
        if (stat != null) {
            val free = stat.availableBytes
            out += Line("Free space", free > 500_000_000L, "%.1f GB free".format(java.util.Locale.US, free / 1e9))
        }
        val part = partial(ctx)
        out += Line("Unfinished files", part.isEmpty(), if (part.isEmpty()) "none" else "${part.size} (%.1f MB): clean them below".format(java.util.Locale.US, part.sumOf { it.length() } / 1e6))
        val crash = com.musicflow.play.CrashLog.last(ctx)
        out += Line("Last crash", crash.isEmpty(), crash.ifEmpty { "none" }.take(400))
        out
    }

    /** Pieces of downloads and conversions that never finished (a crash, the app closed while downloading). */
    fun partial(ctx: Context): List<File> {
        val busy = Online.queue.value.any { it.state == "working" } || Shrink.state.value.running
        if (busy) return emptyList()
        return ctx.cacheDir.listFiles()?.filter { f -> f.isFile && System.currentTimeMillis() - f.lastModified() > 10 * 60_000L && listOf("dl-", "remux-", "repair-", "shrink-", "convtest").any { f.name.startsWith(it) } }.orEmpty()
    }

    /** Deletes them; returns the bytes freed. */
    fun clean(ctx: Context): Long = partial(ctx).sumOf { f -> val n = f.length(); if (f.delete()) n else 0L }
}
