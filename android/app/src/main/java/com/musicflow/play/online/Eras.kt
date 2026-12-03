package com.musicflow.play.online

import com.musicflow.play.Td
import com.musicflow.play.data.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.net.URLEncoder

/**
 * Explore → Mixes → Decades: the 30s to the 2020s, each with its kinds of music (Hits, Hip-hop, Funk, Raï…), and the
 * playlists and long mixes found for them on Deezer, YouTube and Spotify (when connected). Several kinds can be
 * combined ("80s + Funk + Disco"), filtered by country or language and sorted. Kept a day on the phone: a decade
 * opens at once the next time, in the app and in Android Auto.
 */
object Eras {
    data class Decade(val year: Int) {
        /** "80s", "2000s". */
        val label: String get() = if (year < 2000) "${year % 100}s" else "${year}s"
        val title: String get() = if (year < 2000) "The ${year % 100}s" else "The ${year}s"
        val en: String get() = if (year < 2000) "${year % 100}s" else "${year}s"
        val fr: String get() = if (year < 2000) "années ${year % 100}" else "années $year"
        /** The words a title of this decade has ("80", "1980", "eighties"…). */
        val marks: List<String> get() = when {
            year < 2000 -> listOf("${year % 100}s", "${year % 100}'s", "$year", "années ${year % 100}", "annees ${year % 100}", " ${year % 100} ") + (WORDS[year]?.let { listOf(it) } ?: emptyList())
            year == 2000 -> listOf("2000s", "2000's", "années 2000", "annees 2000", "00s", "noughties", "2000")
            else -> listOf("${year}s", "$year", "années $year", "annees $year", "${year % 100}s") + (1..9).map { "${year + it}" }
        }
        /** A color for its card (from blue-grey for the 30s to neon pink for the 2020s). */
        val color: Long get() = COLORS[(year - 1930) / 10 % COLORS.size]

        private companion object {
            val WORDS = mapOf(1950 to "fifties", 1960 to "sixties", 1970 to "seventies", 1980 to "eighties", 1990 to "nineties", 1940 to "forties", 1930 to "thirties")
            val COLORS = listOf(0xFF6D7B8D, 0xFF8D6E63, 0xFF26A69A, 0xFFFFA726, 0xFFFF7043, 0xFFEC407A, 0xFF7E57C2, 0xFF42A5F5, 0xFF26C6DA, 0xFFFF4F7B)
        }
    }

    val DECADES = (1930..2020 step 10).map { Decade(it) }
    fun decade(year: Int) = DECADES.firstOrNull { it.year == year }

    /** A kind of music inside a decade: its words for the search, and the decades it exists in. */
    data class Kind(val id: String, val label: String, val en: String, val fr: String, val from: Int = 1930, val to: Int = 2020)

    val KINDS = listOf(
        Kind("hits", "Hits", "hits", "tubes"),
        Kind("hiphop", "Hip-hop / Rap", "hip hop rap", "rap", from = 1980),
        Kind("pop", "Pop", "pop", "pop", from = 1950),
        Kind("rock", "Rock", "rock", "rock", from = 1950),
        Kind("rnb", "R&B / Soul", "soul r&b", "soul rnb", from = 1950),
        Kind("disco", "Disco / Funk", "disco funk", "disco funk", from = 1970, to = 1990),
        Kind("electro", "Electro / Dance", "dance electro", "dance électro", from = 1980),
        Kind("rai", "Raï / Arabic", "rai arabic", "raï arabe", from = 1960),
        Kind("reggae", "Reggae", "reggae", "reggae", from = 1960),
        Kind("jazz", "Jazz / Blues", "jazz blues", "jazz blues", to = 1990),
        Kind("swing", "Swing / Big band", "swing big band", "swing", to = 1950),
        Kind("rocknroll", "Rock'n'roll", "rock n roll", "rock n roll", from = 1950, to = 1960),
        Kind("french", "French songs", "french songs chanson", "chanson française variété", from = 1940),
        Kind("latin", "Latino", "latin", "latino", from = 1960),
        Kind("party", "Party", "party", "soirée", from = 1960),
        Kind("slow", "Slows / Ballads", "love songs ballads", "slows"),
        Kind("mixes", "Non-stop mixes", "megamix non stop mix", "mix non stop"),
    )
    fun kindsOf(d: Decade) = KINDS.filter { d.year in it.from..it.to }
    fun kind(id: String) = KINDS.firstOrNull { it.id == id }

