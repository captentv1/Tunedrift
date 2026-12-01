package com.musicflow.play.dj

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.press
import com.musicflow.play.ui.rememberCover
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

private val Ink = Color(0xFFF2F5FF)
private val Dim = Color(0xFFF2F5FF).copy(alpha = .55f)
private val PanelBg = Color.White.copy(alpha = .06f)
private val PanelLine = Color.White.copy(alpha = .12f)
/** Liquid glass: a light frosted fill, brighter at the top, with a thin bright edge. */
private val GlassFill = Brush.verticalGradient(listOf(Color.White.copy(alpha = .11f), Color.White.copy(alpha = .035f)))
private val GlassEdge = Brush.verticalGradient(listOf(Color.White.copy(alpha = .32f), Color.White.copy(alpha = .05f)))
private val HotColors = listOf(0xFFFF4F7B, 0xFF29E0E8, 0xFFFFC53D, 0xFF8C6BFF, 0xFF3DDC84, 0xFFFF8A3D, 0xFF4FA3FF, 0xFFE85CFF).map { Color(it) }

private fun hex(s: String, fallback: Color) = try { Color(android.graphics.Color.parseColor(s)) } catch (e: Exception) { fallback }

/** The DJ mode: waveforms on top, two turntables, the mixer in the middle, pads under each deck. */
@Composable
fun DjScreen(engine: DjEngine, onClose: () -> Unit) {
    val coverColors by Td.prefs.djCoverColors.state.collectAsStateWithLifecycle()
    val colorA = deckColor(engine.a, hex(Td.prefs.djAccentA.value, Color(0xFF29E0E8)), coverColors)
    val colorB = deckColor(engine.b, hex(Td.prefs.djAccentB.value, Color(0xFFFF4F7B)), coverColors)
    var loadTo by remember { mutableStateOf(-1) }
    var vinyl by remember { mutableStateOf(true) }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame.longValue = it } }
    LaunchedEffect(engine.cross, engine.master, engine.a.volume, engine.b.volume, engine.a.gain, engine.b.gain, engine.curve, engine.samplerVolume) { engine.applyVolumes() }
    BackHandler { if (loadTo >= 0) loadTo = -1 else onClose() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF05060C))) {
        val compact = maxHeight < 400.dp
        val wide = maxWidth > 820.dp
        DjBackdrop(engine, colorA, colorB, frame)
        CoverGlow(engine.a, Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(.5f))
        CoverGlow(engine.b, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.5f))
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            TopBar(engine, vinyl, { vinyl = it }, onClose, frame)
            Spacer(Modifier.height(4.dp))
            ScrollWave(engine.a, colorA, if (compact) 34.dp else 46.dp, frame) { loadTo = 0 }
            Spacer(Modifier.height(3.dp))
            ScrollWave(engine.b, colorB, if (compact) 34.dp else 46.dp, frame) { loadTo = 1 }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeckPanel(engine, engine.a, colorA, false, vinyl, compact, frame, Modifier.weight(1f)) { loadTo = 0 }
                Mixer(engine, colorA, colorB, compact, frame, Modifier.width(if (wide) 300.dp else 232.dp).fillMaxHeight())
                DeckPanel(engine, engine.b, colorB, true, vinyl, compact, frame, Modifier.weight(1f)) { loadTo = 1 }
            }
        }
        LoadSheet(loadTo, if (loadTo == 1) colorB else colorA, onPick = { s ->
            engine.deck(loadTo).load(s)
            loadTo = -1
        }, onTakeOver = { s, at ->
            // The song playing in the app goes on in the deck, from the same moment.
            engine.deck(loadTo).load(s, autoPlay = true, startMs = at)
            loadTo = -1
        }, onDismiss = { loadTo = -1 })
    }
}

@Composable
private fun DjBackdrop(engine: DjEngine, a: Color, b: Color, frame: androidx.compose.runtime.State<Long>) {
    Canvas(Modifier.fillMaxSize()) {
        frame.value
        val la = engine.a.meter.bass.coerceIn(0f, 1f); val lb = engine.b.meter.bass.coerceIn(0f, 1f)
        val (ga, gb) = engine.crossGains()
        val ra = size.minDimension * (0.55f + la * 0.25f * ga)
        val rb = size.minDimension * (0.55f + lb * 0.25f * gb)
        drawCircle(Brush.radialGradient(listOf(a.copy(alpha = .10f + .22f * la * ga), Color.Transparent), Offset(size.width * .18f, size.height * .75f), ra), ra, Offset(size.width * .18f, size.height * .75f))
        drawCircle(Brush.radialGradient(listOf(b.copy(alpha = .10f + .22f * lb * gb), Color.Transparent), Offset(size.width * .82f, size.height * .75f), rb), rb, Offset(size.width * .82f, size.height * .75f))
        drawCircle(Brush.radialGradient(listOf(Color(0x228C6BFF), Color.Transparent), Offset(size.width * .5f, 0f), size.minDimension * .7f), size.minDimension * .7f, Offset(size.width * .5f, 0f))
    }
}

