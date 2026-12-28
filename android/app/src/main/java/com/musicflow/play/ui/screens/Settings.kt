package com.musicflow.play.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Beta
import com.musicflow.play.BuildConfig
import com.musicflow.play.PlaybackService
import com.musicflow.play.Td
import com.musicflow.play.Updates
import com.musicflow.play.media.Scanner
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Kicker
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.SettingRow
import com.musicflow.play.ui.Slide
import com.musicflow.play.ui.ToggleRow
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.glass
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Palettes
import com.musicflow.play.ui.theme.Style
import com.musicflow.play.ui.theme.Type
import com.musicflow.play.ui.theme.buildTd
import kotlinx.coroutines.launch
import java.io.File

private data class Sec(val id: String, val name: String, val icon: ImageVector)

private fun sections() = buildList {
    add(Sec("look", "Look", Ic.palette))
    add(Sec("playback", "Playback", Ic.play))
    add(Sec("sound", "Sound", Ic.eq))
    add(Sec("library", "Library", Ic.library))
    add(Sec("lyrics", "Lyrics", Ic.lyrics))
    if (!Td.isPlay) add(Sec("downloads", "Downloads", Ic.download))
    add(Sec("dj", "DJ mode", Ic.dj))
    add(Sec("storage", "Storage", Ic.storage))
    add(Sec("help", "Help", Ic.info))
    add(Sec("about", "About", Ic.info))
}

/** Settings: a bar of sections (on the side on large screens), and the settings of the chosen one. */
@Composable
fun SettingsScreen(m: AppModel, start: String) {
    val look = LocalTd.current
    var sec by remember { mutableStateOf(start) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth > 700.dp
        if (side) {
            Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp)) {
                Column(Modifier.width(210.dp).padding(top = 8.dp)) {
                    Head("Tunedrift", "Settings")
                    Column(Modifier.glass(look, look.shapeLg).padding(8.dp)) {
                        for (s in sections()) NavRow(s, sec == s.id) { sec = s.id }
                    }
                }
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(contentPadding(extraTop = 12.dp)), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionBody(m, sec)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Head("Tunedrift", "Settings", modifier = Modifier.padding(horizontal = 18.dp))
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp)) {
                    items(sections()) { s -> Chip(s.name, sec == s.id, { sec = s.id }, icon = s.icon) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(contentPadding(extraTop = 14.dp)), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionBody(m, sec)
                }
            }
        }
    }
}

@Composable
private fun NavRow(s: Sec, on: Boolean, onClick: () -> Unit) {
    val look = LocalTd.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).then(if (on) Modifier.background(look.t2) else Modifier).press(onClick, scaleTo = .97f).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) { Ico(s.icon, if (on) look.accent else look.muted, 19.dp); Txt(s.name, Type.button, if (on) look.ink else look.muted) }
}

@Composable
private fun ColumnScope.SectionBody(m: AppModel, sec: String) {
    when (sec) {
        "look" -> LookSection()
        "playback" -> PlaybackSection()
        "sound" -> SoundSection(m)
        "library" -> LibrarySection(m)
        "lyrics" -> LyricsSection(m)
        "downloads" -> DownloadsSection(m)
        "dj" -> DjSection(m)
        "storage" -> StorageSection(m)
        "help" -> HelpSection(m)
        else -> AboutSection(m)
    }
}

// ---------------- Look ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookSection() {
    val look = LocalTd.current
    val p = Td.prefs
    val style by p.style.state.collectAsStateWithLifecycle()
    val pal by p.palette.state.collectAsStateWithLifecycle()
    val reactive by p.reactive.state.collectAsStateWithLifecycle()
    val anim by p.animations.state.collectAsStateWithLifecycle()
    val saver by p.batterySaver.state.collectAsStateWithLifecycle()
    val coverBg by p.coverBackground.state.collectAsStateWithLifecycle()
    Panel(title = "Style") {
        Txt("How panels and bars look. The colors below go with every style.", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (s in Style.entries) StylePreview(s, style == s.id, Modifier.weight(1f)) { p.style.value = s.id }
        }
        Spacer(Modifier.height(8.dp))
        Txt(Style.of(style).about, Type.t2, look.muted, maxLines = 2)
    }
    Panel(title = "Colors") {
        val groups = Palettes.all.groupBy { it.group }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 3) {
            ThemeTile("auto", "Automatic", "System", listOf(Color(0xFF0C0A1F), Color(0xFF8B5CF6), Color(0xFFEAF0FA)), pal == "auto", Modifier.weight(1f)) { p.palette.value = "auto" }
            for ((_, list) in groups) for (t in list) {
                ThemeTile(t.id, t.name, t.group, listOf(t.bg, t.blobs[0].copy(alpha = 1f), t.blobs[1].copy(alpha = 1f)), pal == t.id, Modifier.weight(1f)) { p.palette.value = t.id }
            }
        }
    }
    Panel(title = "Text size") {
        val zoom by p.textSize.state.collectAsStateWithLifecycle()
        Txt("Text and buttons get bigger or smaller together, on every screen.", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, name) in listOf(0.9f to "Small", 1f to "Normal", 1.12f to "Large", 1.25f to "Very large")) Chip(name, kotlin.math.abs(zoom - v) < 0.01f, { p.textSize.value = v })
        }
    }
    Panel(title = "Motion") {
        ToggleRow("Follow the music", "Backgrounds, shapes and the player swell with the beat.", reactive, Ic.wave) { p.reactive.value = it }
        ToggleRow("Animations", "Moving backgrounds and transitions.", anim, Ic.bolt) { p.animations.value = it }
        ToggleRow("Cover colors on the player", "The player takes the colors of the cover.", coverBg, Ic.album) { p.coverBackground.value = it }
        ToggleRow("Battery saver", "No blur and nothing moving: the phone stays cool.", saver, Ic.moon) { p.batterySaver.value = it }
    }
}

