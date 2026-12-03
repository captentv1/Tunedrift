package com.musicflow.play.online

import com.musicflow.play.data.Library
import com.musicflow.play.media.LyricsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Deezer's public catalog (no account): song info and covers for the tag editor, artists, albums, charts and
 * new releases. Read only.
 */
object Deezer {
    data class Track(
        val id: Long, val title: String, val artist: String, val album: String, val albumId: Long,
        val cover: String, val thumb: String, val durationSec: Int, val preview: String,
        /** Filled by [track] only. */
        val trackNo: Int = 0, val year: String = "", val albumArtist: String = "", val genre: String = "",
        /** Same title, artist and length as the song being edited. */
        val sure: Boolean = false,
    ) {
        fun toOnline() = OnlineSong("dz:$id", title, artist, album, durationSec, cover)
    }

    data class Artist(val id: Long, val name: String, val picture: String, val fans: Int, val albums: Int)
    data class Album(val id: Long, val title: String, val artist: String, val cover: String, val year: String, val type: String, val genre: String = "", val tracks: List<Track> = emptyList())
    data class Genre(val id: Long, val name: String, val picture: String)

    private const val API = "https://api.deezer.com"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private val pace = Any()
    private var last = 0L

    /**
     * Deezer answers 50 questions every 5 seconds: they are spaced out (at most about 9 a second), and when Deezer
     * says "too many" ("Quota limit exceeded"), the app waits and asks again instead of giving up.
     */
    private fun get(path: String): JSONObject {
        val url = if (path.startsWith("http")) path else API + path
        var tries = 0
        // Never waits on the app's main thread (the player and the screens run there): it asks once, as before.
        val main = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
        if (main) tries = 3
        while (true) {
            if (!main) synchronized(pace) {
                val wait = last + 110 - System.currentTimeMillis()
                if (wait > 0) Thread.sleep(wait)
                last = System.currentTimeMillis()
            }
            val o = Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").build()).execute().use { r ->
                if (r.code == 429 && tries < 3) null
                else if (!r.isSuccessful) throw Exception("Deezer is not reachable (error ${r.code}).")
                else JSONObject(r.body!!.string())
            }
            val err = o?.optJSONObject("error")
            val quota = o == null || (err != null && (err.optInt("code") == 4 || err.optString("message").contains("quota", true)))
            if (quota && tries < 3) { tries++; Thread.sleep(5_200L * tries); continue }
            if (o == null) throw Exception("Deezer is busy, try again in a moment.")
            if (err != null) throw Exception("Deezer: " + err.optString("message"))
            return o
        }
    }

    private fun track(t: JSONObject, albumFallback: JSONObject? = null): Track {
        val al = t.optJSONObject("album") ?: albumFallback
        return Track(
            t.optLong("id"), t.optString("title"), t.optJSONObject("artist")?.optString("name").orEmpty(),
            al?.optString("title").orEmpty(), al?.optLong("id") ?: 0L,
            al?.optString("cover_xl").orEmpty(), al?.optString("cover_medium").orEmpty(),
            t.optInt("duration"), t.optString("preview"), t.optInt("track_position"),
        )
    }

    private fun tracks(a: JSONArray?, album: JSONObject? = null) = (0 until (a?.length() ?: 0)).map { track(a!!.getJSONObject(it), album) }

    private fun words(s: String) = Library.fold(LyricsStore.cleanTitle(s)).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    /** Same song? Title and artist alike, length within 4 s when known. */
    fun same(t: Track, title: String, artist: String, durationSec: Int): Boolean {
        val a = words(title); val b = words(t.title)
        val titleOk = a.isNotEmpty() && (a == b || (b.startsWith(a) && a.length >= b.length * .6) || (a.startsWith(b) && b.length >= a.length * .6))
        val x = words(artist); val y = words(t.artist)
        val artistOk = x.isEmpty() || x.contains(y) || y.contains(x)
        val lenOk = durationSec <= 0 || t.durationSec <= 0 || kotlin.math.abs(t.durationSec - durationSec) <= 4
        return titleOk && artistOk && lenOk
    }

    /** Songs found for the tag editor, the same song first. */
    suspend fun searchTracks(title: String, artist: String, durationSec: Int = 0): List<Track> = withContext(Dispatchers.IO) {
        val strict = if (artist.isNotBlank()) "artist:\"$artist\" track:\"${LyricsStore.cleanTitle(title)}\"" else LyricsStore.cleanTitle(title)
        val found = LinkedHashMap<Long, Track>()
        for (q in listOf(strict, "$artist ${LyricsStore.cleanTitle(title)}".trim())) {
            try { tracks(get("/search?q=" + enc(q) + "&limit=15").optJSONArray("data")).forEach { found.putIfAbsent(it.id, it) } } catch (e: Exception) { }
            if (found.size >= 5) break
        }
        found.values.map { it.copy(sure = same(it, title, artist, durationSec)) }.sortedBy { !it.sure }
    }

    /** Everything about one song: track number, year, album artist and genre (from its album). */
    suspend fun full(t: Track): Track = withContext(Dispatchers.IO) {
        val o = try { get("/track/${t.id}") } catch (e: Exception) { return@withContext t }
        val al = try { if (t.albumId > 0) get("/album/${t.albumId}") else null } catch (e: Exception) { null }
        t.copy(
            trackNo = o.optInt("track_position", t.trackNo),
            year = (o.optString("release_date").ifEmpty { al?.optString("release_date").orEmpty() }).take(4),
            albumArtist = al?.optJSONObject("artist")?.optString("name").orEmpty(),
            genre = al?.optJSONObject("genres")?.optJSONArray("data")?.optJSONObject(0)?.optString("name").orEmpty(),
            cover = al?.optString("cover_xl")?.ifEmpty { null } ?: t.cover,
        )
    }

    suspend fun album(id: Long): Album = withContext(Dispatchers.IO) {
        val o = get("/album/$id")
        Album(o.optLong("id"), o.optString("title"), o.optJSONObject("artist")?.optString("name").orEmpty(), o.optString("cover_xl"),
            o.optString("release_date").take(4), o.optString("record_type"),
            o.optJSONObject("genres")?.optJSONArray("data")?.optJSONObject(0)?.optString("name").orEmpty(),
            tracks(o.optJSONObject("tracks")?.optJSONArray("data"), o).mapIndexed { i, t -> if (t.trackNo > 0) t else t.copy(trackNo = i + 1) })
    }

    /** Albums online that could be this one (to fix an album's info and track numbers). */
    suspend fun searchAlbums(name: String, artist: String): List<Album> = withContext(Dispatchers.IO) {
        val q = if (artist.isNotBlank()) "artist:\"$artist\" album:\"$name\"" else name
        val a = try { get("/search/album?q=" + enc(q) + "&limit=8").optJSONArray("data") } catch (e: Exception) { null }
            ?: get("/search/album?q=" + enc("$artist $name") + "&limit=8").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map {
            Album(it.optLong("id"), it.optString("title"), it.optJSONObject("artist")?.optString("name").orEmpty(), it.optString("cover_xl"), "", it.optString("record_type"))
        }
    }

    suspend fun searchArtists(q: String): List<Artist> = withContext(Dispatchers.IO) {
        val a = get("/search/artist?q=" + enc(q) + "&limit=12").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map { Artist(it.optLong("id"), it.optString("name"), it.optString("picture_xl"), it.optInt("nb_fan"), it.optInt("nb_album")) }
    }

    /** An artist by name (the first match), for the artist pages of the library. */
    suspend fun artistByName(name: String): Artist? = try {
        searchArtists(name).firstOrNull { words(it.name) == words(name) } ?: searchArtists(name).firstOrNull()
    } catch (e: Exception) { null }

    suspend fun artist(id: Long): Artist = withContext(Dispatchers.IO) {
        val it = get("/artist/$id")
        Artist(it.optLong("id"), it.optString("name"), it.optString("picture_xl"), it.optInt("nb_fan"), it.optInt("nb_album"))
    }

    suspend fun topTracks(artistId: Long, limit: Int = 10): List<Track> = withContext(Dispatchers.IO) {
        tracks(get("/artist/$artistId/top?limit=$limit").optJSONArray("data"))
    }

    suspend fun albums(artistId: Long): List<Album> = withContext(Dispatchers.IO) {
        val a = get("/artist/$artistId/albums?limit=60").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map {
            Album(it.optLong("id"), it.optString("title"), "", it.optString("cover_xl"), it.optString("release_date").take(4), it.optString("record_type"))
        }.sortedByDescending { it.year }
    }

    suspend fun related(artistId: Long): List<Artist> = withContext(Dispatchers.IO) {
        val a = get("/artist/$artistId/related?limit=12").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map { Artist(it.optLong("id"), it.optString("name"), it.optString("picture_xl"), it.optInt("nb_fan"), 0) }
    }

    /** A playlist found online (popular now on Deezer). */
    data class WebList(val id: Long, val title: String, val cover: String, val count: Int, val by: String)

    /** The popular playlists of the moment (of a genre, or of all). */
    suspend fun chartPlaylists(genreId: Long = 0): List<WebList> = withContext(Dispatchers.IO) {
        val a = get("/chart/$genreId/playlists?limit=24").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map {
            WebList(it.optLong("id"), it.optString("title"), it.optString("picture_xl"), it.optInt("nb_tracks"), it.optJSONObject("user")?.optString("name").orEmpty())
        }
    }

    /** A mix of a genre (Deezer's "radios": Rap mix, Raï, Lo-fi, Workout…), about 40 songs that change over time. */
    data class Mix(val id: Long, val title: String, val cover: String, val genre: String)

    /** Every mix, grouped by genre in Deezer's order. */
    suspend fun mixes(): List<Pair<String, List<Mix>>> = withContext(Dispatchers.IO) {
        val a = get("/radio/genres").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.mapNotNull { g ->
            val name = g.optString("title")
            val r = g.optJSONArray("radios") ?: return@mapNotNull null
            val list = (0 until r.length()).map { r.getJSONObject(it) }.map {
                Mix(it.optLong("id"), it.optString("title"), it.optString("picture_xl").ifEmpty { it.optString("picture_big") }, name)
            }.filter { it.id > 0 && it.title.isNotBlank() }
            if (list.isEmpty()) null else name to list
        }
    }

    suspend fun mixTracks(id: Long): List<Track> = withContext(Dispatchers.IO) {
        tracks(get("/radio/$id/tracks?limit=50").optJSONArray("data"))
    }

    /** A radio of an artist: songs of the artist and of artists alike (about 50). */
    suspend fun radio(artistId: Long): List<Track> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<Long, Track>()
        try { tracks(get("/artist/$artistId/radio?limit=50").optJSONArray("data")).forEach { out.putIfAbsent(it.id, it) } } catch (e: Exception) { }
        if (out.size < 40) {
            // Not enough: popular songs of the artist and of similar artists, mixed.
            val more = ArrayList<Track>()
            try { more += tracks(get("/artist/$artistId/top?limit=10").optJSONArray("data")) } catch (e: Exception) { }
            val near = try { get("/artist/$artistId/related?limit=10").optJSONArray("data") } catch (e: Exception) { null }
            for (i in 0 until minOf(8, near?.length() ?: 0)) {
                try { more += tracks(get("/artist/${near!!.getJSONObject(i).optLong("id")}/top?limit=5").optJSONArray("data")) } catch (e: Exception) { }
            }
            more.shuffled().forEach { if (out.size < 50) out.putIfAbsent(it.id, it) }
        }
        out.values.toList()
    }

    /** Popular now: songs, artists and albums of the chart. */
    suspend fun chart(genreId: Long = 0): Triple<List<Track>, List<Artist>, List<Album>> = withContext(Dispatchers.IO) {
        val o = get("/chart/$genreId")
        val ar = o.optJSONObject("artists")?.optJSONArray("data")
        val al = o.optJSONObject("albums")?.optJSONArray("data")
        Triple(
            tracks(o.optJSONObject("tracks")?.optJSONArray("data")),
            (0 until (ar?.length() ?: 0)).map { ar!!.getJSONObject(it) }.map { Artist(it.optLong("id"), it.optString("name"), it.optString("picture_xl"), 0, 0) },
            (0 until (al?.length() ?: 0)).map { al!!.getJSONObject(it) }.map { Album(it.optLong("id"), it.optString("title"), it.optJSONObject("artist")?.optString("name").orEmpty(), it.optString("cover_xl"), "", it.optString("record_type")) },
        )
    }

    suspend fun genres(): List<Genre> = withContext(Dispatchers.IO) {
        val a = get("/genre").optJSONArray("data")
        (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.filter { it.optLong("id") != 0L }.map { Genre(it.optLong("id"), it.optString("name"), it.optString("picture_xl")) }
    }

    /** Playlists found on Deezer by name: (name, owner, cover). */
    suspend fun searchPlaylists(name: String): List<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        val a = try { get("/search/playlist?q=" + enc(name) + "&limit=12").optJSONArray("data") } catch (e: Exception) { null }
        (0 until (a?.length() ?: 0)).mapNotNull { i ->
            val o = a!!.optJSONObject(i) ?: return@mapNotNull null
            val img = o.optString("picture_xl")
            if (img.isEmpty()) null else Triple(o.optString("title"), o.optJSONObject("user")?.optString("name").orEmpty(), img)
        }
    }

    /** Downloads a picture (a cover found online), at most 3 MB. */
    suspend fun bytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            Online.http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes()?.takeIf { it.size < 3_000_000 } else null
            }
        } catch (e: Exception) { null }
    }
}