private fun Modifier.panel(radius: Dp = 18.dp) = this.clip(RoundedCornerShape(radius)).background(GlassFill).border(1.dp, GlassEdge, RoundedCornerShape(radius))

/** The color of a deck: the main color of its cover (made bright enough on black), or the chosen color. */
@Composable
private fun deckColor(deck: Deck, fallback: Color, fromCover: Boolean): Color {
    val cover = rememberCover(deck.song, 96)
    val target = remember(deck.song?.uri, cover, fromCover) {
        val s = deck.song
        if (!fromCover || s == null || cover == null) fallback else {
            val c = com.musicflow.play.media.Artwork.mainColor(s.uri, cover.asAndroidBitmap())
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c, hsv)
            hsv[1] = hsv[1].coerceIn(.45f, .9f); hsv[2] = hsv[2].coerceAtLeast(.85f)
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
    return androidx.compose.animation.animateColorAsState(target, androidx.compose.animation.core.tween(700), label = "deck").value
}

/** The cover of a deck, very blurred behind its side of the screen (Android 12 and newer). */
@Composable
private fun CoverGlow(deck: Deck, modifier: Modifier) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    val cover = rememberCover(deck.song, 160) ?: return
    Image(cover, null, modifier.graphicsLayer { alpha = .22f }.blur(60.dp), contentScale = ContentScale.Crop)
}

// ---------------------------------------------------------------- top bar

@Composable
private fun TopBar(engine: DjEngine, vinyl: Boolean, setVinyl: (Boolean) -> Unit, onClose: () -> Unit, frame: androidx.compose.runtime.State<Long>) {
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(GlassFill).border(1.dp, GlassEdge, CircleShape).press({ onClose() }), contentAlignment = Alignment.Center) { Ico(Ic.back, Ink, 18.dp) }
        Txt("TUNEDRIFT", Type.wordmark.copy(fontSize = 12.sp), Ink.copy(alpha = .9f))
        Txt("DJ", Type.wordmark.copy(fontSize = 12.sp, fontWeight = FontWeight.Black), Color(0xFF29E0E8))
        Spacer(Modifier.width(4.dp))
        MasterVu(engine, frame, Modifier.width(70.dp).height(14.dp))
        Spacer(Modifier.weight(1f))
        BarChip(if (engine.automix) "AUTOMIX ON" else "AUTOMIX", engine.automix) {
            val lib = Td.repo.library.value
            val pool = lib.favorites.takeIf { it.size >= 6 } ?: lib.songs
            engine.setAutomix(!engine.automix, pool)
        }
        BarChip("VINYL", vinyl) { setVinyl(!vinyl) }
        BarChip("KEY LOCK", engine.keyLock) { engine.setKeyLockOn(!engine.keyLock) }
        BarChip("±${engine.pitchRange}%", false) { engine.changePitchRange(when (engine.pitchRange) { 8 -> 16; 16 -> 50; else -> 8 }) }
        BarChip(if (engine.curve == "cut") "CUT" else "SMOOTH", engine.curve == "cut") { engine.setCurveTo(if (engine.curve == "cut") "smooth" else "cut") }
    }
}

@Composable
private fun BarChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp).clip(RoundedCornerShape(50))
            .background(if (on) Brush.horizontalGradient(listOf(Color(0xFF29E0E8), Color(0xFF8C6BFF))) else GlassFill)
            .border(1.dp, if (on) Brush.verticalGradient(listOf(Color.White.copy(alpha = .6f), Color.Transparent)) else GlassEdge, RoundedCornerShape(50))
            .press(onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, Type.kicker.copy(fontSize = 10.sp), if (on) Color(0xFF05060C) else Ink) }
}

@Composable
private fun MasterVu(engine: DjEngine, frame: androidx.compose.runtime.State<Long>, modifier: Modifier) {
    Canvas(modifier) {
        frame.value
        val (ga, gb) = engine.crossGains()
        val lvl = maxOf(engine.a.meter.level * ga * engine.a.volume, engine.b.meter.level * gb * engine.b.volume) * engine.master
        val n = 14
        val w = size.width / n
        for (i in 0 until n) {
            val on = lvl * 1.4f > i.toFloat() / n
            val c = when { i >= n - 2 -> Color(0xFFFF4F7B); i >= n - 5 -> Color(0xFFFFC53D); else -> Color(0xFF3DDC84) }
            drawRoundRect(if (on) c else Color.White.copy(alpha = .08f), Offset(i * w + 1, 0f), Size(w - 2, size.height), CornerRadius(2f))
        }
    }
}

// ---------------------------------------------------------------- waveforms