@Composable
private fun StylePreview(s: Style, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cur = LocalTd.current
    val look = remember(cur.p, s) { buildTd(cur.p, s, false, false, false) }
    Column(modifier.press(onClick, scaleTo = .96f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(.62f).clip(RoundedCornerShape(18.dp))
                .border(if (on) 3.dp else 1.dp, if (on) Brush.linearGradient(listOf(cur.accent, cur.accent)) else cur.stroke, RoundedCornerShape(18.dp))
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(look.p.bg)
                if (s != Style.CLASSIC) {
                    drawCircle(Brush.radialGradient(listOf(look.p.blobs[0], Color.Transparent), Offset(size.width * .2f, size.height * .2f), size.width * .9f), size.width * .9f, Offset(size.width * .2f, size.height * .2f))
                    drawCircle(Brush.radialGradient(listOf(look.p.blobs[2], Color.Transparent), Offset(size.width * .9f, size.height * .7f), size.width * .8f), size.width * .8f, Offset(size.width * .9f, size.height * .7f))
                }
                if (s == Style.LIQUID) {
                    drawCircle(Color.White.copy(alpha = if (look.dark) .08f else .35f), size.width * .22f, Offset(size.width * .78f, size.height * .22f))
                    drawCircle(Color.White.copy(alpha = if (look.dark) .3f else .9f), size.width * .22f, Offset(size.width * .78f, size.height * .22f), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
                }
                val pad = size.width * .1f
                // Rows
                for (i in 0 until 3) {
                    drawRoundRect(look.surface, Offset(pad, size.height * (.36f + i * .1f)), Size(size.width - pad * 2, size.height * .075f), CornerRadius(8f))
                }
                // Bars
                val barH = size.height * .1f
                if (s == Style.CLASSIC) {
                    drawRect(look.surface, Offset(0f, size.height - barH * 2), Size(size.width, barH * 2))
                    drawRect(look.strokeColor, Offset(0f, size.height - barH * 2), Size(size.width, 2f))
                } else {
                    drawRoundRect(look.surface, Offset(pad * .6f, size.height - barH * 2.3f), Size(size.width - pad * 1.2f, barH), CornerRadius(barH / 2))
                    drawRoundRect(look.surface, Offset(pad * .6f, size.height - barH * 1.15f), Size(size.width - pad * 1.2f, barH * .9f), CornerRadius(barH / 2))
                    drawRoundRect(Color.White.copy(alpha = if (look.dark) .35f else .9f), Offset(pad * .6f, size.height - barH * 2.3f), Size(size.width - pad * 1.2f, barH), CornerRadius(barH / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
                }
                drawCircle(look.accentBrush, barH * .32f, Offset(size.width - pad * 1.8f, size.height - barH * (if (s == Style.CLASSIC) 1.5f else 1.8f)))
            }
        }
        Spacer(Modifier.height(8.dp))
        Txt(s.title, Type.button, if (on) cur.accent else cur.ink)
    }
}

@Composable
private fun ThemeTile(id: String, name: String, group: String, colors: List<Color>, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalTd.current
    val light = colors[0].red + colors[0].green + colors[0].blue > 2.1f
    Box(
        modifier.height(78.dp).clip(RoundedCornerShape(16.dp))
            .border(if (on) 3.dp else 1.dp, if (on) Brush.linearGradient(listOf(look.accent, look.accent)) else look.stroke, RoundedCornerShape(16.dp))
            .press(onClick, scaleTo = .96f)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(colors[0])
            drawCircle(Brush.radialGradient(listOf(colors[1], Color.Transparent), Offset(size.width * .15f, size.height * .15f), size.width * .7f), size.width * .7f, Offset(size.width * .15f, size.height * .15f))
            drawCircle(Brush.radialGradient(listOf(colors[2], Color.Transparent), Offset(size.width * .9f, size.height * .8f), size.width * .7f), size.width * .7f, Offset(size.width * .9f, size.height * .8f))
        }
        val fg = if (light) Color(0xFF1C1733) else Color.White
        Txt(group, Type.kicker.copy(fontSize = 9.sp), fg.copy(alpha = .8f), Modifier.align(Alignment.TopEnd).padding(7.dp))
        Txt(name + if (on) "  ✓" else "", Type.t2.copy(fontWeight = FontWeight.Bold), fg, Modifier.align(Alignment.BottomStart).padding(10.dp))
    }
}

// ---------------- Playback ----------------

@Composable
private fun PlaybackSection() {
    val look = LocalTd.current
    val p = Td.prefs
    val skip by p.skipSilence.state.collectAsStateWithLifecycle()
    val resume by p.resumeOnHeadset.state.collectAsStateWithLifecycle()
    val taps by p.coverTaps.state.collectAsStateWithLifecycle()
    val noisy by p.pauseOnDisconnect.state.collectAsStateWithLifecycle()
    val clicks by p.headsetClicks.state.collectAsStateWithLifecycle()
    val sleep by PlaybackService.sleepAt.collectAsStateWithLifecycle()
    Panel(title = "Speed and tone") { SpeedAndTone() }
    Panel(title = "Between songs") { BetweenSongs() }
    Panel(title = "Sleep timer") {
        Txt(if (sleep == 0L) "The music stops by itself after the time chosen (it fades out)." else "On.", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(10.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (min in listOf(10, 20, 30, 45, 60, 90)) Chip("$min min", false, { PlaybackService.sleepAt.value = System.currentTimeMillis() + min * 60_000L })
            Chip("End of the song", sleep == -1L, { PlaybackService.sleepAt.value = -1L })
            if (sleep != 0L) Chip("Off", false, { PlaybackService.sleepAt.value = 0L }, icon = Ic.close)
        }
        Spacer(Modifier.height(6.dp))
        SleepChip()
    }
    Panel(title = "Behavior") {
        ToggleRow("Pause when headphones are unplugged", "Also when a Bluetooth headset disconnects.", noisy, Ic.headphones) { p.pauseOnDisconnect.value = it }
        ToggleRow("Play when headphones are connected", "Wired, USB or Bluetooth: the music starts again where it was.", resume, Ic.headphones) { p.resumeOnHeadset.value = it }
        ToggleRow("Headphone button", "1 press: play or pause · 2 presses: next song · 3 presses: previous song.", clicks, Ic.headphones) { p.headsetClicks.value = it }
        ToggleRow("Skip silences", "Jumps over real silences only (quiet intros are kept).", skip, Ic.bolt) { p.skipSilence.value = it }
        ToggleRow("Tap the cover", "One tap: next song · two taps: the lyrics. (Swipes always work.)", taps, Ic.album) { p.coverTaps.value = it }
        val smart by p.smartShuffle.state.collectAsStateWithLifecycle()
        ToggleRow("Smart shuffle", "Songs heard lately and the ones you often skip come later, and never two songs of the same artist in a row.", smart, Ic.shuffle) { p.smartShuffle.value = it }
        val auto by p.autoplay.state.collectAsStateWithLifecycle()
        ToggleRow("Autoplay", "At the end of the queue, the music goes on with similar songs of your library.", auto, Ic.play) { p.autoplay.value = it }
        val offline by p.offline.state.collectAsStateWithLifecycle()
        ToggleRow("Offline mode", "Nothing goes on the internet: no streaming, no covers or lyrics from the web, no updates. Only the music on the phone.", offline, Ic.storage) { p.offline.value = it }
        val resume by p.resumeLong.state.collectAsStateWithLifecycle()
        ToggleRow("Resume long tracks", "Podcasts, mixes and songs over 10 minutes start again where you stopped.", resume, Ic.play) { p.resumeLong.value = it }
        val flip by p.flipToPause.state.collectAsStateWithLifecycle()
        ToggleRow("Turn the phone over to pause", "Face down on a table: pause. Turned back up: the music plays again.", flip, Ic.pause) { p.flipToPause.value = it }
        val problem by com.musicflow.play.PlaybackService.lastProblem.collectAsStateWithLifecycle()
        if (problem.isNotEmpty()) SettingRow("Last playback problem", problem, Ic.info)
    }
    Panel(title = "Low battery") {
        val low by p.batteryPause.state.collectAsStateWithLifecycle()
        Txt("The music pauses when the battery falls this low (not charging), to keep enough to call.", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOf(3, 5, 10, 15)) Chip("$v %", low == v, { p.batteryPause.value = v })
            Chip("Off", low == 0, { p.batteryPause.value = 0 })
        }
    }
    Panel(title = "A playlist for each device") { DevicePlaylists() }
    Panel(title = "Android Auto and the car") { CarSettings() }
}

/** Settings → Playback → Android Auto: resume in the car, and how to make Tunedrift show in Android Auto. */
@Composable
private fun CarSettings() {
    val look = LocalTd.current
    val p = Td.prefs
    val auto by p.carAutoPlay.state.collectAsStateWithLifecycle()
    ToggleRow("Play when the car connects", "Android Auto (cable or wireless): the music starts again where it was, once per drive.", auto, Ic.car) { p.carAutoPlay.value = it }
    Spacer(Modifier.height(8.dp))
    Txt("Tunedrift does not come from the Play Store, so Android Auto hides it until you allow it once:", Type.t2, look.muted, maxLines = 3)
    Spacer(Modifier.height(6.dp))
    for ((i, step) in listOf(
        "Phone settings → Connected devices → Connection preferences → Android Auto (or search \"Android Auto\" in the settings).",
        "Scroll to the bottom and tap \"Version\" 10 times, then accept: the developer settings are on.",
        "Menu ⋮ (top right) → Developer settings → tick \"Unknown sources\".",
        "Back in Android Auto → Customize launcher: make sure Tunedrift is ticked.",
        "Plug the cable (or connect wirelessly): Tunedrift is in the car's apps.",
    ).withIndex()) Txt("${i + 1}. $step", Type.t2, look.muted, Modifier.padding(vertical = 2.dp), maxLines = 4)
}

/** Settings → Playback: each Bluetooth speaker, headset or car can start its own playlist when it connects. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DevicePlaylists() {
    val look = LocalTd.current
    val p = Td.prefs
    val seen by p.seenDevices.state.collectAsStateWithLifecycle()
    val chosen by p.devicePlaylists.state.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    Txt("When this device connects, its playlist starts by itself (your car, the speaker of the living room, the headset of the gym).", Type.t2, look.muted, maxLines = 3)
    if (seen.isEmpty()) {
        Txt("Connect a Bluetooth device once while Tunedrift is open: it shows here.", Type.t2, look.muted, Modifier.padding(top = 8.dp), maxLines = 2)
        return
    }
    for (d in seen.sorted()) {
        val id = remember(chosen, d) { com.musicflow.play.player.HeadsetResume.devicePlaylist(d) }
        val name = lists.firstOrNull { it.id == id }?.name
        SettingRow(d, name ?: "No playlist", Ic.headphones, onClick = { open = if (open == d) null else d })
        if (open == d) FlowRow(Modifier.padding(start = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("None", id == null, { com.musicflow.play.player.HeadsetResume.setDevicePlaylist(d, null); open = null })
            for (l in lists) Chip(l.name, id == l.id, { com.musicflow.play.player.HeadsetResume.setDevicePlaylist(d, l.id); open = null })
        }
    }
}

// ---------------- Sound ----------------

private val PRESETS = linkedMapOf(
    "flat" to "0,0,0,0,0,0,0,0,0,0", "bass" to "6,5,4,2,0,0,0,0,0,0", "rock" to "4,3,1,0,-1,0,2,3,4,4",
    "pop" to "-1,0,2,3,4,3,1,0,-1,-1", "vocal" to "-2,-2,-1,1,3,4,4,2,0,-1", "electronic" to "5,4,1,0,-2,1,0,2,4,5",
    "classical" to "3,2,1,0,0,0,-1,1,2,3", "treble" to "0,0,0,0,0,1,2,4,5,6", "night" to "-3,-2,0,1,2,2,1,-1,-3,-4",
    "rap" to "5,5,3,1,-1,-1,1,1,2,2", "acoustic" to "3,3,2,1,1,1,2,2,2,1",
)

@Composable
private fun SoundSection(m: AppModel) {
    Panel(title = "Volume") { SameVolume() }
    Panel(title = "Equalizer") { Equalizer(m) }
}

/** The sound panel of the player (the equalizer button): everything that changes the sound, in one place. */
@Composable
fun SoundSheet(m: AppModel) {
    Column(Modifier.fillMaxWidth().padding(6.dp)) {
        Txt("Sound", Type.h2)
        Spacer(Modifier.height(8.dp))
        SameVolume()
        Spacer(Modifier.height(10.dp))
        Kicker("Speed and tone")
        Spacer(Modifier.height(6.dp))
        SpeedAndTone()
        Spacer(Modifier.height(10.dp))
        Kicker("Between songs")
        Spacer(Modifier.height(6.dp))
        BetweenSongs()
        Spacer(Modifier.height(10.dp))
        Equalizer(m)
        Spacer(Modifier.height(10.dp))
        Kicker("Sleep timer")
        Spacer(Modifier.height(6.dp))
        val sleep by PlaybackService.sleepAt.collectAsStateWithLifecycle()
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf(15, 30, 45, 60, 90)) { min -> Chip("$min min", false, { PlaybackService.sleepAt.value = System.currentTimeMillis() + min * 60_000L; m.say("The music stops in $min min") }) }
            item { Chip("End of song", sleep == -1L, { PlaybackService.sleepAt.value = -1L }) }
            item { if (sleep != 0L) Chip("Off", false, { PlaybackService.sleepAt.value = 0L }) }
        }
        Spacer(Modifier.height(6.dp))
        SleepChip()
    }
}

@Composable
private fun SameVolume() {
    val on by Td.prefs.sameVolume.state.collectAsStateWithLifecycle()
    ToggleRow("Same volume", "Every song plays at about the same volume: quiet ones louder, loud ones softer.", on, Ic.wave) {
        Td.prefs.sameVolume.value = it; Td.applySound()
    }
}

