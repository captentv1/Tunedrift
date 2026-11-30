package com.musicflow.play.media

import android.content.Context
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(val lines: List<LyricLine>, val plain: String, val source: String) {
    val synced: Boolean get() = lines.isNotEmpty()
    fun indexAt(posMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0; var hi = lines.lastIndex; var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= posMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    fun toLrc(): String = if (synced) lines.joinToString("\n") { "[" + fmt(it.timeMs) + "]" + it.text } else plain

    companion object {
        private val TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

        fun fmt(ms: Long): String = "%02d:%02d.%02d".format(ms / 60000, (ms / 1000) % 60, (ms % 1000) / 10)

        fun parse(text: String, source: String): Lyrics? {
            if (text.isBlank()) return null
            val offset = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val out = ArrayList<LyricLine>()
            for (raw in text.lines()) {
                val tags = TAG.findAll(raw).toList()
                if (tags.isEmpty()) continue
                val words = raw.substring(tags.last().range.last + 1).replace(Regex("<\\d+:\\d+(?:\\.\\d+)?>"), "").trim()
                for (t in tags) {
                    val min = t.groupValues[1].toLong(); val sec = t.groupValues[2].toLong()
                    val fr = t.groupValues[3]
                    val ms = when (fr.length) { 0 -> 0L; 1 -> fr.toLong() * 100; 2 -> fr.toLong() * 10; else -> fr.take(3).toLong() }
                    out.add(LyricLine((min * 60000 + sec * 1000 + ms - offset).coerceAtLeast(0), words))
                }
            }
            out.sortBy { it.timeMs }
            return if (out.isNotEmpty()) Lyrics(out, out.joinToString("\n") { it.text }, source)
            else Lyrics(emptyList(), text.trim(), source)
        }
    }
}

/** Where lyrics come from: the .lrc file next to the song, the tags of the file, then LRCLIB (online). */
object LyricsStore {
    private fun cacheFile(ctx: Context, song: Song): File {
        val h = MessageDigest.getInstance("SHA-1").digest(song.uri.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        return File(File(ctx.filesDir, "lyrics").apply { mkdirs() }, "$h.lrc")
    }

    suspend fun local(ctx: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        // 1. Saved by the app (online search, or edited).
        try {
            val f = cacheFile(ctx, song)
            if (f.isFile) Lyrics.parse(f.readText(), "Saved")?.let { return@withContext it }
        } catch (e: Exception) { }
        // 2. song.lrc next to the song.
        if (song.path.isNotEmpty()) {
            val base = song.path.substringBeforeLast('.')
            for (ext in listOf(".lrc", ".LRC", ".txt")) {
                try {
                    val f = File(base + ext)
                    if (f.canRead()) Lyrics.parse(f.readText(), "File .lrc")?.let { return@withContext it }
                } catch (e: Exception) { }
            }
        }
        // 3. In the tags.
        try {
            Tags.readLyrics(ctx, song)?.let { Lyrics.parse(it, "In the file")?.let { l -> return@withContext l } }
        } catch (e: Throwable) { }
        null
    }

    suspend fun save(ctx: Context, song: Song, lyrics: Lyrics, intoFile: Boolean) = withContext(Dispatchers.IO) {
        cacheFile(ctx, song).writeText(lyrics.toLrc())
        if (intoFile && song.path.isNotEmpty()) {
            try { File(song.path.substringBeforeLast('.') + ".lrc").writeText(lyrics.toLrc()) } catch (e: Exception) { }
        }
    }

    suspend fun forget(ctx: Context, song: Song) = withContext(Dispatchers.IO) { cacheFile(ctx, song).delete() }

    /** LRCLIB: same title, same artist and about the same length, else nothing (no wrong lyrics). */
    suspend fun online(song: Song): List<Lyrics> = withContext(Dispatchers.IO) {
        val results = ArrayList<Lyrics>()
        val title = cleanTitle(song.title)
        val artist = song.mainArtist
        val dur = song.durationMs / 1000
        try {
            val q = "track_name=" + enc(title) + "&artist_name=" + enc(artist) +
                (if (song.album.isNotBlank()) "&album_name=" + enc(song.album) else "") + (if (dur > 0) "&duration=$dur" else "")
            get("https://lrclib.net/api/get?$q")?.let { JSONObject(it) }?.let { o -> fromJson(o)?.let { results.add(it) } }
        } catch (e: Exception) { }
        try {
            get("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")?.let { JSONArray(it) }?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val d = o.optDouble("duration", 0.0)
                    if (dur > 0 && d > 0 && kotlin.math.abs(d - dur) > 4) continue
                    if (!Library.fold(o.optString("trackName")).contains(Library.fold(title).take(12))) continue
                    fromJson(o)?.let { l -> if (results.none { it.plain == l.plain }) results.add(l) }
                }
            }
        } catch (e: Exception) { }
        results.sortedByDescending { it.synced }
    }

    private fun fromJson(o: JSONObject): Lyrics? {
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
        return synced?.let { Lyrics.parse(it, "LRCLIB") } ?: plain?.let { Lyrics(emptyList(), it, "LRCLIB") }
    }

    fun cleanTitle(t: String): String = t.replace(Regex("""\s*[(\[](?:feat|ft|with|prod|official|lyrics?|audio|video|remaster)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", "Tunedrift (https://github.com/captentv1/Tunedrift)")
        return try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
    }
}