    /** Country or language: words added to the search. */
    data class Lang(val id: String, val label: String, val words: String, val french: Boolean = false)
    val LANGS = listOf(
        Lang("all", "All", ""),
        Lang("fr", "French", "", french = true),
        Lang("en", "English", "english"),
        Lang("ar", "Arabic", "arabe", french = true),
        Lang("maghreb", "Maghreb", "maghreb", french = true),
        Lang("latin", "Spanish / Latin", "latino español"),
        Lang("it", "Italian", "italiano"),
        Lang("africa", "African", "afro africa"),
    )

    val SORTS = listOf("popular" to "Popular", "recent" to "Recent", "songs" to "Most songs")

    /** A playlist found online, or one long mix (a single video of an hour). */
    data class Found(
        val source: String, val title: String, val by: String, val cover: String, val count: Int, val link: String,
        val mix: Boolean = false, val durationSec: Int = 0, val date: String = "", val views: Long = 0,
    ) {
        val sourceName: String get() = when (source) { "deezer" -> "Deezer"; "spotify" -> "Spotify"; else -> "YouTube" }
        val line: String get() = listOfNotNull(
            sourceName,
            if (mix) com.musicflow.play.ui.fmtTime(durationSec * 1000L) else if (count > 0) "$count songs" else null,
            by.ifBlank { null },
        ).joinToString(" · ")
        /** A long mix, as a song to play from the internet. */
        fun asTrack(): RemoteTrack = RemoteTrack(title, by.removeSuffix(" - Topic"), "", durationSec, cover, link, link)

        fun json(): JSONObject = JSONObject().put("s", source).put("t", title).put("b", by).put("c", cover).put("n", count).put("l", link)
            .put("m", mix).put("d", durationSec).put("da", date).put("v", views)
        companion object {
            fun of(o: JSONObject) = Found(o.optString("s"), o.optString("t"), o.optString("b"), o.optString("c"), o.optInt("n"), o.optString("l"),
                o.optBoolean("m"), o.optInt("d"), o.optString("da"), o.optLong("v"))
        }
    }

    // ---- Search ----

