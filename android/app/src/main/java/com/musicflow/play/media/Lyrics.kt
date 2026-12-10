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

/** One line; [words] holds the time of each word when the lyrics have it (enhanced LRC: <mm:ss.xx>word). */
data class LyricLine(val timeMs: Long, val text: String, val words: List<Pair<Long, String>> = emptyList())

data class Lyrics(
    val lines: List<LyricLine>, val plain: String, val source: String,
    /** What the lyrics say they are for (online results only), shown when picking. */
    val forTitle: String = "", val forArtist: String = "", val forSec: Int = 0,
    /** True when title, artist and length were checked against the song. */
    val checked: Boolean = false,
) {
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

    fun toLrc(): String = if (synced) lines.joinToString("\n") { l ->
        "[" + fmt(l.timeMs) + "]" + if (l.words.isEmpty()) l.text else l.words.joinToString(" ") { "<" + fmt(it.first) + ">" + it.second }
    } else plain

    companion object {
        private val TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

        private val WORD = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")

        private fun stamp(m: String, s: String, fr: String): Long {
            val ms = when (fr.length) { 0 -> 0L; 1 -> fr.toLong() * 100; 2 -> fr.toLong() * 10; else -> fr.take(3).toLong() }
            return m.toLong() * 60000 + s.toLong() * 1000 + ms
        }

        fun fmt(ms: Long): String = "%02d:%02d.%02d".format(ms / 60000, (ms / 1000) % 60, (ms % 1000) / 10)

        fun parse(text: String, source: String): Lyrics? {
            if (text.isBlank()) return null
            val offset = OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val out = ArrayList<LyricLine>()
            for (raw in text.lines()) {
                val tags = TAG.findAll(raw).toList()
                if (tags.isEmpty()) continue
                val rest = raw.substring(tags.last().range.last + 1)
                val words = rest.replace(WORD, "").replace(Regex("\\s+"), " ").trim()
                // Word timings, when there are some.
                val timed = ArrayList<Pair<Long, String>>()
                val marks = WORD.findAll(rest).toList()
                for ((k, w) in marks.withIndex()) {
                    val end = if (k + 1 < marks.size) marks[k + 1].range.first else rest.length
                    val word = rest.substring(w.range.last + 1, end).trim()
                    if (word.isNotEmpty()) timed.add((stamp(w.groupValues[1], w.groupValues[2], w.groupValues[3]) - offset).coerceAtLeast(0) to word)
                }
                for (t in tags) {
                    val at = (stamp(t.groupValues[1], t.groupValues[2], t.groupValues[3]) - offset).coerceAtLeast(0)
                    out.add(LyricLine(at, words, if (tags.size == 1) timed else emptyList()))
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
    private fun cacheFile(ctx: Context, song: Song): File = cacheFile(ctx, song.uri)

    /** A song moved to a new file (converted): the lyrics saved for it follow it. */
    fun moveCache(ctx: Context, old: String, new: String) {
        try {
            val from = cacheFile(ctx, old); val to = cacheFile(ctx, new)
            if (from.isFile && !to.exists()) from.copyTo(to)
        } catch (e: Exception) { }
    }

    private fun cacheFile(ctx: Context, uri: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        // "lyrics2": lyrics picked by older versions (sometimes for another song) are left behind.
        return File(File(ctx.filesDir, "lyrics2").apply { mkdirs() }, "$h.lrc")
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
        // 3. In the tags (synced lyrics much longer than the song are for another song: skipped).
        try {
            Tags.readLyrics(ctx, song)?.let { Lyrics.parse(it, "In the file")?.let { l -> if (fitsLength(l, song.durationMs / 1000)) return@withContext l } }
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

    /** Synced lyrics whose last line comes after the end of the song are not for this song. */
    fun fitsLength(l: Lyrics, durSec: Long): Boolean =
        !l.synced || durSec <= 0 || l.lines.last().timeMs / 1000 <= durSec + 5

    /** Simple words of a title or a name: no accents, no brackets (feat., Official video…), no punctuation. */
    private fun words(s: String): String =
        Library.fold(cleanTitle(s)).replace(BRACKETS, " ").replace(NOT_WORD, " ").trim()
    private val BRACKETS = Regex("""[(\[][^)\]]*[)\]]""")
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    private fun sameTitle(want: String, got: String): Boolean {
        val a = words(want); val b = words(got)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return " $long ".contains(" $short ") && short.length >= long.length * 0.6
    }

    private fun sameArtist(want: String, got: String): Boolean {
        val a = words(want); val b = words(got)
        if (a.isEmpty() || a == "unknown artist" || a == "unknown") return true
        if (b.isEmpty()) return false
        if (a.contains(b) || b.contains(a)) return true
        val big = a.split(' ').filter { it.length >= 3 }
        val other = b.split(' ').toSet()
        return big.isNotEmpty() && big.count { it in other } * 2 >= big.size
    }

    /** The (title, artist) pairs to try: as tagged, and "Artist - Title" titles of videos split in two. */
    private fun guesses(song: Song): List<Pair<String, String>> {
        val out = arrayListOf(cleanTitle(song.title) to song.mainArtist)
        val t = song.title
        val dash = Regex("""\s+[-–—]\s+""").find(t)
        if (dash != null) {
            val left = t.substring(0, dash.range.first).trim()
            val right = cleanTitle(t.substring(dash.range.last + 1).trim())
            if (left.isNotEmpty() && right.isNotEmpty()) out.add(right to left)
        }
        return out.distinct()
    }

    /** Is this LRCLIB result for this song? Same title, same artist, length within 3 s when both are known. */
    private fun matches(o: JSONObject, title: String, artist: String, durSec: Long): Boolean {
        if (!sameTitle(title, o.optString("trackName"))) return false
        if (!sameArtist(artist, o.optString("artistName"))) return false
        val d = o.optDouble("duration", 0.0)
        if (durSec > 0 && d > 0 && kotlin.math.abs(d - durSec) > 3) return false
        return true
    }

    /**
     * LRCLIB, checked: only lyrics with the same title, the same artist and about the same length are kept (no
     * lyrics rather than the lyrics of another song). Synced ones first, then the closest length.
     */
    suspend fun online(song: Song): List<Lyrics> = withContext(Dispatchers.IO) {
        val dur = song.durationMs / 1000
        val found = LinkedHashMap<Int, JSONObject>()
        for ((title, artist) in guesses(song)) {
            if (title.isBlank()) continue
            try {
                val q = "track_name=" + enc(title) + "&artist_name=" + enc(artist) +
                    (if (song.album.isNotBlank()) "&album_name=" + enc(song.album) else "") + (if (dur > 0) "&duration=$dur" else "")
                get("https://lrclib.net/api/get?$q")?.let { JSONObject(it) }?.let { o -> if (matches(o, title, artist, dur)) found[o.optInt("id")] = o }
            } catch (e: Exception) { }
            try {
                get("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")?.let { JSONArray(it) }?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (matches(o, title, artist, dur)) found.putIfAbsent(o.optInt("id"), o)
                    }
                }
            } catch (e: Exception) { }
            if (found.values.any { o -> o.optString("syncedLyrics").let { it.isNotBlank() && it != "null" } }) break
        }
        found.values.mapNotNull { o -> fromJson(o, true)?.takeIf { fitsLength(it, dur) } }
            .distinctBy { it.plain }
            .sortedWith(compareBy<Lyrics>({ !it.synced }, { if (dur > 0 && it.forSec > 0) kotlin.math.abs(it.forSec - dur) else 0L }))
    }

    /**
     * Search by hand (to fix or add lyrics): any words, all results, the ones that match the song first. Each
     * result says its title, artist and length so the right one can be picked.
     */
    suspend fun search(query: String, song: Song?): List<Lyrics> = withContext(Dispatchers.IO) {
        val dur = (song?.durationMs ?: 0L) / 1000
        val arr = try { get("https://lrclib.net/api/search?q=${enc(query.trim())}")?.let { JSONArray(it) } } catch (e: Exception) { null }
            ?: return@withContext emptyList()
        val out = ArrayList<Lyrics>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ok = song != null && guesses(song).any { (t, a) -> matches(o, t, a, dur) }
            fromJson(o, ok)?.let { l -> if (out.none { it.plain == l.plain }) out.add(l) }
        }
        out.sortedWith(compareBy<Lyrics>({ !it.checked }, { !it.synced }, { if (dur > 0 && it.forSec > 0) kotlin.math.abs(it.forSec - dur) else 0L }))
    }

    private fun fromJson(o: JSONObject, checked: Boolean): Lyrics? {
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
        val l = synced?.let { Lyrics.parse(it, "LRCLIB") } ?: plain?.let { Lyrics(emptyList(), it, "LRCLIB") } ?: return null
        return l.copy(forTitle = o.optString("trackName"), forArtist = o.optString("artistName"),
            forSec = o.optDouble("duration", 0.0).toInt(), checked = checked)
    }

    // Made once: this runs for every song when songs are compared (a download looked through the whole library).
    private val NOISE = Regex("""\s*[(\[](?:feat|ft|with|prod|official|lyrics?|audio|video|remaster)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    fun cleanTitle(t: String): String = if (t.indexOf('(') < 0 && t.indexOf('[') < 0) t.trim() else t.replace(NOISE, "").trim()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun get(url: String): String? {
        if (com.musicflow.play.Td.prefs.offline.value) return null
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift (https://github.com/captentv1/Tunedrift)").build()
        return com.musicflow.play.online.Online.quick.newCall(req).execute().use { r -> if (r.code == 200) r.body?.string() else null }
    }
}
