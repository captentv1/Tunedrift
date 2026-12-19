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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.safeDrawingPadding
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
import com.musicflow.play.online.PcLink
import com.musicflow.play.online.SpotifyAccount
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.ToggleRow
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.fmtTotal
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/** Import a playlist (Spotify, Deezer, YouTube, text), search online, and the download list. GitHub version only. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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

    var spConnected by remember { mutableStateOf(SpotifyAccount.connected()) }
    var spLists by remember { mutableStateOf(if (SpotifyAccount.connected()) SpotifyAccount.cached() else null) }
    var radioQ by remember { mutableStateOf("") }
    var radioArtist by remember { mutableStateOf(false) }
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    val syncing by com.musicflow.play.online.Dynamic.syncing.collectAsStateWithLifecycle()
    var spBusy by remember { mutableStateOf(false) }
    var spError by remember { mutableStateOf<String?>(null) }
    var login by remember { mutableStateOf(false) }
    var spWaiting by remember { mutableStateOf(false) }
    var spJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.LaunchedEffect(m.spotifyLogin) { if (m.spotifyLogin) { m.spotifyLogin = false; if (!spConnected) login = true } }
    var ytConnected by remember { mutableStateOf(com.musicflow.play.online.YouTubeAccount.connected()) }
    var ytLogin by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(m.youtubeLogin) { if (m.youtubeLogin) { m.youtubeLogin = false; if (!ytConnected) ytLogin = true } }
    var pcLink by remember { mutableStateOf(Td.prefs.pcLink.value) }
    var pcLists by remember { mutableStateOf<List<PcLink.PcList>?>(null) }
    var pcBusy by remember { mutableStateOf(false) }
    var pcError by remember { mutableStateOf<String?>(null) }

    fun open(block: suspend () -> ImportPreview) {
        if (busy) return
        busy = true; error = null; preview = null
        scope.launch {
            try {
                val p = block()
                preview = p; name = p.name
                busy = false
                // The songs without a cover get theirs while the preview shows.
                if (p.tracks.any { it.cover.isEmpty() }) {
                    val full = com.musicflow.play.online.Remote.withCovers(p.tracks)
                    if (preview === p) preview = p.copy(tracks = full)
                }
            } catch (e: Exception) { error = e.message ?: "The import did not work." }
            busy = false
        }
    }

    var chLists by remember { mutableStateOf<List<Importer.ChannelList>?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // A playlist file (m3u, csv, txt) from the phone.
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) open {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: uri.lastPathSegment.orEmpty()
                val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF") } ?: throw Exception("The file could not be read.")
                Importer.fromFile(name, text)
            }
        }
    }

    fun load() {
        if (input.isBlank()) return
        if (Importer.isChannel(input)) {
            if (busy) return
            busy = true; error = null; chLists = null
            scope.launch {
                try { chLists = Importer.channelLists(input) } catch (e: Exception) { error = e.message ?: "This channel could not be read." }
                busy = false
            }
        } else open { Importer.preview(input) }
    }

    fun spRead() {
        spBusy = true; spError = null
        scope.launch {
            try { spLists = SpotifyAccount.playlists() } catch (e: Exception) { spError = e.message ?: "Spotify did not answer." }
            spBusy = false
        }
    }

    fun pcRead() {
        if (pcLink.isBlank()) return
        pcBusy = true; pcError = null
        scope.launch {
            try {
                pcLists = PcLink.lists(pcLink)
                if (pcLink.trim() != Td.prefs.pcLink.value) {
                    Td.prefs.pcLink.value = pcLink.trim()
                    // The link of the QR code (the sync's own port) pairs the computer, songs included.
                    Td.prefs.pcPaired.value = PcLink.isPairLink(pcLink)
                    com.musicflow.play.online.PcSync.schedule(ctx)
                }
            } catch (e: Exception) { pcError = e.message ?: "The computer did not answer." }
            pcBusy = false
        }
    }

    // A playlist or album link shared to Tunedrift from another app: its preview opens.
    androidx.compose.runtime.LaunchedEffect(m.sharedLink) {
        val l = m.sharedLink ?: return@LaunchedEffect
        m.sharedLink = null
        if (l.startsWith("friend:")) {
            // Songs sent by a friend's Tunedrift (QR code): copied as they are over the Wi-Fi.
            busy = true; error = null
            try {
                val p = PcLink.preview(l.removePrefix("friend:"), "shared")
                if (p.tracks.size == 1) { Online.download(p.tracks); m.say("Receiving “${p.tracks[0].title}”") }
                else { preview = p; name = p.name }
            } catch (e: Exception) { error = e.message ?: "The friend's phone did not answer. Same Wi-Fi?" }
            busy = false
        } else { input = l; load() }
    }
    // A supported link just copied (Spotify, Deezer, YouTube…): offered in one tap.
    val clip = remember { try { (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
        .primaryClip?.getItemAt(0)?.text?.toString().orEmpty() } catch (e: Exception) { "" } }
    val clipLink = remember(clip) { Regex("""https?://\S*(spotify|deezer|youtu|music\.apple|soundcloud)\S*""").find(clip)?.value }

    // The account's playlists show at once (kept from last time) and are read again in the background.
    androidx.compose.runtime.LaunchedEffect(Unit) { if (spConnected && spLists != null) spRead() }

    if (!Online.supported) {
        Column(Modifier.fillMaxSize().padding(contentPadding())) {
            Head("Import", "Not in this version", "Downloads are only in the GitHub version of Tunedrift.")
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Head("Import", "Bring your playlists", "Spotify (playlists, radios, artists), Deezer, YouTube channels and playlists, m3u / csv / txt files")
            Panel {
                Field(input, { input = it }, "Paste a link, or one song per line (Artist - Title)", icon = Ic.download,
                    onDone = { load() }, singleLine = false, minHeight = 96.dp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn(if (busy) "Reading…" else "Read the list", { load() }, icon = Ic.list, kind = BtnKind.Primary, enabled = !busy && input.isNotBlank())
                    Btn("Open a file", { try { pickFile.launch(arrayOf("*/*")) } catch (e: Exception) { error = "No file picker on this phone." } }, icon = Ic.folder)
                }
                if (clipLink != null && input.isBlank() && preview == null && !busy) Chip("Paste the link you copied", false, { input = clipLink; load() },
                    Modifier.padding(top = 10.dp), icon = Ic.download)
                if (error != null) Txt(error!!, Type.t2, look.p.err, Modifier.padding(top = 10.dp), maxLines = 3)
                // A YouTube channel: its playlists, to pick one.
                chLists?.let { lists ->
                    Spacer(Modifier.height(10.dp))
                    Txt("Playlists of this channel", Type.t1)
                    lists.forEach { l ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { open { Importer.preview(l.url) } }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Art(null, 40.dp, url = l.cover, icon = Ic.list)
                            Column(Modifier.weight(1f)) {
                                Txt(l.name, Type.t1)
                                if (l.count >= 0) Txt(plural(l.count.toInt(), "video"), Type.t2, look.muted)
                            }
                            Ico(Ic.download, look.muted, 18.dp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Txt("Songs you already have are linked; the others play from the internet, or are downloaded with tags, cover and lyrics. The playlist follows its source: new songs come in by themselves.",
                    Type.t2, look.muted, maxLines = 4)
            }
        }

        item {
            Section("Radio")
            Panel {
                Txt("About 50 songs like a song or an artist: Spotify's own radio when your account is connected, otherwise Deezer's. Also in the menu (⋮) of every song.",
                    Type.t2, look.muted, maxLines = 3)
                Spacer(Modifier.height(10.dp))
                Field(radioQ, { radioQ = it }, if (radioArtist) "An artist" else "A song (Artist - Title)", icon = Ic.wave,
                    onDone = { if (radioQ.isNotBlank()) open { radioOf(radioQ, radioArtist) } })
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip("Song", !radioArtist, { radioArtist = false })
                    Chip("Artist", radioArtist, { radioArtist = true })
                    Spacer(Modifier.weight(1f))
                    Btn("Make the radio", { open { radioOf(radioQ, radioArtist) } }, icon = Ic.wave, kind = BtnKind.Primary, enabled = !busy && radioQ.isNotBlank())
                }
            }
        }

        // The imported playlists: open, sync with their source, forget.
        val imported = lists.filter { it.dynamic }
        if (imported.isNotEmpty()) item {
            Section("Your imported playlists")
            Panel {
                // Sync: all at once now, and how often they follow their source by themselves.
                val every by Td.prefs.syncEveryHours.state.collectAsStateWithLifecycle()
                val summary by com.musicflow.play.online.Dynamic.lastSummary.collectAsStateWithLifecycle()
                var allBusy by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn(if (allBusy) "Syncing…" else "Sync all now", {
                        if (allBusy) return@Btn
                        allBusy = true
                        scope.launch {
                            val r = try { com.musicflow.play.online.Dynamic.syncAll(force = true) } catch (e: Exception) { e.message ?: "The sync did not work." }
                            allBusy = false
                            m.say(r.ifEmpty { "Up to date" })
                        }
                    }, icon = Ic.refresh, kind = BtnKind.Primary, enabled = !allBusy)
                }
                Spacer(Modifier.height(8.dp))
                Txt("By themselves:", Type.t2, look.muted)
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((h, label) in listOf(6 to "6 h", 12 to "12 h", 24 to "Day", 0 to "By hand")) Chip(label, every == h, { Td.prefs.syncEveryHours.value = h })
                }
                if (summary.isNotEmpty()) Txt("Last: $summary", Type.t2, look.muted, maxLines = 2)
                Spacer(Modifier.height(6.dp))
                imported.forEach { p ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { m.go(Route.Playlist(p.id)) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Art(p.songs.firstOrNull(), 44.dp, icon = Ic.list, url = p.customCover.ifEmpty { p.coverUrl })
                        Column(Modifier.weight(1f)) {
                            Txt(p.name, Type.t1)
                            Txt(listOf(plural(p.entries.size, "song"), "${p.songs.size} on the phone",
                                if (p.id in syncing) "syncing…" else com.musicflow.play.online.Dynamic.lastError(p.id).let { err -> if (com.musicflow.play.online.Dynamic.sourceGone(p.id)) "source gone, kept" else if (err.isNotEmpty()) "last sync failed" else "" }
                                    .ifEmpty { com.musicflow.play.online.Dynamic.syncedAt(p.id).let { if (it > 0) "synced " + agoText(it) else "" } })
                                .filter { it.isNotBlank() }.joinToString(" · "), Type.t2, look.muted)
                        }
                        IconBtn(Ic.refresh, {
                            scope.launch {
                                try {
                                    val r = com.musicflow.play.online.Dynamic.sync(p.id)
                                    m.say("“${p.name}”: ${r.added} new, ${r.removed} removed")
                                } catch (e: Exception) { m.say(e.message ?: "The sync did not work.") }
                            }
                        }, size = 36.dp, plain = true, on = p.id in syncing)
                        IconBtn(Ic.close, {
                            m.confirm = com.musicflow.play.ui.Confirm("Forget “${p.name}”?", "The playlist goes; the downloaded songs stay on the phone.", "Forget", true) { Td.repo.deletePlaylist(p.id) { u -> m.sayUndo("“${p.name}” forgotten", u) } }
                        }, size = 36.dp, plain = true)
                    }
                }
            }
        }

        item {
            Section("Your Spotify account")
            Panel {
                if (!spConnected) {
                    Txt("Sign in once to import your own playlists and Liked Songs, private ones included. They also show in Library › Playlists.", Type.t2, look.muted, maxLines = 3)
                    Spacer(Modifier.height(10.dp))
                    Btn("Connect Spotify", { spJob?.cancel(); spWaiting = false; login = true }, icon = Ic.person, kind = BtnKind.Primary)
                    Spacer(Modifier.height(8.dp))
                    // The other way: Spotify's page in the phone's browser (Chrome), which the app gets the answer from by
                    // itself. Useful when the page inside the app refuses (Google sign-in, for example).
                    Btn(if (spWaiting) "Waiting for Spotify…" else "Sign in with Chrome instead", {
                        spWaiting = true; spError = null
                        spJob = scope.launch {
                            val err = try { SpotifyAccount.browserLogin(ctx) } catch (e: Exception) { e.message ?: "Spotify did not answer" }
                            spWaiting = false
                            if (err == null) { spConnected = true; SpotifyAccount.signedIn(); m.say("Spotify is connected"); spRead() }
                            else if (err != "Sign-in cancelled.") spError = err
                        }
                    }, icon = Ic.refresh, enabled = !spWaiting)
                    if (spWaiting) {
                        Spacer(Modifier.height(8.dp))
                        Txt("Sign in on Spotify's page in your browser. Tunedrift comes back by itself.", Type.t2, look.muted, maxLines = 3)
                        Spacer(Modifier.height(6.dp))
                        Btn("Cancel", { spJob?.cancel(); spWaiting = false }, icon = Ic.close)
                    }
                    if (spError != null) Txt(spError!!, Type.t2, look.p.err, Modifier.padding(top = 8.dp), maxLines = 3)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Btn(if (spBusy) "Reading…" else if (spLists == null) "Show my playlists" else "Refresh", { spRead() }, icon = Ic.list, kind = BtnKind.Primary, enabled = !spBusy)
                        Btn("Sign out", { SpotifyAccount.logout(); spConnected = false; spLists = null }, icon = Ic.close)
                    }
                    if (spError != null) Txt(spError!!, Type.t2, look.p.err, Modifier.padding(top = 8.dp), maxLines = 3)
                    spLists?.forEach { l ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { open { SpotifyAccount.preview(l.id) } }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Art(null, 40.dp, url = l.image, icon = if (l.id == "liked") Ic.heart else Ic.list)
                            Column(Modifier.weight(1f)) {
                                Txt(l.name, Type.t1)
                                if (l.count >= 0) Txt(plural(l.count, "song"), Type.t2, look.muted)
                            }
                            Ico(Ic.download, look.muted, 18.dp)
                        }
                    }
                }
            }
        }

        item {
            Section("Your YouTube account")
            Panel {
                Txt(if (ytConnected) "Connected: your YouTube playlists show in Library › Playlists, and a playlist's send button (in the playlist) can make it a playlist of your YouTube and YouTube Music."
                    else "Sign in once to send your playlists to YouTube and YouTube Music.", Type.t2, look.muted, maxLines = 3)
                Spacer(Modifier.height(10.dp))
                if (!ytConnected) Btn("Connect YouTube", { ytLogin = true }, icon = Ic.person, kind = BtnKind.Primary)
                else Btn("Sign out", { com.musicflow.play.online.YouTubeAccount.logout(); ytConnected = false }, icon = Ic.close)
            }
        }

        item {
            Section("From your computer")
            Panel {
                Txt("On the computer, open Tunedrift › Your phone › Show the QR code, and scan it with this phone's camera (same Wi-Fi). Or paste here the link it shows.", Type.t2, look.muted, maxLines = 4)
                Spacer(Modifier.height(10.dp))
                Field(pcLink, { pcLink = it }, "http://192.168.…:5091/?t=…", icon = Ic.storage, onDone = { pcRead() })
                Spacer(Modifier.height(10.dp))
                Btn(if (pcBusy) "Connecting…" else "Show its playlists", { pcRead() }, icon = Ic.list, kind = BtnKind.Primary, enabled = !pcBusy && pcLink.isNotBlank())
                if (pcError != null) Txt(pcError!!, Type.t2, look.p.err, Modifier.padding(top = 8.dp), maxLines = 3)
                // Phone ↔ computer: favorites, stars and playlists on both sides (also each time the app opens).
                if (Td.prefs.pcLink.value.isNotBlank()) {
                    val paired by Td.prefs.pcPaired.state.collectAsStateWithLifecycle()
                    val paused by Td.prefs.pcPaused.state.collectAsStateWithLifecycle()
                    val withSongs by Td.prefs.pcSongs.state.collectAsStateWithLifecycle()
                    val status by Td.prefs.pcStatus.state.collectAsStateWithLifecycle()
                    val synced by Td.prefs.pcSynced.state.collectAsStateWithLifecycle()
                    Spacer(Modifier.height(8.dp))
                    Btn(if (pcBusy) "Syncing…" else "Sync now", {
                        pcBusy = true
                        scope.launch { try { PcLink.syncAll() } catch (e: Exception) { }; pcBusy = false }
                    }, icon = Ic.refresh, enabled = !pcBusy)
                    Txt((if (synced > 0) "Last sync: " + android.text.format.DateUtils.getRelativeTimeSpanString(synced) + ". " else "") + status.ifEmpty {
                        if (paired) "Playlists, favorites, stars and songs, both ways." else "Favorites, stars and playlists, both ways." },
                        Type.t2, if (status.startsWith("Error")) look.p.err else look.muted, Modifier.padding(top = 6.dp), maxLines = 4)
                    if (paired) ToggleRow("Songs too", "The computer's songs are copied here, this phone's songs are sent there. Nothing is deleted.", withSongs) { Td.prefs.pcSongs.value = it }
                    ToggleRow("By itself", "Every 15 minutes on Wi-Fi (when the battery is not low), and each time the app opens.", !paused) {
                        Td.prefs.pcPaused.value = !it; com.musicflow.play.online.PcSync.schedule(ctx)
                    }
                }
                pcLists?.forEach { l ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { open { PcLink.preview(pcLink, l.id) } }.padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Ico(if (l.id == "favorites") Ic.heart else Ic.list, look.accent, 22.dp)
                        Column(Modifier.weight(1f)) { Txt(l.name, Type.t1); Txt(plural(l.count, "song"), Type.t2, look.muted) }
                        Ico(Ic.download, look.muted, 18.dp)
                    }
                }
            }
        }

        preview?.let { p ->
            item {
                Section("Preview")
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Art(null, 64.dp, shape = RoundedCornerShape(14.dp), icon = Ic.list, url = p.cover.ifEmpty { p.tracks.firstOrNull { it.cover.isNotEmpty() }?.cover.orEmpty() })
                        Column(Modifier.weight(1f)) {
                            Txt(p.name, Type.t1)
                            Txt(plural(p.tracks.size, "song") + " · " + fmtTotal(p.tracks.sumOf { it.durationSec } * 1000L), Type.t2, look.muted)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Field(name, { name = it }, "Playlist name", icon = Ic.edit)
                    Spacer(Modifier.height(12.dp))
                    Txt("The playlist shows in your library with every cover. The songs you don't have play from the internet; download them all now or later. It stays in sync with its source.",
                        Type.t2, look.muted, maxLines = 4)
                    Spacer(Modifier.height(12.dp))
                    fun create(download: Boolean) {
                        val pp = p; val n = name.ifBlank { p.name }
                        preview = null; input = ""
                        scope.launch {
                            try {
                                val (id, missing) = Importer.start(pp, n, download)
                                m.say(when {
                                    missing == 0 -> "“$n”: every song is on your phone"
                                    download -> "“$n”: downloading $missing songs"
                                    else -> "“$n” added: $missing songs play from the internet"
                                })
                                m.go(Route.Playlist(id))
                            } catch (e: Exception) { m.say(e.message ?: "The import did not work.") }
                        }
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!p.source.startsWith("pc:")) Btn("Add to my library", { create(false) }, icon = Ic.plus, kind = BtnKind.Primary)
                        Btn("Add and download all", { create(true) }, icon = Ic.download, kind = if (p.source.startsWith("pc:")) BtnKind.Primary else BtnKind.Normal)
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
                val paused by Online.paused.collectAsStateWithLifecycle()
                if (paused) IconBtn(Ic.play, { Online.control("resume") }, size = 38.dp, on = true)
                else if (dl.any { it.state == "queued" || it.state == "working" }) IconBtn(Ic.pause, { Online.control("pause") }, size = 38.dp, plain = true)
                if (dl.any { it.state == "error" || it.state == "stopped" }) IconBtn(Ic.refresh, { Online.control("retry") }, size = 38.dp, plain = true)
                if (dl.any { it.state == "queued" }) IconBtn(Ic.close, { Online.control("stop") }, size = 38.dp, plain = true)
                if (dl.any { it.state == "done" || it.state == "error" || it.state == "stopped" }) IconBtn(Ic.trash, { Online.control("clear") }, size = 38.dp, plain = true)
            }
            if (Online.paused.collectAsStateWithLifecycle().value) Txt("Paused: nothing downloads until you press play. The songs started go on from where they were.", Type.t2, look.muted, maxLines = 3)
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
    if (ytLogin) WebLogin("YouTube", com.musicflow.play.online.YouTubeAccount.LOGIN, com.musicflow.play.online.YouTubeAccount.UA,
        done = { u -> com.musicflow.play.online.YouTubeAccount.connected() && u.startsWith(com.musicflow.play.online.YouTubeAccount.WEB) },
        onDone = { ok -> ytLogin = false; ytConnected = com.musicflow.play.online.YouTubeAccount.connected(); if (ok) m.say("YouTube is connected") })
    if (login) SpotifyLogin(onDone = { ok ->
        login = false
        if (ok) { spConnected = true; spRead() }
    })
    }
}

