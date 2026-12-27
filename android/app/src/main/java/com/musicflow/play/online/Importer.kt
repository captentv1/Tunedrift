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

/** [complete]: false when the source stopped answering before the end (a playlist then never loses songs, see Dynamic.apply). */
data class ImportPreview(val name: String, val source: String, val tracks: List<OnlineSong>, val cover: String = "", val complete: Boolean = true)

/** Playlists from a link (Spotify, Deezer, YouTube, YouTube Music), a file (m3u, csv, txt) or "Artist - Title" lines. */
object Importer {

    /** One of the playlists of a YouTube channel (or its videos). */
    data class ChannelList(val name: String, val url: String, val count: Long, val cover: String)

    /** A link to a YouTube channel (not to one of its playlists or videos). */
    fun isChannel(input: String): Boolean {
        val l = Regex("""https?://\S+""").find(input.trim())?.value ?: return false
        return "youtu" in l && "list=" !in l && "watch" !in l && Regex("""/(@[^/?]+|channel/[^/?]+|c/[^/?]+|user/[^/?]+)""").containsMatchIn(l)
    }

    /** The playlists of a YouTube channel, its videos first. */
    suspend fun channelLists(input: String): List<ChannelList> = withContext(Dispatchers.IO) {
        Online.ready()
        val link = Regex("""https?://\S+""").find(input.trim())?.value ?: throw Exception("Paste the link of a YouTube channel.")
        val yt = ServiceList.YouTube
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(yt, link.replace("music.youtube.com", "www.youtube.com"))
        val out = ArrayList<ChannelList>()
        if (info.id.startsWith("UC")) out.add(ChannelList("Videos of ${info.name}", "https://www.youtube.com/playlist?list=UU" + info.id.substring(2), -1,
            info.avatars.maxByOrNull { it.height }?.url.orEmpty()))
        val tab = info.tabs.firstOrNull { it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.PLAYLISTS) }
        if (tab != null) try {
            val t = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(yt, tab)
            t.relatedItems.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>().forEach { p ->
                out.add(ChannelList(p.name, p.url, p.streamCount, p.thumbnails.maxByOrNull { it.height }?.url.orEmpty()))
            }
        } catch (e: Exception) { }
        if (out.isEmpty()) throw Exception("No playlist on this channel.")
        out
    }

    /** A playlist file: m3u / m3u8, csv (Exportify, TuneMyMusic, Soundiiz…) or txt. */
    fun fromFile(name: String, text: String): ImportPreview {
        val base = name.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Imported list" }
        val ext = name.substringAfterLast('.', "").lowercase()
        val tracks = when {
            ext == "m3u" || ext == "m3u8" || text.trimStart().startsWith("#EXTM3U") -> m3u(text)
            ext == "csv" -> csv(text)
            else -> fromText(text).tracks
        }.filter { it.title.isNotBlank() }
        if (tracks.isEmpty()) throw Exception("No song found in this file.")
        return ImportPreview(base, "", tracks)
    }

    private fun m3u(text: String): List<OnlineSong> {
        val out = ArrayList<OnlineSong>()
        var info: Pair<Int, String>? = null
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF", true)) {
                val d = l.substringAfter(':').substringBefore(',').trim().substringBefore(' ').toIntOrNull() ?: 0
                info = d to l.substringAfter(',', "").trim()
            } else if (l.isNotEmpty() && !l.startsWith("#")) {
                val label = info?.second?.takeIf { it.isNotBlank() }
                    ?: l.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').replace(Regex("""^\d+[ ._-]+"""), "")
                val (a, t) = if (" - " in label) label.substringBefore(" - ") to label.substringAfter(" - ") else "" to label
                out.add(OnlineSong("m3u:${out.size}", t.trim(), a.trim(), durationSec = (info?.first ?: 0).coerceAtLeast(0)))
                info = null
            }
        }
        return out
    }

    /** CSV with a header row: the columns of the title, the artist, the album and the length are found by name. */
    private fun csv(text: String): List<OnlineSong> {
        val rows = parseCsv(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return emptyList()
        val head = rows[0].map { it.trim().lowercase() }
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOfFirst { it == n }.takeIf { it >= 0 } }
            ?: names.firstNotNullOfOrNull { n -> head.indexOfFirst { it.contains(n) }.takeIf { it >= 0 } } ?: -1
        val ti = col("track name", "title", "song", "name", "titre", "track")
        val ar = col("artist name(s)", "artist name", "artists", "artist", "artiste")
        val al = col("album name", "album")
        val du = col("duration (ms)", "duration", "durée", "length")
        val sp = col("track uri", "spotify uri", "uri")
        if (ti < 0) return rows.map { r -> r.joinToString(" - ") }.let { fromText(it.joinToString("\n")).tracks }
        return rows.drop(1).mapIndexed { i, r ->
            val dRaw = r.getOrNull(du).orEmpty().trim()
            val d = when {
                ':' in dRaw -> dRaw.split(':').mapNotNull { it.toIntOrNull() }.fold(0) { a, b -> a * 60 + b }
                (dRaw.toLongOrNull() ?: 0) > 10_000 -> ((dRaw.toLongOrNull() ?: 0) / 1000).toInt()
                else -> dRaw.toIntOrNull() ?: 0
            }
            val uri = r.getOrNull(sp).orEmpty().trim()
            OnlineSong(if (uri.startsWith("spotify:track:")) "sp:$uri" else "csv:$i", r.getOrNull(ti).orEmpty().trim(),
                r.getOrNull(ar).orEmpty().trim().replace(Regex("""\s*[;|]\s*"""), ", "), r.getOrNull(al).orEmpty().trim(), d)
        }
    }

    private fun parseCsv(text: String): List<List<String>> {
        val first = text.lineSequence().firstOrNull().orEmpty()
        val sep = if (first.count { it == ';' } > first.count { it == ',' }) ';' else ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>(); val cell = StringBuilder(); var q = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                q && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> q = !q
                !q && c == sep -> { row.add(cell.toString()); cell.clear() }
                !q && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    suspend fun preview(input: String): ImportPreview = withContext(Dispatchers.IO) {
        val text = input.trim()
        val link = Regex("""https?://\S+""").find(text)?.value
        when {
            link == null -> fromText(text)
            "spotify" in link -> spotifyAny(link)
            "deezer" in link -> deezer(link)
            "youtu" in link -> youtube(link)
            "music.apple.com" in link || "itunes.apple.com" in link -> apple(link)
            "soundcloud.com" in link -> soundcloud(link)
            "tiktok.com" in link || "instagram.com" in link -> throw Exception("The song of this video was not found (it may be its own sound, or the page hides it). Search it by its name.")
            else -> throw Exception("This link is not known: Spotify, Deezer, YouTube, YouTube Music, Apple Music or SoundCloud.")
        }
    }

    /**
     * A link to one song, shared to Tunedrift from YouTube, YouTube Music, Spotify or Deezer ("Share" → Tunedrift):
     * the song to download. Null for a playlist, an album or anything else (those open in the import preview).
     */
    suspend fun single(text: String): OnlineSong? = withContext(Dispatchers.IO) {
        var link = Regex("""https?://\S+""").find(text)?.value ?: return@withContext null
        if ("deezer.page.link" in link || "link.deezer" in link)
            link = Online.http.newCall(okhttp3.Request.Builder().url(link).build()).execute().use { it.request.url.toString() }
        when {
            // A TikTok or an Instagram video: the song it uses, found and downloaded.
            "tiktok.com" in link || "instagram.com" in link -> videoSound(link)
            "youtu" in link && ("v=" in link || "youtu.be/" in link || "/shorts/" in link) -> {
                Online.ready()
                val info = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(ServiceList.YouTube, link)
                val s = OnlineSong(info.url, info.name, (info.uploaderName ?: "").removeSuffix(" - Topic"),
                    durationSec = info.duration.toInt().coerceAtLeast(0),
                    cover = info.thumbnails.maxByOrNull { it.height }?.url.orEmpty(), url = info.url)
                // "Artist - Title (Official Video)" on plain YouTube: the names are fixed again when it downloads.
                if (" - " in s.title && (s.artist.isEmpty() || s.artist.endsWith("VEVO", true)))
                    s.copy(artist = s.title.substringBefore(" - ").trim(), title = s.title.substringAfter(" - ").trim())
                else s
            }
            "spotify" in link && Regex("""track[/:]([A-Za-z0-9]{10,})""").containsMatchIn(link) -> {
                val id = Regex("""track[/:]([A-Za-z0-9]{10,})""").find(link)!!.groupValues[1]
                val html = get("https://open.spotify.com/embed/track/$id")
                val json = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
                    ?: return@withContext null
                val e = JSONObject(json).getJSONObject("props").getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
                val artists = e.optJSONArray("artists")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.ifEmpty { null } } }.orEmpty()
                val cover = e.optJSONObject("coverArt")?.optJSONArray("sources")?.let { a ->
                    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.maxByOrNull { it.optInt("width") }?.optString("url")
                }.orEmpty()
                val title = e.optString("name").ifEmpty { e.optString("title") }
                if (title.isBlank()) null
                else OnlineSong("sp:spotify:track:$id", title, artists.joinToString(", ").ifEmpty { e.optString("subtitle") },
                    durationSec = (e.optLong("duration", 0) / 1000).toInt(), cover = cover)
            }
            "deezer" in link && Regex("""track/(\d+)""").containsMatchIn(link) -> {
                val id = Regex("""track/(\d+)""").find(link)!!.groupValues[1]
                val t = JSONObject(get("https://api.deezer.com/track/$id"))
                if (t.has("error")) null
                else OnlineSong("dz:$id", t.optString("title"), t.optJSONObject("artist")?.optString("name").orEmpty(),
                    t.optJSONObject("album")?.optString("title").orEmpty(), t.optInt("duration"), t.optJSONObject("album")?.optString("cover_xl").orEmpty())
            }
            else -> null
        }
    }

    /** A mix of a genre (Explore → Mixes): a playlist that follows the mix, new songs come in by themselves. */
    suspend fun mix(id: Long, title: String, cover: String): ImportPreview {
        val tracks = Deezer.mixTracks(id).map { it.toOnline() }
        if (tracks.isEmpty()) throw Exception("This mix is empty for now.")
        return ImportPreview(title.ifBlank { "Mix" }, "mix:deezer:$id", tracks, cover)
    }

    /** The source of an imported playlist read again (to sync it). */
    suspend fun refetch(source: String): ImportPreview {
        val parts = source.split(':')
        return when {
            source.startsWith("spotify:account:") -> SpotifyAccount.preview(parts.getOrElse(2) { "" })
            source.startsWith("spotify:") && parts.size >= 3 -> withContext(Dispatchers.IO) { spotifyAny("https://open.spotify.com/${parts[1]}/${parts[2]}") }
            source.startsWith("deezer:") && parts.size >= 3 -> withContext(Dispatchers.IO) { deezer("https://www.deezer.com/${parts[1]}/${parts[2]}") }
            source.startsWith("youtube:account:") -> YouTubeAccount.preview(parts.getOrElse(2) { "" })
            source.startsWith("youtube:") -> withContext(Dispatchers.IO) { youtube("https://www.youtube.com/playlist?list=" + source.removePrefix("youtube:")) }
            source.startsWith("apple:") -> withContext(Dispatchers.IO) { apple(source.removePrefix("apple:")) }
            source.startsWith("soundcloud:") -> withContext(Dispatchers.IO) { soundcloud(source.removePrefix("soundcloud:")) }
            source.startsWith("mix:deezer:") -> mix(parts.getOrElse(2) { "0" }.toLongOrNull() ?: 0L, "", "")
            source.startsWith("radio:deezer:") -> deezerRadio(parts.getOrElse(2) { "0" }.toLongOrNull() ?: 0L, "", "")
            else -> throw Exception("This playlist can't be synced.")
        }.let { p -> if (source.startsWith("spotify:account:") || source.startsWith("youtube:account:")) p else p.copy(source = source) }
    }

    /**
     * A Spotify playlist: with the person's account when connected (every song, with covers), otherwise its public
     * page (songs without covers: they are found after).
     */
    private suspend fun spotifyAny(link: String): ImportPreview {
        val m = Regex("""playlist[/:]([A-Za-z0-9]{10,})""").find(link)
        if (m != null && SpotifyAccount.connected()) {
            try {
                val p = SpotifyAccount.preview(m.groupValues[1])
                return p.copy(source = "spotify:playlist:" + m.groupValues[1])
            } catch (e: Exception) { }
        }
        return withContext(Dispatchers.IO) { spotify(link) }
    }

    /**
     * A radio of a song or an artist, about 50 songs: Spotify's own radio when the account is connected, otherwise
     * Deezer's radio of the artist (the song itself first).
     */
    suspend fun radio(title: String, artist: String, ofArtist: Boolean): ImportPreview {
        if (SpotifyAccount.connected()) try { return SpotifyAccount.radio(title, artist, ofArtist) } catch (e: Exception) { }
        var artistName = artist; var songTitle = title
        if (artistName.isBlank() && songTitle.isNotBlank()) {
            // Only a title: the song is found first, for its artist.
            val hit = try { Deezer.searchTracks(songTitle, "").firstOrNull() } catch (e: Exception) { null } ?: throw Exception("“$songTitle” was not found online.")
            artistName = hit.artist; songTitle = hit.title
        }
        val main = Library.mainArtistOf(artistName)
        val a = Deezer.artistByName(main) ?: throw Exception("“$main” was not found online.")
        return deezerRadio(a.id, if (ofArtist) "" else songTitle, a.name)
    }

    private suspend fun deezerRadio(artistId: Long, seedTitle: String, artistName: String): ImportPreview {
        val list = Deezer.radio(artistId).toMutableList()
        if (seedTitle.isNotEmpty()) {
            val seed = list.firstOrNull { Deezer.same(it, seedTitle, artistName, 0) }
                ?: try { Deezer.searchTracks(seedTitle, artistName).firstOrNull { it.sure } } catch (e: Exception) { null }
            if (seed != null) { list.removeAll { it.id == seed.id }; list.add(0, seed) }
        }
        if (list.isEmpty()) throw Exception("No radio for this artist.")
        val name = artistName.ifEmpty { list.firstOrNull()?.artist.orEmpty() }
        return ImportPreview("Radio · " + (seedTitle.ifEmpty { name }), "radio:deezer:$artistId", list.map { it.toOnline() }, list.first().cover)
    }

    /** Apple Music: the public page of a playlist or an album holds its songs (with covers). */
    private fun apple(link: String): ImportPreview {
        val html = get(link.substringBefore('?'))
        val songs = ArrayList<OnlineSong>()
        var name = Regex("""<meta property="og:title" content="([^"]*)"""").find(html)?.groupValues?.get(1)?.let { unescape(it) }.orEmpty()
        val cover = Regex("""<meta property="og:image" content="([^"]*)"""").find(html)?.groupValues?.get(1).orEmpty()
        // The page's data: every object with a title and an artist name is a song.
        val data = Regex("""<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
        if (data != null) {
            val seen = HashSet<String>()
            fun art(o: JSONObject?): String {
                val u = o?.optJSONObject("dictionary")?.optString("url") ?: o?.optString("url") ?: return ""
                return u.replace("{w}", "600").replace("{h}", "600").replace("{f}", "jpg").replace("{c}", "bb")
            }
            fun walk(x: Any?) {
                when (x) {
                    is JSONObject -> {
                        val t = x.optString("title"); val a = x.optString("artistName")
                        if (t.isNotEmpty() && a.isNotEmpty() && (x.has("duration") || x.has("trackNumber") || x.optString("contentDescriptor").isNotEmpty() || x.has("artwork"))) {
                            val d = x.optLong("duration", 0)
                            val key = (x.optString("id").ifEmpty { "$a|$t" })
                            if (seen.add(key)) songs.add(OnlineSong("am:$key", t, a, x.optString("albumName"), if (d > 10_000) (d / 1000).toInt() else d.toInt(), art(x.optJSONObject("artwork"))))
                        }
                        for (k in x.keys()) walk(x.opt(k))
                    }
                    is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
                }
            }
            try { walk(org.json.JSONTokener(data).nextValue()) } catch (e: Exception) { }
        }
        if (songs.isEmpty()) {
            // Older pages: the songs' JSON-LD.
            for (m in Regex("""<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).findAll(html)) {
                try {
                    val o = JSONObject(m.groupValues[1])
                    if (name.isEmpty()) name = o.optString("name")
                    val tr = o.optJSONArray("track") ?: o.optJSONObject("tracks")?.optJSONArray("itemListElement") ?: continue
                    for (i in 0 until tr.length()) {
                        val t = tr.optJSONObject(i)?.let { it.optJSONObject("item") ?: it } ?: continue
                        val by = t.optJSONObject("byArtist")?.optString("name") ?: t.optJSONArray("byArtist")?.optJSONObject(0)?.optString("name").orEmpty()
                        val dur = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").find(t.optString("duration"))?.groupValues?.let {
                            (it[1].toIntOrNull() ?: 0) * 3600 + (it[2].toIntOrNull() ?: 0) * 60 + (it[3].toIntOrNull() ?: 0) } ?: 0
                        songs.add(OnlineSong("am:$i", t.optString("name"), by, "", dur))
                    }
                } catch (e: Exception) { }
            }
        }
        if (songs.isEmpty()) throw Exception("Apple Music did not give the list. Is the playlist public?")
        name = name.replace(Regex("""\s+(on|sur) Apple Music$"""), "").ifEmpty { "Apple Music" }
        return ImportPreview(name, "apple:" + link.substringBefore('?'), songs, cover)
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

    /** SoundCloud: a playlist (set) or an artist's songs, read by NewPipe. */
    private fun soundcloud(link: String): ImportPreview {
        Online.ready()
        val sc = ServiceList.SoundCloud
        val info = PlaylistInfo.getInfo(sc, link)
        val items = ArrayList<StreamInfoItem>(info.relatedItems)
        var next = info.nextPage
        var guard = 0
        while (next != null && guard++ < 20) {
            val p = PlaylistInfo.getMoreItems(sc, link, next)
            items.addAll(p.items); next = p.nextPage
        }
        val tracks = items.mapIndexed { i, it ->
            val n = it.name
            // "Artist - Title" is common on SoundCloud; otherwise the uploader is the artist.
            val (a, t) = if (" - " in n) n.substringBefore(" - ").trim() to n.substringAfter(" - ").trim() else (it.uploaderName ?: "") to n
            OnlineSong("sc:$i:" + it.url, t, a, "", it.duration.toInt().coerceAtLeast(0), it.thumbnails.maxByOrNull { x -> x.height }?.url.orEmpty().replace("-large.", "-t500x500."))
        }
        if (tracks.isEmpty()) throw Exception("No song in this SoundCloud list.")
        return ImportPreview(info.name, "soundcloud:$link", tracks, info.thumbnails.maxByOrNull { it.height }?.url.orEmpty().replace("-large.", "-t500x500."), complete = next == null)
    }

    private fun fromText(text: String): ImportPreview {
        val tracks = text.lines().map { it.trim().trimStart('-', '•', '*').trim() }.filter { it.isNotEmpty() }.mapIndexed { i, l ->
            val (a, t) = if (" - " in l) l.substringBefore(" - ") to l.substringAfter(" - ") else "" to l
            OnlineSong("text:$i", t.trim(), a.trim())
        }
        if (tracks.isEmpty()) throw Exception("Paste a link, or one song per line (Artist - Title).")
        return ImportPreview("Imported list", "", tracks)
    }

    /** A JSON string as written in a page ("Beyonc\u00e9"): read back. */
    private fun unjson(raw: String): String = try { JSONObject("{\"v\":\"$raw\"}").getString("v") } catch (e: Exception) { raw }

    /**
     * The song of a TikTok or Instagram video, from its page (TikTok writes its "music"; Instagram its "music_info"
     * when the page shows it). Null when the video uses its own sound ("original sound") or the song is not shown.
     */
    private suspend fun videoSound(link: String): OnlineSong? {
        val html = get(link)  // short links (vm.tiktok.com) lead to the video
        val (title, artist) = if ("tiktok" in link) {
            val m = Regex(""""music":\{"id":"[^"]*","title":"((?:[^"\\]|\\.)*)".*?"authorName":"((?:[^"\\]|\\.)*)"""", RegexOption.DOT_MATCHES_ALL).find(html) ?: return null
            unjson(m.groupValues[1]) to unjson(m.groupValues[2])
        } else {
            val m = Regex(""""song_name":"((?:[^"\\]|\\.)*)".*?"artist_name":"((?:[^"\\]|\\.)*)"""", RegexOption.DOT_MATCHES_ALL).find(html)
                ?: Regex(""""title":"((?:[^"\\]|\\.)*)","display_artist":"((?:[^"\\]|\\.)*)"""").find(html) ?: return null
            unjson(m.groupValues[1]) to unjson(m.groupValues[2])
        }
        val t = title.trim()
        if (t.isEmpty() || Regex("""(?i)original sound|son original|sonido original|suono originale|original audio|audio original|الصوت الأصلي""").containsMatchIn(t)) return null
        return Online.find(t, artist.trim(), 0) ?: OnlineSong("v:" + t, t, artist.trim())
    }

    private fun get(url: String): String {
        val r = Online.http.newCall(okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
            .header("Accept-Language", "en").build()).execute()
        return r.use { if (!it.isSuccessful) throw Exception("The page did not open (${it.code})") else it.body!!.string() }
    }

    /** Spotify: the public "embed" page of a playlist or an album holds its song list. */
    private fun spotify(link: String): ImportPreview {
        val m = Regex("""(playlist|album|track|artist)[/:]([A-Za-z0-9]{10,})""").find(link) ?: throw Exception("Use the link of a Spotify playlist, album or artist.")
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
        val cover = entity.optJSONObject("coverArt")?.optJSONArray("sources")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.maxByOrNull { it.optInt("width") }?.optString("url")
        } ?: entity.opt("visualIdentity")?.toString()?.let { Regex("""https://i\.scdn\.co/image/[A-Za-z0-9]+""").find(it)?.value }
        // An album: its cover is every song's cover.
        val all = if (kind == "album" && !cover.isNullOrEmpty()) tracks.map { it.copy(cover = cover) } else tracks
        // This public page stops at 100 songs: a longer playlist read with the account before keeps the others.
        return ImportPreview(name, "spotify:$kind:$id", all, cover.orEmpty(), complete = kind != "playlist" || list.length() < 100)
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
        return ImportPreview(name, "deezer:$kind:$id", out, o.optString("picture_xl").ifEmpty { o.optString("cover_xl") }, complete = page == null)
    }

    private fun youtube(link: String): ImportPreview {
        Online.ready()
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
        return ImportPreview(info.name, "youtube:" + info.id, tracks, info.thumbnails.maxByOrNull { it.height }?.url.orEmpty(), complete = next == null)
    }

    /**
     * Creates (or updates) the playlist: songs already on the phone are linked, the others stay in it to play from the
     * internet, and are downloaded when [download] (always for a computer's songs: they are copied over Wi-Fi).
     * Returns the playlist and how many songs are not on the phone.
     */
    suspend fun start(p: ImportPreview, name: String, download: Boolean): Pair<Long, Int> =
        Dynamic.create(p, name, download || p.source.startsWith("pc:"))
}
