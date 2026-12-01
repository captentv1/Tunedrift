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
        return try { Deezer.bytes(u)?.takeIf { it.size > 512 } } catch (e: Exception) { null }
    }

    private val noAlbum = setOf("", "tunedrift", "unknown", "unknown album", "<unknown>", "youtube", "music", "single")

    private suspend fun coverUrl(title: String, artist: String, album: String, durationSec: Int): String {
        val clean = LyricsStore.cleanTitle(title)
        // 1. The same song (title, artist, length): its album's cover.
        val found = try { Deezer.searchTracks(clean, artist, durationSec) } catch (e: Exception) { emptyList() }
        found.firstOrNull { it.sure }?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        // 2. Its album, when the file says which.
        if (norm(album) !in noAlbum && artist.isNotBlank()) {
            val al = try { Deezer.searchAlbums(album, artist) } catch (e: Exception) { emptyList() }
            al.firstOrNull { norm(it.title) == norm(album) || norm(it.title).startsWith(norm(album)) || norm(album).startsWith(norm(it.title)) }
                ?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        // 3. Same title and artist, any length (a live or a remaster has the same cover more often than not).
        if (artist.isNotBlank()) found.firstOrNull { Deezer.same(it, clean, artist, 0) }?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        return ""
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
