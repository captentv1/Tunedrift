package com.musicflow.play.dj

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.musicflow.play.Td
import com.musicflow.play.audio.LevelMeter
import com.musicflow.play.audio.SoundProcessor
import com.musicflow.play.audio.SoundSettings
import com.musicflow.play.data.DjAnalysis
import com.musicflow.play.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** One turntable: its own player, its own sound chain (3-band EQ, filter, effects) and its own level. */
class Deck(ctx: Context, val index: Int, private val engine: DjEngine) {
    val sound = SoundSettings().apply { djEq = true }
    val meter = LevelMeter()
    val player: ExoPlayer

    var song by mutableStateOf<Song?>(null)
    var analysis by mutableStateOf<Analysis?>(null)
    var analyzing by mutableFloatStateOf(-1f)
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    /** Tempo fader, -1…1 of the pitch range. */
    var pitch by mutableFloatStateOf(0f)
    var cue by mutableLongStateOf(0L)
    val hot = mutableStateListOf(-1L, -1L, -1L, -1L, -1L, -1L, -1L, -1L)
    var loopIn by mutableLongStateOf(-1L)
    var loopOut by mutableLongStateOf(-1L)
    var looping by mutableStateOf(false)
    var loopBeats by mutableFloatStateOf(0f)
    var volume by mutableFloatStateOf(0.85f)
    var gain by mutableFloatStateOf(0.5f)
    var high by mutableFloatStateOf(0f)
    var mid by mutableFloatStateOf(0f)
    var low by mutableFloatStateOf(0f)
    var filter by mutableFloatStateOf(0f)
    val fx = mutableStateMapOf<String, Boolean>()
    var fxAmount by mutableFloatStateOf(0.6f)
    var touching by mutableStateOf(false)
    var braking by mutableStateOf(false)
    var spin by mutableFloatStateOf(0f)
    /** A short tempo push from the jog wheel. */
    private var nudge = 0f
    private var brakeJob: Job? = null
    /** The loop jump, placed in the player itself at the exact end of the loop (no late jump, no gap). */
    private var loopMsg: androidx.media3.exoplayer.PlayerMessage? = null
    /** Scratching: the record was playing before the finger touched it. */
    private var wasPlaying = false

