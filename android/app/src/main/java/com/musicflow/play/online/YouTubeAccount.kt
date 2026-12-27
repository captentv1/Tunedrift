package com.musicflow.play.online

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The person's YouTube (YouTube Music) account, without any developer key (GitHub version only): sign-in on Google's
 * own page in the app; its session cookies then let the app make playlists in the account, as the YouTube Music
 * website does.
 */
object YouTubeAccount {
    const val WEB = "https://music.youtube.com"
    const val LOGIN = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
    /** Google refuses its sign-in in an app's web view that says so: the app's page says it is a desktop Chrome. */
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun cookies(): String = CookieManager.getInstance().getCookie(WEB).orEmpty()

    private fun cookie(name: String): String =
        cookies().split(';').map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=').orEmpty()

    fun connected(): Boolean = cookie("SAPISID").isNotEmpty() || cookie("__Secure-3PAPISID").isNotEmpty()

    fun logout() {
        val cm = CookieManager.getInstance()
        for (site in listOf(WEB, "https://www.youtube.com", "https://youtube.com", "https://accounts.google.com", "https://www.google.com")) {
            val names = (cm.getCookie(site) ?: "").split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
            for (n in names) {
                cm.setCookie(site, "$n=; Max-Age=0; Path=/")
                cm.setCookie(site, "$n=; Max-Age=0; Path=/; Domain=.youtube.com")
                cm.setCookie(site, "$n=; Max-Age=0; Path=/; Domain=.google.com")
            }
        }
        cm.flush()
    }

    /** What YouTube's website sends to prove the session: SHA-1 of the time, the session key and the site. */
    private fun auth(): String {
        val key = cookie("SAPISID").ifEmpty { cookie("__Secure-3PAPISID") }
        val ts = System.currentTimeMillis() / 1000
        val sha = MessageDigest.getInstance("SHA-1").digest("$ts $key $WEB".toByteArray()).joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$sha"
    }

