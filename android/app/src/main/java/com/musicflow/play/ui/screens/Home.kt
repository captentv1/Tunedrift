package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.MenuItem
import com.musicflow.play.ui.glass
import com.musicflow.play.ui.press
import java.util.Calendar

/** The filters of the home screen, like the big music apps: everything, or one kind of thing. */
private val HOME_FILTERS = listOf("all" to "All", "mixes" to "Mixes", "recent" to "Recent", "playlists" to "Playlists", "artists" to "Artists")

@Composable
fun HomeScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val loaded by Td.repo.loaded.collectAsStateWithLifecycle()
    val djShow by Td.prefs.djShow.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("all") }
    fun show(k: String) = filter == "all" || filter == k
    val hello = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; in 18..22 -> "Good evening"; else -> "Good night" }
    }
    // Worked out once per change of the library, not at every song or every frame.
    val daily = remember(lists) { lists.filter { com.musicflow.play.online.DailyMix.isDaily(it.row.source) && it.entries.isNotEmpty() }.sortedBy { it.row.source } }
    val today = remember(lib) {
        if (lib.songs.isEmpty()) null else {
            // Song of the day: a song of the library, a new one each day.
            val c = Calendar.getInstance()
            val pool = lib.songs.filter { it.rating >= 3 || it.favorite || it.playCount > 0 }.ifEmpty { lib.songs }
            pool[((c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)) * 7919 % pool.size + pool.size) % pool.size]
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item(key = "hello") {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(hello, Type.h1)
                    Txt(if (lib.songs.isEmpty()) "Your music, on your phone." else "${plural(lib.songs.size, "song")} · ${plural(lib.artists.size, "artist")} · ${plural(lib.albums.size, "album")}",
                        Type.body, look.muted, Modifier.padding(top = 4.dp))
                }
                // All the tools in one button: stats, party, check-up, duplicates, one folder, DJ, car mode.
                IconBtn(Ic.grid, { m.toolsOpen = true })
            }
        }
        // What the paired computer plays now, with its controls (as with Spotify Connect).
        item(key = "pc-remote") { PcNowCard() }
        if (lib.songs.isEmpty()) {
            item {
                Empty(Ic.note, if (loaded) "No songs yet. Copy music into the Music or Download folder of the phone, or allow access to your music." else "Reading your music…") {
                    Btn("Read my music again", { Td.repo.scanNow() }, icon = Ic.refresh, kind = BtnKind.Primary)
                }
            }
            return@LazyColumn
        }
        item(key = "filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 14.dp)) {
                items(HOME_FILTERS, key = { it.first }) { (id, name) -> Chip(name, filter == id, { filter = id }) }
            }
        }
        // Shortcuts: a compact grid of two columns, like the big music apps (cover on the left, name on the right).
        if (filter == "all") item(key = "quick") {
            val ps by Td.player.state.collectAsStateWithLifecycle()
            val quick = buildList<@Composable (Modifier) -> Unit> {
                add { md -> Quick("Shuffle everything", null, Ic.shuffle, md, accent = true) { Td.player.play(lib.songs, 0, true) } }
                add { md -> Quick("Favorites · ${lib.favorites.size + webFavs.size}", lib.favorites.firstOrNull(), Ic.heartFilled, md) { m.go(Route.Smart("favorites")) } }
                today?.let { t -> add { md -> Quick("Song of the day", t, Ic.star, md) { Td.player.play(listOf(t)) } } }
                // Continue listening: the last song, where it stopped.
                if (ps.uri.isNotEmpty() && !ps.playing) add { md -> Quick("Continue listening", lib.byUri[ps.uri], Ic.play, md) { Td.player.toggle() } }
                else add { md -> Quick("Explore", null, Ic.wave, md) { m.tab(Route.Explore) } }
                add { md -> Quick("Most played", lib.mostPlayed.firstOrNull(), Ic.chart, md) { m.go(Route.Smart("top")) } }
                add { md -> Quick("Recently added", lib.recentlyAdded.firstOrNull(), Ic.plus, md) { m.go(Route.Smart("recent")) } }
                add { md -> Quick("Never played", null, Ic.star, md) { m.go(Route.Smart("never")) } }
                if (djShow) add { md -> Quick("DJ mode", null, Ic.dj, md) { m.openDj(null, 0) } }
                else add { md -> Quick("Your stats", null, Ic.chart, md) { m.go(Route.Stats) } }
            }
            Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pair in quick.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { it(Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        // Smart mixes made from what you listen to: one row of chips (the tools are in the ⊞ button).
        if (show("mixes")) {
            val chips = buildList<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>> {
                if (lib.onRepeat.isNotEmpty()) add(Triple("On repeat · ${lib.onRepeat.size}", Ic.repeat) { m.go(Route.Smart("repeat")) })
                if (lib.favorites.size > 1) add(Triple("Favorites mix", Ic.shuffle) { m.go(Route.Smart("favmix")) })
                if (lib.topRated.isNotEmpty()) add(Triple("Best rated · ${lib.topRated.size}", Ic.star) { m.go(Route.Smart("rated")) })
                if (lib.forgotten.isNotEmpty()) add(Triple("Forgotten gems · ${lib.forgotten.size}", Ic.heart) { m.go(Route.Smart("forgotten")) })
                if (lib.addedThisMonth.isNotEmpty()) add(Triple("Added this month · ${lib.addedThisMonth.size}", Ic.plus) { m.go(Route.Smart("month")) })
            }
            if (chips.isNotEmpty()) {
                item(key = "made") { Section("Made for you") }
                item(key = "madeRow") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chips, key = { it.first }) { (name, icon, go) -> Chip(name, false, go, icon = icon) }
                    }
                }
            }
            // Daily mixes: made again each morning from what you listen to.
            if (daily.isNotEmpty()) {
                item(key = "dailyHead") { Section("Your daily mixes") }
                item(key = "daily") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(daily, key = { "daily" + it.id }) { p ->
                            val all = if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs
                            Card(p.name.substringAfter("· "), plural(all.size, "song"), p.songs.firstOrNull(), { m.go(Route.Playlist(p.id)) }, { Td.player.play(all) },
                                icon = Ic.wave, mosaic = p.songs.take(4), url = p.entries.firstOrNull { it.remote != null }?.remote?.cover.orEmpty())
                        }
                    }
                }
            }
        }
        if (show("recent")) {
            if (lib.recentlyPlayed.isNotEmpty()) {
                item(key = "playedHead") { Section("Played lately", more = { m.go(Route.Smart("played")) }) }
                item(key = "played") { SongShelf(lib.recentlyPlayed.take(20)) { i -> Td.player.play(lib.recentlyPlayed, i) } }
            }
            item(key = "addedHead") { Section("Recently added", more = { m.go(Route.Smart("recent")) }) }
            item(key = "added") {
                val albums = remember(lib) { lib.recentlyAdded.map { it.albumKey }.distinct().mapNotNull { lib.album(it) }.take(16) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(end = 8.dp)) {
                    items(albums, key = { it.key }) { a ->
                        Card(a.title, a.artist, a.songs.firstOrNull(), { m.go(Route.Album(a.key)) }, { Td.player.play(a.songs) })
                    }
                }
            }
        }
        if (show("playlists") && lists.isNotEmpty()) {
            item(key = "listsHead") { Section("Your playlists", more = { m.tab(Route.Playlists) }) }
            item(key = "lists") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(lists, key = { it.id }) { p ->
                        Card(p.name, plural(p.entries.size, "song"), p.songs.firstOrNull(), { m.go(Route.Playlist(p.id)) }, { Td.player.play(if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs) }, icon = Ic.list,
                            mosaic = if (p.singleCover(p.dynamic)) emptyList() else p.songs.take(4), url = p.shownCover(p.dynamic))
                    }
                }
            }
        }
        if (show("artists")) {
            item(key = "artistsHead") { Section("Artists", more = { Td.prefs.libraryTab.value = "artists"; m.tab(Route.Library) }) }
            item(key = "artists") {
                val top = remember(lib) { lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } * 4 + a.songs.size }.take(16) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(top, key = { it.key }) { a ->
                        Card(a.name, plural(a.songs.size, "song"), a.cover, { m.go(Route.Artist(a.key)) }, { Td.player.play(a.songs, 0, true) }, round = true, icon = Ic.person, width = 132.dp)
                    }
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(10.dp)) }
    }
}

