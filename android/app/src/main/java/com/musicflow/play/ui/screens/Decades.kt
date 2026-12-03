package com.musicflow.play.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.online.Eras
import com.musicflow.play.online.Online
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/** Explore → Mixes: a row of the decades, from the 30s to the 2020s. */
@Composable
fun DecadesRow(m: AppModel) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(Eras.DECADES, key = { "dec:" + it.year }) { d -> DecadeTile(d) { m.go(Route.Era(d.year)) } }
    }
}

@Composable
private fun DecadeTile(d: Eras.Decade, onClick: () -> Unit) {
    val c = Color(d.color)
    Box(
        Modifier.size(width = 112.dp, height = 112.dp).clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(c, c.copy(alpha = .55f), Color(0xFF1A1030))))
            .press(onClick, scaleTo = .95f).padding(12.dp),
    ) {
        Txt(d.label, Type.t1.copy(fontSize = 30.sp, fontWeight = FontWeight.Black), Color.White, Modifier.align(Alignment.BottomStart))
        Txt("${Eras.kindsOf(d).size} styles", Type.t2, Color.White.copy(alpha = .8f), Modifier.align(Alignment.TopStart))
    }
}

/**
 * A decade: its kinds of music (several can be chosen at once: "80s + Funk + Disco"), a country or language, the
 * sources and the order, then the playlists and long mixes found. "Play all" and "Shuffle" play the songs of the
 * first playlists; a playlist opens with its songs (play, add, download); a long mix plays at once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EraScreen(m: AppModel, r: Route.Era) {
    val look = LocalTd.current
    val d = Eras.decade(r.year) ?: Eras.DECADES.first()
    val kinds = remember(d) { Eras.kindsOf(d) }
    var chosen by remember { mutableStateOf(r.kind?.let { k -> kinds.filter { it.id == k } } ?: emptyList()) }
    var lang by remember { mutableStateOf(Eras.LANGS[0]) }
    var sort by remember { mutableStateOf("popular") }
    val spotify = remember { com.musicflow.play.online.SpotifyAccount.connected() }
    var sources by remember { mutableStateOf(setOf("deezer", "youtube", "spotify")) }
    var found by remember { mutableStateOf<List<Eras.Found>?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(d, chosen, lang, sort, sources, reload) {
        found = null; error = ""
        found = try { Eras.find(d, chosen, lang, sort, sources) } catch (e: Exception) { error = e.message ?: "No connection."; emptyList() }
        if (found.isNullOrEmpty() && error.isEmpty()) error = "Nothing found. Try another style or “All”."
    }
    val title = d.title + if (chosen.isEmpty()) "" else " · " + chosen.joinToString(" + ") { it.label }

    fun playAll(shuffle: Boolean) {
        val list = found ?: return
        m.say(if (shuffle) "Shuffling $title…" else "Playing $title…")
        scope.launch {
            val songs = try { Eras.playAll(list) } catch (e: Exception) { emptyList() }
            if (songs.isEmpty()) m.say("Nothing to play now (no connection?)")
            else { Preview.stop(); Td.player.play(songs, 0, shuffle = shuffle) }
        }
    }
    fun open(f: Eras.Found) {
        if (f.mix) { Preview.stop(); Td.player.play(listOf(f.asTrack().asSong())); m.say("“${f.title}”") }
        else m.go(Route.WebList(f.link, f.title, f.cover))
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Head("Decades", d.title, if (chosen.isEmpty()) "The hits, or choose one or more styles" else chosen.joinToString(" + ") { it.label }, Modifier.weight(1f))
                IconBtn(Ic.refresh, { Eras.forget(); reload++ })
            }
        }
        // The other decades, one tap away.
        item {
            LazyRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Eras.DECADES, key = { "d:" + it.year }) { x -> Chip(x.label, x.year == d.year, { if (x.year != d.year) { m.back(); m.go(Route.Era(x.year)) } }) }
            }
        }
        item { Section("Styles") }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Hits", chosen.isEmpty(), { chosen = emptyList() }, icon = Ic.wave)
                for (k in kinds.drop(1)) Chip(k.label, k in chosen, { chosen = if (k in chosen) chosen - k else chosen + k })
            }
        }
        item {
            Txt("Country or language", Type.t2, look.muted, Modifier.padding(top = 14.dp, bottom = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in Eras.LANGS) Chip(l.label, l == lang, { lang = l })
            }
            Txt("Order and sources", Type.t2, look.muted, Modifier.padding(top = 14.dp, bottom = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in Eras.SORTS) Chip(label, sort == id, { sort = id })
                for ((id, label) in listOf("deezer" to "Deezer", "youtube" to "YouTube", "spotify" to "Spotify")) {
                    if (id == "spotify" && !spotify) continue
                    if (id == "youtube" && !Online.supported) continue
                    Chip(label, id in sources, { sources = if (id in sources && sources.size > 1) sources - id else sources + id })
                }
            }
        }
        item {
            Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Btn("Play all", { playAll(false) }, icon = Ic.play, kind = BtnKind.Primary, enabled = !found.isNullOrEmpty())
                Btn("Shuffle", { playAll(true) }, icon = Ic.shuffle, enabled = !found.isNullOrEmpty())
            }
        }
        val list = found
        when {
            list == null -> item { Txt("Looking on Deezer, YouTube" + (if (spotify) " and Spotify" else "") + "…", Type.body, look.muted, Modifier.padding(vertical = 20.dp)) }
            list.isEmpty() -> item { Empty(Ic.wave, error) }
            else -> {
                val mixes = list.filter { it.mix }
                val lists = list.filter { !it.mix }
                if (lists.isNotEmpty()) item { Section("Playlists") }
                items(lists, key = { "l:" + it.link }) { f -> FoundRow(f, { open(f) }, { addFound(m, f, true) }) }
                if (mixes.isNotEmpty()) item { Section("Non-stop mixes") }
                items(mixes, key = { "x:" + it.link }) { f -> FoundRow(f, { open(f) }, { addFound(m, f, true) }) }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
private fun FoundRow(f: Eras.Found, onClick: () -> Unit, onDownload: () -> Unit) {
    val look = LocalTd.current
    Row(Modifier.fillMaxWidth().press(onClick, scaleTo = .98f).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box {
            Art(null, 60.dp, shape = RoundedCornerShape(12.dp), icon = if (f.mix) Ic.wave else Ic.list, url = f.cover)
            Box(Modifier.align(Alignment.BottomStart).padding(3.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = .7f)).padding(horizontal = 4.dp, vertical = 1.dp)) {
                Txt(when (f.source) { "deezer" -> "DZ"; "spotify" -> "SP"; else -> "YT" }, Type.t2.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), Color.White)
            }
        }
        Column(Modifier.weight(1f)) {
            Txt(f.title, Type.t1.copy(fontWeight = FontWeight.Bold), maxLines = 2)
            Txt(if (f.mix) "Mix · ${f.line}" else f.line, Type.t2, look.muted, Modifier.padding(top = 2.dp))
        }
        if (Online.supported) IconBtn(Ic.download, onDownload, plain = true)
        Box(Modifier.width(2.dp))
    }
}

/** Adds a playlist found to the library (it follows its source) or downloads it; a long mix downloads as one song. */
private fun addFound(m: AppModel, f: Eras.Found, download: Boolean) {
    m.scope.launch {
        try {
            if (f.mix) {
                Online.download(listOf(f.asTrack().toOnline()))
                m.say("Downloading “${f.title}”")
                return@launch
            }
            m.say("Adding “${f.title}”…")
            val p = com.musicflow.play.online.Importer.preview(f.link)
            val (id, _) = com.musicflow.play.online.Importer.start(p.copy(cover = p.cover.ifEmpty { f.cover }), p.name, download)
            m.say(if (download) "“${p.name}” added, downloading" else "“${p.name}” added to your playlists")
            m.go(Route.Playlist(id))
        } catch (e: Exception) { m.say(e.message ?: "It could not be added.") }
    }
}