@Composable
private fun ScrollWave(deck: Deck, color: Color, height: Dp, frame: androidx.compose.runtime.State<Long>, onLoad: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(height).panel(12.dp)) {
        val a = deck.analysis
        Canvas(Modifier.fillMaxSize().pointerInput(deck) {
            detectHorizontalDragGestures { ch, dx ->
                ch.consume()
                val ms = (-dx / size.width * 8000).toLong()
                deck.scratchBy(ms)
            }
        }) {
            frame.value
            val w = size.width; val h = size.height; val mid = h / 2
            if (a != null) {
                val window = 8000f // ms across the width
                val pos = deck.position.toFloat()
                val msPerPx = window / w
                val step = 2f
                var x = 0f
                while (x < w) {
                    val t = pos + (x - w / 2) * msPerPx
                    val i = (t / a.blockMs).toInt()
                    if (i >= 0 && i < a.peaks.size) {
                        val past = t < pos
                        val lo = a.lows[i]; val hi = a.highs[i]; val pk = a.peaks[i]
                        val alpha = if (past) .45f else 1f
                        drawLine(Color.White.copy(alpha = .16f * alpha), Offset(x, mid - pk * mid * .95f), Offset(x, mid + pk * mid * .95f), step)
                        drawLine(color.copy(alpha = alpha), Offset(x, mid - lo * mid * .9f), Offset(x, mid + lo * mid * .9f), step)
                        drawLine(Color.White.copy(alpha = .75f * alpha), Offset(x, mid - hi * mid * .55f), Offset(x, mid + hi * mid * .55f), step * .6f)
                    }
                    x += step + 0.5f
                }
                // Beat grid (each bar brighter).
                if (a.bpm > 0) {
                    val beat = a.beatMs
                    val first = ((pos - window / 2 - a.firstBeatMs) / beat).toInt() - 1
                    for (k in first..first + (window / beat).toInt() + 2) {
                        val t = a.firstBeatMs + k * beat
                        val bx = w / 2 + (t - pos) / msPerPx
                        if (bx < 0 || bx > w) continue
                        val bar = Math.floorMod(k, 4) == 0
                        drawLine(Color.White.copy(alpha = if (bar) .45f else .14f), Offset(bx, 0f), Offset(bx, if (bar) h else h * .2f), if (bar) 2f else 1f)
                    }
                }
                if (deck.loopIn >= 0 && deck.loopOut > deck.loopIn) {
                    val x1 = w / 2 + (deck.loopIn - pos) / msPerPx; val x2 = w / 2 + (deck.loopOut - pos) / msPerPx
                    drawRect(Color(0xFF3DDC84).copy(alpha = if (deck.looping) .22f else .08f), Offset(x1, 0f), Size(x2 - x1, h))
                }
                fun marker(ms: Long, c: Color) {
                    val mx = w / 2 + (ms - pos) / msPerPx
                    if (mx in 0f..w) { drawLine(c, Offset(mx, 0f), Offset(mx, h), 3f); drawCircle(c, 5f, Offset(mx, 5f)) }
                }
                marker(deck.cue, Color(0xFFFFC53D))
                deck.hot.forEachIndexed { i, v -> if (v >= 0) marker(v, HotColors[i]) }
            } else if (deck.song != null) {
                val p = deck.analyzing.coerceAtLeast(0f)
                drawRect(color.copy(alpha = .25f), Offset.Zero, Size(w * p, h))
            }
            drawLine(Color.White, Offset(w / 2, 0f), Offset(w / 2, h), 3f)
        }
        Row(Modifier.align(Alignment.TopStart).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (deck.index == 0) "A" else "B", Type.kicker.copy(fontSize = 10.sp, fontWeight = FontWeight.Black), color)
            Spacer(Modifier.width(6.dp))
            when {
                deck.song == null -> Txt("Tap to load a song", Type.t2.copy(fontSize = 11.sp), Dim, Modifier.clickable { onLoad() })
                deck.analysis == null && deck.analyzing >= 0 -> Txt("Reading the beats… ${(deck.analyzing * 100).roundToInt()} %", Type.t2.copy(fontSize = 11.sp), Dim)
                else -> {}
            }
        }
    }
}

@Composable
private fun Overview(deck: Deck, color: Color, frame: androidx.compose.runtime.State<Long>, modifier: Modifier) {
    val a = deck.analysis
    val dur = rememberUpdatedState(deck.duration)
    Canvas(modifier.pointerInput(deck) {
        detectTapGestures { o -> if (dur.value > 0) deck.seek((o.x / size.width * dur.value).toLong()) }
    }.pointerInput(deck) {
        detectHorizontalDragGestures { ch, _ -> ch.consume(); if (dur.value > 0) deck.seek((ch.position.x.coerceIn(0f, size.width.toFloat()) / size.width * dur.value).toLong()) }
    }) {
        frame.value
        val w = size.width; val h = size.height; val mid = h / 2
        val played = if (deck.duration > 0) deck.position.toFloat() / deck.duration else 0f
        if (a != null && a.peaks.isNotEmpty()) {
            val cols = (w / 2).toInt().coerceAtLeast(1)
            for (c in 0 until cols) {
                val from = (c.toLong() * a.peaks.size / cols).toInt(); val to = ((c + 1).toLong() * a.peaks.size / cols).toInt().coerceAtLeast(from + 1)
                var m = 0f; for (i in from until to.coerceAtMost(a.peaks.size)) if (a.peaks[i] > m) m = a.peaks[i]
                val x = c * 2f
                drawLine(if (x / w < played) color.copy(alpha = .4f) else color, Offset(x, mid - m * mid), Offset(x, mid + m * mid), 1.5f)
            }
        } else drawLine(Color.White.copy(alpha = .15f), Offset(0f, mid), Offset(w, mid), 2f)
        drawLine(Color.White, Offset(w * played, 0f), Offset(w * played, h), 2f)
    }
}