/** Speed (the voice keeps its tone) and tone in half steps (the speed stays). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedAndTone() {
    val look = LocalTd.current
    val speed by Td.prefs.speed.state.collectAsStateWithLifecycle()
    val pitch by Td.prefs.pitch.state.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("Speed", Type.t2, look.muted, Modifier.width(54.dp))
        Slide((speed - .5f) / 1.5f, { val v = Math.round((.5f + it * 1.5f) * 20) / 20f; Td.player.setSpeed(v) }, Modifier.weight(1f))
        Txt("%.2f×".format(speed), Type.button, modifier = Modifier.width(58.dp).padding(start = 8.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("Tone", Type.t2, look.muted, Modifier.width(54.dp))
        Slide((pitch + 6) / 12f, { Td.player.setPitch(Math.round(it * 12f) - 6) }, Modifier.weight(1f))
        Txt((if (pitch > 0) "+" else "") + pitch, Type.button, modifier = Modifier.width(58.dp).padding(start = 8.dp))
    }
    Txt("The speed keeps the voice at its tone; the tone (in half steps) keeps the speed.", Type.t2.copy(fontSize = 12.sp), look.muted, maxLines = 2)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (v in listOf(.75f, 1f, 1.25f, 1.5f)) Chip("${v}×", speed == v, { Td.player.setSpeed(v) })
        if (speed != 1f || pitch != 0) Chip("Normal speed and tone", false, { Td.player.setSpeed(1f); Td.player.setPitch(0) }, icon = Ic.refresh)
    }
}

/** Crossfade: the end of a song fades into the start of the next. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BetweenSongs() {
    val look = LocalTd.current
    val xf by Td.prefs.crossfadeSec.state.collectAsStateWithLifecycle()
    Txt(if (xf == 0) "Songs follow each other without a gap (albums play as one)." else "The last $xf seconds of a song fade into the next one.", Type.t2, look.muted, maxLines = 2)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("No gap", xf == 0, { Td.prefs.crossfadeSec.value = 0 })
        for (v in listOf(2, 4, 6, 8, 12)) Chip("Crossfade $v s", xf == v, { Td.prefs.crossfadeSec.value = v })
    }
    // DJ transitions (3.0): the mix starts where the song really ends, on the beat, at the tempo of the next song.
    val dj by Td.prefs.djMix.state.collectAsStateWithLifecycle()
    Spacer(Modifier.height(8.dp))
    ToggleRow("DJ transitions", "Like a DJ: the next song comes in on the beat, at the same tempo, where the song really ends (songs on the phone; the others get a crossfade).", dj, Ic.dj) { Td.prefs.djMix.value = it }
}

@Composable
fun Equalizer(m: AppModel) {
    val look = LocalTd.current
    val p = Td.prefs
    val on by p.eqOn.state.collectAsStateWithLifecycle()
    val bandsStr by p.eqBands.state.collectAsStateWithLifecycle()
    val preset by p.eqPreset.state.collectAsStateWithLifecycle()
    val bass by p.bassBoost.state.collectAsStateWithLifecycle()
    val bands = bandsStr.split(',').map { it.toFloatOrNull() ?: 0f }.let { l -> List(10) { l.getOrElse(it) { 0f } } }
    fun save(b: List<Float>, name: String = "custom") { p.eqBands.value = b.joinToString(",") { "%.1f".format(java.util.Locale.US, it) }; p.eqPreset.value = name; Td.applySound() }
    ToggleRow("Equalizer", "Tunedrift's own equalizer (10 bands), the same on every phone.", on, Ic.eq) { p.eqOn.value = it; Td.applySound() }
    val kara by Td.player.karaoke.collectAsStateWithLifecycle()
    ToggleRow("Karaoke", "Lowers the voice in the middle of the song; the music and the bass stay.", kara, Ic.mic) { Td.player.setKaraoke(it) }
    // AI karaoke (3.0): the voice removed by a small neural network on the phone (or the voice alone).
    val vs = com.musicflow.play.audio.VoiceSplit
    if (vs.supported) {
        val aiMode by vs.mode.collectAsStateWithLifecycle()
        val aiReady by vs.ready.collectAsStateWithLifecycle()
        Txt("AI karaoke", Type.t2.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 10.dp))
        Txt("Really removes the voice of a downloaded song, on the phone, without internet. Each song is prepared once (about a minute).",
            Type.t2.copy(fontSize = 13.sp), LocalTd.current.muted, maxLines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            Chip("Off", aiMode == vs.OFF, { vs.setMode(vs.OFF) })
            Chip("No voice", aiMode == vs.NO_VOICE, { com.musicflow.play.ui.aiKaraoke(m, vs.NO_VOICE) })
            Chip("Voice alone", aiMode == vs.VOICE_ONLY, { com.musicflow.play.ui.aiKaraoke(m, vs.VOICE_ONLY) })
        }
        val used = remember(aiReady) { vs.usedBytes() }
        if (used > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("Prepared songs: ${used / (1024 * 1024)} MB", Type.t2.copy(fontSize = 13.sp), LocalTd.current.muted, Modifier.weight(1f))
            Btn("Delete", { vs.clear() })
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        items(PRESETS.keys.toList()) { k -> Chip(k.replaceFirstChar { it.uppercase() }, preset == k && on, { p.eqOn.value = true; save(PRESETS[k]!!.split(',').map { it.toFloat() }, k) }) }
    }
    val labels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    Row(Modifier.fillMaxWidth().height(170.dp).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (i in 0 until 10) {
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).width(26.dp).pointerInput(i) {
                    detectVerticalDragGestures(onDragEnd = { save(Td.prefs.eqBands.value.split(',').map { it.toFloatOrNull() ?: 0f }) }) { ch, _ ->
                        val v = ((.5f - ch.position.y / size.height) * 24f).coerceIn(-12f, 12f)
                        val now = Td.prefs.eqBands.value.split(',').map { it.toFloatOrNull() ?: 0f }.toMutableList()
                        while (now.size < 10) now.add(0f)
                        now[i] = Math.round(v * 2) / 2f
                        if (!Td.prefs.eqOn.value) Td.prefs.eqOn.value = true
                        p.eqBands.value = now.joinToString(",") { "%.1f".format(java.util.Locale.US, it) }; Td.applySound()
                    }
                }) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width / 2; val tw = 4.dp.toPx()
                        drawRoundRect(if (look.dark) Color.White.copy(alpha = .14f) else Color.Black.copy(alpha = .08f), Offset(cx - tw / 2, 0f), Size(tw, size.height), CornerRadius(tw))
                        val y = size.height * (.5f - bands[i] / 24f)
                        val top = minOf(y, size.height / 2); val h = kotlin.math.abs(y - size.height / 2)
                        drawRoundRect(if (on) look.accentBrush else Brush.linearGradient(listOf(look.muted, look.muted)), Offset(cx - tw / 2, top), Size(tw, h), CornerRadius(tw))
                        drawCircle(if (look.dark) look.ink else Color.White, 8.dp.toPx(), Offset(cx, y))
                        drawCircle(look.accent.copy(alpha = if (on) 1f else .4f), 8.dp.toPx(), Offset(cx, y), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                }
                Txt(labels[i], Type.t2.copy(fontSize = 10.sp), look.muted)
            }
        }
    }
    SettingRow("Bass boost", "%+.0f dB".format(bass), Ic.vol)
    Slide(bass / 12f, { p.bassBoost.value = Math.round(it * 12f).toFloat(); Td.applySound() })
}

// ---------------- Library ----------------

/** The folders with music, as read last time (shown at once when the page opens again). */
private var folderCache: List<Pair<String, Int>> = emptyList()
private var folderCacheFor = -1