    /**
     * The playlists and mixes of a decade for the kinds chosen (none = Hits), in a language, sorted. One search per
     * kind and per source, all at once; the ones of the decade first.
     */
    suspend fun find(d: Decade, kinds: List<Kind>, lang: Lang = LANGS[0], sort: String = "popular", sources: Set<String> = setOf("deezer", "youtube", "spotify")): List<Found> {
        val chosen = kinds.ifEmpty { listOf(KINDS[0]) }
        val key = "${d.year}|${chosen.joinToString(",") { it.id }}|${lang.id}|${sources.sorted().joinToString(",")}"
        val all = cached(key) ?: coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Deferred<List<Found>>>()
            // Several kinds: each one, and all of them together ("80s funk disco").
            val queries = chosen.map { listOf(it) } + (if (chosen.size > 1) listOf(chosen) else emptyList())
            for (ks in queries) {
                val q = query(d, ks, lang)
                if ("deezer" in sources) jobs += async { safe { deezer(q) } }
                if ("youtube" in sources && Online.supported) {
                    if (ks.none { it.id == "mixes" }) jobs += async { safe { youtubeLists(q) } }
                    jobs += async { safe { youtubeMixes("$q mix") } }
                }
                if ("spotify" in sources && SpotifyAccount.connected()) jobs += async { safe { SpotifyAccount.findPlaylists(q) } }
            }
            // Mixed: the first of each source, then the second of each… (the sources keep their own best first).
            val lists = jobs.awaitAll()
            val out = LinkedHashMap<String, Found>()
            val longest = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until longest) for (l in lists) l.getOrNull(i)?.let { out.putIfAbsent(it.link, it) }
            out.values.toList().also { if (it.isNotEmpty()) keep(key, it) }
        }
        // The ones that name the decade first (a search for "80s rock" also finds "Rock classics").
        val fits = all.filter { f -> val t = " " + Library.fold(f.title) + " "; d.marks.any { t.contains(Library.fold(it)) } }
        val ranked = fits + all.filter { it !in fits }
        return when (sort) {
            "recent" -> ranked.sortedByDescending { it.date }
            "songs" -> ranked.sortedByDescending { if (it.mix) it.durationSec / 200 else it.count }
            else -> ranked
        }
    }

    fun query(d: Decade, kinds: List<Kind>, lang: Lang): String {
        val words = kinds.joinToString(" ") { if (lang.french) it.fr else it.en }
        return listOf(if (lang.french) d.fr else d.en, words, lang.words).filter { it.isNotBlank() }.joinToString(" ")
    }

    private inline fun safe(f: () -> List<Found>): List<Found> = try { f() } catch (e: Exception) { emptyList() }

    private suspend fun deezer(q: String): List<Found> = withContext(Dispatchers.IO) {
        val url = "https://api.deezer.com/search/playlist?limit=20&q=" + URLEncoder.encode(q, "UTF-8")
        val o = Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").build()).execute().use { JSONObject(it.body!!.string()) }
        val a = o.optJSONArray("data") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optInt("nb_tracks") >= 8 }.map {
            Found("deezer", it.optString("title"), it.optJSONObject("user")?.optString("name").orEmpty(), it.optString("picture_xl"),
                it.optInt("nb_tracks"), "https://www.deezer.com/playlist/${it.optLong("id")}", date = it.optString("creation_date"))
        }
    }

    private suspend fun youtubeLists(q: String): List<Found> = withContext(Dispatchers.IO) {
        Online.ready()
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(YoutubeSearchQueryHandlerFactory.PLAYLISTS), "")
        ex.fetchPage()
        ex.initialPage.items.filterIsInstance<PlaylistInfoItem>().filter { it.streamCount < 0 || it.streamCount >= 8 }.take(12).map { p ->
            Found("youtube", p.name, p.uploaderName.orEmpty(), p.thumbnails.maxByOrNull { it.height }?.url.orEmpty(), p.streamCount.coerceAtLeast(0).toInt(), p.url)
        }
    }

    /** Long mixes (20 minutes or more): one video that plays songs one after the other. */
    private suspend fun youtubeMixes(q: String): List<Found> = withContext(Dispatchers.IO) {
        Online.ready()
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        ex.fetchPage()
        ex.initialPage.items.filterIsInstance<StreamInfoItem>().filter { it.duration >= 20 * 60 }.take(8).map { v ->
            Found("youtube", v.name, v.uploaderName.orEmpty(), v.thumbnails.maxByOrNull { it.height }?.url.orEmpty(), 0, v.url,
                mix = true, durationSec = v.duration.toInt(), date = "", views = v.viewCount)
        }
    }

    // ---- Playing ----

    /** The songs of a playlist found (from the internet; the ones on the phone play from the file). */
    suspend fun songs(f: Found): List<com.musicflow.play.data.Song> {
        if (f.mix) return listOf(f.asTrack().asSong())
        val p = tracks(f.link)
        val lib = Td.repo.library.value
        return p.map { s -> owned(lib, s.title, s.artist) ?: RemoteTrack.of(s).asSong() }
    }

    /** The songs of a playlist by its link, kept an hour. */
    suspend fun tracks(link: String): List<OnlineSong> = memo.getOrPut(link) {
        Importer.preview(link).tracks
    }

    /** "Play all": the songs of the first playlists found, each song once (up to 300). */
    suspend fun playAll(found: List<Found>): List<com.musicflow.play.data.Song> {
        val out = LinkedHashMap<String, com.musicflow.play.data.Song>()
        for (f in found.filter { !it.mix }.take(4)) {
            for (s in try { songs(f) } catch (e: Exception) { emptyList() }) out.putIfAbsent(Remote.key(s.title, s.artist), s)
            if (out.size >= 300) break
        }
        if (out.isEmpty()) found.firstOrNull { it.mix }?.let { return listOf(it.asTrack().asSong()) }
        return out.values.take(300)
    }

    private object memo {
        private val map = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<OnlineSong>>>()
        suspend fun getOrPut(k: String, load: suspend () -> List<OnlineSong>): List<OnlineSong> {
            map[k]?.let { (at, v) -> if (System.currentTimeMillis() - at < 3600_000L) return v }
            return load().also { map[k] = System.currentTimeMillis() to it }
        }
    }

    /** The song of the phone that is this song found online. */
    private var ownedOf: Library? = null
    private var ownedMap: Map<String, com.musicflow.play.data.Song> = emptyMap()
    @Synchronized fun owned(lib: Library, title: String, artist: String): com.musicflow.play.data.Song? {
        if (ownedOf !== lib) { ownedMap = lib.songs.associateBy { Remote.key(it.title, it.artist) }; ownedOf = lib }
        return ownedMap[Remote.key(title, artist)]
    }

    // ---- "Ok Google, play the 80s on Tunedrift" ----

    /** A decade (and a kind) named in a sentence: "80s funk", "années 90", "the nineties", "2000s rap". */
    fun spoken(q: String): Pair<Decade, Kind?>? {
        val f = Library.fold(q)
        val y = Regex("""\b(?:19)?([3-9]0)\s*'?s\b|annees\s*(?:19)?([3-9]0)\b|\b(20[0-2]0)\s*'?s?\b|annees\s*(20[0-2]0)\b""").find(f)?.let { m ->
            m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { if (it.length == 2) 1900 + it.toInt() else it.toInt() }
        } ?: mapOf("thirties" to 1930, "forties" to 1940, "fifties" to 1950, "sixties" to 1960, "seventies" to 1970, "eighties" to 1980, "nineties" to 1990)
            .entries.firstOrNull { f.contains(it.key) }?.value ?: return null
        val d = decade(y) ?: return null
        val k = KINDS.drop(1).firstOrNull { k -> (k.en.split(' ') + k.fr.split(' ') + k.label.lowercase().split(' ', '/')).filter { it.length >= 3 }.any { w -> f.contains(Library.fold(w)) } }
        return d to k
    }

    // ---- Cache on the phone (a day) ----

    private fun dir() = File(Td.app.cacheDir, "eras").apply { mkdirs() }
    private fun fileOf(key: String) = File(dir(), Integer.toHexString(key.hashCode()) + ".json")
    private val mem = java.util.concurrent.ConcurrentHashMap<String, List<Found>>()

    /** Found in the last day (null: to search). */
    fun cached(key: String): List<Found>? {
        mem[key]?.let { return it }
        val f = fileOf(key)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) return null
        return try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { Found.of(a.getJSONObject(it)) }.also { mem[key] = it }
        } catch (e: Exception) { null }
    }

    private fun keep(key: String, list: List<Found>) {
        mem[key] = list
        try { fileOf(key).writeText(JSONArray().apply { list.forEach { put(it.json()) } }.toString()) } catch (e: Exception) { }
    }

    /** "Refresh": searched again. */
    fun forget() { mem.clear(); dir().listFiles()?.forEach { it.delete() } }
}