// ---------------------------------------------------------------- deck

@Composable
private fun DeckPanel(engine: DjEngine, deck: Deck, color: Color, mirror: Boolean, vinyl: Boolean, compact: Boolean, frame: androidx.compose.runtime.State<Long>, modifier: Modifier, onLoad: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Column(modifier.fillMaxHeight().panel().padding(8.dp)) {
        // Song, tempo and time.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onLoad() }) {
            Art(deck.song, 30.dp, shape = RoundedCornerShape(8.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Txt(deck.song?.title ?: "Load a song", Type.t1.copy(fontSize = 13.sp), Ink)
                Txt(deck.song?.artist ?: "Tap here", Type.t2.copy(fontSize = 11.sp), Dim)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(if (deck.bpm > 0) "%.1f".format(deck.bpm) else "—", Type.t1.copy(fontSize = 15.sp, fontWeight = FontWeight.Black), color)
                Txt("-" + fmtTime(deck.remaining), Type.t2.copy(fontSize = 10.sp), Dim)
            }
        }
        Spacer(Modifier.height(4.dp))
        Overview(deck, color, frame, Modifier.fillMaxWidth().height(if (compact) 14.dp else 20.dp))
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (!mirror) { PitchFader(engine, deck, color, Modifier.width(34.dp).fillMaxHeight()); Spacer(Modifier.width(6.dp)) }
            else { Transport(engine, deck, color, compact); Spacer(Modifier.width(6.dp)) }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Platter(deck, color, vinyl, frame, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
            }
            if (!mirror) { Spacer(Modifier.width(6.dp)); Transport(engine, deck, color, compact) }
            else { Spacer(Modifier.width(6.dp)); PitchFader(engine, deck, color, Modifier.width(34.dp).fillMaxHeight()) }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("HOT CUE", "LOOP", "FX", "SAMPLER").forEachIndexed { i, t ->
                val on = tab == i
                Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(6.dp)).background(if (on) color.copy(alpha = .22f) else Color.Transparent).clickable { tab = i }, contentAlignment = Alignment.Center) {
                    Txt(t, Type.kicker.copy(fontSize = 9.sp), if (on) color else Dim)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Pads(engine, deck, color, tab, if (compact) 30.dp else 38.dp)
    }
}

@Composable
private fun Transport(engine: DjEngine, deck: Deck, color: Color, compact: Boolean) {
    val s = if (compact) 40.dp else 48.dp
    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
        RoundKey("SYNC", s, color, false) { deck.syncTo(engine.other(deck)) }
        // CUE reacts on press and on release (held: plays from the cue point).
        Box(
            Modifier.size(s).clip(CircleShape).background(Color(0xFFFFC53D).copy(alpha = .14f)).border(1.5.dp, Color(0xFFFFC53D), CircleShape)
                .pointerInput(deck) { awaitEachGesture { awaitFirstDown(); deck.cuePress(); while (true) { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) break }; deck.cueRelease() } },
            contentAlignment = Alignment.Center,
        ) { Txt("CUE", Type.kicker.copy(fontSize = 11.sp, fontWeight = FontWeight.Black), Color(0xFFFFC53D)) }
        Box(
            Modifier.size(s).clip(CircleShape)
                .background(if (deck.playing) Brush.linearGradient(listOf(color, color.copy(alpha = .6f))) else Brush.linearGradient(listOf(PanelBg, PanelBg)))
                .border(1.5.dp, color, CircleShape).press({ deck.toggle() }),
            contentAlignment = Alignment.Center,
        ) { Ico(if (deck.playing) Ic.pause else Ic.play, if (deck.playing) Color(0xFF05060C) else color, 22.dp) }
    }
}

@Composable
private fun RoundKey(text: String, size: Dp, color: Color, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(if (on) color else PanelBg).border(1.dp, color.copy(alpha = .7f), CircleShape).press(onClick), contentAlignment = Alignment.Center) {
        Txt(text, Type.kicker.copy(fontSize = 10.sp, fontWeight = FontWeight.Black), if (on) Color(0xFF05060C) else color)
    }
}

