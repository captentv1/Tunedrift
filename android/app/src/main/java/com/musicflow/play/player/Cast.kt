package com.musicflow.play.player

import android.content.Context
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.musicflow.play.Td
import com.musicflow.play.online.FriendLink
import com.musicflow.play.online.Remote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Chromecast and TVs with Google Cast: the default receiver of Google, nothing to install on the TV. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build()
    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Cast to a TV or a speaker: the queue (from the song playing) goes to the Cast device. The songs of the phone are
 * served on the Wi-Fi by the same small server as "send to a friend" ([FriendLink]); the songs online are given by
 * their address. The phone's player pauses, and takes over again (paused) when the casting ends.
 * Without Google Play services (or on a phone without them), [supported] stays false and nothing is shown.
 */
object Cast {
    class Device(val id: String, val name: String, val route: MediaRouter.RouteInfo)

    /** The name of the device playing, or null. */
    val device = MutableStateFlow<String?>(null)
    val playing = MutableStateFlow(false)
    val title = MutableStateFlow("")
    val devices = MutableStateFlow<List<Device>>(emptyList())
    val error = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var context: CastContext? = null
    private var player: CastPlayer? = null
    private var selector: MediaRouteSelector? = null
    private var app: Context? = null

    val supported: Boolean get() = context != null

    /** On the main thread, once (the app's start). */
    fun init(ctx: Context) {
        if (context != null) return
        try {
            val c = CastContext.getSharedInstance(ctx.applicationContext)
            context = c; app = ctx.applicationContext
            selector = c.mergedSelector
            val p = CastPlayer(c)
            player = p
            p.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playing.value = player.isPlaying
                    title.value = player.mediaMetadata.title?.toString().orEmpty()
                }
            })
            p.setSessionAvailabilityListener(object : SessionAvailabilityListener {
                override fun onCastSessionAvailable() { start() }
                override fun onCastSessionUnavailable() { ended() }
            })
        } catch (e: Throwable) { context = null }
    }

    private val callback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh(router)
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh(router)
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh(router)
    }

    private fun refresh(router: MediaRouter) {
        val sel = selector ?: return
        devices.value = router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(sel) }.map { Device(it.id, it.name, it) }
    }

    /** Looks for the devices while the Cast window is open. */
    fun discover(on: Boolean) {
        val a = app ?: return; val sel = selector ?: return
        val router = try { MediaRouter.getInstance(a) } catch (e: Throwable) { return }
        if (on) { router.addCallback(sel, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN); refresh(router) }
        else router.removeCallback(callback)
    }

    fun connect(d: Device) { error.value = null; try { d.route.select() } catch (e: Throwable) { error.value = "Could not connect to ${d.name}." } }

    fun stop() { try { context?.sessionManager?.endCurrentSession(true) } catch (e: Throwable) { } }
    fun toggle() { player?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun next() { player?.seekToNextMediaItem() }
    fun previous() { player?.seekToPreviousMediaItem() }

    /** The queue, from the song playing, goes to the device. */
    private fun start() {
        val a = app ?: return; val p = player ?: return
        device.value = try { context?.sessionManager?.currentCastSession?.castDevice?.friendlyName } catch (e: Throwable) { null } ?: "TV"
        val ps = Td.player.state.value
        val at = Td.player.position
        Td.player.pause()
        scope.launch {
            val lib = Td.repo.library.value
            val uris = ps.queue.drop(ps.index.coerceAtLeast(0)).take(50)
            val local = uris.mapNotNull { lib.byUri[it] }.filter { it.path.isNotEmpty() }
            if (local.isNotEmpty()) try { FriendLink.start(a, "Cast", local) } catch (e: Exception) { error.value = e.message }
            val items = uris.map { u ->
                async(Dispatchers.IO) {
                    val s = lib.byUri[u]
                    val r = Remote.parse(u)
                    val url = when {
                        s != null && s.path.isNotEmpty() -> FriendLink.urlOf(s.uri)
                        r != null -> try { Remote.streamUrl(r) } catch (e: Exception) { null }
                        else -> null
                    } ?: return@async null
                    val cover = when {
                        s != null && s.path.isNotEmpty() -> FriendLink.coverOf(s.uri)
                        r != null -> r.cover
                        else -> ""
                    }
                    val mime = when {
                        s != null -> s.mime.ifEmpty { "audio/mpeg" }
                        "mime=audio%2Fwebm" in url || "mime=audio/webm" in url -> "audio/webm"
                        else -> "audio/mp4"
                    }
                    MediaItem.Builder().setUri(url).setMimeType(mime).setMediaId(u).setMediaMetadata(
                        MediaMetadata.Builder().setTitle(s?.title ?: r?.title).setArtist(s?.artist ?: r?.artist)
                            .setArtworkUri(cover?.takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) })
                            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()
                }
            }.awaitAll()
            val first = items.firstOrNull()
            val list = items.filterNotNull()
            if (list.isEmpty()) { error.value = "Nothing to cast: connect to Wi-Fi."; stop(); return@launch }
            p.setMediaItems(list, 0, if (first != null) at else 0L)
            p.playWhenReady = true
        }
    }

    private fun ended() {
        device.value = null; playing.value = false; title.value = ""
        FriendLink.stop()
    }
}
