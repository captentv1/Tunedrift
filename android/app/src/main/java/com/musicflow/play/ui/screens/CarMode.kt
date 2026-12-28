package com.musicflow.play.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

/**
 * Car mode: big buttons for the road. The cover, the title in large letters, and three huge buttons
 * (previous, play, next). Swipe left or right anywhere for the next or previous song. The screen stays on.
 */
@Composable
fun CarMode(m: AppModel) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val song = lib.byUri[ps.uri]
    // A radio or a song from the internet is not in the library: its name comes from the player.
    val item = if (song == null) Td.player.currentItem()?.takeIf { it.mediaId == ps.uri } else null
    val title = song?.title ?: item?.mediaMetadata?.title?.toString()
    val artist = song?.artist ?: item?.mediaMetadata?.artist?.toString()
    // A radio: previous and next go to the radio before and after, as in the player.
    fun step(d: Int) {
        if (com.musicflow.play.player.Items.isRadio(item)) com.musicflow.play.online.Radios.step(ps.uri, d)?.let { playRadio(m, it) }
        else if (d > 0) Td.player.next() else Td.player.previous()
    }
    KeepScreenOn(true)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(look.accent.copy(alpha = .35f), Color(0xFF07070C), Color(0xFF07070C))))
        .pointerInput(ps.uri) {
            var dx = 0f
            detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                if (dx < -120) step(1) else if (dx > 120) step(-1)
            }) { ch, d -> ch.consume(); dx += d }
        }) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp)) {
            val wide = maxWidth > maxHeight
            val mw = maxWidth; val mh = maxHeight
            Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("CAR MODE", Type.kicker.copy(fontSize = 14.sp), Color.White.copy(alpha = .7f), Modifier.weight(1f))
                    Box(Modifier.size(64.dp).clip(CircleShape).background(Color.White.copy(alpha = .12f)).press({ m.carMode = false }), contentAlignment = Alignment.Center) {
                        Ico(Ic.close, Color.White, 30.dp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (wide) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Art(song, minOf(mh * .55f, 260.dp), shape = RoundedCornerShape(24.dp), stream = ps.uri)
                    Column(Modifier.weight(1f)) { Titles(title, artist) }
                } else Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Art(song, minOf(mw * .7f, 320.dp), shape = RoundedCornerShape(28.dp), stream = ps.uri)
                    Spacer(Modifier.height(24.dp))
                    Titles(title, artist, center = true)
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Big(Ic.prev, 96.dp, false) { step(-1) }
                    Big(if (ps.playing) Ic.pause else Ic.play, 132.dp, true) { Td.player.toggle() }
                    Big(Ic.next, 96.dp, false) { step(1) }
                }
            }
        }
    }
}

@Composable
private fun Titles(title: String?, artist: String?, center: Boolean = false) {
    val align = if (center) TextAlign.Center else TextAlign.Start
    Txt(title ?: "Nothing playing", Type.h1.copy(fontSize = 34.sp, textAlign = align), Color.White, Modifier.fillMaxWidth(), maxLines = 2)
    Spacer(Modifier.height(8.dp))
    Txt(artist.orEmpty(), Type.h2.copy(fontSize = 22.sp, textAlign = align), Color.White.copy(alpha = .7f), Modifier.fillMaxWidth())
}

@Composable
private fun Big(icon: androidx.compose.ui.graphics.vector.ImageVector, size: Dp, main: Boolean, onClick: () -> Unit) {
    val look = LocalTd.current
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (main) look.accentBrush else Brush.verticalGradient(listOf(Color.White.copy(alpha = .16f), Color.White.copy(alpha = .06f))))
            .border(1.dp, Color.White.copy(alpha = .25f), CircleShape)
            .press(onClick, scaleTo = .9f),
        contentAlignment = Alignment.Center,
    ) { Ico(icon, Color.White, size * .42f) }
}