/** The turntable: a record that turns with the song, the cover as its label. Touch it to hold, turn it to scratch or nudge. */
@Composable
private fun Platter(deck: Deck, color: Color, vinyl: Boolean, frame: androidx.compose.runtime.State<Long>, modifier: Modifier) {
    val px = with(LocalDensity.current) { 160.dp.toPx().toInt() }
    val cover = rememberCover(deck.song, px)
    val vinylNow = rememberUpdatedState(vinyl)
    Box(modifier.pointerInput(deck) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val c = Offset(size.width / 2f, size.height / 2f)
            var last = atan2(down.position.y - c.y, down.position.x - c.x)
            var lastT = down.uptimeMillis
            var pending = 0f; var lastSeek = 0L
            val scratch = vinylNow.value && deck.song != null
            deck.touching = true
            if (scratch) deck.hold(true)
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                val ang = atan2(ch.position.y - c.y, ch.position.x - c.x)
                var d = ang - last
                if (d > PI) d -= (2 * PI).toFloat()
                if (d < -PI) d += (2 * PI).toFloat()
                val dt = (ch.uptimeMillis - lastT).coerceAtLeast(1L)
                last = ang; lastT = ch.uptimeMillis
                val deg = Math.toDegrees(d.toDouble()).toFloat()
                deck.spin = (deck.spin + deg + 360f) % 360f
                if (scratch || !deck.player.isPlaying) {
                    // One turn of the record = 1.8 s of music, as a real 33 rpm record.
                    val ms = deg / 360f * 1800f
                    if (ms >= 0f && scratch) {
                        // Forward: the music plays at the speed of the hand (smooth, no jumps).
                        deck.scratchSpeed(ms / dt * 1000f)
                    } else {
                        if (scratch) deck.scratchSpeed(0f)
                        pending += ms
                        if (ch.uptimeMillis - lastSeek > 60 && abs(pending) >= 1f) { deck.scratchBy(pending.toLong()); pending = 0f; lastSeek = ch.uptimeMillis }
                    }
                } else deck.jogNudge(deg / dt * 0.12f)
                ch.consume()
            }
            deck.touching = false
            if (scratch) deck.hold(false)
            deck.jogNudge(0f)
        }
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            frame.value
            val r = size.minDimension / 2
            val ctr = center
            val lvl = deck.meter.level.coerceIn(0f, 1f)
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .35f * (0.4f + lvl)), Color.Transparent), ctr, r * 1.05f), r * 1.05f, ctr)
            drawCircle(Color(0xFF0C0D14), r * .97f, ctr)
            drawCircle(color.copy(alpha = .8f), r * .97f, ctr, style = Stroke(r * .03f))
            // Grooves.
            var g = r * .9f
            while (g > r * .42f) { drawCircle(Color.White.copy(alpha = .045f), g, ctr, style = Stroke(1f)); g -= r * .045f }
            rotate(deck.spin, ctr) {
                // Light reflections that turn with the record.
                drawArc(Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = .10f), Color.Transparent), ctr), -20f, 40f, true, Offset(ctr.x - r * .9f, ctr.y - r * .9f), Size(r * 1.8f, r * 1.8f))
                drawArc(Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = .07f), Color.Transparent), ctr), 160f, 40f, true, Offset(ctr.x - r * .9f, ctr.y - r * .9f), Size(r * 1.8f, r * 1.8f))
                drawLine(color, Offset(ctr.x, ctr.y - r * .95f), Offset(ctr.x, ctr.y - r * .62f), r * .035f, StrokeCap.Round)
            }
            // Strobe dots on the edge, in the deck color when it plays.
            val n = 48
            for (i in 0 until n) {
                val a = (i * 360f / n + (if (deck.playing) deck.spin * 0.25f else 0f)) * (PI / 180f).toFloat()
                val p = Offset(ctr.x + kotlin.math.cos(a) * r * .985f, ctr.y + kotlin.math.sin(a) * r * .985f)
                drawCircle(if (i % 4 == 0) color else Color.White.copy(alpha = .25f), r * .012f, p)
            }
            if (deck.touching) drawCircle(Color.White.copy(alpha = .08f), r * .97f, ctr)
        }
        // The label: the cover, turning.
        Box(Modifier.fillMaxSize(.42f).graphicsLayer { rotationZ = deck.spin }.clip(CircleShape).background(color.copy(alpha = .25f)), contentAlignment = Alignment.Center) {
            if (cover != null) Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Ico(if (deck.song == null) Ic.plus else Ic.note, Ink.copy(alpha = .8f), 22.dp)
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF05060C)))
        }
    }
}