/** A playlist found online by its link (Deezer, YouTube, Spotify): its songs, play, add to the library, download. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebListScreen(m: AppModel, r: Route.WebList) {
    val look = LocalTd.current
    val ps by Td.player.state.collectAsStateWithLifecycle()
    var songs by remember { mutableStateOf<List<com.musicflow.play.data.Song>?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(r.link) {
        songs = try { Eras.songs(Eras.Found("", r.title, "", r.cover, 0, r.link)) } catch (e: Exception) { error = e.message ?: "No connection."; emptyList() }
    }
    val list = songs.orEmpty()
    val f = Eras.Found(if ("deezer" in r.link) "deezer" else if ("spotify" in r.link) "spotify" else "youtube", r.title, "", r.cover, list.size, r.link)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Art(null, 132.dp, shape = RoundedCornerShape(look.radius), icon = Ic.list, url = r.cover)
                Head(f.sourceName, r.title, if (songs == null) "…" else "${list.size} songs", Modifier.weight(1f))
            }
        }
        if (list.isNotEmpty()) item {
            FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Online.supported) {
                    Btn("Play", { Preview.stop(); Td.player.play(list) }, icon = Ic.play, kind = BtnKind.Primary)
                    Btn("Shuffle", { Preview.stop(); Td.player.play(list, 0, shuffle = true) }, icon = Ic.shuffle)
                    Btn("Add to my library", { addFound(m, f, false) }, icon = Ic.plus)
                    Btn("Download all", { addFound(m, f, true) }, icon = Ic.download)
                } else Btn("Add to my library", { addFound(m, f, false) }, icon = Ic.plus, kind = BtnKind.Primary)
            }
        }
        if (songs == null) item { Txt("Loading…", Type.body, look.muted, Modifier.padding(vertical = 20.dp)) }
        if (error.isNotEmpty()) item { Empty(Ic.wave, "Could not load this playlist. $error") }
        items(list.indices.toList(), key = { "s:$it" }) { i ->
            val s = list[i]
            com.musicflow.play.ui.SongRow(s, s.uri == ps.uri, ps.playing, { if (Online.supported) { Preview.stop(); Td.player.play(list, i) } }, {})
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}