@Composable
private fun LibrarySection(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val p = Td.prefs
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val scan by Td.repo.scan.collectAsStateWithLifecycle()
    val folders by p.folders.state.collectAsStateWithLifecycle()
    val minDur by p.minDurationSec.state.collectAsStateWithLifecycle()
    var all by remember { mutableStateOf(folderCache) }
    // Every song of the phone read to list its folders: once per library change, not each time the page opens.
    LaunchedEffect(lib.songs.size) {
        if (folderCache.isNotEmpty() && folderCacheFor == lib.songs.size) return@LaunchedEffect
        all = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { Scanner.topFolders(Scanner.scan(ctx, emptySet(), 0) {}.map { it.folder }) } catch (e: Exception) { emptyList() } }
        folderCache = all; folderCacheFor = lib.songs.size
    }
    Panel(title = "Your library") {
        Txt("${plural(lib.songs.size, "song")} · ${plural(lib.artists.size, "artist")} · ${plural(lib.albums.size, "album")}", Type.body, look.muted)
        if (scan.running) Txt("Reading… ${scan.found} found", Type.t2, look.accent)
        if (scan.error.isNotEmpty()) Txt(scan.error, Type.t2, look.p.err, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Btn("Read my music again", { Td.repo.scanNow(); m.say("Reading your music…") }, icon = Ic.refresh)
    }
    // Looked for twice a day, even with the app closed.
    Panel(title = "Artists you follow") {
        val alerts by p.releaseAlerts.state.collectAsStateWithLifecycle()
        val auto by p.releaseDownload.state.collectAsStateWithLifecycle()
        ToggleRow("Tell me about their new releases", "A notification for each new song or album; its songs go in the “New releases” playlist.", alerts, Ic.bolt) { p.releaseAlerts.value = it }
        if (com.musicflow.play.online.Online.supported) ToggleRow("Download them by itself", "The new songs download the next time you open Tunedrift.", auto, Ic.download) { p.releaseDownload.value = it }
    }
    Panel(title = "Covers and song info") {
        val fix by com.musicflow.play.media.LibraryFix.state.collectAsStateWithLifecycle()
        val src by p.coverSource.state.collectAsStateWithLifecycle()
        val shortAl by p.shortAlbums.state.collectAsStateWithLifecycle()
        var usage by remember { mutableStateOf(0 to 0L) }
        LaunchedEffect(fix.running, fix.done / 25) { usage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.musicflow.play.media.Covers.usage(ctx) } }
        SettingRow("Where covers come from", when (src) {
            "itunes" -> "iTunes first: up to 1400 × 1400."
            "deezer" -> "Deezer first: up to 1000 × 1000."
            "spotify" -> "Spotify first (account connected in Import): 640 × 640."
            "youtube" -> "YouTube Music first: its square album covers."
            else -> "The biggest: iTunes (1400 × 1400), then Deezer, then Spotify."
        }, Ic.album)
        FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, label) in listOf("auto" to "Best (HD)", "itunes" to "iTunes", "deezer" to "Deezer", "spotify" to "Spotify", "youtube" to "YouTube")) {
                if (id == "youtube" && Td.isPlay) continue
                Chip(label, src == id, { p.coverSource.value = id })
            }
        }
        ToggleRow("Short album names", "Everywhere the app writes an album (downloads, fixes): “Album (Deluxe Edition)” becomes “Album”.", shortAl, Ic.edit) { p.shortAlbums.value = it }
        Spacer(Modifier.height(8.dp))
        Txt("The whole library at once, in the background. Written into the files; Android may ask once for the right to change them.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(6.dp))
        val t = fix.task
        when {
            fix.running && t != null -> Txt("${t.label}… ${fix.done}/${fix.total} · ${fix.changed} changed", Type.t2, look.accent)
            t != null && fix.total > 0 -> Txt("Done: ${fix.changed} changed" + (if (fix.notFound > 0) " · ${fix.notFound} not found online" else "") +
                (if (fix.failed > 0) " · ${fix.failed} Android did not let the app change" else ""), Type.t2, look.accent, maxLines = 3)
        }
        Txt("${plural(usage.first, "cover")} found online on the phone · %.1f MB".format(usage.second / 1e6), Type.t2, look.muted)
        Spacer(Modifier.height(10.dp))
        fun go(task: com.musicflow.play.media.LibraryFix.Task) {
            val songs = lib.songs
            val begin = { com.musicflow.play.media.LibraryFix.start(ctx, task, songs); m.say(task.label + "…") }
            val ask = if (task == com.musicflow.play.media.LibraryFix.Task.LYRICS) null
                else try { com.musicflow.play.media.Tags.writeRequest(ctx, songs) } catch (e: Exception) { null }
            if (ask != null) m.askSystem(ask) { begin() } else begin()
        }
        if (fix.running) Btn("Stop", { com.musicflow.play.media.LibraryFix.stop() }, icon = Ic.close, kind = BtnKind.Primary)
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Check every song (cover, info, lyrics)", { go(com.musicflow.play.media.LibraryFix.Task.CHECK_ALL) }, icon = Ic.refresh, kind = BtnKind.Primary)
            Btn("Add the album cover to songs without one", { go(com.musicflow.play.media.LibraryFix.Task.MISSING_COVERS) }, icon = Ic.album)
            Btn("Original album covers (replace every cover)", { m.confirm = Confirm("Replace every cover?", "Each album gets its original cover from the internet, written into all its songs. Songs whose album is not found keep theirs.", "Replace", false) { go(com.musicflow.play.media.LibraryFix.Task.ORIGINAL_COVERS) } }, icon = Ic.album)
            Btn("Fix all albums", { m.confirm = Confirm("Fix all albums?", "Album name, album artist, year, genre and track numbers from the album found online, for the albums whose songs are surely on it.", "Fix", false) { go(com.musicflow.play.media.LibraryFix.Task.ALBUMS) } }, icon = Ic.refresh)
            Btn("Sync all lyrics", { go(com.musicflow.play.media.LibraryFix.Task.LYRICS) }, icon = Ic.lyrics)
        }
    }
    Panel(title = "Replace covers and song info") {
        val fix by com.musicflow.play.media.LibraryFix.state.collectAsStateWithLifecycle()
        val rsrc by p.replaceSource.state.collectAsStateWithLifecycle()
        val fields by p.replaceFields.state.collectAsStateWithLifecycle()
        val fallback by p.replaceFallback.state.collectAsStateWithLifecycle()
        Txt("Every song gets the cover of the place you choose, even if it already has one, and its fields (album, album artist, year, genre, track number…) are filled from there. Only the same song is used (same title and artist; the length may differ a little for songs taken from videos).", Type.t2, look.muted, maxLines = 5)
        SettingRow("Take them from", com.musicflow.play.media.CoverSources.label(rsrc) + com.musicflow.play.media.CoverSources.whyNot(rsrc).let { if (it.isEmpty()) "" else " · $it" }, Ic.album)
        FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in com.musicflow.play.media.CoverSources.ALL) {
                if (id == "youtube" && Td.isPlay) continue
                Chip(com.musicflow.play.media.CoverSources.label(id), rsrc == id, { p.replaceSource.value = id })
            }
        }
        SettingRow("Fields", if (fields == "all") "Every field is written as the source has it (title and artist too)." else "Only the empty fields are filled; what the song has is kept.", Ic.edit)
        FlowRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Fill the empty fields", fields != "all", { p.replaceFields.value = "empty" })
            Chip("Replace every field", fields == "all", { p.replaceFields.value = "all" })
        }
        ToggleRow("Other sources when not found", "If ${com.musicflow.play.media.CoverSources.label(rsrc)} does not have the song, the other places are tried.", fallback, Ic.search) { p.replaceFallback.value = it }
        Spacer(Modifier.height(10.dp))
        val t = fix.task
        if (t == com.musicflow.play.media.LibraryFix.Task.REPLACE) when {
            fix.running -> Txt("${t.label}… ${fix.done}/${fix.total} · ${fix.changed} changed", Type.t2, look.accent)
            fix.total > 0 -> Txt("Done: ${fix.changed} changed" + (if (fix.notFound > 0) " · ${fix.notFound} not found" else "") +
                (if (fix.failed > 0) " · ${fix.failed} Android did not let the app change" else ""), Type.t2, look.accent, maxLines = 3)
        }
        if (fix.running) Btn("Stop", { com.musicflow.play.media.LibraryFix.stop() }, icon = Ic.close, kind = BtnKind.Primary)
        else Btn("Replace every cover and fill the info", {
            val why = com.musicflow.play.media.CoverSources.whyNot(rsrc)
            if (why.isNotEmpty() && !fallback) { m.say(why); return@Btn }
            m.confirm = Confirm("Replace every cover?", "${plural(lib.songs.size, "song")} get the cover and the info of ${com.musicflow.play.media.CoverSources.label(rsrc)}, written into the files. It runs in the background; Stop ends it.", "Replace", false) {
                val songs = lib.songs
                val begin = { com.musicflow.play.media.LibraryFix.start(ctx, com.musicflow.play.media.LibraryFix.Task.REPLACE, songs); m.say("Replacing the covers…") }
                val ask = try { com.musicflow.play.media.Tags.writeRequest(ctx, songs) } catch (e: Exception) { null }
                if (ask != null) m.askSystem(ask) { begin() } else begin()
            }
        }, icon = Ic.album, kind = BtnKind.Primary)
    }
    Panel(title = "Music folders") {
        Txt("Songs in the folders checked here (and their subfolders) are shown. Nothing checked: every song of the phone.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(8.dp))
        if (all.isEmpty()) Txt("Reading the folders…", Type.t2, look.muted)
        for ((f, n) in all) {
            val on = f in folders
            ToggleRow(f.trimEnd('/'), plural(n, "song"), on, Ic.folder) {
                p.folders.value = if (it) folders + f else folders - f
                Td.repo.scanNow()
            }
        }
    }
    val hiddenF by p.hiddenFolders.state.collectAsStateWithLifecycle()
    val hiddenS by p.hiddenSongs.state.collectAsStateWithLifecycle()
    Panel(title = "Hidden") {
        Txt(if (hiddenF.isEmpty() && hiddenS.isEmpty()) "Nothing hidden. In a song's menu, “Hide this song” or “Hide this folder” takes it out of the app (the file stays on the phone)."
            else "Not shown in the app; the files stay on the phone. Tap one to show it again.", Type.t2, look.muted, maxLines = 4)
        for (f in hiddenF.sorted()) SettingRow(f.trimEnd('/'), "Folder · tap to show it again", Ic.folder, onClick = { p.hiddenFolders.value = p.hiddenFolders.value - f; Td.repo.scanNow() })
        for (x in hiddenS.sortedBy { it.substringAfterLast('/').lowercase() }) SettingRow(x.substringAfterLast('/'), "Song · tap to show it again", Ic.note, onClick = { p.hiddenSongs.value = p.hiddenSongs.value - x; Td.repo.scanNow() })
    }
    Panel(title = "Short sounds") {
        SettingRow("Hide sounds shorter than", "$minDur seconds (ringtones, voice notes…)", Ic.timer)
        Slide(minDur / 120f, { p.minDurationSec.value = Math.round(it * 120) }, onEnd = { Td.repo.scanNow() })
    }
    if (!Td.isPlay && Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) Panel(title = "Lyrics files and song info") {
        Txt("To read the .lrc files saved next to your songs, and to change songs without being asked each time, allow access to all files (optional).", Type.t2, look.muted, maxLines = 4)
        Spacer(Modifier.height(10.dp))
        Btn("Allow access to all files", {
            try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))) } catch (e: Exception) { }
        }, icon = Ic.folder)
    }
}

// ---------------- Lyrics ----------------

@Composable
private fun LyricsSection(m: AppModel) {
    val ctx = LocalContext.current
    val p = Td.prefs
    val online by p.lyricsOnline.state.collectAsStateWithLifecycle()
    val size by p.lyricsSize.state.collectAsStateWithLifecycle()
    val toFile by p.lyricsSaveToFile.state.collectAsStateWithLifecycle()
    val screen by p.keepScreenOnLyrics.state.collectAsStateWithLifecycle()
    val syncedOnly by p.lyricsSyncedOnly.state.collectAsStateWithLifecycle()
    val karaoke by p.lyricsKaraoke.state.collectAsStateWithLifecycle()
    val free by p.lyricsFreeScroll.state.collectAsStateWithLifecycle()
    Panel(title = "Lyrics") {
        ToggleRow("Find lyrics online", "When a song has none, LRCLIB is searched (same title, artist and length only).", online, Ic.search) { p.lyricsOnline.value = it }
        ToggleRow("Save a .lrc file next to the song", "Lyrics picked online are also written next to the song (needs access to all files).", toFile, Ic.download) { p.lyricsSaveToFile.value = it }
        SettingRow("Fix or add the lyrics of the song playing", "Search synced lyrics by hand and pick the right ones.", Ic.search, onClick = {
            m.nowOpen = true; m.nowPane = "lyrics"; m.lyricsSearch = true
        })
        SettingRow("Check all lyrics again", "Forgets the lyrics found online so far; they are looked for again, checked (same title, artist and length).", Ic.lyrics, onClick = {
            try { java.io.File(ctx.filesDir, "lyrics").deleteRecursively(); java.io.File(ctx.filesDir, "lyrics2").deleteRecursively() } catch (e: Exception) { }
            m.say("Lyrics will be looked for again")
        })
        ToggleRow("Word by word", "The line being sung fills up as it is sung (karaoke).", karaoke, Ic.mic) { p.lyricsKaraoke.value = it }
        val lyricsTools by p.lyricsTools.state.collectAsStateWithLifecycle()
        ToggleRow("Lyrics tools under the lyrics", "Timing (−0.5 s / +0.5 s), \"Wrong lyrics?\" and the text size, shown under the lyrics. Off: hidden.", lyricsTools, Ic.lyrics) { p.lyricsTools.value = it }
        ToggleRow("Synced lyrics only", "Lyrics without timing (plain text) are not shown; the app looks online for synced ones instead.", syncedOnly, Ic.lyrics) { p.lyricsSyncedOnly.value = it }
        ToggleRow("Screen stays on (full screen lyrics)", null, screen, Ic.expand) { p.keepScreenOnLyrics.value = it }
        SettingRow("Free scrolling", "After you scroll the lyrics by hand, they follow the song again after ${free} s.", Ic.lyrics)
        Slide((free - 2) / 13f, { p.lyricsFreeScroll.value = 2 + Math.round(it * 13) })
        SettingRow("Text size", "$size", Ic.lyrics)
        Slide((size - 16) / 28f, { p.lyricsSize.value = 16 + Math.round(it * 28) })
    }
}

// ---------------- Downloads ----------------

