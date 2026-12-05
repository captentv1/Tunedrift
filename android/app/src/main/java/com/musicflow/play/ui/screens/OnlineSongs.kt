package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.data.Song
import com.musicflow.play.media.LyricsStore
import com.musicflow.play.online.Deezer
import com.musicflow.play.online.Online
import com.musicflow.play.online.RemoteTrack
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/*
 * The songs of an album or an artist found online, back from 1.x ("The whole album online", "All songs of …"):
 * every song is listed, the ones on the phone play, the others play from the internet or download one by one,
 * or all the missing ones at once with their approximate size.
 */

/** About how many MB a song of [sec] seconds takes once downloaded (about 160 kbps). */
private fun mbOf(sec: Int) = sec * 160.0 / 8 / 1024

private fun songKey(t: Deezer.Track) = Library.fold(LyricsStore.cleanTitle(t.title)).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

/** "Play all" and "Download N missing (≈ X MB)" for a list of songs found online. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnlineActions(m: AppModel, tracks: List<Deezer.Track>, lib: List<Song>, album: Deezer.Album? = null) {
    val missing = remember(tracks, lib.size) { notOwned(lib, tracks) }
    FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (Online.supported || missing.size < tracks.size) Btn("Play all", {
            Preview.stop()
            // The songs on the phone play from the phone, the others from the internet (GitHub version).
            val songs = tracks.mapNotNull { t -> inLibrary(lib, t) ?: if (Online.supported) RemoteTrack.of(t.toOnline()).asSong() else null }
            if (songs.isNotEmpty()) Td.player.play(songs)
        }, icon = Ic.play, kind = BtnKind.Primary)
        if (Online.supported && missing.isNotEmpty()) Btn("Download ${if (missing.size == tracks.size) "all ${missing.size}" else "${missing.size} missing"} (≈ ${Math.round(missing.sumOf { mbOf(it.durationSec) }).coerceAtLeast(1)} MB)", {
            Online.download(missing.map { t -> t.toOnline().let { o -> if (album != null) o.copy(album = album.title, cover = album.cover.ifEmpty { o.cover }) else o } })
            m.say("Downloading ${plural(missing.size, "song")}. They appear in your music when they are done.")
        }, icon = Ic.download)
    }
}

/** Local album page: "The whole album online", every song of the album, to play or download one by one or all. */
@Composable
fun AlbumOnline(m: AppModel, title: String, artist: String) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var album by remember(title, artist) { mutableStateOf<Deezer.Album?>(null) }
    var state by remember(title, artist) { mutableStateOf("") } // "", "loading", or an error
    Column(Modifier.fillMaxWidth()) {
        Section("The whole album online")
        val a = album
        if (a == null) {
            if (state.isNotEmpty() && state != "loading") Txt(state, Type.t2, look.muted, Modifier.padding(bottom = 8.dp, start = 4.dp), maxLines = 3)
            Btn(if (state == "loading") "Searching online…" else "Show every song of this album", {
                if (state == "loading") return@Btn
                state = "loading"
                scope.launch {
                    state = try {
                        val words = { s: String -> Library.fold(LyricsStore.cleanTitle(s)).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim() }
                        val found = Deezer.searchAlbums(title, artist)
                        val best = found.firstOrNull { words(it.title) == words(title) } ?: found.firstOrNull { words(it.title).startsWith(words(title)) } ?: found.firstOrNull()
                        if (best == null) "This album was not found online."
                        else { album = WebCache.get("album:${best.id}") { Deezer.album(best.id) }; "" }
                    } catch (e: Exception) { "The online search did not work. Check the connection, then try again." }
                }
            }, icon = Ic.album, enabled = state != "loading")
        } else {
            Txt(listOf(a.title, a.artist, a.year, plural(a.tracks.size, "song")).filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted, Modifier.padding(bottom = 8.dp, start = 4.dp))
            OnlineActions(m, a.tracks, lib.songs, a)
            a.tracks.distinctBy { it.id }.forEach { t -> WebTrackRow(m, t, lib.songs, rank = t.trackNo, list = a.tracks) }
        }
    }
}

/**
 * Every song of an artist found online: their popular songs, then each album and single (tap one to see its songs),
 * and "Download all their songs". [id] when the artist is already known online, else found by [name]. [showTop]: the
 * popular songs too (the online artist page already shows them).
 */
