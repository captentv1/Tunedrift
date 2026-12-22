package com.musicflow.play.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td

/** Colors of one theme (the same names and colors as the web page's themes, plus the two Liquid ones). */
@Immutable
data class Palette(
    val id: String,
    val name: String,
    val group: String,
    val dark: Boolean,
    val bg: Color,
    val panel: Color,
    val panel2: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val accent: Color,
    val accentInk: Color,
    val blobs: List<Color>,
    val grad: List<Color>,
    val menu: Color,
    val fav: Color = Color(0xFFFF4F7B),
    val err: Color = Color(0xFFE5484D),
    /** The light on the edges of the panels and of the floating shapes (dark themes). */
    val rim: Color = Color.White,
)

private fun c(hex: Long) = Color(hex)
private fun Color.a(alpha: Float) = copy(alpha = alpha)

object Palettes {
    private val glassInk = c(0xFFF4F2FF)
    private val glassMuted = Color(232, 228, 255).a(.68f)
    private fun glass(id: String, name: String, bg: Long, menu: Long, accent: Long, b: List<Color>, g: List<Long>) = Palette(
        id, name, "Glass", true, c(bg), Color.White.a(.075f), Color.White.a(.10f), glassInk, glassMuted, Color.White.a(.16f),
        c(accent), Color.White, b, g.map { c(it) }, c(menu),
    )

