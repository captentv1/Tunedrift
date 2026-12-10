package com.musicflow.play.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Music → the backgrounds: smoothed level and bass, and a pulse on each beat (0 when nothing plays). */
class Pulse {
    var level by mutableFloatStateOf(0f)
    var bass by mutableFloatStateOf(0f)
    var kick by mutableFloatStateOf(0f)
    var time by mutableFloatStateOf(0f)
    private var lastBeat = 0L

    fun step(dt: Float, playing: Boolean, reactive: Boolean) {
        time += dt
        val m = Td.meter
        val tl = if (playing && reactive) m.level else 0f
        val tb = if (playing && reactive) m.bass else 0f
        level += (tl - level) * min(1f, dt * 8f)
        bass += (tb - bass) * min(1f, dt * (if (tb > bass) 18f else 5f))
        if (playing && reactive && m.beat != lastBeat) { lastBeat = m.beat; kick = 1f }
        kick = max(0f, kick - dt * 3.2f)
    }
}

/** The one clock of the moving backgrounds, shared by every screen (one animation instead of one per screen). */
val LocalPulse = androidx.compose.runtime.staticCompositionLocalOf<Pulse?> { null }

@Composable
fun rememberPulse(): Pulse {
    // Inside the app's screens the clock already runs: it is shared, not started a second (or third) time.
    LocalPulse.current?.let { return it }
    val look = LocalTd.current
    val pulse = remember { Pulse() }
    val state by Td.player.state.collectAsStateWithLifecycle()
    LaunchedEffect(look.animations, look.reactive, state.playing) {
        if (!look.animations) return@LaunchedEffect
        var last = 0L
        // With music (and moving with it): every frame. Without: the shapes only drift slowly, so about 15 frames a
        // second look the same and cost the battery a quarter as much.
        val full = state.playing && look.reactive
        while (true) {
            withFrameNanos { t ->
                val dt = if (last == 0L) 0.016f else ((t - last) / 1e9f).coerceIn(0f, 0.1f)
                last = t
                pulse.step(dt, state.playing, look.reactive)
            }
            if (!full) kotlinx.coroutines.delay(50)
        }
    }
    return pulse
}

/** The background of every screen, for each style. [tint] is the cover's color on the player screen. */
@Composable
fun Backdrop(pulse: Pulse, modifier: Modifier = Modifier.fillMaxSize(), tint: Color? = null, still: Boolean = false) {
    val look = LocalTd.current
    // [still]: hidden under another full screen (the player): drawn once as it is, not again at every frame.
    val frozen = remember(still) { if (still) androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { pulse.time } else -1f }
    Canvas(modifier) {
        drawRect(look.p.bg)
        val t = if (frozen >= 0f) frozen else pulse.time
        val bass = if (frozen >= 0f) 0f else pulse.bass
        val kick = if (frozen >= 0f) 0f else pulse.kick
        val beat = bass * 0.22f + kick * 0.08f
        when (look.style) {
            Style.LIQUID -> { blobs(look, t, beat, tint, 1.15f); shapes(look, t, bass, kick) }
            Style.GLASS -> blobs(look, t, beat, tint, 1f)
            Style.CLASSIC -> {
                val g1 = tint?.copy(alpha = .22f) ?: look.t2
                drawRect(Brush.radialGradient(listOf(g1.copy(alpha = g1.alpha * (1f + beat * 2f)), Color.Transparent),
                    center = Offset(size.width * .2f, -size.height * .1f), radius = size.width * 1.2f))
                drawRect(Brush.radialGradient(listOf(look.t1, Color.Transparent), center = Offset(size.width, 0f), radius = size.width * .9f))
            }
        }
    }
}

