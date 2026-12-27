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
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import com.musicflow.play.ui.theme.Type
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// The DJ mode, laid out as a two-deck DJ app: the waveforms of both decks on top, under each deck its loops,
// a big jog wheel with the cover, pitch bend and tempo, eight hot cues, and the transport; the mixer in the middle.

private val Ink = Color(0xFFF2F3F5)
private val Dim = Color(0xFFF2F3F5).copy(alpha = .55f)
private val Label = Color(0xFFE4E5E8)
private val Bg = Color(0xFF0B0B0C)
private val Panel = Color(0xFF161617)
private val Btn = Color(0xFF222224)
private val BtnLine = Color(0xFF0A0A0B)
private val PanelLine = Color.White.copy(alpha = .12f)
private val Rec = Color(0xFFFF2D2D)
private val LedGreen = Color(0xFF3DDC84)
private val Amber = Color(0xFFFFC21A)
private val CueColors = listOf(0xFF2EC5F0, 0xFFF0315A, 0xFFFF8A1C, 0xFF35D04A, 0xFF8B3FE8, 0xFFE8338E, 0xFFFFD21A, 0xFF2F7CF0).map { Color(it) }

private fun hex(s: String, fallback: Color) = try { Color(android.graphics.Color.parseColor(s)) } catch (e: Exception) { fallback }

/** The DJ mode. */
@Composable
fun DjScreen(engine: DjEngine, vinylAtStart: Boolean = true, onClose: () -> Unit) {
    val coverColors by Td.prefs.djCoverColors.state.collectAsStateWithLifecycle()
    val colorA = deckColor(engine.a, hex(Td.prefs.djAccentA.value, Color(0xFF29C8F0)), coverColors)
    val colorB = deckColor(engine.b, hex(Td.prefs.djAccentB.value, Amber), coverColors)
    var loadTo by remember { mutableStateOf(-1) }
    var vinyl by remember { mutableStateOf(vinylAtStart) }
    var settings by remember { mutableStateOf(false) }
    var mixes by remember { mutableStateOf(false) }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame.longValue = it } }
    LaunchedEffect(engine.cross, engine.master, engine.a.volume, engine.b.volume, engine.a.gain, engine.b.gain, engine.curve, engine.samplerVolume) { engine.applyVolumes() }
    BackHandler { if (loadTo >= 0) loadTo = -1 else if (mixes) mixes = false else if (settings) settings = false else onClose() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val compact = maxHeight < 420.dp
        val wide = maxWidth > 900.dp
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopStrip(engine, colorA, colorB, if (compact) 34.dp else 48.dp, frame, onClose) { settings = !settings }
            Row(Modifier.fillMaxWidth().weight(1f)) {
                DeckPanel(engine, engine.a, colorA, false, vinyl, compact, frame, Modifier.weight(1f)) { loadTo = 0 }
                Mixer(engine, colorA, colorB, compact, frame, Modifier.width(if (wide) 330.dp else if (compact) 214.dp else 260.dp).fillMaxHeight()) { loadTo = it }
                DeckPanel(engine, engine.b, colorB, true, vinyl, compact, frame, Modifier.weight(1f)) { loadTo = 1 }
            }
        }
        Settings(settings, engine, vinyl, { vinyl = it }, { settings = false; mixes = true }) { settings = false }
        MixSheet(mixes, engine) { mixes = false }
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

// ---------------------------------------------------------------- building blocks

private val BtnShape = RoundedCornerShape(6.dp)

/** A dark button of the app. [on] lights its edge and its text in [color]. */
@Composable
private fun DjButton(
    modifier: Modifier, on: Boolean = false, color: Color = Ink, onLong: (() -> Unit)? = null, onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.clip(BtnShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF29292C), Btn, Color(0xFF1C1C1E))))
            .border(if (on) 1.5.dp else 1.dp, if (on) color else BtnLine, BtnShape)
            .press(onClick, onLong, scaleTo = .95f),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun BtnText(text: String, color: Color = Label, size: Int = 12, bold: Boolean = false) =
    Txt(text, Type.t2.copy(fontSize = size.sp, lineHeight = (size + 1).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center), color, maxLines = 2)

@Composable
private fun SmallLabel(text: String, modifier: Modifier = Modifier, size: Int = 11) =
    Txt(text, Type.t2.copy(fontSize = size.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center), Label, modifier)

/** A press-and-hold button: [down] on press, [up] on release. */
private fun Modifier.hold(key: Any, down: () -> Unit, up: () -> Unit) = this.pointerInput(key) {
    awaitEachGesture { awaitFirstDown(); down(); while (true) { val e = awaitPointerEvent(); if (e.changes.none { it.pressed }) break }; up() }
}

// ---------------------------------------------------------------- top strip

/** Back, the two waveforms around the red play head (deck A above, deck B below), settings. */
@Composable
private fun TopStrip(engine: DjEngine, ca: Color, cb: Color, height: Dp, frame: State<Long>, onClose: () -> Unit, onSettings: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 40.dp).graphicsLayer().pointerInput(Unit) {
            detectHorizontalDragGestures { ch, dx ->
                ch.consume()
                val d = if (ch.position.y < size.height / 2) engine.a else engine.b
                d.scratchBy((-dx / size.width * 8000).toLong())
            }
        }) {
            frame.value
            val w = size.width; val h = size.height; val mid = h / 2
            drawScrollWave(engine.a, ca, w, mid, top = true)
            drawScrollWave(engine.b, cb, w, mid, top = false)
            drawLine(Color.White.copy(alpha = .08f), Offset(0f, mid), Offset(w, mid), 1f)
            drawLine(Rec, Offset(w / 2, 0f), Offset(w / 2, h), 2.5f)
        }
        // Back and settings sit in two tabs with a light edge, as in the corners of the screen.
        Box(Modifier.align(Alignment.TopStart).width(54.dp).fillMaxHeight().clip(RoundedCornerShape(bottomEnd = 22.dp, topEnd = 22.dp))
            .background(Bg).border(1.5.dp, Ink.copy(alpha = .9f), RoundedCornerShape(bottomEnd = 22.dp, topEnd = 22.dp)).press({ onClose() }),
            contentAlignment = Alignment.Center) { Ico(Ic.back, Ink, 22.dp) }
        Box(Modifier.align(Alignment.TopEnd).width(54.dp).fillMaxHeight().clip(RoundedCornerShape(bottomStart = 22.dp, topStart = 22.dp))
            .background(Bg).border(1.5.dp, Ink.copy(alpha = .9f), RoundedCornerShape(bottomStart = 22.dp, topStart = 22.dp)).press({ onSettings() }),
            contentAlignment = Alignment.Center) { Gear(Ink, 22.dp) }
    }
}

