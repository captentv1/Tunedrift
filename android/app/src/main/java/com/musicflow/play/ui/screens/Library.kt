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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.SongRow
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTotal
import com.musicflow.play.ui.glass
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

private val TABS = listOf("songs" to "Songs", "artists" to "Artists", "albums" to "Albums", "folders" to "Folders", "genres" to "Genres", "favorites" to "Favorites")
private val SORTS = listOf("title" to "Title", "artist" to "Artist", "album" to "Album", "added" to "Date added", "plays" to "Most played", "length" to "Length")

fun sortSongs(list: List<Song>, by: String): List<Song> = when (by) {
    "artist" -> list.sortedWith(compareBy({ Library.fold(it.artist) }, { Library.fold(it.album) }, { it.trackNo }))
    "album" -> list.sortedWith(compareBy({ Library.fold(it.album) }, { it.trackNo }, { Library.fold(it.title) }))
    "added" -> list.sortedByDescending { it.dateAdded }
    "plays" -> list.sortedByDescending { it.playCount }
    "length" -> list.sortedByDescending { it.durationMs }
    else -> list.sortedBy { Library.fold(it.title) }
}

@Composable
fun LibraryScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val tab by Td.prefs.libraryTab.state.collectAsStateWithLifecycle()
    val sort by Td.prefs.songSort.state.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()

    @Composable
    fun Tabs() {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            items(TABS) { (id, name) -> Chip(name, tab == id, { Td.prefs.libraryTab.value = id }) }
        }
    }

    when (tab) {
        "artists", "albums" -> {
            val wide = tab == "albums"
            LazyVerticalGrid(GridCells.Adaptive(if (wide) 150.dp else 128.dp), Modifier.fillMaxSize(), contentPadding = contentPadding(),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) { Column { Tabs(); Head("Library", if (wide) "Albums" else "Artists", if (wide) plural(lib.albums.size, "album") else plural(lib.artists.size, "artist")) } }
                if (wide) items(lib.albums, key = { it.key }) { a ->
                    Card(a.title, a.artist + if (a.year > 0) " · ${a.year}" else "", a.songs.firstOrNull(), { m.go(Route.Album(a.key)) }, { Td.player.play(a.songs) }, width = 400.dp)
                } else items(lib.artists, key = { it.key }) { a ->
                    Card(a.name, plural(a.songs.size, "song"), a.cover, { m.go(Route.Artist(a.key)) }, { Td.player.play(a.songs, 0, true) }, round = true, icon = Ic.person, width = 400.dp)
                }
            }
        }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
            item { Tabs() }
            when (tab) {
                "folders" -> folderPage(m, lib.folders.path, lib, ps.uri, ps.playing, showTabsHead = true)
                "genres" -> {
                    val genres = lib.songs.groupBy { it.genre.ifBlank { "Other" } }.toList().sortedByDescending { it.second.size }
                    item { Head("Library", "Genres", plural(genres.size, "genre")) }
                    items(genres, key = { it.first }) { (g, songs) ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(look, RoundedCornerShape(18.dp)).press({ m.go(Route.Genre(g)) }, scaleTo = .98f).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            com.musicflow.play.ui.Art(songs.firstOrNull(), 48.dp)
                            Column(Modifier.weight(1f)) { Txt(g, Type.t1); Txt(plural(songs.size, "song"), Type.t2, look.muted) }
                            IconBtn(Ic.play, { Td.player.play(songs, 0, true) }, size = 38.dp)
                        }
                    }
                }
                else -> {
                    val favs = tab == "favorites"
                    val list = remember(lib, sort, favs) { sortSongs(if (favs) lib.favorites else lib.songs, sort) }
                    item {
                        Head("Library", if (favs) "Favorites" else "Songs", "${plural(list.size, "song")} · ${fmtTotal(list.sumOf { it.durationMs })}")
                        PlayBar(list, m, sort = true)
                    }
                    if (list.isEmpty()) item { Empty(if (favs) Ic.heart else Ic.note, if (favs) "Tap the heart of a song to keep it here." else "No songs.") }
                    items(list, key = { it.uri }) { s ->
                        SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(list, list.indexOf(s)) }, { m.menu(s) })
                    }
                }
            }
        }
    }
}

/** Play, shuffle, and the sort menu. */
@Composable
fun PlayBar(list: List<Song>, m: AppModel, sort: Boolean = false, extra: @Composable () -> Unit = {}) {
    val cur by Td.prefs.songSort.state.collectAsStateWithLifecycle()
    Column {
        Row(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("Play", { Td.player.play(list) }, icon = Ic.play, kind = BtnKind.Primary, big = true, enabled = list.isNotEmpty())
            Btn("Shuffle", { Td.player.play(list, 0, true) }, icon = Ic.shuffle, enabled = list.isNotEmpty())
            extra()
        }
        if (sort) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 10.dp)) {
            items(SORTS) { (id, name) -> Chip(name, cur == id, { Td.prefs.songSort.value = id }) }
        }
    }
}

/** A folder: its subfolders, then its songs. */
fun LazyListScope.folderPage(m: AppModel, path: String, lib: Library, current: String, playing: Boolean, showTabsHead: Boolean = false) {
    val node = lib.folders.find(path) ?: lib.folders
    item {
        Head(if (showTabsHead) "Folders" else "Folder", node.name.ifEmpty { "Folders" }, "${plural(node.folders.size, "folder")} · ${plural(node.total, "song")}")
        PlayBar(node.allSongs(), m)
    }
    items(node.folders, key = { "f:" + it.path }) { f ->
        val look = LocalTdHolder.look()
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(look, RoundedCornerShape(18.dp)).press({ m.go(Route.Folder(f.path)) }, scaleTo = .98f).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).glass(look, RoundedCornerShape(12.dp), fill = look.t2), contentAlignment = Alignment.Center) { Ico(Ic.folder, look.accent, 22.dp) }
            Column(Modifier.weight(1f)) {
                Txt(f.name, Type.t1)
                Txt(listOfNotNull(if (f.folders.isNotEmpty()) plural(f.folders.size, "folder") else null, plural(f.total, "song")).joinToString(" · "), Type.t2, look.muted)
            }
            IconBtn(Ic.play, { Td.player.play(f.allSongs()) }, size = 38.dp)
        }
    }
    if (node.folders.isNotEmpty() && node.songs.isNotEmpty()) item { Spacer(Modifier.height(10.dp)) }
    items(node.songs, key = { it.uri }) { s ->
        SongRow(s, s.uri == current, playing, { Td.player.play(node.songs, node.songs.indexOf(s)) }, { m.menu(s) })
    }
}

/** LocalTd from a non-composable builder (inside items { } the composable scope is available). */
object LocalTdHolder {
    @Composable
    fun look() = LocalTd.current
}