/**
 * Spotify's own sign-in page, over the screen; closes by itself once signed in.
 * Same page as YouTube's (WebLogin, with a computer browser's identity): with the phone's WebView identity,
 * Spotify's sign-in page stayed black.
 */
@Composable
private fun SpotifyLogin(onDone: (Boolean) -> Unit) {
    WebLogin("Spotify", SpotifyAccount.LOGIN, SpotifyAccount.UA,
        done = { u -> SpotifyAccount.connected() && (u.startsWith(SpotifyAccount.WEB) || (!u.contains("accounts.spotify.com") && u.contains("spotify.com"))) },
        onDone = { ok -> if (ok) SpotifyAccount.signedIn(); onDone(ok) })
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

/** "Artist - Title" or a title: the radio of that song, or of that artist. */
private suspend fun radioOf(q: String, ofArtist: Boolean): ImportPreview {
    val t = q.trim()
    return if (ofArtist) Importer.radio("", t, true)
    else if (" - " in t) Importer.radio(t.substringAfter(" - ").trim(), t.substringBefore(" - ").trim(), false)
    else Importer.radio(t, "", false)
}

private fun agoText(t: Long): String {
    val min = ((System.currentTimeMillis() - t) / 60_000).coerceAtLeast(0)
    return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 48 * 60 -> "${min / 60} h ago"; else -> "${min / 1440} days ago" }
}