private fun DrawScope.drawScrollWave(deck: Deck, color: Color, w: Float, mid: Float, top: Boolean) {
    val a = deck.analysis ?: return
    val window = 8000f
    val pos = deck.position.toFloat()
    val msPerPx = window / w
    val sign = if (top) -1f else 1f
    var x = 0f
    while (x < w) {
        val t = pos + (x - w / 2) * msPerPx
        val i = (t / a.blockMs).toInt()
        if (i >= 0 && i < a.peaks.size) {
            val v = a.peaks[i] * mid * .95f
            val lo = a.lows[i] * mid * .8f
            drawLine(color.copy(alpha = if (t < pos) .55f else .85f), Offset(x, mid), Offset(x, mid + sign * v), 2f)
            drawLine(lerp(color, Color.White, .4f).copy(alpha = if (t < pos) .5f else .9f), Offset(x, mid), Offset(x, mid + sign * lo), 2f)
        }
        x += 2.5f
    }
    // Beat ticks along the outer edge.
    if (a.bpm > 0) {
        val beat = a.beatMs
        val first = ((pos - window / 2 - a.firstBeatMs) / beat).toInt() - 1
        for (k in first..first + (window / beat).toInt() + 2) {
            val bx = w / 2 + (a.firstBeatMs + k * beat - pos) / msPerPx
            if (bx < 0 || bx > w) continue
            val bar = Math.floorMod(k, 4) == 0
            val l = if (bar) mid * .5f else mid * .22f
            if (top) drawLine(Color.White.copy(alpha = .7f), Offset(bx, 0f), Offset(bx, l), 1.5f)
            else drawLine(Color.White.copy(alpha = .7f), Offset(bx, mid * 2), Offset(bx, mid * 2 - l), 1.5f)
        }
    }
}

@Composable
private fun Gear(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2; val c = center
        for (i in 0 until 8) rotate(i * 45f, c) { drawRoundRect(color, Offset(c.x - r * .17f, c.y - r), Size(r * .34f, r * .5f), CornerRadius(r * .06f)) }
        drawCircle(color, r * .72f, c)
        drawCircle(Bg, r * .3f, c)
    }
}

// ---------------------------------------------------------------- deck

@Composable
private fun DeckPanel(engine: DjEngine, deck: Deck, color: Color, mirror: Boolean, vinyl: Boolean, compact: Boolean, frame: State<Long>, modifier: Modifier, onLoad: () -> Unit) {
    var clearMode by remember { mutableStateOf(false) }
    var pop by remember { mutableIntStateOf(0) } // 1 = effects, 2 = sampler
    val shape = if (mirror) RoundedCornerShape(bottomEnd = 18.dp) else RoundedCornerShape(bottomStart = 18.dp)
    Column(modifier.fillMaxHeight().clip(shape).background(Panel)) {
        DeckHeader(deck, color, compact, frame, onLoad)
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
            LoopRow(deck, color, mirror, if (compact) 28.dp else 34.dp)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Row(Modifier.fillMaxSize()) {
                    val jog = @Composable { JogColumn(engine, deck, color, mirror, vinyl, frame, Modifier.weight(1f).fillMaxHeight()) }
                    val mid = @Composable { PitchColumn(engine, deck, color, compact, Modifier.width(if (compact) 64.dp else 80.dp).fillMaxHeight()) }
                    val cues = @Composable { CueColumn(deck, color, clearMode, { clearMode = it }, pop, { pop = if (pop == it) 0 else it }, compact, Modifier.width(if (compact) 70.dp else 92.dp).fillMaxHeight()) }
                    if (!mirror) { jog(); Spacer(Modifier.width(4.dp)); mid(); Spacer(Modifier.width(6.dp)); cues() }
                    else { cues(); Spacer(Modifier.width(6.dp)); mid(); Spacer(Modifier.width(4.dp)); jog() }
                }
                if (pop != 0) PopPads(engine, deck, color, pop, compact, Modifier.align(if (mirror) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().fillMaxWidth(.62f)) { pop = 0 }
            }
            Spacer(Modifier.height(6.dp))
            Transport(engine, deck, color, mirror, if (compact) 34.dp else 44.dp, onLoad)
        }
    }
}

/** Title in the deck color, the time played, and the whole song with the played part marked. */
@Composable
private fun DeckHeader(deck: Deck, color: Color, compact: Boolean, frame: State<Long>, onLoad: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF050505)).clickable { onLoad() }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (deck.bpm > 0) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 6.dp)) {
                    Txt("%.0f".format(deck.bpm), Type.t2.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), Bg)
                }
                Spacer(Modifier.width(6.dp))
            }
            Txt(deck.song?.title ?: "Tap to load a song", Type.t1.copy(fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.Medium), color, Modifier.weight(1f))
            Txt(fmtTime(deck.position).padStart(5, '0'), Type.t1.copy(fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.Medium), color)
        }
        Overview(deck, color, frame, Modifier.fillMaxWidth().height(if (compact) 22.dp else 34.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(color.copy(alpha = .7f)))
    }
}

@Composable
private fun Overview(deck: Deck, color: Color, frame: State<Long>, modifier: Modifier) {
    val a = deck.analysis
    val dur = rememberUpdatedState(deck.duration)
    Canvas(modifier.graphicsLayer().pointerInput(deck) {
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
                drawLine(color.copy(alpha = if (x / w < played) .45f else 1f), Offset(x, mid - m * mid * .9f), Offset(x, mid + m * mid * .9f), 1.5f)
            }
        } else if (deck.song != null) {
            drawRect(color.copy(alpha = .25f), Offset.Zero, Size(w * deck.analyzing.coerceAtLeast(0f), h))
            drawLine(color.copy(alpha = .6f), Offset(0f, mid), Offset(w, mid), 1.5f)
        }
        // The cue point (a small red flag) and the play position.
        if (deck.song != null) {
            val cx = if (deck.duration > 0) w * deck.cue / deck.duration else 0f
            drawPath(Path().apply { moveTo(cx, 0f); lineTo(cx + 7f, 0f); lineTo(cx, 10f); close() }, Rec)
            drawLine(Rec, Offset(w * played, 0f), Offset(w * played, h), 2.5f)
        }
    }
}

