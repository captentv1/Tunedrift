package com.musicflow.play.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.musicflow.play.PlaybackService
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.media.Artwork
import com.musicflow.play.media.Lyrics
import com.musicflow.play.player.AbLoop
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.interaction.DragInteraction
import com.musicflow.play.media.LyricsStore
import com.musicflow.play.ui.loadingRing
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Kicker
import com.musicflow.play.ui.MenuContext
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Slide
import com.musicflow.play.ui.SongRow
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.glass
import com.musicflow.play.ui.press
import com.musicflow.play.ui.rememberCover
import com.musicflow.play.ui.rememberPlayingCover
import com.musicflow.play.ui.theme.Backdrop
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import com.musicflow.play.ui.theme.rememberPulse
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun NowPlaying(m: AppModel) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val song = lib.byUri[ps.uri]
    val pulse = rememberPulse()
    val cover = rememberPlayingCover(song, ps.uri, 640)
    val coverBg by Td.prefs.coverBackground.state.collectAsStateWithLifecycle()
    val tint = remember(song?.uri, ps.uri, cover) {
        if (cover != null && coverBg) Color(Artwork.mainColor(song?.uri ?: ps.uri, cover.asAndroidBitmapSafe())) else null
    }
    // A song played from the internet has lyrics too: found by its title, artist and length.
    val lySong = song ?: remember(ps.uri) { streamSong(ps.uri) }
    val lyrics = rememberLyrics(lySong)
    // A live radio (iRadio): no lyrics, no "Up next", no time bar, no shuffle or repeat (a radio never ends).
    val radio = song == null && com.musicflow.play.player.Items.isRadio(Td.player.currentItem()?.takeIf { it.mediaId == ps.uri })

    Box(Modifier.fillMaxSize().background(look.p.bg).pointerInput(Unit) { detectTapGestures { } }) {
        Backdrop(pulse, tint = tint)
        if (cover != null && coverBg && !look.lite && android.os.Build.VERSION.SDK_INT >= 31) {
            Image(cover, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (look.dark) .45f else .35f }.blur(70.dp), contentScale = ContentScale.Crop)
        }
        if (m.lyricsFull && !radio) { FullLyrics(m, lySong, lyrics); return@Box }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconBtn(Ic.down, { m.nowOpen = false })
                Kicker("Now playing", Modifier.weight(1f).padding(start = 8.dp))
                // Three buttons only: Cast, the equalizer and ⋮. Mute, the music video, full-screen lyrics and the song's
                // menu are in the ⋮ sheet (PlayerMoreSheet). The mute icon stays here while the sound is cut, to see it.
                val muted by Td.player.muted.collectAsStateWithLifecycle()
                if (muted) IconBtn(Ic.mute, { Td.player.setMuted(false); m.say("Sound on") }, on = true)
                if (com.musicflow.play.player.Cast.supported) {
                    val casting by com.musicflow.play.player.Cast.device.collectAsStateWithLifecycle()
                    IconBtn(Ic.cast, { m.castOpen = true }, on = casting != null)
                }
                // A radio: no equalizer button (asked for the radio player).
                if (!radio) IconBtn(Ic.eq, { m.soundOpen = true })
                IconBtn(Ic.more, { m.playerMore = true })
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val room = maxHeight
                val landscape = maxWidth > maxHeight && maxWidth > 600.dp
                if (landscape && !radio) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        // Clipped: the cover of the next song, while it slides in, must not pass over the lyrics.
                        Column(Modifier.weight(.9f).fillMaxHeight().clipToBounds(), verticalArrangement = Arrangement.Center) {
                            CoverArt(m, song, ps.playing, Modifier.weight(1f, fill = false).align(Alignment.CenterHorizontally), ps.uri)
                            Spacer(Modifier.height(8.dp))
                            Controls(m, song, ps, compact = room < 480.dp)
                        }
                        Column(Modifier.weight(1.1f).fillMaxHeight()) {
                            PaneTabs(m)
                            Box(Modifier.weight(1f)) { Pane(m, lySong, lyrics, if (m.nowPane == "cover") "lyrics" else m.nowPane) }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            AnimatedContent(if (radio) "cover" else m.nowPane, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "pane") { pane ->
                                if (pane == "cover") Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CoverArt(m, song, ps.playing, Modifier.widthIn(max = 420.dp), ps.uri, radio) }
                                else Pane(m, lySong, lyrics, pane)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Controls(m, song, ps, radio)
                        Spacer(Modifier.height(10.dp))
                        if (!radio) PaneTabs(m)
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }
    }
    KeepScreenOn(m.lyricsFull && Td.prefs.keepScreenOnLyrics.value)
}

private fun androidx.compose.ui.graphics.ImageBitmap.asAndroidBitmapSafe(): android.graphics.Bitmap = this.asAndroidBitmap()

