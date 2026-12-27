package com.musicflow.play.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.data.Song
import com.musicflow.play.media.Artwork
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The cover of a song (or a note when it has none), loaded in the background and kept in memory. */
@Composable
fun rememberCover(song: Song?, px: Int): ImageBitmap? {
    val ctx = LocalContext.current
    if (song == null) return null
    val cached = Artwork.cached(song.uri, px)
    var bmp by remember(song.uri, px) { mutableStateOf(cached?.asImageBitmap()) }
    if (bmp == null && !Artwork.isMissing(song.uri, px)) {
        LaunchedEffect(song.uri, px) { bmp = Artwork.load(ctx, song.uri, song.path, px)?.asImageBitmap() }
    }
    return bmp
}

@Composable
fun rememberUrlCover(url: String, px: Int): ImageBitmap? {
    var bmp by remember(url, px) { mutableStateOf(Artwork.cached(url, px)?.asImageBitmap()) }
    LaunchedEffect(url, px) { if (bmp == null) bmp = Artwork.loadUrl(url, px)?.asImageBitmap() }
    return bmp
}

/**
 * The cover of the song playing when it is not in the library (played from the internet, opened from another app):
 * its picture address, the picture in the file, or the one found online by its title and artist.
 */
@Composable
fun rememberStreamCover(uri: String, px: Int): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(uri, px) { mutableStateOf(com.musicflow.play.online.Remote.parse(uri)?.cover?.takeIf { it.isNotEmpty() }?.let { Artwork.cached(it, px)?.asImageBitmap() }) }
    LaunchedEffect(uri, px) {
        if (uri.isEmpty()) return@LaunchedEffect
        fun md() = com.musicflow.play.Td.player.currentItem()?.takeIf { it.mediaId == uri }?.mediaMetadata
        var tries = 0
        while (md()?.title.isNullOrBlank() && tries++ < 10) kotlinx.coroutines.delay(250)
        bmp = Artwork.forMetadata(ctx, md() ?: androidx.media3.common.MediaMetadata.EMPTY, uri, px)?.asImageBitmap()
    }
    return bmp
}

/** The cover found online by title and artist, for a song that is not on the phone and came without one. */
@Composable
fun rememberWebCover(title: String, artist: String, album: String, px: Int): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(title, artist, px) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(title, artist, px) { bmp = Artwork.forStream(ctx, "", title, artist, album, px)?.asImageBitmap() }
    return bmp
}

/** The cover of the song playing, whatever it is (a song of the phone, a stream). */
@Composable
fun rememberPlayingCover(song: Song?, uri: String, px: Int): ImageBitmap? =
    if (song != null) rememberCover(song, px) else rememberStreamCover(uri, px)

/** [stream]: the address of the song playing when it is not in the library (its cover is found from the player). */
@Composable
fun Art(song: Song?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(11.dp), icon: androidx.compose.ui.graphics.vector.ImageVector = Ic.note, url: String = "", stream: String = "") {
    val look = LocalTd.current
    val px = with(LocalDensity.current) { size.toPx().toInt().coerceIn(96, 720) }.let { if (it > 300) 640 else if (it > 140) 300 else 140 }
    // A song of an imported playlist that is not on the phone: its cover online (its own, else found by title).
    val remote = song != null && com.musicflow.play.online.Remote.isRemote(song.uri)
    val web = url.ifEmpty { com.musicflow.play.online.Remote.parse(song?.uri)?.cover.orEmpty() }
    val img = when {
        song == null && stream.isNotEmpty() -> rememberStreamCover(stream, px)
        web.isNotEmpty() -> rememberUrlCover(web, px) ?: if (url.isNotEmpty() && !remote) rememberCover(song, px) else null
        remote -> rememberWebCover(song!!.title, song.artist, song.album, px)
        else -> rememberCover(song, px)
    }
    Box(modifier.size(size).clip(shape).background(if (look.dark) Color.White.copy(alpha = .08f) else Color.Black.copy(alpha = .06f)), contentAlignment = Alignment.Center) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Ico(icon, look.muted.copy(alpha = .7f), size * .4f)
    }
}

