package com.musicflow.play.online

import com.musicflow.play.Td
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * iRadio: the radios of the whole world, from Radio Browser (radio-browser.info), a free and open directory of more
 * than 50 000 stations. No account and no key: the app asks the directory, then plays the radio's own stream with
 * the usual player (notification, lock screen, Android Auto).
 */
object Radios {
    data class Station(
        val id: String,
        val name: String,
        val url: String,
        val favicon: String = "",
        val country: String = "",
        val countryCode: String = "",
        val tags: String = "",
        val codec: String = "",
        val bitrate: Int = 0,
        val hls: Boolean = false,
        val homepage: String = "",
        /** Other addresses of the same radio (its other entries in the directory), tried when this one fails. */
        val alts: List<String> = emptyList(),
    ) {
        /** "France · jazz, smooth · 128 kbps" */
        val line: String get() = listOf(
            country,
            tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString(", "),
            if (bitrate > 0) "$bitrate kbps" else codec,
        ).filter { it.isNotBlank() }.joinToString(" · ")

        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("favicon", favicon)
            .put("country", country).put("cc", countryCode).put("tags", tags).put("codec", codec).put("bitrate", bitrate)
            .put("hls", hls).put("home", homepage).put("alts", JSONArray(alts))

        companion object {
            fun of(o: JSONObject) = Station(
                o.optString("id"), o.optString("name"), o.optString("url"), o.optString("favicon"), o.optString("country"),
                o.optString("cc"), o.optString("tags"), o.optString("codec"), o.optInt("bitrate"), o.optBoolean("hls"), o.optString("home"),
                o.optJSONArray("alts")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.startsWith("http") } }.orEmpty(),
            )
        }
    }

    data class Country(val code: String, val name: String, val count: Int)

    /** Extras of the player's item: it is a live radio (no new address to ask, no lyrics, not kept in the queue). */
    const val EXTRA_RADIO = "td_radio"
    const val EXTRA_HLS = "td_hls"
    const val EXTRA_ALTS = "td_radio_alts"
    const val EXTRA_ID = "td_radio_id"

    /** Styles offered as chips (the directory's own tags). */
    val STYLES = listOf(
        "pop", "rock", "news", "jazz", "classical", "dance", "hiphop", "rnb", "electronic", "chillout",
        "talk", "oldies", "80s", "90s", "country", "reggae", "latin", "arabic", "african", "lounge", "metal", "soul",
    )

    /** The phone's country ("FR", "TN"…), for the first visit. */
    fun phoneCountry(): String = java.util.Locale.getDefault().country.uppercase().takeIf { it.length == 2 }.orEmpty()

    /** The country chosen in iRadio (the phone's one until another is chosen; empty: the whole world). */
    fun country(pref: String = Td.prefs.radioCountry.value): String = if (pref == "auto") phoneCountry() else pref

    fun countryName(code: String): String =
        if (code.isEmpty()) "" else java.util.Locale("", code).getDisplayCountry(java.util.Locale.ENGLISH).ifBlank { code }

    fun styleName(tag: String) = when (tag) {
        "hiphop" -> "Hip-hop"
        "rnb" -> "R&B"
        "80s", "90s" -> tag
        else -> tag.replaceFirstChar { it.uppercase() }
    }

    // ---- The directory ----

    /** Its servers (any of them answers the same); the first one that works is kept. */
    private val fallback = listOf("de1", "de2", "nl1", "fi1", "at1").map { "https://$it.api.radio-browser.info" }
    @Volatile private var servers: List<String>? = null
    @Volatile private var good: String? = null

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun fetch(url: String): String =
        Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift/${com.musicflow.play.BuildConfig.VERSION_NAME}").build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            r.body!!.string()
        }

    private fun serverList(): List<String> {
        servers?.let { return it }
        val found = try {
            val a = JSONArray(fetch("https://all.api.radio-browser.info/json/servers"))
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.endsWith("radio-browser.info") } }
                .distinct().shuffled().map { "https://$it" }
        } catch (e: Exception) { emptyList() }
        return (found + fallback.shuffled()).distinct().also { servers = it }
    }

    /** Asks the directory (another server when one does not answer). */
    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        var last: Exception? = null
        val order = listOfNotNull(good) + serverList().filter { it != good }
        for (s in order.take(4)) {
            try { return@withContext fetch(s + path).also { good = s } } catch (e: Exception) { last = e; if (good == s) good = null }
        }
        throw java.io.IOException("The radio directory can't be reached now. Check the internet connection.", last)
    }

    /** An address the player can open itself (not a .pls / .m3u / .asx list of addresses). */
    private fun playable(u: String) = u.startsWith("http") && !Regex("""\.(pls|m3u|asx|xspf)$""", RegexOption.IGNORE_CASE).containsMatchIn(u.substringBefore('?'))

    private fun stations(text: String): List<Station> {
        val a = JSONArray(text)
        val all = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
            if (url.isBlank() || o.optInt("lastcheckok", 1) == 0) return@mapNotNull null
            val raw = o.optString("url").trim()
            Station(
                o.optString("stationuuid"), o.optString("name").trim().ifEmpty { "Radio" }, url.trim(),
                o.optString("favicon").trim().takeIf { it.startsWith("http") }.orEmpty(),
                o.optString("country"), o.optString("countrycode").uppercase(), o.optString("tags"),
                o.optString("codec"), o.optInt("bitrate"), o.optInt("hls") == 1, o.optString("homepage"),
                listOf(raw).filter { it != url && playable(it) },
            )
        }
        // The same radio is often listed several times with other addresses: one line, the others kept as spares.
        return all.groupBy { it.name.lowercase() + "|" + it.countryCode }.values.map { same ->
            val first = same.first()
            first.copy(
                favicon = first.favicon.ifEmpty { same.firstOrNull { it.favicon.isNotEmpty() }?.favicon.orEmpty() },
                alts = (first.alts + same.drop(1).flatMap { listOf(it.url) + it.alts }).filter { it != first.url }.distinct().take(4),
            )
        }
    }

    /**
     * Radios by name (or city, or style when nothing matches the name), in a country and a style, the most listened
     * first. Everything empty: the most listened radios of the world.
     */
    suspend fun search(words: String = "", country: String = "", style: String = "", limit: Int = 80): List<Station> {
        val q = words.trim()
        fun path(byTag: Boolean) = buildString {
            append("/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=$limit")
            if (q.isNotEmpty()) append(if (byTag) "&tag=${enc(q.lowercase())}" else "&name=${enc(q)}")
            if (country.isNotEmpty()) append("&countrycode=${enc(country)}")
            if (style.isNotEmpty()) append("&tag=${enc(style)}")
        }
        val found = stations(get(path(false)))
        if (found.isNotEmpty() || q.isEmpty() || style.isNotEmpty()) return found
        return stations(get(path(true)))
    }

    /** Countries with radios, the ones with the most first. */
    suspend fun countries(): List<Country> {
        val a = JSONArray(get("/json/countries?order=stationcount&reverse=true&hidebroken=true"))
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val code = o.optString("iso_3166_1").uppercase()
            if (code.length != 2 || o.optInt("stationcount") < 3) null
            else Country(code, java.util.Locale("", code).getDisplayCountry(java.util.Locale.ENGLISH).ifBlank { o.optString("name") }, o.optInt("stationcount"))
        }.distinctBy { it.code }
    }

    /** Tells the directory a radio was played (it is how the most listened are known). Never blocks the sound. */
    suspend fun counted(s: Station) {
        if (s.id.isEmpty()) return
        try { get("/json/url/${enc(s.id)}") } catch (e: Exception) { }
    }

    // ---- Favorites and the last ones played (kept in the settings: they survive updates and go in the backup) ----

    private fun read(text: String): List<Station> = try {
        val a = JSONArray(text.ifBlank { "[]" })
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Station::of) }.filter { it.url.isNotBlank() }
    } catch (e: Exception) { emptyList() }

    private fun write(list: List<Station>): String = JSONArray().apply { list.forEach { put(it.json()) } }.toString()

    fun favorites(text: String = Td.prefs.radioFavorites.value): List<Station> = read(text)
    fun recent(text: String = Td.prefs.radioRecent.value): List<Station> = read(text)

    fun isFavorite(s: Station, list: List<Station> = favorites()) = list.any { same(it, s) }

    private fun same(a: Station, b: Station) = (a.id.isNotEmpty() && a.id == b.id) || a.url == b.url

    /** Adds or removes a favorite radio; true when it is now a favorite. */
    fun toggleFavorite(s: Station): Boolean {
        val list = favorites()
        val on = list.none { same(it, s) }
        Td.prefs.radioFavorites.value = write(if (on) list + s else list.filterNot { same(it, s) })
        return on
    }

    fun played(s: Station) {
        Td.prefs.radioRecent.value = write((listOf(s) + recent().filterNot { same(it, s) }).take(15))
    }

    // ---- Radios that could not be played: shown as unavailable for 3 days (or until one plays again) ----

    private const val DEAD_MS = 3 * 24 * 3600_000L
    private fun keyOf(id: String, url: String) = id.ifEmpty { url }

    /** The radios unavailable now (their id, or address when they have none). */
    fun dead(set: Set<String> = Td.prefs.radioDead.value): Set<String> {
        val now = System.currentTimeMillis()
        return set.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 && now - (it[1].toLongOrNull() ?: 0L) < DEAD_MS }?.get(0) }.toSet()
    }

    fun isDead(s: Station, dead: Set<String>) = keyOf(s.id, s.url) in dead

    fun markDead(id: String, url: String) {
        val k = keyOf(id, url)
        if (k.isEmpty()) return
        val now = System.currentTimeMillis()
        Td.prefs.radioDead.value = Td.prefs.radioDead.value.filterNot { it.startsWith("$k\t") || now - (it.substringAfter('\t').toLongOrNull() ?: 0L) > DEAD_MS }.toSet() + "$k\t$now"
    }

    fun markAlive(id: String, url: String) {
        val k = keyOf(id, url)
        val set = Td.prefs.radioDead.value
        if (set.any { it.startsWith("$k\t") }) Td.prefs.radioDead.value = set.filterNot { it.startsWith("$k\t") }.toSet()
    }

    // ---- Previous / next radio (the buttons of the player) ----

    /** The list the radio was chosen from (a search, your radios, the last ones played): the order of the buttons. */
    @Volatile var dial: List<Station> = emptyList()

    /**
     * The radio before (-1) or after (+1) the one playing, in the list it was chosen from (your radios and the last
     * ones played when there is none). The radios that did not work lately are passed over.
     */
    fun step(playing: String, d: Int): Station? {
        var list = dial
        if (list.none { it.url == playing || it.id == playing }) {
            val favs = favorites()
            list = (favs + recent().filter { r -> favs.none { same(it, r) } })
            dial = list
        }
        if (list.isEmpty()) return null
        val n = list.size
        val i = list.indexOfFirst { it.url == playing || it.id == playing }
        val order = (1..n).map { k -> list[if (i < 0) (if (d > 0) k - 1 else n - k) else Math.floorMod(i + d * k, n)] }
        val gone = dead()
        return order.firstOrNull { it.url != playing && !isDead(it, gone) } ?: order.firstOrNull { it.url != playing }
    }

    /** A favorite or a recent radio by its id (for Android Auto). */
    fun known(id: String): Station? = (favorites() + recent()).firstOrNull { it.id == id || it.url == id }
}
