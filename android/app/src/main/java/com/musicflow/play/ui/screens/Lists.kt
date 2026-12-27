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
import com.musicflow.play.ui.theme.Type
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.Chip
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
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

/** What a list page shows at its top, and its songs. */
private class ListHead {
    var kicker = ""; var title = ""; var sub = ""; var songs: List<Song> = emptyList(); var cover: Song? = null
    var numbered = false; var playlistId: Long? = null; var round = false
    var smart: com.musicflow.play.data.SmartRules? = null
    var playlist: com.musicflow.play.data.Playlist? = null
}

/** Artist, album, folder, playlist, genre and the smart lists (favorites, most played…). */
@Composable
fun ListScreen(m: AppModel, r: Route) {
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val look = LocalTd.current

    if (r is Route.Folder) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) { folderPage(m, r.path, lib, ps.uri, ps.playing) }
        return
    }

    var sendOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val syncing by com.musicflow.play.online.Dynamic.syncing.collectAsStateWithLifecycle()
    val dl by com.musicflow.play.online.Online.queue.collectAsStateWithLifecycle()
    // Worked out once per change of the songs or the playlists: no longer at every step of a download, of a sync or
    // of the player (an artist's or a genre's songs were sorted again several times a second while downloading).
    val head = remember(r, lib, lists, webFavs) { ListHead().apply {
        when (r) {
            is Route.Artist -> lib.artist(r.key)?.let { a ->
                // By album, then track (as in 1.x): the songs of an album stay together.
                kicker = "Artist"; title = a.name; songs = com.musicflow.play.data.Library.sorted(a.songs, "album"); cover = a.cover; round = true
                sub = "${plural(a.songs.size, "song")} · ${plural(a.albums.size, "album")}"
            }
            is Route.Album -> lib.album(r.key)?.let { a ->
                kicker = "Album"; title = a.title; songs = a.songs; cover = a.songs.firstOrNull(); numbered = true
                sub = listOfNotNull(a.artist, if (a.year > 0) "${a.year}" else null, plural(a.songs.size, "song"), fmtTotal(a.durationMs)).joinToString(" · ")
            }
            is Route.Playlist -> lists.firstOrNull { it.id == r.id }?.let { p ->
                playlist = p
                if (p.isSmart) {
                    kicker = "Smart playlist · updates by itself"
                    title = p.name; songs = p.songs; cover = p.songs.firstOrNull(); playlistId = p.id; smart = p.smart
                    sub = "${plural(p.songs.size, "song")} · ${fmtTotal(p.songs.sumOf { it.durationMs })}"
                } else {
                    // An imported playlist: every song in the source's order, the ones not on the phone play from the internet
                    // (GitHub version; the Play version only plays the ones on the phone).
                    val all = if (com.musicflow.play.online.Online.supported) p.entries.map { it.song } else p.songs
                    kicker = if (p.dynamic) sourceName(p.row.source) else "Playlist"; title = p.name; songs = all; cover = p.songs.firstOrNull(); playlistId = p.id
                    sub = listOfNotNull(plural(all.size, "song"), fmtTotal(all.sumOf { it.durationMs }),
                        if (p.remoteCount > 0) "${p.songs.size} on your phone" else null).joinToString(" · ")
                }
            }
            is Route.Genre -> { kicker = "Genre"; title = r.name; songs = com.musicflow.play.data.Library.sorted(lib.songs.filter { it.genre.ifBlank { "Other" } == r.name }, "artist"); cover = songs.firstOrNull(); sub = plural(songs.size, "song") }
            is Route.Smart -> {
                kicker = "Mix"
                if (r.kind == "favorites") { title = "Favorites"; songs = (lib.favorites + webFavs).sortedBy { com.musicflow.play.data.Library.fold(it.title) }; sub = plural(songs.size, "song") }
                else {
                    val mix = com.musicflow.play.data.Library.mix(r.kind) ?: com.musicflow.play.data.Library.mix("played")!!
                    title = mix.name; songs = mix.songs(lib); sub = "${mix.sub} · ${plural(songs.size, "song")}"
                }
                cover = songs.firstOrNull()
            }
            else -> {}
        }
    } }
    val kicker = head.kicker; val title = head.title; val sub = head.sub; var songs = head.songs; val cover = head.cover
    val numbered = head.numbered; val playlistId = head.playlistId; val round = head.round
    val smart = head.smart; val playlist = head.playlist

    // Reordering a playlist: the new order shows at once and is saved after each move.
    var ordering by remember(r) { mutableStateOf(false) }
    val order = remember(r) { mutableStateListOf<String>() }
    if (ordering && smart == null) {
        val uris = songs.map { it.uri }
        if (order.toSet() != uris.toSet()) { order.clear(); order.addAll(uris) }
        val byUri = songs.associateBy { it.uri }
        songs = order.mapNotNull { byUri[it] }
    }
    fun saveOrder() { playlistId?.let { Td.repo.reorderPlaylist(it, order.toList()) } }
    // How a playlist's songs are shown: its own order (as made, or as on Spotify), or sorted. Only the view changes.
    val inRaw by Td.prefs.inListSort.state.collectAsStateWithLifecycle()
    val inFlipRaw by Td.prefs.inListSortFlip.state.collectAsStateWithLifecycle()
    // The sorts of 3.6.3 (recent, az, za) read as a sort and its direction.
    val (inSort, inFlip) = when (inRaw) { "recent" -> "added" to false; "az" -> "title" to false; "za" -> "title" to true; else -> inRaw to inFlipRaw }
    val sortable = playlistId != null && smart == null
    // Worked out once, not at each change of the player or of a download (seconds of work on a long playlist).
    if (sortable && !ordering && (inSort != "custom" || inFlip)) songs = remember(head, inSort, inFlip) { when (inSort) {
        "title" -> head.songs.sortedBy { com.musicflow.play.data.Library.fold(it.title) }
        "artist" -> head.songs.sortedWith(compareBy({ com.musicflow.play.data.Library.fold(it.artist) }, { com.musicflow.play.data.Library.fold(it.title) }))
        "album" -> head.songs.sortedWith(compareBy({ com.musicflow.play.data.Library.fold(it.album) }, { it.trackNo }))
        // The playlist's order is the order the songs were added: the last added first.
        "added" -> head.songs.asReversed()
        else -> head.songs
    }.let { if (inFlip) it.asReversed() else it } }
    // Search in the list (title, artist, album): only the songs shown change, the list itself stays as it is.
    var find by remember(r) { mutableStateOf("") }
    val shown = remember(songs, find, ordering) {
        val f = com.musicflow.play.data.Library.fold(find.trim())
        if (ordering || f.isEmpty()) songs else songs.filter { com.musicflow.play.data.Library.fold(it.title + " " + it.artist + " " + it.album).contains(f) }
    }

    // The downloads by song, and the songs still to download: once per change of the queue, not once per row.
    val dlOf = remember(dl) { HashMap<String, com.musicflow.play.online.DlItem>().apply {
        for (d in dl) if (d.song.ref.isNotEmpty()) { put(d.song.ref, d); com.musicflow.play.online.Remote.parse(d.song.ref)?.let { put(it.key, d) } }
    } }
    val online = remember(songs) { songs.mapNotNull { com.musicflow.play.online.Remote.parse(it.uri) }.distinctBy { it.key } }
    val rest = remember(online, dlOf) { online.filter { t -> (dlOf[t.key] ?: dlOf[t.uri])?.state.let { it != "queued" && it != "working" } } }
    // Opened: it goes first in the Library's "Recent".
    androidx.compose.runtime.LaunchedEffect(playlist?.id) { playlist?.let { markOpened(it) } }

    // A playlist looked at for a moment: its first online songs are made ready, so Play starts at once.
    val firsts = if (playlistId != null && com.musicflow.play.online.Online.supported) shown.take(2).map { it.uri } else emptyList()
    androidx.compose.runtime.LaunchedEffect(firsts) {
        kotlinx.coroutines.delay(700)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (t in firsts.mapNotNull { com.musicflow.play.online.Remote.parse(it) }) try { com.musicflow.play.online.Remote.ready(t) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                val shape = if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(look.radius)
                Art(cover, 132.dp, Modifier.shadow(20.dp, shape, ambientColor = Color.Black.copy(alpha = .4f), spotColor = Color.Black.copy(alpha = .4f)), shape,
                    icon = if (round) Ic.person else if (playlistId != null) Ic.list else Ic.album,
                    url = playlist?.let { p -> p.shownCover(p.dynamic) }.orEmpty())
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
                // Send the playlist to an account: Spotify or YouTube (a new private playlist with the songs found there).
                // Send it: to a friend (QR code, Wi-Fi), or to an account (Spotify, YouTube).
                if (pid != null && pl != null && songs.isNotEmpty()) IconBtn(Ic.send, { sendOpen = !sendOpen }, on = sendOpen)
                // The playlist's cover: a picture, a link, or a playlist's cover found on Spotify, YouTube, Deezer.
                if (pid != null) IconBtn(Ic.album, { m.playlistCover = pid })
                val rules = smart
                if (pid != null && rules != null) {
                    IconBtn(Ic.edit, { m.smartEdit = com.musicflow.play.ui.SmartEdit(pid, title, rules) })
                    IconBtn(Ic.trash, { m.confirm = Confirm("Delete “$title”?", "The songs stay on the phone.", "Delete", true) { Td.repo.deletePlaylist(pid) { u -> m.sayUndo("“$title” deleted", u) }; m.back() } })
                    if (songs.isNotEmpty()) IconBtn(Ic.plus, { m.addTo = songs })
                } else if (pid != null) {
                    IconBtn(Ic.edit, { m.prompt = Prompt("Rename the playlist", title, "Rename", "Name") { Td.repo.renamePlaylist(pid, it) } })
                    if (songs.size > 1) IconBtn(Ic.reorder, { if (ordering) { ordering = false; m.say("Order saved") } else { order.clear(); order.addAll(songs.map { it.uri }); ordering = true } }, on = ordering)
                    IconBtn(Ic.trash, { m.confirm = Confirm("Delete “$title”?", "The songs stay on the phone.", "Delete", true) { Td.repo.deletePlaylist(pid) { u -> m.sayUndo("“$title” deleted", u) }; m.back() } })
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
        if (sortable && !ordering && songs.size > 1) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                item { com.musicflow.play.ui.SortButton(IN_LIST_SORTS, inSort, inFlip, { id, f -> Td.prefs.inListSort.value = id; Td.prefs.inListSortFlip.value = f }) }
            }
        }
        smart?.let { rules -> item { Txt(com.musicflow.play.data.Smart.describe(rules), Type.t2, look.muted, Modifier.padding(bottom = 10.dp, start = 4.dp), maxLines = 3) } }
        if (ordering && smart == null) item {
            Column(Modifier.padding(bottom = 8.dp)) {
                Txt("Move the songs with the arrows, or sort the whole playlist:", Type.t2, look.muted, Modifier.padding(start = 4.dp, bottom = 6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(com.musicflow.play.data.Library.SORTS) { (id, name) ->
                        Chip(name, false, {
                            val byUri = songs.associateBy { it.uri }
                            val sorted = com.musicflow.play.data.Library.sorted(order.mapNotNull { byUri[it] }, id).map { it.uri }
                            order.clear(); order.addAll(sorted); saveOrder()
                        })
                    }
                    item { Chip("Reverse", false, { val rev = order.reversed(); order.clear(); order.addAll(rev); saveOrder() }) }
                }
            }
        }
        if (songs.isEmpty()) item {
            Empty(Ic.note, when {
                smart != null -> "No song matches the rules yet."
                playlistId in syncing -> "Reading the songs… the first ones show in a moment."
                playlist?.dynamic == true -> "No song yet. Sync it with its source."
                playlistId != null -> "This playlist is empty. Add songs from their menu (⋮)."
                else -> "Nothing here yet."
            })
        }
        playlist?.let { pl ->
            if (pl.dynamic && com.musicflow.play.online.Online.supported) item { DynamicBar(m, pl, pl.id in syncing) }
        }
        // Some songs of the playlist still play from the internet: download all of them at once.
        if (playlistId != null && com.musicflow.play.online.Online.supported) {
            if (rest.isNotEmpty()) item(key = "rest") {
                com.musicflow.play.ui.Btn("Download the rest (${rest.size})", {
                    com.musicflow.play.online.Online.download(rest.map { it.toOnline() }, playlistId)
                    m.say("Downloading ${plural(rest.size, "song")}. They take their place in the playlist when they are done.")
                }, icon = Ic.download, modifier = Modifier.padding(bottom = 12.dp))
            }
        }
        if (sendOpen && playlist != null) item {
            val name = title
            val list = songs
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                com.musicflow.play.ui.Chip("Send to a friend", false, { sendOpen = false; m.sendSongs = name to list.filter { it.path.isNotEmpty() } }, icon = Ic.send)
                if (com.musicflow.play.online.Online.supported) com.musicflow.play.ui.Chip("Send to Spotify", false, {
                    sendOpen = false
                    m.say("Sending “$name” to Spotify…")
                    m.scope.launch {
                        try {
                            val (found, total, _) = com.musicflow.play.online.SpotifyAccount.transfer(name, list.map { it.title to it.artist })
                            m.say("“$name” is in your Spotify account: $found of $total songs found")
                        } catch (e: Exception) { m.say(e.message ?: "It could not be sent to Spotify.") }
                    }
                }, icon = Ic.send)
                if (com.musicflow.play.online.Online.supported) com.musicflow.play.ui.Chip("Send to YouTube", false, {
                    sendOpen = false
                    m.say("Sending “$name” to YouTube… (each song is looked for)")
                    m.scope.launch {
                        try {
                            val (found, total, _) = com.musicflow.play.online.YouTubeAccount.transfer(name, list.map { Triple(it.title, it.artist, (it.durationMs / 1000).toInt()) })
                            m.say("“$name” is in your YouTube account: $found of $total songs found")
                        } catch (e: Exception) { m.say(e.message ?: "It could not be sent to YouTube.") }
                    }
                }, icon = Ic.send)
            }
        }
        if (!ordering && songs.size >= 8) item {
            com.musicflow.play.ui.Field(find, { find = it }, "Search in this list", Modifier.padding(bottom = 8.dp), icon = Ic.search)
            if (find.isNotBlank() && shown.isEmpty()) Txt("No song matches “${find.trim()}”", Type.t2, look.muted, Modifier.padding(start = 4.dp, bottom = 8.dp))
        }
        itemsIndexed(shown, key = { i, s -> "$i:${s.uri}" }) { i, s ->
            val web = com.musicflow.play.online.Remote.parse(s.uri)
            if (web == null) {
                SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(shown, i) }, { m.menu(s, MenuContext(playlistId = if (smart == null) playlistId else null)) },
                    number = if (numbered) s.trackNo else null, showArt = !numbered,
                    sub = if (r is Route.Album) s.artist else null,
                    trailing = {
                        if (ordering && smart == null) Row {
                            IconBtn(Ic.up, { if (i > 0) { order.add(i - 1, order.removeAt(i)); saveOrder() } }, size = 34.dp, plain = true)
                            IconBtn(Ic.down, { if (i < order.lastIndex) { order.add(i + 1, order.removeAt(i)); saveOrder() } }, size = 34.dp, plain = true)
                        } else Txt(com.musicflow.play.ui.fmtTime(s.durationMs), Type.t2, look.muted)
                    })
            } else {
                // Not on the phone: plays from the internet; its download, and taking it out of the playlist.
                val d = dlOf[web.key] ?: dlOf[s.uri]
                SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(shown, i) }, { m.menu(s, MenuContext(playlistId = if (smart == null) playlistId else null)) }, sub = listOf(s.artist, when (d?.state) {
                    "queued" -> "Waiting to download"
                    "working" -> "Downloading ${d.pct}%"
                    "error" -> "Download failed"
                    else -> "Online"
                }).filter { it.isNotBlank() }.joinToString(" · "), trailing = {
                    if (ordering && smart == null) Row {
                        IconBtn(Ic.up, { if (i > 0) { order.add(i - 1, order.removeAt(i)); saveOrder() } }, size = 34.dp, plain = true)
                        IconBtn(Ic.down, { if (i < order.lastIndex) { order.add(i + 1, order.removeAt(i)); saveOrder() } }, size = 34.dp, plain = true)
                    } else when (d?.state) {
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
        // Every song of the artist or of the album online (as in 1.x): choose one, or download all the missing ones.
        if (r is Route.Artist && title.isNotBlank() && !unknownName(title)) item(key = "online") { ArtistOnline(m, title) }
        if (r is Route.Album && title.isNotBlank() && !unknownName(title)) item(key = "online") { AlbumOnline(m, title, lib.album(r.key)?.artist.orEmpty()) }
    }
}