@Composable
private fun DownloadsSection(m: AppModel) {
    val look = LocalTd.current
    val p = Td.prefs
    val fmtId by p.dlFormat.state.collectAsStateWithLifecycle()
    val folder by p.dlFolder.state.collectAsStateWithLifecycle()
    val lyr by p.dlLyrics.state.collectAsStateWithLifecycle()
    val lrc by p.dlLrcFile.state.collectAsStateWithLifecycle()
    val par by p.dlParallel.state.collectAsStateWithLifecycle()
    val source by p.dlSource.state.collectAsStateWithLifecycle()
    val rate by p.dlSampleRate.state.collectAsStateWithLifecycle()
    val trim by p.dlTrimSilence.state.collectAsStateWithLifecycle()
    val loud by p.dlSameLoudness.state.collectAsStateWithLifecycle()
    val cover by p.dlCover.state.collectAsStateWithLifecycle()
    val albumInfo by p.dlAlbumInfo.state.collectAsStateWithLifecycle()
    val feat by p.dlFeatToArtist.state.collectAsStateWithLifecycle()
    val case by p.dlFixCase.state.collectAsStateWithLifecycle()
    val fixNames by p.dlFixNames.state.collectAsStateWithLifecycle()
    val len by p.dlCheckLength.state.collectAsStateWithLifecycle()
    val skip by p.dlSkipExisting.state.collectAsStateWithLifecycle()
    val subs by p.dlSubfolders.state.collectAsStateWithLifecycle()
    val m3u by p.dlM3u.state.collectAsStateWithLifecycle()
    val naming by p.dlNaming.state.collectAsStateWithLifecycle()
    val wifi by p.dlWifiOnly.state.collectAsStateWithLifecycle()
    val clip by p.dlCheckClipping.state.collectAsStateWithLifecycle()
    val fallback by p.dlFallback.state.collectAsStateWithLifecycle()
    val avoid by p.dlAvoidVersions.state.collectAsStateWithLifecycle()
    val numbered by p.dlNumberTracks.state.collectAsStateWithLifecycle()
    val lists by p.dlPlaylistsAtOnce.state.collectAsStateWithLifecycle()
    val fmt = com.musicflow.play.online.Formats.of(fmtId)
    val dlRoot by p.dlRoot.state.collectAsStateWithLifecycle()
    // The Android folder picker: any folder, on the phone or on the SD card. Its permission is kept, so the songs can
    // always be written there, even where Android's media store refuses them.
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val place = com.musicflow.play.media.SongFiles.placeOfTree(uri)
        if (place == null) { m.say("This folder can't be used: choose another one"); return@rememberLauncherForActivityResult }
        try {
            Td.app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: Exception) { }
        p.dlRoot.value = if (place.onCard) place.root else ""
        p.dlFolder.value = place.folder.ifEmpty { "Tunedrift" }
        p.dlTree.value = uri.toString()
        // The library only reads some folders: the new one is added, so the downloads show up.
        val f = p.folders.value
        if (f.isNotEmpty() && f.none { (place.folder + "/").startsWith(it, ignoreCase = true) }) p.folders.value = f + (place.folder + "/")
        m.say("Downloads will go to " + place.folder.ifEmpty { "Tunedrift" })
    }

    Panel(title = "Download format") {
        Txt("Search online from the search screen and download with one tap; import playlists from the Import tab.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Kicker("Original (no conversion)")
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in com.musicflow.play.online.Formats.all.filter { !it.converted }) Chip(f.label, fmt.id == f.id, { p.dlFormat.value = f.id })
        }
        Kicker("Compressed")
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in com.musicflow.play.online.Formats.all.filter { it.converted && !it.lossless }) Chip(f.label, fmt.id == f.id, { p.dlFormat.value = f.id })
        }
        Kicker("Lossless")
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in com.musicflow.play.online.Formats.all.filter { it.lossless }) Chip(f.label, fmt.id == f.id, { p.dlFormat.value = f.id })
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).glass(look, RoundedCornerShape(18.dp)).padding(14.dp)) {
            Column {
                Txt(fmt.label + " · ." + fmt.ext, Type.body, look.ink, weight = FontWeight.SemiBold)
                Txt(fmt.about, Type.t2, look.muted, maxLines = 4)
                Txt("About %.0f MB for a 4-minute song".format(java.util.Locale.US, fmt.mbPer4Min * (if (fmt.lossless && rate == 44100) 0.92 else 1.0)) +
                    if (fmt.converted) " · converted on the phone" else " · fastest", Type.t2, look.muted, maxLines = 2)
            }
        }
        Spacer(Modifier.height(10.dp))
        SettingRow("Sound downloaded", if (source == "saver") "Data saver: the smallest stream (less mobile data, a bit less detail)." else "Best: the best sound YouTube has for the song.", Ic.wave)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Best", source != "saver", { p.dlSource.value = "best" })
            Chip("Data saver", source == "saver", { p.dlSource.value = "saver" })
        }
        if (fmt.lossless) {
            Spacer(Modifier.height(6.dp))
            SettingRow("Sample rate", if (rate == 44100) "44.1 kHz, like a CD (a bit smaller)." else "As the source (48 kHz): nothing resampled, the most faithful.", Ic.eq)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("As the source", rate != 44100, { p.dlSampleRate.value = 0 })
                Chip("44.1 kHz (CD)", rate == 44100, { p.dlSampleRate.value = 44100 })
            }
        }
    }

    Panel(title = "Sound of downloaded songs") {
        Txt(if (fmt.converted) "Applied while converting." else "Only for the converted formats (MP3, AAC 256, FLAC, ALAC, WAV): the original formats are kept as they are.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(6.dp))
        ToggleRow("Cut silences", "Removes the silence at the start and at the end of each song (quiet intros are kept).", trim, Ic.bolt) { p.dlTrimSilence.value = it }
        ToggleRow("Same loudness", "Every song at about the same volume, like the streaming apps, and never saturated.", loud, Ic.vol) { p.dlSameLoudness.value = it }
        val repair by p.soundRepair.state.collectAsStateWithLifecycle()
        ToggleRow("Improve damaged sound", "When a song is converted: the highs lost by compression are rebuilt (clearer cymbals and voices), and a saturated sound gets its cut peaks back.", repair, Ic.wave) { p.soundRepair.value = it }
    }

    Panel(title = "Song info") {
        ToggleRow("Cover", "The album cover in HD (iTunes up to 1400 × 1400, Deezer, or Spotify: see Library → Covers) written into the file.", cover, Ic.album) { p.dlCover.value = it }
        ToggleRow("Official title and artist", "Written as Spotify (account connected) or Deezer spell them, when it is surely the same song.", fixNames, Ic.edit) { p.dlFixNames.value = it }
        ToggleRow("Album info", "Album, album artist, track number, year and genre, from Deezer (only when it is surely the same song).", albumInfo, Ic.info) { p.dlAlbumInfo.value = it }
        ToggleRow("Lyrics in the file", "Synced lyrics from LRCLIB written into the song.", lyr, Ic.lyrics) { p.dlLyrics.value = it }
        ToggleRow("Lyrics file (.lrc)", "Also saved next to the song, for other players (needs access to all files on some phones).", lrc, Ic.lyrics) { p.dlLrcFile.value = it }
        ToggleRow("“feat.” in the artist", "“Song (feat. X)” becomes “Song” by “Artist, X”.", feat, Ic.person) { p.dlFeatToArtist.value = it }
        ToggleRow("Fix capitals", "TITLES IN CAPITALS or all in lowercase are written as Normal Titles.", case, Ic.edit) { p.dlFixCase.value = it }
    }

    Panel(title = "Finding the right version") {
        ToggleRow("Avoid other versions", "Live, cover, remix, karaoke, sped up, slowed, 8D… are not taken unless the title asks for one. A song in two versions (the original and a remix) is kept twice.", avoid, Ic.search) { p.dlAvoidVersions.value = it }
        ToggleRow("Check the length", "A version much longer or shorter than the song (live, extended, a clip with an intro) is not taken. 30-second previews are always refused.", len, Ic.timer) { p.dlCheckLength.value = it }
        ToggleRow("Backup sources", "When YouTube Music has nothing usable: plain YouTube videos, then SoundCloud.", fallback, Ic.refresh) { p.dlFallback.value = it }
        ToggleRow("Report saturated sound", "A song whose sound is distorted at the source is marked in the list, to try another version.", clip, Ic.wave) { p.dlCheckClipping.value = it }
    }

    Panel(title = "Files and folders") {
        SettingRow("Folder", folder + "\nAll downloads go to this one folder. Tap to choose another one.", Ic.folder, { try { pickFolder.launch(null) } catch (e: Exception) { m.say("No folder picker on this phone") } }, trailing = {
            // The usual Android folder picker (no path to type).
            Btn("Choose", { try { pickFolder.launch(null) } catch (e: Exception) { m.say("No folder picker on this phone") } }, icon = Ic.folder)
        })
        SettingRow("File names", when (naming) { "title-artist" -> "Title - Artist"; "title" -> "Title"; else -> "Artist - Title" }, Ic.edit)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Artist - Title", naming == "artist-title", { p.dlNaming.value = "artist-title" })
            Chip("Title - Artist", naming == "title-artist", { p.dlNaming.value = "title-artist" })
            Chip("Title", naming == "title", { p.dlNaming.value = "title" })
        }
        Spacer(Modifier.height(6.dp))
        ToggleRow("One folder per playlist", "Each imported playlist goes into its own folder inside this one.", subs, Ic.folder) { p.dlSubfolders.value = it }
        val byArtist by p.dlFolders.state.collectAsStateWithLifecycle()
        Txt("Other downloads in folders", Type.t1, modifier = Modifier.padding(top = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            for ((v, n) in listOf("" to "All together", "artist" to "Artist", "artist/album" to "Artist / Album")) Chip(n, byArtist == v, { p.dlFolders.value = v })
        }
        ToggleRow("Number in the playlist's order", "Songs of an imported playlist get its order as track numbers (01, 02…) and its name as album: they play in order in any app.", numbered, Ic.list) { p.dlNumberTracks.value = it }
        ToggleRow("Playlist file (.m3u8)", "An imported playlist is also written as a file: Samsung Music and other players see it.", m3u, Ic.list) { p.dlM3u.value = it }
        ToggleRow("Skip songs already on the phone", "They are only added to the playlist, never downloaded twice. Off: downloaded again.", skip, Ic.check) { p.dlSkipExisting.value = it }
    }

    Panel(title = "Speed and data") {
        ToggleRow("Wi-Fi only", "Downloads wait for Wi-Fi: no mobile data used.", wifi, Ic.download) { p.dlWifiOnly.value = it }
        // Mobile data used by Tunedrift, this month and the last one.
        val used = remember { com.musicflow.play.online.DataUse.thisMonth() to com.musicflow.play.online.DataUse.lastMonth() }
        SettingRow("Mobile data used", "This month: ${com.musicflow.play.online.DataUse.mb(used.first)} · last month: ${com.musicflow.play.online.DataUse.mb(used.second)}", Ic.chart)
        val daily by p.dailyDownload.state.collectAsStateWithLifecycle()
        ToggleRow("Download the Discover mix", "Each morning on Wi-Fi, the songs of “Daily mix · Discover” download, ready without a connection.", daily, Ic.wave) { p.dailyDownload.value = it }
        val keep by p.keepStreamed.state.collectAsStateWithLifecycle()
        SettingRow("Keep the songs you replay", if (keep == 0) "Off" else "A song played $keep times from the internet is downloaded by itself, on Wi-Fi.", Ic.download)
        FlowRow(Modifier.padding(start = 52.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOf(2, 3, 5)) Chip("$v plays", keep == v, { p.keepStreamed.value = v })
            Chip("Off", keep == 0, { p.keepStreamed.value = 0 })
        }
        SettingRow("At the same time", plural(par, "download"), Ic.download)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (n in 1..4) Chip("$n", par == n, { p.dlParallel.value = n }) }
        Spacer(Modifier.height(6.dp))
        SettingRow("Playlists at the same time", if (lists == 1) "One playlist after the other." else "$lists playlists share the downloads.", Ic.list)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (n in 1..3) Chip("$n", lists == n, { p.dlPlaylistsAtOnce.value = n }) }
    }

    ShrinkPanel(m)
    QualityPanel()
    CheckPanel(m)
}

