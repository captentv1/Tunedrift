package com.musicflow.play.media

import android.content.Context
import android.graphics.Bitmap
import com.musicflow.play.data.Library
import com.musicflow.play.online.Deezer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Covers found online for the songs that have none (no picture in the file, no cover.jpg next to it, a stream
 * without one): looked for on Deezer by title and artist, then by album, and kept on the phone
 * (files/covers), so each song is looked for once. The same song streamed then downloaded shares its cover.
 */
object Covers {
    /** A song looked for without success is looked for again after this time (the network may have been off). */
    private const val RETRY_MS = 2L * 24 * 3600 * 1000
    private const val SIDE = 640

    private val gate = Semaphore(3)
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun dir(ctx: Context) = File(ctx.filesDir, "covers").apply { mkdirs() }

    private fun norm(s: String) = Library.fold(LyricsStore.cleanTitle(s)).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    /** The name of a song's cover on the phone: the same for the same title and artist, whatever the file. */
    fun key(title: String, artist: String): String {
        val raw = norm(artist.substringBefore(',').substringBefore(" feat").substringBefore(" & ")) + "|" + norm(title)
        val md = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return md.joinToString("") { "%02x".format(it) }.take(24)
    }

    /** The cover already found for this song, without asking the internet. */
    fun stored(ctx: Context, title: String, artist: String): File? {
        if (title.isBlank()) return null
        val f = File(dir(ctx), key(title, artist) + ".jpg")
        return f.takeIf { it.length() > 0 }
    }

