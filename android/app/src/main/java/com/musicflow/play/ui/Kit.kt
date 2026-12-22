package com.musicflow.play.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Look
import com.musicflow.play.ui.theme.Type

/** A glass (or plain, in the classic style) panel: fill, light on the top edge, thin bright border. */
fun Modifier.glass(look: Look, shape: Shape, strong: Boolean = false, fill: Color? = null): Modifier = this
    .clip(shape)
    .background(fill ?: if (strong) look.surfaceStrong else look.surface)
    .then(if (look.sheen != null && !strong) Modifier.background(look.sheen) else Modifier)
    .border(1.dp, look.stroke, shape)

/** Shrinks a little while pressed (the web page's :active scale). */
@Composable
fun Modifier.press(onClick: () -> Unit, onLong: (() -> Unit)? = null, scaleTo: Float = .94f, enabled: Boolean = true): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    // The size is changed while drawing only: a press no longer rebuilds the row at every frame of its animation.
    val s = animateFloatAsState(if (pressed) scaleTo else 1f, spring(stiffness = 900f), label = "press")
    val m = this.graphicsLayer { val v = s.value; scaleX = v; scaleY = v }
    if (onLong == null) return m.clickable(src, null, enabled = enabled, onClick = onClick)
    // The newest actions, without restarting the touch detection each time the list is redrawn.
    val tap = rememberUpdatedState(onClick)
    val long = rememberUpdatedState<() -> Unit>(onLong)
    val on = rememberUpdatedState(enabled)
    return m.pointerInput(Unit) {
        detectTapGestures(onPress = { val p = androidx.compose.foundation.interaction.PressInteraction.Press(it); src.emit(p); tryAwaitRelease(); src.emit(androidx.compose.foundation.interaction.PressInteraction.Release(p)) },
            onTap = { if (on.value) tap.value() }, onLongPress = { if (on.value) long.value() })
    }
}

@Composable
fun Txt(text: String, style: TextStyle = Type.body, color: Color = LocalTd.current.ink, modifier: Modifier = Modifier, maxLines: Int = 1, weight: FontWeight? = null) {
    Text(text, modifier, color = color, style = if (weight != null) style.copy(fontWeight = weight) else style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Ico(icon: ImageVector, tint: Color = LocalTd.current.ink, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Icon(icon, null, modifier.size(size), tint = tint)
}

@Composable
fun IconBtn(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, size: Dp = 42.dp, plain: Boolean = false, tint: Color? = null) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(if (look.glassy) size / 2 else 14.dp)
    Box(
        modifier.size(size).then(if (plain) Modifier.clip(CircleShape) else Modifier.glass(look, shape, fill = if (look.glassy) look.chip else null))
            .then(if (on) Modifier.border(1.dp, look.accent, shape) else Modifier)
            .press(onClick),
        contentAlignment = Alignment.Center,
    ) { Ico(icon, tint ?: if (on) look.accent else look.ink, if (size < 40.dp) 18.dp else 20.dp) }
}

enum class BtnKind { Primary, Normal, Danger, Ghost }

@Composable
fun Btn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, kind: BtnKind = BtnKind.Normal, big: Boolean = false, enabled: Boolean = true) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(50)
    val base = modifier.height(if (big) 48.dp else 40.dp)
    val m = when (kind) {
        BtnKind.Primary -> base.clip(shape).background(look.accentBrush).then(if (look.style == com.musicflow.play.ui.theme.Style.LIQUID) Modifier.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .55f), Color.Transparent)), shape) else Modifier)
        BtnKind.Danger -> base.clip(shape).background(look.p.err.copy(alpha = .12f)).border(1.dp, look.p.err.copy(alpha = .45f), shape)
        BtnKind.Ghost -> base.clip(shape)
        BtnKind.Normal -> base.glass(look, shape, fill = look.chip)
    }
    val fg = when (kind) { BtnKind.Primary -> look.onAccent; BtnKind.Danger -> look.p.err; else -> look.ink }
    Row(
        m.press(onClick, enabled = enabled).padding(horizontal = if (big) 24.dp else 18.dp).then(if (!enabled) Modifier.scale(1f) else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Ico(icon, fg.copy(alpha = if (enabled) 1f else .5f), 18.dp)
        Txt(text, Type.button.copy(fontSize = if (big) 15.sp else 13.5.sp), fg.copy(alpha = if (enabled) 1f else .5f))
    }
}

@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(50)
    val bg by animateColorAsState(if (on) look.ink else look.chip, label = "chip")
    Row(
        modifier.clip(shape).background(bg).border(1.dp, if (on) SolidColor(look.ink) else look.stroke, shape).press(onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Ico(icon, if (on) look.p.bg else look.ink, 16.dp)
        Txt(text, Type.button.copy(fontSize = 13.sp), if (on) look.p.bg else look.ink)
    }
}

/** A section box of the settings and the import screen. */
@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalTd.current
    Column(modifier.fillMaxWidth().glass(look, look.shapeLg).padding(18.dp)) {
        if (title != null) { Txt(title, Type.h2.copy(fontSize = 16.sp)); Spacer(Modifier.height(10.dp)) }
        content()
    }
}

/** On/off switch drawn like the web page's (accent track, round knob). */
@Composable
fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val look = LocalTd.current
    val x by animateFloatAsState(if (on) 1f else 0f, spring(stiffness = 700f), label = "toggle")
    Box(
        Modifier.size(48.dp, 28.dp).clip(RoundedCornerShape(50))
            .background(if (on) look.accentBrush else SolidColor(look.chip))
            .border(1.dp, look.stroke, RoundedCornerShape(50))
            .clickable { onChange(!on) }
            .drawBehind {
                val r = size.height / 2 - 4.dp.toPx()
                drawCircle(Color.White, r, Offset(4.dp.toPx() + r + x * (size.width - 8.dp.toPx() - 2 * r), size.height / 2))
            }
    )
}