@Composable
private fun PitchFader(engine: DjEngine, deck: Deck, color: Color, modifier: Modifier) {
    val value = rememberUpdatedState(deck.pitch)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Txt("%+.1f".format(deck.pitch * engine.pitchRange), Type.t2.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), if (abs(deck.pitch) < 0.002f) Dim else color)
        Spacer(Modifier.height(2.dp))
        Canvas(Modifier.weight(1f).fillMaxWidth()
            .pointerInput(deck) { detectVerticalDragGestures { ch, dy -> ch.consume(); deck.setPitchValue(value.value + dy / size.height * 2f * 0.5f) } }
            .pointerInput(deck) { detectTapGestures(onDoubleTap = { deck.setPitchValue(0f) }) }
        ) {
            val w = size.width; val h = size.height
            drawRoundRect(Color.White.copy(alpha = .07f), Offset(w / 2 - 3, 0f), Size(6f, h), CornerRadius(3f))
            for (i in 0..10) { val y = h * i / 10f; drawLine(Color.White.copy(alpha = if (i == 5) .6f else .15f), Offset(w * (if (i == 5) .1f else .25f), y), Offset(w * (if (i == 5) .9f else .75f), y), if (i == 5) 2f else 1f) }
            // Down = faster, as on a turntable.
            val y = h / 2 + value.value * h / 2
            drawRoundRect(Color(0xFF1A1C28), Offset(2f, y - 11f), Size(w - 4, 22f), CornerRadius(6f))
            drawRoundRect(color, Offset(2f, y - 11f), Size(w - 4, 22f), CornerRadius(6f), style = Stroke(2f))
            drawLine(color, Offset(4f, y), Offset(w - 4, y), 2f)
        }
        Txt("TEMPO", Type.kicker.copy(fontSize = 7.sp), Dim)
    }
}

// ---------------------------------------------------------------- pads

@Composable
private fun Pads(engine: DjEngine, deck: Deck, color: Color, tab: Int, height: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in 0 until 2) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (col in 0 until 4) {
                val i = row * 4 + col
                when (tab) {
                    0 -> {
                        val set = deck.hot[i] >= 0
                        Pad(if (set) fmtTime(deck.hot[i]) else "${i + 1}", HotColors[i], set, height, { deck.hotCue(i) }, { deck.clearHot(i) })
                    }
                    1 -> {
                        val beats = listOf(0.5f, 1f, 2f, 4f, 8f)
                        when {
                            i < 5 -> Pad(if (i == 0) "½" else beats[i].toInt().toString(), Color(0xFF3DDC84), deck.looping && deck.loopBeats == beats[i], height, { deck.autoLoop(beats[i]) })
                            i == 5 -> Pad("IN", Color(0xFF3DDC84), false, height, { deck.setLoopIn() }, { deck.halveLoop() })
                            i == 6 -> Pad("OUT", Color(0xFF3DDC84), false, height, { deck.setLoopOut() }, { deck.doubleLoop() })
                            else -> Pad(if (deck.looping) "EXIT" else "RELOOP", Color(0xFF3DDC84), deck.looping, height, { deck.exitLoop() })
                        }
                    }
                    2 -> {
                        val names = listOf("echo", "flanger", "crush", "gate", "reverb")
                        when {
                            i < 5 -> Pad(names[i].uppercase(), Color(0xFF8C6BFF), deck.fx[names[i]] == true, height, { deck.toggleFx(names[i]) })
                            i == 5 -> Pad("BRAKE", Color(0xFFFF4F7B), deck.braking, height, { deck.brake() })
                            i == 6 -> Pad("FX −", Color(0xFF8C6BFF), false, height, { deck.fxAmount = (deck.fxAmount - .1f).coerceIn(0f, 1f); deck.applyFx() })
                            else -> Pad("FX ${(deck.fxAmount * 100).roundToInt()}% +", Color(0xFF8C6BFF), false, height, { deck.fxAmount = (deck.fxAmount + .1f).coerceIn(0f, 1f); deck.applyFx() })
                        }
                    }
                    else -> Pad(engine.sampler.pads[i].name, HotColors[(i + 3) % 8], false, height, { engine.sampler.play(i) })
                }
            }
        }
    }
}

@Composable
private fun RowScope.Pad(text: String, color: Color, on: Boolean, height: Dp, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(11.dp)
    Box(
        Modifier.weight(1f).height(height)
            .then(if (on) Modifier.shadow(10.dp, shape, ambientColor = color, spotColor = color) else Modifier)
            .clip(shape)
            .background(if (on) Brush.verticalGradient(listOf(color, color.copy(alpha = .75f)))
                else Brush.verticalGradient(listOf(color.copy(alpha = .20f), color.copy(alpha = .06f))))
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (on) .7f else .28f), color.copy(alpha = .35f))), shape)
            .press(onClick, onLong, scaleTo = .9f),
        contentAlignment = Alignment.Center,
    ) { Txt(text, Type.kicker.copy(fontSize = 10.sp, fontWeight = FontWeight.Black), if (on) Color(0xFF05060C) else color, maxLines = 1) }
}

// ---------------------------------------------------------------- mixer