@Composable
fun KeepScreenOn(on: Boolean) {
    val ctx = LocalContext.current
    DisposableEffect(on) {
        val w = (ctx as? Activity)?.window
        if (on) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

/**
 * The cover. It breathes with the music. Gestures: swipe left/right for the next/previous song, up for the lyrics,
 * down to close the player; one tap for the next song, two taps for the lyrics (the taps can be turned off in
 * Settings → Playback).
 */
@Composable
private fun CoverArt(m: AppModel, song: Song?, playing: Boolean, modifier: Modifier, stream: String = "", radio: Boolean = false) {
    val look = LocalTd.current
    val pulse = rememberPulse()
    val scope = rememberCoroutineScope()
    // Sideways: the cover follows the finger, then slides to its end. Down: only follows.
    val slide = remember { androidx.compose.animation.core.Animatable(0f) }
    var down by remember { mutableFloatStateOf(0f) }
    val taps by Td.prefs.coverTaps.state.collectAsStateWithLifecycle()
    val scale by animateFloatAsState(if (playing) 1f else .94f, tween(300), label = "cover")
    val shape = RoundedCornerShape(26.dp)
    // The songs just before and after, in the order they play: their covers wait on each side.
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    fun near(step: Int): String {
        if (radio) return ""
        val at = ps.order.indexOf(ps.index)
        if (at < 0) return ""
        val round = ps.repeat == androidx.media3.common.Player.REPEAT_MODE_ALL && ps.order.size > 1
        val i = (at + step).let { if (round) Math.floorMod(it, ps.order.size) else it }
        return ps.order.getOrNull(i)?.let { ps.queue.getOrNull(it) }.orEmpty()
    }
    val before = near(-1)
    val after = near(1)
    val hasBefore by androidx.compose.runtime.rememberUpdatedState(before.isNotEmpty())
    val hasAfter by androidx.compose.runtime.rememberUpdatedState(after.isNotEmpty())
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 22.dp.toPx() }

    @Composable
    fun Cover(s: Song?, uri: String) {
        Art(s, 420.dp, Modifier.fillMaxSize(), shape, icon = if (radio) Ic.radio else Ic.note, stream = uri)
        if (look.glassy) Box(Modifier.fillMaxSize().clip(shape).glass(look, shape, fill = Color.Transparent))
    }
    Box(
        // The largest square that fits, in width and in height (with a forced width, it covered the title and the buttons
        // on a phone held sideways).
        modifier.aspectRatio(1f)
            .graphicsLayer { val s = scale * (1f + pulse.kick * .015f); scaleX = s; scaleY = s }
            .offset { IntOffset(slide.value.roundToInt(), down.coerceAtLeast(0f).roundToInt()) }
            .pointerInput(radio) {
                var total = Offset.Zero
                var moving = false
                detectDragGestures(onDragStart = { total = Offset.Zero; moving = !slide.isRunning }, onDragEnd = {
                    val ax = kotlin.math.abs(total.x); val ay = kotlin.math.abs(total.y)
                    down = 0f
                    if (moving) {
                        val step = size.width + gap
                        when {
                            ax >= ay && total.x < -120 && !radio -> scope.launch {
                                if (hasAfter) turn(slide, -step) { Td.player.next() } else { Td.player.next(); slide.animateTo(0f, tween(200)) }
                            }
                            ax >= ay && total.x > 120 && !radio -> scope.launch {
                                if (hasBefore) turn(slide, step) { Td.player.previousSong() } else { Td.player.previousSong(); slide.animateTo(0f, tween(200)) }
                            }
                            else -> {
                                scope.launch { slide.animateTo(0f, tween(200)) }
                                if (ay > ax && total.y > 140) m.nowOpen = false
                                else if (ay > ax && total.y < -140 && !radio) m.nowPane = "lyrics"
                            }
                        }
                    }
                }, onDragCancel = { down = 0f; if (moving) scope.launch { slide.animateTo(0f, tween(200)) } }) { ch, d ->
                    ch.consume(); total += d
                    if (!moving) return@detectDragGestures
                    val side = kotlin.math.abs(total.x) >= kotlin.math.abs(total.y)
                    // Nothing on that side (first or last song, a radio): it resists.
                    val x = if (!side) 0f else if (if (total.x < 0) hasAfter else hasBefore) total.x else total.x * .35f
                    down = if (side) 0f else total.y * .5f
                    scope.launch { slide.snapTo(x) }
                }
            }
            .pointerInput(taps, radio) {
                if (taps && !radio) detectTapGestures(onDoubleTap = { m.nowPane = "lyrics" }, onTap = { Td.player.next() })
            }
    ) {
        // The neighbours: loaded in advance, seen only while the cover moves.
        for ((uri, side) in listOf(before to -1f, after to 1f)) if (uri.isNotEmpty()) androidx.compose.runtime.key(side) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = side * (size.width + gap); alpha = if (slide.value * side < 0f) 1f else 0f }) { Cover(lib.byUri[uri], uri) }
        }
        Box(Modifier.fillMaxSize().shadow(30.dp, shape, ambientColor = Color.Black.copy(alpha = .5f), spotColor = Color.Black.copy(alpha = .55f))) { Cover(song, stream) }
    }
}

/** The cover slides out, its neighbour takes its place, then the song changes: the new cover is already at the middle. */
private suspend fun turn(slide: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, to: Float, change: () -> Unit) {
    val old = Td.player.state.value.let { it.uri to it.index }
    slide.animateTo(to, tween(190))
    change()
    kotlinx.coroutines.withTimeoutOrNull(1500) { Td.player.state.first { (it.uri to it.index) != old } }
    slide.snapTo(0f)
}