/** LOOP, IN, OUT and the loop lengths, one row (mirrored on deck B). */
@Composable
private fun LoopRow(deck: Deck, color: Color, mirror: Boolean, height: Dp) {
    val beats = listOf(.125f, .25f, .5f, 1f, 2f, 4f, 8f, 16f)
    val names = listOf("1/8", "1/4", "1/2", "1", "2", "4", "8", "16")
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!mirror) SmallLabel("LOOP", Modifier.padding(end = 2.dp))
        DjButton(Modifier.weight(1.4f).fillMaxHeight(), on = deck.loopIn >= 0 && !deck.looping, color = color, onLong = { deck.halveLoop() }, onClick = { deck.setLoopIn() }) { BtnText("IN") }
        DjButton(Modifier.weight(1.4f).fillMaxHeight(), onLong = { deck.doubleLoop() }, onClick = { deck.setLoopOut() }) { BtnText("OUT") }
        beats.forEachIndexed { i, b ->
            val on = deck.looping && deck.loopBeats == b
            DjButton(Modifier.weight(1f).fillMaxHeight(), on = on, color = color, onClick = { deck.autoLoop(b) }) { BtnText(names[i], if (on) color else Label, 11) }
        }
        if (mirror) SmallLabel("LOOP", Modifier.padding(start = 2.dp))
    }
}

/** RELOOP and the pitch range on top, the jog wheel, and the two arrows that say which way plays forward. */
@Composable
private fun JogColumn(engine: DjEngine, deck: Deck, color: Color, mirror: Boolean, vinyl: Boolean, frame: State<Long>, modifier: Modifier) {
    Box(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = 14.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
            Jog(deck, color, vinyl, frame, Modifier.size(minOf(maxWidth, maxHeight)))
        }
        // RELOOP: its LED is lit while the loop plays.
        Row(Modifier.align(if (mirror) Alignment.TopEnd else Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
            val reloop = @Composable {
                Box(Modifier.size(26.dp).clip(CircleShape).background(Btn).border(1.dp, BtnLine, CircleShape).press({ deck.exitLoop() }), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (deck.looping) LedGreen else Color(0xFFBFC0C4)))
                }
            }
            if (mirror) { reloop(); Spacer(Modifier.width(6.dp)); SmallLabel("RELOOP") } else { SmallLabel("RELOOP"); Spacer(Modifier.width(6.dp)); reloop() }
        }
        // The tempo range of this deck (both decks share it).
        Box(Modifier.align(if (mirror) Alignment.TopEnd else Alignment.TopStart).padding(top = 30.dp)
            .border(1.5.dp, color, RoundedCornerShape(4.dp)).clickable { engine.changePitchRange(when (engine.pitchRange) { 8 -> 16; 16 -> 50; else -> 8 }) }
            .padding(horizontal = 6.dp, vertical = 2.dp)) {
            Txt("±${engine.pitchRange}%", Type.t2.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), Ink)
        }
    }
}

/**
 * The jog wheel: a ring of rubber dimples, the cover turning in the middle (a record when there is none), and the
 * tempo in the center. Touch it to hold, turn it to scratch (vinyl mode) or to nudge.
 */
@Composable
private fun Jog(deck: Deck, color: Color, vinyl: Boolean, frame: State<Long>, modifier: Modifier) {
    val px = with(LocalDensity.current) { 200.dp.toPx().toInt() }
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
        // The ring, the forward and reverse arrows.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            frame.value
            drawJogRing(deck, color)
        }
        // The turning center: the cover, or a black record.
        Box(Modifier.fillMaxSize(.74f).graphicsLayer { rotationZ = deck.spin }.clip(CircleShape).background(Color(0xFF0E0E0F)), contentAlignment = Alignment.Center) {
            if (cover != null) Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                var g = r * .98f
                while (g > r * .45f) { drawCircle(Color.White.copy(alpha = .05f), g, style = Stroke(1f)); g -= r * .05f }
            }
        }
        // The fixed center: tempo, a small level line, "BPM".
        Box(Modifier.fillMaxSize(.42f).clip(CircleShape).background(Color(0xF2101011)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                frame.value
                val w = size.width; val mid = size.height / 2
                drawLine(Brush.horizontalGradient(listOf(Color(0xFF4F6BFF), Color(0xFFB04FFF), Rec)), Offset(w * .06f, mid), Offset(w * .94f, mid), 2f)
                val lvl = deck.meter.level.coerceIn(0f, 1f)
                for (i in 0 until 9) {
                    val x = w * (.36f + i * .035f)
                    val hgt = size.height * .09f * lvl * (1f - abs(i - 4) / 5f)
                    drawLine(lerp(Color(0xFF4F6BFF), Rec, i / 8f), Offset(x, mid - hgt), Offset(x, mid + hgt), 2f)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(if (deck.bpm > 0) "%.1f".format(deck.bpm) else "--", Type.t1.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), Ink)
                Spacer(Modifier.height(10.dp))
                Txt("BPM", Type.t1.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), Ink)
            }
        }
    }
}

private fun DrawScope.drawJogRing(deck: Deck, color: Color) {
    val r = size.minDimension / 2; val c = center
    if (r < 4f) return
    // Black rubber ring with two rows of dimples that turn with the platter.
    drawCircle(Color(0xFF1A1A1B), r * .98f, c)
    drawCircle(Brush.radialGradient(listOf(Color(0xFF2C2C2E), Color(0xFF151516)), c, r), r * .98f, c, style = Stroke(r * .2f))
    rotate(deck.spin, c) {
        for ((row, rr) in listOf(r * .93f, r * .83f).withIndex()) {
            val n = if (row == 0) 40 else 34
            val pts = List(n) { i -> val a = (i + row * .5f) * 2 * PI.toFloat() / n; Offset(c.x + cos(a) * rr, c.y + sin(a) * rr) }
            drawPoints(pts, PointMode.Points, Color(0xFF0B0B0C), r * .07f, StrokeCap.Round)
            drawPoints(pts.map { it + Offset(-r * .008f, -r * .01f) }, PointMode.Points, Color(0xFF38383B), r * .045f, StrokeCap.Round)
        }
    }
    drawCircle(Color.Black, r * .98f, c, style = Stroke(2f))
    drawCircle(Color.Black, r * .755f, c, style = Stroke(r * .03f))
    if (deck.touching) drawCircle(color.copy(alpha = .5f), r * .755f, c, style = Stroke(r * .025f))
}

