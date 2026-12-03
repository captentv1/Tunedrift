package com.musicflow.play.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.musicflow.play.data.Library
import com.musicflow.play.online.Deezer
import com.musicflow.play.online.Online
import com.musicflow.play.online.SpotifyAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * A song as a catalog knows it (Spotify, YouTube Music, iTunes, Deezer): its cover and its info. Used to replace a
 * song's cover and fill its fields from the source the person picks, and by the song editor's "Find online".
 */
data class Found(
    val source: String, val title: String, val artist: String, val album: String = "", val albumArtist: String = "",
    val year: String = "", val genre: String = "", val trackNo: Int = 0, val durationSec: Int = 0,
    /** The big cover (HD when the source has it). */
    val cover: String = "",
    /** A small one, for the lists. */
    val thumb: String = "",
    /** Same title, artist and length as the song looked for. */
    val sure: Boolean = false,
    /** Deezer's own song, to read the rest of its info. */
    val dz: Deezer.Track? = null,
)

object CoverSources {
    /** The sources, in the order they are shown. */
    val ALL = listOf("spotify", "youtube", "itunes", "deezer")

    /**
     * A source that answered "too many questions" (iTunes allows about 20 a minute, Deezer 50 every 5 s, Spotify
     * a few a second) rests until this time: it is not asked meanwhile, and a song is not called "not found" because
     * of it (it is looked for again once the source answers again).
     */
    private val restUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun rest(src: String, ms: Long) { restUntil[src] = maxOf(restUntil[src] ?: 0L, System.currentTimeMillis() + ms) }
    fun restLeft(src: String): Long = ((restUntil[src] ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
    fun resting(src: String) = restLeft(src) > 0
    fun anyResting() = ALL.any { resting(it) }

    private val I = RegexOption.IGNORE_CASE
    /** "(Official Music Video)", "[Clip officiel]", "(Lyrics)", "(Visualizer)", "(Remastered 2011)"… */
    private val junkBrackets = Regex("""\s*[(\[{【][^)\]}】]*\b(?:official|officiel(?:le)?|oficial|lyrics?|paroles?|letra|audio|video|vid[eé]o|clip|visuali[sz]er|hd|hq|4k|mv|m/v|remaster(?:ed)?|explicit|full song|music)\b[^)\]}】]*[)\]}】]""", I)
    /** "Song - Official Video", "Song | Clip Officiel", "Song - Remastered 2011". */
    private val junkTail = Regex("""\s+[-|–—/:]\s*(?:official|officiel|oficial|lyrics?|paroles?|audio|clip|video|vid[eé]o|visuali[sz]er|remaster(?:ed)?|hd|4k)\b.*$""", I)
    private val featTail = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s.+$""", I)
    private val trackNo = Regex("""^\s*\d{1,3}\s*[-.)]\s+""")
    private val noArtist = setOf("", "unknown", "<unknown>", "unknown artist", "artiste inconnu", "various artists", "various", "tunedrift", "youtube")

    /** An artist as the catalogs write it: without "VEVO", " - Topic", "Official"; "" when unknown. */
    fun tidyArtist(a: String): String {
        val x = a.trim().replace(Regex("""\s*-\s*topic$""", I), "").replace(Regex("""vevo$""", I), "")
            .replace(Regex("""\s+(?:official|officiel|music|tv)$""", I), "").trim()
        return if (Library.fold(x) in noArtist) "" else x
    }

    /** A title as the catalogs write it: without the video words, the "feat.", the track number or the file's extension. */
    fun tidyTitle(t: String): String {
        var x = LyricsStore.cleanTitle(t.trim().replace(Regex("""\.(mp3|m4a|flac|ogg|opus|wav|webm|aac)$""", I), ""))
        repeat(2) { x = junkBrackets.replace(x, "").trim() }
        x = junkTail.replace(x, "").trim()
        x = featTail.replace(x, "").trim()
        x = x.replace(trackNo, "").trim().trim('-', '|', '–', '—', ' ')
        return x.ifBlank { t.trim() }
    }

    /**
     * The title and artist to look for: "Artist - Title" written in the title (songs from videos) is split, and the
     * artist is taken from there when the file has none.
     */
    fun tidy(title: String, artist: String): Pair<String, String> {
        var t = tidyTitle(title)
        var a = tidyArtist(artist)
        Regex("""^(.+?)\s+[-–—]\s+(.+)$""").find(t)?.let { m ->
            val left = m.groupValues[1].trim(); val right = m.groupValues[2].trim()
            val l = Library.fold(left).replace(Regex("""[^\p{L}\p{N}]"""), ""); val w = Library.fold(a).replace(Regex("""[^\p{L}\p{N}]"""), "")
            if (a.isEmpty() || (l.isNotEmpty() && w.isNotEmpty() && (l.contains(w) || w.contains(l)))) {
                t = tidyTitle(right)
                if (a.isEmpty()) a = tidyArtist(left)
            }
        }
        return t to a
    }

    /** The first artist only ("A feat. B, C" → "A"), for the searches. */
    private fun mainArtist(a: String) = Library.splitArtists(a).firstOrNull()?.trim()?.ifEmpty { null } ?: a

    fun label(id: String) = when (id) {
        "spotify" -> "Spotify"; "youtube" -> "YouTube Music"; "itunes" -> "iTunes"; "deezer" -> "Deezer"; else -> id
    }

    /** Spotify needs the account connected (Import); YouTube is in the GitHub version only. */
    fun available(id: String) = when (id) {
        "spotify" -> SpotifyAccount.connected()
        "youtube" -> Online.supported
        else -> true
    }

    /** Why a source can't be used now ("" when it can). */
    fun whyNot(id: String) = when {
        available(id) -> ""
        id == "spotify" -> "Connect your Spotify account first (Import → Your Spotify account)."
        else -> "Not in this version of the app."
    }

    /** YouTube Music's square covers exist much bigger than the 120 px of the search. */
    fun bigYouTube(u: String): String = when {
        u.contains("googleusercontent.com") || u.contains("ggpht.com") -> u.replace(Regex("""=w\d+-h\d+"""), "=w1200-h1200")
        u.contains("ytimg.com/vi/") -> u.substringBefore('?').replace(Regex("""/[a-z]*default\.jpg$"""), "/maxresdefault.jpg")
        else -> u
    }

    /** Songs found on one source, the same song first. */
    suspend fun search(src: String, title: String, artist: String, durationSec: Int): List<Found> = withContext(Dispatchers.IO) {
        if (resting(src)) return@withContext emptyList()
        val (clean, who) = tidy(title, artist)
        val artist = who
        val main = mainArtist(who)
        fun same(t: String, a: String, d: Int) = Covers.sameSong(clean, artist, durationSec, tidyTitle(t), a, d)
        try {
            when (src) {
                "spotify" -> SpotifyAccount.searchFull(clean, main).map {
                    Found("spotify", it.title, it.artist, it.album, it.albumArtist, it.year, "", it.trackNo, it.durationSec, it.cover, it.thumb, same(it.title, it.artist, it.durationSec))
                }
                "youtube" -> if (!Online.supported) emptyList() else Online.search("$main $clean".trim(), 8).map {
                    Found("youtube", it.title, it.artist, it.album, "", "", "", 0, it.durationSec, bigYouTube(it.cover), it.cover, same(it.title, it.artist, it.durationSec))
                }
                "itunes" -> {
                    val a = Covers.itunesJson("$main $clean".trim(), "song")
                    (0 until (a?.length() ?: 0)).mapNotNull { i ->
                        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
                        val d = o.optInt("trackTimeMillis") / 1000
                        Found("itunes", o.optString("trackName"), o.optString("artistName"), o.optString("collectionName"),
                            o.optString("collectionArtistName").ifEmpty { o.optString("artistName") }, o.optString("releaseDate").take(4),
                            o.optString("primaryGenreName"), o.optInt("trackNumber"), d,
                            Covers.itunesBig(o.optString("artworkUrl100")), o.optString("artworkUrl100"), same(o.optString("trackName"), o.optString("artistName"), d))
                    }
                }
                else -> Deezer.searchTracks(clean, main, durationSec).map {
                    Found("deezer", it.title, it.artist, it.album, "", "", "", it.trackNo, it.durationSec, it.cover, it.thumb, it.sure || same(it.title, it.artist, it.durationSec), it)
                }
            }.sortedBy { !it.sure }
        } catch (e: Exception) { emptyList() }
    }

    /** Everything about a song found (Deezer's album artist, year, genre and track number are read separately). */
    suspend fun complete(f: Found): Found {
        val t = f.dz ?: return f
        val full = try { Deezer.full(t) } catch (e: Exception) { return f }
        return f.copy(albumArtist = full.albumArtist, year = full.year, genre = full.genre, trackNo = if (full.trackNo > 0) full.trackNo else f.trackNo,
            cover = full.cover.ifEmpty { f.cover })
    }

    /** The same song on one source, with all its info; null when that source does not have it. */
    suspend fun find(src: String, title: String, artist: String, album: String, durationSec: Int): Found? {
        if (!available(src) || title.isBlank()) return null
        val all = search(src, title, artist, durationSec)
        var hits = all.filter { it.sure }
        // Not the same length (a video's intro or ending, another cut): the same title and artist is taken, within a
        // minute; with no artist known, the same title within a few seconds only.
        if (hits.isEmpty()) {
            val (t, a) = tidy(title, artist)
            hits = all.filter {
                Covers.sameSong(t, a, 0, tidyTitle(it.title), it.artist, 0) &&
                    (durationSec <= 0 || it.durationSec <= 0 || kotlin.math.abs(it.durationSec - durationSec) <= (if (a.isEmpty()) 4 else 60))
            }.sortedBy { if (durationSec > 0 && it.durationSec > 0) kotlin.math.abs(it.durationSec - durationSec) else 0 }
        }
        // Several versions of the same song: the one on the album the song says, else the first.
        val wanted = Library.fold(AlbumNames.short(album))
        val pick = hits.firstOrNull { wanted.isNotEmpty() && Library.fold(AlbumNames.short(it.album)) == wanted } ?: hits.firstOrNull() ?: return null
        return complete(pick)
    }

    /** All the sources at once (the song editor's "Find online"): the same song first, the chosen source first. */
    suspend fun all(title: String, artist: String, durationSec: Int, first: String): List<Found> = coroutineScope {
        val order = listOf(first) + ALL.filter { it != first }
        order.filter { available(it) }.map { s -> async { search(s, title, artist, durationSec).take(5) } }.awaitAll().flatten()
            .sortedWith(compareBy({ !it.sure }, { order.indexOf(it.source) }))
    }

    /**
     * A cover's picture, ready to go into a file: downloaded, square (a 16:9 video picture is cut in its middle) and
     * at most 1400 px. Null when it can't be read.
     */
    suspend fun image(url: String): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val raw = (if (url.contains("maxresdefault")) Deezer.bytes(url) ?: Deezer.bytes(url.replace("maxresdefault", "hqdefault")) else Deezer.bytes(url))
            ?.takeIf { it.size > 512 } ?: return@withContext null
        square(raw)
    }

    /** The picture as a square JPEG (its middle), at most 1400 px; as it is when already square and small enough. */
    fun square(raw: ByteArray): ByteArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val ratio = o.outWidth.toFloat() / o.outHeight
        if (ratio in .97f..1.03f && o.outWidth <= 1600) return raw
        var sample = 1
        while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= 1400) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        var side = minOf(bmp.width, bmp.height)
        var crop = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        // A video picture with black bands at the top and bottom (4:3 with a 16:9 picture inside): the bands go too.
        if (ratio in 1.2f..1.4f) {
            val inner = (bmp.width * 9 / 16).coerceAtMost(bmp.height)
            if (inner < side) { if (crop !== bmp) crop.recycle(); side = inner; crop = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side) }
        }
        val out = if (side > 1400) Bitmap.createScaledBitmap(crop, 1400, 1400, true) else crop
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        if (out !== crop) out.recycle()
        if (crop !== bmp) crop.recycle()
        bmp.recycle()
        return bytes
    }

    /** Playlists found online by name, for a playlist's cover: (source, name, owner, cover). */
    suspend fun playlists(name: String): List<List<String>> = coroutineScope {
        val dz = async { try { Deezer.searchPlaylists(name).map { listOf("deezer", it.first, it.second, it.third) } } catch (e: Exception) { emptyList() } }
        val sp = async { try { SpotifyAccount.searchPlaylists(name).map { listOf("spotify", it.first, it.second, it.third) } } catch (e: Exception) { emptyList() } }
        val yt = async { if (Online.supported) try { Online.searchPlaylists(name).map { listOf("youtube", it.first, it.second, it.third) } } catch (e: Exception) { emptyList() } else emptyList() }
        sp.await().take(8) + yt.await().take(8) + dz.await().take(8)
    }
}
