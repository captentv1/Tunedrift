package com.musicflow.play.player

import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.musicflow.play.audio.VoiceSplit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The player's side of the AI karaoke (see [VoiceSplit]): the playing song and the next ones are prepared, the
 * player reads the song without its voice (or its voice alone) once it is ready, and the song as it is when the
 * karaoke is turned off. The song goes on from the same second when it is swapped.
 */
class KaraokeSwap(private val player: ExoPlayer, private val scope: CoroutineScope, private val busy: () -> Boolean) {
    /** What the player last opened for each song: "" for the song itself, else the separated file. */
    private val opened = ConcurrentHashMap<String, String>()

    /** For the player's data source: the file to read instead of [uri], or null. Remembers the choice. */
    fun resolve(uri: Uri): Uri? {
        val id = uri.toString()
        val to = VoiceSplit.redirect(id)
        opened[id] = to?.toString().orEmpty()
        return to
    }

    fun start() {
        scope.launch {
            combine(VoiceSplit.mode, VoiceSplit.ready) { m, _ -> m }.collect { songChanged() }
        }
    }

    /** A new song (or the mode or a song's parts changed): prepare what comes, and swap the playing one if needed. */
    fun songChanged() {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        if (VoiceSplit.mode.value != VoiceSplit.OFF) VoiceSplit.want(listOf(id) + next(2))
        if (!VoiceSplit.canSplit(id) || busy()) return
        val want = VoiceSplit.redirect(id)?.toString().orEmpty()
        val had = opened[id] ?: return  // not opened yet: it will be opened the right way
        if (had == want) return
        val i = player.currentMediaItemIndex
        val at = player.currentPosition
        // A new cache key makes the player open the song again (through resolve), the rest of the queue is untouched.
        // A new tag alone was not enough: the player then only updated the song's info in place and went on reading
        // the same file, so the voice was never removed (3.5.1.0).
        player.replaceMediaItem(i, item.buildUpon().setCustomCacheKey("karaoke-" + System.nanoTime()).setTag(System.nanoTime()).build())
        player.seekTo(i, at)
    }

    private fun next(count: Int): List<String> {
        val tl = player.currentTimeline
        if (tl.isEmpty) return emptyList()
        val out = ArrayList<String>()
        var i = player.currentMediaItemIndex
        repeat(count) {
            i = tl.getNextWindowIndex(i, if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else player.repeatMode, player.shuffleModeEnabled)
            if (i < 0 || i >= player.mediaItemCount) return out
            out += player.getMediaItemAt(i).mediaId
        }
        return out
    }
}
