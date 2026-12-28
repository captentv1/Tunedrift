package com.musicflow.play.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.ui.screens.HomeScreen
import com.musicflow.play.ui.screens.ImportScreen
import com.musicflow.play.ui.screens.LibraryScreen
import com.musicflow.play.ui.screens.ListScreen
import com.musicflow.play.ui.screens.NowPlaying
import com.musicflow.play.ui.screens.PlaylistsScreen
import com.musicflow.play.ui.screens.SearchScreen
import com.musicflow.play.ui.screens.SettingsScreen
import com.musicflow.play.ui.screens.SoundSheet
import com.musicflow.play.ui.screens.ToolsSheet
import com.musicflow.play.ui.screens.PlayerMoreSheet
import com.musicflow.play.ui.theme.Backdrop
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Pulse
import com.musicflow.play.ui.theme.Style
import com.musicflow.play.ui.theme.Type
import com.musicflow.play.ui.theme.rememberPulse
import kotlin.math.abs
import kotlin.math.roundToInt

/** Bottom space taken by the bars, for the lists to scroll under them. */
val BAR_SPACE = 168.dp

@Composable
fun AppUi(m: AppModel) {
    val look = LocalTd.current
    val pulse = rememberPulse()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    androidx.compose.runtime.CompositionLocalProvider(com.musicflow.play.ui.theme.LocalPulse provides pulse) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 760.dp
        // Under the open player the background is not seen: it stops moving (the player has its own).
        Backdrop(pulse, still = m.nowOpen)
        Row(Modifier.fillMaxSize()) {
            if (wide) SideNav(m)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TopBar(m, wide)
                Box(Modifier.weight(1f)) {
                    // The categories of one tab (Library | Playlists, Music | iRadio) switch without the page animation.
                    AnimatedContent(m.route, contentKey = { hubKey(it) }, transitionSpec = {
                        if (look.animations) (fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 24 }) togetherWith fadeOut(tween(120))
                        else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    }, label = "page") { r -> Page(m, r) }
                }
            }
        }
        // Bars
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = if (wide) 260.dp else 0.dp)) {
            if (ps.uri.isNotEmpty()) MiniPlayer(m, pulse)
            if (!wide) BottomNav(m)
            else Spacer(Modifier.navigationBarsPadding().height(10.dp))
        }
        // Player screen
        AnimatedVisibility(m.nowOpen, enter = slideInVertically(tween(320)) { it }, exit = slideOutVertically(tween(260)) { it }) {
            NowPlaying(m)
        }
        AnimatedVisibility(m.carMode, enter = fadeIn(), exit = fadeOut()) { com.musicflow.play.ui.screens.CarMode(m) }
        Sheet(m.soundOpen, { m.soundOpen = false }) { SoundSheet(m) }
        Overlays(m)
        SendSheet(m)
        CastSheet(m)
        Sheet(m.toolsOpen, { m.toolsOpen = false }) { ToolsSheet(m) }
        Sheet(m.playerMore, { m.playerMore = false }) { PlayerMoreSheet(m) }
        VideoView(m)
    }
    }
    BackHandler(m.toolsOpen || m.playerMore || m.videoOpen || m.castOpen || m.nowOpen || m.carMode || m.stack.size > 1 || m.route != Route.Home || m.soundOpen) { m.back() }
    // A song the player could not read: said once, with the reason (it is also in Settings → Playback).
    val problem by com.musicflow.play.PlaybackService.lastProblem.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(problem) { if (problem.isNotEmpty()) m.say("Playback problem, skipped past it · $problem") }
    // A radio of iRadio that could not be played: said simply, once.
    val radioProblem by com.musicflow.play.PlaybackService.radioProblem.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(radioProblem) {
        if (radioProblem.isNotEmpty()) { m.say(radioProblem); com.musicflow.play.PlaybackService.radioProblem.value = "" }
    }
}

private fun hubKey(r: Route): Any = when (r) {
    Route.Library, Route.Playlists -> "library"
    Route.Explore, Route.Radio -> "explore"
    else -> r
}