/** PITCH BEND − and + (held), the tempo fader, PITCH (back to the song's own tempo). */
@Composable
private fun PitchColumn(engine: DjEngine, deck: Deck, color: Color, compact: Boolean, modifier: Modifier) {
    val value = rememberUpdatedState(deck.pitch)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        SmallLabel("PITCH BEND", size = if (compact) 9 else 11)
        Spacer(Modifier.height(3.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (sign in listOf(-1f, 1f)) {
                val s = if (compact) 26.dp else 32.dp
                Box(Modifier.size(s).clip(CircleShape).background(Btn).border(1.dp, BtnLine, CircleShape)
                    .hold(deck to sign, { deck.jogNudge(sign * .06f) }, { deck.jogNudge(0f) }), contentAlignment = Alignment.Center) {
                    Txt(if (sign < 0) "−" else "+", Type.t1.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), Ink)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(Modifier.fillMaxSize()
                .pointerInput(deck) { detectVerticalDragGestures { ch, dy -> ch.consume(); deck.setPitchValue(value.value + dy / size.height * 2f * 0.5f) } }
                .pointerInput(deck) { detectTapGestures(onDoubleTap = { deck.setPitchValue(0f) }) }
            ) {
                val w = size.width; val h = size.height
                val pad = 10f
                for (i in 0..10) {
                    val y = pad + (h - pad * 2) * i / 10f
                    drawLine(Color(0xFF4A4A4E), Offset(w / 2 - w * .32f, y), Offset(w / 2 + w * .32f, y), 1.5f)
                }
                drawRoundRect(Color.Black, Offset(w / 2 - 3f, 0f), Size(6f, h), CornerRadius(3f))
                // Down = faster, as on a turntable.
                val y = h / 2 + value.value * (h / 2 - pad)
                capVertical(Offset(w / 2, y), w * .62f, 28f, color)
            }
        }
        Spacer(Modifier.height(5.dp))
        DjButton(Modifier.fillMaxWidth().height(if (compact) 26.dp else 32.dp), on = abs(deck.pitch) > .002f, color = color, onClick = { deck.setPitchValue(0f) }) {
            BtnText(if (abs(deck.pitch) > .002f) "%+.1f%%".format(deck.pitch * engine.pitchRange) else "PITCH", if (abs(deck.pitch) > .002f) color else Label, 11)
        }
    }
}

/** The cap of a vertical fader: grey metal with a line of the deck color. */
private fun DrawScope.capVertical(c: Offset, w: Float, h: Float, color: Color) {
    val tl = Offset(c.x - w / 2, c.y - h / 2)
    drawRoundRect(Color.Black.copy(alpha = .6f), tl + Offset(0f, 3f), Size(w, h), CornerRadius(3f))
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF9A9BA0), Color(0xFF45464A), Color(0xFF2A2A2D), Color(0xFF6E6F74)), tl.y, tl.y + h), tl, Size(w, h), CornerRadius(3f))
    drawRect(color, Offset(tl.x + 2f, c.y - 2.5f), Size(w - 4f, 5f))
}

/** HOT CUES (8, in their colors), CLEAR, FX, SAMPLER. */
@Composable
private fun CueColumn(deck: Deck, color: Color, clearMode: Boolean, setClear: (Boolean) -> Unit, pop: Int, setPop: (Int) -> Unit, compact: Boolean, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SmallLabel("HOT CUES", size = if (compact) 10 else 12)
        for (row in 0 until 4) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (col in 0 until 2) {
                val i = row * 2 + col
                val c = CueColors[i]
                val set = deck.hot[i] >= 0
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp))
                        .background(if (set) c else Color(0xFF111112))
                        .border(2.dp, c, RoundedCornerShape(2.dp))
                        .press({ if (clearMode) { deck.clearHot(i); if (deck.hot.none { it >= 0 }) setClear(false) } else deck.hotCue(i) }, { deck.clearHot(i) }, scaleTo = .92f),
                    contentAlignment = Alignment.Center,
                ) { Txt(if (clearMode && set) "×" else "${i + 1}", Type.t1.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium), if (set) Bg else Ink) }
            }
        }
        Spacer(Modifier.height(1.dp))
        val h = Modifier.fillMaxWidth().weight(1.05f)
        DjButton(h, on = clearMode, color = Rec, onClick = { setClear(!clearMode) }) { BtnText("CLEAR", if (clearMode) Rec else Label.copy(alpha = .55f), 13) }
        DjButton(h, on = pop == 1, color = color, onClick = { setPop(1) }) { BtnText("FX", if (pop == 1 || deck.fx.values.any { it }) color else Ink, 14, bold = true) }
        DjButton(h, on = pop == 2, color = color, onClick = { setPop(2) }) { BtnText("SAMPLER", if (pop == 2) color else Ink, if (compact) 11 else 13, bold = true) }
    }
}