/** Little moving bars next to the song playing. */
@Composable
fun EqBars(playing: Boolean, color: Color) {
    if (!playing) {
        // Paused: still bars, and no animation running for nothing.
        Box(Modifier.size(14.dp, 12.dp).drawBehind { eqDraw(color, .6f, 1f, .4f) })
        return
    }
    val t = rememberInfiniteTransition(label = "eq")
    val a = t.animateFloat(.3f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "a")
    val b = t.animateFloat(1f, .4f, infiniteRepeatable(tween(380), RepeatMode.Reverse), label = "b")
    val c = t.animateFloat(.5f, .9f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "c")
    // Read while drawing only: the row of the song is not rebuilt at every frame.
    Box(Modifier.size(14.dp, 12.dp).drawBehind { eqDraw(color, a.value, b.value, c.value) })
}

/**
 * A ring that turns around a round button while the song loads; the button still works. Nothing shows when the sound
 * starts within a quarter of a second.
 */
@Composable
fun Modifier.loadingRing(loading: Boolean, color: Color, gap: Dp = 4.dp, stroke: Dp = 2.5.dp): Modifier {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(loading) { if (loading) kotlinx.coroutines.delay(250); show = loading }
    if (!show) return this
    val turn = rememberInfiniteTransition(label = "loading").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "turn")
    return drawBehind {
        val g = gap.toPx()
        val at = Offset(-g, -g)
        val box = Size(size.width + 2 * g, size.height + 2 * g)
        drawArc(color.copy(alpha = .2f), 0f, 360f, false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke.toPx()))
        drawArc(color, turn.value, 90f, false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/** What goes before the title of the song playing: a small ring while it loads, then the moving bars. */
@Composable
fun NowBars(playing: Boolean, loading: Boolean, color: Color) {
    if (playing && loading) Box(Modifier.size(14.dp, 12.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(11.dp).loadingRing(true, color, 0.dp, 2.dp)) }
    else EqBars(playing, color)
}

/** The title of a song found online: it answers to the tap at once (loading, then playing), as in the library. */
@Composable
fun NowTitle(uri: String, title: String, modifier: Modifier = Modifier) {
    val look = LocalTd.current
    // Only the row concerned is redrawn when the player changes.
    val now by remember(uri) { com.musicflow.play.Td.player.state.map { if (it.uri != uri) 0 else if (!it.playing) 1 else if (it.buffering) 2 else 3 }.distinctUntilChanged() }.collectAsStateWithLifecycle(0)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (now > 0) { NowBars(now > 1, now == 2, look.accent); Spacer(Modifier.width(6.dp)) }
        Txt(title, Type.t1, if (now > 0) look.accent else look.ink)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.eqDraw(color: Color, a: Float, b: Float, c: Float) {
    val w = 3.dp.toPx()
    for ((i, h) in floatArrayOf(a, b, c).withIndex()) drawRoundRect(color, Offset(i * 5.dp.toPx(), size.height * (1 - h)), Size(w, size.height * h), CornerRadius(1f))
}

@Composable
fun SongRow(
    song: Song,
    current: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    showArt: Boolean = true,
    sub: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val look = LocalTd.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 62.dp).clip(RoundedCornerShape(16.dp))
            .then(if (current) Modifier.background(look.t1) else Modifier)
            .press(onClick, onLong = onMenu, scaleTo = .985f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (number != null) Txt(if (number > 0) "$number" else "", Type.t2, look.muted, Modifier.width(22.dp))
        if (showArt) Art(song, 48.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) {
                    val loading by remember { com.musicflow.play.Td.player.state.map { it.buffering }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
                    NowBars(playing, loading, look.accent); Spacer(Modifier.width(6.dp)) }
                Txt(song.title, Type.t1, if (current) look.accent else look.ink)
            }
            Spacer(Modifier.height(3.dp))
            Txt(sub ?: listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
        }
        if (song.favorite) Ico(Ic.heartFilled, look.p.fav, 15.dp)
        if (trailing != null) trailing() else Txt(fmtTime(song.durationMs), Type.t2, look.muted)
        Box(Modifier.size(36.dp).clip(CircleShape).press(onMenu), contentAlignment = Alignment.Center) { Ico(Ic.more, look.muted, 18.dp) }
    }
}

/** Square (or round) card with a play button, for albums, artists, playlists. */
@Composable
fun Card(
    title: String,
    sub: String,
    song: Song?,
    onClick: () -> Unit,
    onPlay: (() -> Unit)?,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Ic.album,
    width: Dp = 158.dp,
    mosaic: List<Song> = emptyList(),
    /** A cover found online, when there is no song on the phone. */
    url: String = "",
    /** A long press (a playlist's menu, for example). */
    onLong: (() -> Unit)? = null,
) {
    val look = LocalTd.current
    val shape = if (round) CircleShape else RoundedCornerShape(look.radius - 8.dp)
    Column(modifier.width(width).press(onClick, onLong, scaleTo = .97f)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).shadow(if (look.dark) 14.dp else 10.dp, shape, ambientColor = Color.Black.copy(alpha = .3f), spotColor = Color.Black.copy(alpha = .3f))) {
            // The playlist's own cover; until it can be loaded (no connection), the covers of its songs.
            val own = if (url.isNotEmpty()) rememberUrlCover(url, 640) else null
            if (mosaic.size >= 4 && own == null) {
                Column(Modifier.fillMaxSize().clip(shape)) {
                    for (r in 0 until 2) Row(Modifier.weight(1f)) {
                        for (c in 0 until 2) Art(mosaic[r * 2 + c], width / 2, Modifier.weight(1f), RoundedCornerShape(0.dp))
                    }
                }
            } else Art(song, width, Modifier.fillMaxSize(), shape, icon, url = url)
            if (look.style == com.musicflow.play.ui.theme.Style.LIQUID) Box(Modifier.fillMaxSize().clip(shape).border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .55f), Color.Transparent, Color.White.copy(alpha = .25f))), shape))
            if (onPlay != null) Box(
                Modifier.align(if (round) Alignment.BottomCenter else Alignment.BottomEnd).padding(8.dp).size(40.dp)
                    .shadow(10.dp, CircleShape).clip(CircleShape).background(look.accentBrush).press(onPlay),
                contentAlignment = Alignment.Center,
            ) { Ico(Ic.play, look.onAccent, 20.dp) }
        }
        Spacer(Modifier.height(10.dp))
        Txt(title, Type.t1.copy(fontWeight = FontWeight.Bold))
        Txt(sub, Type.t2, look.muted, Modifier.padding(top = 2.dp))
    }
}

/** Home screen tile: icon or cover, title and line; [big] tiles use the theme's gradient. */
@Composable
fun Tile(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, big: Boolean = false, song: Song? = null) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(look.radius - 6.dp)
    Row(
        modifier.heightIn(min = 68.dp).then(if (big) Modifier.clip(shape).background(look.accentBrush).border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .5f), Color.Transparent)), shape) else Modifier.glass(look, shape))
            .press(onClick, scaleTo = .97f).padding(if (big) 14.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (song != null && !big) Art(song, 48.dp, shape = RoundedCornerShape(12.dp))
        else Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(if (big) Color.White.copy(alpha = .22f) else look.t2), contentAlignment = Alignment.Center) {
            Ico(icon, if (big) Color.White else look.accent, 22.dp)
        }
        Column(Modifier.weight(1f)) {
            Txt(title, Type.t1.copy(fontWeight = FontWeight.Bold), if (big) Color.White else look.ink)
            Txt(sub, Type.t2, if (big) Color.White.copy(alpha = .82f) else look.muted, Modifier.padding(top = 2.dp))
        }
    }
}