    val all: List<Palette> = listOf(
        Palette("liquid", "Liquid white", "Liquid", false, c(0xFFEAF0FA), Color.White.a(.55f), Color.White.a(.72f), c(0xFF111427),
            c(0xFF111427).a(.60f), Color.White.a(.75f), c(0xFF3C5BF0), Color.White,
            listOf(c(0xFF8EC5FF).a(.85f), c(0xFFC9B6FF).a(.80f), c(0xFFFFB8D2).a(.65f), c(0xFF9FF0DD).a(.60f)),
            listOf(c(0xFF4F7BFF), c(0xFF7C5CFF), c(0xFFE45BD0)), c(0xFFF7F9FF)),
        Palette("liquid-night", "Liquid night", "Liquid", true, c(0xFF060913), Color.White.a(.08f), Color.White.a(.12f), c(0xFFF2F5FF),
            c(0xFFE6ECFF).a(.66f), Color.White.a(.18f), c(0xFF7CC4FF), c(0xFF041020),
            listOf(c(0xFF2563EB).a(.60f), c(0xFF7C3AED).a(.55f), c(0xFFDB2777).a(.38f), c(0xFF0D9488).a(.40f)),
            listOf(c(0xFF60A5FA), c(0xFF818CF8), c(0xFFC084FC)), c(0xFF111827)),
        glass("glass", "Glass", 0xFF0C0A1F, 0xFF1B1640, 0xFFA78BFA,
            listOf(Color(139, 92, 246).a(.75f), Color(59, 130, 246).a(.62f), Color(236, 72, 153).a(.55f), Color(20, 184, 166).a(.45f)),
            listOf(0xFF8B5CF6, 0xFF6366F1, 0xFF3B82F6)),
        glass("glass-aurora", "Aurora", 0xFF1A0B16, 0xFF2A1222, 0xFFFB7185,
            listOf(Color(244, 63, 94).a(.70f), Color(251, 146, 60).a(.60f), Color(168, 85, 247).a(.55f), Color(250, 204, 21).a(.35f)),
            listOf(0xFFF43F5E, 0xFFF97316, 0xFFA855F7)),
        glass("glass-ocean", "Ocean", 0xFF04131C, 0xFF0B2230, 0xFF22D3EE,
            listOf(Color(6, 182, 212).a(.65f), Color(59, 130, 246).a(.60f), Color(16, 185, 129).a(.45f), Color(99, 102, 241).a(.40f)),
            listOf(0xFF06B6D4, 0xFF0EA5E9, 0xFF3B82F6)),
        glass("glass-forest", "Forest", 0xFF06140D, 0xFF0E2418, 0xFF4ADE80,
            listOf(Color(34, 197, 94).a(.60f), Color(20, 184, 166).a(.55f), Color(132, 204, 22).a(.40f), Color(6, 95, 70).a(.60f)),
            listOf(0xFF22C55E, 0xFF10B981, 0xFF14B8A6)),
        glass("glass-sunset", "Sunset", 0xFF1C0D08, 0xFF2B160D, 0xFFFB923C,
            listOf(Color(249, 115, 22).a(.70f), Color(239, 68, 68).a(.55f), Color(236, 72, 153).a(.50f), Color(234, 179, 8).a(.45f)),
            listOf(0xFFF97316, 0xFFEF4444, 0xFFEC4899)),
        glass("glass-night", "Night", 0xFF05060F, 0xFF10122A, 0xFF818CF8,
            listOf(Color(49, 46, 129).a(.80f), Color(30, 58, 138).a(.70f), Color(88, 28, 135).a(.55f), Color(15, 23, 42).a(.80f)),
            listOf(0xFF6366F1, 0xFF4F46E5, 0xFF7C3AED)),
        glass("glass-neon", "Neon", 0xFF020204, 0xFF111111, 0xFFF0ABFC,
            listOf(Color(217, 70, 239).a(.70f), Color(6, 182, 212).a(.65f), Color(236, 72, 153).a(.55f), Color(132, 204, 22).a(.35f)),
            listOf(0xFFD946EF, 0xFFA855F7, 0xFF06B6D4)),
        glass("glass-gold", "Gold", 0xFF0B0905, 0xFF1A160C, 0xFFE9C46A,
            listOf(Color(202, 138, 4).a(.45f), Color(120, 53, 15).a(.55f), Color(234, 179, 8).a(.30f), Color(68, 64, 60).a(.60f)),
            listOf(0xFFEAB308, 0xFFCA8A04, 0xFFA16207)),
        // Armor: deep green, brushed steel, and gold on the edges.
        Palette("glass-regent", "Iron Regent", "Metal", true, c(0xFF07100C), c(0xFFC8D4CE).a(.08f), c(0xFFC8D4CE).a(.12f), c(0xFFEEF3EF),
            c(0xFFC3CFC8).a(.72f), c(0xFFD4AF5A).a(.26f), c(0xFFD9B75F), c(0xFF17120A),
            listOf(c(0xFF14693F).a(.75f), c(0xFFB08A35).a(.26f), c(0xFF66737A).a(.42f), c(0xFF0B4A2C).a(.80f)),
            listOf(c(0xFF1F7A4A), c(0xFF2C6B45), c(0xFF94742B)), c(0xFF111B17), rim = c(0xFFE3C67C)),
        Palette("glass-light", "Light glass", "Light", false, c(0xFFEEF2FF), Color.White.a(.55f), Color.White.a(.70f), c(0xFF1C1733),
            c(0xFF1C1733).a(.62f), c(0xFF1C1733).a(.12f), c(0xFF6D28D9), Color.White,
            listOf(Color(165, 180, 252).a(.70f), Color(249, 168, 212).a(.55f), Color(196, 181, 253).a(.55f), Color(147, 197, 253).a(.45f)),
            listOf(c(0xFF8B5CF6), c(0xFF6366F1), c(0xFF3B82F6)), Color.White),
        Palette("glass-sakura", "Sakura", "Light", false, c(0xFFFFF1F5), Color.White.a(.55f), Color.White.a(.70f), c(0xFF1C1733),
            c(0xFF1C1733).a(.62f), c(0xFF1C1733).a(.12f), c(0xFFBE185D), Color.White,
            listOf(Color(251, 207, 232).a(.85f), Color(221, 214, 254).a(.70f), Color(253, 164, 175).a(.45f), Color(254, 215, 170).a(.40f)),
            listOf(c(0xFFEC4899), c(0xFFDB2777), c(0xFFA855F7)), c(0xFFFFFAFC)),
        Palette("oled", "OLED black", "Minimal", true, c(0xFF000000), c(0xFF0A0A0A), c(0xFF141414), c(0xFFF5F5F5), c(0xFF9A9A9A),
            c(0xFF1F1F1F), c(0xFF1ED760), c(0xFF00140A),
            listOf(c(0xFF1ED760).a(.22f), c(0xFF0A0A0A), c(0xFF1ED760).a(.10f), c(0xFF141414)),
            listOf(c(0xFF1ED760), c(0xFF19C25A), c(0xFF12A04A)), c(0xFF111111)),
        Palette("jarvis", "Jarvis", "Classic", true, c(0xFF000000), c(0xFF10242A), c(0xFF17323A), c(0xFFE8F6F8), c(0xFF8B9AA3),
            c(0xFF24303A), c(0xFF29E0E8), c(0xFF00191B),
            listOf(c(0xFF29E0E8).a(.30f), c(0xFF10242A).a(.9f), c(0xFF29E0E8).a(.16f), c(0xFF17323A).a(.8f)),
            listOf(c(0xFF29E0E8), c(0xFF22B8C8), c(0xFF1A8FA8)), c(0xFF10242A)),
        Palette("sky", "Sky", "Classic", true, c(0xFF070D18), c(0xFF0E1A2E), c(0xFF152540), c(0xFFE8F0FF), c(0xFF7C8DB0),
            c(0xFF1E3358), c(0xFF5AA9FF), c(0xFF04101F),
            listOf(c(0xFF5AA9FF).a(.30f), c(0xFF152540).a(.9f), c(0xFF8AB4F8).a(.18f), c(0xFF0E1A2E)),
            listOf(c(0xFF5AA9FF), c(0xFF4A8FE0), c(0xFF8AB4F8)), c(0xFF0E1A2E)),
        Palette("origin", "Origin", "Classic", true, c(0xFF1B1B24), c(0xFF23232F), c(0xFF2B2B39), c(0xFFE9E9F2), c(0xFF9B9BB0),
            c(0xFF36364A), c(0xFFFF6D5A), c(0xFF1E0804),
            listOf(c(0xFFFF6D5A).a(.28f), c(0xFF2B2B39), c(0xFFFF8A3D).a(.18f), c(0xFF23232F)),
            listOf(c(0xFFFF6D5A), c(0xFFFF8A3D), c(0xFFFF5D6C)), c(0xFF23232F)),
        Palette("white", "Light", "Classic", false, c(0xFFF4F6F9), c(0xFFFFFFFF), c(0xFFEEF2F7), c(0xFF15202B), c(0xFF5C6B7F),
            c(0xFFD3DBE6), c(0xFF0B6FB8), Color.White,
            listOf(c(0xFF0B6FB8).a(.14f), c(0xFFEEF2F7), c(0xFF0B6FB8).a(.08f), c(0xFFFFFFFF)),
            listOf(c(0xFF0B6FB8), c(0xFF1680CF), c(0xFF3B9BE0)), Color.White),
    )