/** A site's own sign-in page over the screen (YouTube / Google, Spotify); closes by itself once [done] says so. */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebLogin(title: String, url: String, ua: String, done: (String) -> Boolean, onDone: (Boolean) -> Unit) {
    androidx.activity.compose.BackHandler { onDone(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<android.webkit.WebView?>(null) }
    // First a phone Chrome's identity (what the sign-in pages expect from a phone); "Other view" switches to the
    // computer one ([ua]) and back, in case a page stays blank or refuses.
    var computer by remember { mutableStateOf(false) }
    fun uaNow(w: android.webkit.WebView) = if (computer) ua else phoneChromeUa(w)
    // The page's own error, shown small: a blank page then says why.
    var jsError by remember { mutableStateOf("") }
    fun identity(w: android.webkit.WebView) {
        w.settings.userAgentString = uaNow(w)
        chromeHints(w, computer)
    }
    // Over the whole screen (above the player bar and the tabs), so the page's buttons are never hidden.
    androidx.compose.ui.window.Dialog(onDismissRequest = { onDone(false) },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
    // The window over the screen is as tall as the screen. Left to its own size, it gave the page no height at all:
    // the page was there (its text, its buttons) but 0 pixels tall, so the window stayed black.
    val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    androidx.compose.runtime.SideEffect {
        dialogWindow?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
    }
    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF121212)).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(title, Type.h2, androidx.compose.ui.graphics.Color.White, Modifier.weight(1f))
            IconBtn(Ic.close, { onDone(false) })
        }
        if (loading || failed.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(if (failed.isNotEmpty()) "$title's page did not open: $failed" else "Opening $title's sign-in page…",
                Type.t2, androidx.compose.ui.graphics.Color(0xFFB3B3B3), maxLines = 3)
            if (failed.isNotEmpty()) Btn("Try again", { failed = ""; loading = true; web?.loadUrl(url) }, icon = Ic.refresh)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Blank page or refused? Try the other view.", Type.t2, androidx.compose.ui.graphics.Color(0xFFB3B3B3), Modifier.weight(1f), maxLines = 2)
            Btn(if (computer) "Phone view" else "Other view", {
                computer = !computer
                web?.let { w -> identity(w); failed = ""; jsError = ""; loading = true; w.loadUrl(url) }
            }, icon = Ic.refresh)
        }
        // Still blank: everything this site left in the app (an old half sign-in) is forgotten, and the page opens fresh.
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (title == "Spotify") "Still blank? Start over. Or paste a playlist link in Import: no sign-in needed."
                else "Still blank? Start over.", Type.t2, androidx.compose.ui.graphics.Color(0xFFB3B3B3), Modifier.weight(1f), maxLines = 3)
            Btn("Start over", {
                web?.let { w ->
                    val cm = android.webkit.CookieManager.getInstance()
                    val host = android.net.Uri.parse(url).host.orEmpty().substringAfter('.')
                    for (site in listOf(url, "https://$host", "https://www.$host", "https://open.$host", "https://accounts.$host"))
                        (cm.getCookie(site) ?: "").split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
                            .forEach { n -> cm.setCookie(site, "$n=; Max-Age=0; Path=/"); cm.setCookie(site, "$n=; Max-Age=0; Path=/; Domain=.$host") }
                    cm.flush()
                    try { android.webkit.WebStorage.getInstance().deleteAllData() } catch (e: Throwable) { }
                    w.clearCache(true); identity(w); failed = ""; jsError = ""; loading = true; w.loadUrl(url)
                }
            }, icon = Ic.refresh)
        }
        if (jsError.isNotEmpty()) Txt(jsError, Type.t2, androidx.compose.ui.graphics.Color(0xFF8A8A8A), Modifier.padding(horizontal = 18.dp), maxLines = 4)
        androidx.compose.ui.viewinterop.AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                web = this
                layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(android.graphics.Color.WHITE)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.mediaPlaybackRequiresUserGesture = false
                identity(this)
                // The sign-in page asks the browser for its own cookies ("requestStorageAccess"); a web view refuses
                // that question, and the page then stays black. Here the answer is yes, as in Chrome, in every frame,
                // before the page's own code runs.
                try {
                    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                        androidx.webkit.WebViewCompat.addDocumentStartJavaScript(this, STORAGE_OK, setOf("*"))
                } catch (e: Throwable) { }
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                        if (msg != null) android.util.Log.i("TdWebLogin", "console ${msg.messageLevel()}: ${msg.message().take(300)} (${msg.sourceId().takeLast(80)}:${msg.lineNumber()})")
                        if (msg?.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                            val line = msg.message().take(120)
                            if (!jsError.contains(line)) jsError = (if (jsError.isEmpty()) "Page: " else "$jsError · ") + line
                            if (jsError.length > 300) jsError = jsError.takeLast(300)
                        }
                        return true
                    }
                }
                // Google refuses its sign-in when the page says which app it is in (the "X-Requested-With" header):
                // the app no longer sends it.
                try {
                    if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                        androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                } catch (e: Throwable) { }
                val cm = android.webkit.CookieManager.getInstance()
                cm.setAcceptCookie(true); cm.setAcceptThirdPartyCookies(this, true)
                var finished = false
                fun check(u: String?) {
                    if (finished || !done(u.orEmpty())) return
                    finished = true; cm.flush(); onDone(true)
                }
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                        val s = request?.url?.scheme?.lowercase()
                        return s != "https" && s != "http"
                    }
                    override fun doUpdateVisitedHistory(view: android.webkit.WebView?, url: String?, isReload: Boolean) = check(url)
                    override fun onPageCommitVisible(view: android.webkit.WebView?, url: String?) {
                        loading = false
                        android.util.Log.i("TdWebLogin", "visible ${url.orEmpty().substringBefore('?').take(120)}")
                    }
                    override fun onPageStarted(view: android.webkit.WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        // Older web views without the start script: the same answer, as early as possible.
                        view?.evaluateJavascript(STORAGE_OK, null)
                    }
                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                        loading = false; check(url)
                        android.util.Log.i("TdWebLogin", "finished ${url.orEmpty().substringBefore('?').take(120)}")
                        // What the page shows a moment later, in the log: a blank page then says why.
                        view?.postDelayed({
                            try { view.evaluateJavascript(PAGE_STATE) { v -> android.util.Log.i("TdWebLogin", "state $v") } } catch (e: Throwable) { }
                        }, 8000)
                    }
                    override fun onReceivedHttpError(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?, errorResponse: android.webkit.WebResourceResponse?) {
                        android.util.Log.i("TdWebLogin", "http ${errorResponse?.statusCode} ${request?.url?.toString().orEmpty().substringBefore('?').take(120)}")
                    }
                    override fun onReceivedError(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                        android.util.Log.i("TdWebLogin", "error ${error?.errorCode} ${error?.description} ${request?.url?.toString().orEmpty().substringBefore('?').take(120)}")
                        if (request?.isForMainFrame == true) { loading = false; failed = error?.description?.toString().orEmpty().ifEmpty { "no connection" } }
                    }
                }
                loadUrl(url)
            }
        }, onRelease = { web = null; it.stopLoading(); it.destroy() })
    }
    }
}