@Composable
private fun Controls(m: AppModel, song: Song?, ps: com.musicflow.play.player.PlayerState, radio: Boolean = false, compact: Boolean = false) {
    val look = LocalTd.current
    val dur = ps.durationMs.takeIf { it > 0 } ?: song?.durationMs ?: 0L
    Column {
        // A song played from the internet (an online playlist, Explore): not on the phone.
        val web = if (song == null && !radio) remember(ps.uri) { streamSong(ps.uri) } else null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(song?.title ?: com.musicflow.play.PlaybackService.title.ifEmpty { "Nothing playing" }, Type.h2.copy(fontSize = if (compact) 19.sp else 23.sp), maxLines = if (compact) 1 else 2)
                // Each artist opens its own page (up to 3: "A feat. B & C"), and the album its own page. A song
                // played from the internet shows its album too (found online when its address has none).
                val shown = song ?: web
                var found by remember(ps.uri) { mutableStateOf<com.musicflow.play.online.Deezer.Track?>(null) }
                LaunchedEffect(ps.uri, web?.title) {
                    if (web != null && web.title.isNotBlank()) found = try {
                        com.musicflow.play.online.Deezer.searchTracks(web.title, web.artist, (web.durationMs / 1000).toInt()).firstOrNull { it.sure }
                    } catch (e: Exception) { null }
                }
                val album = shown?.album?.takeIf { it.isNotBlank() } ?: found?.album.orEmpty()
                val names = shown?.let { com.musicflow.play.data.Library.splitArtists(it.artist).take(3) }.orEmpty()
                val small = Type.body.copy(fontSize = 15.sp)
                if (shown == null || names.isEmpty()) Txt(com.musicflow.play.PlaybackService.artist, small, look.muted, Modifier.padding(top = 5.dp))
                else Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState())) {
                    names.forEachIndexed { i, n ->
                        Txt(n + if (i < names.lastIndex) ", " else "", small, look.muted,
                            Modifier.clickable { openArtist(m, if (names.size < 2) shown.mainArtist else n, web != null) })
                    }
                    if (album.isNotBlank()) {
                        Txt(" · ", small, look.muted)
                        Txt(album, small, look.muted, Modifier.clickable {
                            if (song != null) m.go(Route.Album(song.albumKey)) else openWebAlbum(m, album, shown.artist, found)
                        })
                    }
                }
            }
            if (song != null) IconBtn(if (song.favorite) Ic.heartFilled else Ic.heart, { Td.repo.toggleFavorite(song.uri) }, plain = true, tint = if (song.favorite) look.p.fav else look.ink)
            // Not on the phone: a button to download it, and the heart (kept by its address until it is downloaded).
            if (web != null) WebButtons(m, web, ps.uri)
            // A radio: the heart keeps it in "Your radios".
            if (radio) {
                val favText by Td.prefs.radioFavorites.state.collectAsStateWithLifecycle()
                val station = remember(ps.uri) { com.musicflow.play.online.Radios.known(ps.uri) }
                val fav = remember(favText, station) { station != null && com.musicflow.play.online.Radios.isFavorite(station) }
                if (station != null) IconBtn(if (fav) Ic.heartFilled else Ic.heart, {
                    m.say(if (com.musicflow.play.online.Radios.toggleFavorite(station)) "Added to your radios" else "Removed from your radios")
                }, plain = true, tint = if (fav) look.p.fav else look.ink)
            }
        }
        if (radio) {
            // A radio never ends: a "Live" mark, and how far behind it is once gone back (with "Back to live").
            var behind by remember { mutableLongStateOf(0L) }
            LaunchedEffect(ps.uri) { while (true) { behind = com.musicflow.play.player.TimeShift.behindMs(); kotlinx.coroutines.delay(500) } }
            val late = behind >= 8_000
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(if (ps.playing && !late) Color(0xFFE5484D) else look.muted))
                Txt(when {
                    ps.buffering -> "Connecting…"
                    late -> "-" + fmtTime(behind) + " behind live"
                    else -> "Live"
                }, Type.t2.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), look.muted, Modifier.weight(1f))
                if (late) Btn("Back to live", { com.musicflow.play.player.TimeShift.live(); behind = 0 }, icon = Ic.ahead15)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                // The radio before / after in the list it was chosen from.
                IconBtn(Ic.prev, { com.musicflow.play.online.Radios.step(ps.uri, -1)?.let { playRadio(m, it) } ?: m.say("No other radio in this list") }, plain = true, size = 52.dp)
                Skip15(back = true) { if (!com.musicflow.play.player.TimeShift.jump(-15_000)) m.say(if (com.musicflow.play.player.TimeShift.canShift()) "Can't go further back" else "This radio can't go back") }
                Box(
                    Modifier.size(72.dp).loadingRing(ps.buffering && ps.playing, look.accent, 6.dp, 3.dp).shadow(18.dp, CircleShape, ambientColor = look.accent, spotColor = look.accent).clip(CircleShape).background(look.accentBrush).press({ Td.player.toggle() }),
                    contentAlignment = Alignment.Center,
                ) { Ico(if (ps.playing) Ic.pause else Ic.play, look.onAccent, 32.dp) }
                Skip15(back = false) { if (behind < 1_000 || !com.musicflow.play.player.TimeShift.jump(15_000)) m.say("Already live") }
                IconBtn(Ic.next, { com.musicflow.play.online.Radios.step(ps.uri, 1)?.let { playRadio(m, it) } ?: m.say("No other radio in this list") }, plain = true, size = 52.dp)
            }
        } else {
        AiKaraokeLine(ps.uri)
        Spacer(Modifier.height(if (compact) 0.dp else 7.dp))
        TimeBar(ps.uri, ps.playing, dur, if (compact) 28.dp else 40.dp)
        LoopRail(ps.uri, dur)
        LoopStrip(m, ps.uri)
        Spacer(Modifier.height(if (compact) 0.dp else 10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.shuffle, { Td.player.setShuffle(!ps.shuffle) }, plain = true, tint = if (ps.shuffle) look.accent else look.muted)
            IconBtn(Ic.prev, { Td.player.previous() }, plain = true, size = 52.dp)
            Box(
                Modifier.size(if (compact) 54.dp else 72.dp).loadingRing(ps.buffering && ps.playing, look.accent, 6.dp, 3.dp).shadow(18.dp, CircleShape, ambientColor = look.accent, spotColor = look.accent).clip(CircleShape).background(look.accentBrush).press({ Td.player.toggle() }),
                contentAlignment = Alignment.Center,
            ) { Ico(if (ps.playing) Ic.pause else Ic.play, look.onAccent, 32.dp) }
            IconBtn(Ic.next, { Td.player.next() }, plain = true, size = 52.dp)
            Box {
                IconBtn(Ic.repeat, { Td.player.cycleRepeat() }, plain = true, tint = if (ps.repeat != Player.REPEAT_MODE_OFF) look.accent else look.muted)
                if (ps.repeat == Player.REPEAT_MODE_ONE) Txt("1", Type.kicker.copy(fontSize = 9.sp), look.accent, Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 6.dp))
            }
        }
        }
    }
}

/**
 * The time bar and the times under it. On its own, so that only it is redrawn as the song goes on (before, the whole
 * player, title and buttons included, was rebuilt 5 times a second).
 */
