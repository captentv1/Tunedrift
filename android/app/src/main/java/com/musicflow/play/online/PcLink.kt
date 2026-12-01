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
