package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.MenuContext
import com.musicflow.play.ui.Prompt
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.SongRow
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTotal
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd

/** Artist, album, folder, playlist, genre and the smart lists (favorites, most played…). */
@Composable
fun ListScreen(m: AppModel, r: Route) {
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val look = LocalTd.current

    if (r is Route.Folder) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) { folderPage(m, r.path, lib, ps.uri, ps.playing) }
        return
    }

    var kicker = ""; var title = ""; var sub = ""; var songs: List<Song> = emptyList(); var cover: Song? = null
    var numbered = false; var playlistId: Long? = null; var round = false
    var playlist: com.musicflow.play.data.Playlist? = null
    val syncing by com.musicflow.play.online.Dynamic.syncing.collectAsStateWithLifecycle()
    val dl by com.musicflow.play.online.Online.queue.collectAsStateWithLifecycle()
    when (r) {
        is Route.Artist -> lib.artist(r.key)?.let { a ->
            kicker = "Artist"; title = a.name; songs = a.songs; cover = a.cover; round = true
            sub = "${plural(a.songs.size, "song")} · ${plural(a.albums.size, "album")}"
        }
        is Route.Album -> lib.album(r.key)?.let { a ->
            kicker = "Album"; title = a.title; songs = a.songs; cover = a.songs.firstOrNull(); numbered = true
            sub = listOfNotNull(a.artist, if (a.year > 0) "${a.year}" else null, plural(a.songs.size, "song"), fmtTotal(a.durationMs)).joinToString(" · ")
        }
        is Route.Playlist -> lists.firstOrNull { it.id == r.id }?.let { p ->
            playlist = p
            // An imported playlist: every song in the source's order, the ones not on the phone play from the internet
            // (GitHub version; the Play version only plays the ones on the phone).
            val all = if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs
            kicker = if (p.dynamic) sourceName(p.row.source) else "Playlist"; title = p.name; songs = all; cover = p.songs.firstOrNull(); playlistId = p.id
            sub = listOfNotNull(plural(all.size, "song"), fmtTotal(all.sumOf { it.durationMs }),
                if (p.remoteCount > 0) "${p.songs.size} on your phone" else null).joinToString(" · ")
        }
        is Route.Genre -> { kicker = "Genre"; title = r.name; songs = lib.songs.filter { it.genre.ifBlank { "Other" } == r.name }; cover = songs.firstOrNull(); sub = plural(songs.size, "song") }
        is Route.Smart -> {
            kicker = "Mix"
            when (r.kind) {
                "favorites" -> { title = "Favorites"; songs = lib.favorites.sortedBy { com.musicflow.play.data.Library.fold(it.title) } }
                "top" -> { title = "Most played"; songs = lib.mostPlayed }
                "recent" -> { title = "Recently added"; songs = lib.recentlyAdded }
                "never" -> { title = "Never played"; songs = lib.neverPlayed }
                "rated" -> { title = "Best rated"; songs = lib.topRated }
                "forgotten" -> { title = "Forgotten gems"; songs = lib.forgotten }
                "month" -> { title = "Added this month"; songs = lib.addedThisMonth }
                else -> { title = "Played lately"; songs = lib.recentlyPlayed }
            }
            cover = songs.firstOrNull(); sub = plural(songs.size, "song")
        }
        else -> {}
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                val shape = if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(look.radius)
                Art(cover, 132.dp, Modifier.shadow(20.dp, shape, ambientColor = Color.Black.copy(alpha = .4f), spotColor = Color.Black.copy(alpha = .4f)), shape,
                    icon = if (round) Ic.person else if (playlistId != null) Ic.list else Ic.album,
                    url = playlist?.let { p -> if (p.dynamic || p.songs.isEmpty()) p.coverUrl else "" }.orEmpty())
                Head(kicker, title.ifEmpty { "Not found" }, sub, Modifier.weight(1f))
            }
        }
        item {
            PlayBar(songs, m) {
                val pid = playlistId
                val pl = playlist
                if (pid != null && pl != null && com.musicflow.play.online.Online.supported) {
                    // Imported playlist: sync it with its source, download what is not on the phone.
                    if (pl.dynamic) IconBtn(Ic.refresh, {
                        if (pid in syncing) return@IconBtn
                        m.say("Syncing “$title”…")
                        m.scope.launch {
                            try {
                                val res = com.musicflow.play.online.Dynamic.sync(pid)
                                m.say(if (res.added == 0 && res.removed == 0) "“$title” is up to date" else "“$title”: ${res.added} new, ${res.removed} removed")
                            } catch (e: Exception) { m.say(e.message ?: "The sync did not work.") }
                        }
                    }, on = pid in syncing)
                    if (pl.remoteCount > 0) IconBtn(Ic.download, {
                        m.scope.launch {
                            val n = com.musicflow.play.online.Dynamic.downloadMissing(pid)
                            m.say(if (n == 0) "Already downloading" else "Downloading ${plural(n, "song")} of “$title”")
                        }
                    })
                }
                if (pid != null) {
                    IconBtn(Ic.edit, { m.prompt = Prompt("Rename the playlist", title, "Rename", "Name") { Td.repo.renamePlaylist(pid, it) } })
                    IconBtn(Ic.trash, { m.confirm = Confirm("Delete “$title”?", "The songs stay on the phone.", "Delete", true) { Td.repo.deletePlaylist(pid); m.back() } })
                } else if (songs.isNotEmpty()) IconBtn(Ic.plus, { m.addTo = songs })
                // Album and artist pages: edit the info of all their songs, or fix the album with what is found online.
                if (songs.size > 1 && (r is Route.Album || r is Route.Artist)) IconBtn(Ic.edit, { m.editMany = songs })
                if (r is Route.Album && songs.isNotEmpty()) IconBtn(Ic.search, { m.fixAlbum = songs })
                // The artist online: photo, popular songs, all the albums, similar artists, follow.
                if (r is Route.Artist && title.isNotEmpty()) IconBtn(Ic.wave, {
                    m.scope.launch {
                        val a = com.musicflow.play.online.Deezer.artistByName(title)
                        if (a != null) m.go(Route.WebArtist(a.id, a.name)) else m.say("“$title” was not found online.")
                    }
                })
                if (songs.isNotEmpty() && Td.prefs.djShow.state.collectAsStateWithLifecycle().value) IconBtn(Ic.dj, { m.openDj(songs.firstOrNull { !com.musicflow.play.online.Remote.isRemote(it.uri) }, 0) })
            }
        }
        if (songs.isEmpty()) item { Empty(Ic.note, if (playlistId != null) (if (playlist?.dynamic == true) "No song yet. Sync it with its source." else "This playlist is empty. Add songs from their menu (⋮).") else "Nothing here yet.") }
        playlist?.let { pl ->
            if (pl.dynamic && com.musicflow.play.online.Online.supported) item { DynamicBar(m, pl, pl.id in syncing) }
        }
        itemsIndexed(songs, key = { i, s -> "$i:${s.uri}" }) { i, s ->
            val web = com.musicflow.play.online.Remote.parse(s.uri)
            if (web == null) {
                SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(songs, i) }, { m.menu(s, MenuContext(playlistId = playlistId)) },
                    number = if (numbered) s.trackNo else null, showArt = !numbered,
                    sub = if (r is Route.Album) s.artist else null)
            } else {
                // Not on the phone: plays from the internet; its download, and taking it out of the playlist.
                val d = dl.lastOrNull { it.song.ref.isNotEmpty() && (it.song.ref == s.uri || com.musicflow.play.online.Remote.parse(it.song.ref)?.key == web.key) }
                SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(songs, i) }, {
                    val pid = playlistId ?: return@SongRow
                    m.confirm = Confirm("Remove “${s.title}”?", "From this playlist. A sync puts it back if it is still in the source.", "Remove", true) { Td.repo.removeFromPlaylist(pid, s.uri) }
                }, sub = listOf(s.artist, when (d?.state) {
                    "queued" -> "Waiting to download"
                    "working" -> "Downloading ${d.pct}%"
                    "error" -> "Download failed"
                    else -> "Online"
                }).filter { it.isNotBlank() }.joinToString(" · "), trailing = {
                    when (d?.state) {
                        "queued", "working" -> com.musicflow.play.ui.Txt(if (d.state == "working") "${d.pct}%" else "…", com.musicflow.play.ui.theme.Type.t2, look.accent)
                        else -> IconBtn(Ic.download, {
                            val pid = playlistId
                            com.musicflow.play.online.Online.download(listOf(web.toOnline()), pid)
                            m.say("Downloading “${s.title}”")
                        }, size = 36.dp, plain = true, tint = look.muted)
                    }
                })
            }
        }
        if (r is Route.Artist) {
            val a = lib.artist(r.key)
            if (a != null && a.albums.size > 0) {
                item { Section("Albums") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(end = 8.dp)) {
                        items(a.albums, key = { it.key }) { al -> Card(al.title, if (al.year > 0) "${al.year}" else plural(al.songs.size, "song"), al.songs.firstOrNull(), { m.go(Route.Album(al.key)) }, { Td.player.play(al.songs) }) }
                    }
                }
            }
        }
    }
}

