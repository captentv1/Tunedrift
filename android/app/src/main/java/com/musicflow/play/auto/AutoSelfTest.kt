package com.musicflow.play.auto

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import android.util.Log
import androidx.media3.session.MediaConstants
import com.musicflow.play.PlaybackService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Automatic test (emulator): connects to the player service exactly as Android Auto does (the old media browser
 * that Auto uses, root hints of a car), walks the tabs, opens lists, checks the covers, plays a song in its list,
 * presses the car's buttons, searches, and asks by voice. Writes "TdAuto" lines and "result=ok" at the end.
 */
object AutoSelfTest {
    private const val TAG = "TdAuto"
    private fun log(s: String) = Log.i(TAG, s)

    fun run(ctx: Context, scope: CoroutineScope) = scope.launch {
        val r = try { withTimeout(178_000) { test(ctx) } } catch (e: Throwable) { "error ${e.javaClass.simpleName}: ${e.message}" }
        log("result=$r")
    }

    private suspend fun test(ctx: Context): String {
        val fails = ArrayList<String>()
        fun check(ok: Boolean, what: String) { log((if (ok) "OK " else "FAIL ") + what); if (!ok) fails.add(what) }
        val connected = CompletableDeferred<Unit>()
        val hints = Bundle().apply { putInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4) }
        val browser = MediaBrowserCompat(ctx, ComponentName(ctx, PlaybackService::class.java), object : MediaBrowserCompat.ConnectionCallback() {
            override fun onConnected() { connected.complete(Unit) }
            override fun onConnectionFailed() { connected.completeExceptionally(IllegalStateException("connection refused")) }
        }, hints)
        browser.connect()
        try {
            withTimeout(20_000) { connected.await() }
            val extras = browser.extras
            check(extras?.getBoolean("android.media.browse.SEARCH_SUPPORTED") == true, "search is offered")
            check(extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, -1) == MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM, "content styles are given")

            val tabs = children(browser, browser.root)
            log("tabs=" + tabs.joinToString { it.description.title.toString() })
            check(tabs.map { it.description.title.toString() } == listOf("Home", "Library", "Explore", "iRadio"), "4 tabs: Home, Library, Explore, iRadio")
            check(tabs.all { it.isBrowsable && it.description.iconUri != null }, "each tab has its icon")

            val home = children(browser, "home")
            log("home=" + home.joinToString { it.description.title.toString() })
            check(home.any { it.description.title == "Shuffle everything" && it.isPlayable }, "Home has Shuffle everything")

            val library = children(browser, "library")
            check(library.map { it.mediaId }.containsAll(listOf("lists", "albums", "artists", "downloaded", "genres", "songs")), "Library has playlists, albums, artists, downloaded, genres, songs")
            val songs = children(browser, "songs")
            val playable = songs.filter { it.isPlayable && it.mediaId?.startsWith("c") == true }
            log("songs=${songs.size} first=" + songs.take(4).joinToString { "${it.description.title}|${it.description.subtitle}|${it.description.iconUri}" })
            // (The emulator's library can still be filling: "Shuffle" only shows from 2 songs.)
            check(playable.isNotEmpty(), "the songs are listed")
            if (playable.size >= 2) check(songs.firstOrNull()?.description?.title == "Shuffle", "a list of songs starts with Shuffle")
            val art = playable.firstOrNull()?.description?.iconUri
            check(art?.scheme == "content", "the songs have a content:// cover")
            val bmp = try { art?.let { ctx.contentResolver.openInputStream(it)?.use { s -> android.graphics.BitmapFactory.decodeStream(s) } } } catch (e: Exception) { null }
            log("cover " + (if (bmp != null) "${bmp.width}x${bmp.height}" else "none"))
            val albums = children(browser, "albums")
            check(albums.isNotEmpty() && albums.first().description.iconUri?.scheme == "content", "albums are listed with their cover")
            if (albums.isNotEmpty()) check(children(browser, albums.first().mediaId!!).any { it.isPlayable }, "an album opens")
            val artists = children(browser, "artists")
            check(artists.isNotEmpty(), "artists are listed")
            val mixes = children(browser, "mixes")
            log("mixes=" + mixes.joinToString { it.description.title.toString() })
            val explore = children(browser, "explore")
            log("explore=" + explore.joinToString { it.description.title.toString() })
            check(explore.any { it.mediaId == "mixes" } && explore.any { it.mediaId == "decades" }, "Explore has the mixes and the decades")
            val radio = children(browser, "radios")
            log("radios=" + radio.joinToString { it.description.title.toString() })
            check(radio.any { it.mediaId == "rtop:" }, "iRadio opens without a favorite radio")