    private fun post(path: String, body: JSONObject): JSONObject {
        body.put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", "1.20241106.01.00").put("hl", "en")))
        val req = okhttp3.Request.Builder().url("$WEB/youtubei/v1/$path?prettyPrint=false")
            .header("Cookie", cookies()).header("Authorization", auth()).header("X-Origin", WEB).header("Origin", WEB)
            .header("X-Goog-AuthUser", "0").header("User-Agent", UA)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        Online.http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception(if (r.code == 401 || r.code == 403) "YouTube refused: connect your account again." else "YouTube: error ${r.code}")
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    /**
     * Sends a playlist to the YouTube account: a new private playlist (seen in YouTube and YouTube Music) with the
     * songs found on YouTube. Returns how many were found and the playlist's link.
     */
    suspend fun transfer(name: String, songs: List<Triple<String, String, Int>>, progress: (Int) -> Unit = {}): Triple<Int, Int, String> = withContext(Dispatchers.IO) {
        if (!connected()) throw Exception("Connect your YouTube account first (Import → Your YouTube account).")
        val ids = ArrayList<String>()
        for ((i, s) in songs.withIndex()) {
            progress(i)
            val url = try { Online.find(s.first, s.second, s.third)?.url.orEmpty() } catch (e: Exception) { "" }
            Regex("""[?&]v=([\w-]{11})""").find(url)?.groupValues?.get(1)?.let { if (it !in ids) ids.add(it) }
        }
        if (ids.isEmpty()) throw Exception("YouTube found none of these songs.")
        val made = post("playlist/create", JSONObject().put("title", name).put("description", "From Tunedrift")
            .put("privacyStatus", "PRIVATE").put("videoIds", JSONArray(ids.take(50))))
        val id = made.optString("playlistId").ifEmpty { throw Exception("YouTube did not create the playlist.") }
        for (part in ids.drop(50).chunked(50)) {
            val actions = JSONArray()
            part.forEach { actions.put(JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", it)) }
            post("browse/edit_playlist", JSONObject().put("playlistId", id).put("actions", actions))
        }
        Triple(ids.size, songs.size, "$WEB/playlist?list=$id")
    }

    // ---------------------------------------------------------------- the account's playlists

    data class YtList(val id: String, val name: String, val count: Int, val image: String)

    /** Every object of [o] (and inside it) found under the key [key]. */
    private fun findAll(o: Any?, key: String, out: MutableList<JSONObject> = ArrayList()): MutableList<JSONObject> {
        when (o) {
            is JSONObject -> o.keys().forEach { k -> val v = o.opt(k); if (k == key && v is JSONObject) out.add(v) else findAll(v, key, out) }
            is JSONArray -> for (i in 0 until o.length()) findAll(o.opt(i), key, out)
        }
        return out
    }

    private fun runs(o: JSONObject?): String {
        val r = o?.optJSONArray("runs") ?: return o?.optString("simpleText").orEmpty()
        return (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() }
    }

    private fun thumb(o: JSONObject?): String {
        val t = findAll(o, "thumbnail").firstNotNullOfOrNull { it.optJSONArray("thumbnails") } ?: return ""
        return t.optJSONObject(t.length() - 1)?.optString("url").orEmpty().takeIf { it.startsWith("https://") }.orEmpty()
    }

    /** The account's playlists as read last time: shown at once, while they are read again. */
    fun cached(): List<YtList>? = try {
        val a = JSONArray(com.musicflow.play.Td.prefs.sp.getString("yt_lists_cache", null) ?: return null)
        (0 until a.length()).map { a.getJSONObject(it) }.map { YtList(it.optString("id"), it.optString("name"), it.optInt("count", -1), it.optString("image")) }
    } catch (e: Exception) { null }

    /** When the playlists were read last (0: never). */
    fun cachedAt(): Long = com.musicflow.play.Td.prefs.sp.getLong("yt_lists_at", 0L)

    /** The playlists of the YouTube Music library ("Liked music" first), private ones included. */
    suspend fun playlists(): List<YtList> = withContext(Dispatchers.IO) {
        if (!connected()) throw Exception("Connect your YouTube account first.")
        val res = post("browse", JSONObject().put("browseId", "FEmusic_liked_playlists"))
        val seen = HashSet<String>()
        val out = ArrayList<YtList>()
        out.add(YtList("LM", "Liked music", -1, "")); seen.add("LM")
        for (r in findAll(res, "musicTwoRowItemRenderer") + findAll(res, "musicResponsiveListItemRenderer")) {
            val browse = findAll(r, "browseEndpoint").firstOrNull()?.optString("browseId").orEmpty()
            if (!browse.startsWith("VL")) continue
            val id = browse.removePrefix("VL")
            if (!seen.add(id)) continue
            val name = runs(r.optJSONObject("title")).ifEmpty {
                runs(r.optJSONArray("flexColumns")?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
            }.ifEmpty { "Playlist" }
            val sub = runs(r.optJSONObject("subtitle"))
            val count = Regex("""([\d,.\s]+)\s*(songs?|tracks?|titres?|morceaux|vid)""", RegexOption.IGNORE_CASE).find(sub)?.groupValues?.get(1)?.filter { it.isDigit() }?.toIntOrNull() ?: -1
            out.add(YtList(id, name, count, thumb(r.optJSONObject("thumbnailRenderer") ?: r.optJSONObject("thumbnail"))))
        }
        val a = JSONArray()
        out.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("count", it.count).put("image", it.image)) }
        com.musicflow.play.Td.prefs.sp.edit().putString("yt_lists_cache", a.toString()).putLong("yt_lists_at", System.currentTimeMillis()).apply()
        out
    }

    /**
     * One playlist of the account, with its songs (private playlists too, read with the account's session).
     * Public ones that the account can't read are read without it, as a pasted link would be.
     */
    suspend fun preview(id: String, onPart: suspend (ImportPreview) -> Unit = {}): ImportPreview = withContext(Dispatchers.IO) {
        val pid = id.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        val source = "youtube:account:$pid"
        val songs = ArrayList<OnlineSong>()
        val seen = HashSet<String>()
        var name = if (pid == "LM") "Liked music" else ""
        var cover = ""
        var complete = false
        try {
            var res = post("browse", JSONObject().put("browseId", "VL$pid"))
            if (name.isEmpty()) name = (findAll(res, "musicResponsiveHeaderRenderer") + findAll(res, "musicDetailHeaderRenderer") + findAll(res, "musicEditablePlaylistDetailHeaderRenderer"))
                .firstNotNullOfOrNull { h -> runs(h.optJSONObject("title")).ifEmpty { null } }.orEmpty()
            cover = (findAll(res, "musicResponsiveHeaderRenderer") + findAll(res, "musicDetailHeaderRenderer")).firstNotNullOfOrNull { thumb(it).ifEmpty { null } }.orEmpty()
            var guard = 0
            while (guard++ < 60) {
                for (r in findAll(res, "musicResponsiveListItemRenderer")) {
                    val vid = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
                        .ifEmpty { findAll(r, "watchEndpoint").firstOrNull()?.optString("videoId").orEmpty() }
                    if (vid.length != 11 || !seen.add(vid)) continue
                    val cols = r.optJSONArray("flexColumns") ?: JSONArray()
                    fun col(i: Int) = runs(cols.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                    val title = col(0)
                    if (title.isEmpty()) continue
                    val dur = runs(r.optJSONArray("fixedColumns")?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text"))
                        .split(':').mapNotNull { it.trim().toIntOrNull() }.fold(0) { a, b -> a * 60 + b }
                    val url = "https://www.youtube.com/watch?v=$vid"
                    songs.add(OnlineSong(url, title, col(1).split(" • ").first().removeSuffix(" - Topic").trim(), col(2).trim(), dur, thumb(r.optJSONObject("thumbnail")), url))
                }
                val token = findAll(res, "continuationCommand").firstNotNullOfOrNull { it.optString("token").ifEmpty { null } }
                    ?: findAll(res, "nextContinuationData").firstNotNullOfOrNull { it.optString("continuation").ifEmpty { null } }
                if (token == null) { complete = true; break }
                // The first songs show while the next pages are read.
                if (guard == 1 && songs.isNotEmpty()) onPart(ImportPreview(name.ifEmpty { "YouTube playlist" }, source, songs.toList(), cover))
                res = post("browse", JSONObject().put("continuation", token))
            }
        } catch (e: Exception) { if (songs.isEmpty() && pid == "LM") throw Exception(e.message ?: "YouTube did not answer.") }
        if (songs.isEmpty() && pid != "LM") {
            // Read as a public playlist (as a pasted link), then kept as one of the account's.
            val p = Importer.refetch("youtube:$pid")
            return@withContext p.copy(name = name.ifEmpty { p.name }, source = source)
        }
        if (songs.isEmpty()) throw Exception("YouTube showed no songs for this playlist.")
        ImportPreview(name.ifEmpty { "YouTube playlist" }, source, songs, cover, complete)
    }
}