    /**
     * The cover of a song from the internet (or from the phone when found before), as a picture of [size] pixels.
     * Null when no cover was found or the phone is offline.
     */
    suspend fun find(ctx: Context, title: String, artist: String, album: String = "", durationSec: Int = 0, size: Int = SIDE): Bitmap? {
        if (title.isBlank()) return null
        val k = key(title, artist)
        val d = dir(ctx)
        val jpg = File(d, "$k.jpg")
        val none = File(d, "$k.none")
        val lock = locks.getOrPut(k) { Mutex() }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                if (jpg.length() > 0) return@withContext readFile(jpg, size)
                if (none.exists() && System.currentTimeMillis() - none.lastModified() < RETRY_MS) return@withContext null
                val bytes = gate.withPermit { lookUp(title, artist, album, durationSec) }
                if (bytes == null) {
                    // A source was only resting (asked too often): looked for again next time, not in 2 days.
                    if (CoverSources.anyResting()) return@withContext null
                    try { none.writeText("") ; none.setLastModified(System.currentTimeMillis()) } catch (e: Exception) { }
                    return@withContext null
                }
                none.delete()
                try {
                    val tmp = File(d, "$k.tmp")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(jpg)
                } catch (e: Exception) { }
                Artwork.decodeBytes(bytes, size)
            }
        }
    }

    /** The address of the best cover found online for a song (for the tags of a download). */
    suspend fun url(title: String, artist: String, album: String = "", durationSec: Int = 0): String =
        withContext(Dispatchers.IO) { try { coverUrl(title, artist, album, durationSec) } catch (e: Exception) { "" } }

    private fun readFile(f: File, size: Int): Bitmap? = try { Artwork.decodeBytes(f.readBytes(), size) } catch (e: Exception) { null }

    private suspend fun lookUp(title: String, artist: String, album: String, durationSec: Int): ByteArray? {
        val u = try { coverUrl(title, artist, album, durationSec) } catch (e: Exception) { "" }
        if (u.isEmpty()) return null
        return try { CoverSources.image(u) } catch (e: Exception) { null }
    }

    private val noAlbum = setOf("", "tunedrift", "unknown", "unknown album", "<unknown>", "youtube", "music", "single")

    /** Same song? Title and artist alike, length within 4 s when both are known. */
    fun sameSong(title: String, artist: String, durationSec: Int, t2: String, a2: String, d2: Int): Boolean {
        val a = norm(CoverSources.tidyTitle(title)); val b = norm(CoverSources.tidyTitle(t2))
        val titleOk = a.isNotEmpty() && (a == b || (b.startsWith(a) && a.length >= b.length * .6) || (a.startsWith(b) && b.length >= a.length * .6))
        val x = norm(CoverSources.tidyArtist(artist)); val y = norm(CoverSources.tidyArtist(a2))
        val artistOk = x.isEmpty() || y.isEmpty() || x.contains(y) || y.contains(x)
        val lenOk = durationSec <= 0 || d2 <= 0 || kotlin.math.abs(d2 - durationSec) <= 4
        return titleOk && artistOk && lenOk
    }

    private fun sameAlbum(want: String, got: String): Boolean {
        val a = norm(want); val b = norm(got)
        val sa = norm(com.musicflow.play.media.AlbumNames.short(want)); val sb = norm(com.musicflow.play.media.AlbumNames.short(got))
        return a.isNotEmpty() && (a == b || sa == sb || b.startsWith(a) || a.startsWith(b) || sb.startsWith(sa) || sa.startsWith(sb))
    }

    /** The sources of covers, in the order chosen in the settings (the biggest first by default). */
    private fun sources(): List<String> = when (com.musicflow.play.Td.prefs.coverSource.value) {
        "itunes" -> listOf("itunes", "deezer", "spotify")
        "deezer" -> listOf("deezer", "itunes", "spotify")
        "spotify" -> listOf("spotify", "itunes", "deezer")
        "youtube" -> listOf("youtube", "itunes", "deezer", "spotify")
        else -> listOf("itunes", "deezer", "spotify")
    }

    /** iTunes's search (about 20 questions a minute: when it says "too many", it rests a minute). */
    fun itunesJson(q: String, entity: String): org.json.JSONArray? = if (CoverSources.resting("itunes")) null else try {
        com.musicflow.play.online.Online.http.newCall(okhttp3.Request.Builder()
            .url("https://itunes.apple.com/search?media=music&entity=$entity&limit=15&term=" + java.net.URLEncoder.encode(q, "UTF-8"))
            .header("User-Agent", "Tunedrift").build()).execute().use { r ->
            if (r.code == 403 || r.code == 429) CoverSources.rest("itunes", 60_000)
            if (r.isSuccessful) org.json.JSONObject(r.body!!.string()).optJSONArray("results") else null
        }
    } catch (e: Exception) { null }

    /** iTunes's covers exist up to 3000 px: asked at 1400 × 1400 (sharp on any screen, about 300 KB). */
    fun itunesBig(u: String) = u.replace(Regex("""/\d+x\d+bb\."""), "/1400x1400bb.")

    /** The cover of a song on iTunes (HD), the same song only. */
    private suspend fun itunesTrack(title: String, artist: String, durationSec: Int): String = withContext(Dispatchers.IO) {
        val a = itunesJson("$artist $title".trim(), "song") ?: return@withContext ""
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (sameSong(title, artist, durationSec, o.optString("trackName"), o.optString("artistName"), o.optInt("trackTimeMillis") / 1000))
                return@withContext itunesBig(o.optString("artworkUrl100"))
        }
        ""
    }

    private suspend fun itunesAlbum(album: String, artist: String): String = withContext(Dispatchers.IO) {
        val a = itunesJson("$artist ${AlbumNames.short(album)}".trim(), "album") ?: return@withContext ""
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val ar = norm(o.optString("artistName")); val want = norm(artist)
            if (sameAlbum(album, o.optString("collectionName")) && (want.isEmpty() || ar.contains(want) || want.contains(ar)))
                return@withContext itunesBig(o.optString("artworkUrl100"))
        }
        ""
    }

    private suspend fun spotifyTrack(title: String, artist: String, durationSec: Int): String {
        val t = com.musicflow.play.online.SpotifyAccount.searchTrack(title, artist) ?: return ""
        return if (sameSong(title, artist, durationSec, t.title, t.artist, t.durationSec)) t.cover else ""
    }

    private suspend fun coverUrl(title: String, artistRaw: String, album: String, durationSec: Int): String {
        // "Artist - Title (Official Video)" from a video: looked for as "Title" by "Artist".
        val (clean, artist) = CoverSources.tidy(title, artistRaw)
        var dz: List<Deezer.Track>? = null
        suspend fun deezer(): List<Deezer.Track> = dz ?: (try { Deezer.searchTracks(clean, artist, durationSec) } catch (e: Exception) { emptyList() }).also { dz = it }
        // 1. The same song (title, artist, length), from the sources in the order chosen.
        for (src in sources()) {
            val u = try {
                when (src) {
                    "itunes" -> itunesTrack(clean, artist, durationSec)
                    "spotify" -> spotifyTrack(clean, artist, durationSec)
                    "youtube" -> CoverSources.find("youtube", clean, artist, album, durationSec)?.cover.orEmpty()
                    else -> deezer().firstOrNull { it.sure }?.cover.orEmpty()
                }
            } catch (e: Exception) { "" }
            if (u.isNotEmpty()) return u
        }
        // 2. Its album, when the file says which.
        if (norm(album) !in noAlbum && artist.isNotBlank()) albumUrl(album, artist).takeIf { it.isNotEmpty() }?.let { return it }
        // 3. Same title and artist, any length (a live or a remaster has the same cover more often than not).
        if (artist.isNotBlank()) deezer().firstOrNull { Deezer.same(it, clean, artist, 0) }?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    /** The original cover of an album (HD when iTunes has it, else Deezer), "" when not found. */
    suspend fun albumUrl(album: String, artist: String): String {
        if (norm(album) in noAlbum) return ""
        val order = sources().filter { it != "spotify" && it != "youtube" }
        for (src in order) {
            val u = try {
                if (src == "itunes") itunesAlbum(album, artist)
                else Deezer.searchAlbums(AlbumNames.short(album), artist).firstOrNull { sameAlbum(album, it.title) }?.cover.orEmpty()
            } catch (e: Exception) { "" }
            if (u.isNotEmpty()) return u
        }
        return ""
    }

    /** The album's original cover as a picture file, kept on the phone (one search per album). */
    suspend fun albumBytes(ctx: Context, album: String, artist: String): ByteArray? = withContext(Dispatchers.IO) {
        if (norm(album) in noAlbum) return@withContext null
        val raw = "album|" + norm(artist) + "|" + norm(AlbumNames.short(album))
        val k = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        val f = File(dir(ctx), "al-$k.jpg")
        if (f.length() > 0) return@withContext try { f.readBytes() } catch (e: Exception) { null }
        val u = albumUrl(album, artist)
        if (u.isEmpty()) return@withContext null
        val b = Deezer.bytes(u)?.takeIf { it.size > 512 } ?: return@withContext null
        try { f.writeBytes(b) } catch (e: Exception) { }
        b
    }

    /**
     * The cover's picture file (JPEG bytes) of a song, found online if needed: to write into a downloaded or imported
     * file. Shared by the downloads and the imports.
     */
    suspend fun bytes(ctx: Context, title: String, artist: String, album: String = "", durationSec: Int = 0): ByteArray? {
        find(ctx, title, artist, album, durationSec, 64) ?: return null
        return withContext(Dispatchers.IO) { stored(ctx, title, artist)?.let { try { it.readBytes() } catch (e: Exception) { null } } }
    }

    /** The covers of the whole library being looked for (Settings → Library). */
    data class Pass(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val found: Int = 0, val missing: Int = 0)
    val pass = kotlinx.coroutines.flow.MutableStateFlow(Pass())
    private var job: kotlinx.coroutines.Job? = null
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /**
     * Every song of the library without a cover (none in the file, none next to it) gets one from the internet, in the
     * background, a few at a time. The covers are kept on the phone and shown everywhere at once.
     */
    fun fixLibrary(ctx: Context, songs: List<com.musicflow.play.data.Song>) {
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        job = bg.launch {
            pass.value = Pass(true, 0, songs.size)
            var found = 0; var missing = 0
            songs.forEachIndexed { i, s ->
                val has = Artwork.hasOwnCover(app, s.uri, s.path) || stored(app, s.title, s.artist) != null
                if (!has) {
                    // A song looked for recently without success is looked for again now (the user asked).
                    File(dir(app), key(s.title, s.artist) + ".none").delete()
                    if (find(app, s.title, s.artist, s.album, (s.durationMs / 1000).toInt(), 64) != null) { found++; Artwork.forget(s.uri) } else missing++
                }
                pass.value = Pass(true, i + 1, songs.size, found, missing)
            }
            pass.value = pass.value.copy(running = false)
        }
    }

    fun stopFixing() { job?.cancel(); pass.value = pass.value.copy(running = false) }

    /** Covers found online: how many and how much room they take (for the settings). */
    fun usage(ctx: Context): Pair<Int, Long> {
        val fs = dir(ctx).listFiles { f -> f.name.endsWith(".jpg") } ?: return 0 to 0L
        return fs.size to fs.sumOf { it.length() }
    }

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }
}
