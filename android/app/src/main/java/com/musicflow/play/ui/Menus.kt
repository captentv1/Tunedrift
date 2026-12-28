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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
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
import com.musicflow.play.media.SongDetails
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
            // A song of the internet: its heart is kept by its address until it is downloaded.
            val webFavs by Td.repo.webFavorites.collectAsStateWithLifecycle()
            val isWeb = com.musicflow.play.online.Remote.isRemote(live.uri)
            val fav = if (isWeb) remember(webFavs, live.uri) { Td.repo.isWebFavorite(live.title, live.artist) } else live.favorite
            IconBtn(if (fav) Ic.heartFilled else Ic.heart, { if (isWeb) Td.repo.toggleWebFavorite(live.uri) else Td.repo.toggleFavorite(live.uri) }, tint = if (fav) look.p.fav else null)
        }
        // Rating, 1 to 5 stars (tap the same star again to remove it).
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (k in 1..5) Box(Modifier.size(36.dp).clip(RoundedCornerShape(50)).clickable { Td.repo.setRating(live.uri, if (live.rating == k) 0 else k) }, contentAlignment = Alignment.Center) {
                Ico(if (k <= live.rating) Ic.starFilled else Ic.star, if (k <= live.rating) look.p.fav else look.muted, 22.dp)
            }
            Txt(if (live.rating > 0) "${live.rating}/5" else "Rate", Type.t2, look.muted, Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            fun close() { m.menuSong = null }
            // A song that plays from the internet: everything that does not change a file works; what changes the
            // file is grey, and offers to download it first.
            val web = com.musicflow.play.online.Remote.parse(live.uri)
            fun download() {
                web ?: return
                com.musicflow.play.online.Online.download(listOf(web.toOnline()), m.menuContext?.playlistId)
                m.say("Downloading “${live.title}”")
            }
            val fileInk = if (web != null) look.muted else look.ink
            fun onFile(act: () -> Unit): () -> Unit = if (web == null) act else ({
                close()
                m.confirm = Confirm("Download it first?", "“${live.title}” plays from the internet. To change it, it must be on the phone. Download it now?", "Download", false) { download() }
            })
            if (web != null) {
                Txt("Online · not downloaded", Type.t2, look.muted, Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                if (com.musicflow.play.online.Online.supported) MenuItem(Ic.download, "Download") { download(); close() }
            }
            MenuItem(Ic.playnext, "Play next") { Td.player.playNext(listOf(live)); m.say("Plays next"); close() }
            if (com.musicflow.play.online.PcRemote.pc.value != null) MenuItem(Ic.play, "Play on your computer") {
                // The file stays on the phone: the computer plays it from here (its speakers).
                val err = com.musicflow.play.online.PcRemote.playOnComputer(listOf(live))
                m.say(err ?: "Playing “${live.title}” on your computer"); close()
            }
            MenuItem(Ic.queue, "Add to queue") { Td.player.addToQueue(listOf(live)); m.say("Added to the queue"); close() }
            MenuItem(Ic.plus, "Add to a playlist") { close(); m.addTo = listOf(live) }
            MenuItem(Ic.timer, "Listen later") { Td.repo.listenLater(listOf(live.uri)); m.say("In “Listen later”"); close() }
            val ctxMenu = m.menuContext
            if (ctxMenu?.playlistId != null) MenuItem(Ic.close, "Remove from this playlist") { Td.repo.removeFromPlaylist(ctxMenu.playlistId, live.uri) { u -> m.sayUndo("Removed from the playlist", u) }; close() }
            if (ctxMenu?.queueIndex != null) MenuItem(Ic.close, "Remove from the queue") { Td.player.removeAt(ctxMenu.queueIndex); close() }
            // Every artist of the song (up to 3), as in Tunedrift 1.x.
            val names = com.musicflow.play.data.Library.splitArtists(live.artist).take(3)
            if (names.size < 2) MenuItem(Ic.person, "Go to the artist") { close(); m.go(Route.Artist(live.mainArtist.lowercase())) }
            else for (n in names) MenuItem(Ic.person, "Go to $n") { close(); m.go(Route.Artist(n.lowercase())) }
            if (live.album.isNotBlank() && web == null) MenuItem(Ic.album, "Go to the album") { close(); m.go(Route.Album(live.albumKey)) }
            MenuItem(Ic.folder, "Open the folder", fileInk, onFile { close(); m.go(Route.Folder(live.folder)) })
            // A radio: about 50 songs like this one (Spotify's own radio with the account, otherwise Deezer's), as a
            // playlist that plays from the internet.
            if (com.musicflow.play.online.Online.supported) {
                MenuItem(Ic.wave, "Song radio") { close(); startRadio(m, live.title, live.artist, false) }
                MenuItem(Ic.person, "Artist radio") { close(); startRadio(m, live.title, live.mainArtist, true) }
            }
            if (live.uri == Td.player.state.value.uri) MenuItem(Ic.repeat, "Loop A-B") {
                close(); com.musicflow.play.player.AbLoop.startEditing(live.uri); m.nowOpen = true
                m.say("Tap A at the start and B at the end")
            }
            if (Td.prefs.djShow.state.collectAsStateWithLifecycle().value) MenuItem(Ic.dj, "Load in the DJ mode", fileInk, onFile { close(); m.openDj(live, 0) })
            MenuItem(Ic.edit, "Edit song info, cover and lyrics", fileInk, onFile { close(); m.editSong = live })
            if (live.album.isNotBlank()) MenuItem(Ic.search, "Fix the album online", fileInk, onFile { close(); m.fixAlbum = Td.repo.library.value.album(live.albumKey)?.songs ?: listOf(live) })
            MenuItem(Ic.info, "Song details") { close(); m.infoSong = live }
            MenuItem(Ic.bolt, "Set as ringtone", fileInk, onFile { close(); m.ringSong = live })
            MenuItem(Ic.close, "Hide this song", fileInk, onFile {
                close()
                m.confirm = Confirm("Hide this song?", "“${live.title}” is no longer shown in the app. The file stays on the phone. Show it again in Settings → Library → Hidden.", "Hide", false) {
                    Td.prefs.hiddenSongs.value = Td.prefs.hiddenSongs.value + live.path
                    Td.repo.scanNow()
                    m.sayUndo("“${live.title}” hidden") { Td.prefs.hiddenSongs.value = Td.prefs.hiddenSongs.value - live.path; Td.repo.scanNow() }
                }
            })
            if (live.folder.isNotBlank()) MenuItem(Ic.folder, "Hide this folder") {
                close()
                m.confirm = Confirm("Hide the folder?", "Every song in “${live.folder.trimEnd('/')}” and its subfolders is no longer shown (voice notes, recordings…). The files stay on the phone. Show it again in Settings → Library → Hidden.", "Hide", false) {
                    Td.prefs.hiddenFolders.value = Td.prefs.hiddenFolders.value + live.folder
                    Td.repo.scanNow()
                    m.sayUndo("Folder hidden") { Td.prefs.hiddenFolders.value = Td.prefs.hiddenFolders.value - live.folder; Td.repo.scanNow() }
                }
            }
            if (live.path.isNotEmpty() || web != null) MenuItem(Ic.send, "Send to a friend (QR code)", fileInk, onFile { close(); m.sendSongs = live.title to listOf(live) })
            MenuItem(Ic.up, "Share", fileInk, onFile {
                close()
                try {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(live.mime.ifEmpty { "audio/*" })
                        .putExtra(Intent.EXTRA_STREAM, Uri.parse(live.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), live.title))
                } catch (e: Exception) { m.say("No app to share with") }
            })
            if (web == null) MenuItem(Ic.trash, "Delete the file", look.p.err) {
                close()
                m.confirm = Confirm("Delete this song?", "“${live.title}” is deleted from the phone.", "Delete", true) {
                    deleteFiles(m, ctx, listOf(live))
                }
            }
        }
    }

    // ---- Song details ----
    val inf = m.infoSong
    var lastInfo by remember { mutableStateOf<Song?>(null) }
    if (inf != null) lastInfo = inf
    Sheet(inf != null, { m.infoSong = null }) {
        val song = lastInfo ?: return@Sheet
        var tech by remember(song.uri) { mutableStateOf<SongDetails.Tech?>(null) }
        LaunchedEffect(song.uri) { tech = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SongDetails.read(ctx, song) } }
        Txt("Song details", Type.h2, modifier = Modifier.padding(8.dp))
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            for ((k, v) in SongDetails.rows(song, tech)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Txt(k, Type.t2, look.muted, Modifier.width(120.dp))
                    Txt(v, Type.t2, look.ink, Modifier.weight(1f), maxLines = 4)
                }
            }
        }
    }

    // ---- Ringtone ----
    val ring = m.ringSong
    var lastRing by remember { mutableStateOf<Song?>(null) }
    if (ring != null) lastRing = ring
    Sheet(ring != null, { m.ringSong = null }) {
        val song = lastRing ?: return@Sheet
        Txt("Use “${song.title}” as", Type.h2, modifier = Modifier.padding(8.dp))
        for ((type, label) in listOf(android.media.RingtoneManager.TYPE_RINGTONE to "Ringtone", android.media.RingtoneManager.TYPE_NOTIFICATION to "Notification sound", android.media.RingtoneManager.TYPE_ALARM to "Alarm sound")) {
            MenuItem(Ic.bolt, label) {
                if (!android.provider.Settings.System.canWrite(ctx)) {
                    m.say("Allow Tunedrift to change the sounds, then choose again")
                    try { ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                } else {
                    m.ringSong = null
                    try {
                        android.media.RingtoneManager.setActualDefaultRingtoneUri(ctx, type, Uri.parse(song.uri))
                        m.say("$label set")
                    } catch (e: Exception) { m.say("Android did not allow it") }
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
            for (p in lists.filter { !it.isSmart }) {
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

    // ---- Smart playlist rules ----
    val smart = m.smartEdit
    var lastSmart by remember { mutableStateOf<SmartEdit?>(null) }
    if (smart != null) lastSmart = smart
    Sheet(smart != null, { m.smartEdit = null }) { lastSmart?.let { SmartEditor(it, m) } }

    // ---- Several songs at once ----
    val many = m.editMany
    var lastMany by remember { mutableStateOf<List<Song>>(emptyList()) }
    if (many != null) lastMany = many
    Sheet(many != null, { m.editMany = null }) { ManyEditor(lastMany, m) }

    // ---- Fix an album online ----
    val fix = m.fixAlbum
    var lastFix by remember { mutableStateOf<List<Song>>(emptyList()) }
    if (fix != null) lastFix = fix
    Sheet(fix != null, { m.fixAlbum = null }) { AlbumFixer(lastFix, m) }

    // ---- A playlist's cover ----
    val plc = m.playlistCover
    var lastPlc by remember { mutableStateOf<Long?>(null) }
    if (plc != null) lastPlc = plc
    Sheet(plc != null, { m.playlistCover = null }) { lastPlc?.let { PlaylistCoverEditor(it, m) } }

    // ---- A playlist's menu (long press on it) ----
    val plm = m.playlistMenu
    var lastPlm by remember { mutableStateOf<Long?>(null) }
    if (plm != null) lastPlm = plm
    Sheet(plm != null, { m.playlistMenu = null }) {
        val lists by Td.repo.playlists.collectAsStateWithLifecycle()
        val p = lists.firstOrNull { it.id == lastPlm } ?: return@Sheet
        val web = p.dynamic && com.musicflow.play.online.Online.supported
        val all = if (web) p.entries.map { it.song } else p.songs
        fun close() { m.playlistMenu = null }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(6.dp)) {
            Art(p.songs.firstOrNull(), 52.dp, icon = if (p.isSmart) Ic.star else Ic.list, url = p.shownCover(web))
            Column(Modifier.weight(1f)) { Txt(p.name, Type.t1); Txt(plural(all.size, "song"), Type.t2, look.muted) }
        }
        // Longer than a small screen: it scrolls under the name.
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            // On the playlist's own page (its ⋮ button), Open, Play and Shuffle are already there.
            val here = m.route == Route.Playlist(p.id)
            if (!here) MenuItem(Ic.list, "Open") { close(); m.go(Route.Playlist(p.id)) }
            if (!here && all.isNotEmpty()) {
                MenuItem(Ic.play, "Play") { close(); Td.player.play(all) }
                MenuItem(Ic.shuffle, "Shuffle") { close(); Td.player.play(all, 0, true) }
            }
            val rules = p.smart
            val pins by Td.prefs.pinnedLists.state.collectAsStateWithLifecycle()
            val mark = com.musicflow.play.ui.screens.markOf(p)
            val pinned = mark in pins
            MenuItem(Ic.pin, if (pinned) "Unpin" else "Pin to the top of the Library") { close(); Td.prefs.pinnedLists.value = if (pinned) pins - mark else pins + mark }
            if (rules != null) MenuItem(Ic.edit, "Edit the rules") { close(); m.smartEdit = SmartEdit(p.id, p.name, rules) }
            else MenuItem(Ic.edit, "Rename") { close(); m.prompt = Prompt("Rename the playlist", p.name, "Rename", "Name") { Td.repo.renamePlaylist(p.id, it) } }
            MenuItem(Ic.album, "Change the cover") { close(); m.playlistCover = p.id }
            // These two happen on the playlist's page: it opens first when the menu comes from a list.
            fun onPage(act: String) { close(); m.listAct = p.id to act; m.go(Route.Playlist(p.id)) }
            if (rules == null && all.size > 1) MenuItem(Ic.reorder, "Change the order") { onPage("order") }
            if (all.isNotEmpty()) {
                MenuItem(Ic.send, if (com.musicflow.play.online.Online.supported) "Send to a friend, Spotify or YouTube" else "Send to a friend") { onPage("send") }
                MenuItem(Ic.plus, "Add its songs to a playlist") { close(); m.addTo = all }
            }
            if (all.isNotEmpty() && Td.prefs.djShow.state.collectAsStateWithLifecycle().value) MenuItem(Ic.dj, "Open in the DJ mode") {
                close(); m.openDj(all.firstOrNull { !com.musicflow.play.online.Remote.isRemote(it.uri) }, 0)
            }
            if (web) MenuItem(Ic.refresh, "Sync now") {
                close(); m.say("Syncing “${p.name}”…")
                m.scope.launch {
                    try {
                        val r = com.musicflow.play.online.Dynamic.sync(p.id)
                        m.say(if (r.added == 0 && r.removed == 0) "“${p.name}” is up to date" else "“${p.name}”: ${r.added} new, ${r.removed} removed")
                    } catch (e: Exception) { m.say(e.message ?: "The sync did not work.") }
                }
            }
            if (com.musicflow.play.online.Online.supported && p.remoteCount > 0) MenuItem(Ic.download, "Download all") {
                close(); m.scope.launch { val n = com.musicflow.play.online.Dynamic.downloadMissing(p.id); m.say(if (n == 0) "Already downloading" else "Downloading ${plural(n, "song")} of “${p.name}”") }
            }
            MenuItem(Ic.trash, "Delete", look.p.err) {
                close()
                m.confirm = Confirm("Delete “${p.name}”?", "The songs stay on the phone.", "Delete", true) {
                    Td.repo.deletePlaylist(p.id) { u -> m.sayUndo("“${p.name}” deleted", u) }
                    if (m.route == Route.Playlist(p.id)) m.back()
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
            if (cf.other.isNotEmpty()) Btn(cf.other, { m.confirm = null; cf.onOther() }) else Btn("Cancel", { m.confirm = null })
            Btn(cf.ok, { m.confirm = null; cf.onOk() }, kind = if (cf.danger) BtnKind.Danger else BtnKind.Primary)
        }
    }

    // ---- What's new (once after an update; in beta test, confirm the version or report a bug) ----
    val nw = m.news
    var lastNews by remember { mutableStateOf<News?>(null) }
    if (nw != null) lastNews = nw
    Dialog(nw != null, { m.news = null }) {
        val n = lastNews ?: return@Dialog
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Txt(if (n.text.isEmpty()) "Test version ${n.version}" else "What's new in ${n.version}", Type.h2, maxLines = 2)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            if (n.text.isNotEmpty()) Txt(n.text, Type.t2, look.ink, maxLines = 200)
            if (n.test) Txt((if (n.text.isNotEmpty()) "\n" else "") + "Beta test: this version is only on your phone. Is everything all right? Confirm it and it goes to everyone, or report a bug.", Type.t2, look.muted, maxLines = 6)
            Txt("\nHelp: Settings → Help.", Type.t2, look.muted, maxLines = 2)
        }
        Spacer(Modifier.height(16.dp))
        if (n.test) {
            Btn("Confirm this version", { m.news = null; com.musicflow.play.Beta.confirm(ctx) }, Modifier.fillMaxWidth(), icon = Ic.check, kind = BtnKind.Primary)
            Spacer(Modifier.height(10.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Btn("Report a bug", { m.news = null; com.musicflow.play.Beta.reportBug(ctx) }, kind = BtnKind.Ghost)
            Btn("OK", { m.news = null }, kind = if (n.test) BtnKind.Normal else BtnKind.Primary)
        }
    }

    // ---- Toast ----
    Box(Modifier.fillMaxSize().padding(bottom = 170.dp).navigationBarsPadding(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(m.toast != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
            var last by remember { mutableStateOf("") }
            m.toast?.let { last = it }
            Row(Modifier.padding(horizontal = 24.dp).glass(look, RoundedCornerShape(50), strong = true).padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Txt(last, Type.t1, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                m.undo?.let { u -> Txt("Undo", Type.t1, look.accent, Modifier.padding(start = 14.dp).press({ m.undo = null; m.toast = null; u() }), weight = androidx.compose.ui.text.font.FontWeight.Bold) }
            }
        }
    }

    BackHandler(m.menuSong != null || m.addTo != null || m.editSong != null || m.prompt != null || m.confirm != null || m.news != null || m.smartEdit != null || m.playlistCover != null || m.playlistMenu != null) { m.back() }
}

@Composable
private fun ColumnScope.TagEditor(song: Song, m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    val scope = rememberCoroutineScope()
    var e by remember(song.uri) { mutableStateOf<TagEdit?>(null) }
    var busy by remember { mutableStateOf(false) }
    // A new cover: picked in the gallery (bytes) or found online (address, downloaded when saving).
    var newCover by remember(song.uri) { mutableStateOf<ByteArray?>(null) }
    var coverUrl by remember(song.uri) { mutableStateOf("") }
    var found by remember(song.uri) { mutableStateOf<List<com.musicflow.play.media.Found>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var lyricsFound by remember(song.uri) { mutableStateOf<List<com.musicflow.play.media.Lyrics>?>(null) }
    var details by remember(song.uri) { mutableStateOf(false) }
    LaunchedEffect(song.uri) { e = Tags.read(ctx, song) }
    Txt("Song info", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Txt("Written into the file, seen by every app.", Type.t2, look.muted, Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
    val cur = e
    if (cur == null) { Txt("Reading…", Type.body, look.muted, Modifier.padding(16.dp)); return }
    Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The cover: the file's, or the new one.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val picked = newCover
            if (picked != null) {
                val img = remember(picked) { try { android.graphics.BitmapFactory.decodeByteArray(picked, 0, picked.size)?.asImageBitmap() } catch (x: Exception) { null } }
                Box(Modifier.size(92.dp).clip(RoundedCornerShape(16.dp)).background(look.chip)) { if (img != null) androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            } else if (coverUrl.isNotEmpty()) Art(null, 92.dp, shape = RoundedCornerShape(16.dp), url = coverUrl)
            else Art(song, 92.dp, shape = RoundedCornerShape(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(if (newCover != null || coverUrl.isNotEmpty()) "New cover · saved with Save" else "Cover")
                Btn("Pick a picture", { m.pickImage { bytes -> newCover = bytes; coverUrl = "" } }, icon = Ic.album)
                Btn("From a link", {
                    m.prompt = Prompt("Cover from a link", "", "Use it", "https://… (a picture)") { u ->
                        if (u.startsWith("http")) { coverUrl = com.musicflow.play.media.CoverSources.bigYouTube(u); newCover = null } else m.say("Paste the address of a picture")
                    }
                }, icon = Ic.send)
                if (newCover != null || coverUrl.isNotEmpty()) Btn("Keep the old one", { newCover = null; coverUrl = "" })
            }
        }
        @Composable
        fun f(label: String, v: String, modifier: Modifier, set: (String) -> Unit) {
            Column(modifier) { Kicker(label, Modifier.padding(start = 8.dp, bottom = 4.dp)); Field(v, set, label) }
        }
        f("Title", cur.title, Modifier) { e = cur.copy(title = it) }
        f("Artist", cur.artist, Modifier) { e = cur.copy(artist = it) }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            f("Album", cur.album, Modifier.weight(1f)) { e = cur.copy(album = it) }
            Btn("Shorten", {
                val short = shortAlbum(cur.album)
                if (short == cur.album) m.say("This name has nothing to remove") else e = cur.copy(album = short)
            })
        }
        f("Album artist", cur.albumArtist, Modifier) { e = cur.copy(albumArtist = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { f("Genre", cur.genre, Modifier) { e = cur.copy(genre = it) } }
            Box(Modifier.weight(.6f)) { f("Year", cur.year, Modifier) { e = cur.copy(year = it.filter { c -> c.isDigit() }.take(4)) } }
            Box(Modifier.weight(.5f)) { f("Track", cur.track, Modifier) { e = cur.copy(track = it.filter { c -> c.isDigit() }.take(3)) } }
        }

        // Find the song online on every source (Spotify when connected, YouTube Music, iTunes, Deezer): a tap
        // fills the fields and takes its cover. The source chosen in Settings → Library comes first.
        Btn(if (searching) "Searching online…" else "Find online (cover and info)", {
            if (searching) return@Btn
            searching = true
            scope.launch {
                found = try { com.musicflow.play.media.CoverSources.all(cur.title, cur.artist, (song.durationMs / 1000).toInt(), Td.prefs.replaceSource.value) } catch (x: Exception) { m.say(x.message ?: "Not reachable"); emptyList() }
                searching = false
            }
        }, icon = Ic.search, kind = BtnKind.Primary)
        found?.let { list ->
            if (list.isEmpty()) Txt("Nothing found online. Change the title or the artist and try again.", Type.t2, look.muted, maxLines = 2)
            for (t in list.take(16)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (t.sure) look.accent.copy(alpha = .10f) else Color.Transparent).clickable {
                    scope.launch {
                        val full = com.musicflow.play.media.CoverSources.complete(t)
                        val now = e ?: cur
                        e = now.copy(title = full.title, artist = full.artist, album = full.album.ifEmpty { now.album },
                            albumArtist = full.albumArtist.ifEmpty { now.albumArtist }, genre = full.genre.ifEmpty { now.genre },
                            year = full.year.ifEmpty { now.year }, track = if (full.trackNo > 0) "${full.trackNo}" else now.track)
                        if (full.cover.isNotEmpty()) { coverUrl = full.cover; newCover = null }
                        found = null
                        m.say("Filled in from ${com.musicflow.play.media.CoverSources.label(full.source)}: check, then Save")
                    }
                }.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Art(null, 46.dp, url = t.thumb.ifEmpty { t.cover })
                    Column(Modifier.weight(1f)) {
                        Txt(t.title + if (t.sure) "  · same song" else "", Type.t1, if (t.sure) look.accent else look.ink)
                        Txt(listOf(com.musicflow.play.media.CoverSources.label(t.source), t.artist, t.album, if (t.durationSec > 0) fmtTime(t.durationSec * 1000L) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                    }
                }
            }
        }

        // Lyrics in the file: typed, pasted or found (synced) online.
        Kicker("Lyrics", Modifier.padding(start = 8.dp, top = 6.dp))
        Field(cur.lyrics.orEmpty(), { e = cur.copy(lyrics = it) }, "Lyrics (plain or [mm:ss.xx] synced)", singleLine = false, minHeight = 120.dp)
        Btn("Find synced lyrics", {
            scope.launch {
                lyricsFound = try { com.musicflow.play.media.LyricsStore.search(cur.title + " " + cur.artist, song) } catch (x: Exception) { emptyList() }
                if (lyricsFound.isNullOrEmpty()) m.say("No lyrics found online")
            }
        }, icon = Ic.lyrics)
        lyricsFound?.take(5)?.forEach { l ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (l.checked) look.accent.copy(alpha = .10f) else Color.Transparent)
                .clickable { e = (e ?: cur).copy(lyrics = l.toLrc()); lyricsFound = null }.padding(10.dp)) {
                Kicker((if (l.synced) "Synced" else "Plain") + (if (l.checked) " · same song" else "") + (if (l.forSec > 0) " · " + fmtTime(l.forSec * 1000L) else ""))
                Txt(l.forTitle + " · " + l.forArtist, Type.t1)
            }
        }

        // The file itself.
        Txt(if (details) "Hide the file details" else "File details", Type.button, look.accent, Modifier.clip(RoundedCornerShape(8.dp)).clickable { details = !details }.padding(8.dp))
        if (details) {
            val kbps = if (song.durationMs > 0) song.size * 8 / song.durationMs else 0
            val rows = listOf(
                "Format" to song.ext.uppercase().ifEmpty { song.mime },
                "Quality" to "≈ $kbps kbps",
                "Length" to fmtTime(song.durationMs),
                "Size" to "%.1f MB".format(song.size / 1048576.0),
                "Plays" to "${song.playCount}",
                "Added" to java.text.DateFormat.getDateInstance().format(java.util.Date(if (song.dateAdded < 10_000_000_000L) song.dateAdded * 1000 else song.dateAdded)),
                "File" to song.path.ifEmpty { song.uri },
            )
            for ((k, v) in rows) Row { Txt(k, Type.t2, look.muted, Modifier.width(80.dp)); Txt(v, Type.t2, look.ink, Modifier.weight(1f), maxLines = 3) }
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
                    val cover = newCover ?: if (coverUrl.isNotEmpty()) com.musicflow.play.media.CoverSources.image(coverUrl) else null
                    if (coverUrl.isNotEmpty() && cover == null) m.say("The new cover could not be downloaded: the old one is kept")
                    val ed = (e ?: cur).copy(cover = cover)
                    when (val r = Tags.write(ctx, song, ed)) {
                        is TagResult.Ok -> {
                            Td.repo.rowOf(song.id)?.let { row ->
                                Td.repo.updateRow(row.copy(title = ed.title, artist = ed.artist, album = ed.album, albumArtist = ed.albumArtist,
                                    genre = ed.genre, year = ed.year.toIntOrNull() ?: 0, trackNo = ed.track.toIntOrNull() ?: 0))
                            }
                            // New lyrics are shown at once (the saved copy comes before the file's).
                            ed.lyrics?.takeIf { it.isNotBlank() && it != cur.lyrics }?.let { text ->
                                com.musicflow.play.media.Lyrics.parse(text, "Edited")?.let { com.musicflow.play.media.LyricsStore.save(ctx, song, it, false) }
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

/**
 * A playlist's cover, chosen by the person: a picture of the phone, a link, or the cover of a playlist found on
 * Spotify, YouTube or Deezer (by its name). Also: the covers and info of all its songs from the source chosen.
 */
@Composable
private fun ColumnScope.PlaylistCoverEditor(id: Long, m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    val scope = rememberCoroutineScope()
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val pl = lists.firstOrNull { it.id == id } ?: return
    var query by remember(id) { mutableStateOf(pl.name) }
    var results by remember(id) { mutableStateOf<List<List<String>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val web = pl.dynamic && com.musicflow.play.online.Online.supported
    fun search() {
        if (busy || query.isBlank()) return
        busy = true
        scope.launch { results = try { com.musicflow.play.media.CoverSources.playlists(query.trim()) } catch (e: Exception) { emptyList() }; busy = false }
    }
    Txt("Cover of “${pl.name}”", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Art(pl.songs.firstOrNull(), 92.dp, shape = RoundedCornerShape(16.dp), icon = Ic.list, url = pl.shownCover(web))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(if (pl.customCover.isNotEmpty()) "Chosen by you" else if (pl.singleCover(web)) "From its source" else "Its songs' covers")
                Btn("Pick a picture", { m.pickImage { bytes -> try { com.musicflow.play.online.PlaylistCovers.setImage(ctx, id, bytes); m.say("Cover changed") } catch (e: Exception) { m.say("This picture could not be used") } } }, icon = Ic.album)
                Btn("From a link", {
                    m.prompt = Prompt("Cover from a link", "", "Use it", "https://… (a picture)") { u ->
                        if (u.startsWith("http")) { com.musicflow.play.online.PlaylistCovers.setUrl(id, u); m.say("Cover changed") } else m.say("Paste the address of a picture")
                    }
                }, icon = Ic.send)
                if (pl.customCover.isNotEmpty()) Btn("Back to automatic", { com.musicflow.play.online.PlaylistCovers.clear(id); m.say("Automatic cover") })
            }
        }
        Kicker("Find a playlist's cover online", Modifier.padding(start = 8.dp, top = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(query, { query = it }, "Playlist name", Modifier.weight(1f), icon = Ic.search, onDone = { search() })
            Btn(if (busy) "…" else "Search", { search() }, kind = BtnKind.Primary)
        }
        Txt("Spotify (account connected), YouTube and Deezer.", Type.t2, look.muted)
        results?.let { r ->
            if (r.isEmpty()) Txt("Nothing found. Try other words.", Type.t2, look.muted)
            for (x in r) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                    com.musicflow.play.online.PlaylistCovers.setUrl(id, if (x[0] == "youtube") com.musicflow.play.media.CoverSources.bigYouTube(x[3]) else x[3])
                    results = null; m.say("Cover changed")
                }.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Art(null, 52.dp, url = x[3])
                    Column(Modifier.weight(1f)) {
                        Txt(x[1], Type.t1)
                        Txt(listOf(com.musicflow.play.media.CoverSources.label(x[0]), x[2]).filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                    }
                }
            }
        }
        val local = pl.songs.filter { !com.musicflow.play.online.Remote.isRemote(it.uri) }
        if (local.isNotEmpty()) {
            Kicker("Its songs", Modifier.padding(start = 8.dp, top = 6.dp))
            Txt("Each song of the playlist gets the cover and the info of ${com.musicflow.play.media.CoverSources.label(Td.prefs.replaceSource.value)} (Settings → Library → Replace covers and song info).", Type.t2, look.muted, maxLines = 3)
            Btn("Replace the covers and info of ${plural(local.size, "song")}", {
                if (com.musicflow.play.media.LibraryFix.running) { m.say("A fix of the library is already running"); return@Btn }
                val begin = { com.musicflow.play.media.LibraryFix.start(ctx, com.musicflow.play.media.LibraryFix.Task.REPLACE, local); m.say("Replacing the covers of “${pl.name}”…") }
                val ask = try { Tags.writeRequest(ctx, local) } catch (e: Exception) { null }
                if (ask != null) m.askSystem(ask) { begin() } else begin()
            }, icon = Ic.album)
        }
        if (pl.remoteCount > 0) {
            Btn("Find the covers of the songs not downloaded", { com.musicflow.play.online.Dynamic.fillCovers(id); m.say("Looking for their covers…") }, icon = Ic.search)
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Btn("Done", { m.playlistCover = null }, kind = BtnKind.Primary) }
}

/** "Album (Original Motion Picture Soundtrack)" → "Album": removes the endings that only describe the release. */
/**
 * Turns the AI karaoke on (no voice, or the voice alone). The first time, the voice remover is downloaded once
 * (about 45 MB): asked first.
 */
fun aiKaraoke(m: AppModel, mode: Int) {
    val vs = com.musicflow.play.audio.VoiceSplit
    if (vs.installed()) { vs.setMode(mode); return }
    m.confirm = Confirm("Download the voice remover?", "Once, about 45 MB. Then it works without internet: Tunedrift separates the voice " +
        "and the music of a downloaded song on the phone (about a minute for a song, then it is kept). Your song files are never changed.", "Download", false) { vs.setMode(mode) }
}

fun shortAlbum(a: String): String = com.musicflow.play.media.AlbumNames.short(a)


/** Writes a change into many songs, one after the other (Android is asked once for all of them first). */
private fun writeAll(ctx: android.content.Context, m: AppModel, songs: List<Song>, change: (Song, TagEdit) -> TagEdit?, cover: ByteArray? = null, done: (Int) -> Unit) {
    fun run() {
        m.scope.launch {
            var n = 0
            for (s in songs) {
                val old = Tags.read(ctx, s)
                val ed = change(s, old) ?: continue
                when (Tags.write(ctx, s, ed.copy(cover = cover))) {
                    is TagResult.Ok -> {
                        n++
                        Td.repo.rowOf(s.id)?.let { row ->
                            Td.repo.updateRow(row.copy(title = ed.title, artist = ed.artist, album = ed.album, albumArtist = ed.albumArtist,
                                genre = ed.genre, year = ed.year.toIntOrNull() ?: 0, trackNo = ed.track.toIntOrNull() ?: 0))
                        }
                        if (cover != null) Artwork.forget(s.uri)
                    }
                    else -> {}
                }
            }
            done(n)
        }
    }
    val ask = Tags.writeRequest(ctx, songs)
    if (ask != null) m.askSystem(ask) { run() } else run()
}

/** Album, album artist, artist, genre and year of many songs at once: only the fields changed are written. */
@Composable
private fun ColumnScope.ManyEditor(songs: List<Song>, m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    fun same(get: (Song) -> String): String { val x = songs.firstOrNull()?.let(get).orEmpty(); return if (songs.all { get(it) == x }) x else "" }
    val start = remember(songs) { listOf(same { it.album }, same { it.albumArtist }, same { it.artist }, same { it.genre }, same { if (it.year > 0) "${it.year}" else "" }) }
    var v by remember(songs) { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    Txt("Edit ${songs.size} songs", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Txt("Only the fields you change are written, in all these songs. Empty fields differ between the songs and stay as they are.", Type.t2, look.muted, Modifier.padding(6.dp), maxLines = 3)
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("Album", "Album artist", "Artist", "Genre", "Year").forEachIndexed { i, label ->
            Column { Kicker(label, Modifier.padding(start = 8.dp, bottom = 4.dp)); Field(v[i], { t -> v = v.toMutableList().also { it[i] = if (i == 4) t.filter { c -> c.isDigit() }.take(4) else t } }, label) }
        }
        Btn("Shorten the album name", { v = v.toMutableList().also { it[0] = shortAlbum(it[0]) } })
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        Btn("Cancel", { m.editMany = null })
        Btn(if (busy) "Saving…" else "Save", {
            if (busy) return@Btn
            val changed = v.indices.filter { v[it] != start[it] }
            if (changed.isEmpty()) { m.editMany = null; return@Btn }
            busy = true
            writeAll(ctx, m, songs, { _, e ->
                var x = e
                for (i in changed) x = when (i) { 0 -> x.copy(album = v[0]); 1 -> x.copy(albumArtist = v[1]); 2 -> x.copy(artist = v[2]); 3 -> x.copy(genre = v[3]); else -> x.copy(year = v[4]) }
                x
            }) { n -> busy = false; m.editMany = null; m.say("$n songs saved") }
        }, kind = BtnKind.Primary)
    }
}

/**
 * An album fixed with what is found online: its track list is compared with the songs, then the album name,
 * album artist, year, genre, track numbers and cover are written into the songs found on it.
 */
@Composable
private fun ColumnScope.AlbumFixer(songs: List<Song>, m: AppModel) {
    val ctx = LocalContext.current
    val look = LocalTd.current
    val first = songs.firstOrNull() ?: return
    var albums by remember(songs) { mutableStateOf<List<com.musicflow.play.online.Deezer.Album>?>(null) }
    var pick by remember(songs) { mutableStateOf<com.musicflow.play.online.Deezer.Album?>(null) }
    var short by remember { mutableStateOf(true) }
    var useCover by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val key: (String) -> String = { com.musicflow.play.data.Library.compact(com.musicflow.play.media.LyricsStore.cleanTitle(it)) }
    LaunchedEffect(songs) {
        try {
            val found = com.musicflow.play.online.Deezer.searchAlbums(shortAlbum(first.album), first.albumArtist.ifBlank { first.mainArtist })
            // Each album with its tracks, best match first.
            val full = found.take(5).mapNotNull { a -> try { com.musicflow.play.online.Deezer.album(a.id) } catch (e: Exception) { null } }
            albums = full.sortedByDescending { a -> songs.count { s -> a.tracks.any { key(it.title) == key(s.title) } } }
            pick = albums?.firstOrNull()
        } catch (e: Exception) { error = e.message ?: "Not reachable"; albums = emptyList() }
    }
    Txt("Fix this album online", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Txt("“${first.album}” · ${songs.size} songs", Type.t2, look.muted, Modifier.padding(6.dp))
    val list = albums
    if (list == null) { Txt("Searching online and comparing the songs…", Type.body, look.muted, Modifier.padding(16.dp)); return }
    if (list.isEmpty()) { Txt(error.ifEmpty { "This album was not found online." }, Type.body, look.muted, Modifier.padding(16.dp)); return }
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (a in list) {
            val matched = songs.count { s -> a.tracks.any { key(it.title) == key(s.title) } }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (pick?.id == a.id) look.accent.copy(alpha = .14f) else Color.Transparent)
                .clickable { pick = a }.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Art(null, 52.dp, url = a.cover)
                Column(Modifier.weight(1f)) {
                    Txt(a.title, Type.t1)
                    Txt(listOf(a.artist, a.year, "${a.tracks.size} songs").filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                    Txt("$matched of your ${songs.size} songs are on it", Type.t2, if (matched == songs.size) look.accent else look.muted)
                }
            }
        }
        val p = pick
        if (p != null) {
            if (shortAlbum(p.title) != p.title) ToggleRow("Short name: “${shortAlbum(p.title)}”", null, short, Ic.edit) { short = it }
            if (p.cover.isNotEmpty()) ToggleRow("Use its cover", null, useCover, Ic.album) { useCover = it }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
        Btn("Cancel", { m.fixAlbum = null })
        Btn(if (busy) "Writing…" else "Apply", {
            val a = pick ?: return@Btn
            if (busy) return@Btn
            busy = true
            m.scope.launch {
                val cover = if (useCover && a.cover.isNotEmpty()) com.musicflow.play.online.Deezer.bytes(a.cover) else null
                val name = if (short) shortAlbum(a.title) else a.title
                writeAll(ctx, m, songs, { s, e ->
                    val hit = a.tracks.firstOrNull { key(it.title) == key(s.title) } ?: return@writeAll null
                    e.copy(album = name, albumArtist = a.artist.ifBlank { e.albumArtist }, year = a.year.ifBlank { e.year }, genre = a.genre.ifBlank { e.genre },
                        track = if (hit.trackNo > 0) "${hit.trackNo}" else e.track)
                }, cover) { n -> busy = false; m.fixAlbum = null; m.say("$n songs updated") }
            }
        }, kind = BtnKind.Primary)
    }
}

/** Makes the radio of a song or an artist, keeps it in the playlists and plays it. */
fun startRadio(m: AppModel, title: String, artist: String, ofArtist: Boolean) =
    startMix(m, "Making the radio of “${if (ofArtist) artist else title}”…", "The radio could not be made.") { com.musicflow.play.online.Importer.radio(title, artist, ofArtist) }

/** A radio or a mix (Explore → Mixes): kept as a playlist that follows its source, played at once, then shown. */
fun startMix(m: AppModel, saying: String, failed: String, make: suspend () -> com.musicflow.play.online.ImportPreview) {
    m.say(saying)
    m.scope.launch {
        try {
            val p = make()
            val (id, _) = com.musicflow.play.online.Importer.start(p, p.name, false)
            kotlinx.coroutines.delay(400)
            Td.repo.playlists.value.firstOrNull { it.id == id }?.let { Td.player.play(it.entries.map { e -> e.song }) }
            m.go(Route.Playlist(id))
        } catch (e: Exception) { m.say(e.message ?: failed) }
    }
}

/**
 * Deletes song files. From Android 11 they go to the phone's trash first (kept 30 days): "Undo" brings them back.
 * Before, they are deleted at once.
 */
fun deleteFiles(m: AppModel, ctx: android.content.Context, songs: List<com.musicflow.play.data.Song>) {
    // The songs whose file is already gone: only their entry is left in Android's list, taken out at once.
    m.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val (gone, there) = songs.partition { com.musicflow.play.media.SongFiles.missing(ctx, it.uri, it.path) }
        for (s in gone) com.musicflow.play.media.SongFiles.deleteForGood(ctx, s.uri, s.path)
        if (gone.isNotEmpty()) Td.repo.scanNow()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (there.isNotEmpty()) deleteThere(m, ctx, there)
            else { keepDeleted(songs, true); m.say(if (songs.size == 1) "“${songs.first().title}” deleted" else "${songs.size} songs deleted") }
        }
    }
}

/** Songs deleted on purpose don't come back by themselves with a sync ([on] false: put back with Undo). */
private fun keepDeleted(songs: List<com.musicflow.play.data.Song>, on: Boolean) {
    val keys = songs.map { com.musicflow.play.online.Remote.key(it.title, it.artist) }.toSet()
    // One copy of two deleted: the song is still wanted.
    val uris = songs.map { it.uri }.toSet()
    val left = Td.repo.library.value.songs.filter { it.uri !in uris }.map { com.musicflow.play.online.Remote.key(it.title, it.artist) }.toSet()
    Td.prefs.deletedSongs.value = if (on) Td.prefs.deletedSongs.value + (keys - left) else Td.prefs.deletedSongs.value - keys
}

/** After the phone's answer: a file still there, or still listed, is deleted for good. */
private fun checkDeleted(m: AppModel, ctx: android.content.Context, songs: List<com.musicflow.play.data.Song>) {
    keepDeleted(songs, true)
    m.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        kotlinx.coroutines.delay(1500)
        // In the trash, the file has another name: only the entries whose file is gone and that Android still lists.
        for (s in songs) if (com.musicflow.play.media.SongFiles.uriOfPath(ctx, s.path) != null && !java.io.File(s.path).exists())
            com.musicflow.play.media.SongFiles.scan(ctx, s.path, null)
        Td.repo.scanNow()
    }
}

private fun deleteThere(m: AppModel, ctx: android.content.Context, songs: List<com.musicflow.play.data.Song>) {
    val uris = songs.map { it.uri }
    val trash = Tags.trashRequest(ctx, uris, true)
    if (trash != null) {
        m.askSystem(trash) {
            checkDeleted(m, ctx, songs)
            Td.repo.scanNow()
            m.sayUndo(if (songs.size == 1) "“${songs.first().title}” deleted" else "${songs.size} songs deleted") {
                Tags.trashRequest(ctx, uris, false)?.let { m.askSystem(it) { keepDeleted(songs, false); Td.repo.scanNow() } }
            }
        }
        return
    }
    val sender = Tags.deleteRequest(ctx, uris)
    if (sender != null) m.askSystem(sender) { checkDeleted(m, ctx, songs); Td.repo.scanNow() }
    else {
        for (s in songs) com.musicflow.play.media.SongFiles.deleteForGood(ctx, s.uri, s.path)
        keepDeleted(songs, true)
        Td.repo.scanNow()
    }
}