@Composable
private fun Mixer(engine: DjEngine, ca: Color, cb: Color, compact: Boolean, frame: androidx.compose.runtime.State<Long>, modifier: Modifier) {
    val a = engine.a; val b = engine.b
    val k = if (compact) 30.dp else 38.dp
    Column(modifier.panel().padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        KnobRow("TRIM", k, a.gain * 2 - 1, b.gain * 2 - 1, ca, cb, 0f, { a.gain = (it + 1) / 2 }, { b.gain = (it + 1) / 2 })
        KnobRow("HI", k, a.high, b.high, ca, cb, 0f, { a.setEq(h = it) }, { b.setEq(h = it) })
        KnobRow("MID", k, a.mid, b.mid, ca, cb, 0f, { a.setEq(m = it) }, { b.setEq(m = it) })
        KnobRow("LOW", k, a.low, b.low, ca, cb, 0f, { a.setEq(l = it) }, { b.setEq(l = it) })
        KnobRow("FILTER", k, a.filter, b.filter, ca, cb, 0f, { a.setEq(f = it) }, { b.setEq(f = it) })
        Row(Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Vu(a, frame, ca, Modifier.width(6.dp).fillMaxHeight())
            VFader(a.volume, ca, Modifier.width(36.dp).fillMaxHeight()) { a.volume = it }
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                Knob(engine.master * 2 - 1, Color.White, k * .9f, 1f) { engine.master = (it + 1) / 2 }
                Txt("MASTER", Type.kicker.copy(fontSize = 7.sp), Dim)
                Knob(engine.samplerVolume * 2 - 1, Color(0xFFFFC53D), k * .9f, .6f) { engine.samplerVolume = (it + 1) / 2 }
                Txt("SAMPLER", Type.kicker.copy(fontSize = 7.sp), Dim)
            }
            VFader(b.volume, cb, Modifier.width(36.dp).fillMaxHeight()) { b.volume = it }
            Vu(b, frame, cb, Modifier.width(6.dp).fillMaxHeight())
        }
        CrossFader(engine, ca, cb, Modifier.fillMaxWidth().height(if (compact) 30.dp else 36.dp))
    }
}

@Composable
private fun ColumnScope.KnobRow(label: String, size: Dp, va: Float, vb: Float, ca: Color, cb: Color, def: Float, setA: (Float) -> Unit, setB: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Knob(va, ca, size, def, setA)
        Txt(label, Type.kicker.copy(fontSize = 8.sp, textAlign = TextAlign.Center), Dim, Modifier.weight(1f))
        Knob(vb, cb, size, def, setB)
    }
}

/** A round knob from -1 to +1: drag up or down, double tap to center it. The bottom of an EQ knob kills the band. */
@Composable
private fun Knob(value: Float, color: Color, size: Dp, default: Float, onChange: (Float) -> Unit) {
    val v = rememberUpdatedState(value)
    val set = rememberUpdatedState(onChange)
    Canvas(Modifier.size(size)
        .pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); set.value((v.value - dy / 160f).coerceIn(-1f, 1f)) } }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set.value(default) }) }
    ) {
        val r = this.size.minDimension / 2
        val stroke = r * .16f
        val box = Size(r * 2 - stroke, r * 2 - stroke); val tl = Offset(stroke / 2, stroke / 2)
        drawArc(Color.White.copy(alpha = .10f), 135f, 270f, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
        val zero = 270f; val ang = 270f + value * 135f
        drawArc(color, minOf(zero, ang), abs(ang - zero).coerceAtLeast(1f), false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
        drawCircle(Color(0xFF151722), r * .62f)
        drawCircle(Color.White.copy(alpha = .12f), r * .62f, style = Stroke(1.5f))
        val a = (ang * PI / 180).toFloat()
        drawLine(if (value <= -0.98f) Color(0xFFFF4F7B) else Ink, center, Offset(center.x + kotlin.math.cos(a) * r * .5f, center.y + kotlin.math.sin(a) * r * .5f), r * .12f, StrokeCap.Round)
    }
}

@Composable
private fun VFader(value: Float, color: Color, modifier: Modifier, onChange: (Float) -> Unit) {
    val v = rememberUpdatedState(value)
    val set = rememberUpdatedState(onChange)
    Canvas(modifier.pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); set.value((v.value - dy / (size.height * .85f)).coerceIn(0f, 1f)) } }) {
        val w = size.width; val h = size.height
        val pad = 12f
        drawRoundRect(Color.White.copy(alpha = .08f), Offset(w / 2 - 3, pad), Size(6f, h - pad * 2), CornerRadius(3f))
        val y = pad + (1 - value) * (h - pad * 2)
        drawRoundRect(color.copy(alpha = .6f), Offset(w / 2 - 3, y), Size(6f, h - pad - y), CornerRadius(3f))
        for (i in 0..8) { val ty = pad + i * (h - pad * 2) / 8; drawLine(Color.White.copy(alpha = .12f), Offset(2f, ty), Offset(8f, ty), 1f) }
        drawRoundRect(Color(0xFF1A1C28), Offset(3f, y - 12f), Size(w - 6, 24f), CornerRadius(6f))
        drawRoundRect(Color.White.copy(alpha = .5f), Offset(3f, y - 12f), Size(w - 6, 24f), CornerRadius(6f), style = Stroke(1.5f))
        drawLine(color, Offset(6f, y), Offset(w - 6, y), 2.5f)
    }
}

@Composable
private fun Vu(deck: Deck, frame: androidx.compose.runtime.State<Long>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        frame.value
        val lvl = (deck.meter.level * deck.volume * 1.5f).coerceIn(0f, 1f)
        val n = 16; val h = size.height / n
        for (i in 0 until n) {
            val on = lvl > i.toFloat() / n
            val c = when { i >= n - 2 -> Color(0xFFFF4F7B); i >= n - 5 -> Color(0xFFFFC53D); else -> color }
            drawRoundRect(if (on) c else Color.White.copy(alpha = .07f), Offset(0f, size.height - (i + 1) * h + 1), Size(size.width, h - 2), CornerRadius(1.5f))
        }
    }
}