/** The name of where an imported playlist comes from. */
private fun sourceName(source: String) = when {
    source.startsWith("spotify:") -> "Spotify playlist"
    source.startsWith("deezer:") -> "Deezer playlist"
    source.startsWith("youtube:") -> "YouTube playlist"
    else -> "Playlist"
}

/** An imported playlist: when it was synced, and whether new songs are downloaded by themselves. */
@Composable
private fun DynamicBar(m: AppModel, p: com.musicflow.play.data.Playlist, syncing: Boolean) {
    val look = LocalTd.current
    var auto by androidx.compose.runtime.remember(p.id) { androidx.compose.runtime.mutableStateOf(com.musicflow.play.online.Dynamic.autoDownload(p.id)) }
    val at = com.musicflow.play.online.Dynamic.syncedAt(p.id)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        com.musicflow.play.ui.Txt(when {
            syncing -> "Syncing with its source…"
            at > 0 -> "Follows its source · synced " + ago(at)
            else -> "Follows its source"
        }, com.musicflow.play.ui.theme.Type.t2, look.muted)
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        com.musicflow.play.ui.Chip(if (auto) "New songs are downloaded" else "Download new songs", auto, {
            auto = !auto
            com.musicflow.play.online.Dynamic.setAutoDownload(p.id, auto)
            if (auto && p.remoteCount > 0) m.scope.launch { com.musicflow.play.online.Dynamic.downloadMissing(p.id) }
        }, icon = Ic.download)
    }
}

private fun ago(t: Long): String {
    val min = ((System.currentTimeMillis() - t) / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / 1440} days ago"
    }
}