    fun byId(id: String): Palette = all.firstOrNull { it.id == id } ?: all.first()
}

enum class Style(val id: String, val title: String, val about: String) {
    LIQUID("liquid", "Liquid Glass", "Clear glass, light on the edges and shapes that float with the music."),
    GLASS("glass", "Glass", "The look of the previous versions: blurred glass with a floating bar."),
    CLASSIC("classic", "Classic", "Plain panels and the bar fixed at the bottom of the screen.");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: LIQUID }
}

/** Everything the screens draw with, from the style and the palette. */
@Immutable
data class Look(
    val p: Palette,
    val style: Style,
    val surface: Color,
    val surfaceStrong: Color,
    val chip: Color,
    val stroke: Brush,
    val strokeColor: Color,
    val sheen: Brush?,
    val radius: Dp,
    val accentBrush: Brush,
    val t1: Color,
    val t2: Color,
    val reactive: Boolean,
    val animations: Boolean,
    val lite: Boolean,
) {
    val ink get() = p.ink
    val muted get() = p.muted
    val accent get() = p.accent
    val dark get() = p.dark
    val shapeLg: Shape get() = RoundedCornerShape(radius)
    val shapeMd: Shape get() = RoundedCornerShape(radius - 6.dp)
    val shapeSm: Shape get() = RoundedCornerShape(12.dp)
    val glassy: Boolean get() = style != Style.CLASSIC
    /** The primary button: gradient in the glass styles, the accent color in the classic one. */
    val onAccent: Color get() = if (glassy) Color.White else p.accentInk
}

