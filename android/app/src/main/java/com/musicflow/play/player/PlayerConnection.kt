package com.musicflow.play.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.musicflow.play.PlaybackService
import com.musicflow.play.PlayerWidget
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class PlayerState(
    val uri: String = "",
    val queue: List<String> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    /** The order the songs will play in (with shuffle on, not the queue's order). */
    val order: List<Int> = emptyList(),
)

/** The screens' link to the player service (a MediaController): state as a flow, and every command. */
class PlayerConnection(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var connecting: CompletableDeferred<MediaController>? = null
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> get() = _state

    val position: Long get() = controller?.currentPosition ?: 0L
    val buffered: Long get() = controller?.bufferedPosition ?: 0L

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh(
            events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION))
    }

    fun connect() {
        if (controller != null || connecting != null) return
        val d = CompletableDeferred<MediaController>()
        connecting = d
        val future = MediaController.Builder(ctx, SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java)))
            // The player service was stopped (by Android, or after a long pause): the link is dropped, and the next
            // tap connects again (before, every button did nothing until the app was restarted).
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) {
                    if (controller === c) { controller = null; connecting = null }
                }
            })
            .buildAsync()
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(listener)
                refresh()
                d.complete(c)
            } catch (e: Exception) {
                connecting = null
                d.completeExceptionally(e)
            }
        }, MoreExecutors.directExecutor())
    }

    private fun withPlayer(block: (MediaController) -> Unit) {
        controller?.let { c ->
            if (c.isConnected) { block(c); return }
            controller = null; connecting = null
            try { c.release() } catch (e: Exception) { }
        }
        connect()
        scope.launch { try { block(connecting!!.await()) } catch (e: Exception) { } }
    }

    /**
     * [lists]: the queue or its order may have changed. Most events (play, pause, loading…) change neither, and
     * reading a queue of thousands of songs again at each of them took time on every one.
     */
    private fun refresh(lists: Boolean = true) {
        val c = controller ?: return
        val n = c.mediaItemCount
        val old = _state.value
        val same = !lists && old.queue.size == n
        val queue = if (same) old.queue else List(n) { c.getMediaItemAt(it).mediaId }
        val order = if (same) old.order else ArrayList<Int>().also { order ->
            val tl = c.currentTimeline
            if (!tl.isEmpty) {
                var i = tl.getFirstWindowIndex(c.shuffleModeEnabled)
                var guard = 0
                while (i != androidx.media3.common.C.INDEX_UNSET && guard++ < n) {
                    order.add(i)
                    i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
                }
            }
        }
        _state.value = PlayerState(
            uri = c.currentMediaItem?.mediaId.orEmpty(),
            queue = queue,
            index = c.currentMediaItemIndex,
            playing = c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING),
            buffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = c.duration.takeIf { it > 0 } ?: 0L,
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
            speed = c.playbackParameters.speed,
            order = order,
        )
        val lib = Td.repo.library.value
        val pos = order.indexOf(c.currentMediaItemIndex)
        PlayerWidget.upNext = if (pos >= 0) (pos + 1 until minOf(pos + 4, order.size)).map { order[it] }.mapNotNull { lib.byUri[queue[it]] }.map { "${it.title} · ${it.artist}" } else emptyList()
    }

    // ---- Commands ----

    fun play(songs: List<Song>, start: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        // A new list chosen while muted: the sound comes back (else it looks like nothing plays).
        if (muted.value) setMuted(false)
        building?.cancel()
        // A long list is prepared aside: thousands of songs made here froze the screen for a moment at each tap.
        if (songs.size > 200) building = scope.launch {
            val items = kotlinx.coroutines.withContext(Dispatchers.Default) { songs.map { Items.of(it) } }
            startList(songs, items, start, shuffle)
        } else startList(songs, songs.map { Items.of(it) }, start, shuffle)
    }

    /** The long list being prepared (see [play]): something else chosen meanwhile takes its place. */
    private var building: kotlinx.coroutines.Job? = null

    private fun startList(songs: List<Song>, items: List<MediaItem>, start: Int, shuffle: Boolean) {
        withPlayer { c ->
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle && start == 0) firstOfShuffle(songs) else start.coerceIn(0, songs.lastIndex)
            c.setMediaItems(items, first, 0L)
            c.prepare()
            c.play()
        }
    }

    /** Smart shuffle: the first song is one not heard in the last day, when there is one. */
    private fun firstOfShuffle(songs: List<Song>): Int {
        if (!Td.prefs.smartShuffle.value) return songs.indices.random()
        val day = System.currentTimeMillis() - 24 * 3600_000L
        return songs.indices.filter { songs[it].lastPlayedMs < day }.ifEmpty { songs.indices.toList() }.random()
    }

    /** A file opened from another app ("Open with"), maybe not in the library. */
    fun playUri(uri: android.net.Uri, title: String = "", artist: String = "", album: String = "") = withPlayer { c ->
        building?.cancel()
        val item = androidx.media3.common.MediaItem.Builder().setMediaId(uri.toString()).setUri(uri)
            .setRequestMetadata(androidx.media3.common.MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
                .setTitle(title.ifBlank { uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') })
                .setArtist(artist.ifBlank { null }).setAlbumTitle(album.ifBlank { null }).build())
            .build()
        c.setMediaItem(item); c.prepare(); c.play()
    }

    /** Covers of the songs played from the internet (by their address): shown by the player screens. */
    val streamCovers get() = com.musicflow.play.media.Artwork.streamCovers
    /** Their length in seconds (to find their lyrics), by their address. */
    val streamSeconds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** The cover found online of a song that is not a file of the phone ("" if none). */
    fun webCover(uri: String): String = streamCovers[uri] ?: com.musicflow.play.online.Remote.parse(uri)?.cover.orEmpty()

    /** A song played from the internet without downloading it (the sound's address, with its info and cover). */
    fun playStream(url: String, title: String, artist: String, album: String, cover: String, durationSec: Int = 0) = withPlayer { c ->
        building?.cancel()
        if (cover.isNotEmpty()) streamCovers[url] = cover
        if (durationSec > 0) streamSeconds[url] = durationSec
        val uri = android.net.Uri.parse(url)
        val item = androidx.media3.common.MediaItem.Builder().setMediaId(url).setUri(uri)
            .setRequestMetadata(androidx.media3.common.MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(title).setArtist(artist)
                .setAlbumTitle(album.ifEmpty { null }).setArtworkUri(cover.takeIf { it.isNotEmpty() }?.let { android.net.Uri.parse(it) })
                .setMediaType(androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(android.os.Bundle().apply { putString(Items.EXTRA_URI, url) }).build())
            .build()
        c.setMediaItem(item); c.prepare(); c.play()
    }

    /** A live radio of iRadio: played by the same player (notification, lock screen, Android Auto). */
    fun playRadio(s: com.musicflow.play.online.Radios.Station) {
        if (muted.value) setMuted(false)
        withPlayer { c ->
            building?.cancel()
            if (s.favicon.isNotEmpty()) streamCovers[s.url] = s.favicon
            c.shuffleModeEnabled = false
            c.setMediaItem(Items.radio(s)); c.prepare(); c.play()
        }
    }

    fun playNext(songs: List<Song>) = withPlayer { c ->
        if (c.mediaItemCount == 0) { play(songs); return@withPlayer }
        c.addMediaItems(c.currentMediaItemIndex + 1, songs.map { Items.of(it) })
    }

    fun addToQueue(songs: List<Song>) = withPlayer { c ->
        if (c.mediaItemCount == 0) { play(songs); return@withPlayer }
        c.addMediaItems(songs.map { Items.of(it) })
    }

    fun toggle() = withPlayer { c ->
        if (c.isPlaying) c.pause() else {
            if (c.mediaItemCount == 0) {
                val all = Td.repo.library.value.songs
                if (all.isNotEmpty()) play(all, 0, true)
            } else {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekTo(0, 0)
                c.play()
            }
        }
    }

    fun pause() = withPlayer { it.pause() }
    /** A player stopped by an error does nothing until it is prepared again: the song chosen then must play. */
    private fun awake(c: MediaController) { if (c.playbackState == Player.STATE_IDLE && c.mediaItemCount > 0) c.prepare() }
    fun next() = withPlayer { it.seekToNextMediaItem(); awake(it) }
    fun previous() = withPlayer { if (it.currentPosition > 4000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem(); awake(it) }
    /** The song before, whatever the position (the cover swiped: the one seen coming is the one that plays). */
    fun previousSong() = withPlayer { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0); awake(it) }
    fun seekTo(ms: Long) = withPlayer { it.seekTo(ms.coerceAtLeast(0)) }
    fun seekBy(ms: Long) = withPlayer { it.seekTo((it.currentPosition + ms).coerceIn(0, maxOf(0, it.duration))) }
    fun jumpTo(index: Int) = withPlayer { if (index in 0 until it.mediaItemCount) { it.seekTo(index, 0); awake(it); it.play() } }
    fun setShuffle(on: Boolean) = withPlayer { it.shuffleModeEnabled = on }
    fun cycleRepeat() = withPlayer { it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
    fun removeAt(index: Int) = withPlayer { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) }
    fun move(from: Int, to: Int) = withPlayer { if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount) it.moveMediaItem(from, to) }
    fun clearQueue() = withPlayer { c ->
        val i = c.currentMediaItemIndex
        if (i < 0) return@withPlayer
        if (i + 1 < c.mediaItemCount) c.removeMediaItems(i + 1, c.mediaItemCount)
        if (i > 0) c.removeMediaItems(0, i)
    }
    fun setSpeed(speed: Float) = withPlayer { it.setPlaybackSpeed(speed); Td.prefs.speed.value = speed }

    /** Tone in half steps (-6 … +6); the speed does not change. */
    fun setPitch(halfSteps: Int) = withPlayer { c ->
        val st = halfSteps.coerceIn(-6, 6)
        Td.prefs.pitch.value = st
        c.playbackParameters = androidx.media3.common.PlaybackParameters(c.playbackParameters.speed, pitchOf(st))
    }

    /** Mute: the song goes on without sound (the button turns it back on). */
    val muted = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun setMuted(on: Boolean) { muted.value = on; Td.sound.muted = on; Td.sound.changed() }

    /** Karaoke: the voice in the middle of the mix is lowered, the music stays. */
    val karaoke = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun setKaraoke(on: Boolean) { karaoke.value = on; Td.sound.karaoke = on; Td.sound.changed() }
    fun stop() = withPlayer { it.pause(); it.clearMediaItems() }
    fun currentItem(): MediaItem? = controller?.currentMediaItem
}
