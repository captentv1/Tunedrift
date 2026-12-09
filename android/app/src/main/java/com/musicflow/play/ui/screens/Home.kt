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
import com.musicflow.play.ui.Tile
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import java.util.Calendar

@Composable
fun HomeScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val loaded by Td.repo.loaded.collectAsStateWithLifecycle()
    val hello = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; in 18..22 -> "Good evening"; else -> "Good night" }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Column(Modifier.padding(top = 14.dp, bottom = 18.dp)) {
                Txt(hello, Type.h1)
                Txt(if (lib.songs.isEmpty()) "Your music, on your phone." else "${plural(lib.songs.size, "song")} · ${plural(lib.artists.size, "artist")} · ${plural(lib.albums.size, "album")}",
                    Type.body, look.muted, Modifier.padding(top = 6.dp))
            }
        }
        if (lib.songs.isEmpty()) {
            item {
                Empty(Ic.note, if (loaded) "No songs yet. Copy music into the Music or Download folder of the phone, or allow access to your music." else "Reading your music…") {
                    Btn("Read my music again", { Td.repo.scanNow() }, icon = Ic.refresh, kind = BtnKind.Primary)
                }
            }
            return@LazyColumn
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Shuffle everything", plural(lib.songs.size, "song"), Ic.shuffle, { Td.player.play(lib.songs, 0, true) }, Modifier.weight(1f), big = true)
                    if (Td.prefs.djShow.state.collectAsStateWithLifecycle().value) Tile("DJ mode", "Two decks, mix", Ic.dj, { m.openDj(null, 0) }, Modifier.weight(1f), big = true)
                    else Tile("Your stats", "Top artists and songs", Ic.chart, { m.go(Route.Stats) }, Modifier.weight(1f), big = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Favorites", plural(lib.favorites.size + webFavs.size, "song"), Ic.heartFilled, { m.go(Route.Smart("favorites")) }, Modifier.weight(1f), song = lib.favorites.firstOrNull())
                    Tile("Most played", "Your top songs", Ic.chart, { m.go(Route.Smart("top")) }, Modifier.weight(1f), song = lib.mostPlayed.firstOrNull())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Song of the day: a song of the library, a new one each day.
                    val today = remember(lib) {
                        val c = Calendar.getInstance()
                        val pool = lib.songs.filter { it.rating >= 3 || it.favorite || it.playCount > 0 }.ifEmpty { lib.songs }
                        pool[((c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)) * 7919 % pool.size + pool.size) % pool.size]
                    }
                    Tile("Song of the day", today.title + " · " + today.artist, Ic.star, { Td.player.play(listOf(today)) }, Modifier.weight(1f), song = today)
                    // Continue listening: the last song, where it stopped.
                    val ps by Td.player.state.collectAsStateWithLifecycle()
                    val last = lib.recentlyPlayed.firstOrNull()
                    if (ps.uri.isNotEmpty() && !ps.playing) Tile("Continue listening", lib.byUri[ps.uri]?.title ?: "Where you stopped", Ic.play, { Td.player.toggle() }, Modifier.weight(1f), song = lib.byUri[ps.uri])
                    else Tile("Explore", "Popular now, new releases", Ic.wave, { m.tab(Route.Explore) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Recently added", "New in the library", Ic.plus, { m.go(Route.Smart("recent")) }, Modifier.weight(1f), song = lib.recentlyAdded.firstOrNull())
                    Tile("Never played", "Discover your music", Ic.star, { m.go(Route.Smart("never")) }, Modifier.weight(1f))
                }
                // Smart lists: a row of glass chips.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { com.musicflow.play.ui.Chip("Your stats", false, { m.go(Route.Stats) }, icon = Ic.chart) }
                    item { com.musicflow.play.ui.Chip("Party mode", false, { m.openParty() }, icon = Ic.send) }
                    item { com.musicflow.play.ui.Chip("Library check-up", false, { m.go(Route.Health) }, icon = Ic.check) }
                    if (lib.onRepeat.isNotEmpty()) item { com.musicflow.play.ui.Chip("On repeat · ${lib.onRepeat.size}", false, { m.go(Route.Smart("repeat")) }, icon = Ic.repeat) }
                    if (lib.favorites.size > 1) item { com.musicflow.play.ui.Chip("Favorites mix", false, { m.go(Route.Smart("favmix")) }, icon = Ic.shuffle) }
                    if (lib.topRated.isNotEmpty()) item { com.musicflow.play.ui.Chip("Best rated · ${lib.topRated.size}", false, { m.go(Route.Smart("rated")) }, icon = Ic.star) }
                    if (lib.forgotten.isNotEmpty()) item { com.musicflow.play.ui.Chip("Forgotten gems · ${lib.forgotten.size}", false, { m.go(Route.Smart("forgotten")) }, icon = Ic.heart) }
                    if (lib.addedThisMonth.isNotEmpty()) item { com.musicflow.play.ui.Chip("Added this month · ${lib.addedThisMonth.size}", false, { m.go(Route.Smart("month")) }, icon = Ic.plus) }
                    // Always there: the duplicates can be checked by hand at any time.
                    item { com.musicflow.play.ui.Chip(if (lib.duplicates.isEmpty()) "Duplicates" else "Duplicates · ${lib.duplicates.size}", false, { m.go(Route.Duplicates) }, icon = Ic.album) }
                    // All the songs into one folder (Settings → Storage).
                    item { com.musicflow.play.ui.Chip("One folder", false, { m.go(Route.Settings("storage")) }, icon = Ic.folder) }
                }
            }
        }
        // Daily mixes: made again each morning from what you listen to.
        val daily = lists.filter { com.musicflow.play.online.DailyMix.isDaily(it.row.source) && it.entries.isNotEmpty() }.sortedBy { it.row.source }
        if (daily.isNotEmpty()) {
            item { Section("Your daily mixes") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(daily, key = { "daily" + it.id }) { p ->
                        val all = if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs
                        Card(p.name.substringAfter("· "), plural(all.size, "song"), p.songs.firstOrNull(), { m.go(Route.Playlist(p.id)) }, { Td.player.play(all) },
                            icon = Ic.wave, mosaic = p.songs.take(4), url = p.entries.firstOrNull { it.remote != null }?.remote?.cover.orEmpty())
                    }
                }
            }
        }
        if (lib.recentlyPlayed.isNotEmpty()) {
            item { Section("Played lately", more = { m.go(Route.Smart("played")) }) }
            item { SongShelf(lib.recentlyPlayed.take(20)) { i -> Td.player.play(lib.recentlyPlayed, i) } }
        }
        item { Section("Recently added", more = { m.go(Route.Smart("recent")) }) }
        item {
            val albums = remember(lib) { lib.recentlyAdded.map { it.albumKey }.distinct().mapNotNull { lib.album(it) }.take(16) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(end = 8.dp)) {
                items(albums, key = { it.key }) { a ->
                    Card(a.title, a.artist, a.songs.firstOrNull(), { m.go(Route.Album(a.key)) }, { Td.player.play(a.songs) })
                }
            }
        }
        if (lists.isNotEmpty()) {
            item { Section("Your playlists", more = { m.tab(Route.Playlists) }) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(lists, key = { it.id }) { p ->
                        Card(p.name, plural(p.entries.size, "song"), p.songs.firstOrNull(), { m.go(Route.Playlist(p.id)) }, { Td.player.play(if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs) }, icon = Ic.list,
                            mosaic = if (p.singleCover(p.dynamic)) emptyList() else p.songs.take(4), url = p.shownCover(p.dynamic))
                    }
                }
            }
        }
        item { Section("Artists", more = { Td.prefs.libraryTab.value = "artists"; m.tab(Route.Library) }) }
        item {
            val top = remember(lib) { lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } * 4 + a.songs.size }.take(16) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(top, key = { it.key }) { a ->
                    Card(a.name, plural(a.songs.size, "song"), a.cover, { m.go(Route.Artist(a.key)) }, { Td.player.play(a.songs, 0, true) }, round = true, icon = Ic.person, width = 132.dp)
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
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