@Composable
private fun TimeBar(uri: String, playing: Boolean, dur: Long, height: androidx.compose.ui.unit.Dp = 40.dp) {
    val look = LocalTd.current
    var pos by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(uri, playing) { while (true) { pos = Td.player.position; delay(if (playing) 200 else 800) } }
    val v = seeking ?: if (dur > 0) pos.toFloat() / dur else 0f
    val at = seeking?.let { (it * dur).toLong() } ?: pos
    Slide(v, { seeking = it }, onEnd = {
        if (dur > 0) { pos = (it * dur).toLong(); Td.player.seekTo(pos) }
        seeking = null
    }, height = height)
    Row(Modifier.fillMaxWidth()) {
        Txt(fmtTime(at), Type.t2.copy(fontSize = 12.sp), look.muted)
        Spacer(Modifier.weight(1f))
        Txt("-" + fmtTime((dur - at).coerceAtLeast(0)), Type.t2.copy(fontSize = 12.sp), look.muted)
    }
}

/** "Back 15 s" / "forward 15 s" of a radio: a round arrow with 15 in it. */
@Composable
private fun Skip15(back: Boolean, onClick: () -> Unit) {
    val look = LocalTd.current
    Box(Modifier.size(52.dp).clip(CircleShape).press(onClick), contentAlignment = Alignment.Center) {
        Ico(if (back) Ic.back15 else Ic.ahead15, look.ink, 34.dp)
        Txt("15", Type.kicker.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), look.ink, Modifier.padding(top = 5.dp))
    }
}

/**
 * The A-B loops of the song: its loops on the left (tap to play or stop one), and while "Loop A-B" is on, the
 * A and B buttons on the right (A2/B2 for a second loop, and so on). A sets the start where the music is, B the end.
 */
@Composable
private fun LoopStrip(m: AppModel, uri: String) {
    val look = LocalTd.current
    val ab by AbLoop.state.collectAsStateWithLifecycle()
    if (ab.uri != uri || (!ab.editing && ab.loops.isEmpty())) return
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Ico(Ic.repeat, if (ab.active >= 0) look.accent else look.muted, 18.dp)
            ab.loops.forEachIndexed { i, l ->
                Chip("${i + 1} · ${fmtTime(l.a)}–${fmtTime(l.b)}", ab.active == i, {
                    AbLoop.toggle(i)
                    if (AbLoop.state.value.active == i) Td.player.seekTo(l.a)
                })
                if (ab.editing) Box(Modifier.size(22.dp).clip(CircleShape).clickable { AbLoop.remove(i) }, contentAlignment = Alignment.Center) { Ico(Ic.close, look.muted, 14.dp) }
            }
            if (ab.loops.isEmpty()) Txt(if (ab.pendingA >= 0) "A at ${fmtTime(ab.pendingA)} · now B" else "Tap A at the start, B at the end (or a line of the lyrics)", Type.t2.copy(fontSize = 12.sp), look.muted)
        }
        if (ab.active >= 0) {
            // Slower loop (to learn a song) and number of turns before the music goes on.
            Chip(when { ab.speed >= 1f -> "1×"; ab.speed >= .75f -> "0.75×"; else -> "0.5×" }, ab.speed < 1f, {
                AbLoop.setSpeed(when { ab.speed >= 1f -> .75f; ab.speed >= .75f -> .5f; else -> 1f })
            })
            Chip(if (ab.times == 0) "∞" else "${ab.times}×", ab.times > 0, {
                AbLoop.setTimes(when (ab.times) { 0 -> 2; 2 -> 4; 4 -> 8; else -> 0 })
            })
        }
        if (ab.editing) {
            val n = ab.nextNumber
            val aSet = ab.pendingA >= 0
            Box(Modifier.size(42.dp).clip(CircleShape).background(if (aSet) look.accentBrush else androidx.compose.ui.graphics.SolidColor(look.chip))
                .clickable { AbLoop.setA(Td.player.position) }, contentAlignment = Alignment.Center) {
                Txt("A$n", Type.t1.copy(fontSize = 14.sp), if (aSet) look.onAccent else look.ink)
            }
            Box(Modifier.size(42.dp).clip(CircleShape).background(androidx.compose.ui.graphics.SolidColor(if (aSet) look.ink else look.chip))
                .clickable {
                    m.say(AbLoop.setB(Td.player.position))
                    AbLoop.state.value.current?.let { Td.player.seekTo(it.a) }
                }, contentAlignment = Alignment.Center) {
                Txt("B$n", Type.t1.copy(fontSize = 14.sp), if (aSet) look.p.bg else look.muted)
            }
            IconBtn(Ic.check, { AbLoop.stopEditing() }, size = 36.dp)
        } else IconBtn(Ic.plus, { AbLoop.startEditing(uri) }, size = 36.dp)
    }
}

/**
 * The loops of the song on a thin rail under the progress bar: A and B of each loop are marked, and the handles
 * of the loop playing can be moved with a finger.
 */
@Composable
private fun LoopRail(uri: String, dur: Long) {
    val look = LocalTd.current
    val ab by AbLoop.state.collectAsStateWithLifecycle()
    if (ab.uri != uri || ab.loops.isEmpty() || dur <= 0) return
    // While a handle is dragged, the new place is shown here and saved when the finger is lifted.
    var drag by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val st = rememberUpdatedState(ab)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(22.dp).pointerInput(dur) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val s = st.value
            val loop = s.current ?: return@awaitEachGesture
            val w = size.width.toFloat()
            val ax = loop.a.toFloat() / dur * w; val bx = loop.b.toFloat() / dur * w
            val which = when {
                kotlin.math.abs(down.position.x - ax) < 40f -> 0
                kotlin.math.abs(down.position.x - bx) < 40f -> 1
                else -> return@awaitEachGesture
            }
            down.consume()
            var a = loop.a; var b = loop.b
            while (true) {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull() ?: break
                if (!ch.pressed) break
                val ms = (ch.position.x.coerceIn(0f, w) / w * dur).toLong()
                if (which == 0) a = ms.coerceAtMost(b - 300) else b = ms.coerceAtLeast(a + 300)
                drag = a to b
                ch.consume()
            }
            AbLoop.adjust(s.active, a, b)
            drag = null
        }
    }) {
        val w = size.width; val h = size.height; val mid = h / 2
        drawLine(look.muted.copy(alpha = .25f), Offset(0f, mid), Offset(w, mid), 2f)
        ab.loops.forEachIndexed { i, l0 ->
            val on = i == ab.active
            val l = if (on) drag?.let { AbLoop.Loop(it.first, it.second) } ?: l0 else l0
            val x1 = l.a.toFloat() / dur * w; val x2 = l.b.toFloat() / dur * w
            val c = if (on) look.accent else look.muted.copy(alpha = .6f)
            drawLine(c.copy(alpha = if (on) .55f else .35f), Offset(x1, mid), Offset(x2, mid), if (on) 6f else 4f, androidx.compose.ui.graphics.StrokeCap.Round)
            for (x in listOf(x1, x2)) {
                drawCircle(c, if (on) 9f else 5f, Offset(x, mid))
                if (on) drawCircle(Color.White, 3.5f, Offset(x, mid))
            }
        }
    }
}