/**
 * The identity of Chrome on a phone, with this phone's own Chrome version: no "wv" (which tells sites it is an app's
 * web view, refused by Google's sign-in) and the same system and version as what the web view tells sites otherwise
 * (a computer's identity on a phone does not match it, and Google and Spotify then refuse or show a blank page).
 */
/** What a sign-in page shows (for the log): address, state, size of its content, its first words. */
private const val PAGE_STATE = """(function(){try{var b=document.body;return JSON.stringify({u:location.href.split('?')[0],rs:document.readyState,
n:document.getElementsByTagName('*').length,h:b?b.scrollHeight:-1,ih:innerHeight,iw:innerWidth,bg:b?getComputedStyle(b).backgroundColor:'',
t:b?(b.innerText||'').slice(0,200):'',root:(document.getElementById('__next')||document.getElementById('root')||{innerHTML:''}).innerHTML.length,
s:document.scripts.length,ua:navigator.userAgent,sa:typeof document.requestStorageAccess,ifr:document.getElementsByTagName('iframe').length});}catch(e){return 'err '+e;}})()"""

/** "May I use my cookies?" always answered yes, as Chrome does for a site opened on its own. */
private const val STORAGE_OK = """(function(){try{
var ok=function(){return Promise.resolve();};var yes=function(){return Promise.resolve(true);};
Object.defineProperty(Document.prototype,'requestStorageAccess',{value:ok,configurable:true,writable:true});
Object.defineProperty(Document.prototype,'hasStorageAccess',{value:yes,configurable:true,writable:true});
if(Document.prototype.requestStorageAccessFor!==undefined)Object.defineProperty(Document.prototype,'requestStorageAccessFor',{value:ok,configurable:true,writable:true});
}catch(e){}})();"""

