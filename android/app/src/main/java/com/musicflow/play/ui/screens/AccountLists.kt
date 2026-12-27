package com.musicflow.play.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Library
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Prompt
import com.musicflow.play.ui.contentPadding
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
import com.musicflow.play.online.Dynamic
import com.musicflow.play.online.ImportPreview
import com.musicflow.play.online.Importer
import com.musicflow.play.online.SpotifyAccount
import com.musicflow.play.online.YouTubeAccount
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Card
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
internal data class AccList(val id: String, val name: String, val count: Int, val image: String, val liked: Boolean)

/** The playlists are read again by themselves when the last reading is older than this. */
private const val STALE_MS = 12 * 60 * 60 * 1000L

/**
 * Library › Playlists: the playlists of the Spotify account and of the YouTube account, each in its own section.
 * A tap adds one to the app's playlists at once, without a question (it then stays in sync), and opens it; it only
 * opens it when it is already there. Its page has the button to download all its songs.
 * Not connected: a button to connect. Connected but no playlist: a button to create one there.
 */
/** What the screens need of one account (Spotify or YouTube). */
internal class AccSpec(
    val service: String, val connected: Boolean, val prefix: String,
    val cached: () -> List<AccList>?, val cachedAt: () -> Long, val read: suspend () -> List<AccList>,
    val source: (String) -> String, val preview: suspend (String, suspend (ImportPreview) -> Unit) -> ImportPreview, val connect: () -> Unit, val createUrl: String,
)

private fun spec(m: AppModel, kind: String): AccSpec = if (kind == "youtube") AccSpec(
    "YouTube", YouTubeAccount.connected(), "youtube:",
    cached = { YouTubeAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image, it.id == "LM") } },
    cachedAt = { YouTubeAccount.cachedAt() },
    read = { YouTubeAccount.playlists().map { AccList(it.id, it.name, it.count, it.image, it.id == "LM") } },
    source = { id -> "youtube:account:" + id.filter { it.isLetterOrDigit() || it == '_' || it == '-' } },
    preview = { id, onPart -> YouTubeAccount.preview(id, onPart) },
    connect = { m.youtubeLogin = true; m.tab(Route.Import) },
    createUrl = "https://music.youtube.com/library/playlists",
) else AccSpec(
    "Spotify", SpotifyAccount.connected(), "spotify:",
    cached = { SpotifyAccount.cached()?.map { AccList(it.id, it.name, it.count, it.image, it.id == "liked") } },
    cachedAt = { SpotifyAccount.cachedAt() },
    read = { SpotifyAccount.playlists().map { AccList(it.id, it.name, it.count, it.image, it.id == "liked") } },
    source = { id -> "spotify:account:" + if (id == "liked") "liked" else id.filter { it.isLetterOrDigit() } },
    preview = { id, onPart -> SpotifyAccount.preview(id, onPart) },
    connect = { m.spotifyLogin = true; m.tab(Route.Import) },
    createUrl = "https://open.spotify.com/collection/playlists",
)