private fun DrawScope.blobs(look: Look, t: Float, beat: Float, tint: Color?, spread: Float) {
    val w = size.width; val h = size.height
    val base = listOf(Offset(.15f, .20f), Offset(.85f, .30f), Offset(.70f, .80f), Offset(.18f, .62f))
    val radii = listOf(.62f, .56f, .66f, .50f)
    val colors = if (tint != null) listOf(tint.copy(alpha = .75f), look.p.blobs[1], tint.copy(alpha = .5f), look.p.blobs[3]) else look.p.blobs
    for (i in 0 until 4) {
        val ph = t * (0.05f + i * 0.013f) + i * 1.7f
        val c = Offset((base[i].x + sin(ph) * .06f * spread) * w, (base[i].y + cos(ph * 1.3f) * .05f * spread) * h)
        val r = max(w, h) * radii[i] * (1f + beat * (if (i % 2 == 0) 1f else .6f))
        drawCircle(Brush.radialGradient(listOf(colors[i], colors[i].copy(alpha = 0f)), center = c, radius = r), r, c)
    }
}

/** Liquid Glass: glass shapes that float, turn and swell with the beat. */
private fun DrawScope.shapes(look: Look, t: Float, bass: Float, kick: Float) {
    val w = size.width; val h = size.height
    val unit = min(w, h)
    val dark = look.dark
    val fill = if (dark) Color.White.copy(alpha = .05f) else Color.White.copy(alpha = .30f)
    val edge = Brush.linearGradient(
        if (dark) listOf(Color.White.copy(alpha = .38f), Color.White.copy(alpha = .04f), Color.White.copy(alpha = .16f))
        else listOf(Color.White.copy(alpha = .95f), Color.White.copy(alpha = .25f), Color.White.copy(alpha = .75f))
    )
    val shine = if (dark) Color.White.copy(alpha = .10f) else Color.White.copy(alpha = .55f)
    data class S(val x: Float, val y: Float, val r: Float, val kind: Int, val speed: Float, val spin: Float)
    val list = listOf(
        S(.82f, .12f, .20f, 0, .07f, 0f), S(.10f, .38f, .13f, 1, .05f, 8f), S(.75f, .55f, .16f, 2, .06f, 12f),
        S(.22f, .82f, .19f, 0, .045f, 0f), S(.55f, .28f, .07f, 3, .09f, 20f), S(.92f, .86f, .11f, 1, .06f, -10f),
        S(.40f, .66f, .06f, 0, .1f, 0f),
    )
    for ((i, s) in list.withIndex()) {
        val ph = t * s.speed + i * 2.1f
        val cx = (s.x + sin(ph) * .04f) * w
        val cy = (s.y + cos(ph * .8f) * .035f) * h
        val r = s.r * unit * (1f + bass * .10f + kick * (if (i % 3 == 0) .06f else .03f))
        val angle = t * s.spin
        withTransform({ rotate(angle, Offset(cx, cy)) }) {
            when (s.kind) {
                0 -> {
                    drawCircle(fill, r, Offset(cx, cy))
                    drawCircle(edge, r, Offset(cx, cy), style = Stroke(width = r * .03f + 1.5f))
                    drawCircle(Brush.radialGradient(listOf(shine, Color.Transparent), center = Offset(cx - r * .35f, cy - r * .4f), radius = r * .7f), r, Offset(cx, cy))
                }
                1 -> drawCircle(edge, r, Offset(cx, cy), style = Stroke(width = r * .22f), alpha = if (dark) .55f else .9f)
                2 -> {
                    val sz = Size(r * 1.6f, r * 1.6f)
                    val tl = Offset(cx - sz.width / 2, cy - sz.height / 2)
                    drawRoundRect(fill, tl, sz, CornerRadius(r * .45f))
                    drawRoundRect(edge, tl, sz, CornerRadius(r * .45f), style = Stroke(width = r * .03f + 1.5f))
                    drawRoundRect(Brush.linearGradient(listOf(shine, Color.Transparent), start = tl, end = Offset(cx, cy)), tl, sz, CornerRadius(r * .45f))
                }
                else -> {
                    val sz = Size(r * 3.2f, r * 1.2f)
                    val tl = Offset(cx - sz.width / 2, cy - sz.height / 2)
                    drawRoundRect(fill, tl, sz, CornerRadius(sz.height / 2))
                    drawRoundRect(edge, tl, sz, CornerRadius(sz.height / 2), style = Stroke(width = 2f))
                }
            }
        }
    }
}