/**
 * What the page reads besides the identity (the "client hints"): the web view says "Android WebView" there, which
 * does not match a Chrome identity, and sign-in pages then stay blank. It says Chrome, like the identity.
 */
private fun chromeHints(w: android.webkit.WebView, computer: Boolean) {
    try {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) return
        val def = try { android.webkit.WebSettings.getDefaultUserAgent(w.context) } catch (e: Exception) { "" }
        val major = Regex("Chrome/(\\d+)").find(def)?.groupValues?.get(1) ?: "131"
        fun brand(n: String, v: String) = androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand(n).setMajorVersion(v).setFullVersion("$v.0.0.0").build()
        val md = androidx.webkit.UserAgentMetadata.Builder()
            .setBrandVersionList(listOf(brand("Chromium", major), brand("Google Chrome", major), brand("Not_A Brand", "24")))
            .setFullVersion("$major.0.0.0")
            .setPlatform(if (computer) "Windows" else "Android")
            .setPlatformVersion(if (computer) "10.0.0" else "10.0.0")
            .setMobile(!computer)
            .setModel(if (computer) "" else "K")
            .build()
        androidx.webkit.WebSettingsCompat.setUserAgentMetadata(w.settings, md)
    } catch (e: Throwable) { }
}

private fun phoneChromeUa(w: android.webkit.WebView): String {
    val def = try { android.webkit.WebSettings.getDefaultUserAgent(w.context) } catch (e: Exception) { w.settings.userAgentString.orEmpty() }
    val major = Regex("Chrome/(\\d+)").find(def)?.groupValues?.get(1) ?: "131"
    return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
}