/** The effects or the sampler, over the jog wheel. */
@Composable
private fun PopPads(engine: DjEngine, deck: Deck, color: Color, kind: Int, compact: Boolean, modifier: Modifier, onClose: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xF7101011)).border(1.dp, color.copy(alpha = .7f), RoundedCornerShape(10.dp))
        .clickable(remember { MutableInteractionSource() }, null) {}.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(if (kind == 1) "EFFECTS" else "SAMPLER", Type.t1.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color, Modifier.weight(1f))
            Box(Modifier.size(24.dp).clip(CircleShape).press(onClose), contentAlignment = Alignment.Center) { Ico(Ic.close, Ink, 16.dp) }
        }
        val names = listOf("echo", "flanger", "crush", "gate", "reverb")
        for (row in 0 until 4) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (col in 0 until 2) {
                val i = row * 2 + col
                val m = Modifier.weight(1f).fillMaxHeight()
                if (kind == 1) when {
                    i < 5 -> { val on = deck.fx[names[i]] == true; DjButton(m, on, Color(0xFF8C6BFF), onClick = { deck.toggleFx(names[i]) }) { BtnText(names[i].uppercase(), if (on) Color(0xFFB39CFF) else Ink, 11, true) } }
                    i == 5 -> DjButton(m, deck.braking, Rec, onClick = { deck.brake() }) { BtnText("BRAKE", if (deck.braking) Rec else Ink, 11, true) }
                    i == 6 -> DjButton(m, onClick = { deck.fxAmount = (deck.fxAmount - .1f).coerceIn(0f, 1f); deck.applyFx() }) { BtnText("AMOUNT −", Ink, 11) }
                    else -> DjButton(m, onClick = { deck.fxAmount = (deck.fxAmount + .1f).coerceIn(0f, 1f); deck.applyFx() }) { BtnText("${(deck.fxAmount * 100).roundToInt()} % +", Ink, 11) }
                } else DjButton(m, color = CueColors[i], onClick = { engine.sampler.play(i) }) { BtnText(engine.sampler.pads[i].name, CueColors[i], 11, true) }
            }
        }
        if (kind == 2) Row(verticalAlignment = Alignment.CenterVertically) {
            SmallLabel("VOLUME", size = 10)
            Spacer(Modifier.width(8.dp))
            HSlider(engine.samplerVolume, Amber, Modifier.weight(1f).height(22.dp)) { engine.samplerVolume = it }
        }
    }
}

@Composable
private fun HSlider(value: Float, color: Color, modifier: Modifier, onChange: (Float) -> Unit) {
    val v = rememberUpdatedState(value); val set = rememberUpdatedState(onChange)
    Canvas(modifier.pointerInput(Unit) { detectHorizontalDragGestures { ch, dx -> ch.consume(); set.value((v.value + dx / size.width).coerceIn(0f, 1f)) } }) {
        val mid = size.height / 2
        drawLine(Color.Black, Offset(0f, mid), Offset(size.width, mid), 6f, StrokeCap.Round)
        drawLine(color, Offset(0f, mid), Offset(size.width * value, mid), 6f, StrokeCap.Round)
        drawCircle(Color(0xFFBDBEC2), size.height * .35f, Offset(size.width * value, mid))
    }
}

/** Start | play | next song, then CUE and BRAKE, RESET (the EQ and filter of the deck) and SYNC. */
@Composable
private fun Transport(engine: DjEngine, deck: Deck, color: Color, mirror: Boolean, height: Dp, onLoad: () -> Unit) {
    val eqChanged = deck.high != 0f || deck.mid != 0f || deck.low != 0f || deck.filter != 0f
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val nav = @Composable {
            Row(Modifier.weight(3f).fillMaxHeight().clip(BtnShape).background(Btn).border(1.dp, BtnLine, BtnShape)) {
                Box(Modifier.weight(1f).fillMaxHeight().press({ deck.seek(0) }), contentAlignment = Alignment.Center) { SkipIcon(Ink, back = true) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(BtnLine))
                Box(Modifier.weight(1f).fillMaxHeight().press({ deck.toggle() }), contentAlignment = Alignment.Center) { Ico(if (deck.playing) Ic.pause else Ic.play, color, 26.dp) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(BtnLine))
                Box(Modifier.weight(1f).fillMaxHeight().press({ nextSong(engine, deck) ?: onLoad() }), contentAlignment = Alignment.Center) { SkipIcon(Ink, back = false) }
            }
        }
        val cue = @Composable {
            Row(Modifier.weight(2.2f).fillMaxHeight().clip(BtnShape).background(Btn).border(1.dp, BtnLine, BtnShape)) {
                // CUE: held, plays from the cue point; let go, it goes back there.
                Box(Modifier.weight(1.2f).fillMaxHeight().hold(deck, { deck.cuePress() }, { deck.cueRelease() }), contentAlignment = Alignment.Center) { BtnText("CUE", Ink, 12) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(BtnLine))
                Box(Modifier.weight(1f).fillMaxHeight().press({ deck.brake() }), contentAlignment = Alignment.Center) { BrakeIcon(color, deck.braking) }
            }
        }
        val reset = @Composable {
            DjButton(Modifier.weight(1.3f).fillMaxHeight(), on = eqChanged, color = color, onClick = { deck.setEq(0f, 0f, 0f, 0f) }) { BtnText("RESET", if (eqChanged) color else Label.copy(alpha = .5f), 12) }
        }
        val sync = @Composable {
            DjButton(Modifier.weight(1.3f).fillMaxHeight(), onClick = { deck.syncTo(engine.other(deck)) }) { BtnText("SYNC", Ink, 12) }
        }
        if (!mirror) { nav(); cue(); reset(); sync() } else { sync(); reset(); cue(); nav() }
    }
}

/** The next song of the library after the one on the deck; null when there is none. */
private fun nextSong(engine: DjEngine, deck: Deck): Unit? {
    val songs = Td.repo.library.value.songs
    if (songs.isEmpty()) return null
    val i = songs.indexOfFirst { it.uri == deck.song?.uri }
    val next = songs.getOrNull(i + 1) ?: songs.firstOrNull() ?: return null
    deck.load(next)
    return Unit
}

@Composable
private fun SkipIcon(color: Color, back: Boolean) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val h = size.height
        val bar = if (back) Offset(w * .15f, 0f) else Offset(w * .73f, 0f)
        drawRect(color, Offset(bar.x, h * .12f), Size(w * .14f, h * .76f))
        val p = Path()
        if (back) { p.moveTo(w * .85f, h * .12f); p.lineTo(w * .3f, h * .5f); p.lineTo(w * .85f, h * .88f) }
        else { p.moveTo(w * .15f, h * .12f); p.lineTo(w * .7f, h * .5f); p.lineTo(w * .15f, h * .88f) }
        p.close(); drawPath(p, color)
    }
}