/** Songs already on the phone converted to another format (smaller, or one format for a car). */
@Composable
private fun ShrinkPanel(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val st by com.musicflow.play.online.Shrink.state.collectAsStateWithLifecycle()
    var target by remember { mutableStateOf("opus") }
    var which by remember { mutableStateOf("lossless") }
    val format = com.musicflow.play.online.Formats.of(target)
    val list = remember(lib, target, which) { com.musicflow.play.online.Shrink.candidates(lib.songs, which, format) }
    val g by com.musicflow.play.media.Gather.state.collectAsStateWithLifecycle()
    // Where the converted songs go: in their own folder (the original replaced), or all into one chosen folder.
    var dest by remember { mutableStateOf("same") }
    var destOpen by remember { mutableStateOf(false) }
    val pickAll = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val to = com.musicflow.play.media.SongFiles.placeOfTree(uri)
        if (to == null) { m.say("This folder can't be used: choose another one"); return@rememberLauncherForActivityResult }
        try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { }
        val moving = com.musicflow.play.media.Gather.planKeeping(lib.songs, to).size
        val conv = com.musicflow.play.online.Shrink.candidates(lib.songs, "all", format).size
        m.confirm = Confirm("Everything into ${com.musicflow.play.media.SongFiles.label(to)}?",
            "${plural(moving, "song")} move into this folder, each in its own subfolder (a folder of the same name is merged), " +
            "then ${plural(conv, "song")} are converted to ${format.label} where they are, the original replaced. " +
            "Favorites, playlists, lyrics and stats follow each song. The same song twice (any format) is shown in Library → Duplicates.", "Start", false) {
            com.musicflow.play.media.Gather.start(ctx, uri, lib.songs, keepSubfolders = true, convertTo = format)
        }
    }
    Panel(title = "Convert songs on the phone") {
        Txt("Makes big files smaller, or puts your music in one format (for a car or an old player). The new file replaces the original in the same folder, with its info, cover and lyrics.", Type.t2, look.muted, maxLines = 4)
        Spacer(Modifier.height(8.dp))
        Kicker("Where")
        Box {
            SettingRow(if (dest == "same") "In the same folder" else "Everything into one folder",
                if (dest == "same") "Each converted song stays where the original was." else "All your music is converted and moved into a folder you choose, keeping the subfolders.",
                Ic.folder, { destOpen = true })
            androidx.compose.material3.DropdownMenu(expanded = destOpen, onDismissRequest = { destOpen = false }) {
                androidx.compose.material3.DropdownMenuItem(text = { androidx.compose.material3.Text("In the same folder") }, onClick = { dest = "same"; destOpen = false })
                androidx.compose.material3.DropdownMenuItem(text = { androidx.compose.material3.Text("Everything into one folder (choose it)") }, onClick = { dest = "all"; destOpen = false })
            }
        }
        Spacer(Modifier.height(8.dp))
        Kicker("Into")
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in listOf("opus", "aac-256", "mp3-320", "mp3-256", "mp3-192", "mp3-128", "flac", "alac", "wav")) Chip(com.musicflow.play.online.Formats.of(id).label.removeSuffix(" original"), target == id, { target = id })
        }
        Kicker("Which songs")
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("FLAC and WAV", which == "lossless", { which = "lossless" })
            Chip("Above 256 kbps", which == "big", { which = "big" })
            Chip("Damaged sound", which == "damaged", { which = "damaged" })
            Chip("All", which == "all", { which = "all" })
        }
        val rate by Td.prefs.dlSampleRate.state.collectAsStateWithLifecycle()
        val est = remember(list, format, rate) { com.musicflow.play.online.Estimate.of(list, format, rate) }
        val autoDelete by Td.prefs.shrinkDeleteOriginal.state.collectAsStateWithLifecycle()
        val repairOn by Td.prefs.soundRepair.state.collectAsStateWithLifecycle()
        ToggleRow("Improve damaged sound", "Small lossy files (192 kbps or less) get their lost highs rebuilt, and saturated songs their cut peaks. \"Damaged sound\" above picks them.", repairOn, Ic.wave) { Td.prefs.soundRepair.value = it }
        ToggleRow("Delete the original after converting", "Only once the new file is checked: it plays and has the same length. Favorites, playlists and plays move to it.", autoDelete, Ic.trash) { Td.prefs.shrinkDeleteOriginal.value = it }
        if (list.isEmpty()) Txt("No song to convert: they are all in this format already, or none matches.", Type.t2, look.muted, maxLines = 2)
        else EstimateCard(est, list.size, format)
        Spacer(Modifier.height(8.dp))
        if (g.running) {
            Txt("Moving songs: ${g.done} / ${g.total}" + if (g.current.isNotEmpty()) ": ${g.current}" else "", Type.t2, look.ink, maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Btn("Stop", { com.musicflow.play.media.Gather.stop() }, icon = Ic.close)
        } else if (dest == "all" && !st.running) {
            Btn("Choose the folder and start", { try { pickAll.launch(null) } catch (e: Exception) { m.say("No folder picker on this phone") } }, icon = Ic.folder, kind = BtnKind.Primary)
        } else if (st.running) {
            Txt("Converting ${st.done + 1} / ${st.total}: ${st.current}", Type.t2, look.ink, maxLines = 2)
            st.secondsLeft?.let { Txt("About ${com.musicflow.play.online.Estimate.time(it)} left (measured on this phone)", Type.t2, look.muted) }
            Spacer(Modifier.height(6.dp))
            Btn("Stop", { com.musicflow.play.online.Shrink.stop() }, icon = Ic.close)
        } else {
            Btn("Convert ${plural(list.size, "song")}", {
                m.confirm = Confirm("Convert ${plural(list.size, "song")} to ${format.label}?",
                    "${com.musicflow.play.online.Estimate.size(est.bytesNow)} → about ${com.musicflow.play.online.Estimate.size(est.bytesAfter)}, " +
                    "${com.musicflow.play.online.Estimate.timeRange(est.secondsMin, est.secondsMax)}. ${est.worst.label}. " +
                    (if (autoDelete) "Each original is deleted once its new file is checked." else "The originals are kept until you delete them."), "Convert", false) { com.musicflow.play.online.Shrink.start(ctx, list, format) }
            }, icon = Ic.refresh, kind = BtnKind.Primary, enabled = list.isNotEmpty())
        }
        if (st.total > 0 && !st.running) {
            Spacer(Modifier.height(8.dp))
            if (st.noSpace) Txt("Stopped: the device is almost full. Nothing was lost; free some space and start again.", Type.t2, Color(0xFFE5484D), maxLines = 3)
            Txt("${st.done - st.failed} converted" + (if (st.failed > 0) ", ${st.failed} failed" else "") + (if (st.deleted > 0) ", ${plural(st.deleted, "original")} deleted" else "") + " · %.0f MB saved".format(java.util.Locale.US, st.savedBytes / 1e6), Type.t2, look.muted, maxLines = 2)
        }
        if (st.originals.isNotEmpty() && !st.running) {
            Spacer(Modifier.height(6.dp))
            Btn("Delete the ${plural(st.originals.size, "original")}", {
                m.confirm = Confirm("Delete ${plural(st.originals.size, "original file")}?", "The converted copies stay.", "Delete", true) {
                    val uris = st.originals
                    val sender = com.musicflow.play.media.Tags.deleteRequest(ctx, uris)
                    if (sender != null) m.askSystem(sender) { com.musicflow.play.online.Shrink.forgetOriginals(); Td.repo.scanNow() }
                    else {
                        for (u in uris) try { ctx.contentResolver.delete(Uri.parse(u), null, null) } catch (e: Exception) { }
                        com.musicflow.play.online.Shrink.forgetOriginals(); Td.repo.scanNow()
                    }
                }
            }, icon = Ic.trash, kind = BtnKind.Danger)
        }
    }
}

/** Color of a loss: green when nothing is lost, amber for a small loss, red for an audible one. */
private fun lossColor(l: com.musicflow.play.online.Estimate.Loss): Color = when (l) {
    com.musicflow.play.online.Estimate.Loss.NONE, com.musicflow.play.online.Estimate.Loss.INAUDIBLE -> Color(0xFF2FB36B)
    com.musicflow.play.online.Estimate.Loss.NO_GAIN -> Color(0xFF4F8BFF)
    com.musicflow.play.online.Estimate.Loss.SMALL -> Color(0xFFE0A100)
    com.musicflow.play.online.Estimate.Loss.AUDIBLE -> Color(0xFFE5484D)
}

/** Before converting: the size after, how long it takes, and the sound lost, for each kind of source file. */
@Composable
private fun EstimateCard(est: com.musicflow.play.online.Estimate.Result, count: Int, format: com.musicflow.play.online.Formats.Format) {
    val look = LocalTd.current
    val E = com.musicflow.play.online.Estimate
    Box(Modifier.fillMaxWidth().glass(look, RoundedCornerShape(18.dp)).padding(14.dp)) {
        Column {
            Kicker("Estimate")
            Spacer(Modifier.height(6.dp))
            Txt(plural(count, "song") + " · ${E.size(est.bytesNow)} → about ${E.size(est.bytesAfter)}", Type.body, look.ink, weight = FontWeight.SemiBold, maxLines = 2)
            val diff = est.bytesAfter - est.bytesNow
            Txt((if (diff <= 0) "${E.size(-diff)} freed" else "${E.size(diff)} more space needed") + " · ${E.timeRange(est.secondsMin, est.secondsMax)} on most phones", Type.t2, look.muted, maxLines = 2)
            for (g in est.groups) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(lossColor(g.loss)))
                    Spacer(Modifier.width(8.dp))
                    Txt("${g.count} × ${g.from} → ${format.label.removeSuffix(" original")}", Type.t2, look.ink, Modifier.weight(1f), weight = FontWeight.SemiBold)
                    Txt(g.loss.label, Type.t2, lossColor(g.loss), weight = FontWeight.SemiBold)
                }
                Txt("${E.size(g.bytesNow)} → ${E.size(g.bytesAfter)} · ${g.why}", Type.t2, look.muted, Modifier.padding(start = 17.dp), maxLines = 4)
            }
        }
    }
}