@Composable
private fun PaneTabs(m: AppModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        for ((id, name) in listOf("cover" to "Cover", "lyrics" to "Lyrics", "queue" to "Up next")) {
            Chip(name, m.nowPane == id, { m.nowPane = id }, Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun Pane(m: AppModel, song: Song?, lyrics: LyricsState, pane: String) {
    when (pane) {
        "queue" -> QueuePane(m)
        else -> LyricsPane(m, song, lyrics, big = false)
    }
}

// ---------------- Lyrics ----------------

class LyricsState {
    var lyrics by mutableStateOf<Lyrics?>(null)
    var busy by mutableStateOf(false)
    var results by mutableStateOf<List<Lyrics>?>(null)
    var message by mutableStateOf("")
    /** Plain lyrics kept aside while "Synced lyrics only" is on. */
    var hiddenPlain by mutableStateOf<Lyrics?>(null)
    /** The words of the search by hand (the search view is open when not null). */
    var query by mutableStateOf<String?>(null)
}

/** An artist of the song playing: its page in the library, otherwise its page online. */
private fun openArtist(m: AppModel, name: String, online: Boolean) {
    if (!online || Td.repo.library.value.artist(name.lowercase()) != null) { m.go(Route.Artist(name.lowercase())); return }
    m.scope.launch {
        val a = com.musicflow.play.online.Deezer.artistByName(name)
        m.go(if (a != null) Route.WebArtist(a.id, a.name) else Route.Artist(name.lowercase()))
    }
}

/** The album of a song played from the internet: the library's own when it is there, otherwise its page online. */
private fun openWebAlbum(m: AppModel, album: String, artist: String, found: com.musicflow.play.online.Deezer.Track?) {
    val lib = Td.repo.library.value
    val who = Library.fold(Library.mainArtistOf(artist))
    lib.albums.firstOrNull { Library.fold(it.title) == Library.fold(album) && (who.isEmpty() || Library.fold(it.artist).contains(who)) }
        ?.let { m.go(Route.Album(it.key)); return }
    if (found != null && found.albumId > 0 && Library.fold(found.album) == Library.fold(album)) { m.go(Route.WebAlbum(found.albumId)); return }
    m.scope.launch {
        val id = try { com.musicflow.play.online.Deezer.searchAlbums(album, artist).firstOrNull()?.id } catch (e: Exception) { null }
        if (id != null && id > 0) m.go(Route.WebAlbum(id)) else m.say("This album was not found online")
    }
}

/** Download and favorite, for the song played from the internet (the player shows them next to its title). */
@Composable
private fun WebButtons(m: AppModel, web: Song, uri: String) {
    val look = LocalTd.current
    val remote = com.musicflow.play.online.Remote.parse(uri)
    // Its address in the favorites (and in the downloads): the playlist's own one, or one made from its title.
    val address = remember(uri, web.title, web.artist) {
        remote?.uri ?: com.musicflow.play.online.RemoteTrack(web.title, web.artist, web.album, (web.durationMs / 1000).toInt()).uri
    }
    if (com.musicflow.play.online.Online.supported) {
        val queue by com.musicflow.play.online.Online.queue.collectAsStateWithLifecycle()
        val key = com.musicflow.play.online.Remote.key(web.title, web.artist)
        val item = queue.lastOrNull { com.musicflow.play.online.Remote.key(it.song.title, it.song.artist) == key }
        when (item?.state) {
            null, "error", "stopped" -> IconBtn(Ic.download, {
                val o = remote?.toOnline() ?: com.musicflow.play.online.OnlineSong("rt:$key", web.title, web.artist, web.album,
                    (web.durationMs / 1000).toInt())
                com.musicflow.play.online.Online.download(listOf(o))
                m.say("Downloading “${web.title}”")
            }, plain = true, tint = look.ink)
            "done" -> Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Ico(Ic.check, look.accent) }
            else -> Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                Txt(if (item.state == "working") "${item.pct}%" else "…", Type.t2.copy(fontSize = 12.sp), look.accent)
            }
        }
    }
    val favs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val fav = remember(favs, web.title, web.artist) { Td.repo.isWebFavorite(web.title, web.artist) }
    IconBtn(if (fav) Ic.heartFilled else Ic.heart, {
        m.say(if (Td.repo.toggleWebFavorite(address)) "Added to your favorites" else "Removed from your favorites")
    }, plain = true, tint = if (fav) look.p.fav else look.ink)
}

/** The song played from the internet, as a song (only for its lyrics): kept by its title and artist. */
private fun streamSong(uri: String): Song? {
    // A song of an imported playlist played from the internet: its title, artist and length are in its address.
    com.musicflow.play.online.Remote.parse(uri)?.let { r ->
        if (r.title.isEmpty()) return null
        return Song(0, "stream:" + Library.fold("${r.artist}|${r.title}"), "", r.title, r.artist, r.album, "", "", 0, 0,
            r.durationSec * 1000L, "", "", 0, 0, false, 0, 0, 0)
    }
    if (!uri.startsWith("http")) return null
    // A live radio (iRadio): no lyrics for the name of the station.
    if (com.musicflow.play.player.Items.isRadio(Td.player.currentItem()?.takeIf { it.mediaId == uri })) return null
    val md = Td.player.currentItem()?.takeIf { it.mediaId == uri }?.mediaMetadata
    val title = md?.title?.toString()?.ifEmpty { null } ?: com.musicflow.play.PlaybackService.title.ifEmpty { return null }
    val artist = md?.artist?.toString() ?: com.musicflow.play.PlaybackService.artist
    val sec = Td.player.streamSeconds[uri] ?: 0
    return Song(0, "stream:" + Library.fold("$artist|$title"), "", title, artist, md?.albumTitle?.toString().orEmpty(), "", "", 0, 0,
        sec * 1000L, "", "", 0, 0, false, 0, 0, 0)
}

@Composable
fun rememberLyrics(song: Song?): LyricsState {
    val ctx = LocalContext.current
    val st = remember(song?.uri) { LyricsState() }
    LaunchedEffect(song?.uri) {
        if (song == null) return@LaunchedEffect
        st.busy = true
        val syncedOnly = Td.prefs.lyricsSyncedOnly.value
        var l = LyricsStore.local(ctx, song)
        // No lyrics, or plain ones while synced ones are wanted: look online, synced first.
        if ((l == null || (syncedOnly && !l.synced)) && Td.prefs.lyricsOnline.value) {
            val found = try { LyricsStore.online(song) } catch (e: Exception) { emptyList() }
            val pick = found.firstOrNull { it.synced } ?: if (l == null) found.firstOrNull() else null
            if (pick != null) { l = pick; LyricsStore.save(ctx, song, pick, false) }
            if (l == null) st.message = "No lyrics found for this song."
        }
        if (l != null && syncedOnly && !l.synced) {
            st.hiddenPlain = l
            st.message = "This song only has plain lyrics, without timing."
        } else st.lyrics = l
        st.busy = false
    }
    return st
}

@Composable
private fun LyricsPane(m: AppModel, song: Song?, st: LyricsState, big: Boolean) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val size by Td.prefs.lyricsSize.state.collectAsStateWithLifecycle()
    val l = st.lyrics
    val results = st.results
    // The search view opens by itself when asked from the settings.
    LaunchedEffect(m.lyricsSearch, song?.uri) {
        if (m.lyricsSearch && song != null) { m.lyricsSearch = false; openSearch(scope, song, st) }
    }
    val query = st.query
    if (query != null) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(query, { st.query = it }, "Title and artist", Modifier.weight(1f), icon = Ic.search, onDone = { searchLyrics(scope, song, st) })
                IconBtn(Ic.close, { st.query = null; st.results = null }, size = 40.dp)
            }
            Txt("Pick the lyrics of this song. “Same song” means the title, the artist and the length match.", Type.t2.copy(fontSize = 12.sp), look.muted, Modifier.padding(vertical = 8.dp), maxLines = 3)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (st.busy) Txt("Searching…", Type.body, look.muted, Modifier.padding(8.dp))
                else if (results != null && results.isEmpty()) Txt("Nothing found. Try other words (title and artist only).", Type.body, look.muted, Modifier.padding(8.dp), maxLines = 3)
                for (r in results.orEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).glass(look, RoundedCornerShape(18.dp)).press({
                        st.lyrics = r; st.results = null; st.query = null; st.hiddenPlain = null
                        if (song != null) scope.launch { LyricsStore.save(ctx, song, r, Td.prefs.lyricsSaveToFile.value) }
                    }, scaleTo = .98f).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Kicker((if (r.synced) "Synced" else "Plain text") + (if (r.forSec > 0) " · " + fmtTime(r.forSec * 1000L) else ""), Modifier.weight(1f))
                            if (r.checked) Txt("Same song", Type.kicker, look.accent)
                        }
                        Txt(r.forTitle.ifEmpty { "?" } + " · " + r.forArtist, Type.t1, maxLines = 2)
                        Txt(r.plain.lines().filter { it.isNotBlank() }.take(2).joinToString(" / "), Type.t2, look.muted, maxLines = 2)
                    }
                }
            }
        }
        return
    }
    if (l == null) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Ico(Ic.lyrics, look.muted, 44.dp)
            Spacer(Modifier.height(12.dp))
            Txt(if (st.busy) "Looking for the lyrics…" else st.message.ifEmpty { "No lyrics for this song." }, Type.body, look.muted)
            Spacer(Modifier.height(14.dp))
            if (!st.busy && song != null) Btn("Search online", { openSearch(scope, song, st) }, icon = Ic.search, kind = BtnKind.Primary)
            val plain = st.hiddenPlain
            if (!st.busy && plain != null) Btn("Show the text anyway", { st.lyrics = plain; st.hiddenPlain = null }, Modifier.padding(top = 8.dp))
        }
        return
    }
    val pos = remember { mutableLongStateOf(0L) }
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val karaoke by Td.prefs.lyricsKaraoke.state.collectAsStateWithLifecycle()
    // The position read from the player itself (not the remote control's estimate): the lyrics stay in time. Very
    // often only for the karaoke fill; the lines themselves change at most a few times a second.
    LaunchedEffect(ps.playing, song?.uri, karaoke) {
        while (true) { pos.longValue = com.musicflow.play.PlaybackService.exo?.currentPosition ?: Td.player.position; delay(if (!ps.playing) 600 else if (karaoke) 50 else 100) }
    }
    // Timing of these lyrics, moved by hand (+ = the words come earlier), kept per song.
    var offset by remember(song?.uri) { mutableLongStateOf(song?.let { lyricsOffset(it.uri) } ?: 0L) }
    // The line being sung: the page is redrawn only when it changes, not at every position read.
    val idx by remember(l, song?.uri) { derivedStateOf { l.indexAt(pos.longValue + 250 + offset) } }
    val list = rememberLazyListState()
    val ab by AbLoop.state.collectAsStateWithLifecycle()
    val loopHere = ab.uri == ps.uri
    // Scrolled by hand: the lyrics stay where they were put, then follow the song again a few seconds later.
    var free by remember { mutableStateOf(false) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    val freeSec by Td.prefs.lyricsFreeScroll.state.collectAsStateWithLifecycle()
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect {
            if (it is DragInteraction.Start || it is DragInteraction.Stop || it is DragInteraction.Cancel) { free = true; touchedAt = System.currentTimeMillis() }
        }
    }
    LaunchedEffect(touchedAt, free) {
        if (!free) return@LaunchedEffect
        delay(freeSec * 1000L)
        while (list.isScrollInProgress) delay(300)
        free = false
    }
    LaunchedEffect(idx, free) { if (!free && idx >= 0) list.animateScrollToItem(maxOf(0, idx - 2)) }
    Column(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = if (big) 160.dp else 24.dp)) {
            if (l.synced) itemsIndexed(l.lines) { i, line ->
                val active = i == idx
                val end = l.lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4000)
                val loop = if (loopHere) ab.current else null
                val inLoop = (loop != null && line.timeMs >= loop.a - 50 && line.timeMs < loop.b) ||
                    (loopHere && ab.pendingA >= 0 && line.timeMs == ab.pendingA)
                val a by animateFloatAsState(if (active) 1f else if (inLoop) .8f else if (i < idx) .38f else .55f, tween(260), label = "ly")
                val s by animateFloatAsState(if (active) 1.04f else 1f, tween(260), label = "lys")
                val shown = if (active && karaoke && line.text.isNotBlank()) sung(line, end, pos.longValue + 250 + offset, look.ink) else AnnotatedString(line.text.ifBlank { "♪" })
                Text(shown, Modifier.fillMaxWidth().graphicsLayer { alpha = a; scaleX = s; scaleY = s; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (big) .5f else 0f, .5f) }
                    .clip(RoundedCornerShape(12.dp)).background(if (inLoop) look.accent.copy(alpha = .14f) else Color.Transparent)
                    .press({
                        // While the loop buttons are shown, a line sets A (its start) then B (its end).
                        if (loopHere && ab.editing) {
                            if (ab.pendingA < 0) AbLoop.setA(line.timeMs) else { m.say(AbLoop.setB(end)); Td.player.seekTo(AbLoop.state.value.current?.a ?: line.timeMs) }
                        } else { Td.player.seekTo(line.timeMs - offset); free = false }
                    }, onLong = {
                        // Long press: share this line (and the next one) as a picture.
                        if (song != null) shareLyrics(ctx, scope, song, l.lines.drop(i).take(2).map { it.text }.filter { it.isNotBlank() })
                    }, scaleTo = .98f).padding(vertical = 7.dp, horizontal = 4.dp),
                    color = look.ink, fontSize = (if (big) size + 8 else size).sp, fontWeight = FontWeight.ExtraBold, lineHeight = ((if (big) size + 8 else size) * 1.25f).sp,
                    textAlign = if (big) TextAlign.Center else TextAlign.Start)
            } else item {
                Text(l.plain, color = look.ink, fontSize = (size - 6).sp, lineHeight = ((size - 6) * 1.5f).sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (free && l.synced) Chip("Back to the song", true, { free = false }, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), icon = Ic.lyrics)
      }
        val tools by Td.prefs.lyricsTools.state.collectAsStateWithLifecycle()
        if (tools && !big && l.synced) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Kicker("Timing", Modifier.weight(1f))
            fun move(d: Long) { offset += d; song?.let { setLyricsOffset(it.uri, offset) } }
            Chip("−0.5 s", false, { move(-500) })
            Chip(if (offset == 0L) "0 s" else "%+.1f s".format(offset / 1000f), offset != 0L, { offset = 0; song?.let { setLyricsOffset(it.uri, 0) } })
            Chip("+0.5 s", false, { move(500) })
        }
        if (tools && !big) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Kicker(l.source, Modifier.weight(1f))
            Btn("Wrong lyrics?", { if (song != null) openSearch(scope, song, st) }, icon = Ic.search)
            IconBtn(Ic.minus, { Td.prefs.lyricsSize.value = (size - 2).coerceAtLeast(16) }, size = 36.dp)
            IconBtn(Ic.plus, { Td.prefs.lyricsSize.value = (size + 2).coerceAtMost(44) }, size = 36.dp)
        }
    }
}