@Composable
fun ArtistOnline(m: AppModel, name: String, id: Long = 0L, open: Boolean = false, showTop: Boolean = true) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var top by remember(name, id) { mutableStateOf<List<Deezer.Track>?>(null) }
    var albums by remember(name, id) { mutableStateOf<List<Deezer.Album>>(emptyList()) }
    var state by remember(name, id) { mutableStateOf("") }
    val opened = remember(name, id) { mutableStateMapOf<Long, Deezer.Album?>() } // null while it loads
    var everything by remember(name, id) { mutableStateOf(false) }

    fun load() {
        if (state == "loading") return
        state = "loading"
        scope.launch {
            state = try {
                val aid = if (id > 0) id else WebCache.get("byname:$name") { listOfNotNull(Deezer.artistByName(name)) }.firstOrNull()?.id
                if (aid == null) "“$name” was not found online."
                else {
                    albums = try { WebCache.get("albums:$aid") { Deezer.albums(aid) } } catch (e: Exception) { emptyList() }
                    top = WebCache.get("top50:$aid") { Deezer.topTracks(aid, 50) }
                    ""
                }
            } catch (e: Exception) { "The online search did not work. Check the connection, then try again." }
        }
    }
    if (open && top == null && state.isEmpty()) androidx.compose.runtime.LaunchedEffect(name, id) { load() }

    /** Every song of every album and single, each song once, then "Download N songs (≈ X MB)?". */
    fun downloadEverything() {
        if (everything) return
        everything = true
        m.say("Looking for all the songs of $name…")
        scope.launch {
            try {
                val all = coroutineScope {
                    albums.map { al -> async { try { WebCache.get("album:${al.id}") { Deezer.album(al.id) } } catch (e: Exception) { null } } }.awaitAll()
                }.filterNotNull()
                // Albums first (the oldest version of a song is kept once), then the popular songs that are on none.
                val seen = HashSet<String>()
                val songs = ArrayList<Pair<Deezer.Track, Deezer.Album?>>()
                for (al in all.sortedBy { if (it.type == "album") 0 else 1 }) for (t in al.tracks) if (seen.add(songKey(t))) songs.add(t to al)
                for (t in top.orEmpty()) if (seen.add(songKey(t))) songs.add(t to null)
                val missing = songs.filter { inLibrary(lib.songs, it.first) == null }
                if (missing.isEmpty()) m.say("You already have all the songs of $name")
                else m.confirm = Confirm("Download all the songs of $name?",
                    "${plural(missing.size, "song")} that are not on your phone (of ${songs.size}), about ${Math.round(missing.sumOf { mbOf(it.first.durationSec) })} MB.",
                    "Download", false) {
                    Online.download(missing.map { (t, al) -> t.toOnline().let { o -> if (al != null) o.copy(album = al.title, cover = al.cover.ifEmpty { o.cover }) else o } })
                    m.say("Downloading ${plural(missing.size, "song")} of $name")
                }
            } catch (e: Exception) { m.say(e.message ?: "It did not work.") }
            everything = false
        }
    }

    Column(Modifier.fillMaxWidth()) {
        val t = top
        if (t == null) {
            Section("All the songs of $name online")
            if (state.isNotEmpty() && state != "loading") Txt(state, Type.t2, look.muted, Modifier.padding(bottom = 8.dp, start = 4.dp), maxLines = 3)
            Btn(if (state == "loading") "Searching online…" else "Show all the songs of $name", { load() }, icon = Ic.note, enabled = state != "loading")
            return@Column
        }
        if (Online.supported && albums.isNotEmpty()) Btn(if (everything) "Looking for all their songs…" else "Download all the songs of $name", { downloadEverything() },
            Modifier.padding(top = 18.dp), icon = Ic.download, kind = BtnKind.Primary, enabled = !everything)
        if (showTop && t.isNotEmpty()) {
            Section("Popular songs online")
            OnlineActions(m, t, lib.songs)
            t.distinctBy { it.id }.forEachIndexed { i, x -> WebTrackRow(m, x, lib.songs, rank = i + 1, list = t) }
        }
        if (albums.isNotEmpty()) {
            Section("Every album and single")
            Txt("Tap one to see its songs.", Type.t2, look.muted, Modifier.padding(bottom = 6.dp, start = 4.dp))
            albums.distinctBy { it.id }.forEach { al ->
                val isOpen = opened.containsKey(al.id)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).press({
                        if (isOpen) opened.remove(al.id)
                        else {
                            opened[al.id] = null
                            scope.launch {
                                val full = try { WebCache.get("album:${al.id}") { Deezer.album(al.id) } } catch (e: Exception) { null }
                                if (full == null) { opened.remove(al.id); m.say("This album could not be loaded.") }
                                else if (opened.containsKey(al.id)) opened[al.id] = full
                            }
                        }
                    }).padding(vertical = 6.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Art(null, 52.dp, icon = Ic.album, url = al.cover)
                    Column(Modifier.weight(1f)) {
                        Txt(al.title, Type.t1)
                        Txt(listOf(typeName(al.type), al.year).filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                    }
                    Ico(if (isOpen) Ic.up else Ic.down, look.muted)
                }
                if (isOpen) {
                    val full = opened[al.id]
                    Column(Modifier.padding(start = 14.dp, bottom = 10.dp)) {
                        if (full == null) Txt("Loading…", Type.t2, look.muted, Modifier.padding(8.dp))
                        else {
                            OnlineActions(m, full.tracks, lib.songs, full)
                            full.tracks.distinctBy { it.id }.forEach { x -> WebTrackRow(m, x, lib.songs, rank = x.trackNo, list = full.tracks) }
                        }
                    }
                }
            }
        }
    }
}