@Composable
fun SettingRow(title: String, sub: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    val look = LocalTd.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(look.t2), contentAlignment = Alignment.Center) { Ico(icon, look.accent, 18.dp) }
        Column(Modifier.weight(1f)) {
            Txt(title, Type.t1)
            if (sub != null) Txt(sub, Type.t2, look.muted, maxLines = 3)
        }
        trailing()
    }
}

@Composable
fun ToggleRow(title: String, sub: String?, on: Boolean, icon: ImageVector? = null, onChange: (Boolean) -> Unit) =
    SettingRow(title, sub, icon, { onChange(!on) }) { Toggle(on, onChange) }

/** Thin slider: track, filled part in the accent color, round knob; drag or tap anywhere. */
@Composable
fun Slide(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, onEnd: (Float) -> Unit = {}, height: Dp = 26.dp, track: Dp = 5.dp, color: Color? = null) {
    val look = LocalTd.current
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(value) }
    val v = if (dragging) local else value
    // The gestures below are set up once: without this they would keep the actions of the first song shown
    // (its length), and a tap would then land at another second in the next songs.
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    Box(
        modifier.height(height).fillMaxWidth()
            .pointerInput(Unit) {
                detectTapGestures { o -> val f = (o.x / size.width).coerceIn(0f, 1f); change(f); end(f) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = true; local = (o.x / size.width).coerceIn(0f, 1f); change(local) },
                    onDragEnd = { dragging = false; end(local) },
                    // Interrupted: the last place chosen is kept (else the bar stayed stuck there without moving the music).
                    onDragCancel = { dragging = false; end(local) },
                ) { ch, _ -> local = (ch.position.x / size.width).coerceIn(0f, 1f); change(local) }
            }
            .drawBehind {
                val th = track.toPx(); val y = size.height / 2
                val trackColor = if (look.dark) Color.White.copy(alpha = .16f) else Color.Black.copy(alpha = .10f)
                drawRoundRect(trackColor, Offset(0f, y - th / 2), Size(size.width, th), CornerRadius(th))
                drawRoundRect(if (color != null) SolidColor(color) else look.accentBrush, Offset(0f, y - th / 2), Size(size.width * v.coerceIn(0f, 1f), th), CornerRadius(th))
                val r = if (dragging) 9.dp.toPx() else 7.dp.toPx()
                drawCircle(Color.Black.copy(alpha = .25f), r + 1.5f, Offset(size.width * v, y + 1.5f))
                drawCircle(if (look.dark) look.ink else Color.White, r, Offset(size.width * v, y))
            }
    )
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onDone: (() -> Unit)? = null, singleLine: Boolean = true, minHeight: Dp = 44.dp) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(if (singleLine) 50 else 16)
    Row(
        modifier.fillMaxWidth().then(Modifier.height(if (singleLine) minHeight else 120.dp)).glass(look, shape, fill = look.chip)
            .padding(horizontal = 14.dp, vertical = if (singleLine) 0.dp else 10.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (icon != null) { Ico(icon, look.muted, 18.dp); Spacer(Modifier.width(10.dp)) }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Txt(placeholder, Type.body, look.muted)
            BasicTextField(
                value, onChange, singleLine = singleLine, textStyle = Type.body.copy(color = look.ink),
                cursorBrush = SolidColor(look.accent), modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = if (onDone != null) ImeAction.Search else ImeAction.Default),
                keyboardActions = KeyboardActions(onSearch = { onDone?.invoke() }, onDone = { onDone?.invoke() }),
            )
        }
        if (value.isNotEmpty() && singleLine) Box(Modifier.size(28.dp).clip(CircleShape).background(look.chip).clickable { onChange("") }, contentAlignment = Alignment.Center) {
            Ico(Ic.close, look.muted, 14.dp)
        }
    }
}

@Composable
fun Kicker(text: String, modifier: Modifier = Modifier) = Txt(text.uppercase(), Type.kicker, LocalTd.current.muted, modifier)

/** Page header: small title above, big title, line under (as on the web page). */
@Composable
fun Head(kicker: String?, title: String, sub: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(top = 10.dp, bottom = 16.dp)) {
        if (kicker != null) Kicker(kicker)
        Txt(title, Type.h1, maxLines = 2, modifier = Modifier.padding(top = 2.dp))
        if (sub != null) Txt(sub, Type.body, LocalTd.current.muted, Modifier.padding(top = 6.dp), maxLines = 2)
    }
}

@Composable
fun Empty(icon: ImageVector, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Ico(icon, LocalTd.current.muted.copy(alpha = .6f), 52.dp)
        Spacer(Modifier.height(14.dp))
        Text(text, color = LocalTd.current.muted, style = Type.body, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, more: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 26.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, Type.h2, modifier = Modifier.weight(1f))
        if (more != null) Txt("See all", Type.button, LocalTd.current.accent, Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = more).padding(6.dp))
    }
}

@Composable
fun GlassBox(modifier: Modifier = Modifier, shape: Shape? = null, strong: Boolean = false, padding: PaddingValues = PaddingValues(0.dp), content: @Composable BoxScope.() -> Unit) {
    val look = LocalTd.current
    Box(modifier.glass(look, shape ?: look.shapeLg, strong).padding(padding), content = content)
}

fun fmtTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun plural(n: Int, word: String, many: String = word + "s") = "$n ${if (n == 1) word else many}"

fun fmtTotal(ms: Long): String {
    val m = ms / 60000
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}