fun buildTd(p: Palette, style: Style, reactive: Boolean, animations: Boolean, lite: Boolean): Look {
    val dark = p.dark
    val white = Color.White
    return when (style) {
        Style.LIQUID -> Look(
            p, style,
            surface = if (dark) white.a(.085f) else white.a(.52f),
            surfaceStrong = if (dark) p.menu.a(.94f) else white.a(.92f),
            chip = if (dark) white.a(.10f) else white.a(.60f),
            stroke = Brush.linearGradient(
                if (dark) listOf(p.rim.a(.42f), p.rim.a(.06f), p.rim.a(.18f)) else listOf(white.a(.95f), white.a(.35f), white.a(.80f))
            ),
            strokeColor = if (dark) p.rim.a(.16f) else white.a(.8f),
            sheen = Brush.verticalGradient(if (dark) listOf(white.a(.10f), white.a(0f)) else listOf(white.a(.55f), white.a(0f))),
            radius = 26.dp,
            accentBrush = Brush.linearGradient(p.grad),
            t1 = p.accent.a(.10f), t2 = p.accent.a(.18f), reactive = reactive, animations = animations, lite = lite,
        )
        Style.GLASS -> Look(
            p, style,
            surface = if (dark) white.a(.075f) else white.a(.55f),
            surfaceStrong = if (dark) p.menu else white,
            chip = if (dark) white.a(.08f) else Color(0x0F1C1733),
            stroke = Brush.linearGradient(listOf(p.border, p.border)),
            strokeColor = p.border,
            sheen = null,
            radius = 22.dp,
            accentBrush = Brush.linearGradient(p.grad),
            t1 = p.accent.a(.10f), t2 = p.accent.a(.18f), reactive = reactive, animations = animations, lite = lite,
        )
        Style.CLASSIC -> {
            val panel = if (p.panel.alpha < 1f) (if (dark) p.menu else white) else p.panel
            val border = if (p.border.alpha < 1f) (if (dark) Color(0xFF2A2A38) else Color(0xFFD3DBE6)) else p.border
            Look(
                p, style,
                surface = panel,
                surfaceStrong = panel,
                chip = if (p.panel2.alpha < 1f) panel else p.panel2,
                stroke = Brush.linearGradient(listOf(border, border)),
                strokeColor = border,
                sheen = null,
                radius = 18.dp,
                accentBrush = Brush.linearGradient(listOf(p.accent, p.accent)),
                t1 = p.accent.a(.08f), t2 = p.accent.a(.16f), reactive = reactive, animations = animations, lite = lite,
            )
        }
    }
}

val LocalTd = staticCompositionLocalOf { buildTd(Palettes.all.first(), Style.LIQUID, true, true, false) }

object Type {
    val wordmark = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = .32.em)
    val h1 = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-.02).em, lineHeight = 36.sp)
    val h2 = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-.01).em)
    val kicker = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = .14.em)
    val t1 = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
    val t2 = TextStyle(fontSize = 12.5.sp)
    val body = TextStyle(fontSize = 14.sp)
    val button = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
}

/** Whether the phone's battery saver is on, followed live. */
@Composable
private fun rememberPhoneSaver(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pm = remember(ctx) { ctx.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager }
    var on by remember { androidx.compose.runtime.mutableStateOf(pm?.isPowerSaveMode == true) }
    androidx.compose.runtime.DisposableEffect(ctx) {
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) { on = pm?.isPowerSaveMode == true }
        }
        try { androidx.core.content.ContextCompat.registerReceiver(ctx, r, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED) } catch (e: Exception) { }
        onDispose { try { ctx.unregisterReceiver(r) } catch (e: Exception) { } }
    }
    return on
}

@Composable
fun TdTheme(content: @Composable () -> Unit) {
    val prefs = Td.prefs
    val styleId by prefs.style.state.collectAsStateWithLifecycle()
    val paletteId by prefs.palette.state.collectAsStateWithLifecycle()
    val reactive by prefs.reactive.state.collectAsStateWithLifecycle()
    val anim by prefs.animations.state.collectAsStateWithLifecycle()
    val liteChosen by prefs.batterySaver.state.collectAsStateWithLifecycle()
    // The phone's own battery saver on: the light look too (no moving backgrounds, no blur), until it is turned off.
    val lite = liteChosen || rememberPhoneSaver()
    val sysDark = isSystemInDarkTheme()
    val pal = when (paletteId) {
        "auto" -> Palettes.byId(if (sysDark) "liquid-night" else "liquid")
        else -> Palettes.byId(paletteId)
    }
    val td = remember(pal, styleId, reactive, anim, lite) { buildTd(pal, Style.of(styleId), reactive && !lite, anim && !lite, lite) }
    val scheme = if (pal.dark) darkColorScheme(primary = pal.accent, onPrimary = td.onAccent, background = pal.bg, surface = td.surfaceStrong,
        onSurface = pal.ink, onBackground = pal.ink, surfaceVariant = td.chip, onSurfaceVariant = pal.muted, outline = td.strokeColor, error = pal.err)
    else lightColorScheme(primary = pal.accent, onPrimary = td.onAccent, background = pal.bg, surface = td.surfaceStrong,
        onSurface = pal.ink, onBackground = pal.ink, surfaceVariant = td.chip, onSurfaceVariant = pal.muted, outline = td.strokeColor, error = pal.err)
    // Text size (Settings → Look): everything on screen grows or shrinks together, so nothing overlaps.
    val zoom by prefs.textSize.state.collectAsStateWithLifecycle()
    val base = androidx.compose.ui.platform.LocalDensity.current
    val density = remember(base, zoom) { androidx.compose.ui.unit.Density(base.density * zoom.coerceIn(0.8f, 1.4f), base.fontScale) }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalTd provides td, androidx.compose.ui.platform.LocalDensity provides density, content = content)
    }
}