    init {
        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(SoundProcessor(sound, meter)))
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(false)
                    .build()
        }
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(8_000, 30_000, 250, 500).build()
        player = ExoPlayer.Builder(ctx, renderers).setLoadControl(load).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            setSeekParameters(SeekParameters.EXACT)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING) }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) this@Deck.duration = this@apply.duration.coerceAtLeast(0)
                    if (state == Player.STATE_ENDED) { playing = false; pause() }
                }
            })
        }
    }

    val rate: Float get() = (1f + pitch * engine.pitchRange / 100f).coerceIn(0.3f, 2f)
    val bpm: Float get() = (analysis?.bpm ?: 0f) * rate
    val beatMs: Float get() = analysis?.beatMs ?: 0f
    val remaining: Long get() = (duration - position).coerceAtLeast(0)

    fun load(s: Song, autoPlay: Boolean = false, startMs: Long = 0L) {
        song = s; analysis = null; analyzing = 0f
        position = startMs; duration = s.durationMs; cue = 0; looping = false; loopIn = -1; loopOut = -1; armLoop()
        for (i in hot.indices) hot[i] = -1L
        player.setMediaItem(MediaItem.Builder().setUri(Uri.parse(s.uri)).setMediaId(s.uri).build())
        player.prepare()
        if (startMs > 0) player.seekTo(startMs)
        if (autoPlay) { engine.pauseMainPlayer(); player.play() }
        applyRate()
        engine.scope.launch {
            val saved = try { Td.db.dj().analysis(s.uri) } catch (e: Exception) { null }
            saved?.cues?.split(',')?.forEachIndexed { i, v -> if (i < hot.size) hot[i] = v.toLongOrNull() ?: -1L }
            val a = Analyzer.get(Td.app, s.uri) { p -> engine.scope.launch { analyzing = p } }
            if (song?.uri == s.uri) {
                analysis = a; analyzing = -1f
                if (a != null && cue == 0L && a.firstBeatMs in 1..4000) cue = a.firstBeatMs
                applyFx()
            }
        }
    }

    fun eject() {
        player.stop(); player.clearMediaItems()
        song = null; analysis = null; playing = false; position = 0; duration = 0
    }

    fun toggle() {
        if (song == null) return
        if (player.isPlaying || player.playWhenReady) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(cue)
            engine.pauseMainPlayer(); player.play()
        }
    }

    fun seek(ms: Long) {
        player.seekTo(ms.coerceIn(0, (duration - 50).coerceAtLeast(0)))
        position = player.currentPosition
    }

    private var previewHeld = false

    /** CUE: while playing, back to the cue point and stop; stopped on the cue point, plays while held; elsewhere, sets it (on the beat). */
    fun cuePress() {
        if (song == null) return
        if (player.playWhenReady) { player.pause(); seek(cue) }
        else {
            val here = player.currentPosition
            if (abs(here - cue) < 40) { previewHeld = true; player.play() }
            else cue = analysis?.snap(here)?.takeIf { abs(it - here) < 80 } ?: here
        }
    }

    fun cueRelease() {
        if (previewHeld) { previewHeld = false; player.pause(); seek(cue) }
    }

    fun hotCue(i: Int) {
        if (song == null) return
        if (hot[i] < 0) { hot[i] = player.currentPosition; saveCues() }
        else { seek(hot[i]); if (!player.playWhenReady) player.play() }
    }

    fun clearHot(i: Int) { hot[i] = -1L; saveCues() }

    private fun saveCues() {
        val s = song ?: return
        val a = analysis
        engine.scope.launch(Dispatchers.IO) {
            try { Td.db.dj().putAnalysis(DjAnalysis(s.uri, a?.bpm ?: 0f, a?.firstBeatMs ?: 0L, hot.joinToString(","))) } catch (e: Exception) { }
        }
    }

    // ---- Loops ----

    fun autoLoop(beats: Float) {
        if (song == null) return
        if (looping && loopBeats == beats) { looping = false; return }
        val b = beatMs.takeIf { it > 0 } ?: 500f
        val here = player.currentPosition
        val start = analysis?.snap(here)?.let { if (it > here + 20) (it - b).toLong() else it } ?: here
        loopIn = start.coerceAtLeast(0); loopOut = (start + b * beats).toLong(); loopBeats = beats; looping = true
        armLoop()
    }

    /** IN and OUT snap to the beat when the beats are known (a loop on the beat sounds clean). */
    private fun snapped(ms: Long): Long = analysis?.snap(ms)?.takeIf { abs(it - ms) < 70 } ?: ms

    fun setLoopIn() { loopIn = snapped(player.currentPosition); if (loopOut <= loopIn) { loopOut = -1; looping = false }; armLoop() }
    fun setLoopOut() {
        val here = snapped(player.currentPosition)
        if (loopIn in 0 until here - 40) { loopOut = here; loopBeats = if (beatMs > 0) (here - loopIn) / beatMs else 0f; looping = true; armLoop() }
    }
    fun exitLoop() { if (looping) looping = false else if (loopIn >= 0 && loopOut > loopIn) { looping = true; seek(loopIn) }; armLoop() }
    fun halveLoop() { if (loopOut > loopIn && loopIn >= 0) { loopOut = loopIn + (loopOut - loopIn) / 2; loopBeats /= 2; armLoop() } }
    fun doubleLoop() { if (loopOut > loopIn && loopIn >= 0) { loopOut = loopIn + (loopOut - loopIn) * 2; loopBeats *= 2; armLoop() } }

    /** Puts the jump back to IN inside the player, at OUT exactly; it fires again on every turn. */
    fun armLoop() {
        loopMsg?.cancel(); loopMsg = null
        if (!looping || loopIn < 0 || loopOut <= loopIn) return
        val inMs = loopIn
        loopMsg = try {
            player.createMessage { _, _ -> if (looping) player.seekTo(inMs) }
                .setLooper(android.os.Looper.getMainLooper())
                .setPosition(0, loopOut)
                .setDeleteAfterDelivery(false)
                .send()
        } catch (e: Exception) { null }
    }

    // ---- Tempo ----

    fun setPitchValue(v: Float) { pitch = v.coerceIn(-1f, 1f); applyRate() }

    fun applyRate() {
        if (braking) return
        val r = (rate * (1f + nudge)).coerceIn(0.25f, 2.5f)
        val keyLock = engine.keyLock
        player.playbackParameters = PlaybackParameters(r, if (keyLock && nudge == 0f) 1f else r)
    }

    fun jogNudge(amount: Float) { nudge = amount.coerceIn(-0.3f, 0.3f); applyRate() }

    /**
     * A finger on the record: the music stops cleanly (no slowed-down noise), and plays again when it is let go.
     */
    fun hold(on: Boolean) {
        if (braking || song == null) return
        if (on) { wasPlaying = player.playWhenReady; if (wasPlaying) player.pause() }
        else { applyRate(); if (wasPlaying) player.play(); wasPlaying = false }
    }

    /**
     * Turning the held record: forward, the music plays at the speed of the hand (pitch follows, as on vinyl);
     * backward, it steps back. Stopping the hand stops the sound.
     */
    fun scratchSpeed(msPerSec: Float) {
        if (song == null) return
        val v = msPerSec / 1000f
        if (v > 0.08f) {
            val r = v.coerceIn(0.1f, 3f)
            player.playbackParameters = PlaybackParameters(r, r)
            if (!player.playWhenReady) player.play()
        } else if (player.playWhenReady) player.pause()
    }

    fun scratchBy(ms: Long) { if (song != null) seek(player.currentPosition + ms) }

    /** Matches the tempo of the other deck, then lines up the beats. */
    fun syncTo(o: Deck) {
        val a = analysis ?: return; val b = o.analysis ?: return
        if (a.bpm <= 0 || b.bpm <= 0) return
        var target = o.bpm
        // Half or double time when it is closer (a 70 BPM song with a 140 BPM one).
        if (abs(target * 2 - a.bpm) < abs(target - a.bpm)) target *= 2
        if (abs(target / 2 - a.bpm) < abs(target - a.bpm)) target /= 2
        val ratio = target / a.bpm
        val needed = (ratio - 1f) * 100f
        if (abs(needed) > engine.pitchRange) engine.pitchRange = if (abs(needed) <= 16) 16 else 50
        setPitchValue(needed / engine.pitchRange)
        if (o.playing && player.playWhenReady) {
            val phO = phase(o.player.currentPosition, b)
            val phM = phase(player.currentPosition, a)
            var d = phO - phM
            if (d > 0.5f) d -= 1f; if (d < -0.5f) d += 1f
            seek(player.currentPosition + (d * a.beatMs).toLong())
        }
    }

    private fun phase(ms: Long, a: Analysis): Float {
        val p = ((ms - a.firstBeatMs) / a.beatMs) % 1f
        return if (p < 0) p + 1 else p
    }

    // ---- Mixer and effects ----

    fun setEq(h: Float = high, m: Float = mid, l: Float = low, f: Float = filter) {
        high = h; mid = m; low = l; filter = f
        // Knobs go from -1 to +1: the top adds 12 dB, the bottom kills the band (-24 dB and below).
        fun db(v: Float) = if (v >= 0f) v * 12f else v * 24f
        sound.high = db(h); sound.mid = db(m); sound.low = db(l); sound.filter = f
        sound.changed()
    }

    fun toggleFx(name: String) { fx[name] = !(fx[name] ?: false); applyFx() }

    fun applyFx() {
        val amt = fxAmount
        val beat = beatMs.takeIf { it > 0 } ?: 500f
        sound.echo = if (fx["echo"] == true) 0.25f + amt * 0.55f else 0f
        sound.echoMs = (beat * 0.75f / rate).coerceIn(60f, 1500f)
        sound.flanger = if (fx["flanger"] == true) 0.3f + amt * 0.7f else 0f
        sound.crush = if (fx["crush"] == true) 0.15f + amt * 0.8f else 0f
        sound.gate = if (fx["gate"] == true) 0.4f + amt * 0.6f else 0f
        sound.gateMs = (beat / 2f / rate).coerceIn(40f, 1000f)
        sound.reverb = if (fx["reverb"] == true) 0.2f + amt * 0.7f else 0f
        sound.changed()
    }

    /** The turntable motor stops: the song slows down to nothing. */
    fun brake() {
        if (!player.isPlaying) return
        brakeJob?.cancel()
        braking = true
        brakeJob = engine.scope.launch {
            val start = rate
            for (i in 1..24) {
                val r = start * (1f - i / 24f).coerceAtLeast(0.04f)
                player.playbackParameters = PlaybackParameters(r.coerceAtLeast(0.05f), r.coerceAtLeast(0.05f))
                delay(32)
            }
            player.pause()
            braking = false
            applyRate()
        }
    }

    fun tick(dtMs: Long) {
        val pos = player.currentPosition
        // Safety net only: the jump is normally done by the player at OUT exactly (armLoop).
        if (looping && loopOut > loopIn && loopIn >= 0 && pos >= loopOut + 120) { player.seekTo(loopIn); position = loopIn }
        else position = pos
        if (player.duration > 0) duration = player.duration
        if (playing || touching) spin = (spin + dtMs / 1800f * 360f * (if (braking) 0.4f else player.playbackParameters.speed)) % 360f
        if (!player.isPlaying) meter.silence()
    }

    fun release() { brakeJob?.cancel(); loopMsg?.cancel(); player.release() }
}

