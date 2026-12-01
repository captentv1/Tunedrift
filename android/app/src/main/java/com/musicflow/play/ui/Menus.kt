package com.musicflow.play.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.media.Artwork
import com.musicflow.play.media.TagEdit
import com.musicflow.play.media.TagResult
import com.musicflow.play.media.Tags
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/** A panel that rises from the bottom over a dark veil; a tap on the veil or Back closes it. */
@Composable
fun Sheet(visible: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalTd.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(visible, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(8.dp).navigationBarsPadding().imePadding()
                    .glass(look, RoundedCornerShape(look.radius + 2.dp), strong = true)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(vertical = 10.dp, horizontal = 14.dp)
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(look.muted.copy(alpha = .4f)))
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable
fun Dialog(visible: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalTd.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        }
        AnimatedVisibility(visible, enter = scaleIn(initialScale = .92f) + fadeIn(), exit = scaleOut(targetScale = .95f) + fadeOut()) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(22.dp).imePadding()
                    .glass(look, RoundedCornerShape(look.radius), strong = true).padding(20.dp),
                content = content,
            )
        }
    }
}

@Composable
fun MenuItem(icon: ImageVector, text: String, color: Color = LocalTd.current.ink, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) { Ico(icon, color, 20.dp); Txt(text, Type.t1, color) }
}

@Composable
fun Overlays(m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    val scope = rememberCoroutineScope()

    // ---- Song menu ----
    val s = m.menuSong
    var lastSong by remember { mutableStateOf<Song?>(null) }
    if (s != null) lastSong = s
    Sheet(s != null, { m.menuSong = null }) {
        val song = lastSong ?: return@Sheet
        val lib by Td.repo.library.collectAsStateWithLifecycle()
        val live = lib.byUri[song.uri] ?: song
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(6.dp)) {
            Art(live, 52.dp)
            Column(Modifier.weight(1f)) { Txt(live.title, Type.t1); Txt(live.artist, Type.t2, look.muted) }
            IconBtn(if (live.favorite) Ic.heartFilled else Ic.heart, { Td.repo.toggleFavorite(live.uri) }, tint = if (live.favorite) look.p.fav else null)
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            fun close() { m.menuSong = null }
            MenuItem(Ic.playnext, "Play next") { Td.player.playNext(listOf(live)); m.say("Plays next"); close() }
            MenuItem(Ic.queue, "Add to queue") { Td.player.addToQueue(listOf(live)); m.say("Added to the queue"); close() }
            MenuItem(Ic.plus, "Add to a playlist") { close(); m.addTo = listOf(live) }
            val ctxMenu = m.menuContext
            if (ctxMenu?.playlistId != null) MenuItem(Ic.close, "Remove from this playlist") { Td.repo.removeFromPlaylist(ctxMenu.playlistId, live.uri); close() }
            if (ctxMenu?.queueIndex != null) MenuItem(Ic.close, "Remove from the queue") { Td.player.removeAt(ctxMenu.queueIndex); close() }
            MenuItem(Ic.person, "Go to the artist") { close(); m.go(Route.Artist(live.mainArtist.lowercase())) }
            if (live.album.isNotBlank()) MenuItem(Ic.album, "Go to the album") { close(); m.go(Route.Album(live.albumKey)) }
            MenuItem(Ic.folder, "Open the folder") { close(); m.go(Route.Folder(live.folder)) }
            if (live.uri == Td.player.state.value.uri) MenuItem(Ic.repeat, "Loop A-B") {
                close(); com.musicflow.play.player.AbLoop.startEditing(live.uri); m.nowOpen = true
                m.say("Tap A at the start and B at the end")
            }
            if (Td.prefs.djShow.state.collectAsStateWithLifecycle().value) MenuItem(Ic.dj, "Load in the DJ mode") { close(); m.openDj(live, 0) }
            MenuItem(Ic.edit, "Edit song info") { close(); m.editSong = live }
            MenuItem(Ic.up, "Share") {
                close()
                try {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(live.mime.ifEmpty { "audio/*" })
                        .putExtra(Intent.EXTRA_STREAM, Uri.parse(live.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), live.title))
                } catch (e: Exception) { m.say("No app to share with") }
            }
            MenuItem(Ic.trash, "Delete the file", look.p.err) {
                close()
                m.confirm = Confirm("Delete this song?", "“${live.title}” is deleted from the phone.", "Delete", true) {
                    val sender = Tags.deleteRequest(ctx, listOf(live.uri))
                    if (sender != null) m.askSystem(sender) { Td.repo.scanNow() }
                    else {
                        try { ctx.contentResolver.delete(Uri.parse(live.uri), null, null); java.io.File(live.path).delete() } catch (e: Exception) { }
                        Td.repo.scanNow()
                    }
                }
            }
        }
    }

    // ---- Add to a playlist ----
    val add = m.addTo
    var lastAdd by remember { mutableStateOf<List<Song>>(emptyList()) }
    if (add != null) lastAdd = add
    Sheet(add != null, { m.addTo = null }) {
        val lists by Td.repo.playlists.collectAsStateWithLifecycle()
        Txt("Add ${plural(lastAdd.size, "song")} to", Type.h2, modifier = Modifier.padding(8.dp))
        MenuItem(Ic.plus, "New playlist", look.accent) {
            val songs = lastAdd
            m.addTo = null
            m.prompt = Prompt("New playlist", "", "Create", "Name") { name ->
                scope.launch { Td.repo.createPlaylist(name, songs.map { it.uri }); m.say("Playlist “$name” created") }
            }
        }
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            for (p in lists) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                        Td.repo.addToPlaylist(p.id, lastAdd.map { it.uri }); m.addTo = null; m.say("Added to “${p.name}”")
                    }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Art(p.songs.firstOrNull(), 44.dp, icon = Ic.list)
                    Column { Txt(p.name, Type.t1); Txt(plural(p.songs.size, "song"), Type.t2, look.muted) }
                }
            }
        }
    }

    // ---- Song info editor ----
    val edit = m.editSong
    var lastEdit by remember { mutableStateOf<Song?>(null) }
    if (edit != null) lastEdit = edit
    Sheet(edit != null, { m.editSong = null }) {
        val song = lastEdit ?: return@Sheet
        TagEditor(song, m)
    }

    // ---- Dialogs ----
    val p = m.prompt
    var lastPrompt by remember { mutableStateOf<Prompt?>(null) }
    if (p != null) lastPrompt = p
    Dialog(p != null, { m.prompt = null }) {
        val pr = lastPrompt ?: return@Dialog
        var text by remember(pr) { mutableStateOf(pr.value) }
        Txt(pr.title, Type.h2)
        Spacer(Modifier.height(14.dp))
        Field(text, { text = it }, pr.hint, onDone = { m.prompt = null; pr.onOk(text.trim()) })
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Btn("Cancel", { m.prompt = null })
            Btn(pr.ok, { m.prompt = null; pr.onOk(text.trim()) }, kind = BtnKind.Primary, enabled = text.isNotBlank())
        }
    }
    val c = m.confirm
    var lastConfirm by remember { mutableStateOf<Confirm?>(null) }
    if (c != null) lastConfirm = c
    Dialog(c != null, { m.confirm = null }) {
        val cf = lastConfirm ?: return@Dialog
        Txt(cf.title, Type.h2)
        Spacer(Modifier.height(8.dp))
        Txt(cf.text, Type.body, look.muted, maxLines = 6)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Btn("Cancel", { m.confirm = null })
            Btn(cf.ok, { m.confirm = null; cf.onOk() }, kind = if (cf.danger) BtnKind.Danger else BtnKind.Primary)
        }
    }

    // ---- Toast ----
    Box(Modifier.fillMaxSize().padding(bottom = 170.dp).navigationBarsPadding(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(m.toast != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
            var last by remember { mutableStateOf("") }
            m.toast?.let { last = it }
            Box(Modifier.padding(horizontal = 24.dp).glass(look, RoundedCornerShape(50), strong = true).padding(horizontal = 18.dp, vertical = 12.dp)) {
                Txt(last, Type.t1, maxLines = 2)
            }
        }
    }

    BackHandler(m.menuSong != null || m.addTo != null || m.editSong != null || m.prompt != null || m.confirm != null) { m.back() }
}

