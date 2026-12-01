package com.musicflow.play.online

import com.musicflow.play.Td
import com.musicflow.play.data.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class ImportPreview(val name: String, val source: String, val tracks: List<OnlineSong>)

/** Playlists from a link (Spotify, Deezer, YouTube, YouTube Music) or a list of "Artist - Title" lines. */
object Importer {

    suspend fun preview(input: String): ImportPreview = withContext(Dispatchers.IO) {
        val text = input.trim()
        val link = Regex("""https?://\S+""").find(text)?.value
        when {
            link == null -> fromText(text)
            "spotify" in link -> spotify(link)
            "deezer" in link -> deezer(link)
            "youtu" in link -> youtube(link)
            else -> throw Exception("This link is not known: Spotify, Deezer, YouTube or YouTube Music.")
        }
    }

    private fun fromText(text: String): ImportPreview {
        val tracks = text.lines().map { it.trim().trimStart('-', '•', '*').trim() }.filter { it.isNotEmpty() }.mapIndexed { i, l ->
            val (a, t) = if (" - " in l) l.substringBefore(" - ") to l.substringAfter(" - ") else "" to l
            OnlineSong("text:$i", t.trim(), a.trim())
        }
        if (tracks.isEmpty()) throw Exception("Paste a link, or one song per line (Artist - Title).")
        return ImportPreview("Imported list", "", tracks)
    }

    private fun get(url: String): String {
        val r = Online.http.newCall(okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
            .header("Accept-Language", "en").build()).execute()
        return r.use { if (!it.isSuccessful) throw Exception("The page did not open (${it.code})") else it.body!!.string() }
    }

    /** Spotify: the public "embed" page of a playlist or an album holds its song list. */
    private fun spotify(link: String): ImportPreview {
        val m = Regex("""(playlist|album|track)[/:]([A-Za-z0-9]{10,})""").find(link) ?: throw Exception("Use the link of a Spotify playlist or album.")
        val kind = m.groupValues[1]; val id = m.groupValues[2]
        val html = get("https://open.spotify.com/embed/$kind/$id")
        val json = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
            ?: throw Exception("Spotify did not give the list. Is the playlist public?")
        val entity = JSONObject(json).getJSONObject("props").getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        val name = entity.optString("name").ifEmpty { entity.optString("title", "Spotify") }
        val list = entity.optJSONArray("trackList") ?: JSONArray()
        val tracks = (0 until list.length()).map { i ->
            val t = list.getJSONObject(i)
            OnlineSong("sp:" + t.optString("uri", "$i"), t.optString("title"), t.optString("subtitle").replace(" ", " "),
                if (kind == "album") name else "", (t.optLong("duration", 0) / 1000).toInt())
        }.filter { it.title.isNotBlank() }
        if (tracks.isEmpty()) throw Exception("No song in this Spotify list.")
        return ImportPreview(name, "spotify:$kind:$id", tracks)
    }

    private fun deezer(link: String): ImportPreview {
        var l = link
        if ("deezer.page.link" in l || "link.deezer" in l) {
            l = Online.http.newCall(okhttp3.Request.Builder().url(l).build()).execute().use { it.request.url.toString() }
        }
        val m = Regex("""(playlist|album)/(\d+)""").find(l) ?: throw Exception("Use the link of a Deezer playlist or album.")
        val kind = m.groupValues[1]; val id = m.groupValues[2]
        val o = JSONObject(get("https://api.deezer.com/$kind/$id"))
        if (o.has("error")) throw Exception("Deezer: " + o.getJSONObject("error").optString("message"))
        val name = o.optString("title", "Deezer")
        val out = ArrayList<OnlineSong>()
        var page: JSONObject? = o.optJSONObject("tracks")
        var guard = 0
        while (page != null && guard++ < 20) {
            val data = page.optJSONArray("data") ?: break
            for (i in 0 until data.length()) {
                val t = data.getJSONObject(i)
                out.add(OnlineSong("dz:" + t.optLong("id"), t.optString("title"), t.optJSONObject("artist")?.optString("name").orEmpty(),
                    t.optJSONObject("album")?.optString("title") ?: (if (kind == "album") name else ""), t.optInt("duration"),
                    t.optJSONObject("album")?.optString("cover_xl").orEmpty().ifEmpty { o.optString("cover_xl") }))
            }
            val next = page.optString("next")
            page = if (next.startsWith("https://api.deezer.com/")) JSONObject(get(next)) else null
        }
        return ImportPreview(name, "deezer:$kind:$id", out)
    }

    private fun youtube(link: String): ImportPreview {
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, link)
        val items = ArrayList<StreamInfoItem>(info.relatedItems)
        var next = info.nextPage
        var guard = 0
        while (next != null && guard++ < 30) {
            val p = PlaylistInfo.getMoreItems(ServiceList.YouTube, link, next)
            items.addAll(p.items)
            next = p.nextPage
        }
        val tracks = items.map { with(Online) { it.toSong() } }.map { s ->
            // "Artist - Title (Official Video)" on plain YouTube.
            if (" - " in s.title && (s.artist.isEmpty() || s.artist.endsWith("VEVO", true))) s.copy(artist = s.title.substringBefore(" - ").trim(), title = s.title.substringAfter(" - ").trim())
            else s
        }
        return ImportPreview(info.name, "youtube:" + info.id, tracks)
    }

    /** Creates (or updates) the playlist: songs already on the phone are linked, the others are downloaded. */
    suspend fun start(p: ImportPreview, name: String): Pair<Int, Int> {
        val lib = Td.repo.library.value
        val have = ArrayList<String>()
        val missing = ArrayList<OnlineSong>()
        for (t in p.tracks) {
            val tt = Library.fold(t.title)
            val ta = Library.fold(Library.splitArtists(t.artist).firstOrNull() ?: t.artist)
            val s = lib.songs.firstOrNull { Library.fold(it.title) == tt && (ta.isEmpty() || Library.fold(it.artist).contains(ta)) }
                ?: lib.songs.firstOrNull { Library.fold(it.title).startsWith(tt.take(18)) && ta.isNotEmpty() && Library.fold(it.artist).contains(ta) }
            if (s != null) have.add(s.uri) else missing.add(t)
        }
        val existing = if (p.source.isNotEmpty()) Td.db.playlists().bySource(p.source) else null
        val id = if (existing != null) {
            Td.repo.addToPlaylist(existing.id, have); existing.id
        } else Td.repo.createPlaylist(name, have, p.source)
        if (Online.supported) {
            // The playlist's own order is kept (the downloads finish in any order) and can number the songs.
            Online.setOrder(id, p.tracks)
            val place = p.tracks.withIndex().associate { (i, t) -> t.id to i }
            Online.download(missing, id, missing.map { place[it.id] ?: -1 })
        }
        return have.size to missing.size
    }
}