private fun lyricsOffset(uri: String): Long = Td.prefs.sp.getLong("lyrics_offset:" + uri.hashCode(), 0L)
private fun setLyricsOffset(uri: String, ms: Long) { Td.prefs.sp.edit().putLong("lyrics_offset:" + uri.hashCode(), ms).apply() }

/**
 * The line being sung, filled as it is sung (karaoke): word by word when the lyrics give the time of each word,
 * else smoothly across the line.
 */
private fun sung(line: com.musicflow.play.media.LyricLine, end: Long, at: Long, ink: Color): AnnotatedString {
    val dim = SpanStyle(color = ink.copy(alpha = .38f))
    val full = SpanStyle(color = ink)
    return buildAnnotatedString {
        if (line.words.isNotEmpty()) {
            line.words.forEachIndexed { k, (t, w) ->
                withStyle(if (t <= at) full else dim) { append(w) }
                if (k < line.words.lastIndex) append(" ")
            }
        } else {
            val text = line.text
            val f = ((at - line.timeMs).toFloat() / (end - line.timeMs).coerceAtLeast(300)).coerceIn(0f, 1f)
            val n = (text.length * f).toInt()
            withStyle(full) { append(text.substring(0, n)) }
            withStyle(dim) { append(text.substring(n)) }
        }
    }
}

