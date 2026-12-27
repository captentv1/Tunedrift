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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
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
import org.schabi.newpipe.extractor.MediaFormat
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
    /** The tdstream address this song has in a playlist (see RemoteTrack): the file takes its place once downloaded. */
    val ref: String = "",
    /** What it is, shown on the row: Song, Music video, Podcast, Episode, Live, Remix (empty: a song). */
    val kind: String = "",
)

data class DlItem(
    val key: Long,
    val song: OnlineSong,
    val state: String = "queued",
    val pct: Int = 0,
    val msg: String = "",
    val playlistId: Long? = null,
    val uri: String = "",
    /** Its place in the imported playlist (0 = first), -1 when not from a playlist. */
    val position: Int = -1,
)

/**
 * Search and download, 100 % in Kotlin (NewPipe Extractor reads YouTube Music; no Python, no yt-dlp).
 * GitHub version only: Google Play does not allow downloading from YouTube, the Play version hides all of it.
 */
object Online {
    val supported: Boolean get() = !Td.isPlay

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true)
            // Offline mode: nothing leaves for the internet (the computer of the Wi-Fi still answers).
            .addInterceptor { chain -> guard(chain.request().url.host); chain.proceed(chain.request()) }
            .build()
    }

    /**
     * For small things (covers, lyrics): shorter waits, and the same connections as the rest of the app, kept open
     * (each cover or lyric opened a new connection before, a few hundred milliseconds each).
     */
    val quick: OkHttpClient by lazy { http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build() }

    /** Throws when the strict offline mode is on and [host] is on the internet (not the Wi-Fi at home). */
    fun guard(host: String = "") {
        if (!Td.prefs.offline.value) return
        val local = host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("127.") || host == "localhost" ||
            PRIVATE_172.containsMatchIn(host) || host.endsWith(".local")
        if (!local) throw java.io.IOException("Offline mode is on (Settings → Playback).")
    }
    private val PRIVATE_172 = Regex("""^172\.(1[6-9]|2\d|3[01])\.""")
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keys = AtomicLong(1)
    private val _queue = MutableStateFlow<List<DlItem>>(emptyList())
    val queue: StateFlow<List<DlItem>> get() = _queue
    @Volatile private var ready = false
    private var worker: kotlinx.coroutines.Job? = null

    /** NewPipe set up (before reading YouTube elsewhere, as the importer does). */
    fun ready() = init()

    private fun init() {
        if (ready) return
        synchronized(this) {
            if (ready) return
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    // The code of YouTube's player (2.5 MB, a new one every few days): read once, then kept.
                    if (request.httpMethod() == "GET" && PLAYER_CODE.containsMatchIn(request.url())) return playerCode(request.url())
                    return ask(request)
                }

                private fun ask(request: Request): Response {
                    val b = okhttp3.Request.Builder().url(request.url()).header("User-Agent", UA)
                    request.headers().forEach { (k, vs) -> b.removeHeader(k); vs.forEach { v -> b.addHeader(k, v) } }
                    val data = request.dataToSend()
                    when (request.httpMethod()) {
                        "POST" -> b.post((data ?: ByteArray(0)).toRequestBody(null))
                        "HEAD" -> b.head()
                        else -> b.get()
                    }
                    pagesHttp.newCall(b.build()).execute().use { r ->
                        return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
                    }
                }

                /** One at a time: a second song that needs it waits for the first one's, instead of downloading it too. */
                private fun playerCode(url: String): Response = synchronized(PLAYER_CODE) {
                    val dir = File(Td.app.cacheDir, "yt-player").apply { mkdirs() }
                    val f = File(dir, url.substringAfter("/s/player/").replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    if (f.length() > 100_000) return@synchronized Response(200, "OK", emptyMap(), f.readText(), url)
                    val r = ask(Request.newBuilder().get(url).build())
                    val code = r.responseBody()
                    if (r.responseCode() == 200 && code.length > 100_000) try {
                        // Written apart then renamed: never a cut file. The two last ones stay.
                        val tmp = File(dir, f.name + ".part")
                        tmp.writeText(code)
                        tmp.renameTo(f)
                        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
                    } catch (e: Exception) { }
                    r
                }
            })
            ready = true
        }
    }

    private val PLAYER_CODE = Regex("""youtube\.com/s/player/[^?]+\.js$""")

    /** For YouTube's pages: a request without an answer is given up after 12 seconds, not 30. */
    private val pagesHttp: OkHttpClient by lazy { http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build() }

    // ---- Search ----

    /** Searches made in the last 15 minutes: typed again (or the same song looked for twice), answered at once. */
    private val searches = object : LinkedHashMap<String, Pair<List<OnlineSong>, Long>>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<List<OnlineSong>, Long>>) = size > 60
    }

    /** [kind]: "songs" (YouTube Music songs), "videos" (music videos) or "podcasts". */
    suspend fun search(q: String, limit: Int = 25, kind: String = "songs"): List<OnlineSong> = withContext(Dispatchers.IO) {
        val key = kind + ":" + q.trim().lowercase()
        synchronized(searches) { searches[key] }?.let { (r, at) -> if (System.currentTimeMillis() - at < 15 * 60_000L && r.size >= minOf(limit, r.size)) return@withContext r.take(limit) }
        init()
        val yt = ServiceList.YouTube
        val filter = when (kind) { "videos" -> YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS; "podcasts" -> YoutubeSearchQueryHandlerFactory.VIDEOS; else -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS }
        val ex = yt.getSearchExtractor(if (kind == "podcasts" && !q.contains("podcast", true)) "$q podcast" else q, listOf(filter), "")
        ex.fetchPage()
        val all = ex.initialPage.items.filterIsInstance<StreamInfoItem>().map { it.toSong().copy(kind = label(it, kind)) }
        if (all.isNotEmpty()) synchronized(searches) { searches[key] = all to System.currentTimeMillis() }
        all.take(limit)
    }

    /** What a result is, from how it was searched and its title. */
    private fun label(item: StreamInfoItem, kind: String): String {
        val words = versionWords(item.name)
        return when {
            item.streamType == org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM || "live" in words -> "Live"
            "remix" in words -> "Remix"
            kind == "podcasts" -> if (Regex("""(?i)\b(episode|ep\.?\s*\d+|#\d+)""").containsMatchIn(item.name)) "Episode" else "Podcast"
            kind == "videos" -> "Music video"
            else -> "Song"
        }
    }

    /** The music video of a song (its YouTube page), for the Video button of the player. */
    suspend fun findVideo(title: String, artist: String): String? = withContext(Dispatchers.IO) {
        search("$artist $title".trim(), 5, "videos").firstOrNull()?.url
    }

    /**
     * The picture and the sound together (one file, up to 720p), for watching or downloading a video. [light]: at most
     * 480p (on mobile data or with the battery saver: less data and less work for the phone, on a phone screen).
     */
    suspend fun videoStream(page: String, light: Boolean = false): String = withContext(Dispatchers.IO) {
        init()
        val info = StreamInfo.getInfo(ServiceList.YouTube, page)
        val v = info.videoStreams.filter { it.isUrl && !it.isVideoOnly && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
        val top = if (light) 480 else 720
        (v.filter { it.height in 1..top && it.format?.suffix == "mp4" }.maxByOrNull { it.height }
            ?: v.filter { it.height in 1..720 && it.format?.suffix == "mp4" }.maxByOrNull { it.height } ?: v.maxByOrNull { it.height })?.content
            ?: throw Exception("No video for this one.")
    }

    /** A video to watch: the picture, and its sound apart when YouTube gives them apart (null: the sound is in it). */
    class VideoParts(val video: String, val audio: String?, val userAgent: String)

    /**
     * The video to watch. YouTube now gives the picture and the sound together only in small sizes, and often not
     * at all: then the picture alone (up to 720p, 480p when [light]) is played with its sound next to it. The one
     * file with both is used only when nothing else is there.
     */
    suspend fun videoParts(page: String, light: Boolean = false): VideoParts = withContext(Dispatchers.IO) {
        init()
        val info = StreamInfo.getInfo(ServiceList.YouTube, page)
        val progressive = org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP
        val top = if (light) 480 else 720
        val pictures = info.videoOnlyStreams.filter { it.isUrl && it.deliveryMethod == progressive && it.height in 1..top }
        val picture = pictures.filter { it.format?.suffix == "mp4" }.maxByOrNull { it.height } ?: pictures.maxByOrNull { it.height }
        val sounds = info.audioStreams.filter { it.isUrl && it.deliveryMethod == progressive }
        val sound = sounds.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.averageBitrate } ?: sounds.maxByOrNull { it.averageBitrate }
        if (picture != null && sound != null) return@withContext VideoParts(picture.content, sound.content, UA)
        val both = info.videoStreams.filter { it.isUrl && !it.isVideoOnly && it.deliveryMethod == progressive }
        val one = both.filter { it.height in 1..720 && it.format?.suffix == "mp4" }.maxByOrNull { it.height } ?: both.maxByOrNull { it.height }
        if (one != null) return@withContext VideoParts(one.content, null, UA)
        // Only the picture: shown without sound rather than nothing.
        if (picture != null) return@withContext VideoParts(picture.content, null, UA)
        throw Exception("No video for this one.")
    }

    /** Downloads the video itself (Movies/Tunedrift), with the phone's download manager. */
    suspend fun downloadVideo(ctx: Context, o: OnlineSong) {
        val url = videoStream(o.url)
        val name = (o.artist.let { if (it.isBlank()) "" else "$it - " } + o.title).replace(Regex("""[\\/:*?"<>|]"""), " ").take(120) + ".mp4"
        val req = android.app.DownloadManager.Request(android.net.Uri.parse(url)).setTitle(o.title).setDescription("Tunedrift · video")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_MOVIES, "Tunedrift/$name")
        (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(req)
    }

    /** Playlists on YouTube by name, for a playlist's cover: (name, channel, picture). */
    suspend fun searchPlaylists(q: String): List<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        init()
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(YoutubeSearchQueryHandlerFactory.PLAYLISTS), "")
        ex.fetchPage()
        ex.initialPage.items.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>().mapNotNull { p ->
            val img = p.thumbnails.maxByOrNull { it.height }?.url.orEmpty()
            if (img.isEmpty()) null else Triple(p.name, p.uploaderName.orEmpty(), img)
        }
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
        val asked = versionWords(title)
        return res.sortedBy { r ->
            var score = 0
            if (!Library.fold(r.title).contains(t.take(14))) score += 10
            // A live, cover, remix, karaoke, sped up… that was not asked for comes last.
            if (Td.prefs.dlAvoidVersions.value) score += 12 * (versionWords(r.title) - asked).size
            if (artist.isNotBlank() && !Library.fold(r.artist).contains(Library.fold(Library.mainArtistOf(artist)))) score += 6
            if (durationSec > 0 && r.durationSec > 0) score += (kotlin.math.abs(r.durationSec - durationSec) / 4).coerceAtMost(8)
            score
        }.firstOrNull()
    }

    /** The address of the sound of a song, to play it without downloading it (see [sound]). */
    suspend fun stream(title: String, artist: String, durationSec: Int, url: String = ""): String = sound(title, artist, durationSec, url).url

    /**
     * The sound of a song on the internet. Known already (see [Sounds]): answered at once. Else YouTube is asked, and
     * another upload of the same song is tried when it refuses the first one.
     */
    suspend fun sound(title: String, artist: String, durationSec: Int, url: String = ""): Sounds.Sound {
        val key = streamKey(title, artist, url)
        withContext(Dispatchers.IO) { Sounds.get(key) }?.let { return it }
        // It just failed: the player asks several times in a row, YouTube is not asked again each time.
        failed[key]?.let { (why, at) -> if (System.currentTimeMillis() - at < 10_000L) throw Exception(why) else failed.remove(key) }
        // Already being looked for (a prefetch): wait for that one instead of asking YouTube twice.
        val job = synchronized(streamJobs) {
            streamJobs.getOrPut(key) {
                scope.async {
                    try { resolve(key, title, artist, durationSec, url).also { Sounds.put(key, it) } }
                    catch (e: Exception) {
                        // Without internet nothing is wrong with the song: it is tried again at once.
                        if (e !is kotlinx.coroutines.CancellationException && hasInternet()) failed[key] = (e.message ?: "Could not read this song on YouTube.") to System.currentTimeMillis()
                        throw e
                    } finally { synchronized(streamJobs) { streamJobs.remove(key) } }
                }
            }
        }
        return job.await()
    }

    /** With the YouTube page when it is known: a music video and a song of the same name are two different sounds. */
    private fun streamKey(title: String, artist: String, url: String) = "${artist.lowercase()}|${title.lowercase()}".replace('\n', ' ') +
        (if (url.isEmpty()) "" else "|" + url.substringAfter("v=").substringBefore('&'))
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    /** The address of this song stopped working (expired, refused): the next [sound] asks YouTube again. */
    fun forgetStream(title: String, artist: String, url: String = "") = Sounds.forget(streamKey(title, artist, url))
    private val streamJobs = HashMap<String, kotlinx.coroutines.Deferred<Sounds.Sound>>()

    /** Two songs at a time are made ready, no more: the song tapped is never slowed down by them. */
    private val ahead = Semaphore(2)

    /** A song made ready before its turn: its address, and its first seconds on Wi-Fi. */
    suspend fun ready(title: String, artist: String, durationSec: Int, url: String = "") {
        if (!supported) return
        try { ahead.withPermit { val s = sound(title, artist, durationSec, url); withContext(Dispatchers.IO) { Sounds.head(s) } } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
    }

    /** Looks for the first songs of a list in the background, so a tap on them plays at once. */
    fun prefetch(songs: List<Triple<String, String, Int>>) {
        for ((title, artist, sec) in songs.take(4)) scope.launch { ready(title, artist, sec) }
    }

    /** Same, for songs found by a search (their YouTube address is known: no search needed). */
    fun prefetchFound(songs: List<OnlineSong>) {
        for (o in songs.take(3)) scope.launch { ready(o.title, o.artist, o.durationSec, o.url) }
    }

    @Volatile private var warmed = false

    /**
     * What every first song of the day waits for: the code of YouTube's own player is read once, in the background,
     * a moment after the app opens. Only for the people who play songs from the internet.
     */
    fun warm() {
        if (!supported || warmed || Td.prefs.offline.value) return
        warmed = true
        scope.launch {
            try {
                if (!Sounds.used()) return@launch
                init()
                org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.getSignatureTimestamp(WARM_ID)
                org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                    .getUrlWithThrottlingParameterDeobfuscated(WARM_ID, "https://r1.googlevideo.com/videoplayback?n=Xk3vQw8ZtR1bYp0sL")
            } catch (e: Throwable) { warmed = false }
        }
    }
    private const val WARM_ID = "dQw4w9WgXcQ"

    private suspend fun resolve(key: String, title: String, artist: String, durationSec: Int, url: String): Sounds.Sound = withContext(Dispatchers.IO) {
        init()
        // Its page was found another day: no search.
        val known = if (url.isEmpty()) Sounds.page(key) else null
        val first = url.ifEmpty { known ?: find(title, artist, durationSec)?.url ?: throw Exception("“$title” was not found online.") }
        fun sound(u: String): Sounds.Sound? {
            // Only the sounds are read (not the list of videos, the similar songs…: work for nothing here).
            val page = ServiceList.YouTube.getStreamExtractor(u)
            page.fetchPage()
            val streams = page.audioStreams.filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
            return (streams.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.averageBitrate } ?: streams.maxByOrNull { it.averageBitrate })?.let { Sounds.Sound(u, it.content) }
        }
        // The song found is tried at once; other uploads of it are only looked for when YouTube refuses it (before,
        // a second search was always made first: a second or two lost at every tap).
        var last: Exception? = null
        try { sound(first)?.let { return@withContext it } } catch (e: Exception) { last = e }
        // The page kept no longer works: it is not kept any more.
        if (known != null) Sounds.forget(key, page = true)
        val others = try { search("$artist $title".trim(), 6).map { it.url }.filter { it.isNotEmpty() && it != first }.take(2) } catch (e: Exception) { emptyList() }
        for (u in others) {
            delay(500)
            try { sound(u)?.let { return@withContext it } } catch (e: Exception) { last = e }
        }
        throw Exception(friendly(last))
    }

    // ---- Downloads ----

    /** Words that make a different version of a song. */
    private val VERSION_WORDS = listOf("live", "cover", "remix", "karaoke", "instrumental", "sped up", "speed up", "slowed",
        "nightcore", "8d", "reverb", "acoustic", "acapella", "a cappella", "mashup", "bass boosted", "extended", "demo", "piano version")

    fun versionWords(title: String): Set<String> {
        val t = " " + Library.fold(title).replace(Regex("""[^\p{L}\p{N}]+"""), " ") + " "
        return VERSION_WORDS.filter { t.contains(" $it ") }.toSet()
    }

    /** Same song, whatever the list it comes from: added twice, it is downloaded once. */
    private fun dlKey(s: OnlineSong) = Library.compact(Library.mainArtistOf(s.artist)) + "|" + com.musicflow.play.data.SameSong.title(s.title) + "|" + versionWords(s.title).sorted()

    /** Songs saved since the app started: the library may not have read them yet when the next one is looked for. */
    private val justSaved = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** "Is it there already?" then "save it": one song at a time, so two downloads can't both answer no. */
    private val placing = kotlinx.coroutines.sync.Mutex()

    /**
     * The address of this song when it is already on the phone, however its title is written ([sec]: its length, 0 when
     * not known). A song whose file is gone does not count.
     */
    private fun onPhone(ctx: Context, title: String, artist: String, sec: Int): String? {
        val lib = Td.repo.library.value
        com.musicflow.play.data.SameSong.of(lib).find(title, artist, sec)
            ?.takeIf { !com.musicflow.play.media.SongFiles.missing(ctx, it.uri, it.path) }?.let { return it.uri }
        return justSaved[savedKey(title, artist)]?.takeIf { u ->
            try { ctx.contentResolver.openFileDescriptor(android.net.Uri.parse(u), "r")?.use { true } ?: false } catch (e: Exception) { false }
        }
    }

    private fun savedKey(title: String, artist: String) = dlKey(OnlineSong("", title, artist))

    /**
     * The internet really answers (a Wi-Fi without internet, or plane mode, does not count). Some networks block
     * Android's own check: YouTube is then asked directly.
     */
    fun hasInternet(ctx: Context = Td.app): Boolean {
        if (Td.prefs.offline.value) return false
        val caps = try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)
        } catch (e: Exception) { return true } ?: return false
        if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true
        return try { quick.newCall(okhttp3.Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().use { it.code in 200..399 } } catch (e: Exception) { false }
    }

    /** From the computer of the Wi-Fi: no internet needed. */
    private fun fromPc(s: OnlineSong) = s.id.startsWith("pc:")

    /** Downloaded by Tunedrift (in its download folder). */
    fun isOwnDownload(song: com.musicflow.play.data.Song): Boolean {
        val folder = Td.prefs.dlFolder.value.trim('/')
        return folder.isNotEmpty() && song.path.contains("/$folder/")
    }

    /** Downloads [songs]; [positions] are their places in the imported playlist (same order as [songs]). */
    fun download(songs: List<OnlineSong>, playlistId: Long? = null, positions: List<Int>? = null) {
        if (!supported || songs.isEmpty()) return
        // Asked for: a song deleted before is welcome again.
        val back = songs.map { Remote.key(it.title, it.artist) }.toSet()
        if (Td.prefs.deletedSongs.value.any { it in back }) Td.prefs.deletedSongs.value = Td.prefs.deletedSongs.value - back
        synchronized(this) {
            val busy = HashMap<String, Long>()
            for (it in _queue.value) if (it.state == "queued" || it.state == "working") busy[dlKey(it.song)] = it.key
            val add = ArrayList<DlItem>()
            for ((i, song) in songs.withIndex()) {
                val item = DlItem(keys.getAndIncrement(), song, playlistId = playlistId, position = positions?.getOrNull(i) ?: -1)
                val same = busy[dlKey(song)]
                // Already waiting or downloading (from another playlist, say): not downloaded twice, but the file
                // also goes in this playlist (in the place of this song's own address) once it is there.
                if (same != null) { twins.getOrPut(same) { ArrayList() }.add(item); continue }
                busy[dlKey(song)] = item.key
                add.add(item)
            }
            if (add.isEmpty()) return
            _queue.value = _queue.value + add
        }
        startWorker()
    }


    private val repairing = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * A song downloaded by Tunedrift that can't be played (cut, broken file): it is downloaded again by itself, and
     * the new sound takes the place of the broken one. The broken file stays until the new one is there (it used to be
     * deleted first: without internet, the song was lost). Files that Tunedrift did not download are never touched.
     * True when it is in the download list.
     */
    fun repair(song: com.musicflow.play.data.Song, seconds: Int = 0): Boolean {
        if (!supported || song.path.isEmpty() || Remote.isRemote(song.uri) || !isOwnDownload(song)) return false
        if (!repairing.add(song.uri)) return false
        scope.launch {
            // Its file was deleted: nothing to repair, only its entry left in Android's list to take out.
            if (com.musicflow.play.media.SongFiles.missing(Td.app, song.uri, song.path)) {
                com.musicflow.play.media.SongFiles.deleteForGood(Td.app, song.uri, song.path)
                Td.repo.scanNow()
            // [seconds]: the real length of the song, when known. Never the one of the broken file: it would refuse the whole song.
            } else download(listOf(OnlineSong(FIX + song.uri, song.title, song.artist, song.album, seconds, ref = song.uri)))
        }
        return true
    }

    // ---- The list kept when the app is closed ----

    private fun listFile() = File(Td.app.filesDir, "downloads.json")
    @Volatile private var keeping = false

    /**
     * When the app opens: the songs that were still waiting (or downloading) when it was closed go back in the list,
     * with their playlists, then the list is kept up to date in a small file. The pause is kept too.
     */
    fun resumeQueue() {
        if (!supported) return
        synchronized(this) { if (keeping) return; keeping = true }
        try {
            val o = listFile().takeIf { it.isFile }?.let { org.json.JSONObject(it.readText()) }
            val a = o?.optJSONArray("songs")
            val items = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map { j ->
                val s = OnlineSong(j.optString("id"), j.optString("title"), j.optString("artist"), j.optString("album"), j.optInt("sec"),
                    j.optString("cover"), j.optString("url"), j.optString("ext"), j.optString("ref"), j.optString("kind"))
                Triple(s, j.optLong("list", -1L).takeIf { it >= 0 }, j.optInt("place", -1))
            }
            if (items.isNotEmpty()) {
                if (o!!.optBoolean("paused")) _paused.value = true
                // In the same order: one call for each run of songs of the same playlist.
                var from = 0
                for (i in 1..items.size) if (i == items.size || items[i].second != items[from].second) {
                    val part = items.subList(from, i)
                    download(part.map { it.first }, part.first().second, part.map { it.third })
                    from = i
                }
            }
        } catch (e: Exception) { android.util.Log.w("Tunedrift", "Download list not read", e) }
        scope.launch {
            var last: Any? = null
            kotlinx.coroutines.flow.combine(_queue, _paused) { q, p -> q to p }.collect { (q, p) ->
                val left = synchronized(this@Online) { q.filter { it.state == "queued" || it.state == "working" }.flatMap { listOf(it) + twins[it.key].orEmpty() } }
                // Only when a song comes or goes: not at each percent.
                val now = left.map { it.key } to p
                if (now == last) return@collect
                last = now
                try { keep(left, p) } catch (e: Exception) { }
                delay(1500)
            }
        }
    }

    private fun keep(items: List<DlItem>, paused: Boolean) {
        val f = listFile()
        if (items.isEmpty()) { f.delete(); return }
        val a = org.json.JSONArray()
        for (it in items) a.put(org.json.JSONObject().put("id", it.song.id).put("title", it.song.title).put("artist", it.song.artist)
            .put("album", it.song.album).put("sec", it.song.durationSec).put("cover", it.song.cover).put("url", it.song.url)
            .put("ext", it.song.ext).put("ref", it.song.ref).put("kind", it.song.kind).put("list", it.playlistId ?: -1L).put("place", it.position))
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(org.json.JSONObject().put("paused", paused).put("songs", a).toString())
        if (!tmp.renameTo(f)) tmp.delete()
    }

    private const val FIX = "fix:"

    /** Pause for every download: nothing new starts and the songs downloading stop where they are. */
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> get() = _paused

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
        when (action) {
            "pause" -> _paused.value = true
            "resume" -> { _paused.value = false; startWorker() }
        }
        if (action == "retry") startWorker()
    }

    private fun update(key: Long, change: (DlItem) -> DlItem) {
        synchronized(this) { _queue.value = _queue.value.map { if (it.key == key) change(it) else it } }
    }

    /** Songs added again while already in the list, by the key of the one downloaded: placed in their playlists too. */
    private val twins = HashMap<Long, MutableList<DlItem>>()

    private fun placeTwins(key: Long) {
        val (list, done) = synchronized(this) { twins.remove(key) to _queue.value.firstOrNull { it.key == key } }
        if (list.isNullOrEmpty() || done == null) return
        if (done.state == "done" && done.uri.isNotEmpty()) for (t in list) try { placed(t, done.uri) } catch (e: Exception) { }
        // The one downloaded failed: the others are put back in the list, to be tried with their own info.
        else synchronized(this) { _queue.value = _queue.value + list }
    }

    /** True while the worker runs; changed only under the lock, so a song added as it ends is never left waiting. */
    private var working = false

    private fun progressNote(ctx: Context) {
        val q = _queue.value
        val done = q.count { it.state !in setOf("queued", "working") }
        try { WorkService.update(ctx, "Downloading: $done / ${q.size}", if (q.isEmpty()) 0 else done * 100 / q.size) } catch (e: Exception) { }
    }

    private fun startWorker() {
        // Paused: "Resume" starts it (no notification left all day for a list on pause).
        synchronized(this) { if (working || _paused.value) return; working = true }
        worker = scope.launch {
            val ctx = Td.app
            // The songs already done before this round: the notification at the end tells only the new ones.
            val before = _queue.value.filter { it.state == "done" }.map { it.key }.toSet()
            // At most "at once" songs download together; the others wait as "queued" (not all shown as starting).
            val gate = Semaphore(Td.prefs.dlParallel.value.coerceIn(1, 4))
            val running = mutableListOf<kotlinx.coroutines.Job>()
            try { WorkService.start(ctx, "Downloading…", 0) } catch (e: Exception) { }
            while (true) {
                running.removeAll { !it.isActive }
                // Paused, or waiting for Wi-Fi: nothing new starts (the songs downloading wait inside fetch).
                val hold = when {
                    _paused.value -> "Downloads paused"
                    mustWaitForWifi(ctx) -> "Waiting for Wi-Fi"
                    // No internet: the songs wait instead of failing one after the other (not the computer's songs).
                    _queue.value.any { it.state == "queued" } && _queue.value.none { it.state == "queued" && fromPc(it.song) } && !hasInternet(ctx) -> "Waiting for the internet"
                    else -> ""
                }
                if (hold.isNotEmpty()) {
                    val end = synchronized(this@Online) {
                        if (hold.startsWith("Waiting")) _queue.value = _queue.value.map { if (it.state == "queued") it.copy(msg = hold) else it }
                        // On pause, once the songs downloading are done: "Resume" starts again from here.
                        (running.isEmpty() && (_paused.value || _queue.value.none { it.state == "queued" })).also { if (it) working = false }
                    }
                    if (end) { try { WorkService.stop(ctx) } catch (e: Exception) { }; break }
                    try { WorkService.update(ctx, hold, 0) } catch (e: Exception) { }
                    delay(if (_paused.value) 700 else 5000); continue
                }
                // A free place first, then the next song: a song is "working" only while it really downloads.
                gate.acquire()
                val next = synchronized(this@Online) {
                    val n = pickNext()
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
                    if (!working) break
                    delay(400); continue
                }
                running.add(launch {
                    try { run(ctx, next) } finally {
                        // The pieces of this download never stay on the phone, even when it failed or was stopped.
                        try { ctx.cacheDir.listFiles()?.filter { it.isFile && (it.name.startsWith("dl-${next.key}.") || it.name.startsWith("dl-${next.key}-")) }?.forEach { it.delete() } } catch (e: Throwable) { }
                        gate.release(); placeTwins(next.key); progressNote(ctx)
                    }
                })
                progressNote(ctx)
            }
            Td.repo.scanNow()
            // "3 songs downloaded" with a Listen button (not for the ones that were already on the phone).
            val fresh = _queue.value.filter { it.state == "done" && it.key !in before && it.uri.isNotEmpty() && it.msg != "Already on the phone" }
            WorkService.done(ctx, fresh.map { it.song.title }, fresh.map { it.uri })
            // Each imported playlist that just finished: written as a .m3u8 file too (its songs keep their places).
            for (id in _queue.value.mapNotNull { it.playlistId }.distinct()) writeM3u(ctx, id)
        }
    }

    /**
     * The next song to download. With several playlists at once, the first N playlists that still have songs to
     * do share the places (the one with the fewest songs downloading goes first).
     */
    private fun pickNext(): DlItem? {
        val q = _queue.value
        // The computer's songs first: they need no internet, the others may have to wait for it.
        val waiting = q.filter { it.state == "queued" }.let { w -> w.filter { fromPc(it.song) }.ifEmpty { w } }
        if (waiting.isEmpty()) return null
        val n = Td.prefs.dlPlaylistsAtOnce.value.coerceIn(1, 3)
        if (n == 1) return waiting.first()
        fun group(i: DlItem) = i.playlistId ?: -i.key
        val groups = q.filter { it.state == "queued" || it.state == "working" }.map { group(it) }.distinct().take(n)
        val best = groups.filter { g -> waiting.any { group(it) == g } }.minByOrNull { g -> q.count { it.state == "working" && group(it) == g } } ?: return waiting.first()
        return waiting.first { group(it) == best }
    }

    /** What a downloaded song gets written into it: its official names, album, lyrics and cover. */
    private class SongInfo(val title: String, val artist: String, val dz: Deezer.Track?, val numbered: Boolean, val listName: String,
                           val album: String, val lyrics: String?, val cover: ByteArray?)

    /** Song info: title and artist, then the album, track number, year, genre and cover from Deezer, the lyrics. */
    private suspend fun songInfo(ctx: Context, item: DlItem, title0: String, artist0: String, seconds: Int, album0: String): SongInfo {
        val p = Td.prefs
        var title = title0; var artist = artist0
        val dz = if (p.dlAlbumInfo.value || p.dlCover.value || p.dlFixNames.value) try {
            Deezer.searchTracks(title, artist, seconds).firstOrNull { it.sure }?.let { Deezer.full(it) }
        } catch (e: Exception) { null } else null
        // Title and artist as the official catalog writes them (Spotify when connected, else Deezer), only for
        // the same song: "can you feel it" by "the jacksons" → "Can You Feel It" by "The Jacksons".
        if (p.dlFixNames.value) {
            val official = try { Names.official(title, artist, seconds, dz) } catch (e: Exception) { null }
            if (official != null) { title = official.first; artist = official.second }
        }
        // Numbered in the playlist's order: the playlist is the album, its order the track numbers.
        val numbered = p.dlNumberTracks.value && item.playlistId != null && item.position >= 0
        val listName = if (numbered) (try { Td.db.playlists().playlist(item.playlistId!!)?.name } catch (e: Exception) { null }).orEmpty() else ""
        val album = if (numbered && listName.isNotEmpty()) listName else com.musicflow.play.media.AlbumNames.written(album0.ifBlank { if (p.dlAlbumInfo.value) dz?.album.orEmpty() else "" })
        val ft = title; val fa = artist
        return coroutineScopeOf {
            // Lyrics and cover at the same time.
            val lyrics = async {
                if (p.dlLyrics.value || p.dlLrcFile.value) try {
                    LyricsStore.online(com.musicflow.play.data.Song(0, "", "", ft, fa, album, "", "", 0, 0, seconds * 1000L, "", "", 0, 0, false, 0, 0, 0))
                        .firstOrNull { it.synced || !p.lyricsSyncedOnly.value }?.toLrc()
                } catch (e: Exception) { null } else null
            }
            val cover = async { if (!p.dlCover.value) null else try { com.musicflow.play.media.Covers.bytes(ctx, ft, fa, album, seconds) } catch (e: Exception) { null } }
            SongInfo(ft, fa, dz, numbered, listName, album, lyrics.await(), cover.await())
        }
    }

    private suspend fun <T> coroutineScopeOf(block: suspend kotlinx.coroutines.CoroutineScope.() -> T): T = kotlinx.coroutines.coroutineScope(block)

    private suspend fun run(ctx: Context, item: DlItem) {
        val p = Td.prefs
        var s = item.song
        var early: kotlinx.coroutines.Deferred<SongInfo>? = null
        try {
            init()
            val fixing = s.id.startsWith(FIX)
            // The app has just started: the library is read first, or every song would look missing.
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                Td.repo.loaded.first { it }
                if (Td.repo.library.value.songs.isEmpty() && Td.db.tracks().rows().isNotEmpty()) Td.repo.library.first { it.songs.isNotEmpty() }
            }
            // Already in the library? Then it is only linked (unless "download again" is chosen).
            // Another version of the same title (live, remix, acoustic…, or a clearly different length) is kept apart:
            // both are kept, as in 1.x.
            fun linked(uri: String) {
                placed(item, uri)
                update(item.key) { it.copy(state = "done", pct = 100, msg = "Already on the phone", uri = uri) }
            }
            if (p.dlSkipExisting.value && !fixing) onPhone(ctx, s.title, s.artist, s.durationSec)?.let { linked(it); return }
            val sub = subfolder(item.playlistId)
            if (s.id.startsWith("pc:")) {
                // A song of a computer's Tunedrift: the file itself, with its tags and cover, copied over Wi-Fi.
                val ext = s.ext.ifEmpty { "mp3" }.lowercase()
                val tmp = File(ctx.cacheDir, "dl-${item.key}.$ext")
                fetch(s.url, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
                if (ext == "m4a") com.musicflow.play.media.Remux.fix(tmp, ctx.cacheDir)
                whole(tmp, s.durationSec)
                val mime = when (ext) { "mp3" -> "audio/mpeg"; "m4a", "aac", "mp4" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"; "wav" -> "audio/wav"; else -> "audio/*" }
                val uri = save(ctx, tmp, fileName(s.title, s.artist) + ".$ext", mime, sub)
                tmp.delete()
                justSaved[savedKey(s.title, s.artist)] = uri
                placed(item, uri)
                update(item.key) { it.copy(state = "done", pct = 100, msg = "", uri = uri) }
                Td.repo.scanNow()
                return
            }
            // Title and artist cleaned as chosen in the settings.
            s = clean(s)
            // The song info (album, cover, lyrics…) is looked for while the sound downloads, not after: several
            // seconds saved on each song.
            val known = s
            early = if (known.title.isNotBlank() && known.artist.isNotBlank() && known.durationSec > 0)
                scope.async { songInfo(ctx, item, known.title, known.artist, known.durationSec, known.album) } else null
            val url = s.url.ifEmpty { find(s.title, s.artist, s.durationSec)?.url.orEmpty() }
            update(item.key) { it.copy(msg = "Reading") }
            // YouTube sometimes answers "The page needs to be reloaded" or refuses a first try: asked again, a bit later.
            var got: StreamInfo? = null
            var last: Exception? = null
            for (wait in listOf(0L, 1500L, 4000L)) {
                if (wait > 0) { update(item.key) { it.copy(msg = "Trying again") }; delay(wait) }
                if (url.isEmpty()) break
                try { got = StreamInfo.getInfo(ServiceList.YouTube, url); break } catch (e: Exception) { last = e }
            }
            // A version much longer or shorter than the song (live, extended, a video with a long intro): another one.
            val expected = s.durationSec
            fun lengthOk(sec: Long) = !isPreview(sec, expected) && (!p.dlCheckLength.value || expected <= 0 || sec <= 0 || kotlin.math.abs(sec - expected) <= maxOf(15, expected / 10))
            if (got != null && !lengthOk(got.duration)) { last = Exception("Only a version of a different length was found (live, remix…)."); got = null }
            // Still refused: another upload of the same song (an other video of it, a topic channel…).
            if (got == null) {
                val others = try { search("${s.artist} ${s.title}".trim(), 8).filter { it.url != url && it.url.isNotEmpty() && lengthOk(it.durationSec.toLong()) } } catch (e: Exception) { emptyList() }
                for (o in others.take(3)) {
                    update(item.key) { it.copy(msg = "Trying another version") }
                    try { got = StreamInfo.getInfo(ServiceList.YouTube, o.url).takeIf { lengthOk(it.duration) }; if (got != null) break } catch (e: Exception) { last = e }
                }
            }
            // Nothing usable on YouTube Music: plain YouTube videos, then SoundCloud (as MusicFlow did).
            if (got == null && p.dlFallback.value) {
                update(item.key) { it.copy(msg = "Looking on other sites") }
                got = fallback(s, url) { lengthOk(it) }
            }
            val info = got ?: throw Exception(if (url.isEmpty() && last == null) "Not found online" else friendly(last))
            val format = Formats.of(p.dlFormat.value)
            val best = pickStream(info, format, p.dlSource.value == "saver") ?: throw Exception("No audio for this song")
            val srcExt = (best.format?.suffix ?: "m4a").lowercase()
            val sourceIsOpus = best.format == MediaFormat.WEBMA_OPUS || best.format == MediaFormat.OPUS
            val tmp = File(ctx.cacheDir, "dl-${item.key}.$srcExt")
            try {
                fetch(best.content, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
            } catch (e: Exception) {
                // The address of the sound expires or gets refused halfway: a fresh one is asked once, and the
                // download starts again.
                update(item.key) { it.copy(msg = "Trying again", pct = 0) }
                delay(1500)
                val again = pickStream(StreamInfo.getInfo(ServiceList.YouTube, info.url), format, p.dlSource.value == "saver")
                    ?.takeIf { it.format == best.format } ?: throw e
                fetch(again.content, tmp) { pct -> update(item.key) { it.copy(pct = pct, msg = "") } }
            }
            // YouTube's M4A is "fragmented" (for streaming): rewritten as a normal M4A, or it can sound strange in the
            // first minutes on some phones and the tags written below can break it.
            if (srcExt == "m4a") { update(item.key) { it.copy(msg = "Finishing") }; com.musicflow.play.media.Remux.fix(tmp, ctx.cacheDir) }
            // A 30-second preview instead of the song (SoundCloud, some uploads): refused.
            val realSec = whole(tmp, info.duration.toInt())
            if (isPreview(realSec.toLong(), expected)) { tmp.delete(); throw Exception("Only a 30-second preview was found for this song.") }

            // Song info (looked for while the sound downloaded, when the song's title, artist and length were known).
            update(item.key) { it.copy(msg = "Song info") }
            val meta = early?.await() ?: songInfo(ctx, item, s.title.ifBlank { info.name }, s.artist.ifBlank { info.uploaderName.removeSuffix(" - Topic") },
                s.durationSec.takeIf { it > 0 } ?: info.duration.toInt(), s.album)
            val title = meta.title; val artist = meta.artist; val dz = meta.dz; val numbered = meta.numbered; val listName = meta.listName
            val album = meta.album; val lyrics = meta.lyrics
            // The app's one cover search (the same cover as in the player, kept on the phone), then the cover of
            // the import, then YouTube's picture as a last resort.
            val cover = if (!p.dlCover.value) null else meta.cover
                ?: listOf(dz?.cover.orEmpty(),
                    // The album's square cover rather than YouTube's 16:9 picture with black bars.
                    s.cover.takeUnless { isVideoPicture(it) }.orEmpty(),
                    s.cover, info.thumbnails.maxByOrNull { it.height }?.url.orEmpty())
                .filter { it.isNotEmpty() }.distinct().firstNotNullOfOrNull { u ->
                    try { http.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { r -> if (r.isSuccessful) r.body?.bytes()?.takeIf { it.size > 1000 } else null } } catch (e: Exception) { null }
                }?.let { b -> try { com.musicflow.play.media.CoverSources.square(b) } catch (e: Throwable) { null } ?: b }

            // The format chosen: converted with FFmpeg (or only put into an .opus file). If that fails the song is
            // kept in its original format, never lost.
            var out = tmp
            var outFormat = Formats.of(if (srcExt == "m4a") "m4a" else "opus")
            var note = ""
            val opts = Convert.Options(format, p.dlSampleRate.value, p.dlTrimSilence.value, p.dlSameLoudness.value,
                mapOf("title" to title, "artist" to artist, "album" to album), sourceIsOpus)
            val needed = format.converted || format.id == "opus" || (format.id == "m4a" && srcExt != "m4a")
            if (needed) {
                update(item.key) { it.copy(msg = if (opts.reencode) "Converting to ${format.label}" else "Finishing") }
                val target = if (format.id == "m4a" && srcExt != "m4a") Formats.of("aac-256") else format
                val conv = File(ctx.cacheDir, "dl-${item.key}-out.${target.ext}")
                // Damaged sound repaired while it is converted anyway: YouTube's sound is always compressed (lost
                // highs), and a saturated upload gets its cut peaks rebuilt.
                val fix = p.soundRepair.value && target.converted
                if (fix) update(item.key) { it.copy(msg = "Improving the sound") }
                val clipped = fix && Convert.saturated(tmp)
                if (fix) update(item.key) { it.copy(msg = "Converting to ${format.label}") }
                if (Convert.run(tmp, conv, Convert.Options(target, opts.sampleRate, opts.trimSilence, opts.sameLoudness, opts.tags, sourceIsOpus,
                        repair = fix, declip = clipped))) {
                    tmp.delete(); out = conv; outFormat = target
                } else {
                    conv.delete()
                    note = "Kept as ${outFormat.label}: the conversion did not work on this phone"
                }
            }
            // A WebM file that could not become .opus: saved as .webm.
            val ext = if (out === tmp && srcExt != "m4a") srcExt else outFormat.ext
            val mime = if (out === tmp && srcExt != "m4a") (if (srcExt == "mp3") "audio/mpeg" else "audio/webm") else outFormat.mime
            // Saturated at the source (the sound sits at the maximum): said in the list.
            if (p.dlCheckClipping.value && note.isEmpty()) {
                update(item.key) { it.copy(msg = "Checking the sound") }
                if (Convert.saturated(out)) note = "Saturated sound: this upload is distorted, another version may sound better"
            }
            try {
                com.musicflow.play.media.Tags.apply(out, com.musicflow.play.media.TagEdit(
                    title, artist, album,
                    if (numbered && listName.isNotEmpty()) "Various Artists" else if (p.dlAlbumInfo.value) dz?.albumArtist.orEmpty() else "",
                    if (p.dlAlbumInfo.value) dz?.genre.orEmpty() else "",
                    if (p.dlAlbumInfo.value) dz?.year.orEmpty() else "",
                    if (numbered) (item.position + 1).toString() else if (p.dlAlbumInfo.value && (dz?.trackNo ?: 0) > 0) dz!!.trackNo.toString() else "",
                    if (p.dlLyrics.value) lyrics else null, cover))
            } catch (e: Throwable) { }
            val name = (if (numbered) "%02d ".format(item.position + 1) else "") + fileName(title, artist) + ".$ext"
            // Checked once finished: a cut or unreadable file is never put in the library (it showed 0:00).
            whole(out, realSec)
            update(item.key) { it.copy(msg = "Saving") }
            val folder = sub.ifEmpty { byArtist(if (p.dlAlbumInfo.value) dz?.albumArtist.orEmpty().ifEmpty { artist } else artist, album) }
            val uri = placing.withLock {
                val old = if (fixing) Td.repo.library.value.byUri[item.song.ref] else null
                if (old != null) {
                    // The repaired song: in the same file when the format is the same (it keeps its address), else a new
                    // file that takes over its playlists, heart and plays, then the broken one goes.
                    val same = old.ext == ext && try { com.musicflow.play.media.SongFiles.overwrite(ctx, old.uri, old.path, out) } catch (e: SecurityException) { false }
                    if (same) { com.musicflow.play.media.SongFiles.scan(ctx, old.path, null); old.uri }
                    else save(ctx, out, name, mime, folder).also { new ->
                        Td.repo.moveSong(old.uri, new)
                        com.musicflow.play.media.SongFiles.deleteForGood(ctx, old.uri, old.path)
                    }
                } else {
                    // Its official title is known now: looked for again on the phone, then under its file name.
                    if (p.dlSkipExisting.value) (onPhone(ctx, title, artist, realSec) ?: sameFile(ctx, folder, name, realSec))?.let { linked(it); return }
                    save(ctx, out, name, mime, folder).also { justSaved[savedKey(title, artist)] = it; justSaved[savedKey(s.title, s.artist)] = it }
                }
            }
            out.delete(); tmp.delete()
            if (lyrics != null && p.dlLrcFile.value) writeText(ctx, folder, name.substringBeforeLast('.') + ".lrc", "application/octet-stream", lyrics)
            placed(item, uri)
            update(item.key) { it.copy(state = "done", pct = 100, msg = note, uri = uri) }
            Td.repo.scanNow()
        } catch (e: Throwable) {
            early?.cancel()
            // The connection was lost: the song waits in the list for the internet instead of failing.
            if (e !is kotlinx.coroutines.CancellationException && !fromPc(item.song) && !hasInternet(ctx)) update(item.key) { it.copy(state = "queued", msg = "Waiting for the internet", pct = 0) }
            else update(item.key) { it.copy(state = "error", msg = e.message?.take(120) ?: "Failed") }
        }
    }

    /** A 30-second extract (a preview) when the song is longer. */
    private fun isPreview(sec: Long, expected: Int) = sec in 1..31 && (expected <= 0 || expected > 45)

    /**
     * The length of a downloaded file in seconds, when it is whole: refused when nothing can be read in it, or when a
     * good part of the song is missing ([expected] seconds, 0 when not known).
     */
    private fun whole(f: File, expected: Int): Int {
        val sec = (com.musicflow.play.media.SongCheck.lengthMs(f) / 1000).toInt()
        // A preview says so itself (see isPreview).
        if (sec <= 0 || (expected > 45 && sec > 31 && sec < expected * 0.85)) { f.delete(); throw Exception("The song came incomplete. Try again.") }
        return sec
    }

    /** A file of that very name and length already in the folder: that song, not a second "Name (1)". */
    private fun sameFile(ctx: Context, sub: String, name: String, sec: Int): String? {
        val f = File(placeOf(sub).dir, name)
        if (!f.isFile || kotlin.math.abs(com.musicflow.play.media.SongCheck.lengthMs(f) / 1000 - sec) > 3) return null
        return com.musicflow.play.media.SongFiles.uriOfPath(ctx, f.absolutePath)
    }

    /** The song on plain YouTube (any video), then on SoundCloud: the first one of the right length. */
    private fun fallback(s: OnlineSong, skip: String, ok: (Long) -> Boolean): StreamInfo? {
        val q = "${s.artist} ${s.title}".trim()
        val t = Library.fold(LyricsStore.cleanTitle(s.title)).take(14)
        val asked = versionWords(s.title)
        for ((service, filter) in listOf(ServiceList.YouTube to YoutubeSearchQueryHandlerFactory.VIDEOS, ServiceList.SoundCloud to "tracks")) {
            val items = try {
                val ex = service.getSearchExtractor(q, listOf(filter), "")
                ex.fetchPage()
                ex.initialPage.items.filterIsInstance<StreamInfoItem>().take(10)
            } catch (e: Exception) { emptyList() }
            val good = items.filter { it.url != skip && Library.fold(it.name).contains(t) && ok(it.duration) && (versionWords(it.name) - asked).isEmpty() }
            for (it in good.take(3)) {
                try {
                    val info = StreamInfo.getInfo(service, it.url)
                    if (ok(info.duration) && info.audioStreams.any { a -> a.isUrl && a.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }) return info
                } catch (e: Exception) { }
            }
        }
        return null
    }

    /** The downloaded file goes in its playlist: in the place of its tdstream address, or at the end. */
    private fun placed(item: DlItem, uri: String) {
        // A favorite played from the internet: the downloaded file keeps the heart.
        Td.repo.adoptWebFavorite(item.song.title, item.song.artist, uri)
        if (item.song.ref.isNotEmpty()) Td.repo.replaceInPlaylists(item.song.ref, uri)
        else item.playlistId?.let { Td.repo.addToPlaylist(it, listOf(uri)) }
    }

    /** The stream to download: the one the format needs, the best (or the smallest, to save data). */
    private fun pickStream(info: StreamInfo, format: Formats.Format, saver: Boolean): org.schabi.newpipe.extractor.stream.AudioStream? {
        val streams = info.audioStreams.filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
        if (streams.isEmpty()) return null
        fun List<org.schabi.newpipe.extractor.stream.AudioStream>.pick() = if (saver) minByOrNull { it.averageBitrate } else maxByOrNull { it.averageBitrate }
        val opus = streams.filter { it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.OPUS }
        val aac = streams.filter { it.format?.suffix == "m4a" }
        return when {
            format.id == "m4a" -> aac.pick() ?: streams.pick()
            format.id == "opus" -> opus.pick() ?: streams.pick()
            // Converted: from the best sound there is (usually Opus ~160 kbps), or the smallest in data saver.
            else -> streams.pick()
        }
    }

    /** Title and artist as chosen: "(feat. X)" moved to the artist, TITLES IN CAPITALS fixed. */
    private fun clean(s: OnlineSong): OnlineSong {
        var title = s.title
        var artist = s.artist
        if (Td.prefs.dlFeatToArtist.value) {
            val m = Regex("""\s*[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)[)\]]""", RegexOption.IGNORE_CASE).find(title)
            if (m != null) {
                title = title.removeRange(m.range).trim()
                val guests = m.groupValues[1].trim()
                if (artist.isNotBlank() && !Library.fold(artist).contains(Library.fold(guests))) artist = "$artist, $guests"
            }
        }
        if (Td.prefs.dlFixCase.value) { title = fixCase(title); artist = fixCase(artist) }
        return s.copy(title = title, artist = artist)
    }

    private fun fixCase(t: String): String {
        val letters = t.filter { it.isLetter() }
        if (letters.length < 3 || (letters != letters.uppercase() && letters != letters.lowercase())) return t
        val small = setOf("a", "an", "the", "and", "or", "of", "in", "on", "at", "to", "for", "de", "la", "le", "les", "et", "du", "des")
        return t.lowercase().split(' ').mapIndexed { i, w -> if (i > 0 && w in small) w else w.replaceFirstChar { it.titlecase() } }.joinToString(" ")
    }

    private fun fileName(title: String, artist: String): String = safe(when (Td.prefs.dlNaming.value) {
        "title-artist" -> if (artist.isBlank()) title else "$title - $artist"
        "title" -> title
        else -> if (artist.isBlank()) title else "$artist - $title"
    })

    /** The folder of an imported playlist inside the download folder ("" when the option is off). */
    private suspend fun subfolder(playlistId: Long?): String {
        if (playlistId == null || !Td.prefs.dlSubfolders.value) return ""
        val name = try { Td.db.playlists().playlist(playlistId)?.name } catch (e: Exception) { null } ?: return ""
        return safe(name).trim('.', ' ')
    }

    /** Settings → Downloads → folders: Artist, or Artist/Album (songs not of a playlist's own folder). */
    private fun byArtist(artist: String, album: String): String {
        val mode = Td.prefs.dlFolders.value
        if (mode.isEmpty()) return ""
        val a = safe(Library.mainArtistOf(artist)).trim('.', ' ').ifEmpty { "Unknown artist" }
        val b = safe(album).trim('.', ' ')
        return if (mode == "artist/album" && b.isNotEmpty()) "$a/$b" else a
    }

    private fun folderOf(sub: String): String {
        val root = Td.prefs.dlFolder.value.trim('/').ifEmpty { "Music/Tunedrift" }
        return if (sub.isEmpty()) root else "$root/$sub"
    }

    /** The download folder (or one inside it), on the phone or on the SD card chosen in Settings. */
    private fun placeOf(sub: String) = com.musicflow.play.media.SongFiles.place(Td.prefs.dlRoot.value, folderOf(sub))

    /** The folder chosen in the picker, when its permission is still kept. */
    private fun dlTree(): android.net.Uri? = Td.prefs.dlTree.value.takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) }

    /** A small text file (.lrc, .m3u8) in the download folder: directly, through Android's media store, or the picked folder. */
    private fun writeText(ctx: Context, sub: String, name: String, mime: String, text: String) {
        try {
            com.musicflow.play.media.SongFiles.write(ctx, placeOf(sub), name, mime, dlTree(), unique = false) { it.write(text.toByteArray()) }
        } catch (e: Exception) { }
    }

    /** The playlist as a .m3u8 file next to its songs, so other music apps see it too. */
    private suspend fun writeM3u(ctx: Context, playlistId: Long) {
        if (!Td.prefs.dlM3u.value) return
        try {
            val row = Td.db.playlists().playlist(playlistId) ?: return
            val sub = subfolder(playlistId)
            @Suppress("DEPRECATION")
            val base = placeOf(sub).dir.absolutePath
            val lines = ArrayList<String>()
            lines += "#EXTM3U"
            lines += "#PLAYLIST:${row.name}"
            val songs = Td.repo.library.value.songs.associateBy { it.uri }
            for (it in Td.db.playlists().items(playlistId).sortedBy { it.position }) {
                val song = songs[it.uri]
                val path = song?.path?.takeIf { p -> p.startsWith("/") } ?: pathOf(ctx, it.uri) ?: continue
                if (song != null) lines += "#EXTINF:${song.durationMs / 1000},${song.artist} - ${song.title}"
                lines += if (path.startsWith("$base/")) path.removePrefix("$base/") else path
            }
            if (lines.size > 2) writeText(ctx, sub, safe(row.name) + ".m3u8", "audio/x-mpegurl", lines.joinToString("\n") + "\n")
        } catch (e: Exception) { }
    }

    private fun pathOf(ctx: Context, uri: String): String? {
        if (uri.startsWith("/")) return uri
        return try {
            @Suppress("DEPRECATION")
            ctx.contentResolver.query(android.net.Uri.parse(uri), arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) { null }
    }

    /** Wi-Fi only: true while the phone is on mobile data (or a metered hotspot). */
    /** On mobile data (or any network that counts what it sends). */
    fun onMobileData(ctx: Context = Td.app): Boolean = try {
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered
    } catch (e: Exception) { false }

    /**
     * A song of an imported playlist heard [Td.prefs.keepStreamed] times from the internet: downloaded by itself on
     * Wi-Fi (kept waiting for Wi-Fi otherwise), and the file takes its place in the playlists.
     */
    fun keepIfLiked(uri: String, plays: Int) {
        val keep = Td.prefs.keepStreamed.value
        if (!supported || keep <= 0 || plays < keep || !Remote.isRemote(uri)) return
        if (onMobileData()) { Td.prefs.keepPending.value = Td.prefs.keepPending.value + uri; return }
        Remote.parse(uri)?.let { download(listOf(it.toOnline())) }
    }

    /** On Wi-Fi again (the app opens): the songs to keep that waited are downloaded. */
    fun keepWaiting() {
        val waiting = Td.prefs.keepPending.value
        if (!supported || waiting.isEmpty() || onMobileData()) return
        Td.prefs.keepPending.value = emptySet()
        download(waiting.mapNotNull { Remote.parse(it)?.toOnline() })
    }

    private fun mustWaitForWifi(ctx: Context): Boolean {
        if (!Td.prefs.dlWifiOnly.value) return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.isActiveNetworkMetered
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

    private fun isVideoPicture(u: String) = u.contains("ytimg.com") || u.contains("googleusercontent.com") || u.contains("ggpht.com")

    private val BAD_CHARS = Regex("""[\\/:*?"<>|]""")
    private val SPACES = Regex("\\s+")
    private fun safe(s: String) = s.replace(BAD_CHARS, " ").replace(SPACES, " ").trim().take(150)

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

    /**
     * In parts of 4 MB (YouTube slows down one long request), each written straight into the file as it comes. The
     * first part also gives the size of the song (before, a separate request was made just to ask it: one wait less
     * per song). A part cut in the middle goes on from where it stopped, instead of starting the part again.
     */
    private fun fetchParts(url: String, out: File, progress: (Int) -> Unit) {
        val chunk = 4_000_000L
        val buf = ByteArray(64 * 1024)
        var total = -1L
        var pos = 0L
        var last = -1
        var failures = 0
        out.outputStream().use { o ->
            while (total < 0 || pos < total) {
                // Paused: the song waits here and goes on from where it was.
                while (_paused.value) Thread.sleep(500)
                val end = if (total > 0) minOf(total - 1, pos + chunk - 1) else pos + chunk - 1
                try {
                    http.newCall(okhttp3.Request.Builder().url(url).header("Range", "bytes=$pos-$end").header("User-Agent", UA).build()).execute().use { r ->
                        if (!r.isSuccessful) throw Exception("Download refused (${r.code})")
                        // A server that ignores the range sends the whole file again: written as it is, the song
                        // would be a mix of pieces. Then it is downloaded in one go instead.
                        if (r.code != 206) throw RangeIgnored()
                        if (total < 0) total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()?.takeIf { it > 0 } ?: throw RangeIgnored()
                        val input = r.body!!.byteStream()
                        var got = 0L
                        while (true) {
                            val k = input.read(buf)
                            if (k < 0) break
                            o.write(buf, 0, k)
                            pos += k; got += k
                            val pct = (pos * 100 / total).toInt()
                            if (pct >= last + 2 || (pct == 100 && last != 100)) { last = pct; progress(pct) }
                        }
                        if (got == 0L) throw Exception("Download cut")
                    }
                    failures = 0
                } catch (e: RangeIgnored) { throw e } catch (e: Exception) {
                    // A part that fails (a short network cut, a busy server) is asked again twice before giving up.
                    if (++failures > 2) throw e
                    Thread.sleep(1000L * failures)
                }
            }
        }
    }

    /**
     * Into the download folder (Music/Tunedrift by default), on the phone or on the SD card chosen in Settings, seen
     * at once by every music app. Never somewhere else: when that folder can't be written, the song is not saved.
     */
    private fun save(ctx: Context, file: File, name: String, mime: String, sub: String = ""): String {
        val to = placeOf(sub)
        return com.musicflow.play.media.SongFiles.writeFile(ctx, file, to, name, mime, dlTree())
            ?: throw Exception("Could not save in ${to.folder}: choose the folder again in Settings → Downloads")
    }
}
