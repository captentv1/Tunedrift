import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** The same steps as a download in the app: search a song (YouTube Music), read its sounds, get the first bytes. */
private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

fun main() {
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
                return Response(r.code, r.message, r.headers.toMultimap(), r.body.string(), r.request.url.toString())
            }
        }
    })
    val songs = listOf("Daft Punk Get Lucky", "Queen Bohemian Rhapsody", "Stromae Alors on danse")
    var ok = 0
    var blocked = 0
    for (q in songs) {
        try {
            val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
            ex.fetchPage()
            val first = ex.initialPage.items.filterIsInstance<StreamInfoItem>().firstOrNull() ?: error("no result")
            val info = StreamInfo.getInfo(ServiceList.YouTube, first.url)
            val sound = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.maxByOrNull { it.averageBitrate }
                ?: error("no sound to download")
            val got = http.newCall(okhttp3.Request.Builder().url(sound.content).header("User-Agent", UA).header("Range", "bytes=0-262143").build()).execute().use { r ->
                if (r.code != 200 && r.code != 206) error("download refused (error ${r.code})")
                r.body.bytes().size
            }
            if (got < 10_000) error("download too short ($got bytes)")
            println("OK   $q → ${first.name} (${sound.format?.name ?: "?"}, ${sound.averageBitrate} kb/s, ${got / 1024} KB read)")
            ok++
        } catch (e: Exception) {
            // GitHub's machines are often refused by YouTube ("confirm you're not a bot"): not a sign that the app
            // is broken, phones are not refused. Only the other errors count.
            if (e.javaClass.simpleName.contains("NotBot") || e.message.orEmpty().contains("LOGIN_REQUIRED")) {
                println("SKIP $q → YouTube refuses GitHub's machine (not the app's fault)"); blocked++
            } else println("FAIL $q → ${e.javaClass.simpleName}: ${e.message}")
        }
    }
    println("$ok / ${songs.size} songs downloaded, $blocked refused to GitHub's machine")
    // Two of the songs that could be tried at least: one can be missing for a while without anything being broken.
    val tried = songs.size - blocked
    if (tried > 0 && ok < minOf(2, tried)) exitProcess(1)
    if (tried == 0) println("::warning::YouTube refused GitHub's machine today: the search works, the download could not be tried")
}