/** The account's playlists: shown at once from the last reading, read again by itself when old, or by hand. */
internal class AccState(val sp: AccSpec, val m: AppModel) {
    var shown by mutableStateOf(if (sp.connected) sp.cached() else null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    /** The playlist being added: a second tap meanwhile does not add it twice. */
    var adding by mutableStateOf("")
    fun refresh() {
        if (busy) return
        busy = true; error = ""
        m.scope.launch {
            try { shown = sp.read() } catch (e: Exception) { error = e.message ?: "${sp.service} did not answer." }
            busy = false
        }
    }
    fun tap(l: AccList, lists: List<Playlist>) {
        val mine = lists.firstOrNull { it.row.source == sp.source(l.id) }
        if (mine != null) m.go(Route.Playlist(mine.id))
        else if (adding.isEmpty()) { adding = l.id; add(m, l, sp) { adding = "" } }
    }
}

@Composable
internal fun rememberAcc(m: AppModel, kind: String): AccState {
    val st = remember(kind) { AccState(spec(m, kind), m) }
    LaunchedEffect(kind) { if (st.sp.connected && (st.shown == null || System.currentTimeMillis() - st.sp.cachedAt() > STALE_MS)) st.refresh() }
    return st
}

/**
 * Library › Playlists: the playlists of the Spotify account and of the YouTube account, each in its own section.
 * A tap adds one to the app's playlists at once, without a question (it then stays in sync), and opens it; it only
 * opens it when it is already there. Its page has the button to download all its songs.
 * Not connected: a button to connect. Connected but no playlist: a button to create one there.
 */
@Composable
fun AccountPlaylists(m: AppModel, lists: List<Playlist>) {
    AccountSection(lists, "Spotify playlists", rememberAcc(m, "spotify"))
    AccountSection(lists, "YouTube playlists", rememberAcc(m, "youtube"))
}

@Composable
private fun ConnectPanel(sp: AccSpec) {
    val look = LocalTd.current
    Panel {
        Txt("Connect your ${sp.service} account to see all its playlists here, private ones included, and add them to yours in one tap.", Type.t2, look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Btn("Connect ${sp.service}", sp.connect, icon = Ic.person, kind = BtnKind.Primary)
    }
}

@Composable
private fun NonePanel(st: AccState) {
    val look = LocalTd.current
    val uri = LocalUriHandler.current
    val sp = st.sp
    Panel {
        Txt(st.error.ifEmpty { "No playlist in your ${sp.service} account yet. Create one there, or send one of yours to ${sp.service} from its page (send button)." },
            Type.t2, if (st.error.isNotEmpty()) look.p.err else look.muted, maxLines = 3)
        Spacer(Modifier.height(10.dp))
        Btn("Create one on ${sp.service}", { try { uri.openUri(sp.createUrl) } catch (e: Exception) { } }, icon = Ic.plus, kind = BtnKind.Primary)
    }
}

@Composable
private fun AccountSection(lists: List<Playlist>, title: String, st: AccState) {
    val look = LocalTd.current
    val sp = st.sp
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Section(title, Modifier.weight(1f))
        if (sp.connected) IconBtn(Ic.refresh, { st.refresh() }, size = 36.dp, plain = true, on = st.busy)
    }
    if (!sp.connected) { ConnectPanel(sp); return }
    val all = st.shown.orEmpty()
    if (all.isEmpty() && st.busy) { Txt("Reading your ${sp.service} playlists…", Type.t2, look.muted); return }
    if (all.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(all, key = { it.id }) { l ->
            val mine = lists.firstOrNull { it.row.source == sp.source(l.id) }
            Card(l.name, if (mine != null) "In your playlists" else if (l.count >= 0) plural(l.count, "song") else sp.service, null, { st.tap(l, lists) },
                null, icon = if (l.liked) Ic.heart else Ic.list, width = 132.dp, url = l.image)
        }
    }
    // Only Liked Songs / Liked music: the account has no playlist of its own.
    if (all.none { !it.liked } && !st.busy) NonePanel(st)
    else if (st.error.isNotEmpty()) Txt(st.error, Type.t2, look.p.err, maxLines = 2)
}

/**
 * A tab of the Library: "spotify" or "youtube" (the playlists of that service: the ones already in Tunedrift, then the
 * other ones of the account), or "mine" (the playlists made in Tunedrift). Each with a search by name.
 * A long press on a playlist of Tunedrift opens its menu (open, rename, cover, delete…).
 */
@Composable
fun SourcePlaylistsScreen(m: AppModel, kind: String) {
    val look = LocalTd.current
    val lists by Td.repo.playlists.collectAsStateWithLifecycle()
    var find by remember(kind) { mutableStateOf("") }
    val st = if (kind == "mine") null else rememberAcc(m, kind)
    val f = Library.fold(find.trim())
    fun hit(name: String) = f.isEmpty() || Library.fold(name).contains(f)
    val inApp = lists.filter { p ->
        when (kind) {
            "mine" -> p.row.source.isEmpty() || p.isSmart
            else -> p.row.source.startsWith(st!!.sp.prefix)
        } && hit(p.name)
    }
    val others = st?.shown.orEmpty().filter { l -> lists.none { it.row.source == st!!.sp.source(l.id) } && hit(l.name) }
    val title = when (kind) { "spotify" -> "Spotify"; "youtube" -> "YouTube"; else -> "My playlists" }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = contentPadding(),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Head("Library", title, plural(inApp.size + others.size, "playlist"), Modifier.weight(1f))
                    if (st != null && st.sp.connected) IconBtn(Ic.refresh, { st.refresh() }, size = 38.dp, plain = true, on = st.busy)
                }
                Field(find, { find = it }, "Search in $title", Modifier.padding(bottom = 4.dp), icon = Ic.search)
                if (kind == "mine") Btn("New playlist", {
                    m.prompt = Prompt("New playlist", "", "Create", "Name") { name -> m.scope.launch { val id = Td.repo.createPlaylist(name); Td.repo.ready(id); m.go(Route.Playlist(id)) } }
                }, Modifier.padding(top = 8.dp), icon = Ic.plus, kind = BtnKind.Primary)
                if (st != null && !st.sp.connected) { Spacer(Modifier.height(10.dp)); ConnectPanel(st.sp) }
                if (inApp.isNotEmpty() && st != null) Section("In Tunedrift")
            }
        }
        gridItems(inApp, key = { "a" + it.id }) { p -> PlaylistCard(m, p) }
        if (st != null && st.sp.connected) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Section("In your ${st.sp.service} account")
                    if (st.shown.isNullOrEmpty() && st.busy) Txt("Reading your ${st.sp.service} playlists…", Type.t2, look.muted)
                    else if (st.shown.orEmpty().none { !it.liked } && !st.busy) NonePanel(st)
                    else if (others.isEmpty()) Txt(if (f.isNotEmpty()) "No other playlist named “${find.trim()}”." else "They are all in Tunedrift already.", Type.t2, look.muted)
                    if (st.error.isNotEmpty() && st.shown.orEmpty().any { !it.liked }) Txt(st.error, Type.t2, look.p.err, maxLines = 2)
                }
            }
            gridItems(others, key = { "o" + it.id }) { l ->
                Card(l.name, if (st.adding == l.id) "Adding…" else if (l.count >= 0) plural(l.count, "song") else st.sp.service, null, { st.tap(l, lists) },
                    null, icon = if (l.liked) Ic.heart else Ic.list, width = 400.dp, url = l.image)
            }
        }
        if (inApp.isEmpty() && others.isEmpty() && (st == null || st.sp.connected) && st?.busy != true) item(span = { GridItemSpan(maxLineSpan) }) {
            Empty(Ic.list, if (f.isNotEmpty()) "No playlist named “${find.trim()}”." else if (kind == "mine") "No playlist made here yet. Create one, then add songs from their menu (⋮)." else "No $title playlist yet.")
        }
    }
}