@Composable
private fun Page(m: AppModel, r: Route) {
    when (r) {
        Route.Home -> HomeScreen(m)
        // Library and Playlists are one tab: a row of categories stays at the top.
        Route.Library, Route.Playlists -> LibraryHub(m, r)
        Route.Import -> ImportScreen(m)
        Route.Search -> SearchScreen(m)
        is Route.Settings -> SettingsScreen(m, r.section)
        Route.Stats -> com.musicflow.play.ui.screens.StatsScreen(m)
        Route.Duplicates -> com.musicflow.play.ui.screens.DuplicatesScreen(m)
        Route.Health -> com.musicflow.play.ui.screens.HealthScreen(m)
        // Explore and iRadio are one tab: "Music | iRadio" stays at the top.
        Route.Explore, Route.Radio -> ExploreHub(m, r)
        is Route.WebArtist -> com.musicflow.play.ui.screens.WebArtistScreen(m, r)
        is Route.WebAlbum -> com.musicflow.play.ui.screens.WebAlbumScreen(m, r)
        is Route.WebPlaylist -> com.musicflow.play.ui.screens.WebPlaylistScreen(m, r)
        is Route.Era -> com.musicflow.play.ui.screens.EraScreen(m, r)
        is Route.WebList -> com.musicflow.play.ui.screens.WebListScreen(m, r)
        else -> ListScreen(m, r)
    }
}

/**
 * The categories of the Library tab, pinned above the list: everything on one page, the playlists that are yours, the
 * ones of Spotify and YouTube (GitHub version, which imports), then the library's own views. Each thing has one place.
 */
private val LIB_CATS = listOf("all" to "All", "playlists" to "My playlists") +
    (if (Td.isPlay) emptyList() else listOf("spotify" to "Spotify", "youtube" to "YouTube")) + listOf(
    "songs" to "Songs", "artists" to "Artists", "albums" to "Albums", "favorites" to "Favorites", "folders" to "Folders", "genres" to "Genres")

private val SOURCE_TABS = setOf("spotify", "youtube")

@Composable
private fun LibraryHub(m: AppModel, r: Route) {
    val tab by Td.prefs.libraryTab.state.collectAsStateWithLifecycle()
    // "mine": the old tab "My playlists" (3.6.4 to 3.9), now the same page as Playlists.
    val mine = r == Route.Playlists || tab == "mine"
    val cur = if (mine) "playlists" else tab
    Column(Modifier.fillMaxSize()) {
        CatRow(LIB_CATS, cur) { id ->
            if (id == "playlists") m.tab(Route.Playlists)
            else { Td.prefs.libraryTab.value = id; if (r != Route.Library) m.tab(Route.Library) }
        }
        Box(Modifier.weight(1f)) {
            if (mine) PlaylistsScreen(m)
            else if (tab == "all") com.musicflow.play.ui.screens.AllLibraryScreen(m)
            else if (tab in SOURCE_TABS && !Td.isPlay) com.musicflow.play.ui.screens.SourcePlaylistsScreen(m, tab)
            else LibraryScreen(m)
        }
    }
}

@Composable
private fun ExploreHub(m: AppModel, r: Route) {
    Column(Modifier.fillMaxSize()) {
        CatRow(listOf("music" to "Music", "radio" to "iRadio"), if (r == Route.Radio) "radio" else "music") { id ->
            m.tab(if (id == "radio") Route.Radio else Route.Explore)
        }
        Box(Modifier.weight(1f)) {
            if (r == Route.Radio) com.musicflow.play.ui.screens.RadioScreen(m) else com.musicflow.play.ui.screens.ExploreScreen(m)
        }
    }
}

/** A row of category chips that stays put while the page scrolls under it. */
@Composable
private fun CatRow(cats: List<Pair<String, String>>, on: String, pick: (String) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 10.dp),
    ) {
        items(cats.size, key = { cats[it].first }) { i -> val (id, name) = cats[i]; Chip(name, on == id, { pick(id) }) }
    }
}

