package com.musicflow.play.online

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.musicflow.play.Td
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.resume

/**
 * Spotify with the person's own account, without any developer key (GitHub version only).
 *
 * - Sign-in, first way: Spotify's own page in the phone's browser (Chrome), as Spotify's computer app does it
 *   ([browserLogin]). The browser comes back to the app with a key that the app keeps; nothing is shown in the app.
 * - Sign-in, other way: Spotify's own page in the app (SpotifyLogin in the Import screen). Its session cookie stays in the app.
 * - A hidden page of Spotify's web player then opens with that session. The web player asks Spotify's servers
 *   with an access token of the person: it is read from those requests, and the playlists and their songs are
 *   listed with it (Spotify's Web API).
 * - If Spotify refuses that, the same lists are read from the web player's page itself (scrolled to the end).
 */
object SpotifyAccount {
    const val WEB = "https://open.spotify.com"
    const val API = "https://api.spotify.com/v1"
    const val LOGIN = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val TOKEN_AGE_MS = 40 * 60 * 1000L

    data class SpList(val id: String, val name: String, val count: Int, val image: String)

    /** The window the hidden page sits in (set by the main screen): the web player then runs as in a browser. */
    var host: (() -> ViewGroup?)? = null

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private var bot: WebView? = null
    private var releaseJob: Job? = null
    @Volatile private var bearer = ""
    @Volatile private var tokenAt = 0L

    fun connected(): Boolean = hasBrowserKey() || hasCookie()

    /** Signed in with the page inside the app (its session cookie): the hidden web player can be used. */
    private fun hasCookie() = (CookieManager.getInstance().getCookie(WEB) ?: "").split(';').any { it.trim().startsWith("sp_dc=") }

    fun signedIn() { bearer = ""; tokenAt = 0L; CookieManager.getInstance().flush() }

    fun logout() {
        val cm = CookieManager.getInstance()
        for (site in listOf(WEB, "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com")) {
            val names = (cm.getCookie(site) ?: "").split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
            for (n in names) {
                cm.setCookie(site, "$n=; Max-Age=0; Path=/")
                cm.setCookie(site, "$n=; Max-Age=0; Path=/; Domain=.spotify.com")
            }
        }
        cm.flush()
        bearer = ""; tokenAt = 0L
        Td.prefs.sp.edit().remove("sp_lists_cache").remove(K_REFRESH).remove(K_ACCESS).remove(K_EXPIRES).apply()
        main.launch { releaseBot() }
    }

    // ---------------------------------------------------------------- sign-in in the phone's browser

    /**
     * Spotify's computer app's public id (no secret: it is the one every Spotify computer app shows): Spotify's sign-in
     * page then accepts to send its answer back to this phone itself (127.0.0.1), as for the computer app.
     */
    private const val APP_ID = "65b708073fc0480ea92a077233ca87bd"
    private const val SCOPES = "playlist-read-private playlist-read-collaborative playlist-modify-private playlist-modify-public " +
        "user-library-read user-library-modify user-read-private user-read-email user-top-read user-follow-read user-read-recently-played"
    private const val K_REFRESH = "sp_oauth_refresh"
    private const val K_ACCESS = "sp_oauth_access"
    private const val K_EXPIRES = "sp_oauth_expires"
    private val keyLock = Mutex()