/** A curved arrow with a red dot: the brake (the record slows down to a stop). */
@Composable
private fun BrakeIcon(color: Color, on: Boolean) {
    Canvas(Modifier.size(width = 30.dp, height = 18.dp)) {
        val h = size.height
        drawArc(color, 180f, 150f, false, Offset(2f, h * .25f), Size(h * 1.4f, h * 1.3f), style = Stroke(h * .16f, cap = StrokeCap.Round))
        val tip = Offset(2f + h * 1.32f, h * .45f)
        drawPath(Path().apply { moveTo(tip.x - h * .3f, tip.y - h * .3f); lineTo(tip.x + h * .2f, tip.y + h * .05f); lineTo(tip.x - h * .3f, tip.y + h * .28f); close() }, color)
        drawCircle(if (on) Rec else Rec.copy(alpha = .85f), h * .22f, Offset(size.width - h * .25f, h * .62f))
    }
}

// ---------------------------------------------------------------- mixer

@Composable
private fun Mixer(engine: DjEngine, ca: Color, cb: Color, compact: Boolean, frame: State<Long>, modifier: Modifier, onLoad: (Int) -> Unit) {
    val a = engine.a; val b = engine.b
    Column(modifier.background(Color(0xFF0F0F10)).padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // AUTOMIX (with its red light), KEY LOCK, the crossfader curve.
        Row(Modifier.fillMaxWidth().height(if (compact) 32.dp else 42.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DjButton(Modifier.weight(1.2f).fillMaxHeight(), on = engine.automix, color = Rec, onClick = {
                val lib = Td.repo.library.value
                val pool = lib.favorites.takeIf { it.size >= 6 } ?: lib.songs
                engine.setAutomix(!engine.automix, pool)
            }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(CircleShape).border(1.5.dp, Ink, CircleShape).padding(3.dp).clip(CircleShape).background(Rec))
                    Spacer(Modifier.width(4.dp))
                    BtnText("AUTO", Ink, 12)
                }
            }
            DjButton(Modifier.weight(1f).fillMaxHeight(), on = engine.keyLock, color = ca, onClick = { engine.setKeyLockOn(!engine.keyLock) }) {
                BtnText("KEY\nLOCK", if (engine.keyLock) ca else Ink, 9, true)
            }
            DjButton(Modifier.weight(1f).fillMaxHeight(), on = engine.curve == "cut", color = cb, onClick = { engine.setCurveTo(if (engine.curve == "cut") "smooth" else "cut") }) {
                CurveIcon(if (engine.curve == "cut") cb else Ink, engine.curve == "cut")
            }
        }
        Spacer(Modifier.height(4.dp))
        // FILTER, GAIN | GAIN, FILTER.
        Row(Modifier.fillMaxWidth().weight(1f)) {
            KnobCell("FILTER", a.filter, ca, 0f, true, Modifier.weight(1f)) { a.setEq(f = it) }
            KnobCell("GAIN", a.gain * 2 - 1, ca, 0f, false, Modifier.weight(1f)) { a.gain = (it + 1) / 2 }
            KnobCell("GAIN", b.gain * 2 - 1, cb, 0f, false, Modifier.weight(1f)) { b.gain = (it + 1) / 2 }
            KnobCell("FILTER", b.filter, cb, 0f, true, Modifier.weight(1f)) { b.setEq(f = it) }
        }
        // EQ of A | meters, master volume and the channel faders | EQ of B.
        Row(Modifier.fillMaxWidth().weight(3.3f)) {
            EqColumn(a, ca, false, Modifier.weight(1f).fillMaxHeight()) { onLoad(0) }
            Column(Modifier.weight(1.15f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Vu(a, frame, ca, Modifier.width(7.dp).fillMaxHeight().padding(vertical = 4.dp))
                    KnobCell("VOLUME", engine.master * 2 - 1, Color(0xFF29C8F0), 1f, true, Modifier.weight(1f).fillMaxHeight(), big = true) { engine.master = (it + 1) / 2 }
                    Vu(b, frame, cb, Modifier.width(7.dp).fillMaxHeight().padding(vertical = 4.dp))
                }
                Row(Modifier.fillMaxWidth().weight(1.55f)) {
                    ChannelFader(a.volume, ca, Modifier.weight(1f).fillMaxHeight()) { a.volume = it }
                    ChannelFader(b.volume, cb, Modifier.weight(1f).fillMaxHeight()) { b.volume = it }
                }
            }
            EqColumn(b, cb, true, Modifier.weight(1f).fillMaxHeight()) { onLoad(1) }
        }
        CrossFader(engine, ca, cb, Modifier.fillMaxWidth().height(if (compact) 30.dp else 40.dp))
    }
}

@Composable
private fun CurveIcon(color: Color, cut: Boolean) {
    Canvas(Modifier.size(width = 26.dp, height = 18.dp)) {
        val w = size.width; val h = size.height
        val p = Path()
        if (cut) { p.moveTo(0f, h); p.lineTo(w * .12f, h * .1f); p.lineTo(w * .88f, h * .1f); p.lineTo(w, h) }
        else { p.moveTo(0f, h); p.quadraticBezierTo(w * .5f, -h * .7f, w, h) }
        drawPath(p, color, style = Stroke(2.5f, cap = StrokeCap.Round))
    }
}

/** EQ: TREBLE, MID, BASS, and the button that loads a song on the deck. Mirrored for deck B. */
@Composable
private fun EqColumn(deck: Deck, color: Color, mirror: Boolean, modifier: Modifier, onLoad: () -> Unit) {
    Box(modifier) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            KnobCell("TREBLE", deck.high, color, 0f, false, Modifier.weight(1f).fillMaxWidth()) { deck.setEq(h = it) }
            KnobCell("MID", deck.mid, color, 0f, false, Modifier.weight(1f).fillMaxWidth()) { deck.setEq(m = it) }
            KnobCell("BASS", deck.low, color, 0f, false, Modifier.weight(1f).fillMaxWidth()) { deck.setEq(l = it) }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth(.9f).weight(.85f).clip(RoundedCornerShape(4.dp)).background(Color(0xFF111112)).border(2.dp, color, RoundedCornerShape(4.dp)).press({ onLoad() }),
                contentAlignment = Alignment.Center) { AddSongIcon(color) }
        }
        // The bracket that groups the three EQ knobs.
        Canvas(Modifier.align(if (mirror) Alignment.TopEnd else Alignment.TopStart).width(6.dp).fillMaxHeight(.66f).padding(vertical = 14.dp)) {
            val x = if (mirror) 0f else size.width
            val p = Path().apply { moveTo(x, 0f); lineTo(if (mirror) size.width else 0f, 0f); lineTo(if (mirror) size.width else 0f, size.height); lineTo(x, size.height) }
            drawPath(p, Color.White.copy(alpha = .45f), style = Stroke(1.5f))
        }
    }
}