/** A shortcut of the home grid: small cover (or icon) on the left, the name on the right, one line high. */
@Composable
private fun Quick(title: String, song: Song?, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, accent: Boolean = false, onClick: () -> Unit) {
    val look = LocalTd.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.height(56.dp).clip(shape)
            .then(if (accent) Modifier.background(look.accentBrush) else Modifier.glass(look, shape))
            .press(onClick, scaleTo = .97f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (song != null) Art(song, 56.dp, shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
        else Box(Modifier.size(56.dp).background(if (accent) Color.White.copy(alpha = .18f) else look.t2), contentAlignment = Alignment.Center) {
            Ico(icon, if (accent) Color.White else look.accent, 22.dp)
        }
        Txt(title, Type.t1.copy(fontWeight = FontWeight.Bold), if (accent) Color.White else look.ink, Modifier.padding(horizontal = 10.dp).weight(1f), maxLines = 2)
    }
}

/** The tools of the home screen, in one sheet: they were a row of buttons on the home screen. */
@Composable
fun ToolsSheet(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val djShow by Td.prefs.djShow.state.collectAsStateWithLifecycle()
    fun close() { m.toolsOpen = false }
    Txt("Tools", Type.h2, look.ink, Modifier.padding(start = 10.dp, bottom = 6.dp))
    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
        MenuItem(Ic.chart, "Your stats") { close(); m.go(Route.Stats) }
        if (djShow) MenuItem(Ic.dj, "DJ mode") { close(); m.openDj(null, 0) }
        MenuItem(Ic.send, "Party mode") { close(); m.openParty() }
        MenuItem(Ic.send, "Play on your computer") { close(); m.openToPc() }
        MenuItem(Ic.car, "Car mode") { close(); m.carMode = true }
        MenuItem(Ic.check, "Library check-up") { close(); m.go(Route.Health) }
        MenuItem(Ic.album, if (lib.duplicates.isEmpty()) "Duplicates" else "Duplicates · ${lib.duplicates.size}") { close(); m.go(Route.Duplicates) }
        // All the songs into one folder (Settings → Storage).
        MenuItem(Ic.folder, "One folder") { close(); m.go(Route.Settings("storage")) }
        MenuItem(Ic.timer, "Sleep timer") { close(); m.go(Route.Settings("playback")) }
        MenuItem(Ic.gear, "Settings") { close(); m.go(Route.Settings()) }
    }
}

