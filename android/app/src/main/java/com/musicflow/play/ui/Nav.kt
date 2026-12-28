package com.musicflow.play.ui

import android.content.IntentSender
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.musicflow.play.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Route {
    data object Home : Route
    data object Library : Route
    data object Playlists : Route
    data object Import : Route
    data object Search : Route
    data class Settings(val section: String = "look") : Route
    data class Artist(val key: String) : Route
    data class Album(val key: String) : Route
    data class Folder(val path: String) : Route
    data class Playlist(val id: Long) : Route
    /** favorites, top, recent, never, played */
    data class Smart(val kind: String) : Route
    data class Genre(val name: String) : Route
    data object Stats : Route
    data object Duplicates : Route
    /** What the library misses: covers, info, lyrics, duplicates, broken files, with "Fix everything". */
    data object Health : Route
    /** Online (Deezer catalog): popular now, genres, followed artists, discoveries. */
    data object Explore : Route
    /** iRadio: the free radios of the whole world (Radio Browser). */
    data object Radio : Route
    data class WebArtist(val id: Long, val name: String = "") : Route
    data class WebAlbum(val id: Long) : Route
    /** A popular playlist found online (Deezer): listen, add to the library (synced), download. */
    data class WebPlaylist(val id: Long, val title: String = "") : Route
    /** Explore → Mixes → a decade (1930…2020), opened on one style or on the hits. */
    data class Era(val year: Int, val kind: String? = null) : Route
    /** A playlist found online by its link (Deezer, YouTube, Spotify). */
    data class WebList(val link: String, val title: String = "", val cover: String = "") : Route
}

data class Prompt(val title: String, val value: String, val ok: String, val hint: String = "", val onOk: (String) -> Unit)
/** A smart playlist in the rules editor: [id] null for a new one. */
data class SmartEdit(val id: Long?, val name: String, val rules: com.musicflow.play.data.SmartRules)
/** [other]: a second choice next to [ok] (Cancel then closes only with back). */
/** The window after an update: what is new in [version]; [test]: a test version to confirm (beta test). */
data class News(val version: String, val text: String, val test: Boolean)

data class Confirm(val title: String, val text: String, val ok: String, val danger: Boolean, val other: String = "", val onOther: () -> Unit = {}, val onOk: () -> Unit)

/** What the whole app shows: the page stack, the player screen, menus and dialogs. */
class AppModel(val scope: CoroutineScope) {
    val stack = mutableStateListOf<Route>(Route.Home)
    val route: Route get() = stack.last()

    var nowOpen by mutableStateOf(false)
    /** "cover", "lyrics" or "queue" */
    var nowPane by mutableStateOf("cover")
    var lyricsFull by mutableStateOf(false)
    /** Open the lyrics search of the song playing (from the settings). */
    var lyricsSearch by mutableStateOf(false)
    var menuSong by mutableStateOf<Song?>(null)
    var menuContext by mutableStateOf<MenuContext?>(null)
    var addTo by mutableStateOf<List<Song>?>(null)
    var editSong by mutableStateOf<Song?>(null)
    /** File details of a song (format, quality, size, where it is). */
    var infoSong by mutableStateOf<Song?>(null)
    /** Choose ringtone, notification or alarm for this song. */
    var ringSong by mutableStateOf<Song?>(null)
    var prompt by mutableStateOf<Prompt?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var news by mutableStateOf<News?>(null)
    var soundOpen by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    private var toastJob: Job? = null