/** A playlist of Tunedrift as a card: a tap opens it, the button plays it, a long press opens its menu. */
@Composable
fun PlaylistCard(m: AppModel, p: Playlist, onTap: (() -> Unit)? = null) {
    val web = p.dynamic && com.musicflow.play.online.Online.supported
    val all = if (web) p.entries.map { it.song } else p.songs
    Card(p.name, (if (p.isSmart) "Smart · " else "") + plural(all.size, "song") + if (web) " · synced" else "", p.songs.firstOrNull(),
        onTap ?: { m.go(Route.Playlist(p.id)) }, if (onTap != null) null else ({ Td.player.play(all) }),
        icon = if (p.isSmart) Ic.star else Ic.list, width = 400.dp, mosaic = p.songs.distinctBy { it.albumKey }.take(4),
        url = p.shownCover(web), onLong = { m.playlistMenu = p.id })
}

/** Adds a playlist of an account: its page opens at once with its name and cover, the songs come in while it is open. */
private fun add(m: AppModel, l: AccList, sp: AccSpec, done: () -> Unit) {
    m.scope.launch {
        var pid = 0L
        try {
            val (id, fresh) = Dynamic.start(sp.source(l.id), l.name, l.image)
            pid = id
            Td.repo.ready(id)
            m.go(Route.Playlist(id))
            done()
            if (!fresh) return@launch
            val missing = Dynamic.fill(id) { onPart -> sp.preview(l.id, onPart) }.await()
            m.say(if (missing == 0) "“${l.name}”: every song is on your phone" else "“${l.name}” is ready: ${plural(missing, "song")} from the internet")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            // Nothing could be read: the empty playlist was taken away, its page closes.
            if (m.route == Route.Playlist(pid) && Td.db.playlists().playlist(pid) == null) m.back()
            m.say(e.message ?: "The import did not work.")
        } finally { done() }
    }
}
