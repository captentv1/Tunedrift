package com.musicflow.play

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.musicflow.play.audio.SoundProcessor
import com.musicflow.play.auto.AutoLibrary
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.player.Items
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The music plays here, with Android's own player (Media3 / ExoPlayer) in a media service: it goes on with the
 * screen off or the app closed, and Android sees Tunedrift as a music app (notification, lock screen, headset
 * and Bluetooth buttons, Android Auto, "resume" after a restart).
 */
class PlaybackService : MediaLibraryService() {
    companion object {
        const val ACTION_COMMAND = "com.musicflow.play.COMMAND"
        const val EXTRA_COMMAND = "command"
        private const val CMD_FAV = "td.fav"
        private const val CMD_SHUFFLE = "td.shuffle"
        private const val CMD_REPEAT = "td.repeat"
        private const val CMD_BACK = "td.back15"
        private const val CMD_FWD = "td.fwd15"
        /** Same id and channel as the player's notification (Media3's defaults): its own replaces the simple one. */
        private const val HOLD_ID = 1001
        private const val HOLD_CHANNEL = "default_channel_id"

        // What the widgets show.
        @Volatile var running = false
        @Volatile var playing = false
        @Volatile var title = ""
        @Volatile var artist = ""
        @Volatile var uri = ""
        @Volatile var shuffle = false
        @Volatile var repeat = "off"
        @Volatile var positionMs = 0L
        /** Over 10 minutes: a podcast, a mix, an audiobook (its place is kept). */
        const val LONG_MS = 10 * 60_000L
        @Volatile var durationMs = 0L
        /** The player itself (same process, main thread only): the exact position, for the lyrics. */
        @Volatile var exo: ExoPlayer? = null
        /** The last song that could not be played, and why (shown in the app). */
        val lastProblem = MutableStateFlow("")
        /** A radio of iRadio that could not be played, said simply (shown once by the app, then emptied). */
        val radioProblem = MutableStateFlow("")

        /** Sleep timer: the time (ms) the music stops, 0 = off; -1 = at the end of the song. */
        val sleepAt = MutableStateFlow(0L)
    }

    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var countedUri = ""
    private var errorsInARow = 0
    /** The song that hit errors, and how many times (see onPlayerError). */
    private var failing = ""
    private var stage = 0
    private lateinit var crossfade: com.musicflow.play.player.Crossfade
    private lateinit var headset: com.musicflow.play.player.HeadsetResume
    private lateinit var flip: com.musicflow.play.player.FlipPause