@Composable
private fun AddSongIcon(color: Color) {
    Canvas(Modifier.size(30.dp)) {
        val s = size.width
        drawLine(color, Offset(s * .1f, s * .2f), Offset(s * .32f, s * .2f), s * .07f)
        drawLine(color, Offset(s * .21f, s * .09f), Offset(s * .21f, s * .31f), s * .07f)
        drawLine(color, Offset(s * .45f, s * .3f), Offset(s * .45f, s * .78f), s * .07f)
        drawLine(color, Offset(s * .82f, s * .2f), Offset(s * .82f, s * .68f), s * .07f)
        drawLine(color, Offset(s * .43f, s * .3f), Offset(s * .84f, s * .18f), s * .12f)
        drawCircle(color, s * .12f, Offset(s * .35f, s * .8f))
        drawCircle(color, s * .12f, Offset(s * .72f, s * .7f))
    }
}

/** A knob with its name under it, as big as its place allows. */
@Composable
private fun KnobCell(label: String, value: Float, color: Color, default: Float, ring: Boolean, modifier: Modifier, big: Boolean = false, onChange: (Float) -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val k = minOf(maxWidth * .92f, maxHeight - 16.dp, if (big) 110.dp else 76.dp).coerceAtLeast(12.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Knob(value, color, k, default, ring, onChange)
            SmallLabel(label, size = 10)
        }
    }
}

/**
 * A black knob from -1 to +1 with a dot of its color: drag up or down, double tap to center it. [ring] draws the
 * value as a colored arc around it (filter, volume). The bottom of an EQ knob kills the band (red dot).
 */
@Composable
private fun Knob(value: Float, color: Color, size: Dp, default: Float, ring: Boolean, onChange: (Float) -> Unit) {
    val v = rememberUpdatedState(value)
    val set = rememberUpdatedState(onChange)
    Canvas(Modifier.size(size)
        .pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); set.value((v.value - dy / 160f).coerceIn(-1f, 1f)) } }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set.value(default) }) }
    ) {
        val r = this.size.minDimension / 2
        if (r < 2f) return@Canvas
        val c = center
        val ang = 270f + value * 135f
        if (ring) {
            val zero = if (default >= 1f) 135f else 270f
            val ar = r * .93f
            drawArc(color, minOf(zero, ang), abs(ang - zero).coerceAtLeast(2f), false, c - Offset(ar, ar), Size(ar * 2, ar * 2), style = Stroke(r * .1f, cap = StrokeCap.Round))
        }
        val kr = r * .8f
        // Shadow, dimpled edge, then the domed black cap.
        drawCircle(Color.Black.copy(alpha = .7f), kr * 1.04f, c + Offset(0f, kr * .06f))
        drawCircle(Color(0xFF1B1B1D), kr, c)
        rotate(value * 135f, c) {
            val n = 30
            val pts = List(n) { i -> val a = i * 2 * PI.toFloat() / n; c + Offset(cos(a), sin(a)) * (kr * .9f) }
            drawPoints(pts, PointMode.Points, Color(0xFF060607), kr * .13f, StrokeCap.Round)
        }
        drawCircle(Brush.radialGradient(listOf(Color(0xFF4A4A4E), Color(0xFF232325), Color(0xFF111112)), c - Offset(kr * .25f, kr * .3f), kr * 1.05f), kr * .8f, c)
        drawCircle(Color.Black, kr * .8f, c, style = Stroke(1.2f))
        val a = (ang * PI / 180).toFloat()
        val dot = c + Offset(cos(a), sin(a)) * (kr * .6f)
        drawCircle(if (value <= -0.98f && default == 0f && !ring) Rec else color, kr * .085f, dot)
    }
}

/** A channel fader: ticks on both sides, the track filled with the deck color up to the cap. */
@Composable
private fun ChannelFader(value: Float, color: Color, modifier: Modifier, onChange: (Float) -> Unit) {
    val v = rememberUpdatedState(value)
    val set = rememberUpdatedState(onChange)
    Canvas(modifier.pointerInput(Unit) { detectVerticalDragGestures { ch, dy -> ch.consume(); set.value((v.value - dy / (size.height * .85f)).coerceIn(0f, 1f)) } }) {
        val w = size.width; val h = size.height
        val pad = 14f
        for (i in 0..12) {
            val ty = pad + i * (h - pad * 2) / 12
            drawLine(Color(0xFF3C3C40), Offset(w * .12f, ty), Offset(w * .88f, ty), 1.5f)
        }
        val y = pad + (1 - value) * (h - pad * 2)
        drawRect(Color.Black, Offset(w / 2 - 5f, pad), Size(10f, h - pad * 2))
        drawRect(color, Offset(w / 2 - 5f, y), Size(10f, h - pad - y))
        capVertical(Offset(w / 2, y), w * .72f, 30f, color)
    }
}

/** LED meter of a channel, from green to red; unlit LEDs stay dark. */
@Composable
private fun Vu(deck: Deck, frame: State<Long>, color: Color, modifier: Modifier) {
    Canvas(modifier.graphicsLayer()) {
        frame.value
        val lvl = (deck.meter.level * deck.volume * 1.5f).coerceIn(0f, 1f)
        val n = 14; val h = size.height / n
        if (h <= 2f) return@Canvas
        for (i in 0 until n) {
            val on = lvl > i.toFloat() / n
            val c = when { i >= n - 2 -> Rec; i >= n - 5 -> Color(0xFFFFD21A); else -> Color(0xFFB6E84A) }
            drawRect(if (on) c else c.copy(alpha = .16f), Offset(0f, size.height - (i + 1) * h + 1), Size(size.width, h - 2))
        }
    }
}