    /** Set by the activity: asks Android for a permission (write a file), then runs the action again. */
    var askSystem: (IntentSender, () -> Unit) -> Unit = { _, _ -> }
    var openDj: (Song?, Int) -> Unit = { _, _ -> }
    /** Picks a picture in the gallery; the callback gets it as JPEG bytes (at most 1200 px). */
    var pickImage: ((ByteArray) -> Unit) -> Unit = { }
    /** Several songs to edit at once (an album, an artist). */
    var editMany by mutableStateOf<List<Song>?>(null)
    /** An album to fix with the info found online. */
    var fixAlbum by mutableStateOf<List<Song>?>(null)
    /** A playlist whose cover is being chosen. */
    var playlistCover by mutableStateOf<Long?>(null)
    /** A playlist's menu (long press on it): open, play, rename, cover, sync, delete. */
    var playlistMenu by mutableStateOf<Long?>(null)
    /** What a playlist's page does as soon as it shows, asked from the menu: its id, then "order" or "send". */
    var listAct by mutableStateOf<Pair<Long, String>?>(null)
    var carMode by mutableStateOf(false)
    /** A smart playlist being made or changed (its rules). */
    var smartEdit by mutableStateOf<SmartEdit?>(null)
    var pickFolder: () -> Unit = {}
    var exportBackup: () -> Unit = {}
    var importBackup: () -> Unit = {}
    /** A link shared to Tunedrift (a playlist, an album): the import screen opens its preview. */
    var sharedLink by mutableStateOf<String?>(null)
    /** Opens Spotify's sign-in from outside the Import screen (the "spotify-login" route). */
    var spotifyLogin by mutableStateOf(false)
    /** Opens YouTube's sign-in from outside the Import screen (Library › YouTube). */
    var youtubeLogin by mutableStateOf(false)
    /** Songs being sent to a friend (QR code over Wi-Fi), with the name of the list. */
    var sendSongs by mutableStateOf<Pair<String, List<Song>>?>(null)
    /** Party mode: the same window as "send to a friend", the friends add songs to the queue. */
    var party by mutableStateOf(false)
    /** The Cast window (Chromecast, TV). */
    var castOpen by mutableStateOf(false)
    /** The music video of the song playing (Video button of the player). */
    var videoOpen by mutableStateOf(false)
    /** The tools of the home screen (stats, party, check-up, duplicates, DJ, car mode, sleep timer). */
    var toolsOpen by mutableStateOf(false)
    /** The ⋮ of the player: mute, music video, full-screen lyrics, then the song's own menu. */
    var playerMore by mutableStateOf(false)
    fun openParty() { party = true; toPc = false; sendSongs = "Party" to com.musicflow.play.Td.repo.library.value.songs }
    /** Play on your computer: the same window, the songs of the phone are listened to from Tunedrift on a computer. */
    var toPc by mutableStateOf(false)
    fun openToPc() { party = false; toPc = true; sendSongs = "Your phone" to com.musicflow.play.Td.repo.library.value.songs }

    fun go(r: Route) {
        nowOpen = false
        if (stack.last() != r) stack.add(r)
    }

    fun tab(r: Route) {
        nowOpen = false
        stack.clear(); stack.add(r)
    }

    fun back(): Boolean {
        when {
            prompt != null -> prompt = null
            playerMore -> playerMore = false
            toolsOpen -> toolsOpen = false
            sendSongs != null -> { sendSongs = null; party = false }
            castOpen -> castOpen = false
            videoOpen -> videoOpen = false
            confirm != null -> confirm = null
            news != null -> news = null
            menuSong != null -> menuSong = null
            smartEdit != null -> smartEdit = null
            addTo != null -> addTo = null
            editSong != null -> editSong = null
            editMany != null -> editMany = null
            fixAlbum != null -> fixAlbum = null
            playlistCover != null -> playlistCover = null
            playlistMenu != null -> playlistMenu = null
            carMode -> carMode = false
            soundOpen -> soundOpen = false
            lyricsFull -> lyricsFull = false
            nowOpen -> nowOpen = false
            stack.size > 1 -> stack.removeAt(stack.lastIndex)
            stack.last() != Route.Home -> { stack.clear(); stack.add(Route.Home) }
            else -> return false
        }
        return true
    }

    fun say(text: String) {
        toast = text; undo = null
        toastJob?.cancel()
        toastJob = scope.launch { delay(2600); toast = null }
    }

    /** What the "Undo" button of the message does (after a deletion), or null. */
    var undo by mutableStateOf<(() -> Unit)?>(null)

    /** A message with an "Undo" button, for 6 seconds. */
    fun sayUndo(text: String, action: () -> Unit) {
        scope.launch {
            toast = text; undo = action
            toastJob?.cancel()
            toastJob = scope.launch { delay(6000); toast = null; undo = null }
        }
    }

    fun menu(song: Song, ctx: MenuContext? = null) { menuSong = song; menuContext = ctx }
}

/** Where a song menu was opened: lets it offer "Remove from this playlist" or "Remove from the queue". */
data class MenuContext(val playlistId: Long? = null, val queueIndex: Int? = null)