@Composable
private fun CrossFader(engine: DjEngine, ca: Color, cb: Color, modifier: Modifier) {
    Canvas(modifier
        .pointerInput(Unit) { detectHorizontalDragGestures { ch, dx -> ch.consume(); engine.cross = (engine.cross + dx / (size.width * .45f)).coerceIn(-1f, 1f) } }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { engine.cross = 0f }) }
    ) {
        val w = size.width; val h = size.height
        val pad = 18f
        drawRoundRect(Brush.horizontalGradient(listOf(ca.copy(alpha = .5f), Color.White.copy(alpha = .08f), cb.copy(alpha = .5f))), Offset(pad, h / 2 - 3), Size(w - pad * 2, 6f), CornerRadius(3f))
        drawLine(Color.White.copy(alpha = .4f), Offset(w / 2, h * .2f), Offset(w / 2, h * .8f), 1.5f)
        val x = pad + (engine.cross + 1) / 2 * (w - pad * 2)
        drawRoundRect(Color(0xFF1A1C28), Offset(x - 14f, 2f), Size(28f, h - 4), CornerRadius(7f))
        drawRoundRect(Color.White.copy(alpha = .6f), Offset(x - 14f, 2f), Size(28f, h - 4), CornerRadius(7f), style = Stroke(1.5f))
        drawLine(Color.White, Offset(x, 6f), Offset(x, h - 6), 2.5f)
    }
}

// ---------------------------------------------------------------- loading songs

@Composable
private fun LoadSheet(deck: Int, color: Color, onPick: (Song) -> Unit, onTakeOver: (Song, Long) -> Unit, onDismiss: () -> Unit) {
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("all") }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(deck >= 0, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(deck >= 0, Modifier.align(if (deck == 1) Alignment.CenterEnd else Alignment.CenterStart),
            enter = slideInHorizontally { if (deck == 1) it else -it }, exit = slideOutHorizontally { if (deck == 1) it else -it }) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth(.55f).fillMaxHeight().safeDrawingPadding().padding(8.dp)
                    .clip(RoundedCornerShape(22.dp)).background(Color(0xF20B0D16)).border(1.dp, PanelLine, RoundedCornerShape(22.dp))
                    .clickable(remember { MutableInteractionSource() }, null) {}.padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("Load to deck ${if (deck == 1) "B" else "A"}", Type.h2.copy(fontSize = 17.sp), color, Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).press(onDismiss), contentAlignment = Alignment.Center) { Ico(Ic.close, Ink, 18.dp) }
                }
                lib.byUri[ps.uri]?.let { now ->
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = .16f)).border(1.dp, color.copy(alpha = .5f), RoundedCornerShape(14.dp))
                        .clickable { onTakeOver(now, Td.player.position) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Art(now, 34.dp, shape = RoundedCornerShape(8.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Txt("Take the song playing", Type.kicker.copy(fontSize = 9.sp), color)
                            Txt(now.title, Type.t1.copy(fontSize = 13.sp), Ink)
                        }
                        Ico(Ic.play, color, 18.dp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Field(q, { q = it }, "Search a song", icon = Ic.search)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((id, label) in listOf("all" to "All", "fav" to "Favorites", "top" to "Most played", "new" to "New", "queue" to "Queue")) BarChip(label, kind == id) { kind = id }
                }
                if (lists.isNotEmpty()) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in lists) BarChip(p.name, kind == "pl${p.id}") { kind = "pl${p.id}" }
                }
                Spacer(Modifier.height(6.dp))
                val base = when {
                    kind == "fav" -> lib.favorites
                    kind == "top" -> lib.mostPlayed
                    kind == "new" -> lib.recentlyAdded
                    kind == "queue" -> ps.queue.mapNotNull { lib.byUri[it] }
                    kind.startsWith("pl") -> lists.firstOrNull { "pl${it.id}" == kind }?.songs.orEmpty()
                    else -> lib.songs.sortedBy { it.title.lowercase() }
                }
                val list = if (q.isBlank()) base else lib.search(q).filter { s -> kind == "all" || base.any { it.uri == s.uri } }
                if (list.isEmpty()) Txt("No song here", Type.t2, Dim, Modifier.padding(16.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(list.take(500), key = { it.uri }) { s ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(s) }.padding(vertical = 5.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Art(s, 38.dp, shape = RoundedCornerShape(8.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(s.title, Type.t1.copy(fontSize = 13.sp), Ink)
                                Txt(s.artist, Type.t2.copy(fontSize = 11.sp), Dim)
                            }
                            Txt(fmtTime(s.durationMs), Type.t2.copy(fontSize = 11.sp), Dim)
                        }
                    }
                }
            }
        }
    }
}