@Composable
private fun ColumnScope.TagEditor(song: Song, m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    val scope = rememberCoroutineScope()
    var e by remember(song.uri) { mutableStateOf<TagEdit?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(song.uri) { e = Tags.read(ctx, song) }
    Txt("Song info", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Txt("Written into the file, seen by every app.", Type.t2, look.muted, Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
    val cur = e
    if (cur == null) { Txt("Reading…", Type.body, look.muted, Modifier.padding(16.dp)); return }
    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        @Composable
        fun f(label: String, v: String, set: (String) -> Unit) {
            Column { Kicker(label, Modifier.padding(start = 8.dp, bottom = 4.dp)); Field(v, set, label) }
        }
        f("Title", cur.title) { e = cur.copy(title = it) }
        f("Artist", cur.artist) { e = cur.copy(artist = it) }
        f("Album", cur.album) { e = cur.copy(album = it) }
        f("Album artist", cur.albumArtist) { e = cur.copy(albumArtist = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { f("Genre", cur.genre) { e = cur.copy(genre = it) } }
            Box(Modifier.weight(.6f)) { f("Year", cur.year) { e = cur.copy(year = it.filter { c -> c.isDigit() }.take(4)) } }
            Box(Modifier.weight(.5f)) { f("Track", cur.track) { e = cur.copy(track = it.filter { c -> c.isDigit() }.take(3)) } }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        Btn("Cancel", { m.editSong = null })
        Btn(if (busy) "Saving…" else "Save", {
            if (busy) return@Btn
            busy = true
            fun save() {
                scope.launch {
                    when (val r = Tags.write(ctx, song, e ?: cur)) {
                        is TagResult.Ok -> {
                            val ed = e ?: cur
                            Td.repo.rowOf(song.id)?.let { row ->
                                Td.repo.updateRow(row.copy(title = ed.title, artist = ed.artist, album = ed.album, albumArtist = ed.albumArtist,
                                    genre = ed.genre, year = ed.year.toIntOrNull() ?: 0, trackNo = ed.track.toIntOrNull() ?: 0))
                            }
                            Artwork.forget(song.uri)
                            busy = false; m.editSong = null; m.say("Song info saved")
                        }
                        is TagResult.NeedPermission -> m.askSystem(r.sender) { save() }
                        is TagResult.Failed -> { busy = false; m.say("Not saved: ${r.message}") }
                    }
                }
            }
            save()
        }, kind = BtnKind.Primary)
    }
}