/** The two decks, the crossfader, the master volume, the sampler and the automix. */
class DjEngine(ctx: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val a = Deck(ctx, 0, this)
    val b = Deck(ctx, 1, this)
    val decks = listOf(a, b)
    val sampler = Sampler()

    /** -1 = deck A only, +1 = deck B only. */
    var cross by mutableFloatStateOf(0f)
    var master by mutableFloatStateOf(0.9f)
    var pitchRange by mutableStateOf(Td.prefs.djPitchRange.value)
    var keyLock by mutableStateOf(Td.prefs.djKeyLock.value)
    var curve by mutableStateOf(Td.prefs.djCrossCurve.value)
    var automix by mutableStateOf(false)
    var automixing by mutableStateOf(false)
    var samplerVolume by mutableFloatStateOf(0.8f)
    private var loop: Job? = null
    private var auto: Job? = null
    private var nextSongs = ArrayDeque<Song>()

    fun deck(i: Int) = if (i == 0) a else b

    /** The DJ mode plays alone: the music of the app pauses when a deck starts. */
    fun pauseMainPlayer() { try { if (Td.player.state.value.playing) Td.player.pause() } catch (e: Exception) { } }
    fun other(d: Deck) = if (d === a) b else a

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var last = System.nanoTime()
            while (isActive) {
                val now = System.nanoTime()
                val dt = (now - last) / 1_000_000; last = now
                a.tick(dt); b.tick(dt)
                if (automix) automixStep()
                delay(16)
            }
        }
    }

    fun stop() { loop?.cancel() }

    fun release() {
        stop(); auto?.cancel()
        a.release(); b.release(); sampler.release()
        scope.cancel()
    }

    fun crossGains(x: Float = cross): Pair<Float, Float> {
        val t = ((x + 1f) / 2f).coerceIn(0f, 1f)
        return if (curve == "cut") {
            ((1f - t) / 0.08f).coerceIn(0f, 1f) to (t / 0.08f).coerceIn(0f, 1f)
        } else {
            cos(t * PI / 2).toFloat().let { ca -> (ca / 0.7071f).coerceAtMost(1f) } to sin(t * PI / 2).toFloat().let { sb -> (sb / 0.7071f).coerceAtMost(1f) }
        }
    }

    /** Fader, trim, crossfader and master → the volume of each player. */
    fun applyVolumes() {
        val (ga, gb) = crossGains()
        a.player.volume = (a.volume * a.volume * (0.5f + a.gain) * ga * master).coerceIn(0f, 1f)
        b.player.volume = (b.volume * b.volume * (0.5f + b.gain) * gb * master).coerceIn(0f, 1f)
        sampler.volume = samplerVolume * master
    }

    fun changePitchRange(r: Int) { pitchRange = r; Td.prefs.djPitchRange.value = r; a.applyRate(); b.applyRate() }
    fun setKeyLockOn(on: Boolean) { keyLock = on; Td.prefs.djKeyLock.value = on; a.applyRate(); b.applyRate() }
    fun setCurveTo(c: String) { curve = c; Td.prefs.djCrossCurve.value = c; applyVolumes() }

    // ---- Automix ----

    fun setAutomix(on: Boolean, pool: List<Song>) {
        automix = on
        if (on) {
            nextSongs = ArrayDeque(pool.shuffled().filter { it.uri != a.song?.uri && it.uri != b.song?.uri })
            val playing = decks.firstOrNull { it.playing }
            if (playing == null) {
                val d = if (cross <= 0f) a else b
                if (d.song == null) nextSongs.removeFirstOrNull()?.let { d.load(it) }
                cross = if (d === a) -1f else 1f; applyVolumes()
                pauseMainPlayer(); d.player.play()
            }
        } else { auto?.cancel(); automixing = false }
    }

    private fun automixStep() {
        if (automixing) return
        val live = decks.firstOrNull { it.playing && it.song != null } ?: return
        val secs = Td.prefs.djAutomixSec.value
        if (live.duration <= 0 || live.remaining > secs * 1000L + 1500) return
        val next = other(live)
        val song = nextSongs.removeFirstOrNull() ?: return
        automixing = true
        auto = scope.launch {
            next.load(song)
            // Wait for the tempo (a few seconds at most), then match it.
            var waited = 0
            while (next.analysis == null && next.analyzing >= 0f && waited < 60) { delay(100); waited++ }
            next.setPitchValue(0f)
            if (next.analysis != null && live.analysis != null) next.syncTo(live)
            next.analysis?.firstBeatMs?.let { if (it in 0..8000) next.seek(it) }
            next.player.play()
            val from = cross; val to = if (next === a) -1f else 1f
            val steps = (secs * 1000 / 40).coerceAtLeast(10)
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                cross = from + (to - from) * t
                // The bass of the song that leaves goes down first: the two kicks do not fight.
                live.setEq(l = (-t * 1.4f).coerceAtLeast(-1f))
                applyVolumes()
                delay(40)
            }
            live.player.pause(); live.setEq(l = 0f)
            if (next.analysis != null) next.setPitchValue(0f)
            automixing = false
        }
    }
}
