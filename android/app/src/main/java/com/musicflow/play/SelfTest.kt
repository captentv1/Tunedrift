package com.musicflow.play

import android.content.Context
import android.util.Log
import com.musicflow.play.media.CoverSources
import com.musicflow.play.media.LibraryFix
import com.musicflow.play.online.DlItem
import com.musicflow.play.online.Online
import com.musicflow.play.online.OnlineSong
import kotlinx.coroutines.delay

/**
 * Automatic tests run on the emulator (ci/native_test.py), started from the player service's commands: a real
 * download, a real update download, and the covers replaced from each source. Each one writes its result in the
 * log (tags TdDownload, TdUpdate, TdCovers), where the test script reads it.
 */
object SelfTest {
    /** AI karaoke (3.0): the voice remover downloads, loads and separates the first song of the library. */
    suspend fun karaoke() {
        val song = Td.repo.library.value.songs.firstOrNull()?.uri
        Log.i("TdKaraoke", "start song=$song")
        val r = try { com.musicflow.play.audio.VoiceSplit.selfTest(song) } catch (e: Throwable) { "result=error $e" }
        Log.i("TdKaraoke", r)
    }

    /**
     * A file of the test computer is downloaded, then asked again under other ways of writing its title: it must not
     * be downloaded twice.
     */
    suspend fun sameSong() {
        fun ask(id: String, title: String, artist: String) = OnlineSong("pc:$id", title, artist, "", 90, url = "http://10.0.2.2:8123/song.mp3", ext = "mp3")
        for ((o, want) in listOf(ask("t1", "Selftest Tune", "Tester") to "", ask("t2", "Selftest Tune (Remastered 2009)", "Tester") to "Already",
            ask("t3", "Can You Feel It - 2017 Remaster", "The Jacksons") to "Already", ask("t4", "Selftest Tune (Live)", "Tester") to "")) {
            Online.download(listOf(o))
            var q: DlItem? = null
            for (i in 0 until 60) { delay(500); q = Online.queue.value.lastOrNull { it.song.id == o.id }; if (q?.state == "done" || q?.state == "error") break }
            val ok = q?.state == "done" && if (want.isEmpty()) q.msg.isEmpty() else q.msg.startsWith(want)
            Log.i("TdSame", (if (ok) "OK " else "FAIL ") + "${o.title}: ${q?.state} ${q?.msg}")
        }
        Log.i("TdSame", "result=end")
    }

    /**
     * A song of the internet, served by the test computer as YouTube does: it plays, plays again from the cache when
     * the address no longer answers, and the time from the tap to the sound is told. Then a real one (told only:
     * YouTube often refuses the test machines).
     */
    suspend fun stream(player: androidx.media3.common.Player, alsoReal: Boolean = true) {
        suspend fun play(t: com.musicflow.play.online.RemoteTrack): Long {
            val t0 = android.os.SystemClock.elapsedRealtime()
            player.setMediaItem(com.musicflow.play.player.Items.of(t.asSong())); player.prepare(); player.play()
            while (android.os.SystemClock.elapsedRealtime() - t0 < 60_000) { if (player.isPlaying && player.currentPosition > 0) return android.os.SystemClock.elapsedRealtime() - t0; delay(20) }
            // Why it stayed silent (it happens now and then on the test machines): the state of the player.
            Log.i("TdStream", "silent: state=${player.playbackState} playWhenReady=${player.playWhenReady} suppressed=${player.playbackSuppressionReason} " +
                "at=${player.currentPosition} buffered=${player.bufferedPosition} of=${player.duration} items=${player.mediaItemCount} " +
                "item=${player.currentMediaItem?.mediaId?.take(60)} error=${player.playerError?.errorCodeName}")
            return -1
        }
        val t = com.musicflow.play.online.RemoteTrack("Selftest Stream", "Tester", durationSec = 90)
        val soon = System.currentTimeMillis() / 1000 + 3600
        fun known(path: String) = com.musicflow.play.online.Sounds.put("tester|selftest stream",
            com.musicflow.play.online.Sounds.Sound("https://www.youtube.com/watch?v=selftest", "http://10.0.2.2:8123/$path?itag=140&lmt=1&clen=${STREAM_SIZE}&expire=$soon"))
        known("stream")
        val first = play(t)
        // All of it is read ahead: the whole song ends in the cache.
        for (i in 0 until 30) { if (player.bufferedPosition >= player.duration - 1000 && player.duration > 0) break; delay(500) }
        delay(1000)
        player.stop()
        known("refused")
        val again = play(t)
        player.seekTo(60_000); delay(2000)
        val far = player.isPlaying && player.currentPosition >= 60_000
        Log.i("TdStream", (if (first >= 0) "OK " else "FAIL ") + "first=${first}ms")
        Log.i("TdStream", (if (again >= 0 && far) "OK " else "FAIL ") + "again=${again}ms seek=$far")
        player.stop()
        if (!alsoReal) { Log.i("TdStream", "result=end"); return }
        val real = com.musicflow.play.online.RemoteTrack("Around the World", "Daft Punk")
        val a = play(real); player.stop(); delay(500)
        val b = if (a >= 0) play(real) else -1
        Log.i("TdStream", "real first=${a}ms again=${b}ms")
        player.pause()
        Log.i("TdStream", "result=end")
    }
    private const val STREAM_SIZE = 3_700_000