@Composable
fun Wordmark(modifier: Modifier = Modifier, pulse: Pulse? = null) {
    val look = LocalTd.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        androidx.compose.material3.Text(buildAnnotatedString {
            append("TUNE")
            withStyle(SpanStyle(fontWeight = FontWeight.Light, color = look.muted)) { append("DRIFT") }
        }, style = Type.wordmark, color = look.ink)
        val s = 1f + (pulse?.kick ?: 0f) * .6f
        Box(Modifier.size(7.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(CircleShape).background(look.accent))
    }
}

@Composable
private fun TopBar(m: AppModel, wide: Boolean) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (m.stack.size > 1) IconBtn(Ic.back, { m.back() })
        if (!wide) Wordmark(Modifier.padding(start = 4.dp).press({ m.tab(Route.Home) }))
        Spacer(Modifier.weight(1f))
        // DJ mode is on the home screen (shortcuts) and in the tools: the bar keeps only search and settings.
        IconBtn(Ic.search, { m.go(Route.Search) }, on = m.route == Route.Search)
        IconBtn(Ic.gear, { m.go(Route.Settings()) }, on = m.route is Route.Settings)
    }
}

private data class Tab(val route: Route, val name: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private fun tabs(): List<Tab> = buildList {
    // Four tabs, like the big music apps. Playlists are inside Library, iRadio inside Explore.
    add(Tab(Route.Home, "Home", Ic.home))
    add(Tab(Route.Explore, "Explore", Ic.wave))
    add(Tab(Route.Library, "Library", Ic.library))
    if (!Td.isPlay) add(Tab(Route.Import, "Import", Ic.download)) else add(Tab(Route.Search, "Search", Ic.search))
}

private fun tabOf(r: Route): Route = when (r) {
    is Route.Artist, is Route.Album, is Route.Folder, is Route.Smart, is Route.Genre, Route.Stats, Route.Duplicates, Route.Health -> Route.Library
    is Route.WebArtist, is Route.WebAlbum, is Route.WebPlaylist, is Route.Era, is Route.WebList, Route.Radio -> Route.Explore
    is Route.Playlist, Route.Playlists -> Route.Library
    else -> r
}

@Composable
private fun BottomNav(m: AppModel) {
    val look = LocalTd.current
    val active = tabOf(m.route)
    val classic = look.style == Style.CLASSIC
    val shape = if (classic) RoundedCornerShape(0.dp) else RoundedCornerShape(look.radius + 4.dp)
    Row(
        Modifier.fillMaxWidth()
            .then(if (classic) Modifier else Modifier.padding(horizontal = 10.dp).padding(bottom = 10.dp))
            .then(if (classic) Modifier.glass(look, shape, strong = true) else Modifier.glass(look, shape, fill = if (look.dark) look.p.menu.copy(alpha = .72f) else Color.White.copy(alpha = .70f)))
            .navigationBarsPadding()
            .height(64.dp).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (t in tabs()) {
            val on = active == t.route
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(if (classic) 14.dp else 20.dp))
                    .then(if (on) Modifier.background(look.t2) else Modifier)
                    .press({ m.tab(t.route) }),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Ico(t.icon, if (on) look.accent else look.muted, 21.dp)
                Spacer(Modifier.height(3.dp))
                Txt(t.name, Type.t2.copy(fontSize = androidx.compose.ui.unit.TextUnit(10.5f, androidx.compose.ui.unit.TextUnitType.Sp), fontWeight = FontWeight.Bold), if (on) look.accent else look.muted)
            }
        }
    }
}

@Composable
private fun SideNav(m: AppModel) {
    val look = LocalTd.current
    val active = tabOf(m.route)
    Column(
        Modifier.width(248.dp).fillMaxHeight().statusBarsPadding().padding(12.dp).glass(look, look.shapeLg).padding(horizontal = 12.dp, vertical = 18.dp)
    ) {
        Wordmark(Modifier.padding(start = 8.dp, bottom = 18.dp))
        val items = tabs().let { base -> base + (if (base.none { it.route == Route.Search }) listOf(Tab(Route.Search, "Search", Ic.search)) else emptyList()) } +
            Tab(Route.Settings(), "Settings", Ic.gear)
        for (t in items) {
            val on = active == t.route || (t.route is Route.Settings && active is Route.Settings)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).then(if (on) Modifier.background(look.t2) else Modifier)
                    .press({ m.tab(t.route) }, scaleTo = .97f).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Ico(t.icon, if (on) look.accent else look.muted)
                Txt(t.name, Type.button, if (on) look.ink else look.muted)
            }
        }
        Spacer(Modifier.weight(1f))
        if (Td.prefs.djShow.state.collectAsStateWithLifecycle().value) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(look.accentBrush).press({ m.openDj(null, 0) }).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) { Ico(Ic.dj, Color.White); Txt("DJ mode", Type.button, Color.White) }
    }
}