/** A picture of the lines with the cover, in its colors, shared with any app (Instagram, WhatsApp…). */
private fun shareLyrics(ctx: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, song: Song, lines: List<String>) {
    if (lines.isEmpty()) return
    scope.launch {
        val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val cover = try { Artwork.load(ctx, song.uri, song.path, 480) } catch (e: Exception) { null }
            LyricsCard.draw(ctx, cover, song.title, song.artist, lines, cover?.let { Artwork.mainColor(song.uri, it) })
        } ?: return@launch
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fichiers", file)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("image/png")
            .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { ctx.startActivity(android.content.Intent.createChooser(send, "Share the lyrics").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }
}

private fun openSearch(scope: kotlinx.coroutines.CoroutineScope, song: Song, st: LyricsState) {
    st.query = (LyricsStore.cleanTitle(song.title) + " " + song.mainArtist.takeIf { it.isNotBlank() && !song.title.contains(it, true) }.orEmpty()).trim()
    st.results = null
    searchLyrics(scope, song, st)
}

private fun searchLyrics(scope: kotlinx.coroutines.CoroutineScope, song: Song?, st: LyricsState) {
    val q = st.query?.takeIf { it.isNotBlank() } ?: return
    st.busy = true
    scope.launch {
        st.results = try { LyricsStore.search(q, song) } catch (e: Exception) { emptyList() }
        st.busy = false
    }
}

@Composable
private fun FullLyrics(m: AppModel, song: Song?, st: LyricsState) {
    val ps by Td.player.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.close, { m.lyricsFull = false })
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Txt(song?.title ?: "", Type.t1); Txt(song?.artist ?: "", Type.t2, LocalTd.current.muted)
            }
            IconBtn(if (ps.playing) Ic.pause else Ic.play, { Td.player.toggle() })
        }
        Box(Modifier.weight(1f).padding(horizontal = 22.dp)) { LyricsPane(m, song, st, big = true) }
    }
}