@Composable
private fun CrossFader(engine: DjEngine, ca: Color, cb: Color, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Txt("‹ A", Type.t1.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), Ink)
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp)
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, dx -> ch.consume(); engine.cross = (engine.cross + dx / (size.width * .45f)).coerceIn(-1f, 1f) } }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { engine.cross = 0f }) }
        ) {
            val w = size.width; val h = size.height; val mid = h / 2
            val pad = 6f
            for (i in 0..8) {
                val x = pad + i * (w - pad * 2) / 8
                drawLine(Color(0xFF3C3C40), Offset(x, h * .1f), Offset(x, h * .9f), 1.5f)
            }
            val x = pad + (engine.cross + 1) / 2 * (w - pad * 2)
            drawLine(ca, Offset(pad, mid), Offset(x, mid), 10f, StrokeCap.Round)
            drawLine(cb, Offset(x, mid), Offset(w - pad, mid), 10f, StrokeCap.Round)
            val cw = 20f; val ch = h * .9f
            val tl = Offset(x - cw / 2, mid - ch / 2)
            drawRoundRect(Color.Black.copy(alpha = .6f), tl + Offset(2f, 2f), Size(cw, ch), CornerRadius(3f))
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF9A9BA0), Color(0xFF45464A), Color(0xFF2A2A2D), Color(0xFF6E6F74)), tl.x, tl.x + cw), tl, Size(cw, ch), CornerRadius(3f))
            drawLine(Color.White, Offset(x, tl.y + 3f), Offset(x, tl.y + ch - 3f), 2.5f)
        }
        Txt("B ›", Type.t1.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), Ink)
    }
}

// ---------------------------------------------------------------- settings

/** The gear: turntable or CDJ jog wheel, the tempo range. */
@Composable
private fun Settings(open: Boolean, engine: DjEngine, vinyl: Boolean, setVinyl: (Boolean) -> Unit, onMixes: () -> Unit, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(open, Modifier.align(Alignment.TopEnd), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.safeDrawingPadding().padding(top = 44.dp, end = 10.dp).width(250.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF18181A))
                .border(1.dp, PanelLine, RoundedCornerShape(12.dp)).clickable(remember { MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("DJ settings", Type.t1.copy(fontWeight = FontWeight.Bold), Ink)
                DjButton(Modifier.fillMaxWidth().height(34.dp), onClick = onMixes) { BtnText("Save or open a mix", Ink, 12) }
                SettingRow("Jog wheel", listOf("Vinyl" to vinyl, "CDJ" to !vinyl)) { setVinyl(it == 0) }
                SettingRow("Tempo range", listOf("±8%" to (engine.pitchRange == 8), "±16%" to (engine.pitchRange == 16), "±50%" to (engine.pitchRange == 50))) {
                    engine.changePitchRange(listOf(8, 16, 50)[it])
                }
                SettingRow("Crossfader", listOf("Smooth" to (engine.curve != "cut"), "Cut" to (engine.curve == "cut"))) { engine.setCurveTo(if (it == 0) "smooth" else "cut") }
                SettingRow("Key lock", listOf("Off" to !engine.keyLock, "On" to engine.keyLock)) { engine.setKeyLockOn(it == 1) }
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
    Column {
        Txt(title, Type.t2.copy(fontSize = 11.sp), Dim)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            options.forEachIndexed { i, (name, on) ->
                DjButton(Modifier.weight(1f).height(30.dp), on = on, color = Color(0xFF29C8F0), onClick = { onPick(i) }) { BtnText(name, if (on) Color(0xFF29C8F0) else Ink, 12) }
            }
        }
    }
}

// ---------------------------------------------------------------- saved mixes

/** The saved mixes: the two decks as they are now can be saved under a name, and opened again another day. */
@Composable
private fun MixSheet(open: Boolean, engine: DjEngine, onDismiss: () -> Unit) {
    val blue = Color(0xFF29C8F0)
    val json by Td.prefs.djMixes.state.collectAsStateWithLifecycle()
    val list = remember(json) { DjMixes.list(json) }
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    /** The mix whose cross was tapped: a second tap deletes it. */
    var sure by remember { mutableStateOf(0L) }
    LaunchedEffect(open) { if (open) { name = DjMixes.nameOf(engine); note = ""; sure = 0L } }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(open, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth(.55f).fillMaxHeight().safeDrawingPadding().padding(8.dp)
                    .clip(RoundedCornerShape(22.dp)).background(Color(0xF20B0D16)).border(1.dp, PanelLine, RoundedCornerShape(22.dp))
                    .clickable(remember { MutableInteractionSource() }, null) {}.padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("My mixes", Type.h2.copy(fontSize = 17.sp), blue, Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).press(onDismiss), contentAlignment = Alignment.Center) { Ico(Ic.close, Ink, 18.dp) }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(name, { name = it }, "Name of the mix", Modifier.weight(1f))
                    DjButton(Modifier.width(74.dp).height(40.dp), on = true, color = blue, onClick = {
                        note = if (DjMixes.save(engine, name)) "Saved" else "Load a song on a deck first"
                    }) { BtnText("Save", blue, 13, bold = true) }
                }
                if (note.isNotEmpty()) Txt(note, Type.t2, Dim, Modifier.padding(top = 6.dp), maxLines = 2)
                Spacer(Modifier.height(8.dp))
                if (list.isEmpty()) Txt("No mix yet. Saving keeps both songs, their place, tempo, cue, volume and EQ.", Type.t2, Dim, Modifier.padding(8.dp), maxLines = 3)
                LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.id }) { mix ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            val lost = DjMixes.open(engine, mix)
                            if (lost.isEmpty()) onDismiss() else note = "No longer on the phone: " + lost.joinToString(", ")
                        }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Txt(mix.name, Type.t1.copy(fontSize = 13.sp), Ink)
                                Txt(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(mix.id)), Type.t2.copy(fontSize = 11.sp), Dim)
                            }
                            Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).press({ if (sure == mix.id) { DjMixes.delete(mix.id); sure = 0L } else sure = mix.id }).padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center) { if (sure == mix.id) Txt("Delete?", Type.t2, Rec) else Ico(Ic.trash, Dim, 18.dp) }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- loading songs

/** A chip of the song picker. */
@Composable
private fun BarChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp).clip(RoundedCornerShape(50))
            .background(if (on) Color(0xFF29C8F0) else Btn)
            .border(1.dp, if (on) Color(0xFF29C8F0) else BtnLine, RoundedCornerShape(50))
            .press(onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, Type.kicker.copy(fontSize = 10.sp), if (on) Bg else Ink) }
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
