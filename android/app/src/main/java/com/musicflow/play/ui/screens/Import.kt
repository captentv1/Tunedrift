package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.musicflow.play.online.DlItem
import com.musicflow.play.online.ImportPreview
import com.musicflow.play.online.Importer
import com.musicflow.play.online.Online
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/** Import a playlist (Spotify, Deezer, YouTube, text), search online, and the download list. GitHub version only. */
@Composable
fun ImportScreen(m: AppModel) {
    val look = LocalTd.current
    val scope = rememberCoroutineScope()
    val dl by Online.queue.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var name by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }

    fun load() {
        if (input.isBlank() || busy) return
        busy = true; error = null; preview = null
        scope.launch {
            try {
                val p = Importer.preview(input)
                preview = p; name = p.name
            } catch (e: Exception) { error = e.message ?: "The import did not work." }
            busy = false
        }
    }

    if (!Online.supported) {
        Column(Modifier.fillMaxSize().padding(contentPadding())) {
            Head("Import", "Not in this version", "Downloads are only in the GitHub version of Tunedrift.")
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Head("Import", "Bring your playlists", "Spotify, Deezer, YouTube, YouTube Music, or a list of songs")
            Panel {
                Field(input, { input = it }, "Paste a link, or one song per line (Artist - Title)", icon = Ic.download,
                    onDone = { load() }, singleLine = false, minHeight = 96.dp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn(if (busy) "Reading…" else "Read the list", { load() }, icon = Ic.list, kind = BtnKind.Primary, enabled = !busy && input.isNotBlank())
                    Btn("Search online", { m.go(Route.Search) }, icon = Ic.search)
                }
                if (error != null) Txt(error!!, Type.t2, look.p.err, Modifier.padding(top = 10.dp), maxLines = 3)
                Spacer(Modifier.height(10.dp))
                Txt("Songs you already have are linked; the others are downloaded with tags, cover and lyrics. Importing the same link again adds the new songs.",
                    Type.t2, look.muted, maxLines = 4)
            }
        }

        preview?.let { p ->
            item {
                Section("Preview")
                Panel {
                    Txt(plural(p.tracks.size, "song"), Type.t2, look.muted)
                    Spacer(Modifier.height(8.dp))
                    Field(name, { name = it }, "Playlist name", icon = Ic.edit)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Btn("Create the playlist", {
                            val pp = p; val n = name.ifBlank { p.name }
                            preview = null; input = ""
                            scope.launch {
                                try {
                                    val (have, missing) = Importer.start(pp, n)
                                    m.say("“$n”: $have already here, $missing to download")
                                    if (missing == 0) m.go(Route.Playlists)
                                } catch (e: Exception) { m.say(e.message ?: "The import did not work.") }
                            }
                        }, icon = Ic.plus, kind = BtnKind.Primary)
                        Btn("Cancel", { preview = null })
                    }
                }
            }
            items(p.tracks.take(200), key = { "p:" + it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Art(null, 42.dp, url = t.cover)
                    Column(Modifier.weight(1f)) {
                        Txt(t.title, Type.t1)
                        Txt(listOf(t.artist, if (t.durationSec > 0) fmtTime(t.durationSec * 1000L) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                    }
                }
            }
            if (p.tracks.size > 200) item { Txt("… and ${p.tracks.size - 200} more", Type.t2, look.muted, Modifier.padding(8.dp)) }
        }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Section("Downloads", Modifier.weight(1f))
                if (dl.any { it.state == "error" || it.state == "stopped" }) IconBtn(Ic.refresh, { Online.control("retry") }, size = 38.dp, plain = true)
                if (dl.any { it.state == "queued" }) IconBtn(Ic.close, { Online.control("stop") }, size = 38.dp, plain = true)
                if (dl.any { it.state == "done" || it.state == "error" || it.state == "stopped" }) IconBtn(Ic.trash, { Online.control("clear") }, size = 38.dp, plain = true)
            }
            if (dl.isEmpty()) {
                Txt("Nothing is downloading. Import a list, or search a song online.", Type.t2, look.muted, maxLines = 3)
            } else {
                val done = dl.count { it.state == "done" }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    Chip("All ${dl.size}", filter == "all", { filter = "all" })
                    Chip("Active ${dl.count { it.state == "queued" || it.state == "working" }}", filter == "active", { filter = "active" })
                    Chip("Done $done", filter == "done", { filter = "done" })
                    Chip("Failed ${dl.count { it.state == "error" }}", filter == "error", { filter = "error" })
                }
            }
        }
        val shown = dl.filter {
            when (filter) {
                "active" -> it.state == "queued" || it.state == "working"
                "done" -> it.state == "done"
                "error" -> it.state == "error" || it.state == "stopped"
                else -> true
            }
        }.asReversed()
        items(shown, key = { "d:" + it.key }) { DlRow(it, m) }
    }
}

@Composable
private fun DlRow(d: DlItem, m: AppModel) {
    val look = LocalTd.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Art(null, 46.dp, url = d.song.cover, icon = Ic.download)
        Column(Modifier.weight(1f)) {
            Txt(d.song.title, Type.t1)
            val sub = when (d.state) {
                "queued" -> "Waiting"
                "working" -> d.msg.ifEmpty { "Downloading ${d.pct}%" }
                "done" -> d.msg.ifEmpty { "Done" }
                else -> d.msg.ifEmpty { "Failed" }
            }
            Txt(listOf(d.song.artist, sub).filter { it.isNotBlank() }.joinToString(" · "), Type.t2,
                if (d.state == "error") look.p.err else look.muted, maxLines = 2)
            if (d.state == "working") {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(look.chip)) {
                    Box(Modifier.fillMaxWidth(d.pct.coerceIn(0, 100) / 100f).fillMaxHeight().background(look.accent))
                }
            }
        }
        when (d.state) {
            "done" -> {
                val song = Td.repo.library.value.byUri[d.uri]
                if (song != null) IconBtn(Ic.play, { Td.player.play(listOf(song), 0) }, size = 38.dp)
                else Ico(Ic.check, look.accent)
            }
            "error", "stopped" -> IconBtn(Ic.refresh, { Online.control("retry", d.key) }, size = 38.dp)
            "queued" -> IconBtn(Ic.close, { Online.control("remove", d.key) }, size = 38.dp, plain = true)
            else -> Spacer(Modifier.width(38.dp))
        }
    }
}