// ---------------- Queue ----------------

@Composable
private fun QueuePane(m: AppModel) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val pos = ps.order.indexOf(ps.index)
    val upcoming = if (pos >= 0) ps.order.drop(pos + 1) else emptyList()
    val list = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Up next", Type.h2)
                Txt("${upcoming.size} songs" + if (ps.shuffle) " · shuffled" else "", Type.t2, look.muted)
            }
            SleepChip()
            Spacer(Modifier.width(8.dp))
            Btn("Clear", { Td.player.clearQueue() }, kind = BtnKind.Ghost)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), state = list) {
            itemsIndexed(upcoming, key = { i, q -> "$q-$i" }) { i, qi ->
                val qu = ps.queue.getOrNull(qi) ?: ""
                val s = lib.byUri[qu] ?: com.musicflow.play.online.Remote.parse(qu)?.asSong() ?: return@itemsIndexed
                SongRow(s, false, false, { Td.player.jumpTo(qi) }, { m.menu(s, MenuContext(queueIndex = qi)) }, trailing = {
                    Row {
                        if (!ps.shuffle && i > 0) IconBtn(Ic.up, { Td.player.move(qi, qi - 1) }, plain = true, size = 32.dp, tint = look.muted)
                        IconBtn(Ic.close, { Td.player.removeAt(qi) }, plain = true, size = 32.dp, tint = look.muted)
                    }
                })
            }
            // Where the queue ends: what comes after it.
            item(key = "autoplay") {
                val auto by Td.prefs.autoplay.state.collectAsStateWithLifecycle()
                Spacer(Modifier.height(6.dp))
                com.musicflow.play.ui.ToggleRow("Autoplay", if (auto) "Then similar songs of your library" else "The music stops at the end of the queue", auto, Ic.play) { Td.prefs.autoplay.value = it }
            }
        }
    }
}

@Composable
fun SleepChip() {
    val at by PlaybackService.sleepAt.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(at) { while (at > 0) { now = System.currentTimeMillis(); delay(1000) } }
    if (at != 0L) Chip(if (at == -1L) "Stops after this song" else "Stops in " + fmtTime(at - now), true, { PlaybackService.sleepAt.value = 0L }, icon = Ic.timer)
}

/** The ⋮ of the player: the less used buttons of its top bar, then the song's own menu. */
@Composable
fun PlayerMoreSheet(m: AppModel) {
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val muted by Td.player.muted.collectAsStateWithLifecycle()
    val song = lib.byUri[ps.uri]
    val radio = song == null && com.musicflow.play.player.Items.isRadio(Td.player.currentItem()?.takeIf { it.mediaId == ps.uri })
    fun close() { m.playerMore = false }
    com.musicflow.play.ui.MenuItem(if (muted) Ic.vol else Ic.mute, if (muted) "Sound on" else "Mute") {
        close(); Td.player.setMuted(!muted); m.say(if (muted) "Sound on" else "Muted")
    }
    if (!radio) {
        if (com.musicflow.play.online.Online.supported) com.musicflow.play.ui.MenuItem(Ic.video, "Music video") { close(); m.videoOpen = true }
        com.musicflow.play.ui.MenuItem(Ic.expand, "Full-screen lyrics") { close(); m.lyricsFull = true }
        com.musicflow.play.ui.MenuItem(Ic.car, "Car mode") { close(); m.carMode = true }
        // The sound on the computer's speakers; the songs stay on the phone.
        if (com.musicflow.play.online.PcRemote.pc.value != null && song != null) com.musicflow.play.ui.MenuItem(Ic.cast, "Play on your computer") {
            close(); m.say(com.musicflow.play.online.PcRemote.moveToComputer() ?: "Playing on your computer")
        }
        val target = song ?: com.musicflow.play.online.Remote.parse(ps.uri)?.asSong()
        if (target != null) com.musicflow.play.ui.MenuItem(Ic.more, "Song options") { close(); m.menu(target) }
    }
}

/** AI karaoke on (3.0): what it is doing for this song (downloading, removing the voice…), with a button to stop it. */
@Composable
private fun AiKaraokeLine(uri: String) {
    val look = LocalTd.current
    val VS = com.musicflow.play.audio.VoiceSplit
    val mode by VS.mode.collectAsStateWithLifecycle()
    val status by VS.status.collectAsStateWithLifecycle()
    val ready by VS.ready.collectAsStateWithLifecycle()
    if (mode == VS.OFF) return
    val text = remember(mode, status, ready, uri) {
        when {
            status.isNotEmpty() -> status
            !VS.canSplit(uri) -> "AI karaoke works on the songs downloaded on the phone"
            VS.isReady(uri) -> if (mode == VS.NO_VOICE) "AI karaoke: the voice is removed" else "AI karaoke: the voice alone"
            else -> "AI karaoke: getting ready…"
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Ico(Ic.mic, look.accent, 18.dp)
        Txt(text, Type.t2.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), look.muted, Modifier.weight(1f), maxLines = 2)
        Btn("Off", { VS.setMode(VS.OFF) })
    }
}
