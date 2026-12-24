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
import androidx.compose.foundation.lazy.itemsIndexed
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

fun sortSongs(list: List<Song>, by: String): List<Song> = Library.sorted(list, by)

@Composable
fun LibraryScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val tab by Td.prefs.libraryTab.state.collectAsStateWithLifecycle()
    val sort by Td.prefs.songSort.state.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    // Worked out once per change of the library or of the sort, not at every song change of the player.
    val genresAll = remember(lib, tab) { if (tab == "genres") lib.songs.groupBy { it.genre.ifBlank { "Other" } }.toList().sortedByDescending { it.second.size } else emptyList() }
    val flip by Td.prefs.songSortFlip.state.collectAsStateWithLifecycle()
    val sorted = remember(lib, webFavs, tab, sort, flip) { sortSongs(if (tab == "favorites") lib.favorites + webFavs else lib.songs, sort).let { if (flip) it.asReversed() else it } }

    // The categories (Playlists, Songs, Artists…) are pinned above this page by the Library tab (AppUi.LibraryHub).

    when (tab) {
        "artists", "albums" -> {
            val wide = tab == "albums"
            LazyVerticalGrid(GridCells.Adaptive(if (wide) 150.dp else 128.dp), Modifier.fillMaxSize(), contentPadding = contentPadding(),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) { Column { Head("Library", if (wide) "Albums" else "Artists", if (wide) plural(lib.albums.size, "album") else plural(lib.artists.size, "artist")) } }
                if (wide) items(lib.albums, key = { it.key }) { a ->
                    Card(a.title, a.artist + if (a.year > 0) " · ${a.year}" else "", a.songs.firstOrNull(), { m.go(Route.Album(a.key)) }, { Td.player.play(a.songs) }, width = 400.dp)
                } else items(lib.artists, key = { it.key }) { a ->
                    Card(a.name, plural(a.songs.size, "song"), a.cover, { m.go(Route.Artist(a.key)) }, { Td.player.play(a.songs, 0, true) }, round = true, icon = Ic.person, width = 400.dp)
                }
            }
        }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
            when (tab) {
                "folders" -> folderPage(m, lib.folders.path, lib, ps.uri, ps.playing, showTabsHead = true)
                "genres" -> {
                    val genres = genresAll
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
                    val list = sorted
                    item {
                        Head("Library", if (favs) "Favorites" else "Songs", "${plural(list.size, "song")} · ${fmtTotal(list.sumOf { it.durationMs })}")
                        PlayBar(list, m, sort = true)
                    }
                    if (list.isEmpty()) item { Empty(if (favs) Ic.heart else Ic.note, if (favs) "Tap the heart of a song to keep it here." else "No songs.") }
                    itemsIndexed(list, key = { _, s -> s.uri }, contentType = { _, _ -> "song" }) { i, s ->
                        SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(list, i) }, { m.menu(s) })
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
            item {
                val flip by Td.prefs.songSortFlip.state.collectAsStateWithLifecycle()
                com.musicflow.play.ui.SortButton(SONG_SORTS, cur, flip, { id, f -> Td.prefs.songSort.value = id; Td.prefs.songSortFlip.value = f })
            }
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
    itemsIndexed(node.songs, key = { _, s -> s.uri }, contentType = { _, _ -> "song" }) { i, s ->
        SongRow(s, s.uri == current, playing, { Td.player.play(node.songs, i) }, { m.menu(s) })
    }
}

/** LocalTd from a non-composable builder (inside items { } the composable scope is available). */
object LocalTdHolder {
    @Composable
    fun look() = LocalTd.current
}

/** The song sorts, for the Sort button: A→Z ones go up first, the others (newest, most played…) down first. */
private val SONG_SORTS = Library.SORTS.map { (id, name) -> com.musicflow.play.ui.SortWay(id, name, id in setOf("title", "artist", "album", "genre")) }
