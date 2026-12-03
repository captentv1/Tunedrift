package com.musicflow.play.online

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Tunedrift on a computer of the same Wi-Fi (started with run_lan.bat): its playlists are imported on the phone,
 * and the songs the phone does not have are copied from the computer (the files themselves, tags and covers included).
 */
object PcLink {
    data class PcList(val id: String, val name: String, val count: Int)

    class Pc(val base: String, val token: String)

    fun parse(link: String): Pc {
        val text = link.trim().let { if ("://" in it) it else "http://$it" }
        val u = Uri.parse(text)
        if (u.scheme !in setOf("http", "https") || u.host.isNullOrEmpty()) throw Exception("Paste the link shown by Tunedrift on the computer (http://…:5091/?t=…).")
        val t = u.getQueryParameter("t").orEmpty()
        if (t.isEmpty()) throw Exception("The link has no key (?t=…). Copy the whole link.")
        return Pc("${u.scheme}://${u.encodedAuthority}", t)
    }

    private fun get(pc: Pc, path: String): JSONObject {
        val url = pc.base + path + (if ("?" in path) "&" else "?") + "t=" + Uri.encode(pc.token)
        try {
            Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").build()).execute().use { r ->
                if (r.code == 403) throw Exception("The computer refused (wrong key?). Copy its link again.")
                if (!r.isSuccessful) throw Exception("Error ${r.code} from the computer.")
                return JSONObject(r.body!!.string())
            }
        } catch (e: java.io.IOException) {
            throw Exception("Cannot reach the computer. Same Wi-Fi? Is Tunedrift started with run_lan.bat?")
        }
    }

    suspend fun lists(link: String): List<PcList> = withContext(Dispatchers.IO) {
        val pc = parse(link)
        val col = get(pc, "/api/collections")
        val tracks = get(pc, "/api/tracks").optJSONArray("tracks")
        val out = arrayListOf(PcList("all", "All songs", tracks?.length() ?: 0),
            PcList("favorites", "Favorites", col.optJSONArray("favorites")?.length() ?: 0))
        val pl = col.optJSONArray("playlists")
        for (i in 0 until (pl?.length() ?: 0)) {
            val p = pl!!.getJSONObject(i)
            out.add(PcList(p.optString("id"), p.optString("name").ifEmpty { "Playlist" }, p.optJSONArray("tracks")?.length() ?: 0))
        }
        out
    }

    suspend fun preview(link: String, id: String): ImportPreview = withContext(Dispatchers.IO) {
        val pc = parse(link)
        val col = get(pc, "/api/collections")
        val arr = get(pc, "/api/tracks").optJSONArray("tracks")
        val tracks = HashMap<String, JSONObject>()
        val order = ArrayList<String>()
        for (i in 0 until (arr?.length() ?: 0)) { val t = arr!!.getJSONObject(i); tracks[t.optString("id")] = t; order.add(t.optString("id")) }
        fun ids(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }
        val (name, list) = when (id) {
            "all" -> "All songs" to order
            "favorites" -> "Favorites" to ids(col.optJSONArray("favorites"))
            else -> {
                val pl = col.optJSONArray("playlists")
                val p = (0 until (pl?.length() ?: 0)).map { pl!!.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: throw Exception("This playlist is no longer on the computer.")
                p.optString("name").ifEmpty { "Playlist" } to ids(p.optJSONArray("tracks"))
            }
        }
        val q = Uri.encode(pc.token)
        val songs = list.mapNotNull { tid ->
            val t = tracks[tid] ?: return@mapNotNull null
            OnlineSong(
                id = "pc:$tid", title = t.optString("title"), artist = t.optString("artist"), album = t.optString("album"),
                durationSec = t.optDouble("length_s", 0.0).toInt(),
                cover = "${pc.base}/api/cover/$tid?t=$q",
                url = "${pc.base}/api/audio/$tid?t=$q",
                ext = t.optString("format").ifEmpty { "mp3" },
            )
        }.filter { it.title.isNotBlank() }
        if (songs.isEmpty()) throw Exception("No song in this list on the computer.")
        ImportPreview(name, "pc:${pc.base}:$id", songs)
    }
}

