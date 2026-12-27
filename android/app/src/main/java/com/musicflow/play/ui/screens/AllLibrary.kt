package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Playlist
import com.musicflow.play.data.Song
import com.musicflow.play.online.Dynamic
import com.musicflow.play.online.Online
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Prompt
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.SortButton
import com.musicflow.play.ui.SortWay
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/**
 * What a playlist is known by in the pins and in "Recent": the moment it was made, which a backup keeps (its id
 * changes when the playlists are restored on another phone).
 */
internal fun markOf(p: Playlist): String = p.row.createdAt.toString()

/** A playlist was opened: kept apart from its last change (a sync by itself does not move it up). */
internal fun markOpened(p: Playlist) { Td.prefs.sp.edit().putLong("pl_opened:${markOf(p)}", System.currentTimeMillis()).apply() }
private fun openedAt(p: Playlist): Long = maxOf(p.row.createdAt, Td.prefs.sp.getLong("pl_opened:${markOf(p)}", 0L))

/** One line (or card) of the page, whatever it is. */
private class Line(
    val key: String, val title: String, val sub: String, val song: Song? = null, val url: String = "",
    val icon: androidx.compose.ui.graphics.vector.ImageVector = Ic.list, val round: Boolean = false, val pinned: Boolean = false,
    val mosaic: List<Song> = emptyList(), val open: () -> Unit, val play: (() -> Unit)? = null, val menu: (() -> Unit)? = null,
)

private val ALL_SORTS = listOf(SortWay("recent", "Recent", ascFirst = false), SortWay("added", "Date added", ascFirst = false), SortWay("name", "Name"))

/**
 * Library › All: one page for everything, one tap to open. The favorites, the pinned playlists, then every playlist
 * (made here, or of the Spotify and YouTube accounts, added by the same tap). The search also finds artists and albums.
 */
