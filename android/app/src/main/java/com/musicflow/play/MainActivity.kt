package com.musicflow.play

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.musicflow.play.data.Backup
import com.musicflow.play.dj.DjActivity
import com.musicflow.play.online.Online
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.AppUi
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.TdTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The only screen of the app: everything is drawn with Jetpack Compose (no web page, no Python). */
class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ROUTE = "route"
        const val EXTRA_ALBUM = "album"
        const val EXTRA_URIS = "uris"
    }

    private lateinit var m: AppModel
    private var afterSystem: (() -> Unit)? = null
    private var started = false

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }

    private val systemAsk = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val then = afterSystem; afterSystem = null
        if (r.resultCode == RESULT_OK) then?.invoke() else m.say("Android did not allow it")
    }

    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) lifecycleScope.launch {
            try {
                val text = Backup.export()
                withContext(Dispatchers.IO) { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
                m.say("Backup saved")
            } catch (e: Exception) { m.say("The backup did not work: ${e.message}") }
        }
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
                m.say(Backup.import(text))
            } catch (e: Exception) { m.say("This file is not a Tunedrift backup") }
        }
    }

    private var afterImage: ((ByteArray) -> Unit)? = null
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val then = afterImage; afterImage = null
        if (uri != null && then != null) lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    val raw = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    // The same reading of a picture as the covers (made smaller while it is read, never past 1200 px).
                    val bmp = com.musicflow.play.media.Artwork.decodeBytes(raw, 1200)!!
                    java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
                } catch (e: Exception) { null }
            }
            if (bytes != null) then(bytes) else m.say("This picture can't be read")
        }
    }

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // "primary:Music/Rap" → "Music/Rap/", the form the scanner compares with.
            val id = try { DocumentsContract.getTreeDocumentId(uri) } catch (e: Exception) { "" }
            val rel = id.substringAfter(':', "").trim('/')
            if (rel.isNotEmpty()) {
                Td.prefs.folders.value = Td.prefs.folders.value + "$rel/"
                Td.repo.scanNow()
                m.say("Folder added")
            }
        }
    }

    /** The songs already there (their title and artist, and their files), to tell the new ones. */
    private var knownSongs: Set<String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val safe = CrashLog.opening()
        // Chromecast: started once the first screen is shown (it slowed the opening of the app).
        lifecycleScope.launch { kotlinx.coroutines.delay(1500); try { com.musicflow.play.player.Cast.init(this@MainActivity) } catch (e: Throwable) { } }
        m = AppModel(lifecycleScope)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(5000)
            CrashLog.opened()
            if (safe) m.say("Tunedrift stopped twice while opening: a simple look is on. Change it in Settings → Look.")
        }
        // The downloads that were waiting when the app was closed go on.
        if (savedInstanceState == null) lifecycleScope.launch { kotlinx.coroutines.delay(3000); withContext(Dispatchers.IO) { Online.resumeQueue() } }
        newSongs()
        // The first song of the internet of the day starts faster (see Online.warm).
        if (savedInstanceState == null) lifecycleScope.launch { kotlinx.coroutines.delay(2500); com.musicflow.play.online.Online.warm() }
        com.musicflow.play.online.SpotifyAccount.host = { findViewById(android.R.id.content) }
        // Imported playlists (Spotify, Deezer, YouTube) follow their source: synced again when they are old.
        if (savedInstanceState == null) lifecycleScope.launch { kotlinx.coroutines.delay(4000); com.musicflow.play.online.Dynamic.syncStale() }
        // Pieces of downloads and conversions left by a crash or a stop: deleted by themselves, so they never fill the device.
        if (savedInstanceState == null) lifecycleScope.launch {
            kotlinx.coroutines.delay(8000)
            withContext(Dispatchers.IO) { try { com.musicflow.play.online.Diagnostic.clean(this@MainActivity) } catch (e: Throwable) { } }
        }
        m.askSystem = { sender, then ->
            afterSystem = then
            try { systemAsk.launch(IntentSenderRequest.Builder(sender).build()) } catch (e: Exception) { afterSystem = null }
        }
        // Songs converted on the phone: the originals Android must allow to delete, asked once for all of them.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                com.musicflow.play.online.Shrink.state.collect { st ->
                    if (!st.askDelete || st.running) return@collect
                    com.musicflow.play.online.Shrink.askedDelete()
                    val sender = com.musicflow.play.media.Tags.deleteRequest(this@MainActivity, st.originals) ?: return@collect
                    m.askSystem(sender) { com.musicflow.play.online.Shrink.forgetOriginals(); Td.repo.scanNow(); m.say("Originals deleted") }
                }
            }
        }
        // Songs moved into one folder: the originals Android must allow to delete, asked once for all of them.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                com.musicflow.play.media.Gather.state.collect { st ->
                    if (!st.askDelete || st.running) return@collect
                    com.musicflow.play.media.Gather.askedDelete()
                    val sender = com.musicflow.play.media.Tags.deleteRequest(this@MainActivity, st.originals) ?: return@collect
                    m.askSystem(sender) { com.musicflow.play.media.Gather.forgetOriginals(); Td.repo.scanNow(); m.say("Songs moved") }
                }
            }
        }
        // Songs repaired by themselves (see SongCheck): said once.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                com.musicflow.play.media.SongCheck.message.collect { t -> if (t.isNotEmpty()) { com.musicflow.play.media.SongCheck.message.value = ""; m.say(t) } }
            }
        }
        // Exact copies of a file (same name and type): deleted by themselves, once the library is read and nothing is
        // being converted. Android asks once for all of them; a refused list is not asked again until it changes.
        lifecycleScope.launch {
            var lastAsked = emptySet<String>()
            kotlinx.coroutines.flow.combine(Td.repo.library, com.musicflow.play.online.Shrink.state, com.musicflow.play.media.Gather.state) { lib, st, g -> lib to (st.running || g.running) }
                .collectLatest { (lib, converting) ->
                    if (converting || lib.songs.isEmpty() || !Td.prefs.dedupeAuto.value) return@collectLatest
                    kotlinx.coroutines.delay(4000)
                    val copies = withContext(Dispatchers.Default) { com.musicflow.play.media.Dedupe.groups(lib.songs).flatMap { g -> g.drop(1).map { it.uri } }.toSet() }
                    if (copies.isEmpty() || copies == lastAsked) return@collectLatest
                    lastAsked = copies
                    val n = withContext(Dispatchers.IO) { com.musicflow.play.media.Dedupe.clean(this@MainActivity, lib.songs) }
                    if (n > 0 && com.musicflow.play.media.Dedupe.state.value.pending.isEmpty()) m.say("${n} duplicate ${if (n == 1) "file" else "files"} deleted")
                }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                com.musicflow.play.media.Dedupe.state.collect { st ->
                    if (!st.ask) return@collect
                    com.musicflow.play.media.Dedupe.asked()
                    val sender = com.musicflow.play.media.Tags.deleteRequest(this@MainActivity, st.pending) ?: return@collect
                    m.askSystem(sender) { com.musicflow.play.media.Dedupe.done(); Td.repo.scanNow(); m.say("${st.pending.size} duplicate ${if (st.pending.size == 1) "file" else "files"} deleted") }
                }
            }
        }
        m.openDj = { song, deck ->
            startActivity(Intent(this, DjActivity::class.java).apply {
                if (song != null) putExtra(DjActivity.EXTRA_URI, song.uri)
                putExtra(DjActivity.EXTRA_DECK, deck)
            })
        }
        m.pickFolder = { try { pickTree.launch(null) } catch (e: Exception) { } }
        m.pickImage = { then ->
            afterImage = then
            try { pickImage.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } catch (e: Exception) { afterImage = null }
        }
        m.exportBackup = {
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            try { saveBackup.launch("Tunedrift-$day.json") } catch (e: Exception) { }
        }
        m.importBackup = { try { openBackup.launch(arrayOf("application/json", "text/*", "application/octet-stream")) } catch (e: Exception) { } }

        setContent {
            TdTheme {
                val look = LocalTd.current
                LaunchedEffect(look.dark) {
                    val bar = if (look.dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    enableEdgeToEdge(bar, bar)
                }
                AppUi(m)
            }
        }
        handle(intent)
        askAndStart()
    }

    /**
     * New music on the phone (copied from a computer, received from someone…): said once, with how many songs. Not
     * for the downloads of the app (they have their own message), nor for songs moved or converted.
     */
    private fun newSongs() {
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                fun key(s: com.musicflow.play.data.Song) = com.musicflow.play.online.Remote.key(s.title, s.artist)
                Td.repo.library.collectLatest { lib ->
                    if (lib.songs.isEmpty()) return@collectLatest
                    // Several files copied one after the other: said together, once they are all there.
                    val before = knownSongs
                    if (before != null) kotlinx.coroutines.delay(3000)
                    val now = withContext(Dispatchers.Default) { lib.songs.associateBy { key(it) } }
                    // Their files too: a song whose title was edited is not a new one.
                    knownSongs = before.orEmpty() + now.keys + lib.byUri.keys
                    if (before == null) return@collectLatest
                    val mine = Online.queue.value.map { com.musicflow.play.online.Remote.key(it.song.title, it.song.artist) }.toSet()
                    val fresh = now.filterKeys { it !in before && it !in mine }.values.filter { it.uri !in before && !Online.isOwnDownload(it) }
                    if (fresh.isNotEmpty()) m.say(if (fresh.size == 1) "New song added: ${fresh.first().title}" else "${fresh.size} new songs added")
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        i ?: return
        // The shortcuts of the app's icon (see Shortcuts): play at once, the player opens.
        i.getStringExtra(EXTRA_ROUTE)?.takeIf { it.startsWith("play-") }?.let { r ->
            lifecycleScope.launch {
                Td.repo.loaded.first { it }
                kotlinx.coroutines.withTimeoutOrNull(15_000) { Td.repo.library.first { it.songs.isNotEmpty() } }
                val lib = Td.repo.library.value
                when {
                    r == "play-shuffle" -> Td.player.play(lib.songs, 0, shuffle = true)
                    r == "play-downloaded" -> {
                        // Just downloaded: wait for them to be in the library.
                        val uris = i.getStringArrayExtra(EXTRA_URIS).orEmpty().toList()
                        val songs = kotlinx.coroutines.withTimeoutOrNull(10_000) { Td.repo.library.first { l -> uris.any { l.byUri.containsKey(it) } } }
                            ?.let { l -> uris.mapNotNull { l.byUri[it] } }.orEmpty()
                        if (songs.isNotEmpty()) Td.player.play(songs, 0) else m.say("These songs are not in the library yet")
                    }
                    r == "play-favorites" -> Td.player.play(lib.favorites.ifEmpty { lib.songs }, 0, shuffle = lib.favorites.isEmpty())
                    r.startsWith("play-playlist:") -> {
                        val id = r.substringAfter(':').toLongOrNull()
                        val p = kotlinx.coroutines.withTimeoutOrNull(5_000) { Td.repo.playlists.first { l -> l.any { it.id == id } } }?.firstOrNull { it.id == id }
                        if (p != null) Td.player.play(if (Online.supported) p.entries.map { it.song } else p.songs, 0) else m.say("This playlist is no longer there")
                    }
                }
                m.nowOpen = true
            }
        }
        when (i.getStringExtra(EXTRA_ROUTE) ?: i.getStringExtra(PlayerWidget.EXTRA_ACTION)) {
            "now" -> { m.nowOpen = true; m.nowPane = "cover" }
            "queue" -> { m.nowOpen = true; m.nowPane = "queue" }
            "lyrics" -> { m.nowOpen = true; m.nowPane = "lyrics" }
            "download", "import" -> if (!Td.isPlay) m.tab(Route.Import)
            "spotify-login" -> if (Online.supported) { m.tab(Route.Import); m.spotifyLogin = true }
            "settings" -> m.go(Route.Settings())
            "settings-playback" -> m.go(Route.Settings("playback"))
            "settings-sound" -> m.go(Route.Settings("sound"))
            "sound" -> { m.nowOpen = true; m.soundOpen = true }
            "library" -> m.tab(Route.Library)
            "playlists" -> m.tab(Route.Playlists)
            // The smart playlist editor, with a rule on the format (the automatic tests: every format is in the library).
            "smart" -> {
                m.tab(Route.Playlists)
                m.smartEdit = com.musicflow.play.ui.SmartEdit(null, "Lossless", com.musicflow.play.data.SmartRules(
                    rules = listOf(com.musicflow.play.data.Rule("format", "is", "flac")), sort = "title"))
            }
            "settings-storage" -> m.go(Route.Settings("storage"))
            "stats" -> { m.nowOpen = false; m.go(Route.Stats) }
            "settings-downloads" -> m.go(Route.Settings("downloads"))
            "explore" -> m.tab(Route.Explore)
            "dj" -> m.openDj(null, 0)
            // Car mode: big buttons on the phone (cars without Android Auto, Bluetooth only).
            "car" -> m.carMode = true
        }
        if (i.getBooleanExtra(UpdateManager.EXTRA_INSTALLER, false)) {
            UpdateManager.clearNotification(this)
            Updates.installApk(this)
        }
        // A new release of a followed artist (notification): its album in Explore.
        i.getLongExtra(EXTRA_ALBUM, 0L).takeIf { it > 0 }?.let { m.tab(Route.Explore); m.go(Route.WebAlbum(it)) }
        i.removeExtra(EXTRA_ALBUM)
        // Songs sent by a friend: tunedrift://receive?l=<the friend's link> (the page of the QR code).
        // Back from Spotify's sign-in page in the browser (tunedrift://spotify): the Import screen, where the account shows.
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "tunedrift" && i.data?.host == "spotify") {
            if (Online.supported) m.tab(Route.Import)
            i.data = null
        }
        // Paired with the computer (its QR code): remembered, then synced now and every hour on the same Wi-Fi.
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "tunedrift" && i.data?.host == "pair") {
            val l = i.data?.getQueryParameter("l").orEmpty()
            i.data = null
            val ok = try { com.musicflow.play.online.PcLink.parse(l); true } catch (e: Exception) { false }
            if (!ok) m.say("This QR code is not a Tunedrift computer.")
            else {
                Td.prefs.pcLink.value = l.trim(); Td.prefs.pcPaired.value = true; Td.prefs.pcPaused.value = false; Td.prefs.pcStatus.value = ""
                com.musicflow.play.online.PcSync.schedule(applicationContext)
                m.tab(Route.Import)
                m.say("Computer paired: syncing…")
                lifecycleScope.launch {
                    val msg = try { com.musicflow.play.online.PcLink.syncAll() } catch (e: Exception) { e.message ?: "The computer did not answer." }
                    m.say(msg)
                }
            }
        }
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "tunedrift") {
            val l = i.data?.getQueryParameter("l").orEmpty()
            if (!Online.supported) m.say("Receiving is in the GitHub version: use the download links of the page.")
            else if (l.isNotEmpty()) { m.tab(Route.Import); m.sharedLink = "friend:$l" }
            i.data = null
        }
        // A link shared to Tunedrift ("Share" → Tunedrift) from YouTube, Spotify, Deezer…: one song downloads at once,
        // a playlist or an album opens in the import preview.
        if (i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            val text = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            i.action = null
            if (!Online.supported) m.say("Downloads are only in the GitHub version of Tunedrift.")
            else if (text.isNotBlank()) {
                m.tab(Route.Import)
                lifecycleScope.launch {
                    val song = try { com.musicflow.play.online.Importer.single(text) } catch (e: Exception) { null }
                    if (song != null) { Online.download(listOf(song)); m.say("Downloading “${song.title}”") }
                    else m.sharedLink = text
                }
            }
        }
        // Opened from a file manager ("Open with Tunedrift"): play that file.
        if (i.action == Intent.ACTION_VIEW && i.data != null) playUri(i.data!!)
        // "Play … on Tunedrift" from the voice assistant.
        if (i.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) lifecycleScope.launch {
            Td.repo.loaded.first { it }
            val q = i.getStringExtra(android.app.SearchManager.QUERY).orEmpty()
            val lib = Td.repo.library.value
            val songs = if (q.isBlank()) lib.songs.shuffled() else lib.search(q).take(100)
            if (songs.isNotEmpty()) { Td.player.play(songs, 0, shuffle = q.isBlank()); m.nowOpen = true } else m.say("Nothing found for “$q”")
        }
        i.removeExtra(EXTRA_ROUTE); i.removeExtra(PlayerWidget.EXTRA_ACTION); i.removeExtra(UpdateManager.EXTRA_INSTALLER)
    }

    private fun playUri(uri: Uri) {
        lifecycleScope.launch {
            Td.player.connect()
            val lib = Td.repo.library.value
            // A file manager gives its own address for a song: the song of the library with the same file name and
            // size is played instead, with its own title, artist, album, cover and heart.
            val s = lib.byUri[uri.toString()] ?: withContext(Dispatchers.IO) { sameFile(uri, lib.songs) }
            if (s != null) Td.player.play(listOf(s), 0)
            else {
                val (title, artist, album) = withContext(Dispatchers.IO) { fileInfo(uri) }
                Td.player.playUri(uri, title, artist, album)
            }
            m.nowOpen = true
        }
    }

    private fun sameFile(uri: Uri, songs: List<com.musicflow.play.data.Song>): com.musicflow.play.data.Song? = try {
        var name = ""; var size = -1L
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { name = c.getString(0).orEmpty(); if (!c.isNull(1)) size = c.getLong(1) }
        }
        val path = if (uri.scheme == "file") uri.path.orEmpty() else ""
        when {
            path.isNotEmpty() -> songs.firstOrNull { it.path == path }
            name.isEmpty() -> null
            else -> songs.filter { it.path.substringAfterLast('/') == name }.let { same ->
                same.firstOrNull { size > 0 && it.size == size } ?: same.singleOrNull()
            }
        }
    } catch (e: Exception) { null }

    /** Title, artist and album of a file opened from another app: its tags, else its name ("Artist - Title.m4a").
     *  Without this a file from the Files app showed only a number (its id in Android's media index) and no artist. */
    private fun fileInfo(uri: Uri): Triple<String, String, String> {
        var title = ""; var artist = ""; var album = ""
        try {
            android.media.MediaMetadataRetriever().apply {
                try {
                    setDataSource(this@MainActivity, uri)
                    title = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
                    artist = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
                    album = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
                } finally { release() }
            }
        } catch (e: Exception) { }
        var name = ""
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0).orEmpty()
            }
        } catch (e: Exception) { }
        val base = name.substringBeforeLast('.').trim()
        if (title.isEmpty() && base.isNotEmpty()) {
            if (artist.isEmpty() && base.contains(" - ")) {
                val (a, t) = com.musicflow.play.data.Library.fromFileName(base, Td.prefs.dlNaming.value == "title-artist")
                artist = a; title = t
            }
            else title = base
        }
        if (artist == "<unknown>") artist = ""
        return Triple(title, artist, album)
    }

    private fun askAndStart() {
        val need = ArrayList<String>()
        val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, audio) != PackageManager.PERMISSION_GRANTED) need.add(audio)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isEmpty()) start() else askPermissions.launch(need.toTypedArray())
    }

    private fun start() {
        if (started) { Td.repo.scanNow(); return }
        started = true
        // A song whose writing was cut (the app stopped in the middle) is written again, whole, before anything else.
        lifecycleScope.launch(Dispatchers.IO) {
            try { com.musicflow.play.media.SongFiles.finishWriting(applicationContext) } catch (e: Exception) { }
            Td.repo.scanNow()
        }
        Td.repo.watchMediaStore()
        Td.player.connect()
        // What is not needed for the first screen starts a little later, so the app opens faster.
        lifecycleScope.launch {
            kotlinx.coroutines.delay(3000)
            // New releases of the followed artists: looked for in the background; the ones waiting download now.
            try { com.musicflow.play.online.Releases.schedule(applicationContext) } catch (e: Exception) { }
            // Passive updates: a new version downloaded once a day in the background, even with the app closed.
            try { UpdateWorker.schedule(applicationContext) } catch (e: Exception) { }
            try { com.musicflow.play.online.Releases.downloadWaiting() } catch (e: Exception) { }
            // Songs heard often from the internet that waited for Wi-Fi.
            try { Online.keepWaiting() } catch (e: Exception) { }
            // The update file of a version now installed (or older) is deleted by itself.
            if (!Td.isPlay) withContext(Dispatchers.IO) { try { UpdateManager.readyVersion(applicationContext) } catch (e: Exception) { } }
        }
        // The shortcuts of the app's icon follow the playlists.
        lifecycleScope.launch { Td.repo.playlists.collect { Shortcuts.update(applicationContext, it); PlayerWidget.draw(applicationContext) } }
        // Automatic backup: restored by itself after a new install (Android brings it back from the Google account),
        // then written again once a day at least.
        lifecycleScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(90_000) { Td.repo.library.first { it.songs.isNotEmpty() } } ?: return@launch
            Backup.autoRestore(this@MainActivity)?.let { m.say("Your backup is back: $it") }
            Backup.autoSave(this@MainActivity, 20 * 3600_000L)
            // The daily mixes of the day (once a day).
            try { com.musicflow.play.online.DailyMix.refresh() } catch (e: Exception) { }
            // Phone ↔ computer (favorites, stars, playlists), when a computer is linked and on: once an hour at most.
            com.musicflow.play.online.PcSync.schedule(applicationContext)
            launch { Td.player.state.collect { if (it.playing) { com.musicflow.play.online.PcRemote.streaming = false; com.musicflow.play.online.PcRemote.start() } } }
            if (Td.prefs.pcLink.value.isNotBlank() && !Td.prefs.pcPaused.value && System.currentTimeMillis() - Td.prefs.pcSynced.value > 5 * 60_000L)
                try { com.musicflow.play.online.PcLink.syncAll() } catch (e: Exception) { }
        }
        checkUpdate()
        showNews()
    }

    /**
     * Once after each update: a short window with what is new in this version (and where the help is). In beta test,
     * the same window offers to confirm the test version or report a bug; then, every 3 days while a test version is
     * not confirmed, it comes back as a reminder.
     */
    private fun showNews() {
        if (BuildConfig.CI_TEST) return
        val v = BuildConfig.VERSION_NAME
        val updated = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            info.lastUpdateTime > info.firstInstallTime + 1000
        } catch (e: Exception) { false }
        val seen = Td.prefs.newsSeen.value
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1500)
            val test = if (Beta.active) Beta.isTestVersion() == true else false
            if (seen != v && (seen.isNotEmpty() || updated)) {
                Td.prefs.newsSeen.value = v
                Td.prefs.betaRemindedAt.value = System.currentTimeMillis()
                m.news = com.musicflow.play.ui.News(v, withContext(Dispatchers.IO) { Beta.news(this@MainActivity) }, test)
            } else if (seen != v) {
                Td.prefs.newsSeen.value = v  // a new install: nothing new to tell
            } else if (test && System.currentTimeMillis() - Td.prefs.betaRemindedAt.value > 3 * 86400_000L) {
                Td.prefs.betaRemindedAt.value = System.currentTimeMillis()
                m.news = com.musicflow.play.ui.News(v, "", true)
            }
        }
    }

    /** An update offered once in this opening of the app (not again at each return to it). */
    private var offered = ""

    /**
     * Each time the app opens (and when it comes back after an hour): a newer version on GitHub is looked for, downloaded
     * quietly, then offered on the screen with an "Install" button (and in a notification). Can be turned off in
     * Settings → About.
     */
    private fun checkUpdate() {
        if (Td.isPlay || BuildConfig.CI_TEST || !Td.prefs.autoUpdates.value) return
        lifecycleScope.launch {
            Td.prefs.sp.edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply()
            val said = try { Updates.check(this@MainActivity, quiet = true) } catch (e: Exception) { "" }
            val ready = try { withContext(Dispatchers.IO) { UpdateManager.readyVersion(this@MainActivity).trim('v') } } catch (e: Exception) { "" }
            if (ready.isNotEmpty() && Updates.newer(ready, BuildConfig.VERSION_NAME) && UpdateManager.file(this@MainActivity).exists()) {
                if (offered == ready) return@launch
                offered = ready
                m.confirm = com.musicflow.play.ui.Confirm("Tunedrift $ready is ready", "A new version is downloaded. Install it now? Your library, playlists and settings stay.", "Install", false) {
                    UpdateManager.clearNotification(this@MainActivity); Updates.installApk(this@MainActivity)
                }
            } else if (said.startsWith("Tunedrift ") && said.contains(" is out")) {
                // Not downloaded (mobile data with "Wi-Fi only", or no file): said, with a button to get it now.
                val v = said.removePrefix("Tunedrift ").substringBefore(' ')
                if (offered == v) return@launch
                offered = v
                m.confirm = com.musicflow.play.ui.Confirm("Tunedrift $v is out", "Download and install it now?", "Download", false) {
                    Updates.checkInBackground(this@MainActivity)
                    m.say("Downloading Tunedrift $v…")
                }
            }
        }
    }

    /** The app is left: the automatic backup is written if the last one is older than 6 hours. */
    override fun onStop() {
        super.onStop()
        if (started) Td.repo.scope.launch { try { Backup.autoSave(applicationContext) } catch (e: Exception) { } }
    }

    override fun onPause() {
        super.onPause()
        com.musicflow.play.online.PcRemote.visible = false
    }

    override fun onResume() {
        super.onResume()
        // The remote control with the computer (see PcRemote): while the app shows or plays.
        com.musicflow.play.online.PcRemote.visible = true
        com.musicflow.play.online.PcRemote.start()
        // Back in the app after a while: an update is looked for again.
        if (started && System.currentTimeMillis() - Td.prefs.sp.getLong("updateCheckedAt", 0L) > 3600_000L) checkUpdate()
        if (started) Td.player.connect()
        // Back in the app: the paired computer is synced again (both ways), at most every 5 minutes.
        if (started && Td.prefs.pcLink.value.isNotBlank() && !Td.prefs.pcPaused.value && System.currentTimeMillis() - Td.prefs.pcSynced.value > 5 * 60_000L)
            lifecycleScope.launch { try { com.musicflow.play.online.PcLink.syncAll() } catch (e: Exception) { } }
    }
}