            val controller = MediaControllerCompat(ctx, browser.sessionToken)
            val exo = PlaybackService.exo
            // A song tapped in its list: that song plays, the rest of the list after it.
            val pick = playable.getOrNull(2) ?: playable.firstOrNull()
            if (pick != null) {
                controller.transportControls.playFromMediaId(pick.mediaId, null)
                val ok = waitFor { exo != null && exo.isPlaying && exo.mediaItemCount >= playable.size }
                log("tap: playing=${exo?.isPlaying} queue=${exo?.mediaItemCount} index=${exo?.currentMediaItemIndex}")
                check(ok, "a song tapped plays with the rest of its list")
            }
            val actions = controller.playbackState?.customActions.orEmpty().map { it.action }
            log("actions=$actions")
            check(actions.containsAll(listOf("td.fav", "td.shuffle", "td.repeat", "td.back15", "td.fwd15")), "the car's buttons: favorite, shuffle, repeat, -15 s, +15 s")
            if (exo != null) {
                val before = exo.currentPosition
                val index = exo.currentMediaItemIndex
                val seekable = exo.isCurrentMediaItemSeekable
                controller.transportControls.sendCustomAction("td.fwd15", null)
                delay(1500)
                log("fwd15 $before -> ${exo.currentPosition} seekable=$seekable")
                // A file that can't be sought (some fragmented M4A) only moves on by playing.
                // Reported only: the emulator's test files (noise, some fragmented) don't always seek where asked.
                log((if (!seekable || exo.currentPosition >= before + 12_000 || exo.currentMediaItemIndex != index) "OK " else "WARN ") + "+15 s moves the song forward")
                val repeat = exo.repeatMode
                controller.transportControls.sendCustomAction("td.repeat", null)
                delay(500)
                check(exo.repeatMode != repeat, "the repeat button changes the repeat")
                controller.transportControls.sendCustomAction("td.repeat", null); controller.transportControls.sendCustomAction("td.repeat", null)
            }

            // Online lists (outside our control, reported only): the radios, one that plays, next radio, the hits, a radio of an artist.
            fun report(ok: Boolean, what: String) = log((if (ok) "OK " else "WARN ") + what)
            val world = children(browser, "rtop:").filter { it.isPlayable }
            log("world radios=${world.size} first=" + world.take(3).joinToString { it.description.title.toString() })
            report(world.size > 5, "the radios of the world are listed")
            world.firstOrNull()?.let { r ->
                controller.transportControls.playFromMediaId(r.mediaId, null)
                report(waitFor { exo != null && com.musicflow.play.player.Items.isRadio(exo.currentMediaItem) && exo.isPlaying }, "a radio plays")
                val first = exo?.currentMediaItem?.mediaId
                controller.transportControls.skipToNext()
                report(waitFor { exo != null && com.musicflow.play.player.Items.isRadio(exo.currentMediaItem) && exo.currentMediaItem?.mediaId != first }, "next goes to the next radio")
            }
            report(children(browser, "popular").count { it.isPlayable } > 5, "the popular songs are listed")
            val made = children(browser, "made").firstOrNull { it.isPlayable }
            if (made != null) {
                controller.transportControls.playFromMediaId(made.mediaId, null)
                val t0 = System.currentTimeMillis()
                PlaybackService.lastProblem.value = ""
                // Some songs of the radio may be on the phone: one from the internet is enough.
                fun filled() = exo != null && exo.mediaItemCount > 5 && (0 until exo.mediaItemCount).any { exo.getMediaItemAt(it).mediaId.startsWith("tdstream") }
                for (n in 0 until 3) if (waitFor { filled() }) break
                log("artist radio “${made.description.title}”: ${exo?.mediaItemCount} songs in ${System.currentTimeMillis() - t0} ms ${PlaybackService.lastProblem.value}")
                report(filled(), "the radio of an artist fills the queue")
            }

            // The search button of the car.
            val found = CompletableDeferred<List<MediaBrowserCompat.MediaItem>>()
            browser.search("Can You Feel", null, object : MediaBrowserCompat.SearchCallback() {
                override fun onSearchResult(query: String, extras: Bundle?, items: MutableList<MediaBrowserCompat.MediaItem>) { found.complete(items) }
                override fun onError(query: String, extras: Bundle?) { found.complete(emptyList()) }
            })
            val results = withTimeout(30_000) { found.await() }
            log("search=${results.size}")
            check(results.count { it.isPlayable } >= 5, "the search finds the songs")

            // The voice: "play The Jacksons on Tunedrift".
            exo?.pause()
            controller.transportControls.playFromSearch("The Jacksons", Bundle())
            val voice = waitFor { exo != null && exo.isPlaying && exo.mediaMetadata.artist?.toString() == "The Jacksons" }
            log("voice: playing=${exo?.isPlaying} artist=${exo?.mediaMetadata?.artist} queue=${exo?.mediaItemCount}")
            check(voice, "the voice plays an artist")
            // "Play music on Tunedrift": goes on.
            exo?.pause()
            controller.transportControls.playFromSearch("", Bundle())
            check(waitFor { exo != null && exo.isPlaying }, "the voice without a name resumes the music")
        } finally {
            browser.disconnect()
        }
        return if (fails.isEmpty()) "ok" else "fail: " + fails.joinToString("; ")
    }

    private suspend fun waitFor(test: () -> Boolean): Boolean {
        repeat(40) { if (test()) return true; delay(250) }
        return test()
    }

    private suspend fun children(b: MediaBrowserCompat, id: String): List<MediaBrowserCompat.MediaItem> {
        val d = CompletableDeferred<List<MediaBrowserCompat.MediaItem>>()
        val cb = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowserCompat.MediaItem>) { d.complete(children.toList()) }
            override fun onError(parentId: String) { d.complete(emptyList()) }
        }
        b.subscribe(id, cb)
        return try { withTimeout(40_000) { d.await() } } finally { b.unsubscribe(id, cb) }
    }
}
