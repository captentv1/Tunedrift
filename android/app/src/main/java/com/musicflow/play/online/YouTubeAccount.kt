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
}