/** "Unknown artist", "<unknown>"…: nothing to look for online. */
private fun unknownName(s: String) = com.musicflow.play.data.Library.fold(s).let { it.contains("unknown") || it.contains("inconnu") || it == "tunedrift" }

/** The name of where an imported playlist comes from. */
private fun sourceName(source: String) = when {
    source.startsWith("spotify:") -> if (source.startsWith("spotify:artist:")) "Spotify artist" else "Spotify playlist"
    source.startsWith("deezer:") -> "Deezer playlist"
    source.startsWith("youtube:") -> "YouTube playlist"
    source.startsWith("apple:") -> "Apple Music playlist"
    source.startsWith("soundcloud:") -> "SoundCloud playlist"
    source.startsWith("radio:") -> "Radio"
    source.startsWith("mix:") -> "Mix"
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
        val err = com.musicflow.play.online.Dynamic.lastError(p.id)
        if (!syncing && com.musicflow.play.online.Dynamic.sourceGone(p.id))
            com.musicflow.play.ui.Txt("Its source is gone (deleted or made private). Your copy is kept as it is, with all its songs; it is no longer synced by itself.",
                com.musicflow.play.ui.theme.Type.t2, look.p.err, maxLines = 4)
        else if (!syncing && err.isNotEmpty()) com.musicflow.play.ui.Txt("The last sync did not work: $err", com.musicflow.play.ui.theme.Type.t2, look.p.err, maxLines = 3)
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

/** The ways a playlist's songs can be shown ("custom": the playlist's own order, as on Spotify for an imported one). */
private val IN_LIST_SORTS = listOf(
    com.musicflow.play.ui.SortWay("custom", "Custom order"),
    com.musicflow.play.ui.SortWay("added", "Date added", ascFirst = false),
    com.musicflow.play.ui.SortWay("title", "Title"),
    com.musicflow.play.ui.SortWay("artist", "Artist"),
    com.musicflow.play.ui.SortWay("album", "Album"),
)