/** Every format side by side: bitrate, lossless or not, size and what you really hear. */
@Composable
private fun QualityPanel() {
    val look = LocalTd.current
    val all = com.musicflow.play.online.Formats.all.sortedWith(compareByDescending<com.musicflow.play.online.Formats.Format> { it.stars }.thenByDescending { it.kbps })
    Panel(title = "Formats and quality compared") {
        Txt("What each format and quality gives, for downloads and conversions. Sizes for one minute of music.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Txt("FORMAT", Type.kicker, look.muted, Modifier.weight(1.4f))
            Txt("KBPS", Type.kicker, look.muted, Modifier.weight(0.8f))
            Txt("MB / MIN", Type.kicker, look.muted, Modifier.weight(0.9f))
            Txt("QUALITY", Type.kicker, look.muted, Modifier.weight(1f))
        }
        for (f in all) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(look.strokeColor))
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(f.label, Type.body, look.ink, Modifier.weight(1.4f), weight = FontWeight.SemiBold)
                    Txt(if (f.lossless) "~${f.kbps}" else "${f.kbps}", Type.t2, look.ink, Modifier.weight(0.8f))
                    Txt("%.1f".format(java.util.Locale.US, f.mbPerMin), Type.t2, look.ink, Modifier.weight(0.9f))
                    Txt("★".repeat(f.stars) + "☆".repeat(5 - f.stars), Type.t2, look.accent, Modifier.weight(1f))
                }
                Txt((if (f.lossless) "Lossless · " else "Compressed (lossy) · ") + f.hear, Type.t2, look.muted, maxLines = 4)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(look.strokeColor))
        Spacer(Modifier.height(12.dp))
        Kicker("From one format to another")
        Spacer(Modifier.height(6.dp))
        for ((l, t) in listOf(
            com.musicflow.play.online.Estimate.Loss.NONE to "Lossless → lossless (FLAC, ALAC, WAV): no loss at all.",
            com.musicflow.play.online.Estimate.Loss.INAUDIBLE to "Lossless → MP3 320, AAC 256 or Opus: a tiny loss almost nobody hears, files 3 to 5 times smaller.",
            com.musicflow.play.online.Estimate.Loss.SMALL to "Lossless → MP3 192: small loss, heard only on very good headphones.",
            com.musicflow.play.online.Estimate.Loss.AUDIBLE to "Anything → MP3 128, or a compressed file to a lower quality: audible loss on good headphones.",
            com.musicflow.play.online.Estimate.Loss.NO_GAIN to "Compressed (MP3, AAC, Opus) → FLAC, ALAC or WAV, or to a higher bitrate: no gain, the sound stays as it was, the file is only bigger.",
        )) {
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(Modifier.padding(top = 5.dp).size(9.dp).clip(CircleShape).background(lossColor(l)))
                Spacer(Modifier.width(8.dp))
                Txt(t, Type.t2, look.ink, maxLines = 4)
            }
        }
    }
}

/** What works for downloading, and the unfinished files left behind. */
@Composable
private fun CheckPanel(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf<List<com.musicflow.play.online.Diagnostic.Line>?>(null) }
    var busy by remember { mutableStateOf(false) }
    Panel(title = "Check and clean") {
        Txt("When downloads fail: checks the connection to each site, FFmpeg and the free space.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(if (busy) "Checking…" else "Check", { busy = true; scope.launch { lines = com.musicflow.play.online.Diagnostic.run(ctx); busy = false } }, icon = Ic.search, enabled = !busy)
            Btn("Clean unfinished files", {
                val n = com.musicflow.play.online.Diagnostic.clean(ctx)
                m.say(if (n > 0) "%.1f MB freed".format(java.util.Locale.US, n / 1e6) else "Nothing to clean")
            }, icon = Ic.trash)
        }
        lines?.let { l ->
            Spacer(Modifier.height(8.dp))
            for (x in l) SettingRow((if (x.ok) "✓ " else "✗ ") + x.name, x.detail, if (x.ok) Ic.check else Ic.close)
        }
    }
}

// ---------------- DJ ----------------

@Composable
private fun DjSection(m: AppModel) {
    val p = Td.prefs
    val keyLock by p.djKeyLock.state.collectAsStateWithLifecycle()
    val curve by p.djCrossCurve.state.collectAsStateWithLifecycle()
    val range by p.djPitchRange.state.collectAsStateWithLifecycle()
    val auto by p.djAutomixSec.state.collectAsStateWithLifecycle()
    val show by p.djShow.state.collectAsStateWithLifecycle()
    val coverColors by p.djCoverColors.state.collectAsStateWithLifecycle()
    Panel(title = "DJ mode") {
        ToggleRow("DJ mode", "Shows the DJ button on the main screen and in the menus. Off: it disappears.", show, Ic.dj) { p.djShow.value = it }
        if (show) {
            Spacer(Modifier.height(6.dp))
            Btn("Open the DJ mode", { m.openDj(null, 0) }, icon = Ic.dj, kind = BtnKind.Primary, big = true)
        }
        Spacer(Modifier.height(10.dp))
        ToggleRow("Deck colors from the covers", "Each deck takes the main color of its song's cover.", coverColors, Ic.palette) { p.djCoverColors.value = it }
        ToggleRow("Key lock", "Changing the tempo keeps the voice at its pitch.", keyLock, Ic.mic) { p.djKeyLock.value = it }
        SettingRow("Crossfader", null, Ic.sync)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Smooth", curve == "smooth", { p.djCrossCurve.value = "smooth" })
            Chip("Sharp (scratch)", curve == "cut", { p.djCrossCurve.value = "cut" })
        }
        SettingRow("Tempo range", "±$range %", Ic.wave)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (r in listOf(8, 16, 50)) Chip("±$r %", range == r, { p.djPitchRange.value = r }) }
        SettingRow("Automix transition", "$auto seconds", Ic.timer)
        Slide((auto - 4) / 26f, { p.djAutomixSec.value = 4 + Math.round(it * 26) })
    }
}

// ---------------- Storage ----------------

@Composable
private fun StorageSection(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    var lyricsSize by remember { mutableStateOf(0L) }
    // Counted in the background: thousands of small files would stop the screen for a moment.
    LaunchedEffect(Unit) { lyricsSize = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { File(ctx.filesDir, "lyrics").listFiles()?.sumOf { it.length() } ?: 0L } }
    Panel(title = "On the phone") {
        SettingRow("Music", "%.1f GB · %s".format(lib.songs.sumOf { it.size } / 1e9, plural(lib.songs.size, "song")), Ic.note)
        SettingRow("Saved lyrics", "%.1f MB".format(lyricsSize / 1e6), Ic.lyrics, trailing = {
            Btn("Clear", { m.confirm = Confirm("Delete the saved lyrics?", "Lyrics found online are searched again when needed. Files next to the songs stay.", "Delete", true) {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { File(ctx.filesDir, "lyrics").listFiles()?.forEach { it.delete() } }; lyricsSize = 0; m.say("Saved lyrics deleted")
            } }, kind = BtnKind.Ghost)
        })
        SettingRow("Covers in memory", "Loaded again when needed", Ic.album, trailing = { Btn("Clear", { com.musicflow.play.media.Artwork.clear(); m.say("Done") }, kind = BtnKind.Ghost) })
        if (!Td.isPlay) {
            // APKs of old versions of Tunedrift, kept after their install (they are also deleted by themselves).
            var old by remember { mutableStateOf(-1L) }
            LaunchedEffect(Unit) { old = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.musicflow.play.UpdateManager.oldSize(ctx) } }
            SettingRow("Old versions of the app", if (old < 0) "…" else if (old == 0L) "Nothing to delete" else "%.1f MB of old update files (APK)".format(old / 1e6), Ic.download, trailing = {
                if (old > 0) Btn("Delete", {
                    scope.launch {
                        val freed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.musicflow.play.UpdateManager.cleanOld(ctx) }
                        old = 0; m.say("%.1f MB freed".format(freed / 1e6))
                    }
                }, kind = BtnKind.Ghost)
            })
        }
    }
    StorageDetails(m, lib.songs)
    // Every song into one folder the person chooses (on the phone or the SD card), with everything attached to it.
    Panel(title = "All songs in one folder") {
        val g by com.musicflow.play.media.Gather.state.collectAsStateWithLifecycle()
        val pickGather = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val to = com.musicflow.play.media.SongFiles.placeOfTree(uri)
            if (to == null) { m.say("This folder can't be used: choose another one"); return@rememberLauncherForActivityResult }
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { }
            val n = com.musicflow.play.media.Gather.toMove(lib.songs, to).size
            val where = com.musicflow.play.media.SongFiles.label(to)
            if (n == 0) m.say("All the songs are already in $where")
            else m.confirm = Confirm("Move ${plural(n, "song")} to $where?",
                "Favorites, stars, plays, playlists, lyrics and stats stay with each song. A song that can't be moved stays where it is.", "Move", false) {
                com.musicflow.play.media.Gather.start(ctx, uri, lib.songs)
            }
        }
        // Converted songs an older version put on the phone instead of the SD card: back to their own folders.
        val pickBack = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val to = com.musicflow.play.media.SongFiles.placeOfTree(uri)
            if (to == null || !to.onCard) { m.say("Choose the folder where your music was before"); return@rememberLauncherForActivityResult }
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { }
            // One place for everything: the downloads go there too.
            Td.prefs.dlRoot.value = to.root
            Td.prefs.dlFolder.value = to.folder.ifEmpty { "Tunedrift" }
            Td.prefs.dlTree.value = uri.toString()
            val fallback = if (to.folder.isEmpty()) com.musicflow.play.media.SongFiles.place(to.root, "Tunedrift") else to
            val plan = com.musicflow.play.media.Gather.backPlan(lib.songs, fallback)
            val own = plan.count { it.second != fallback }
            if (plan.isEmpty()) m.say("Nothing to put back: downloads will now go to ${fallback.folder}")
            else m.confirm = Confirm("Put ${plural(plan.size, "song")} back in their folder?",
                "$own go back to their own folder" + (if (plan.size > own) ", ${plan.size - own} (folder not found) go to ${fallback.folder}" else "") +
                    ". Then the empty folders the app left behind are removed. Favorites, playlists, lyrics and stats stay with each song. New downloads go there too.", "Put back", false) {
                com.musicflow.play.media.Gather.putBack(ctx, uri, plan)
            }
        }
        Txt("Moves all your songs into one folder you choose. Nothing is lost: favorites, playlists, lyrics and stats follow the songs. The same file already there is not copied twice.", Type.t2, look.muted, maxLines = 4)
        Spacer(Modifier.height(10.dp))
        if (g.running) {
            SettingRow("Moving songs: ${g.done} / ${g.total}", g.current.ifEmpty { g.folder }, Ic.folder, trailing = {
                Btn("Stop", { com.musicflow.play.media.Gather.stop() }, icon = Ic.close)
            })
        } else {
            Btn("Choose the folder", { try { pickGather.launch(null) } catch (e: Exception) { m.say("No folder picker on this phone") } }, icon = Ic.folder, kind = BtnKind.Primary)
            Spacer(Modifier.height(10.dp))
            Txt("Songs converted by an older version ended up in another place than their original? Choose the folder where your music was: each song goes back to its own folder, and the empty folders the app left are removed.", Type.t2, look.muted, maxLines = 5)
            Spacer(Modifier.height(6.dp))
            Btn("Put converted songs back", { try { pickBack.launch(null) } catch (e: Exception) { m.say("No folder picker on this phone") } }, icon = Ic.refresh)
            if (g.total > 0) {
                Spacer(Modifier.height(6.dp))
                Txt("Last time: ${plural(g.moved, "song")} moved to ${g.folder}" + (if (g.failed > 0) ", ${plural(g.failed, "song")} could not be moved (they stay where they were)." else ".") +
                    (if (g.merged > 0) " ${plural(g.merged, "file")} already there: not copied twice." else "") +
                    (if (g.dups > 0) " ${plural(g.dups, "song")} found twice in the folder: check them in Library → Duplicates." else ""), Type.t2, look.muted, maxLines = 4)
                if (g.noSpace) Txt("Stopped: the device is almost full. Nothing was lost; free some space and start again.", Type.t2, Color(0xFFE5484D), maxLines = 3)
            }
        }
    }
    // By hand: the person checks and chooses. Automatic, below: only the exact copies.
    Panel(title = "Duplicates") {
        Txt(if (lib.duplicates.isEmpty()) "No song is there more than once." else "${plural(lib.duplicates.size, "song")} found more than once (other formats, folders or copies).", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(10.dp))
        Btn("Check for duplicates", { Td.repo.scanNow(); m.go(com.musicflow.play.ui.Route.Duplicates) }, icon = Ic.search, kind = BtnKind.Primary)
        Spacer(Modifier.height(6.dp))
        Txt("You see each song found more than once, choose the copy to keep, and delete the others.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        val exact = remember(lib) { com.musicflow.play.media.Dedupe.count(lib.songs) }
        val auto by Td.prefs.dedupeAuto.state.collectAsStateWithLifecycle()
        ToggleRow("Delete copies of the same file by themselves", "Only exact copies: same name, same type, same length (like “Song.m4a” and “Song (1).m4a”). The other duplicates are only deleted by you.", auto, Ic.trash) { Td.prefs.dedupeAuto.value = it }
        SettingRow("Copies of the same file now", if (exact == 0) "None." else "${plural(exact, "copy", "copies")}.", Ic.album, trailing = {
            if (exact > 0) Btn("Delete", {
                m.confirm = Confirm("Delete ${plural(exact, "copy", "copies")}?", "One file of each song stays, with the favorites, stars, plays and playlists of the copies.", "Delete", true) {
                    scope.launch {
                        val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.musicflow.play.media.Dedupe.clean(ctx, lib.songs) }
                        if (com.musicflow.play.media.Dedupe.state.value.pending.isEmpty()) m.say("${plural(n, "copy", "copies")} deleted")
                    }
                }
            }, kind = BtnKind.Ghost)
        })
    }
    Panel(title = "Backup") {
        val saved = remember { com.musicflow.play.data.Backup.autoSavedAt(ctx) }
        SettingRow("Automatic backup",
            (if (saved > 0) "Saved " + java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(saved)) + ". " else "Saved by itself once a day. ") +
                "Copied by Android to your Google account, back by itself on a new phone.", Ic.refresh)
        Spacer(Modifier.height(6.dp))
        Txt("Playlists, favorites, play counts and settings in one file, to keep or to move to another phone.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Save a backup", { m.exportBackup() }, icon = Ic.download, kind = BtnKind.Primary)
            Btn("Restore", { m.importBackup() }, icon = Ic.refresh)
        }
    }
}