    /** A song looked for on YouTube Music, downloaded with its info and cover, then checked in the file. */
    suspend fun download(ctx: Context) {
        val t0 = System.currentTimeMillis()
        val o = try { Online.find("Around the World", "Daft Punk", 0) } catch (e: Exception) { Log.i("TdDownload", "search failed $e"); null }
        Log.i("TdDownload", "found=${o?.title} by ${o?.artist} url=${o?.url}")
        if (o == null) { Log.i("TdDownload", "result=notfound"); return }
        Online.download(listOf(o))
        repeat(300) {
            delay(1000)
            val q = Online.queue.value.lastOrNull { it.song.id == o.id }
            if (q != null && (q.state == "done" || q.state == "error")) {
                Log.i("TdDownload", "result=${q.state} msg=${q.msg} sec=${(System.currentTimeMillis() - t0) / 1000}")
                if (q.state == "done" && q.uri.isNotEmpty()) {
                    try {
                        val r = android.media.MediaMetadataRetriever()
                        try {
                            r.setDataSource(ctx, android.net.Uri.parse(q.uri))
                            val title = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                            val album = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)
                            val pic = r.embeddedPicture
                            Log.i("TdDownload", "file title=$title album=$album cover=${pic != null && pic.size > 1000}")
                        } finally { r.release() }
                    } catch (e: Exception) { Log.i("TdDownload", "file unreadable $e") }
                }
                return
            }
        }
        Log.i("TdDownload", "result=timeout")
    }

    /** The latest release is read on GitHub, its APK downloaded and checked to be Tunedrift (not installed). */
    suspend fun update(ctx: Context) {
        try {
            Log.i("TdUpdate", "check=" + Updates.check(ctx, install = false))
            val (tag, url) = Updates.latest()
            Log.i("TdUpdate", "latest=$tag apk=${url.isNotEmpty()}")
            if (url.isEmpty()) { Log.i("TdUpdate", "result=noapk"); return }
            val t0 = System.currentTimeMillis()
            val ok = UpdateManager.download(ctx, url) { }
            val f = UpdateManager.file(ctx)
            val info = ctx.packageManager.getPackageArchiveInfo(f.path, 0)
            Log.i("TdUpdate", "result=${if (ok && info?.packageName == ctx.packageName) "ok" else "bad"} version=${info?.versionName} mb=${f.length() / 1048576} sec=${(System.currentTimeMillis() - t0) / 1000}")
            f.delete()
        } catch (e: Exception) { Log.i("TdUpdate", "result=error $e") }
    }

    /** Each source's cover and info for a known song, then "Replace covers and info" on one test song. */
    suspend fun covers(ctx: Context) {
        for (src in CoverSources.ALL) {
            if (!CoverSources.available(src)) { Log.i("TdCovers", "source=$src skipped"); continue }
            val f = try { CoverSources.find(src, "Can You Feel It", "The Jacksons", "Triumph", 0) } catch (e: Exception) { null }
            val img = f?.let { try { CoverSources.image(it.cover) } catch (e: Exception) { null } }
            val o = img?.let { b -> android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, it) } }
            Log.i("TdCovers", "source=$src found=${f != null} album=${f?.album} year=${f?.year} cover=${o?.outWidth}x${o?.outHeight}")
        }
        // Read from the database itself: the service may just have been restarted, its library not built yet.
        var songs = Td.repo.library.value.songs
        repeat(20) { if (songs.isEmpty()) { delay(1000); songs = try { Td.db.tracks().songs() } catch (e: Exception) { emptyList() } } }
        val song = songs.firstOrNull { it.path.endsWith(".mp3") } ?: songs.firstOrNull { it.path.endsWith(".flac") || it.path.endsWith(".m4a") }
            ?: run { Log.i("TdCovers", "replace=nosong (${songs.size} songs)"); return }
        Td.prefs.replaceSource.value = "itunes"
        // The test files are 90 s of noise: their length is not the real song's, so it is not compared here.
        LibraryFix.start(ctx, LibraryFix.Task.REPLACE, listOf(song.copy(durationMs = 0)))
        repeat(90) {
            delay(1000)
            if (!LibraryFix.running) {
                val st = LibraryFix.state.value
                val pic = try {
                    val r = android.media.MediaMetadataRetriever()
                    try { r.setDataSource(song.path); r.embeddedPicture } finally { r.release() }
                } catch (e: Exception) { null }
                Log.i("TdCovers", "replace changed=${st.changed} failed=${st.failed} notfound=${st.notFound} cover=${pic != null && pic.size > 1000}")
                return
            }
        }
        Log.i("TdCovers", "replace=timeout")
    }
}