    override fun onCreate() {
        super.onCreate()
        Td.init(this)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    // "Skip silences" only jumps over real silence (below about -50 dB, at least 1.5 s): quiet intros
                    // (a voice, birds, a gong fading) are no longer cut into pieces or repeated, and the lyrics stay
                    // in time. (Android's default treats everything below -30 dB as silence.)
                    .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(
                        arrayOf(SoundProcessor(Td.sound, Td.meter)),
                        androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor(1_500_000L, 0.2f, 500_000L, 0, 100.toShort()),
                        androidx.media3.common.audio.SonicAudioProcessor()))
                    .setEnableFloatOutput(false)
                    // A deeper sound buffer (0.5 to 1.5 s instead of 0.25 to 0.75 s): when a song starts, the phone is busy
                    // (cover, colors, widgets, lyrics), and big files (FLAC, hi-res) must never run dry in the first seconds.
                    .setAudioTrackBufferSizeProvider(androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(500_000).setMaxPcmBufferDurationUs(1_500_000).setPcmBufferMultiplicationFactor(6).build())
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }.setEnableDecoderFallback(true)
        // A bigger buffer than the default for local files: the sound never stops when the phone is busy. The music
        // starts once one second of sound is ready (no wait when a song is started).
        com.musicflow.play.player.TimeShift.init(cacheDir)
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_000, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        // MP3s without a proper length header (many downloaded files): their length and seeking are computed from the
        // file, so a song does not stop early or play from the wrong place after the songs before it.
        val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
            .setMp3ExtractorFlags(androidx.media3.extractor.mp3.Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        player = ExoPlayer.Builder(this, renderers)
            // Live radios go through TimeShift: their sound is kept, so they can go back 15 s and come back live.
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(com.musicflow.play.player.TimeShift.factory(streams()), extractors))
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(Td.prefs.pauseOnDisconnect.value)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSkipSilenceEnabled(Td.prefs.skipSilence.value)
            .build()
        player.shuffleModeEnabled = Td.prefs.shuffle.value
        player.repeatMode = Td.prefs.repeat.value
        player.playbackParameters = androidx.media3.common.PlaybackParameters(Td.prefs.speed.value.coerceIn(0.5f, 2f), com.musicflow.play.player.pitchOf(Td.prefs.pitch.value))
        player.addListener(listener)
        exo = player
        playbackExtras()

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "now"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // The system's media controls (quick settings, lock screen), Android Auto and headphones see AlwaysNext: the
        // "next" button is always there, even on the last song of the queue (it goes back to the first one).
        session = MediaLibrarySession.Builder(this, AlwaysNext(player, ::stepRadio), callback)
            .setSessionActivity(open)
            .setBitmapLoader(CoverLoader(this))
            .build()
        // Added at once, not only when the app's screen connects: started from a widget with the app closed, Android's
        // player notification did not show (the music played with no notification).
        session?.let { addSession(it) }
        setMediaNotificationProvider(PhoneNotification(this).apply { setSmallIcon(R.drawable.ic_stat_note) })
        updateButtons()
        restoreQueue()
        // Once: the songs downloaded by an older version are checked, the fragmented ones rewritten (see Remux).
        if (!Td.prefs.sp.getBoolean("repaired_downloads_v2", false)) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val n = com.musicflow.play.media.Remux.repairDownloads(this@PlaybackService)
            Td.prefs.sp.edit().putBoolean("repaired_downloads_v2", true).apply()
            if (n > 0) Td.repo.scanNow()
        }
        running = true
        tick()
        PlayerWidget.draw(this)
    }

    /**
     * Settings → Playback and Sound that act on the player itself: crossfade, resume on headphones, and the ones
     * that apply at once when changed (skip silences, pause when headphones are unplugged).
     */
    private fun playbackExtras() {
        crossfade = com.musicflow.play.player.Crossfade(this, player, scope, androidx.media3.exoplayer.source.DefaultMediaSourceFactory(streams()))
        headset = com.musicflow.play.player.HeadsetResume(this, player).also { it.start() }
        flip = com.musicflow.play.player.FlipPause(this, player).also { it.start() }
        scope.launch { Td.prefs.flipToPause.state.collect { flip.update() } }
        // Battery very low (not charging): the music fades out once, to keep enough to call. Settings → Playback.
        try { registerReceiver(battery, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (e: Exception) { }
        // Often only while music plays with a fade or DJ transitions on: else once a second (the phone can rest).
        scope.launch {
            while (isActive) {
                crossfade.tick()
                val on = player.isPlaying && (Td.prefs.crossfadeSec.value > 0 || Td.prefs.djMix.value)
                delay(if (on) 100 else 1000)
            }
        }
        karaoke = com.musicflow.play.player.KaraokeSwap(player, scope) { crossfade.busy }.also { it.start() }
        scope.launch { Td.prefs.skipSilence.state.collect { player.skipSilenceEnabled = it } }
        scope.launch { Td.prefs.pauseOnDisconnect.state.collect { player.setHandleAudioBecomingNoisy(it) } }
    }

    private lateinit var karaoke: com.musicflow.play.player.KaraokeSwap

    private var batteryPaused = false
    private val battery = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val charging = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (level < 0) return
            val pct = level * 100 / scale
            val limit = Td.prefs.batteryPause.value
            if (charging || pct > limit) { batteryPaused = false; return }
            if (limit > 0 && !batteryPaused && player.isPlaying) {
                batteryPaused = true
                lastProblem.value = "Paused: battery at $pct %"
                fadeOutAndPause()
            }
        }
    }

    /**
     * Files of the phone as before; the songs of imported playlists that are not downloaded ("tdstream://…") are
     * looked for online when the player reaches them, then played from there (see StreamSource).
     */
    private fun streams(): androidx.media3.datasource.DataSource.Factory =
        com.musicflow.play.player.StreamSource.Factory(androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(this)) { spec ->
            val t = com.musicflow.play.online.Remote.parse(spec.uri.toString())
            // AI karaoke: the song without its voice (or its voice alone), once it is ready.
            val split = if (t == null && ::karaoke.isInitialized) karaoke.resolve(spec.uri) else null
            val pc = t?.let { com.musicflow.play.online.Remote.direct(it) }
            if (split != null) spec.withUri(split) else if (pc != null) spec.withUri(android.net.Uri.parse(pc)) else spec
        })

    /** A song of the saved queue: a file of the library, or a song of an imported playlist. */
    private fun itemOf(lib: Library, uri: String): MediaItem? =
        lib.byUri[uri]?.let { Items.of(it) } ?: com.musicflow.play.online.Remote.parse(uri)?.let { Items.of(it.asSong()) }

    /** The next songs to play from the internet are looked for now: no wait when the player reaches them. */
    private var nextJob: kotlinx.coroutines.Job? = null
    private fun prefetchNext() {
        nextJob?.cancel()
        val i = player.currentMediaItemIndex
        if (i < 0 || !com.musicflow.play.online.Online.supported) return
        val next = (1..2).mapNotNull { d ->
            val n = player.currentTimeline.let { tl -> if (tl.isEmpty) -1 else (0 until d).fold(i) { a, _ -> if (a < 0) a else tl.getNextWindowIndex(a, player.repeatMode, player.shuffleModeEnabled) } }
            if (n < 0 || n >= player.mediaItemCount) null else com.musicflow.play.online.Remote.parse(player.getMediaItemAt(n).mediaId)
        }
        if (next.isNotEmpty()) nextJob = scope.launch {
            // The song just chosen first: the next ones wait until it plays (10 seconds at most).
            for (n in 0 until 100) { if (player.isPlaying) break; delay(100) }
            withContext(Dispatchers.IO) { for (t in next) com.musicflow.play.online.Remote.ready(t) }
        }
    }

    // ---- The queue is kept, so the music resumes where it was ----

    private fun restoreQueue() {
        if (player.mediaItemCount > 0) return
        scope.launch {
            val lib = waitForLibrary()
            val uris = Td.prefs.lastQueue.value.split('\n').filter { it.isNotBlank() }
            val saved = Td.prefs.lastIndex.value
            val items = ArrayList<MediaItem>()
            var idx = 0
            // A song deleted since: the index is counted among the songs still there, so the right one comes back.
            for ((i, u) in uris.withIndex()) {
                val mi = itemOf(lib, u) ?: continue
                if (i <= saved) idx = items.size
                items.add(mi)
            }
            if (items.isNotEmpty() && player.mediaItemCount == 0) {
                player.setMediaItems(items, idx, Td.prefs.lastPosition.value)
                player.prepare()
            }
        }
    }

    private suspend fun waitForLibrary(): Library {
        repeat(40) {
            val l = Td.repo.library.value
            if (l.songs.isNotEmpty() || Td.repo.loaded.value) return l
            delay(100)
        }
        return Td.repo.library.value
    }

    private fun saveQueue() {
        val n = player.mediaItemCount
        if (n == 0) return
        // Songs played from the internet are not kept: their address only works a few hours. The index is counted
        // among the songs kept, so the right song comes back.
        val cur = player.currentMediaItemIndex
        val kept = ArrayList<String>()
        var idx = 0
        // 3000 songs at most, around the one playing (it was always the first 3000: further in a very long queue, another
        // song came back).
        val from = (cur - 1000).coerceIn(0, maxOf(0, n - 3000))
        for (i in from until minOf(n, from + 3000)) {
            val id = player.getMediaItemAt(i).mediaId
            if (isStream(id)) continue
            if (i <= cur) idx = kept.size
            kept.add(id)
        }
        if (kept.isEmpty()) return
        val onStream = isStream(player.currentMediaItem?.mediaId.orEmpty())
        Td.prefs.lastQueue.value = kept.joinToString("\n")
        Td.prefs.lastIndex.value = idx
        Td.prefs.lastPosition.value = if (onStream) 0L else player.currentPosition
    }

    private fun isStream(id: String) = id.startsWith("http://") || id.startsWith("https://")

    /**
     * A song played from the internet whose address stopped working (it expires after a few hours, after a long
     * pause for instance): a fresh address is asked, and the song goes on where it was.
     */
    private var refreshing = ""
    private val refreshes = HashMap<String, Int>()
    private fun refreshStream(at: Long): Boolean {
        val item = player.currentMediaItem ?: return false
        val id = item.mediaId
        // A live radio (iRadio) keeps its address: there is no song to look for again.
        if (Items.isRadio(item)) return false
        if (!isStream(id) || refreshing == id) return false
        val md = item.mediaMetadata
        val title = md.title?.toString().orEmpty()
        val artist = md.artist?.toString().orEmpty()
        if (title.isEmpty()) return false
        // Twice at most for a song: a song that fails with a fresh address has another problem.
        val tries = refreshes.merge("$artist|$title", 1, Int::plus) ?: 1
        if (tries > 2) return false
        refreshing = id
        val index = player.currentMediaItemIndex
        val wasPlaying = player.playWhenReady
        scope.launch {
            try {
                com.musicflow.play.online.Online.forgetStream(title, artist)
                val sec = Td.player.streamSeconds[id] ?: 0
                val fresh = com.musicflow.play.online.Online.stream(title, artist, sec)
                if (player.currentMediaItemIndex != index || player.currentMediaItem?.mediaId != id) return@launch
                Td.player.streamCovers[id]?.let { Td.player.streamCovers[fresh] = it }
                if (sec > 0) Td.player.streamSeconds[fresh] = sec
                val u = android.net.Uri.parse(fresh)
                val next = item.buildUpon().setMediaId(fresh).setUri(u)
                    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(u).build()).build()
                player.replaceMediaItem(index, next)
                player.seekTo(index, at)
                player.prepare()
                if (wasPlaying) player.play()
                failing = fresh; stage = 0
            } catch (e: Exception) {
                lastProblem.value = "$title: ${e.message ?: "can't be played now"}"
                // Another song was chosen meanwhile: that one goes on.
                if (player.currentMediaItem?.mediaId == id) player.pause()
            } finally { refreshing = "" }
        }
        return true
    }

    /** Once a second: plays counted, sleep timer, saved position. */
    private fun tick() {
        // A-B loop: back to A as soon as the music reaches B (checked often while a loop is on, rarely otherwise).
        scope.launch {
            val ab = com.musicflow.play.player.AbLoop
            var last: Pair<String, com.musicflow.play.player.AbLoop.Loop>? = null
            var turns = 0
            var before: androidx.media3.common.PlaybackParameters? = null
            while (isActive) {
                val l = ab.playing
                if (l != last) { last = l; turns = 0 }
                val here = l != null && player.currentMediaItem?.mediaId == l.first
                // Slower while the loop plays (the voice keeps its pitch), back to normal after.
                val want = if (here) ab.state.value.speed else 1f
                if (here && want != 1f) {
                    if (before == null) before = player.playbackParameters
                    if (player.playbackParameters.speed != want) player.playbackParameters = androidx.media3.common.PlaybackParameters(want, before!!.pitch)
                } else before?.let { player.playbackParameters = androidx.media3.common.PlaybackParameters(Td.prefs.speed.value, com.musicflow.play.player.pitchOf(Td.prefs.pitch.value)); before = null }
                if (here && player.isPlaying && player.currentPosition >= l!!.second.b) {
                    turns++
                    val times = ab.state.value.times
                    if (times > 0 && turns >= times) ab.finished() else player.seekTo(l.second.a)
                }
                delay(if (l != null) 40 else 500)
            }
        }
        scope.launch {
            var n = 0
            var good = 0
            while (isActive) {
                delay(1000)
                n++
                // Five seconds of music: the songs that could not be played before no longer count.
                good = if (player.isPlaying) good + 1 else 0
                if (good >= 5) errorsInARow = 0
                autoplay()
                val item = player.currentMediaItem
                if (item != null && player.isPlaying && countedUri != item.mediaId && player.currentPosition > 15_000) {
                    countedUri = item.mediaId
                    // Songs played from the internet are not in the library: their passing address is not counted
                    // (it filled the statistics with unknown songs).
                    if (!isStream(item.mediaId)) Td.repo.recordPlay(item.mediaId)
                    // A song of a playlist played from the internet, heard often: kept on the phone (Wi-Fi).
                    if (com.musicflow.play.online.Remote.isRemote(item.mediaId)) {
                        val id = item.mediaId
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            delay(1500)
                            com.musicflow.play.online.Online.keepIfLiked(id, Td.db.tracks().meta(id)?.playCount ?: 0)
                        }
                    }
                }
                silenceWatch()
                val at = sleepAt.value
                if (at > 0 && System.currentTimeMillis() >= at) {
                    sleepAt.value = 0L
                    fadeOutAndPause()
                }
                if (n % 10 == 0 && player.isPlaying) Td.prefs.lastPosition.value = player.currentPosition
                // Long tracks: their place is kept (every 5 s), to start again there next time.
                if (n % 5 == 0 && player.isPlaying && player.duration > LONG_MS && Td.prefs.resumeLong.value)
                    Resume.save(player.currentMediaItem?.mediaId.orEmpty(), player.currentPosition, player.duration)
                positionMs = player.currentPosition; durationMs = player.duration.coerceAtLeast(0)
                // The progress bar of the widgets moves while the music plays (only that part is sent).
                if (n % 2 == 0 && player.isPlaying) PlayerWidget.progress(this@PlaybackService)
            }
        }
    }

    // ---- Autoplay ----

    private var autoplayFor = ""
    private var autoplayJob: kotlinx.coroutines.Job? = null

    /**
     * Autoplay: near the end of the last song of the queue, similar songs of the library are added after it, so the
     * music goes on (before the end, for the crossfade and the DJ transitions). Off in "Up next" or Settings →
     * Playback. Not with repeat, "stop at the end of the song", a radio, or a long track (podcast, audiobook).
     */
    private fun autoplay() {
        if (!Td.prefs.autoplay.value || !player.isPlaying || player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF) return
        if (sleepAt.value == -1L) return
        val dur = player.duration
        if (dur <= 0 || dur > LONG_MS || dur - player.currentPosition > 40_000) return
        val here = player.currentMediaItem?.takeIf { !Items.isRadio(it) }?.mediaId ?: return
        if (autoplayJob?.isActive == true || autoplayFor == here) return
        autoplayFor = here
        val n = player.mediaItemCount
        val played = (maxOf(0, n - 60) until n).map { player.getMediaItemAt(it).mediaId }
        // The song playing counts the most, then the ones before it in the queue.
        val seeds = (played.takeLast(5) + here).distinct()
        autoplayJob = scope.launch {
            val lib = Td.repo.library.value
            val more = kotlinx.coroutines.withContext(Dispatchers.Default) { com.musicflow.play.data.Similar.songs(lib, seeds, played.toSet() + here, 15) }
            // Another song or another queue was chosen meanwhile.
            if (more.isEmpty() || player.mediaItemCount != n || player.currentMediaItem?.mediaId != here || player.hasNextMediaItem()) return@launch
            // With shuffle on, the new songs come after everything already played, in their order.
            val order = ArrayList<Int>()
            val tl = player.currentTimeline
            var i = if (tl.isEmpty) C.INDEX_UNSET else tl.getFirstWindowIndex(player.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && order.size < n) { order.add(i); i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled) }
            player.addMediaItems(more.map { Items.of(it) })
            if (player.shuffleModeEnabled && order.size == n) player.setShuffleOrder(
                androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder((order + (n until n + more.size)).toIntArray(), System.nanoTime()))
        }
    }

    // ---- Songs that play without any sound ----

    private var silentOf = ""
    private var silentSec = 0
    private var silentSkips = 0

    /**
     * A song whose time goes on but that has no sound at all (a download or a copy that went wrong): the sound of the
     * file itself is checked once a second (before the equalizer, the effects and "Mute"). Complete silence from its
     * start for 10 seconds, or for 45 seconds in the middle, and the next song plays instead. A song downloaded by
     * Tunedrift that is silent from its start is downloaded again by itself. Quiet intros are not silence: only a
     * level below about -60 dB counts. Five silent songs in a row: the music stops and the app says why.
     */
    private fun silenceWatch() {
        val item = player.currentMediaItem
        val peak = Td.meter.takeInputPeak()
        val fresh = android.os.SystemClock.elapsedRealtime() - Td.meter.fedAt < 1_500
        // AI karaoke "voice alone": the parts without voice are silent on purpose (never skipped or downloaded again).
        if (item == null || Items.isRadio(item) || !player.isPlaying || crossfade.busy || com.musicflow.play.audio.VoiceSplit.mode.value == com.musicflow.play.audio.VoiceSplit.VOICE_ONLY) { if (item?.mediaId != silentOf) silentSec = 0; return }
        if (item.mediaId != silentOf) { silentOf = item.mediaId; silentSec = 0 }
        // The sound does not go through the app's own sound chain (more than 2 channels): nothing to measure.
        if (!fresh) return
        if (peak > 33) { silentSec = 0; silentSkips = 0; return }
        silentSec++
        val pos = player.currentPosition
        val fromStart = pos < 15_000 && silentSec * 1000L >= pos - 2_000
        if (silentSec < (if (fromStart) 10 else 45)) return
        silentSec = 0
        val here = item.mediaId
        val song = Td.repo.library.value.byUri[here]
        val name = song?.title ?: com.musicflow.play.online.Remote.parse(here)?.title ?: player.mediaMetadata.title?.toString()?.ifEmpty { null } ?: "This song"
        android.util.Log.w("Tunedrift", "No sound in $here at $pos ms: skipped")
        silentSkips++
        if (fromStart && song != null) com.musicflow.play.online.Online.repair(song)
        if (silentSkips >= 5 || !player.hasNextMediaItem()) {
            lastProblem.value = if (silentSkips >= 5) "Several songs in a row have no sound: the music is paused." else "$name has no sound."
            silentSkips = 0
            player.pause()
            return
        }
        lastProblem.value = "$name has no sound: the next song plays." + if (fromStart && song != null && com.musicflow.play.online.Online.supported) " It is downloaded again if Tunedrift downloaded it." else ""
        player.seekToNextMediaItem()
    }

    private fun fadeOutAndPause() {
        scope.launch {
            for (i in 10 downTo 0) { player.volume = i / 10f; delay(250) }
            player.pause()
            player.volume = 1f
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            playing = p.isPlaying
            val md = p.mediaMetadata
            title = md.title?.toString().orEmpty()
            artist = md.artist?.toString().orEmpty()
            uri = p.currentMediaItem?.mediaId.orEmpty()
            com.musicflow.play.player.AbLoop.songChanged(uri)
            shuffle = p.shuffleModeEnabled
            repeat = when (p.repeatMode) { Player.REPEAT_MODE_ONE -> "one"; Player.REPEAT_MODE_ALL -> "all"; else -> "off" }
            positionMs = p.currentPosition; durationMs = p.duration.coerceAtLeast(0)
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                saveQueue()
                updateButtons()
                PlayerWidget.draw(this@PlaybackService)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // A radio chosen again (after it failed): all its addresses are tried again.
            if (!radioSwapping) { radioOf = ""; radioTry = 0; radioRetried = false }
            // No radio any more: its kept sound is dropped.
            if (!Items.isRadio(mediaItem)) com.musicflow.play.player.TimeShift.stop()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) errorsInARow = 0
            // A new queue was chosen: its shuffle order is made again (smart shuffle).
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) smartShuffle()
            if (mediaItem?.mediaId != failing) { failing = ""; stage = 0 }
            // A long track heard before: it goes on where it stopped (not when it repeats).
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && Td.prefs.resumeLong.value) {
                val at = Resume.get(mediaItem?.mediaId.orEmpty())
                if (at > 0) player.seekTo(at)
            }
            autoplayFor = ""
            prefetchNext()
            if (::karaoke.isInitialized) karaoke.songChanged()
            // "Stop at the end of the song": also with repeat one (the song starting again is its end too).
            if (sleepAt.value == -1L && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)) {
                sleepAt.value = 0L
                player.pause()
            }
        }

        /** The last song ended by itself: "stop at the end of the song" is done (it stayed on for the next time). */
        override fun onPlaybackStateChanged(state: Int) {
            // Stopped without an error: the log tells who asked for it.
            if (state == Player.STATE_IDLE) android.util.Log.i("TdWhy", "idle at ${player.currentPosition} on ${player.currentMediaItem?.mediaId?.take(60)}, error=${player.playerError?.errorCodeName}",
                if (player.playerError == null) Throwable("stopped by") else null)
            if (state == Player.STATE_ENDED && sleepAt.value == -1L) sleepAt.value = 0L
        }

        /** Why the music started or stopped (1 asked, 2 another app, 3 headphones out, 4 another device, 5 end): told in the log. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) askedAt = android.os.SystemClock.elapsedRealtime()
            android.util.Log.i("TdWhy", "play=$playWhenReady reason=$reason state=${player.playbackState} on ${player.currentMediaItem?.mediaId?.take(60)}")
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) { android.util.Log.i("TdWhy", "suppressed=$reason") }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            Td.prefs.shuffle.value = shuffleModeEnabled
            if (shuffleModeEnabled) smartShuffle()
        }
        override fun onRepeatModeChanged(repeatMode: Int) { Td.prefs.repeat.value = repeatMode }

        /** A radio that plays: no longer shown as unavailable. */
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val item = player.currentMediaItem
            if (isPlaying && Items.isRadio(item)) item?.let {
                radioTry = 0; radioRetried = false
                com.musicflow.play.online.Radios.markAlive(it.mediaMetadata.extras?.getString(com.musicflow.play.online.Radios.EXTRA_ID).orEmpty(), it.mediaId)
            }
        }

        /** A file that can't be played (deleted, broken): the next one plays instead of everything stopping. */
        override fun onPlayerError(error: PlaybackException) {
            // A live radio (iRadio): its other addresses, then a simple message; never another song.
            player.currentMediaItem?.takeIf { Items.isRadio(it) }?.let { radioError(it, error); return }
            val here = player.currentMediaItem?.mediaId.orEmpty()
            val at = player.currentPosition
            // Paused (the queue put back when the app opens, a song from the internet without a connection…): the music
            // must not start by itself. "Play" tries the song again.
            if (!player.playWhenReady) {
                android.util.Log.w("Tunedrift", "Error while paused on $here", error)
                refreshStream(at)
                return
            }
            if (here != failing) { failing = here; stage = 0 }
            stage++
            // Counted once for each song, not at each try (two broken songs in a row stopped the music).
            if (stage == 1) errorsInARow++
            val name = Td.repo.library.value.byUri[here]?.title ?: com.musicflow.play.online.Remote.parse(here)?.title ?: player.mediaMetadata.title?.toString()?.ifEmpty { null } ?: "This song"
            lastProblem.value = "$name: ${error.errorCodeName}" + (error.cause?.message?.let { " (${it.take(100)})" } ?: "")
            android.util.Log.w("Tunedrift", "Playback error on $here at $at ms, stage $stage", error)
            // Played from the internet: most errors mean the address expired. A new one is asked first.
            if (stage <= 2 && refreshStream(at)) return
            // 1st: the same place again with a fresh decoder (most errors don't come back).
            // 2nd: 2 seconds further, past the broken piece of the file, instead of playing the same seconds again.
            // Then the next song. A song never starts over from the beginning by itself (that made the first seconds
            // repeat again and again).
            // Third error on the same file: it is broken. A song Tunedrift downloaded is downloaded again by itself.
            if (stage >= 3) Td.repo.library.value.byUri[here]?.let { com.musicflow.play.online.Online.repair(it) }
            main.postDelayed({
                // Another song was chosen meanwhile: that one plays, it is not skipped.
                if (player.currentMediaItem?.mediaId.orEmpty() != here) {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    return@postDelayed
                }
                when {
                    stage == 1 -> player.seekTo(player.currentMediaItemIndex, at)
                    stage == 2 && (player.duration <= 0 || at + 2000 < player.duration) -> player.seekTo(player.currentMediaItemIndex, at + 2000)
                    errorsInARow < 6 && player.hasNextMediaItem() -> player.seekToNextMediaItem()
                    else -> { player.pause(); errorsInARow = 0; stage = 0; return@postDelayed }
                }
                // It goes on by itself, unless it was paused in the meantime.
                player.prepare()
            }, 300)
        }
    }

    // ---- iRadio: a radio whose stream does not answer ----

    private var radioOf = ""
    private var radioTry = 0
    private var radioRetried = false
    private var radioSwapping = false

    /**
     * A connection that dropped for a moment: the same address once more. An address that answers with an error
     * (gone, refused): the radio's other addresses one after the other. None works: the radio stops, the app says so
     * simply, and the radio is shown as unavailable for a few days.
     */
    private fun radioError(item: MediaItem, error: PlaybackException) {
        if (item.mediaId != radioOf) { radioOf = item.mediaId; radioTry = 0; radioRetried = false }
        val ex = item.mediaMetadata.extras
        val name = item.mediaMetadata.station?.toString()?.ifEmpty { null } ?: item.mediaMetadata.title?.toString()?.ifEmpty { null } ?: "This radio"
        android.util.Log.w("Tunedrift", "Radio error on ${item.localConfiguration?.uri ?: item.mediaId}, try $radioTry", error)
        val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
        if (network && !radioRetried) {
            radioRetried = true
            main.postDelayed({ player.seekToDefaultPosition(); player.prepare(); player.play() }, 1500)
            return
        }
        radioRetried = false
        val addresses = listOf(item.mediaId) + ex?.getStringArrayList(com.musicflow.play.online.Radios.EXTRA_ALTS).orEmpty()
        radioTry++
        val next = addresses.getOrNull(radioTry)
        if (next != null) {
            val u = android.net.Uri.parse(next)
            val hls = next.substringBefore('?').endsWith(".m3u8", true)
            if (!hls) com.musicflow.play.player.TimeShift.mark(next)
            val alt = item.buildUpon().setUri(u).setMimeType(if (hls) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(u).build()).build()
            val index = player.currentMediaItemIndex
            main.post {
                if (player.currentMediaItem?.mediaId != item.mediaId) return@post
                radioSwapping = true
                try { player.replaceMediaItem(index, alt) } finally { radioSwapping = false }
                player.seekToDefaultPosition(); player.prepare(); player.play()
            }
            return
        }
        player.pause()
        com.musicflow.play.online.Radios.markDead(ex?.getString(com.musicflow.play.online.Radios.EXTRA_ID).orEmpty(), item.mediaId)
        radioProblem.value = "“$name” isn't available right now. Try another radio."
    }

    // ---- Smart shuffle ----

    private var shuffleJob: kotlinx.coroutines.Job? = null

    /**
     * Shuffle that feels random: the song playing stays first, then the songs heard in the last days come late, the
     * ones often skipped later still, favorites and well rated songs a bit sooner, and never two songs of the same
     * artist in a row when another one can go there. Settings → Playback → Smart shuffle (on by default).
     */
    private fun smartShuffle() {
        if (!Td.prefs.smartShuffle.value || !player.shuffleModeEnabled) return
        val n = player.mediaItemCount
        if (n < 3) return
        val ids = List(n) { player.getMediaItemAt(it).mediaId }
        val cur = player.currentMediaItemIndex.coerceIn(0, n - 1)
        shuffleJob?.cancel()
        shuffleJob = scope.launch {
            val order = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val skips = try { Td.db.tracks().allMeta().associate { it.uri to it.skipCount } } catch (e: Exception) { emptyMap() }
                smartOrder(ids, cur, skips)
            }
            // The queue changed meanwhile: that change makes its own order.
            if (player.mediaItemCount != n || player.currentMediaItemIndex != cur || player.getMediaItemAt(cur).mediaId != ids[cur]) return@launch
            player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order, System.nanoTime()))
        }
    }

    private fun smartOrder(ids: List<String>, cur: Int, skips: Map<String, Int>): IntArray {
        val lib = Td.repo.library.value
        val now = System.currentTimeMillis()
        val rnd = java.util.Random()
        // Weighted random order (each song draws a key, a bigger weight gives a bigger key on average).
        val keyed = ids.indices.filter { it != cur }.map { i ->
            val s = lib.byUri[ids[i]]
            var w = 1.0
            if (s != null) {
                val ago = now - s.lastPlayedMs
                if (s.lastPlayedMs > 0) w *= when {
                    ago < 6 * 3600_000L -> 0.08
                    ago < 24 * 3600_000L -> 0.2
                    ago < 3 * 86400_000L -> 0.5
                    else -> 1.0
                }
                val sk = skips[s.uri] ?: 0
                if (sk > 0) w *= 1.0 - 0.75 * sk / (sk + s.playCount + 1.0)
                if (s.favorite) w *= 1.3
                if (s.rating >= 4) w *= 1.2
            }
            i to Math.pow(rnd.nextDouble(), 1.0 / w.coerceAtLeast(0.02))
        }.sortedByDescending { it.second }.map { it.first }.toMutableList()
        // Never the same artist twice in a row when a song a bit further can be moved up.
        fun artist(i: Int) = lib.byUri[ids[i]]?.mainArtist?.lowercase() ?: com.musicflow.play.online.Remote.parse(ids[i])?.artist?.lowercase().orEmpty()
        var prev = artist(cur)
        for (k in keyed.indices) {
            if (prev.isNotEmpty() && artist(keyed[k]) == prev) {
                val swap = (k + 1 until minOf(keyed.size, k + 8)).firstOrNull { artist(keyed[it]) != prev }
                if (swap != null) { val t = keyed[k]; keyed[k] = keyed[swap]; keyed[swap] = t }
            }
            prev = artist(keyed[k])
        }
        return (listOf(cur) + keyed).toIntArray()
    }

    // ---- Buttons of the notification: favorite, shuffle, repeat ----

    private fun currentSong(): Song? = Td.repo.library.value.byUri[player.currentMediaItem?.mediaId ?: ""]

    /**
     * The radio before (-1) or after (+1), for the car, the steering wheel and the notification: a radio is alone in the
     * queue, so "next" only started it again. False: it is not a radio that plays.
     */
    private fun stepRadio(d: Int): Boolean {
        val here = player.currentMediaItem?.takeIf { Items.isRadio(it) } ?: return false
        val st = com.musicflow.play.online.Radios.step(here.mediaId, d) ?: return true
        player.setMediaItem(AutoLibrary.tuneIn(st))
        player.prepare()
        player.play()
        return true
    }

    /** The heart of what plays: a song of the phone, a song from the internet, or a radio ("Your radios"). */
    private fun isFavoriteNow(): Boolean {
        val here = player.currentMediaItem ?: return false
        if (Items.isRadio(here)) return com.musicflow.play.online.Radios.favorites().any { it.url == here.mediaId }
        currentSong()?.let { return it.favorite }
        return com.musicflow.play.online.Remote.parse(here.mediaId)?.let { Td.repo.isWebFavorite(it.title, it.artist) } == true
    }

    private fun toggleFavoriteNow() {
        val here = player.currentMediaItem ?: return
        if (Items.isRadio(here)) com.musicflow.play.online.Radios.known(here.mediaId)?.let { com.musicflow.play.online.Radios.toggleFavorite(it) }
        else currentSong()?.let { Td.repo.setFavorite(it.uri, !it.favorite) } ?: Td.repo.toggleWebFavorite(here.mediaId)
    }

    private fun updateButtons() {
        val s = session ?: return
        val fav = isFavoriteNow()
        val favBtn = CommandButton.Builder()
            .setDisplayName(if (fav) "Remove from favorites" else "Add to favorites")
            .setIconResId(if (fav) R.drawable.ic_w_heart_f else R.drawable.ic_w_heart)
            .setSessionCommand(SessionCommand(CMD_FAV, Bundle.EMPTY))
            .build()
        val shuffleBtn = CommandButton.Builder()
            .setDisplayName(if (player.shuffleModeEnabled) "Shuffle: on" else "Shuffle: off")
            .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle_off)
            .setSessionCommand(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
            .build()
        // Android Auto: repeat, and 15 seconds back and forward (long mixes, podcasts). The phone's notification keeps
        // its two buttons (see PhoneNotification); the system's media controls show the first two.
        val repeatBtn = CommandButton.Builder()
            .setDisplayName(when (player.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeat: this song"; Player.REPEAT_MODE_ALL -> "Repeat: all"; else -> "Repeat: off" })
            .setIconResId(when (player.repeatMode) { Player.REPEAT_MODE_ONE -> R.drawable.ic_repeat_one; Player.REPEAT_MODE_ALL -> R.drawable.ic_repeat_all; else -> R.drawable.ic_repeat_off })
            .setSessionCommand(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
            .build()
        val backBtn = CommandButton.Builder().setDisplayName("Back 15 s").setIconResId(R.drawable.ic_w_back)
            .setSessionCommand(SessionCommand(CMD_BACK, Bundle.EMPTY)).build()
        val fwdBtn = CommandButton.Builder().setDisplayName("Forward 15 s").setIconResId(R.drawable.ic_w_fwd)
            .setSessionCommand(SessionCommand(CMD_FWD, Bundle.EMPTY)).build()
        // A live radio has no shuffle and no repeat (as in the app's player).
        s.setCustomLayout(if (Items.isRadio(player.currentMediaItem)) ImmutableList.of(favBtn, backBtn, fwdBtn)
            else ImmutableList.of(favBtn, shuffleBtn, repeatBtn, backBtn, fwdBtn))
    }

    private var presses = 0
    private val pressDone = Runnable {
        val n = presses; presses = 0
        when {
            n >= 3 -> { player.seekToPrevious() }
            n == 2 -> session?.player?.seekToNext() ?: player.seekToNext()
            // As the widget's button: also starts again a queue played to its end, or the last one when there is none.
            else -> runCommand("toggle")
        }
    }

    private val callback = object : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_FAV, Bundle.EMPTY))
                .add(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(CMD_BACK, Bundle.EMPTY))
                .add(SessionCommand(CMD_FWD, Bundle.EMPTY))
                .build()
            if (session.isAutoCompanionController(controller) || session.isAutomotiveController(controller)) main.post { carConnected() }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(cmds).build()
        }

        /**
         * The simple notification of a widget's command takes the place of the player's for a moment (see
         * holdForeground): Android's media controls believe that the player was closed and tell it to stop, just when the
         * song starts (now and then, the music stopped by itself). That "stop" is not for the song just asked for. It comes
         * in the app's own name (through its notification), and the app itself never uses "stop" (it pauses).
         */
        override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int): Int {
            if (playerCommand == Player.COMMAND_STOP) {
                val late = android.os.SystemClock.elapsedRealtime() - askedAt
                val stray = late < 3_000
                android.util.Log.i("TdWhy", "stop asked by ${controller.packageName} $late ms after the last command" + if (stray) ": ignored" else "")
                if (stray) return SessionResult.RESULT_ERROR_INVALID_STATE
            }
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_FAV -> {
                    toggleFavoriteNow()
                    main.postDelayed({ updateButtons(); PlayerWidget.draw(this@PlaybackService) }, 300)
                }
                CMD_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                CMD_REPEAT -> player.repeatMode = (player.repeatMode + 1) % 3
                // A live radio goes back in the sound kept by TimeShift, as with the app's buttons.
                CMD_BACK -> if (Items.isRadio(player.currentMediaItem)) com.musicflow.play.player.TimeShift.jump(-15_000)
                    else player.seekTo((player.currentPosition - 15_000).coerceAtLeast(0))
                CMD_FWD -> if (Items.isRadio(player.currentMediaItem)) com.musicflow.play.player.TimeShift.jump(15_000)
                    else if (player.duration <= 0 || player.currentPosition + 15_000 < player.duration) player.seekTo(player.currentPosition + 15_000) else player.seekToNextMediaItem()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /**
         * The button of the headphones (and of a watch that sends it): 1 press = play/pause, 2 presses = next song,
         * 3 presses = previous song.
         */
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            if (!Td.prefs.headsetClicks.value) return false
            val ev = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
            ev ?: return false
            if (ev.keyCode != android.view.KeyEvent.KEYCODE_HEADSETHOOK && ev.keyCode != android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false
            if (ev.action != android.view.KeyEvent.ACTION_DOWN || ev.repeatCount > 0) return true
            presses++
            main.removeCallbacks(pressDone)
            main.postDelayed(pressDone, 450)
            return true
        }

        /** Android Auto, the assistant and the system send songs by id only: they are found in the library. */
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
            val lib = Td.repo.library.value
            val out = mutableListOf<MediaItem>()
            for (m in mediaItems) {
                val q = m.requestMetadata.searchQuery
                when {
                    m.localConfiguration != null -> out.add(m)
                    m.requestMetadata.mediaUri != null -> {
                        val u = m.requestMetadata.mediaUri!!
                        out.add(lib.byUri[u.toString()]?.let { Items.of(it) } ?: m.buildUpon().setUri(u).setMediaId(u.toString())
                            // An iRadio radio in HLS: its kind is said again (it is lost on the way from the screens).
                            .apply { if (m.mediaMetadata.extras?.getBoolean(com.musicflow.play.online.Radios.EXTRA_HLS) == true) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
                            .build())
                    }
                    !q.isNullOrBlank() -> out.addAll(lib.search(q).take(100).map { Items.of(it) })
                    else -> itemOf(lib, m.mediaId)?.let { out.add(it) }
                }
            }
            return Futures.immediateFuture(out)
        }

        /**
         * Play pressed on headphones, a car or the lock screen with the app closed: the last queue comes back. The
         * library is waited for (right after the phone starts it is not read yet, and nothing played).
         */
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val out = com.google.common.util.concurrent.SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch { try { out.set(savedQueue()) } catch (e: Exception) { out.setException(e) } }
            return out
        }

        /**
         * Android Auto and the voice: a song tapped plays with the rest of its list, "Shuffle" / "Play all", a mix,
         * "Resume", and "play … on Tunedrift". Everything else (the app itself) as before.
         */
        override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val one = mediaItems.singleOrNull()
            val id = one?.mediaId.orEmpty()
            val q = one?.requestMetadata?.searchQuery
            // Nothing named at all ("Ok Google, play music on Tunedrift"): the music goes on where it was.
            val empty = one != null && (id.isEmpty() || id == MediaItem.DEFAULT_MEDIA_ID) && one.localConfiguration == null && one.requestMetadata.mediaUri == null
            if (one == null || (q == null && !empty && id != AutoLibrary.RESUME && !AutoLibrary.isAutoId(id)))
                return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            val out = com.google.common.util.concurrent.SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                try {
                    if (id == AutoLibrary.RESUME || (q == null && empty) || (q != null && q.isBlank() && one.requestMetadata.extras?.getString(android.provider.MediaStore.EXTRA_MEDIA_FOCUS).isNullOrEmpty())) {
                        out.set(currentOrSaved()); return@launch
                    }
                    val pick = kotlinx.coroutines.withContext(Dispatchers.Default) {
                        if (q != null) AutoLibrary.voice(this@PlaybackService, q, one.requestMetadata.extras) else AutoLibrary.pick(id)
                    }
                    if (pick == null || pick.items.isEmpty()) {
                        lastProblem.value = if (q != null) "Nothing found for “$q”" + (if (!AutoLibrary.online(this@PlaybackService)) " (no internet connection)" else "") else "Nothing to play here"
                        out.setException(IllegalStateException(lastProblem.value)); return@launch
                    }
                    pick.shuffle?.let { player.shuffleModeEnabled = it }
                    out.set(MediaSession.MediaItemsWithStartPosition(pick.items, pick.start.coerceIn(0, pick.items.lastIndex), pick.positionMs))
                } catch (e: Exception) {
                    lastProblem.value = e.message ?: "This can't be played now"
                    out.setException(e)
                }
            }
            return out
        }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(AutoLibrary.root(params), AutoLibrary.rootParams(params)))

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
            val it = AutoLibrary.item(mediaId)
            return Futures.immediateFuture(if (it != null) LibraryResult.ofItem(it, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
        }

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val out = com.google.common.util.concurrent.SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            val resume = resumeLine()
            scope.launch {
                try {
                    waitForLibrary()
                    var all = kotlinx.coroutines.withContext(Dispatchers.Default) { AutoLibrary.children(this@PlaybackService, parentId, resume) }
                    // The tabs at the top: as many as the car allows (4 most of the time).
                    if (parentId == AutoLibrary.ROOT) {
                        val limit = params?.extras?.getInt(androidx.media3.session.MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4) ?: 4
                        if (limit in 1 until all.size) all = all.take(limit)
                    }
                    val size = if (pageSize <= 0) all.size else pageSize
                    val from = (page.coerceAtLeast(0).toLong() * size).coerceAtMost(all.size.toLong()).toInt()
                    val to = (from + size).coerceAtMost(all.size)
                    out.set(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params))
                } catch (e: Exception) {
                    android.util.Log.w("TdAuto", "children of $parentId", e)
                    out.set(LibraryResult.ofItemList(ImmutableList.of(), params))
                }
            }
            return out
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
            scope.launch {
                val found = try { kotlinx.coroutines.withContext(Dispatchers.Default) { AutoLibrary.search(this@PlaybackService, query) } } catch (e: Exception) { emptyList() }
                searches[query] = found
                session.notifySearchResultChanged(browser, query, found.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val out = com.google.common.util.concurrent.SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            scope.launch {
                val all = searches[query] ?: try { kotlinx.coroutines.withContext(Dispatchers.Default) { AutoLibrary.search(this@PlaybackService, query) } } catch (e: Exception) { emptyList() }
                val size = if (pageSize <= 0) all.size else pageSize
                val from = (page.coerceAtLeast(0).toLong() * size).coerceAtMost(all.size.toLong()).toInt()
                out.set(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, (from + size).coerceAtMost(all.size))), params))
            }
            return out
        }
    }

    /** The last searches made in Auto (asked once, then read page by page). */
    private val searches = object : LinkedHashMap<String, List<MediaItem>>(8, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<MediaItem>>) = size > 6
    }

    /** The queue kept when the music last stopped (or all the songs, shuffled, when there is none). */
    private suspend fun savedQueue(): MediaSession.MediaItemsWithStartPosition {
        val lib = waitForLibrary()
        val uris = Td.prefs.lastQueue.value.split('\n').filter { it.isNotBlank() }
        val saved = Td.prefs.lastIndex.value
        val items = ArrayList<MediaItem>()
        var idx = 0
        for ((i, u) in uris.withIndex()) {
            val mi = itemOf(lib, u) ?: continue
            if (i <= saved) idx = items.size
            items.add(mi)
        }
        // Nothing kept: all the songs, shuffled, rather than silence.
        if (items.isEmpty() && lib.songs.isNotEmpty()) {
            player.shuffleModeEnabled = true
            return MediaSession.MediaItemsWithStartPosition(lib.songs.shuffled().take(500).map { Items.of(it) }, 0, 0L)
        }
        return MediaSession.MediaItemsWithStartPosition(items, idx, if (items.isEmpty()) 0L else Td.prefs.lastPosition.value)
    }

    /** "Resume": the queue playing now, where it is, else the one kept. */
    private suspend fun currentOrSaved(): MediaSession.MediaItemsWithStartPosition {
        val n = player.mediaItemCount
        if (n == 0) return savedQueue()
        return MediaSession.MediaItemsWithStartPosition(List(n) { player.getMediaItemAt(it) }, player.currentMediaItemIndex.coerceAtLeast(0), player.currentPosition)
    }

    /** The "Resume" line at the top of Auto's Home: the song playing or kept. */
    private fun resumeLine(): MediaItem? {
        player.currentMediaItem?.let { cur ->
            val md = cur.mediaMetadata
            return AutoLibrary.resumeItem(this, md.title?.toString().orEmpty().ifEmpty { "Your music" }, md.artist?.toString().orEmpty(), cur.mediaId)
        }
        val uris = Td.prefs.lastQueue.value.split('\n').filter { it.isNotBlank() }
        val u = uris.getOrNull(Td.prefs.lastIndex.value) ?: uris.firstOrNull() ?: return null
        val s = Td.repo.library.value.byUri[u] ?: com.musicflow.play.online.Remote.parse(u)?.asSong() ?: return null
        return AutoLibrary.resumeItem(this, s.title, s.artist, s.uri)
    }

    // ---- In the car ----

    private var carAt = 0L

    /**
     * Android Auto connected (cable or wireless): the music starts again where it was, once per drive (Settings →
     * Playback → Android Auto). The car keeps its own volume.
     */
    private fun carConnected() {
        val now = System.currentTimeMillis()
        val newDrive = now - carAt > 10 * 60_000L
        carAt = now
        android.util.Log.i("TdAuto", "car connected, new drive=$newDrive autoplay=${Td.prefs.carAutoPlay.value}")
        if (!newDrive || !Td.prefs.carAutoPlay.value || player.isPlaying) return
        scope.launch {
            delay(1500)
            if (player.isPlaying) return@launch
            if (player.mediaItemCount == 0) {
                val r = savedQueue()
                if (r.mediaItems.isEmpty()) return@launch
                player.setMediaItems(r.mediaItems, r.startIndex, r.startPositionMs)
            }
            player.prepare()
            player.play()
        }
    }

    // ---- Widgets: their buttons work with the app closed ----

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_COMMAND) {
            // Started by a widget button (as a foreground service): Android stops the whole app a few seconds later if
            // the service does not show a notification at once. Android's player only shows one when there is a song
            // ready, which is not the case right after the app was closed by Android (the queue is read back a moment
            // later) or for a pause: a simple one is shown now, then replaced by the player's or taken away.
            holdForeground()
            val cmd = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
            // Right after the app starts, the library may not be read yet: the command waits for it (a few seconds)
            // instead of doing nothing (nothing played, and Android then closed the app for not showing its notification).
            if (cmd in setOf("play", "toggle", "shuffleall", "favorites", "mixtop", "mixnew") && player.mediaItemCount == 0 && Td.repo.library.value.songs.isEmpty()) {
                scope.launch {
                    kotlinx.coroutines.withTimeoutOrNull(8_000) { Td.repo.library.first { it.songs.isNotEmpty() } }
                    runCommand(cmd)
                    session?.let { try { onUpdateNotification(it, true) } catch (e: Exception) { } }
                }
                return START_NOT_STICKY
            }
            runCommand(cmd)
            // Started as a foreground service by the widget: the notification must show at once.
            session?.let { try { onUpdateNotification(it, true) } catch (e: Exception) { } }
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private val releaseHold = Runnable {
        // The player shows its own notification while it plays; otherwise the simple one is taken away (the player's
        // notification of a paused song stays where it is).
        // A paused song: the player's notification stays 10 minutes (like Samsung Music), then can be swiped away.
        if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) return@Runnable
        if (player.mediaItemCount > 0) session?.let { try { onUpdateNotification(it, false); return@Runnable } catch (e: Exception) { } }
        try { stopForeground(if (player.mediaItemCount > 0) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
    }

    /** When a widget or "play" last asked for something (see onPlayerCommandRequest). */
    private var askedAt = 0L

    private fun holdForeground() {
        askedAt = android.os.SystemClock.elapsedRealtime()
        try {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(HOLD_CHANNEL) == null)
                nm.createNotificationChannel(android.app.NotificationChannel(HOLD_CHANNEL, "Now playing", android.app.NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "now"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = androidx.core.app.NotificationCompat.Builder(this, HOLD_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_note)
                .setContentTitle(title.ifEmpty { "Tunedrift" })
                .setContentText(artist)
                .setContentIntent(open)
                .setSilent(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(HOLD_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(HOLD_ID, n)
        } catch (e: Exception) {
            android.util.Log.w("Tunedrift", "foreground hold", e)
        }
        main.removeCallbacks(releaseHold)
        // The library can take a few seconds to be read after Android closed the app (see onStartCommand).
        main.postDelayed(releaseHold, 9_000)
    }

    /** The queue kept when the music last stopped, played again from where it was (all songs shuffled if none). */
    private fun resumeSaved() {
        scope.launch {
            if (player.mediaItemCount == 0) {
                val r = savedQueue()
                if (r.mediaItems.isEmpty()) return@launch
                // restoreQueue() may have put it back meanwhile: then it is only played.
                if (player.mediaItemCount == 0) player.setMediaItems(r.mediaItems, r.startIndex, r.startPositionMs)
            }
            player.prepare(); player.play()
        }
    }

    private fun runCommand(cmd: String) {
        val lib = Td.repo.library.value
        android.util.Log.i("TdCmd", "$cmd: state=${player.playbackState} index=${player.currentMediaItemIndex}/${player.mediaItemCount} at=${player.currentPosition}/${player.duration} playWhenReady=${player.playWhenReady}")
        fun start(list: List<Song>, shuffled: Boolean) {
            if (list.isEmpty()) return
            player.shuffleModeEnabled = shuffled
            player.setMediaItems((if (shuffled) list.shuffled() else list).map { Items.of(it) }, 0, 0)
            player.prepare(); player.play()
        }
        // Play again: a queue played to its end starts over (it stayed silent, from a widget or a shortcut).
        fun resume() {
            // Ended, or stopped on the last song's very end (the player can be idle there after the queue ended):
            // back to the first song of the play order.
            val atEnd = player.playbackState == Player.STATE_ENDED ||
                (!player.hasNextMediaItem() && player.duration > 0 && player.currentPosition >= player.duration - 1500)
            if (atEnd && player.mediaItemCount > 0) {
                val tl = player.currentTimeline
                player.seekTo(if (tl.isEmpty) 0 else tl.getFirstWindowIndex(player.shuffleModeEnabled), 0)
            }
            player.prepare(); player.play()
        }
        when (cmd) {
            // Nothing in the player yet (the app was closed): the song last played comes back, where it was, rather
            // than a random song (the kept queue is read back a moment after the service starts).
            "play", "toggle" -> if (player.mediaItemCount == 0) resumeSaved() else if (cmd == "toggle" && player.isPlaying) player.pause() else resume()
            "pause" -> player.pause()
            "next" -> session?.player?.seekToNextMediaItem() ?: player.seekToNextMediaItem()
            "back10" -> player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
            "fwd10" -> player.seekTo(player.currentPosition + 10_000)
            "prev" -> player.seekToPrevious()
            "fav" -> currentSong()?.let { Td.repo.setFavorite(it.uri, !it.favorite); main.postDelayed({ PlayerWidget.draw(this) }, 300) }
            "shuffle" -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            "repeat" -> player.repeatMode = (player.repeatMode + 1) % 3
            "shuffleall" -> start(lib.songs, true)
            "favorites" -> start(lib.favorites, false)
            "mixtop" -> start(lib.mostPlayed.ifEmpty { lib.songs }, true)
            "mixnew" -> start(lib.recentlyAdded, false)
            // Automatic tests: every download format made from a song of the phone (in the app's cache only).
            "convtest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val song = lib.songs.firstOrNull { it.title.contains("Fmt m4a", true) || it.path.endsWith(".m4a") } ?: lib.songs.firstOrNull() ?: return@launch
                val src = java.io.File(cacheDir, "convtest-src." + song.path.substringAfterLast('.', "m4a"))
                try { contentResolver.openInputStream(android.net.Uri.parse(song.uri))!!.use { i -> src.outputStream().use { i.copyTo(it) } } } catch (e: Exception) { android.util.Log.i("TdConvert", "source failed $e"); return@launch }
                for (f in com.musicflow.play.online.Formats.all.filter { it.converted || it.id == "opus" }) {
                    val out = java.io.File(cacheDir, "convtest-${f.id}.${f.ext}")
                    val ok = com.musicflow.play.online.Convert.run(src, out, com.musicflow.play.online.Convert.Options(f, 0, true, f.id == "mp3-192", mapOf("title" to "Test"), false))
                    android.util.Log.i("TdConvert", "format=${f.id} ok=$ok bytes=${out.length()}")
                    out.delete()
                }
                src.delete()
                android.util.Log.i("TdConvert", "done")
            }
            "streamtest" -> scope.launch { SelfTest.stream(player) }
            "sametest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { SelfTest.sameSong() }
            "dltest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { SelfTest.download(this@PlaybackService) }
            "updtest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { SelfTest.update(this@PlaybackService) }
            "covtest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { SelfTest.covers(this@PlaybackService) }
            "aitest" -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { SelfTest.karaoke() }
            // Automatic test of what Android Auto sees and does (see AutoSelfTest).
            "autotest" -> com.musicflow.play.auto.AutoSelfTest.run(this, scope)
            else -> when {
                // From the "Played lately" widget: that song, then the others of the row.
                cmd.startsWith("playuri:") -> {
                    val uri = cmd.removePrefix("playuri:")
                    val recent = lib.recentlyPlayed
                    val s = lib.byUri[uri] ?: return
                    start(listOf(s) + recent.filter { it.uri != uri }, false)
                }
                // From the playlists widget.
                cmd.startsWith("playlist:") -> {
                    val id = cmd.removePrefix("playlist:").toLongOrNull() ?: return
                    Td.repo.playlists.value.firstOrNull { it.id == id }?.let { start(it.songs, false) }
                }
                // From the Listen later and New releases widgets: the list, from the song tapped (songs online too).
                cmd.startsWith("playat:") -> {
                    val (id, n) = cmd.removePrefix("playat:").split(':').let { (it.getOrNull(0)?.toLongOrNull() ?: return) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
                    val p = Td.repo.playlists.value.firstOrNull { it.id == id } ?: return
                    val all = if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs
                    if (all.isNotEmpty()) start(all.drop(n.coerceIn(0, all.size - 1)) + all.take(n.coerceIn(0, all.size - 1)), false)
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** Swiped away from the recent apps: the music goes on if it is playing, else the service ends. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        saveQueue()
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        exo = null
        com.musicflow.play.player.TimeShift.stop()
        if (::crossfade.isInitialized) crossfade.release()
        if (::headset.isInitialized) headset.stop()
        if (::flip.isInitialized) flip.stop()
        try { unregisterReceiver(battery) } catch (e: Exception) { }
        saveQueue()
        running = false
        playing = false
        PlayerWidget.draw(this)
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/**
 * The covers of the notification, the lock screen, Bluetooth, Android Auto and the widgets: the same as in the app,
 * whatever the song is (picture in the file, cover.jpg next to it, its cover online, the cover of a stream, or the
 * one found online by title and artist when it has none). Android's own loader only knew the picture in the file
 * and the address of a stream, so many songs had no cover there.
 */
private class CoverLoader(private val ctx: Context) : androidx.media3.common.util.BitmapLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val plain = androidx.media3.datasource.DataSourceBitmapLoader(ctx)

    override fun supportsMimeType(mimeType: String) = plain.supportsMimeType(mimeType)
    override fun decodeBitmap(data: ByteArray): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap> = plain.decodeBitmap(data)
    override fun loadBitmap(uri: android.net.Uri): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap> = plain.loadBitmap(uri)

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap>? {
        val mediaId = PlaybackService.exo?.currentMediaItem?.mediaId
        val f = com.google.common.util.concurrent.SettableFuture.create<android.graphics.Bitmap>()
        scope.launch {
            val b = try { com.musicflow.play.media.Artwork.forMetadata(ctx, metadata, mediaId, 512) } catch (e: Exception) { null }
            val title = metadata.title?.toString().orEmpty()
            if (b != null) {
                android.util.Log.i("TdCover", "cover ${b.width}x${b.height} for $title")
                f.set(b)
            } else {
                android.util.Log.i("TdCover", "no cover for $title")
                f.setException(IllegalStateException("No cover for this song"))
            }
        }
        return f
    }
}

/**
 * The player as the system's media controls, the notification, Android Auto and the app's buttons see it: "next" is
 * always available, like in Samsung Music. Without it, on the last song of the queue (or a song played alone), Android
 * took away the next button and put another button (favorite) in its place. At the end of the queue, next goes back to
 * the first song of the play order (shuffled order when shuffle is on). With a radio, previous and next change the
 * radio ([radio]: true when it did).
 */
private class AlwaysNext(p: Player, private val radio: (Int) -> Boolean) : androidx.media3.common.ForwardingPlayer(p) {
    private fun withNext(c: Player.Commands): Player.Commands =
        if (wrappedPlayer.mediaItemCount == 0) c
        else c.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .apply { if (Items.isRadio(wrappedPlayer.currentMediaItem)) addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) }.build()

    override fun getAvailableCommands(): Player.Commands = withNext(super.getAvailableCommands())
    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    private fun hasRealNext() = wrappedPlayer.hasNextMediaItem() || wrappedPlayer.isCurrentMediaItemLive

    private fun toFirst() {
        val tl = wrappedPlayer.currentTimeline
        if (tl.isEmpty) return
        wrappedPlayer.seekTo(tl.getFirstWindowIndex(wrappedPlayer.shuffleModeEnabled), 0L)
    }

    override fun seekToPrevious() { if (!radio(-1)) super.seekToPrevious() }
    override fun seekToPreviousMediaItem() { if (!radio(-1)) super.seekToPreviousMediaItem() }
    override fun seekToNext() { if (radio(1)) return; if (hasRealNext()) super.seekToNext() else toFirst() }
    override fun seekToNextMediaItem() { if (radio(1)) return; if (wrappedPlayer.hasNextMediaItem()) super.seekToNextMediaItem() else toFirst() }
}

/** The phone's notification: play/pause, previous, next, favorite and shuffle (Android Auto has more buttons). */
private class PhoneNotification(ctx: Context) : DefaultMediaNotificationProvider(ctx) {
    override fun getMediaButtons(session: MediaSession, playerCommands: Player.Commands, mediaButtonPreferences: ImmutableList<CommandButton>, showPauseButton: Boolean): ImmutableList<CommandButton> =
        super.getMediaButtons(session, playerCommands,
            ImmutableList.copyOf(mediaButtonPreferences.filter { it.sessionCommand?.customAction in setOf("td.fav", "td.shuffle") }), showPauseButton)
}

/** Where each long track stopped (see [PlaybackService.LONG_MS]). */
object Resume {
    private val sp by lazy { Td.app.getSharedPreferences("resume", android.content.Context.MODE_PRIVATE) }

    fun save(id: String, at: Long, duration: Long) {
        if (id.isEmpty()) return
        // Near the start or the end: nothing to keep (it starts from the beginning next time).
        if (at < 30_000L || at > duration - 60_000L) { if (sp.contains(id)) sp.edit().remove(id).apply(); return }
        sp.edit().putLong(id, at).apply()
        if (sp.all.size > 300) sp.edit().clear().putLong(id, at).apply()
    }

    fun get(id: String): Long = if (id.isEmpty()) 0L else sp.getLong(id, 0L)
}
