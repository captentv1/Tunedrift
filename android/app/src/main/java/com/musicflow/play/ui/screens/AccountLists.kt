package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.musicflow.play.data.Playlist
import com.musicflow.play.online.ImportPreview
import com.musicflow.play.online.Importer
import com.musicflow.play.online.SpotifyAccount
import com.musicflow.play.online.YouTubeAccount
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

/** One playlist of the person's Spotify or YouTube account, as shown in Library › Playlists. */
private data class AccList(val id: String, val name: String, val count: Int, val image: String, val liked: Boolean)

/** The playlists are read again by themselves when the last reading is older than this. */
private const val STALE_MS = 12 * 60 * 60 * 1000L

/**
 * Library › Playlists: the playlists of the Spotify account and of the YouTube account, each in its own section.
 * A tap adds one to the app's playlists (it then stays in sync), or opens it when it is already there.
 * Not connected: a button to connect. Connected but no playlist: a button to create one there.
 */
@Composable
fun AccountPlaylists(m: AppModel, lists: List<Playlist>) {
    val spOn = remember { SpotifyAccount.connected() }
    val ytOn = remember { YouTubeAccount.connected() }
    AccountSection(
        m, lists, title = "Spotify playlists", service = "Spotify", connected = spOn,
        cached = { SpotifyAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image, it.id == "liked") } },
        cachedAt = { SpotifyAccount.cachedAt() },
        read = { SpotifyAccount.playlists().map { AccList(it.id, it.name, it.count, it.image, it.id == "liked") } },
        source = { id -> "spotify:account:" + if (id == "liked") "liked" else id.filter { it.isLetterOrDigit() } },
        preview = { id -> SpotifyAccount.preview(id) },
        connect = { m.spotifyLogin = true; m.tab(Route.Import) },
        createUrl = "https://open.spotify.com/collection/playlists",
    )
    AccountSection(
        m, lists, title = "YouTube playlists", service = "YouTube", connected = ytOn,
        cached = { YouTubeAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image, it.id == "LM") } },
        cachedAt = { YouTubeAccount.cachedAt() },
        read = { YouTubeAccount.playlists().map { AccList(it.id, it.name, it.count, it.image, it.id == "LM") } },
        source = { id -> "youtube:account:" + id.filter { it.isLetterOrDigit() || it == '_' || it == '-' } },
        preview = { id -> YouTubeAccount.preview(id) },
        connect = { m.youtubeLogin = true; m.tab(Route.Import) },
        createUrl = "https://music.youtube.com/library/playlists",
    )
}

@Composable
private fun AccountSection(
    m: AppModel, lists: List<Playlist>, title: String, service: String, connected: Boolean,
    cached: () -> List<AccList>?, cachedAt: () -> Long, read: suspend () -> List<AccList>,
    source: (String) -> String, preview: suspend (String) -> ImportPreview, connect: () -> Unit, createUrl: String,
) {
    val look = LocalTd.current
    val uri = LocalUriHandler.current
    var shown by remember { mutableStateOf(if (connected) cached() else null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun refresh() {
        if (busy) return
        busy = true; error = ""
        m.scope.launch {
            try { shown = read() } catch (e: Exception) { error = e.message ?: "$service did not answer." }
            busy = false
        }
    }
    // Shown at once from the last reading; read again by itself when it is old.
    LaunchedEffect(connected) { if (connected && (shown == null || System.currentTimeMillis() - cachedAt() > STALE_MS)) refresh() }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Section(title, Modifier.weight(1f))
        if (connected) IconBtn(Ic.refresh, { refresh() }, size = 36.dp, plain = true, on = busy)
    }
    if (!connected) {
        Panel {
            Txt("Connect your $service account to see all its playlists here, private ones included, and add them to yours in one tap.", Type.t2, look.muted, maxLines = 3)
            Spacer(Modifier.height(10.dp))
            Btn("Connect $service", connect, icon = Ic.person, kind = BtnKind.Primary)
        }
        return
    }
    val all = shown.orEmpty()
    if (all.isEmpty() && busy) { Txt("Reading your $service playlists…", Type.t2, look.muted); return }
    if (all.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(all, key = { it.id }) { l ->
            val mine = lists.firstOrNull { it.row.source == source(l.id) }
            Card(l.name, if (mine != null) "In your playlists" else if (l.count >= 0) plural(l.count, "song") else service, null, {
                if (mine != null) m.go(Route.Playlist(mine.id))
                else m.confirm = Confirm("Add “${l.name}”?",
                    "It joins your playlists with every song: the ones not on the phone play from the internet. It stays in sync with $service.",
                    "Add", false, other = "Add and download", onOther = { add(m, l.name, l.id, true, preview) }) { add(m, l.name, l.id, false, preview) }
            }, null, icon = if (l.liked) Ic.heart else Ic.list, width = 132.dp, url = l.image)
        }
    }
    // Only Liked Songs / Liked music: the account has no playlist of its own.
    if (all.none { !it.liked } && !busy) {
        Panel {
            Txt(if (error.isNotEmpty()) error else "No playlist in your $service account yet. Create one there, or send one of yours to $service from its page (send button).",
                Type.t2, if (error.isNotEmpty()) look.p.err else look.muted, maxLines = 3)
            Spacer(Modifier.height(10.dp))
            Btn("Create one on $service", { try { uri.openUri(createUrl) } catch (e: Exception) { } }, icon = Ic.plus, kind = BtnKind.Primary)
        }
    } else if (error.isNotEmpty()) Txt(error, Type.t2, look.p.err, maxLines = 2)
}

private fun add(m: AppModel, name: String, id: String, download: Boolean, preview: suspend (String) -> ImportPreview) {
    m.say("Reading “$name”…")
    m.scope.launch {
        try {
            val p = preview(id)
            val (pid, missing) = Importer.start(p, p.name.ifBlank { name }, download)
            m.say(when {
                missing == 0 -> "“$name”: every song is on your phone"
                download -> "“$name”: downloading $missing songs"
                else -> "“$name” added: $missing songs play from the internet"
            })
            m.go(Route.Playlist(pid))
        } catch (e: Exception) { m.say(e.message ?: "The import did not work.") }
    }
}