// ---------------- About ----------------

@Composable
private fun AboutSection(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var news by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { news = try { ctx.assets.open("CHANGELOG.md").bufferedReader().readText().substringAfter("\n## ").substringBefore("\n## ").let { "## $it" } } catch (e: Exception) { "" } }
    Panel {
        com.musicflow.play.ui.Wordmark()
        Spacer(Modifier.height(8.dp))
        // 7 taps on the version: beta test (hidden, for the developer).
        var taps by remember { mutableStateOf(0) }
        var tapAt by remember { mutableStateOf(0L) }
        Txt("Version ${BuildConfig.VERSION_NAME}" + (if (Td.isPlay) " · Google Play" else "") + (if (Td.prefs.betaMode.state.collectAsStateWithLifecycle().value) " · beta test" else ""), Type.body, look.muted,
            Modifier.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {
                if (Td.isPlay) return@clickable
                val now = System.currentTimeMillis()
                taps = if (now - tapAt < 1500) taps + 1 else 1
                tapAt = now
                if (Td.prefs.betaMode.value) { if (taps == 3) m.say("Beta test is already on") }
                else if (taps >= Beta.TAPS) {
                    Td.prefs.betaMode.value = true; taps = 0
                    m.say("Beta test on: test versions and new functions")
                } else if (taps >= 3) m.say("${Beta.TAPS - taps} more taps for the beta test")
            })
        Txt("Your music, on your phone. 100 % native Android.", Type.t2, look.muted)
        if (!Td.isPlay) {
            val auto by Td.prefs.autoUpdates.state.collectAsStateWithLifecycle()
            ToggleRow("Look for updates by itself", "Once a day, even with the app closed: a new version is downloaded, then one tap installs it.", auto, Ic.refresh) { Td.prefs.autoUpdates.value = it }
            val upWifi by Td.prefs.updatesWifiOnly.state.collectAsStateWithLifecycle()
            ToggleRow("Updates on Wi-Fi only", "An update never uses your mobile data.", upWifi, Ic.download) { Td.prefs.updatesWifiOnly.value = it; com.musicflow.play.UpdateWorker.schedule(ctx) }
            Spacer(Modifier.height(12.dp))
            // The download goes on when the screen or the app is left; the percent shows here and in the notification.
            val status by Updates.status.collectAsStateWithLifecycle()
            val pct by com.musicflow.play.UpdateManager.percent.collectAsStateWithLifecycle()
            val label = when {
                pct != null && pct!! >= 0 -> "Downloading the update: $pct %"
                pct != null -> "Downloading the update…"
                status.isNotEmpty() -> status
                else -> "Check for updates"
            }
            Btn(label, { Updates.checkInBackground(ctx) }, icon = Ic.refresh, enabled = pct == null && status != "Checking…")
            if (pct != null && pct!! >= 0) com.musicflow.play.ui.Slide(pct!! / 100f, {}, Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(6.dp))
        SettingRow("Something does not work?", "Tell the developer: GitHub opens with your version and phone already written.", Ic.info, trailing = {
            Btn("Report a bug", { Beta.reportBug(ctx) }, kind = BtnKind.Ghost)
        })
    }
    if (!Td.isPlay && Td.prefs.betaMode.state.collectAsStateWithLifecycle().value) BetaPanel(m)
    if (news.isNotEmpty()) Panel(title = "What's new") { Txt(com.musicflow.play.Beta.plain(news.lines().drop(1).joinToString("\n")), Type.t2, look.ink, maxLines = 60) }
    Panel(title = "Gestures") {
        Txt("Mini player: swipe up to open, left or right for the next or previous song.\nCover: swipe left or right for the next or previous song, up for the lyrics, down to close the player; one tap for the next song, two taps for the lyrics.\nA long press on a song opens its menu.", Type.t2, look.muted, maxLines = 10)
    }
}

// ---------------- Beta test (hidden: 7 taps on the version) ----------------

@Composable
private fun BetaPanel(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    var test by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { test = Beta.isTestVersion() }
    Panel(title = "Beta test") {
        Txt("You get the test versions before everyone. A new version stays on your phone only until you confirm it; then it goes to everyone.", Type.t2, look.muted, maxLines = 4)
        Spacer(Modifier.height(10.dp))
        SettingRow("Version ${BuildConfig.VERSION_NAME}", when (test) {
            true -> "Test version: waiting for your OK."
            false -> "Confirmed: everyone has it."
            else -> "Not known (no internet?)."
        }, Ic.check, trailing = {
            Btn(if (test == true) "Confirm" else "Confirm…", { Beta.confirm(ctx) }, kind = if (test == true) BtnKind.Primary else BtnKind.Ghost)
        })
        SettingRow("Something is wrong in this version?", "GitHub opens with the version and the phone already written.", Ic.info, trailing = {
            Btn("Report a bug", { Beta.reportBug(ctx) }, kind = BtnKind.Ghost)
        })
        Spacer(Modifier.height(8.dp))
        Txt("New functions in test", Type.t1, look.ink)
        val off by Td.prefs.betaOff.state.collectAsStateWithLifecycle()
        if (Beta.features.isEmpty()) Txt("None in this version.", Type.t2, look.muted)
        for (f in Beta.features) ToggleRow(f.title, f.text, f.key !in off, Ic.bolt) {
            Td.prefs.betaOff.value = if (it) off - f.key else off + f.key
        }
        Spacer(Modifier.height(8.dp))
        ToggleRow("Beta test", "Turned off: the app stays on this version and waits for the next confirmed one (never goes back, so nothing is lost).", true, Ic.refresh) {
            if (!it) { Td.prefs.betaMode.value = false; m.say("Beta test off") }
        }
    }
}

// ---------------- Help ----------------

private val helpTopics = listOf(
    "Écouter ta musique" to "Onglet Library : tous les morceaux du téléphone, par titre, artiste, album ou dossier. Touche un morceau pour le lancer. En bas, la mini-barre : glisse vers le haut pour ouvrir le lecteur.",
    "Trouver et télécharger" to "Onglet Explore ou la loupe : cherche un morceau, un artiste ou un album. Le bouton de téléchargement le garde sur le téléphone, pour l'écouter sans internet. Onglet Import : une playlist Spotify ou YouTube entière.",
    "Playlists et favoris" to "Le cœur garde un morceau dans tes favoris. Appui long sur un morceau, puis « Add to a playlist ». Tes playlists sont dans Library (première catégorie).",
    "Paroles et karaoké" to "Dans le lecteur, glisse la pochette vers le haut (ou deux appuis) pour les paroles. Le karaoké est dans le menu ⋮ du morceau en cours : « Karaoke » baisse la voix.",
    "Radios" to "Onglet Explore, puis « iRadio » en haut : plus de 50 000 radios gratuites en direct. Le cœur garde une radio en favori.",
    "En voiture" to "Tunedrift marche avec Android Auto. Il y a aussi un mode voiture avec de gros boutons : bouton ⊞ en haut de l'accueil, puis « Car mode ».",
    "Mises à jour" to "L'appli cherche toute seule une nouvelle version (Réglages → About). Après une mise à jour, une petite fenêtre dit ce qui a changé. Ta bibliothèque, tes playlists et tes réglages restent.",
    "Sauvegarde" to "Réglages → Storage → Backup : une sauvegarde est faite chaque jour. « Save a backup » la garde dans un fichier, « Restore » la remet.",
    "Un problème ?" to "Réglages → About → « Report a bug » : GitHub s'ouvre avec ta version et ton téléphone déjà écrits, il reste à dire ce qui s'est passé.",
)

@Composable
private fun HelpSection(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(-1) }
    Panel(title = "Help") {
        helpTopics.forEachIndexed { i, (q, a) ->
            SettingRow(q, null, Ic.info, onClick = { open = if (open == i) -1 else i })
            if (open == i) Txt(a, Type.t2, look.muted, Modifier.padding(start = 52.dp, end = 4.dp, bottom = 8.dp), maxLines = 12)
        }
    }
    Panel(title = "Gestures") {
        Txt("Mini player: swipe up to open, left or right for the next or previous song.\nCover: swipe left or right for the next or previous song, up for the lyrics, down to close the player; one tap for the next song, two taps for the lyrics.\nA long press on a song opens its menu.", Type.t2, look.muted, maxLines = 10)
    }
    if (!Td.isPlay) Panel {
        SettingRow("Still stuck?", "Tell the developer what happened.", Ic.info, trailing = {
            Btn("Report a bug", { Beta.reportBug(ctx) }, kind = BtnKind.Ghost)
        })
    }
}