/**
 * "Send to a friend": this phone becomes a small Tunedrift "computer" on the Wi-Fi (or on its own hotspot), with the
 * same address form and API as the computer's Tunedrift (/api/tracks, /api/collections, /api/audio/…), so the
 * friend's Tunedrift receives the songs with [PcLink], files copied as they are (cover, tags and lyrics inside).
 * The QR code opens a page in any browser: with Tunedrift, one button brings the list into the app; without it, each
 * song downloads from the page. It runs while the "Send" window is open.
 */
object FriendLink {
    private class Shared(val id: String, val song: com.musicflow.play.data.Song)

    private var server: java.net.ServerSocket? = null
    private var pool: java.util.concurrent.ExecutorService? = null
    private var token = ""
    private var name = ""
    private var songs: List<Shared> = emptyList()
    /** How many songs were sent since the window opened. */
    val sent = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** The phone's address on the Wi-Fi or its hotspot, or null when it is on neither. */
    private fun localIp(): String? {
        val all = try { java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() } catch (e: Exception) { emptyList() }
        val found = all.filter { try { it.isUp && !it.isLoopback } catch (e: Exception) { false } }.flatMap { ni ->
            ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().filter { it.isSiteLocalAddress }.map { ni.name to it.hostAddress }
        }
        return (found.firstOrNull { (n, _) -> n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") } ?: found.firstOrNull())?.second
    }

    /** Starts sending [list] (only the songs that are files of the phone). Returns the link the QR code holds. */
    @Synchronized
    fun start(ctx: android.content.Context, listName: String, list: List<com.musicflow.play.data.Song>): String {
        stop()
        val files = list.filter { it.path.isNotEmpty() && !Remote.isRemote(it.uri) }
        if (files.isEmpty()) throw Exception("Only songs on the phone can be sent.")
        val ip = localIp() ?: throw Exception("Connect to Wi-Fi, or turn on your hotspot, then try again.")
        token = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        name = listName
        songs = files.mapIndexed { i, s -> Shared("s$i", s) }
        sent.value = 0
        val ss = java.net.ServerSocket(0)
        server = ss
        val p = java.util.concurrent.Executors.newFixedThreadPool(4)
        pool = p
        val app = ctx.applicationContext
        Thread({
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (e: Exception) { break }
                try { p.execute { serve(app, c) } } catch (e: Exception) { c.close() }
            }
        }, "td-send").start()
        return "http://$ip:${ss.localPort}/?t=$token"
    }

    @Synchronized
    fun stop() {
        try { server?.close() } catch (e: Exception) { }
        server = null
        pool?.shutdownNow(); pool = null
    }

    private fun serve(ctx: android.content.Context, c: java.net.Socket) { c.use { sock ->
        sock.soTimeout = 20_000
        val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = input.readLine() ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val h = input.readLine() ?: break
            if (h.isEmpty()) break
            headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
        }
        val target = line.split(' ').getOrNull(1) ?: "/"
        val uri = android.net.Uri.parse("http://x$target")
        val out = java.io.BufferedOutputStream(sock.getOutputStream())
        fun reply(code: Int, type: String, body: ByteArray, extra: String = "") {
            out.write(("HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$extra" +
                "Access-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(body); out.flush()
        }
        if (uri.getQueryParameter("t") != token) { reply(403, "text/plain", "Wrong key".toByteArray()); return }
        val path = uri.path.orEmpty()
        when {
            path == "/" || path.isEmpty() -> reply(200, "text/html; charset=utf-8", page().toByteArray())
            path == "/api/tracks" -> reply(200, "application/json", org.json.JSONObject().put("tracks", org.json.JSONArray().apply {
                for (s in songs) put(org.json.JSONObject().put("id", s.id).put("title", s.song.title).put("artist", s.song.artist)
                    .put("album", s.song.album).put("length_s", s.song.durationMs / 1000.0).put("format", s.song.ext.ifEmpty { "mp3" }))
            }).toString().toByteArray())
            path == "/api/collections" -> reply(200, "application/json", org.json.JSONObject().put("favorites", org.json.JSONArray())
                .put("playlists", org.json.JSONArray().put(org.json.JSONObject().put("id", "shared").put("name", name)
                    .put("tracks", org.json.JSONArray(songs.map { it.id })))).toString().toByteArray())
            path.startsWith("/api/cover/") -> {
                val s = songs.firstOrNull { it.id == path.substringAfterLast('/') }
                val bmp = s?.let { kotlinx.coroutines.runBlocking { com.musicflow.play.media.Artwork.load(ctx, it.song.uri, it.song.path, 600, web = false) } }
                if (bmp == null) reply(404, "text/plain", ByteArray(0))
                else reply(200, "image/jpeg", java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray())
            }
            path.startsWith("/api/audio/") -> {
                val s = songs.firstOrNull { it.id == path.substringAfterLast('/') } ?: run { reply(404, "text/plain", ByteArray(0)); return }
                val f = java.io.File(s.song.path)
                val stream = { if (f.canRead()) f.inputStream() else ctx.contentResolver.openInputStream(android.net.Uri.parse(s.song.uri))!! }
                val total = if (f.canRead()) f.length() else s.song.size
                // One range at a time ("bytes=a-b"), as the downloads of the app ask for.
                val range = headers["range"]?.let { Regex("""bytes=(\d*)-(\d*)""").find(it) }
                val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val to = (range?.groupValues?.get(2)?.toLongOrNull() ?: (total - 1)).coerceAtMost(total - 1)
                val len = (to - from + 1).coerceAtLeast(0)
                val file = (s.song.artist.ifBlank { "" }.let { if (it.isEmpty()) "" else "$it - " } + s.song.title)
                    .replace(Regex("""[\\/:*?"<>|]"""), " ").take(120) + "." + s.song.ext.ifEmpty { "mp3" }
                out.write(("HTTP/1.1 ${if (range != null) "206 Partial Content" else "200 OK"}\r\n" +
                    "Content-Type: ${s.song.mime.ifEmpty { "audio/mpeg" }}\r\nContent-Length: $len\r\nAccept-Ranges: bytes\r\n" +
                    (if (range != null) "Content-Range: bytes $from-$to/$total\r\n" else "") +
                    "Content-Disposition: attachment; filename*=UTF-8''${android.net.Uri.encode(file)}\r\nConnection: close\r\n\r\n").toByteArray())
                stream().use { i ->
                    var skip = from
                    while (skip > 0) { val n = i.skip(skip); if (n <= 0) break; skip -= n }
                    val buf = ByteArray(64 * 1024)
                    var left = len
                    while (left > 0) {
                        val n = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
                out.flush()
                if (to >= total - 1) sent.value = sent.value + 1
            }
            else -> reply(404, "text/plain", ByteArray(0))
        }
    } }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** The page the friend's camera opens: works in any browser. */
    private fun page(): String {
        val self = "?t=$token"
        val open = "tunedrift://receive?l=" + android.net.Uri.encode(server?.let { "http://${localIp()}:${it.localPort}/?t=$token" } ?: "")
        val rows = songs.joinToString("") { s ->
            "<a class=row href=\"/api/audio/${s.id}$self\" download><img src=\"/api/cover/${s.id}$self\" onerror=\"this.style.visibility='hidden'\">" +
                "<span><b>${esc(s.song.title)}</b><i>${esc(s.song.artist)}</i></span><em>⬇</em></a>"
        }
        return """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>${esc(name)} · Tunedrift</title><style>
body{margin:0;font-family:system-ui,sans-serif;background:#140f26;color:#f3eefe}
main{max-width:560px;margin:0 auto;padding:20px 16px 40px}h1{font-size:22px;margin:6px 0 2px}p{color:#b7acd6;margin:4px 0 16px}
.btn{display:block;text-align:center;padding:14px;border-radius:14px;background:linear-gradient(90deg,#8b5cf6,#ec4899);color:#fff;font-weight:700;text-decoration:none;margin-bottom:18px}
.row{display:flex;align-items:center;gap:12px;padding:8px;border-radius:12px;color:inherit;text-decoration:none}.row:active{background:#2a2147}
img{width:46px;height:46px;border-radius:9px;object-fit:cover;background:#2a2147}span{flex:1;min-width:0}b,i{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
i{font-style:normal;color:#b7acd6;font-size:14px}em{font-style:normal;color:#ec4899}</style></head><body><main>
<h1>${esc(name)}</h1><p>${songs.size} song${if (songs.size == 1) "" else "s"} sent from Tunedrift</p>
<a class=btn href="${esc(open)}">Open in Tunedrift</a>
<p>No Tunedrift? Tap a song to download it.</p>$rows</main></body></html>"""
    }
}
