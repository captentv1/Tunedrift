package com.musicflow.play.online

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.musicflow.play.Td
import com.musicflow.play.WorkService
import com.musicflow.play.data.Library
import com.musicflow.play.media.LyricsStore
import com.musicflow.play.media.TagEdit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** A song found online (YouTube Music), or a line of an imported playlist. */
data class OnlineSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Int = 0,
    val cover: String = "",
    val url: String = "",
    /** A file to copy as it is (from a computer's Tunedrift): its extension. */
    val ext: String = "",
)

data class DlItem(
    val key: Long,
    val song: OnlineSong,
    val state: String = "queued",
    val pct: Int = 0,
    val msg: String = "",
    val playlistId: Long? = null,
    val uri: String = "",
)

/**
 * Search and download, 100 % in Kotlin (NewPipe Extractor reads YouTube Music; no Python, no yt-dlp).
 * GitHub version only: Google Play does not allow downloading from YouTube, the Play version hides all of it.
 */
object Online {
    val supported: Boolean get() = !Td.isPlay

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true).build()
    }
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keys = AtomicLong(1)
    private val _queue = MutableStateFlow<List<DlItem>>(emptyList())
    val queue: StateFlow<List<DlItem>> get() = _queue
    @Volatile private var ready = false
    private var worker: kotlinx.coroutines.Job? = null

    private fun init() {
        if (ready) return
        synchronized(this) {
            if (ready) return
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    val b = okhttp3.Request.Builder().url(request.url()).header("User-Agent", UA)
                    request.headers().forEach { (k, vs) -> b.removeHeader(k); vs.forEach { v -> b.addHeader(k, v) } }
                    val data = request.dataToSend()
                    when (request.httpMethod()) {
                        "POST" -> b.post((data ?: ByteArray(0)).toRequestBody(null))
                        "HEAD" -> b.head()
                        else -> b.get()
                    }
                    http.newCall(b.build()).execute().use { r ->
                        return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
                    }
                }
            })
            ready = true
        }
    }

    // ---- Search ----

    /** Searches made in the last 15 minutes: typed again (or the same song looked for twice), answered at once. */
    private val searches = object : LinkedHashMap<String, Pair<List<OnlineSong>, Long>>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<List<OnlineSong>, Long>>) = size > 60
    }

    suspend fun search(q: String, limit: Int = 25): List<OnlineSong> = withContext(Dispatchers.IO) {
        val key = q.trim().lowercase()
        synchronized(searches) { searches[key] }?.let { (r, at) -> if (System.currentTimeMillis() - at < 15 * 60_000L && r.size >= minOf(limit, r.size)) return@withContext r.take(limit) }
        init()
        val yt = ServiceList.YouTube
        val ex = yt.getSearchExtractor(q, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
        ex.fetchPage()
        val all = ex.initialPage.items.filterIsInstance<StreamInfoItem>().map { it.toSong() }
        if (all.isNotEmpty()) synchronized(searches) { searches[key] = all to System.currentTimeMillis() }
        all.take(limit)
    }

    fun StreamInfoItem.toSong(): OnlineSong = OnlineSong(
        id = url, title = name, artist = (uploaderName ?: "").removeSuffix(" - Topic"),
        durationSec = duration.toInt().coerceAtLeast(0),
        cover = thumbnails.maxByOrNull { it.height }?.url.orEmpty(), url = url,
    )

    /** The best match online for a line of an imported playlist. */
    suspend fun find(title: String, artist: String, durationSec: Int): OnlineSong? {
        val res = try { search("$artist $title", 8) } catch (e: Exception) { return null }
        val t = Library.fold(LyricsStore.cleanTitle(title))
        return res.sortedBy { r ->
            var score = 0
            if (!Library.fold(r.title).contains(t.take(14))) score += 10
            if (artist.isNotBlank() && !Library.fold(r.artist).contains(Library.fold(Library.splitArtists(artist).firstOrNull() ?: artist))) score += 6
            if (durationSec > 0 && r.durationSec > 0) score += (kotlin.math.abs(r.durationSec - durationSec) / 4).coerceAtMost(8)
            score
        }.firstOrNull()
    }

    /**
     * The address of the sound of a song, to play it without downloading it. Asked again when YouTube refuses
     * once, then another upload of the same song is tried.
     */
    suspend fun stream(title: String, artist: String, durationSec: Int, url: String = ""): String {
        val key = "${artist.lowercase()}|${title.lowercase()}"
        streamCache[key]?.let { (u, at) -> if (System.currentTimeMillis() - at < 3 * 3600_000L) return u }
        // Already being looked for (a prefetch): wait for that one instead of asking YouTube twice.
        val job = synchronized(streamJobs) { streamJobs.getOrPut(key) { scope.async { resolve(title, artist, durationSec, url) } } }
        try {
            val u = job.await()
            streamCache[key] = u to System.currentTimeMillis()
            return u
        } finally { synchronized(streamJobs) { if (streamJobs[key] === job) streamJobs.remove(key) } }
    }

    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    /** The address of this song stopped working (expired, refused): the next [stream] asks YouTube again. */
    fun forgetStream(title: String, artist: String) { streamCache.remove("${artist.lowercase()}|${title.lowercase()}") }
    private val streamJobs = HashMap<String, kotlinx.coroutines.Deferred<String>>()

    /** Looks for the first songs of a list in the background, so a tap on them plays at once. */
    fun prefetch(songs: List<Triple<String, String, Int>>) {
        if (!supported) return
        for ((title, artist, sec) in songs.take(4)) scope.launch { try { stream(title, artist, sec) } catch (e: Exception) { } }
    }

    /** Same, for songs found by a search (their YouTube address is known: no search needed). */
    fun prefetchFound(songs: List<OnlineSong>) {
        if (!supported) return
        for (o in songs.take(3)) scope.launch { try { stream(o.title, o.artist, o.durationSec, o.url) } catch (e: Exception) { } }
    }

    private suspend fun resolve(title: String, artist: String, durationSec: Int, url: String): String = withContext(Dispatchers.IO) {
        init()
        val first = url.ifEmpty { find(title, artist, durationSec)?.url ?: throw Exception("“$title” was not found online.") }
        fun sound(u: String): String? {
            val info = StreamInfo.getInfo(ServiceList.YouTube, u)
            val streams = info.audioStreams.filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
            return (streams.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.averageBitrate } ?: streams.maxByOrNull { it.averageBitrate })?.content
        }
        // The song found is tried at once; other uploads of it are only looked for when YouTube refuses it (before,
        // a second search was always made first: a second or two lost at every tap).
        var last: Exception? = null
        try { sound(first)?.let { return@withContext it } } catch (e: Exception) { last = e }
        val others = try { search("$artist $title".trim(), 6).map { it.url }.filter { it.isNotEmpty() && it != first }.take(2) } catch (e: Exception) { emptyList() }
        for (u in others) {
            delay(500)
            try { sound(u)?.let { return@withContext it } } catch (e: Exception) { last = e }
        }
        throw Exception(friendly(last))
    }

    // ---- Downloads ----

    /** Same song, whatever the list it comes from: added twice, it is downloaded once. */
    private fun dlKey(s: OnlineSong) = Library.fold(s.artist) + "|" + Library.fold(LyricsStore.cleanTitle(s.title))

    fun download(songs: List<OnlineSong>, playlistId: Long? = null) {
        if (!supported || songs.isEmpty()) return
        synchronized(this) {
            val busy = _queue.value.filter { it.state == "queued" || it.state == "working" }.map { dlKey(it.song) }.toHashSet()
            val add = songs.filter { busy.add(dlKey(it)) }
            if (add.isEmpty()) return
            _queue.value = _queue.value + add.map { DlItem(keys.getAndIncrement(), it, playlistId = playlistId) }
        }
        startWorker()
    }

    fun control(action: String, key: Long? = null) {
        synchronized(this) {
            _queue.value = when (action) {
                "retry" -> _queue.value.map { if ((key == null || it.key == key) && it.state in setOf("error", "stopped")) it.copy(state = "queued", msg = "", pct = 0) else it }
                "stop" -> _queue.value.map { if ((key == null || it.key == key) && it.state == "queued") it.copy(state = "stopped", msg = "Stopped") else it }
                "clear" -> _queue.value.filter { it.state == "queued" || it.state == "working" }
                "remove" -> _queue.value.filter { it.key != key || it.state == "working" }
                else -> _queue.value
            }
        }
        if (action == "retry") startWorker()
    }

    private fun update(key: Long, change: (DlItem) -> DlItem) {
        synchronized(this) { _queue.value = _queue.value.map { if (it.key == key) change(it) else it } }
    }

    /** True while the worker runs; changed only under the lock, so a song added as it ends is never left waiting. */
    private var working = false

    private fun progressNote(ctx: Context) {
        val q = _queue.value
        val done = q.count { it.state !in setOf("queued", "working") }
        try { WorkService.update(ctx, "Downloading: $done / ${q.size}", if (q.isEmpty()) 0 else done * 100 / q.size) } catch (e: Exception) { }
    }

    private fun startWorker() {
        synchronized(this) { if (working) return; working = true }
        worker = scope.launch {
            val ctx = Td.app
            // At most "at once" songs download together; the others wait as "queued" (not all shown as starting).
            val gate = Semaphore(Td.prefs.dlParallel.value.coerceIn(1, 4))
            val running = mutableListOf<kotlinx.coroutines.Job>()
            try { WorkService.start(ctx, "Downloading…", 0) } catch (e: Exception) { }
            while (true) {
                gate.acquire()
                val next = synchronized(this@Online) {
                    val n = _queue.value.firstOrNull { it.state == "queued" }
                    if (n != null) _queue.value = _queue.value.map { if (it.key == n.key) it.copy(state = "working", msg = "Starting") else it }
                    else {
                        running.removeAll { !it.isActive }
                        if (running.isEmpty()) {
                            working = false
                            try { WorkService.stop(ctx) } catch (e: Exception) { }
                        }
                    }
                    n
                }
                if (next == null) {
                    gate.release()
                    if (running.isEmpty()) break
                    delay(400); continue
                }
                running.add(launch {
                    try { run(ctx, next) } finally { gate.release(); progressNote(ctx) }
                })
                progressNote(ctx)
            }
            Td.repo.scanNow()
        }
    }

    private suspend fun run(ctx: Context, item: DlItem) {
        val s = item.song
        try {
            init()
            // Already in the library? Then it is only linked.
            val lib = Td.repo.library.value
            val have = lib.songs.firstOrNull { Library.fold(it.title) == Library.fold(s.title) && Library.fold(it.artist).contains(Library.fold(Library.splitArtists(s.artist).firstOrNull() ?: s.artist)) }
            if (have != null) {
                item.playlistId?.let { Td.repo.addToPlaylist(it, listOf(have.uri)) }
                update(item.key) { it.copy(state = "done", pct = 100, msg = "Already on the phone", uri = have.uri) }
                return
            }
            if (s.id.startsWith("pc:")) {
                // A song of a computer's Tunedrift: the file itself, with its tags and cover, copied over Wi-Fi.
                val ext = s.ext.ifEmpty { "mp3" }.lowercase()
                val tmp = File(ctx.cacheDir, "dl-${item.key}.$ext")
                fetch(s.url, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
                val mime = when (ext) { "mp3" -> "audio/mpeg"; "m4a", "aac", "mp4" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"; "wav" -> "audio/wav"; else -> "audio/*" }
                val uri = save(ctx, tmp, safe("${s.artist} - ${s.title}".trim(' ', '-')) + ".$ext", mime)
                tmp.delete()
                item.playlistId?.let { Td.repo.addToPlaylist(it, listOf(uri)) }
                update(item.key) { it.copy(state = "done", pct = 100, msg = "", uri = uri) }
            Td.repo.scanNow()
                return
            }
            val url = s.url.ifEmpty { find(s.title, s.artist, s.durationSec)?.url ?: throw Exception("Not found online") }
            update(item.key) { it.copy(msg = "Reading") }
            // YouTube sometimes answers "The page needs to be reloaded" or refuses a first try: asked again, a bit later.
            var got: StreamInfo? = null
            var last: Exception? = null
            for (wait in listOf(0L, 1500L, 4000L)) {
                if (wait > 0) { update(item.key) { it.copy(msg = "Trying again") }; delay(wait) }
                try { got = StreamInfo.getInfo(ServiceList.YouTube, url); break } catch (e: Exception) { last = e }
            }
            // Still refused: another upload of the same song (an other video of it, a topic channel…).
            if (got == null) {
                val others = try { search("${s.artist} ${s.title}".trim(), 6).filter { it.url != url && it.url.isNotEmpty() && (s.durationSec <= 0 || it.durationSec <= 0 || kotlin.math.abs(it.durationSec - s.durationSec) <= 8) } } catch (e: Exception) { emptyList() }
                for (o in others.take(3)) {
                    update(item.key) { it.copy(msg = "Trying another version") }
                    try { got = StreamInfo.getInfo(ServiceList.YouTube, o.url); break } catch (e: Exception) { last = e }
                }
            }
            val info = got ?: throw Exception(friendly(last))
            val streams = info.audioStreams.filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
            val best = streams.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.averageBitrate }
                ?: streams.maxByOrNull { it.averageBitrate } ?: throw Exception("No audio for this song")
            val ext = best.format?.suffix ?: "m4a"
            val tmp = File(ctx.cacheDir, "dl-${item.key}.$ext")
            try {
                fetch(best.content, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
            } catch (e: Exception) {
                // The address of the sound expires or gets refused halfway: a fresh one is asked once, and the
                // download starts again.
                update(item.key) { it.copy(msg = "Trying again", pct = 0) }
                delay(1500)
                val again = StreamInfo.getInfo(ServiceList.YouTube, info.url).audioStreams
                    .filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP && it.format?.suffix == ext }
                    .maxByOrNull { it.averageBitrate } ?: throw e
                fetch(again.content, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
            }
            // YouTube's M4A is "fragmented" (for streaming): rewritten as a normal M4A, or it can sound strange in the
            // first minutes on some phones and the tags written below can break it.
            if (ext == "m4a") { update(item.key) { it.copy(msg = "Finishing") }; com.musicflow.play.media.Remux.fix(tmp, ctx.cacheDir) }
            // Song info, cover and lyrics, written into the file.
            val title = s.title.ifBlank { info.name }
            val artist = s.artist.ifBlank { info.uploaderName.removeSuffix(" - Topic") }
            val lyrics = if (Td.prefs.dlLyrics.value) try {
                LyricsStore.online(com.musicflow.play.data.Song(0, "", "", title, artist, s.album, "", "", 0, 0, (s.durationSec.takeIf { it > 0 } ?: info.duration.toInt()) * 1000L, "", "", 0, 0, false, 0, 0, 0))
                    .firstOrNull { it.synced || !Td.prefs.lyricsSyncedOnly.value }?.toLrc()
            } catch (e: Exception) { null } else null
            val coverUrl = s.cover.ifEmpty { info.thumbnails.maxByOrNull { it.height }?.url.orEmpty() }
            val cover = try { if (coverUrl.isNotEmpty()) http.newCall(okhttp3.Request.Builder().url(coverUrl).build()).execute().use { it.body?.bytes() } else null } catch (e: Exception) { null }
            try {
                val af = AudioFileIO.read(tmp)
                val tag = af.tagOrCreateAndSetDefault
                tag.setField(FieldKey.TITLE, title)
                tag.setField(FieldKey.ARTIST, artist)
                if (s.album.isNotBlank()) tag.setField(FieldKey.ALBUM, s.album)
                if (lyrics != null) tag.setField(FieldKey.LYRICS, lyrics)
                if (cover != null) {
                    val art = ArtworkFactory.getNew(); art.binaryData = cover; art.mimeType = "image/jpeg"; art.pictureType = 3
                    tag.setField(art)
                }
                af.commit()
            } catch (e: Throwable) { }
            val name = safe("$artist - $title") + ".$ext"
            val uri = save(ctx, tmp, name, if (ext == "m4a") "audio/mp4" else "audio/webm")
            tmp.delete()
            if (lyrics != null) try { File(Environment.getExternalStorageDirectory(), Td.prefs.dlFolder.value + "/" + name.substringBeforeLast('.') + ".lrc").writeText(lyrics) } catch (e: Exception) { }
            item.playlistId?.let { Td.repo.addToPlaylist(it, listOf(uri)) }
            update(item.key) { it.copy(state = "done", pct = 100, msg = "", uri = uri) }
            Td.repo.scanNow()
        } catch (e: Throwable) {
            update(item.key) { it.copy(state = "error", msg = e.message?.take(120) ?: "Failed") }
        }
    }

    /** A message a person understands, instead of the extractor's. */
    private fun friendly(e: Exception?): String {
        val m = e?.message.orEmpty()
        return when {
            m.contains("reloaded", true) -> "YouTube refused this song for now. Try again in a few minutes."
            m.contains("age", true) && m.contains("restrict", true) -> "This song is age-restricted on YouTube."
            m.contains("unavailable", true) || m.contains("not available", true) -> "This song is not available on YouTube in your country."
            m.isBlank() -> "Could not read this song on YouTube."
            else -> m.take(120)
        }
    }

    private fun safe(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), " ").replace(Regex("\\s+"), " ").trim().take(150)

    private class RangeIgnored : Exception("range")

    /** Downloads in parts (YouTube slows down one long request). */
    private fun fetch(url: String, out: File, progress: (Int) -> Unit) {
        try { fetchParts(url, out, progress) } catch (e: RangeIgnored) {
            out.outputStream().use { o ->
                http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                    if (!r.isSuccessful) throw Exception("Download refused (${r.code})")
                    r.body!!.byteStream().copyTo(o)
                }
            }
        }
    }

    private fun fetchParts(url: String, out: File, progress: (Int) -> Unit) {
        val head = http.newCall(okhttp3.Request.Builder().url(url).header("Range", "bytes=0-0").header("User-Agent", UA).build()).execute()
        val total = head.use { r -> r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: r.body?.contentLength() ?: -1L }
        out.outputStream().use { o ->
            if (total <= 0) {
                http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                    if (!r.isSuccessful) throw Exception("Download refused (${r.code})")
                    r.body!!.byteStream().copyTo(o)
                }
                return
            }
            var pos = 0L
            val chunk = 1_000_000L * 4
            var last = -1
            while (pos < total) {
                val end = minOf(total - 1, pos + chunk - 1)
                // A part that fails (a short network cut, a busy server) is asked again twice before giving up.
                var bytes: ByteArray? = null
                for (attempt in 0..2) {
                    try {
                        http.newCall(okhttp3.Request.Builder().url(url).header("Range", "bytes=$pos-$end").header("User-Agent", UA).build()).execute().use { r ->
                            if (!r.isSuccessful) throw Exception("Download refused (${r.code})")
                            // A server that ignores the range sends the whole file again: written as it is, the song
                            // would be a mix of pieces. Then it is downloaded in one go instead.
                            if (r.code != 206) throw RangeIgnored()
                            bytes = r.body!!.bytes()
                        }
                        break
                    } catch (e: RangeIgnored) { throw e } catch (e: Exception) {
                        if (attempt == 2) throw e
                        Thread.sleep(1000L * (attempt + 1))
                    }
                }
                val b = bytes ?: throw Exception("Download cut")
                if (b.isEmpty()) throw Exception("Download cut")
                o.write(b)
                pos += b.size
                val pct = (pos * 100 / total).toInt()
                if (pct != last) { last = pct; progress(pct) }
            }
        }
    }

    /** Into the music folder of the phone (Music/Tunedrift by default), seen at once by every music app. */
    private fun save(ctx: Context, file: File, name: String, mime: String): String {
        val folder = Td.prefs.dlFolder.value.trim('/').ifEmpty { "Music/Tunedrift" }
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "$folder/")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv) ?: throw Exception("Could not save the song")
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            val id = uri.lastPathSegment ?: ""
            return "content://media/external/audio/media/$id"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStorageDirectory(), folder).apply { mkdirs() }
            val f = File(dir, name)
            file.copyTo(f, overwrite = true)
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
            return f.absolutePath
        }
    }
}