    private fun hasBrowserKey() = Td.prefs.sp.getString(K_REFRESH, "").orEmpty().isNotEmpty()

    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)

    private fun keep(o: JSONObject) {
        val access = o.optString("access_token")
        if (access.isEmpty()) throw Exception(o.optString("error_description").ifEmpty { o.optString("error").ifEmpty { "Spotify gave no key" } })
        val e = Td.prefs.sp.edit().putString(K_ACCESS, access)
            .putLong(K_EXPIRES, System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000L)
        o.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { e.putString(K_REFRESH, it) }
        e.commit()
    }

    private fun tokenCall(form: Map<String, String>): Pair<Int, JSONObject> {
        val b = okhttp3.FormBody.Builder()
        form.forEach { (k, v) -> b.add(k, v) }
        val req = okhttp3.Request.Builder().url("https://accounts.spotify.com/api/token").post(b.build()).build()
        Online.http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            return r.code to (try { JSONObject(body) } catch (e: Exception) { JSONObject() })
        }
    }

    /** The access key from the browser sign-in, renewed when it is old ("" when Spotify no longer accepts it). */
    private suspend fun browserToken(): String = keyLock.withLock {
        withContext(Dispatchers.IO) {
            val sp = Td.prefs.sp
            val access = sp.getString(K_ACCESS, "").orEmpty()
            if (access.isNotEmpty() && System.currentTimeMillis() < sp.getLong(K_EXPIRES, 0) - 60_000) return@withContext access
            val refresh = sp.getString(K_REFRESH, "").orEmpty()
            if (refresh.isEmpty()) return@withContext ""
            try {
                val (code, o) = tokenCall(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to APP_ID))
                if (code == 400 || code == 401) {  // signed out elsewhere, or the password changed: sign in again
                    sp.edit().remove(K_REFRESH).remove(K_ACCESS).remove(K_EXPIRES).apply(); return@withContext ""
                }
                keep(o)
                sp.getString(K_ACCESS, "").orEmpty()
            } catch (e: Exception) { "" }
        }
    }

    /**
     * Opens Spotify's sign-in page in the phone's browser (Chrome) and waits for it to come back (10 minutes at most).
     * Spotify's page sends its answer to this phone (http://127.0.0.1:<port>/login), where the app listens.
     * Returns null when signed in, or what went wrong.
     */
    suspend fun browserLogin(ctx: android.content.Context): String? = withContext(Dispatchers.IO) {
        val rnd = java.security.SecureRandom()
        val verifier = b64(ByteArray(64).also { rnd.nextBytes(it) })
        val challenge = b64(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = b64(ByteArray(16).also { rnd.nextBytes(it) })
        java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1000
            val redirect = "http://127.0.0.1:${server.localPort}/login"
            val url = android.net.Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
                .appendQueryParameter("response_type", "code").appendQueryParameter("client_id", APP_ID)
                .appendQueryParameter("redirect_uri", redirect).appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("state", state).build()
            withContext(Dispatchers.Main) {
                // A browser tab over the app (Chrome's "custom tab"): closing it comes back here.
                val i = android.content.Intent(android.content.Intent.ACTION_VIEW, url)
                i.putExtras(android.os.Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
                i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF121212.toInt())
                if (ctx !is android.app.Activity) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }
            val end = System.currentTimeMillis() + 10 * 60 * 1000L
            while (System.currentTimeMillis() < end) {
                ensureActive()
                val sock = try { server.accept() } catch (e: java.net.SocketTimeoutException) { continue }
                sock.use { c ->
                    c.soTimeout = 5000
                    val line = try { c.getInputStream().bufferedReader().readLine().orEmpty() } catch (e: Exception) { "" }
                    val path = line.split(' ').getOrNull(1).orEmpty()
                    val q = android.net.Uri.parse("http://127.0.0.1$path")
                    if (q.path != "/login" || (q.getQueryParameter("state") != state && q.getQueryParameter("error") == null)) {
                        answer(c, 404, "Not found", false); return@use
                    }
                    val error = q.getQueryParameter("error")
                    val code = q.getQueryParameter("code").orEmpty()
                    val result: String? = if (error != null) (if (error == "access_denied") "Sign-in cancelled." else "Spotify said: $error")
                    else try {
                        val (status, o) = tokenCall(mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect,
                            "client_id" to APP_ID, "code_verifier" to verifier))
                        if (status != 200) throw Exception(o.optString("error_description").ifEmpty { "error $status" })
                        keep(o)
                        bearer = ""; tokenAt = 0L
                        null
                    } catch (e: Exception) { "Spotify did not finish the sign-in: ${e.message}" }
                    answer(c, 200, if (result == null) "Spotify is connected" else result, result == null)
                    return@withContext result
                }
            }
            "Spotify's page did not come back. Try again."
        }
    }

    /** The small page the browser shows at the end: back to Tunedrift by itself (or with its button). */
    private fun answer(c: java.net.Socket, code: Int, text: String, ok: Boolean) {
        val safe = text.replace("&", "&amp;").replace("<", "&lt;")
        val html = "<!DOCTYPE html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>Tunedrift</title></head><body style='background:#121212;color:#fff;font-family:sans-serif;text-align:center;padding:48px 20px'>" +
            "<h2>${if (ok) "&#10003; " else ""}$safe</h2><p style='color:#b3b3b3'>${if (ok) "You can go back to Tunedrift." else "Go back to Tunedrift and try again."}</p>" +
            "<p><a href='tunedrift://spotify' style='display:inline-block;background:#1ed760;color:#000;padding:14px 28px;border-radius:28px;" +
            "text-decoration:none;font-weight:bold'>Back to Tunedrift</a></p>" +
            "<script>setTimeout(function(){location.href='tunedrift://spotify'},400)</script></body></html>"
        val bytes = html.toByteArray(Charsets.UTF_8)
        try {
            c.getOutputStream().apply {
                write(("HTTP/1.1 $code OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                write(bytes); flush()
            }
        } catch (e: Exception) { }
    }

    // ---------------------------------------------------------------- hidden web player

    @SuppressLint("SetJavaScriptEnabled")
    private fun botView(): WebView {
        bot?.let { return it }
        val w = WebView(Td.app)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.userAgentString = UA
        w.settings.blockNetworkImage = true
        w.settings.mediaPlaybackRequiresUserGesture = true
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val r = request ?: return null
                val h = r.requestHeaders ?: return null
                val auth = h["authorization"] ?: h["Authorization"] ?: return null
                if (auth.startsWith("Bearer ") && (r.url?.host ?: "").endsWith("spotify.com")) {
                    bearer = auth.substring(7).trim(); tokenAt = System.currentTimeMillis()
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val s = request?.url?.scheme?.lowercase()
                return s != "https" && s != "http"
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) { view?.evaluateJavascript(JS_WIDE, null); view?.evaluateJavascript(JS_HOOK, null) }
        }
        w.translationX = -5000f
        val parent = try { host?.invoke() } catch (e: Exception) { null }
        if (parent != null) {
            try { parent.addView(w, 0, FrameLayout.LayoutParams(1280, 2400)) } catch (e: Exception) { w.layout(0, 0, 1280, 2400) }
        } else w.layout(0, 0, 1280, 2400)
        bot = w
        return w
    }

    private fun releaseBot() {
        val w = bot ?: return
        bot = null
        (w.parent as? ViewGroup)?.removeView(w)
        try { w.stopLoading(); w.destroy() } catch (e: Exception) { }
    }

    private suspend fun load(url: String) = withContext(Dispatchers.Main) {
        releaseJob?.cancel()
        botView().loadUrl(url)
    }

    private fun idleLater() {
        releaseJob?.cancel()
        releaseJob = main.launch { delay(3 * 60 * 1000L); releaseBot() }
    }

    private suspend fun js(script: String): String = withContext(Dispatchers.Main) {
        val w = bot ?: return@withContext ""
        val out = suspendCancellableCoroutine<String> { c ->
            try { w.evaluateJavascript(script) { v -> if (c.isActive) c.resume(v ?: "") } } catch (e: Exception) { if (c.isActive) c.resume("") }
        }
        try { if (out.startsWith("\"")) org.json.JSONTokener(out).nextValue() as String else out } catch (e: Exception) { "" }
    }

    /** The person's access token, as the web player uses it ("" if not signed in). */
    private suspend fun token(timeoutMs: Long = 25_000): String {
        if (!connected()) return ""
        if (hasBrowserKey()) browserToken().let { if (it.isNotEmpty()) return it }
        if (!hasCookie()) return ""
        if (bearer.isNotEmpty() && System.currentTimeMillis() - tokenAt < TOKEN_AGE_MS) return bearer
        bearer = ""
        load("$WEB/collection/tracks")
        val end = System.currentTimeMillis() + timeoutMs
        while (bearer.isEmpty() && System.currentTimeMillis() < end) delay(300)
        withContext(Dispatchers.Main) { idleLater() }
        return bearer
    }

    private class ApiError(msg: String, val code: Int, val waitSec: Long = 0) : Exception(msg)

    private suspend fun api(path: String, post: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        val t = token()
        if (t.isEmpty()) throw ApiError("Spotify did not open your session. Connect again.", 401)
        val url = if (path.startsWith("http")) path else API + path
        val b = okhttp3.Request.Builder().url(url).header("Authorization", "Bearer $t").header("App-Platform", "WebPlayer")
        if (post != null) b.post(post.toString().toRequestBody("application/json".toMediaType()))
        Online.http.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiError("Spotify: error ${r.code}", r.code, r.header("Retry-After")?.toLongOrNull() ?: 0)
            val body = r.body!!.string()
            if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /**
     * Spotify's own radio of a song or an artist (about 50 songs), as the web player's "Go to radio": the song or
     * artist is found, then the radio playlist Spotify makes for it is read.
     */
    suspend fun radio(title: String, artist: String, ofArtist: Boolean): ImportPreview {
        if (!connected()) throw Exception("Connect your Spotify account first.")
        val kind = if (ofArtist) "artist" else "track"
        val q = if (ofArtist) artist else listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val found = api("/search?q=${enc(q)}&type=$kind&limit=1").optJSONObject(kind + "s")?.optJSONArray("items")?.optJSONObject(0)
            ?: throw Exception("Spotify did not find “$q”.")
        val uri = found.optString("uri")
        val mix = api("https://spclient.wg.spotify.com/inspiredby-mix/v2/seed_to_playlist/$uri?response-format=json")
        val pl = mix.optJSONArray("mediaItems")?.optJSONObject(0)?.optString("uri").orEmpty().substringAfterLast(':')
        if (pl.isEmpty()) throw Exception("Spotify has no radio for “$q”.")
        val p = preview(pl)
        return p.copy(name = "Radio · " + (if (ofArtist) found.optString("name").ifEmpty { artist } else found.optString("name").ifEmpty { title }),
            source = "spotify:playlist:$pl")
    }

    /**
     * Sends a playlist to the Spotify account: a new private playlist with the songs Spotify finds.
     * Returns how many were found and the playlist's link.
     */
    suspend fun transfer(name: String, songs: List<Pair<String, String>>, progress: (Int) -> Unit = {}): Triple<Int, Int, String> {
        if (!connected()) throw Exception("Connect your Spotify account first (Import → Your Spotify account).")
        val me = api("/me").optString("id").ifEmpty { throw Exception("Spotify did not give your account.") }
        val uris = ArrayList<String>()
        for ((i, s) in songs.withIndex()) {
            progress(i)
            val (title, artist) = s
            val q = if (artist.isNotBlank()) "track:\"$title\" artist:\"${artist.substringBefore(',')}\"" else title
            val hit = try {
                api("/search?q=${enc(q)}&type=track&limit=1").optJSONObject("tracks")?.optJSONArray("items")?.optJSONObject(0)
                    ?: api("/search?q=${enc("$title $artist")}&type=track&limit=1").optJSONObject("tracks")?.optJSONArray("items")?.optJSONObject(0)
            } catch (e: Exception) { null }
            hit?.optString("uri")?.takeIf { it.startsWith("spotify:track:") }?.let { if (it !in uris) uris.add(it) }
        }
        if (uris.isEmpty()) throw Exception("Spotify found none of these songs.")
        val made = api("/users/${enc(me)}/playlists", JSONObject().put("name", name).put("public", false).put("description", "From Tunedrift"))
        val id = made.optString("id").ifEmpty { throw Exception("Spotify did not create the playlist.") }
        for (part in uris.chunked(100)) api("/playlists/$id/tracks", JSONObject().put("uris", JSONArray(part)))
        return Triple(uris.size, songs.size, "$WEB/playlist/$id")
    }

    /**
     * A long list of songs: the first page tells how many there are, then the others are asked four at a time (they
     * were read one after the other). [onFirst] gets the first page at once.
     */
    private suspend fun pagedFast(path: String, onFirst: suspend (List<JSONObject>) -> Unit): List<JSONObject> = coroutineScope {
        fun rows(d: JSONObject) = (d.optJSONArray("items") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
        val first = api(path)
        val head = rows(first)
        val step = first.optInt("limit"); val total = first.optInt("total")
        val next = first.optString("next").takeIf { it.startsWith("http") } ?: return@coroutineScope head
        // The size is not told: one page after the other, as before.
        if (step <= 0 || total <= step) return@coroutineScope head + paged(next, 400)
        val gate = Semaphore(4)
        val rest = (step until total step step).map { from ->
            async { gate.withPermit {
                var tries = 0
                while (true) {
                    try { return@withPermit rows(api("$path&offset=$from")) }
                    catch (e: ApiError) { if (e.code != 429 || ++tries > 3 || e.waitSec > 20) throw e; delay(1000L * e.waitSec.coerceAtLeast(2)) }
                }
                @Suppress("UNREACHABLE_CODE") emptyList<JSONObject>()
            } }
        }
        onFirst(head)
        head + rest.awaitAll().flatten()
    }

    private suspend fun paged(path: String, limit: Int = 80): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var url: String? = path; var n = 0
        while (url != null && n++ < limit) {
            val d = api(url)
            val items = d.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) items.optJSONObject(i)?.let { out.add(it) }
            url = d.optString("next").takeIf { it.startsWith("http") }
        }
        return out
    }

    private fun track(t: JSONObject?): OnlineSong? {
        if (t == null || t.optString("name").isEmpty() || t.optString("type", "track") != "track") return null
        val artists = t.optJSONArray("artists")
        val album = t.optJSONObject("album")
        return OnlineSong(
            id = "sp:" + t.optString("id").ifEmpty { t.optString("name") },
            title = t.optString("name"),
            artist = (0 until (artists?.length() ?: 0)).joinToString(", ") { artists!!.getJSONObject(it).optString("name") },
            album = album?.optString("name").orEmpty(),
            durationSec = t.optInt("duration_ms") / 1000,
            cover = album?.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty(),
        )
    }

    /**
     * The song as Spotify knows it (exact title, every artist, album, its cover), when an account is connected.
     * Null when not connected, not found, or Spotify does not answer.
     */
    suspend fun searchTrack(title: String, artist: String): OnlineSong? {
        if (!connected()) return null
        return try {
            val q = java.net.URLEncoder.encode(if (artist.isNotBlank()) "track:$title artist:$artist" else title, "UTF-8")
            val items = lock.withLock { api("/search?type=track&limit=5&q=$q") }.optJSONObject("tracks")?.optJSONArray("items") ?: return null
            (0 until items.length()).mapNotNull { track(items.optJSONObject(it)) }.firstOrNull()
        } catch (e: Exception) { null }
    }

    /** A song as Spotify knows it, with its album's info (for "Replace covers and info"). */
    data class SpTrack(val title: String, val artist: String, val album: String, val albumArtist: String, val year: String,
                       val trackNo: Int, val durationSec: Int, val cover: String, val thumb: String)

    /** Several songs found on Spotify, with album, album artist, year and track number. Empty when not connected. */
    suspend fun searchFull(title: String, artist: String, limit: Int = 8): List<SpTrack> {
        if (!connected()) return emptyList()
        return try {
            val q = enc(if (artist.isNotBlank()) "track:$title artist:$artist" else title)
            val items = lock.withLock { api("/search?type=track&limit=$limit&q=$q") }.optJSONObject("tracks")?.optJSONArray("items") ?: return emptyList()
            (0 until items.length()).mapNotNull { i ->
                val t = items.optJSONObject(i) ?: return@mapNotNull null
                if (t.optString("name").isEmpty()) return@mapNotNull null
                val artists = t.optJSONArray("artists")
                val al = t.optJSONObject("album")
                val alArtists = al?.optJSONArray("artists")
                val images = al?.optJSONArray("images")
                SpTrack(
                    t.optString("name"),
                    (0 until (artists?.length() ?: 0)).joinToString(", ") { artists!!.getJSONObject(it).optString("name") },
                    al?.optString("name").orEmpty(),
                    (0 until (alArtists?.length() ?: 0)).joinToString(", ") { alArtists!!.getJSONObject(it).optString("name") },
                    al?.optString("release_date").orEmpty().take(4),
                    t.optInt("track_number"), t.optInt("duration_ms") / 1000,
                    images?.optJSONObject(0)?.optString("url").orEmpty(),
                    images?.let { im -> im.optJSONObject((im.length() - 1).coerceAtLeast(0)) }?.optString("url").orEmpty(),
                )
            }
        } catch (e: ApiError) { if (e.code == 429) com.musicflow.play.media.CoverSources.rest("spotify", 30_000); emptyList() }
        catch (e: Exception) { emptyList() }
    }

    /** Public playlists found on Spotify by name: (name, owner, cover). Empty when not connected. */
    suspend fun searchPlaylists(name: String): List<Triple<String, String, String>> {
        if (!connected() || name.isBlank()) return emptyList()
        return try {
            val items = lock.withLock { api("/search?type=playlist&limit=10&q=" + enc(name)) }.optJSONObject("playlists")?.optJSONArray("items") ?: return emptyList()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val img = o.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty()
                if (img.isEmpty()) null else Triple(o.optString("name"), o.optJSONObject("owner")?.optString("display_name").orEmpty(), img)
            }
        } catch (e: Exception) { emptyList() }
    }

    /** Public playlists found on Spotify (Explore → Mixes → Decades): (name, owner, cover, link, songs). */
    suspend fun findPlaylists(q: String, limit: Int = 12): List<Eras.Found> {
        if (!connected() || q.isBlank()) return emptyList()
        return try {
            val items = lock.withLock { api("/search?type=playlist&limit=$limit&q=" + enc(q)) }.optJSONObject("playlists")?.optJSONArray("items") ?: return emptyList()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").ifEmpty { return@mapNotNull null }
                Eras.Found("spotify", o.optString("name"), o.optJSONObject("owner")?.optString("display_name").orEmpty(),
                    o.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty(),
                    o.optJSONObject("tracks")?.optInt("total") ?: 0, "https://open.spotify.com/playlist/$id")
            }
        } catch (e: Exception) { emptyList() }
    }

    // ---------------------------------------------------------------- lists

    /** The account's playlists as read last time: shown at once, while they are read again. */
    fun cached(): List<SpList>? = try {
        val a = JSONArray(Td.prefs.sp.getString("sp_lists_cache", null) ?: return null)
        (0 until a.length()).map { a.getJSONObject(it) }.map { SpList(it.optString("id"), it.optString("name"), it.optInt("count", -1), it.optString("image")) }
    } catch (e: Exception) { null }

    private fun keep(lists: List<SpList>) {
        val a = JSONArray()
        lists.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("count", it.count).put("image", it.image)) }
        Td.prefs.sp.edit().putString("sp_lists_cache", a.toString()).putLong("sp_lists_at", System.currentTimeMillis()).apply()
    }

    /** When the playlists were read last (0: never). */
    fun cachedAt(): Long = Td.prefs.sp.getLong("sp_lists_at", 0L)

    suspend fun playlists(): List<SpList> = readPlaylists().also { if (it.size > 1) keep(it) }

    private suspend fun readPlaylists(): List<SpList> = lock.withLock {
        if (!connected()) throw Exception("Connect your Spotify account first.")
        val liked = SpList("liked", "Liked Songs", -1, "")
        try {
            val items = paged("/me/playlists?limit=50", 20)
            return@withLock listOf(liked) + items.map { p ->
                val total = (p.optJSONObject("tracks") ?: p.optJSONObject("items"))?.optInt("total", -1) ?: -1
                SpList(p.optString("id"), p.optString("name").ifEmpty { "Playlist" }, total,
                    p.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty())
            }
        } catch (e: Exception) { if (!hasCookie()) throw Exception(e.message ?: "Spotify did not answer.") }
        // The Web API refused: the library is read from the web player's page.
        load("$WEB/")
        var last = JSONArray(); var same = 0; var lastCount = -1
        val end = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < end) {
            delay(1000)
            val r = try { JSONArray(js(JS_LIBRARY)) } catch (e: Exception) { JSONArray() }
            if (r.length() > 0) last = r
            if (r.length() > 0 && r.length() == lastCount) { if (++same >= 3) break } else same = 0
            lastCount = r.length()
        }
        withContext(Dispatchers.Main) { idleLater() }
        listOf(liked) + (0 until last.length()).map { last.getJSONObject(it) }.map {
            SpList(it.optString("id"), it.optString("name").ifEmpty { "Playlist" }, -1, it.optString("image").takeIf { s -> s.startsWith("https://") }.orEmpty())
        }
    }

    /** [onPart]: gets the first songs as soon as they are read, while the others come. */
    suspend fun preview(id: String, onPart: suspend (ImportPreview) -> Unit = {}): ImportPreview = lock.withLock {
        val pid = if (id == "liked") "liked" else id.filter { it.isLetterOrDigit() }
        val source = "spotify:account:$pid"
        // The name and the cover come from the playlist's details, which Spotify gives for every playlist (its own
        // ones too), even when it refuses to give the songs: they are kept for the reading from the web player.
        var name = if (pid == "liked") "Liked Songs" else ""
        var cover = ""
        try {
            if (pid == "liked") {
                val songs = pagedFast("/me/tracks?limit=50") { part -> part.mapNotNull { track(it.optJSONObject("track")) }.let { if (it.isNotEmpty()) onPart(ImportPreview("Liked Songs", source, it)) } }.mapNotNull { track(it.optJSONObject("track")) }
                if (songs.isNotEmpty()) return@withLock ImportPreview("Liked Songs", source, songs)
            } else {
                val head = api("/playlists/$pid?fields=name,images")
                name = head.optString("name")
                cover = head.optJSONArray("images")?.optJSONObject(0)?.optString("url").orEmpty()
                fun songsOf(l: List<JSONObject>) = l.mapNotNull { track(it.optJSONObject("item") ?: it.optJSONObject("track")) }
                val first: suspend (List<JSONObject>) -> Unit = { part -> songsOf(part).let { if (it.isNotEmpty()) onPart(ImportPreview(name.ifEmpty { "Playlist" }, source, it, cover)) } }
                val rows = try { pagedFast("/playlists/$pid/items?limit=100", first) } catch (e: ApiError) {
                    if (e.code == 403 || e.code == 404) pagedFast("/playlists/$pid/tracks?limit=100", first) else throw e
                }
                val songs = songsOf(rows)
                if (songs.isNotEmpty()) return@withLock ImportPreview(name.ifEmpty { "Playlist" }, source, songs, cover)
            }
        } catch (e: Exception) { if (!hasCookie()) throw Exception(e.message ?: "Spotify did not answer.") }
        // Spotify's own playlists (This Is, mixes, editorial) are refused by the Web API: they are read through the
        // web player, with the web player's own requests (100 songs at a time), or else from its page, scrolled.
        load(WEB + if (pid == "liked") "/collection/tracks" else "/playlist/$pid")
        delay(1500)
        js(JS_HOOK)
        js(JS_SCRAPE)
        var out = JSONObject()
        var fast = JSONObject()
        var pulling = false
        var shown = false
        fun webSongs(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("title").isNotEmpty() }.mapIndexed { i, x ->
            val d = x.optInt("ms", 0).let { ms -> if (ms > 0) ms / 1000 else x.optString("duration").split(':').mapNotNull { it.toIntOrNull() }.fold(0) { a, b -> a * 60 + b } }
            OnlineSong("sp:$pid:$i", x.optString("title"), x.optString("artist"), x.optString("album"), d, x.optString("cover"))
        }
        val end = System.currentTimeMillis() + 15 * 60 * 1000L
        while (System.currentTimeMillis() < end) {
            delay(700)
            if (!pulling && js("String(!!(window.__mfpHook && window.__mfpHook.req))") == "true") { js(JS_PULL); pulling = true }
            if (pulling) {
                fast = try { JSONObject(js("JSON.stringify(window.__mfpPull || null)").ifEmpty { "{}" }.let { if (it == "null") "{}" else it }) } catch (e: Exception) { fast }
                if (!shown) fast.optJSONArray("items")?.takeIf { it.length() > 0 }?.let { shown = true; onPart(ImportPreview(name.ifEmpty { "Playlist" }, source, webSongs(it), cover)) }
                if (fast.optBoolean("done") && (fast.optJSONArray("items")?.length() ?: 0) > 0) break
                if (fast.optBoolean("done")) pulling = false.also { js("window.__mfpHook.req = null; window.__mfpHook.failed = true") }
            }
            val r = js("JSON.stringify(window.__mfpScrape || null)")
            if (r.isEmpty() || r == "null") { js(JS_HOOK); js(JS_SCRAPE); continue }
            out = try { JSONObject(r) } catch (e: Exception) { out }
            if (out.optBoolean("done") && !pulling) break
        }
        js("window.__mfpStop = true")
        withContext(Dispatchers.Main) { idleLater() }
        val fastItems = fast.optJSONArray("items") ?: JSONArray()
        val items = if (fastItems.length() >= (out.optJSONArray("items")?.length() ?: 0)) fastItems else out.optJSONArray("items") ?: JSONArray()
        val songs = webSongs(items)
        // Every song read? Otherwise a playlist already in the app keeps the ones that are missing here.
        val complete = if (items === fastItems) fast.optBoolean("complete") else out.optBoolean("done") && items.length() >= out.optInt("total")
        if (songs.isEmpty()) throw Exception("Spotify showed no songs for this playlist.")
        val pageName = fast.optString("name").ifEmpty { out.optString("name") }.takeUnless { it.isBlank() || it.equals("Your Library", true) || it.equals("Spotify", true) }.orEmpty()
        val pageCover = fast.optString("cover").ifEmpty { out.optString("cover") }.takeIf { it.startsWith("https://") }.orEmpty()
        ImportPreview(name.ifEmpty { pageName }.ifEmpty { "Playlist" }, source, songs, cover.ifEmpty { pageCover }, complete)
    }

    /**
     * Keeps a copy of the web player's own request for a playlist's songs (its address, its session headers and its
     * query), so the same request can be sent again for 100 songs at a time instead of scrolling the page.
     */
    private const val JS_HOOK = """
(function(){
  if (window.__mfpHook) return;
  var hook = window.__mfpHook = { req: null, failed: false };
  var want = /fetchPlaylist|fetchLibraryTracks/;
  function keep(url, method, headers, body) {
    if (hook.req || hook.failed || !/pathfinder/.test(url)) return;
    if (!want.test(url) && !want.test(body || '')) return;
    hook.req = { url: url, method: method || 'POST', headers: headers, body: body || '' };
  }
  function plain(h) {
    var o = {};
    try { if (!h) return o; if (h.forEach) h.forEach(function (v, k) { o[k] = v; }); else for (var k in h) o[k] = h[k]; } catch (e) {}
    return o;
  }
  var of = window.fetch;
  if (of) window.fetch = function (input, init) {
    try {
      if (input && typeof input === 'object' && input.url) {
        var rq = input; var hd = plain(rq.headers);
        if (/pathfinder/.test(rq.url)) rq.clone().text().then(function (b) { keep(rq.url, rq.method, hd, b); }).catch(function () {});
      } else {
        var u = String(input || '');
        keep(u, init && init.method, plain(init && init.headers), init && typeof init.body === 'string' ? init.body : '');
      }
    } catch (e) {}
    return of.apply(this, arguments);
  };
  var xo = XMLHttpRequest.prototype.open, xs = XMLHttpRequest.prototype.send, xh = XMLHttpRequest.prototype.setRequestHeader;
  XMLHttpRequest.prototype.open = function (m, u) { this.__mfp = { m: m, u: String(u), h: {} }; return xo.apply(this, arguments); };
  XMLHttpRequest.prototype.setRequestHeader = function (k, v) { try { if (this.__mfp) this.__mfp.h[k] = v; } catch (e) {} return xh.apply(this, arguments); };
  XMLHttpRequest.prototype.send = function (b) { try { var x = this.__mfp; if (x) keep(x.u, x.m, x.h, typeof b === 'string' ? b : ''); } catch (e) {} return xs.apply(this, arguments); };
})()"""

    /** Sends the web player's request again, 100 songs at a time, until every song of the playlist is read. */
    private const val JS_PULL = """
(function(){
  var r = window.__mfpHook && window.__mfpHook.req;
  if (!r || window.__mfpPull) return;
  var state = window.__mfpPull = { done: false, complete: false, items: [], total: 0, name: '', cover: '', diag: '' };
  function biggest(srcs) {
    var best = '', w = -1;
    (srcs || []).forEach(function (s) { var x = s.width || s.maxWidth || 0; if (s.url && x >= w) { w = x; best = s.url; } });
    return best;
  }
  function call(offset, limit) {
    var url = r.url, body = r.body;
    if (body) {
      var j = JSON.parse(body); j.variables = j.variables || {}; j.variables.offset = offset; j.variables.limit = limit; body = JSON.stringify(j);
    } else {
      var u = new URL(url, location.href); var v = JSON.parse(u.searchParams.get('variables') || '{}');
      v.offset = offset; v.limit = limit; u.searchParams.set('variables', JSON.stringify(v)); url = u.toString();
    }
    var init = { method: r.method || (body ? 'POST' : 'GET'), headers: r.headers, credentials: 'include' };
    if (body && init.method !== 'GET') init.body = body;
    return fetch(url, init).then(function (res) { if (!res.ok) throw new Error('HTTP ' + res.status); return res.json(); });
  }
  function rows(j) {
    var d = (j && j.data) || {};
    var pl = d.playlistV2, lib = d.me && d.me.library && d.me.library.tracks;
    if (pl) {
      if (pl.name) state.name = pl.name;
      var im = pl.images && pl.images.items && pl.images.items[0];
      if (im && !state.cover) state.cover = biggest(im.sources);
    }
    var c = pl ? pl.content : lib;
    if (!c) return null;
    state.total = c.totalCount || state.total;
    return (c.items || []).map(function (it) {
      var w = it.itemV2 || it.item || it.track || {};
      var t = w.data || w;
      if (!t || !t.name) return null;
      var al = t.albumOfTrack || t.album || {};
      var ar = ((t.artists && t.artists.items) || []).map(function (a) { return (a.profile && a.profile.name) || a.name || ''; }).filter(Boolean);
      var ms = (t.trackDuration && t.trackDuration.totalMilliseconds) || (t.duration && t.duration.totalMilliseconds) || 0;
      return { title: t.name, artist: ar.join(', '), album: al.name || '', ms: ms, cover: biggest(al.coverArt && al.coverArt.sources) };
    });
  }
  (async function () {
    try {
      var offset = 0, step = 100, guard = 0;
      while (guard++ < 200) {
        var got = rows(await call(offset, step));
        if (got === null) { state.diag = 'unknown answer'; break; }
        got.forEach(function (x) { if (x) state.items.push(x); });
        offset += got.length;
        if (state.total && offset >= state.total) { state.complete = true; break; }
        if (!got.length) { state.complete = !state.total; break; }
      }
    } catch (e) { state.diag = String(e); }
    state.done = true;
  })();
})()"""

    /** The web player's desktop layout (library on the side) in the hidden page. */
    private const val JS_WIDE = """
(function(){ try {
  var m = document.querySelector('meta[name=viewport]');
  if (!m) { m = document.createElement('meta'); m.name = 'viewport'; (document.head || document.documentElement).appendChild(m); }
  m.content = 'width=1280';
} catch (e) {} })()"""

    private const val JS_LIBRARY = """
(function(){
  try { var m = document.querySelector('meta[name=viewport]'); if (m && m.content !== 'width=1280') m.content = 'width=1280'; } catch (e) {}
  var seen = {}, out = [];
  function add(id, name, image) {
    if (!id || seen[id]) return;
    seen[id] = 1;
    out.push({ id: id, name: ((name || '').trim().split('\n')[0] || 'Playlist').slice(0, 200), image: image || '' });
  }
  function nameOf(el, id) {
    var t = document.getElementById('listrow-title-spotify:playlist:' + id);
    var n = t ? t.textContent : '';
    if (!n) { var img = el.querySelector('img[alt]'); n = img ? img.getAttribute('alt') : ''; }
    if (!n) n = el.getAttribute('aria-label') || '';
    if (!n) n = (el.innerText || '').split('\n').filter(function (x) { return x.trim() && !/^(playlist|liste de lecture)\b/i.test(x.trim()); })[0] || '';
    return n;
  }
  function imgOf(el) { var i = el.querySelector('img'); return i ? (i.getAttribute('src') || '') : ''; }
  document.querySelectorAll('[aria-labelledby*="spotify:playlist:"], [id*="spotify:playlist:"]').forEach(function (el) {
    var m = ((el.getAttribute('aria-labelledby') || '') + ' ' + el.id).match(/spotify:playlist:([A-Za-z0-9]+)/);
    if (!m) return;
    var row = el.closest('[role="row"]') || el;
    add(m[1], nameOf(row, m[1]), imgOf(row));
  });
  var side = document.querySelector('#Desktop_LeftSidebar_Id, [data-testid="left-sidebar"], nav[aria-label]') || document;
  side.querySelectorAll('a[href*="/playlist/"]').forEach(function (a) {
    var m = (a.getAttribute('href') || '').match(/\/playlist\/([A-Za-z0-9]+)/);
    if (m) add(m[1], a.innerText || a.getAttribute('title') || a.getAttribute('aria-label'), imgOf(a.closest('[role="row"]') || a));
  });
  // The library list only shows what is on screen: move it down a screen for the next look.
  var row = side.querySelector('[role="row"], a[href*="/playlist/"]');
  for (var el = row, i = 0; el && i < 25; i++, el = el.parentElement) {
    var s = getComputedStyle(el).overflowY;
    if ((s === 'auto' || s === 'scroll') && el.scrollHeight > el.clientHeight) {
      el.scrollTop = Math.min(el.scrollTop + el.clientHeight, el.scrollHeight); break;
    }
  }
  return out;
})()"""

    /** Reads a song list page to the end (based on MusicFlow's playlist reader). */
    private const val JS_SCRAPE = """
(function(){
  if (window.__mfpScrape) return;
  try { var mv = document.querySelector('meta[name=viewport]'); if (mv) mv.content = 'width=1280'; } catch (e) {}
  var state = window.__mfpScrape = { done: false, items: [], total: 0, name: '', diag: '' };
  var store = {};
  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  function rows() { return document.querySelectorAll('[data-testid="tracklist-row"]'); }
  function total() {
    var t = (document.querySelector('main') || document.body).innerText || '';
    var m = t.match(/([\d][\d\s  ,.]*)\s*(songs?|titres?|chansons?|canciones|músicas|songs)/i);
    return m ? parseInt(m[1].replace(/[^\d]/g, ''), 10) : 0;
  }
  function scroller() {
    var el = rows()[0];
    for (var i = 0; i < 25 && el; i++, el = el.parentElement) {
      var s = getComputedStyle(el).overflowY;
      if ((s === 'scroll' || s === 'auto') && el.scrollHeight > el.clientHeight) return el;
    }
    return document.scrollingElement;
  }
  function read() {
    rows().forEach(function (row, n) {
      var p = row.parentElement;
      var idx = (p && p.getAttribute('aria-rowindex')) || row.getAttribute('aria-rowindex');
      var link = row.querySelector('[data-testid="internal-track-link"]') || row.querySelector('a[href*="/track/"]');
      var title = link ? link.textContent.trim() : '';
      if (!title) return;
      if (!idx) idx = 'x' + title + '|' + n;
      var artists = [].slice.call(row.querySelectorAll('a[href*="/artist/"]')).map(function (a) { return a.textContent.trim(); })
        .filter(Boolean).filter(function (v, i, a) { return a.indexOf(v) === i; }).join(', ');
      var album = row.querySelector('a[href*="/album/"]');
      var img = row.querySelector('img');
      var d = (row.innerText || '').match(/\b\d{1,2}:\d{2}(:\d{2})?\b/g) || [];
      store[idx] = { title: title, artist: artists, album: album ? album.textContent.trim() : '',
                     duration: d.length ? d[d.length - 1] : '', cover: img ? (img.currentSrc || img.src || '') : '' };
    });
  }
  function count() { return Object.keys(store).length; }
  (async function () {
    try {
      for (var w = 0; w < 60 && !rows().length; w++) await sleep(500);
      // Not the side panel's "Your Library" title: the playlist's own title, else the page's.
      var og = document.querySelector('meta[property="og:title"]');
      var h1 = document.querySelector('[data-testid="entityTitle"] h1, [data-testid="entityTitle"], [data-testid="playlist-page"] h1, main section h1');
      var nm = h1 ? h1.textContent.trim() : '';
      if (!nm || /^your library$/i.test(nm)) nm = og ? (og.getAttribute('content') || '').trim() : '';
      if (!nm || /^your library$/i.test(nm)) nm = (document.title || '').replace(/\s*[|\-–]\s*(playlist by .*|Spotify.*)$/i, '').trim();
      state.name = /^your library$/i.test(nm) ? '' : nm;
      var oi = document.querySelector('meta[property="og:image"]');
      var hi = document.querySelector('[data-testid="playlist-image"] img, [data-testid="entity-image"] img, main section img');
      state.cover = (oi && oi.getAttribute('content')) || (hi && (hi.getAttribute('src') || '')) || '';
      if (!rows().length) {
        var txt = (document.body && document.body.innerText) || '';
        state.diag = JSON.stringify({ url: location.href.slice(0, 120), title: document.title.slice(0, 80),
          login: /\b(log in|se connecter|sign up|s'inscrire)\b/i.test(txt), text: txt.slice(0, 160).replace(/\s+/g, ' ') });
        state.done = true; return;
      }
      state.total = total();
      read();
      var sc = scroller();
      var stale = 0, last = -1, limit = Date.now() + 15 * 60 * 1000;
      while (Date.now() < limit && !window.__mfpStop) {
        sc.scrollTop = sc.scrollTop + Math.max(200, sc.clientHeight - 150);
        await sleep(400);
        read();
        state.items = Object.keys(store).sort(function (a, b) { return (+a) - (+b); }).map(function (k) { return store[k]; });
        if (state.total && count() >= state.total) break;
        var atEnd = sc.scrollTop + sc.clientHeight >= sc.scrollHeight - 4;
        if (count() === last) { if (++stale >= (atEnd ? 4 : 12)) break; } else stale = 0;
        last = count();
      }
      if (state.total && count() < state.total) {  // a second pass, slower, for the rows that were missed
        sc.scrollTop = 0; await sleep(800);
        while (Date.now() < limit && !window.__mfpStop && sc.scrollTop + sc.clientHeight < sc.scrollHeight - 4) {
          sc.scrollTop = sc.scrollTop + Math.max(150, sc.clientHeight / 2);
          await sleep(700); read();
        }
      }
      state.items = Object.keys(store).sort(function (a, b) { return (+a) - (+b); }).map(function (k) { return store[k]; });
    } catch (e) { state.diag = String(e); }
    state.done = true;
  })();
})()"""
}