@Composable
fun AllLibraryScreen(m: AppModel) {
    val look = LocalTd.current
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val syncing by Dynamic.syncing.collectAsStateWithLifecycle()
    val pins by Td.prefs.pinnedLists.state.collectAsStateWithLifecycle()
    val view by Td.prefs.allView.state.collectAsStateWithLifecycle()
    val sort by Td.prefs.allSort.state.collectAsStateWithLifecycle()
    val flip by Td.prefs.allSortFlip.state.collectAsStateWithLifecycle()
    val accounts = if (Td.isPlay) emptyList() else listOf(rememberAcc(m, "spotify"), rememberAcc(m, "youtube"))
    var find by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val f = Library.fold(find.trim())
    val grid = view == "grid"

    val mine = remember(lists, pins, sort, flip, f, syncing) {
        val found = if (f.isEmpty()) lists else lists.filter { Library.fold(it.name).contains(f) }
        val sorted = when (sort) {
            "added" -> found.sortedByDescending { it.row.createdAt }
            "name" -> found.sortedBy { Library.fold(it.name) }
            else -> found.map { it to openedAt(it) }.sortedByDescending { it.second }.map { it.first }
        }.let { if (flip) it.asReversed() else it }
        // The pinned ones first, in the same order.
        sorted.sortedBy { markOf(it) !in pins }.map { p ->
            val web = p.dynamic && Online.supported
            val all = if (web) p.entries.map { it.song } else p.songs
            val from = when { p.isSmart -> "Smart"; p.row.source.startsWith("spotify:") -> "Spotify"; p.row.source.startsWith("youtube:") -> "YouTube"; p.row.source.startsWith("deezer:") -> "Deezer"; else -> "Playlist" }
            Line("p${p.id}", p.name, "$from · " + if (p.id in syncing && all.isEmpty()) "reading…" else plural(all.size, "song"), p.songs.firstOrNull(), p.shownCover(web),
                if (p.isSmart) Ic.star else Ic.list, pinned = markOf(p) in pins, mosaic = p.songs.distinctBy { it.albumKey }.take(4),
                open = { m.go(Route.Playlist(p.id)) }, play = if (all.isEmpty()) null else ({ markOpened(p); Td.player.play(all) }), menu = { m.playlistMenu = p.id })
        }
    }
    // The playlists of the accounts that are not in the app yet.
    val inApp = remember(lists) { lists.mapTo(HashSet()) { it.row.source } }
    val others = accounts.flatMap { st -> st.shown.orEmpty().filter { st.sp.source(it.id) !in inApp && (f.isEmpty() || Library.fold(it.name).contains(f)) }.map { l ->
        Line("${st.sp.prefix}${l.id}", l.name, st.sp.service + " · " + if (st.adding == l.id) "adding…" else if (l.count >= 0) plural(l.count, "song") else "in your account",
            url = l.image, icon = if (l.liked) Ic.heart else Ic.list, open = { st.tap(l, lists) })
    } }
    val favorites = remember(lib, webFavs) { lib.favorites + webFavs }
    val fav = if (f.isEmpty() || "favorites".contains(f)) listOf(Line("fav", "Favorites", "Pinned · " + plural(favorites.size, "song"), icon = Ic.heartFilled, pinned = true,
        open = { m.go(Route.Smart("favorites")) }, play = if (favorites.isEmpty()) null else ({ Td.player.play(favorites) }))) else emptyList()
    val found = remember(lib, f) {
        if (f.isEmpty()) emptyList() else lib.artists.filter { Library.fold(it.name).contains(f) }.take(15).map { a ->
            Line("r${a.key}", a.name, "Artist · " + plural(a.songs.size, "song"), a.cover, icon = Ic.person, round = true, open = { m.go(Route.Artist(a.key)) }, play = { Td.player.play(a.songs, 0, true) })
        } + lib.albums.filter { Library.fold(it.title + " " + it.artist).contains(f) }.take(15).map { a ->
            Line("a${a.key}", a.title, "Album · ${a.artist}", a.songs.firstOrNull(), icon = Ic.album, open = { m.go(Route.Album(a.key)) }, play = { Td.player.play(a.songs) })
        }
    }
    val all = fav + mine + others + found

    LazyVerticalGrid(if (grid) GridCells.Adaptive(104.dp) else GridCells.Adaptive(320.dp), Modifier.fillMaxSize(), contentPadding = contentPadding(),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(if (grid) 14.dp else 2.dp)) {
        item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Head(null, "Your Library", null, Modifier.weight(1f))
                    IconBtn(if (grid) Ic.list else Ic.grid, { Td.prefs.allView.value = if (grid) "list" else "grid" })
                    Box {
                        IconBtn(Ic.plus, { adding = true })
                        DropdownMenu(expanded = adding, onDismissRequest = { adding = false }) {
                            @Composable fun way(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, go: () -> Unit) =
                                DropdownMenuItem(text = { Txt(text, Type.t1) }, leadingIcon = { Ico(icon, look.accent, 18.dp) }, onClick = { adding = false; go() })
                            way("New playlist", Ic.plus) { m.prompt = Prompt("New playlist", "", "Create", "Name") { name -> m.scope.launch { val id = Td.repo.createPlaylist(name); Td.repo.ready(id); m.go(Route.Playlist(id)) } } }
                            way("Smart playlist", Ic.star) { m.smartEdit = com.musicflow.play.ui.SmartEdit(null, "", com.musicflow.play.data.SmartRules()) }
                            if (!Td.isPlay) way("Import from a link or an account", Ic.download) { m.tab(Route.Import) }
                        }
                    }
                }
                Field(find, { find = it }, "Playlists, artists, albums", icon = Ic.search)
                Row(Modifier.padding(vertical = 10.dp)) { SortButton(ALL_SORTS, sort, flip, { id, fl -> Td.prefs.allSort.value = id; Td.prefs.allSortFlip.value = fl }) }
            }
        }
        items(all, key = { it.key }, contentType = { grid }) { l -> if (grid) GridCard(l) else ListLine(l) }
        if (all.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) { Empty(Ic.search, "Nothing named “${find.trim()}” in your library.") }
        for (st in accounts) if (st.error.isNotEmpty()) item(key = "err" + st.sp.prefix, span = { GridItemSpan(maxLineSpan) }) {
            Txt("${st.sp.service}: ${st.error}", Type.t2, look.p.err, Modifier.padding(top = 8.dp), maxLines = 2)
        }
    }
}

@Composable
private fun GridCard(l: Line) = Card(l.title, l.sub, l.song, l.open, null, round = l.round, icon = l.icon, width = 400.dp, mosaic = l.mosaic, url = l.url, onLong = l.menu)

/** A line, as in the big music apps: cover, name, where it comes from; a tap opens it, ▶ plays it, a long press (or ⋮) opens its menu. */
@Composable
private fun ListLine(l: Line) {
    val look = LocalTd.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).press(l.open, l.menu, scaleTo = .985f).padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Art(l.song, 60.dp, shape = if (l.round) CircleShape else RoundedCornerShape(12.dp), icon = l.icon, url = l.url)
        Column(Modifier.weight(1f)) {
            Txt(l.title, Type.t1)
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (l.pinned) Ico(Ic.pin, look.accent, 13.dp)
                Txt(l.sub, Type.t2, look.muted)
            }
        }
        l.play?.let { IconBtn(Ic.play, it, size = 38.dp, plain = true, tint = look.accent) }
        l.menu?.let { IconBtn(Ic.more, it, size = 36.dp, plain = true, tint = look.muted) }
    }
}