@Composable
fun SongShelf(songs: List<Song>, onPlay: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(songs.size) { i ->
            val s = songs[i]
            Card(s.title, s.artist, s, { onPlay(i) }, null, width = 140.dp)
        }
    }
}


/** The paired computer plays something: its song and its controls (previous, play/pause, next, volume). */
@Composable
private fun PcNowCard() {
    val look = LocalTd.current
    val o by com.musicflow.play.online.PcRemote.pc.collectAsStateWithLifecycle()
    val pc = o ?: return
    val send = { a: String -> com.musicflow.play.online.PcRemote.send(org.json.JSONObject().put("a", a)) }
    val vol = pc.optInt("vol", 100)
    Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Txt("On your computer", Type.t2, look.accent)
        Txt(pc.optString("title").ifEmpty { "Nothing playing" }, Type.t1, maxLines = 1)
        if (pc.optString("artist").isNotEmpty()) Txt(pc.optString("artist"), Type.t2, look.muted, maxLines = 1)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconBtn(Ic.prev, { send("prev") })
            IconBtn(if (pc.optBoolean("playing")) Ic.pause else Ic.play, { send("toggle") })
            IconBtn(Ic.next, { send("next") })
            // What plays on the phone goes on on the computer's speakers.
            if (com.musicflow.play.Td.player.state.value.playing) IconBtn(Ic.cast, { com.musicflow.play.online.PcRemote.moveToComputer() })
            Spacer(Modifier.weight(1f))
            Txt("Volume $vol%", Type.t2, look.muted)
            Btn("−", { com.musicflow.play.online.PcRemote.send(org.json.JSONObject().put("a", "vol").put("v", (vol - 10).coerceAtLeast(0))) })
            Btn("+", { com.musicflow.play.online.PcRemote.send(org.json.JSONObject().put("a", "vol").put("v", (vol + 10).coerceAtMost(100))) })
        }
    }
}