/** The floating bar of the song playing: tap to open the player, swipe up to open, left/right for next/previous. */
@Composable
private fun MiniPlayer(m: AppModel, pulse: Pulse) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val song = lib.byUri[ps.uri]
    var progress by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(ps.uri, ps.playing) {
        while (true) {
            progress = if (ps.durationMs > 0) Td.player.position.toFloat() / ps.durationMs else 0f
            kotlinx.coroutines.delay(if (ps.playing) 250 else 1000)
        }
    }
    val classic = look.style == Style.CLASSIC
    val shape = if (classic) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp) else RoundedCornerShape(look.radius)
    // The glow follows the music in the drawing only: the bar is not rebuilt at every frame.
    val playing = ps.playing
    Box(
        Modifier.fillMaxWidth()
            .then(if (classic) Modifier else Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp))
            .offset { IntOffset(drag.roundToInt(), 0) }
            .glass(look, shape, fill = if (classic) null else if (look.dark) look.p.menu.copy(alpha = .95f) else Color.White.copy(alpha = .93f))
            .drawBehind {
                val glow = if (playing) pulse.bass else 0f
                if (look.reactive && glow > 0.01f) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(look.accent.copy(alpha = .22f * glow), Color.Transparent)))
                drawRect(look.accent, Offset(0f, size.height - 3.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * progress.coerceIn(0f, 1f), 3.dp.toPx()))
            }
            .pointerInput(Unit) {
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = { total = Offset.Zero },
                    onDragEnd = {
                        when {
                            total.y < -60 && abs(total.y) > abs(total.x) -> m.nowOpen = true
                            total.x < -120 -> Td.player.next()
                            total.x > 120 -> Td.player.previous()
                        }
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                ) { ch, d -> ch.consume(); total += d; if (abs(total.x) > abs(total.y)) drag = total.x * .5f }
            }
            .press({ m.nowOpen = true }, scaleTo = .985f)
            .height(64.dp)
            .padding(horizontal = 8.dp),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val radio = song == null && com.musicflow.play.player.Items.isRadio(Td.player.currentItem()?.takeIf { it.mediaId == ps.uri })
            Art(song, 46.dp, shape = RoundedCornerShape(12.dp), icon = if (radio) Ic.radio else Ic.note, stream = ps.uri)
            Column(Modifier.weight(1f)) {
                Txt(song?.title ?: com.musicflow.play.PlaybackService.title.ifEmpty { if (ps.uri.isEmpty()) "Nothing playing" else "…" }, Type.t1)
                Txt(song?.artist ?: com.musicflow.play.PlaybackService.artist.ifEmpty { if (ps.uri.isEmpty()) "Pick a song" else "" }, Type.t2, look.muted, Modifier.padding(top = 2.dp))
            }
            if (song != null) IconBtn(if (song.favorite) Ic.heartFilled else Ic.heart, { Td.repo.toggleFavorite(song.uri) }, plain = true, size = 38.dp, tint = if (song.favorite) look.p.fav else look.muted)
            Box(
                Modifier.size(46.dp).loadingRing(ps.buffering && ps.playing, look.accent).clip(CircleShape).background(look.accentBrush).press({ Td.player.toggle() }),
                contentAlignment = Alignment.Center,
            ) { Ico(if (ps.playing) Ic.pause else Ic.play, look.onAccent, 22.dp) }
            if (!radio) IconBtn(Ic.next, { Td.player.next() }, plain = true, size = 38.dp)
        }
    }
}

@Composable
fun contentPadding(extraTop: Dp = 0.dp): PaddingValues {
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(start = 18.dp, end = 18.dp, top = extraTop, bottom = BAR_SPACE + nav)
}
