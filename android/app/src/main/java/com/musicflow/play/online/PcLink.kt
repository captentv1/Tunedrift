package com.musicflow.play.online

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Tunedrift on a computer of the same Wi-Fi (started with run_lan.bat): its playlists are imported on the phone,
 * and the songs the phone does not have are copied from the computer (the files themselves, tags and covers included).
 */
object PcLink {
    data class PcList(val id: String, val name: String, val count: Int)

    class Pc(val base: String, val token: String)

    fun parse(link: String): Pc {
        val text = link.trim().let { if ("://" in it) it else "http://$it" }
        val u = Uri.parse(text)
        if (u.scheme !in setOf("http", "https") || u.host.isNullOrEmpty()) throw Exception("Paste the link shown by Tunedrift on the computer (http://…:5091/?t=…).")
        val t = u.getQueryParameter("t").orEmpty()
        if (t.isEmpty()) throw Exception("The link has no key (?t=…). Copy the whole link.")
        return Pc("${u.scheme}://${u.encodedAuthority}", t)
    }

    /** A call to the paired computer (the remote control): its answer, or null when it does not answer. */
    fun call(link: String, path: String, body: JSONObject): JSONObject? = try { post(parse(link), path, body) } catch (e: Exception) { null }

    /** The song of the phone with this title and artist (the same match as the sync), or null. */
    fun find(title: String, artist: String): com.musicflow.play.data.Song? {
        val k = key(title, artist)
        return com.musicflow.play.Td.repo.library.value.songs.firstOrNull { !Remote.isRemote(it.uri) && key(it.title, it.artist) == k }
    }

    /** The link of the computer's QR code (its sync port), not run_lan.bat's. */
    fun isPairLink(link: String): Boolean = try { Uri.parse(parse(link).base).port == 5092 } catch (e: Exception) { false }

    /** Why the computer does not answer. Said only after a try: a phone sharing its own connection has no Wi-Fi either. */
    private fun unreachable(): String {
        val wifi = try {
            val cm = com.musicflow.play.Td.app.getSystemService(android.net.ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) } == true }
        } catch (e: Exception) { true }
        return if (!wifi) "This phone is not on Wi-Fi. Turn Wi-Fi on, on the same network as the computer, then try again."
            else "Cannot reach the computer. Same Wi-Fi? Is Tunedrift open on it? If its address changed, scan its QR code again."
    }

    private fun get(pc: Pc, path: String): JSONObject {
        val url = pc.base + path + (if ("?" in path) "&" else "?") + "t=" + Uri.encode(pc.token)
        try {
            Online.http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").build()).execute().use { r ->
                if (r.code == 403) throw Exception("The computer refused (new code?). Scan its QR code again.")
                if (!r.isSuccessful) throw Exception("Error ${r.code} from the computer.")
                return JSONObject(r.body!!.string())
            }
        } catch (e: java.io.IOException) {
            throw Exception(unreachable())
        }
    }

    private fun post(pc: Pc, path: String, body: JSONObject): JSONObject? = try {
        val url = pc.base + path + "?t=" + Uri.encode(pc.token)
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        Online.http.newCall(req).execute().use { r -> if (r.isSuccessful) JSONObject(r.body!!.string()) else null }
    } catch (e: Exception) { null }

    /**
     * Phone ↔ computer: the favorites, the stars and the playlists (made by hand) are put together on both sides.
     * The songs are matched by title and artist; nothing is removed on either side. Returns what changed.
     */
    private val running = kotlinx.coroutines.sync.Mutex()

    /** What the sync does now ("Sending song 12 of 340…"), or null when none runs. */
    val progress = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** The sync goes on when the screen that asked for it is left. */
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** The same song on both sides: its title and main artist, without accents, spaces or signs. */
    private fun key(title: String, artist: String): String {
        val fold = com.musicflow.play.data.Library.Companion::fold
        return fold(title).filter { it.isLetterOrDigit() } + "|" + fold(com.musicflow.play.data.Library.mainArtistOf(artist)).filter { it.isLetterOrDigit() }
    }

    /**
     * The whole sync with the paired computer (QR code): the songs first (with [songs]: the computer's songs that the
     * phone does not have are copied here, the phone's songs that the computer does not have are sent there), then the
     * favorites, the stars and the playlists. Nothing is deleted on either side. A backup is written before the first one.
     * The result (or the error) is kept for the Import screen.
     */
    suspend fun syncAll(link: String = com.musicflow.play.Td.prefs.pcLink.value, songs: Boolean = com.musicflow.play.Td.prefs.pcSongs.value && com.musicflow.play.Td.prefs.pcPaired.value, until: Long = Long.MAX_VALUE): String =
        scope.async {
            val p = com.musicflow.play.Td.prefs
            if (link.isBlank()) throw Exception("Scan the QR code of the computer first (Tunedrift on the computer › Your phone).")
            if (!running.tryLock()) return@async "A sync is already running."
            progress.value = "Looking for what is new…"
            try {
                if (p.pcSynced.value == 0L) try { com.musicflow.play.data.Backup.autoSave(com.musicflow.play.Td.app, 0L) } catch (e: Exception) { }
                val parts = ArrayList<String>()
                if (songs) moveSongs(link, until).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
                progress.value = "Playlists, favorites and stars…"
                val meta = try { sync(link) } catch (e: Exception) { if (parts.isEmpty()) throw e else "" }
                if (meta.isNotEmpty() && !meta.startsWith("Already")) parts.add(meta.removeSuffix(" synced."))
                p.pcSynced.value = System.currentTimeMillis()
                val msg = if (parts.isEmpty()) "Already in sync with the computer." else parts.joinToString(" · ")
                p.pcStatus.value = msg
                msg
            } catch (e: Exception) {
                p.pcStatus.value = "Error: " + (e.message ?: "the computer did not answer.")
                throw e
            } finally { progress.value = null; running.unlock() }
        }.await()

    /** The automatic sync in the background sends songs for this long (Android stops it after 10 minutes), and the next
     *  one goes on. With the app open, they are all sent. */
    const val BACKGROUND_MS = 8 * 60_000L

    private suspend fun moveSongs(link: String, until: Long): String {
        val pc = parse(link)
        val hello = try { get(pc, "/api/sync/hello") } catch (e: Exception) { null }
        val lib = com.musicflow.play.Td.repo.library.value
        val arr = get(pc, "/api/tracks").optJSONArray("tracks")
        val pcKeys = HashSet<String>()
        val pcOnly = ArrayList<JSONObject>()
        val phoneKeys = lib.songs.filter { !Remote.isRemote(it.uri) }.map { key(it.title, it.artist) }.toHashSet()
        for (i in 0 until (arr?.length() ?: 0)) {
            val t = arr!!.getJSONObject(i)
            val k = key(t.optString("title"), t.optString("artist"))
            if (!pcKeys.add(k)) continue
            if (k !in phoneKeys && t.optString("title").isNotBlank()) pcOnly.add(t)
        }
        // The songs both sides had at the last sync: one now missing on a side was deleted there on purpose, so it is
        // not brought back (and it stays on the other side: nothing is deleted by the sync).
        val prefs = com.musicflow.play.Td.prefs
        val lastBoth = try { JSONObject(prefs.pcBoth.value.ifEmpty { "{}" }).optJSONArray("k") } catch (e: Exception) { null }
            .let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.toHashSet() }
        pcOnly.removeAll { key(it.optString("title"), it.optString("artist")) in lastBoth }
        // Deleted on the phone by the person, or already there under another way of writing its title: not copied again.
        val deleted = prefs.deletedSongs.value
        val phoneIndex = com.musicflow.play.data.SameSong.of(lib)
        pcOnly.removeAll { t -> Remote.key(t.optString("title"), t.optString("artist")) in deleted ||
            phoneIndex.find(t.optString("title"), t.optString("artist"), t.optDouble("length_s", 0.0).toInt()) != null }
        val pcIndex = com.musicflow.play.data.SameSong.Index((0 until (arr?.length() ?: 0)).map { arr!!.getJSONObject(it) },
            { it.optString("title") }, { it.optString("artist") }, { it.optDouble("length_s", 0.0).toInt() })
        // The songs one side deleted stay remembered while the other side has them: forgotten after one sync, they came
        // back at the next one.
        val both = (pcKeys.filter { it in phoneKeys } + lastBoth.filter { it in pcKeys || it in phoneKeys }).toHashSet()
        var got = 0; var sent = 0; var full = 0; var missed = 0
        // The computer's songs → the phone (the files as they are), as many as fit with 1 GB kept free.
        if (Online.supported && pcOnly.isNotEmpty()) {
            var room = try { android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes - 1024L * 1024 * 1024 } catch (e: Exception) { 0L }
            val q = Uri.encode(pc.token)
            val list = pcOnly.takeWhile { t -> room -= t.optLong("size_bytes", 10L * 1024 * 1024); room > 0 }.map { t ->
                val tid = t.optString("id")
                OnlineSong(id = "pc:$tid", title = t.optString("title"), artist = t.optString("artist"), album = t.optString("album"),
                    durationSec = t.optDouble("length_s", 0.0).toInt(), cover = "${pc.base}/api/cover/$tid?t=$q",
                    url = "${pc.base}/api/audio/$tid?t=$q", ext = t.optString("format").ifEmpty { "mp3" })
            }
            if (list.isNotEmpty()) { Online.download(list); got = list.size }
            full = pcOnly.size - list.size
        }
        // The phone's songs → the computer (only a computer paired with the QR code takes them).
        if (hello != null) {
            var free = hello.optLong("free", Long.MAX_VALUE) - 500L * 1024 * 1024
            // A broken song (0:00) or one whose file is gone is not sent.
            val todo = lib.songs.filter { s -> !Remote.isRemote(s.uri) && s.path.isNotEmpty() && s.durationMs > 0 && key(s.title, s.artist).let { it !in pcKeys && it !in lastBoth } &&
                pcIndex.find(s.title, s.artist, (s.durationMs / 1000).toInt()) == null }.distinctBy { key(it.title, it.artist) }
            var failed = 0; var inRow = 0
            for ((n, s) in todo.withIndex()) {
                if (System.currentTimeMillis() > until) break
                progress.value = "Sending song ${n + 1} of ${todo.size} to the computer…"
                val f = java.io.File(s.path)
                val size = if (f.canRead()) f.length() else s.size
                if (size <= 0 || size > free) continue
                val body = object : okhttp3.RequestBody() {
                    override fun contentType() = (s.mime.ifEmpty { "audio/mpeg" }).toMediaType()
                    override fun contentLength() = size
                    override fun writeTo(sink: okio.BufferedSink) {
                        val input = if (f.canRead()) f.inputStream() else com.musicflow.play.Td.app.contentResolver.openInputStream(Uri.parse(s.uri)) ?: throw java.io.IOException("Unreadable")
                        input.use { i -> val buf = ByteArray(64 * 1024); while (true) { val n = i.read(buf); if (n <= 0) break; sink.write(buf, 0, n) } }
                    }
                }
                val url = pc.base + "/api/sync/upload?t=" + Uri.encode(pc.token) + "&name=" + Uri.encode(f.name.ifEmpty { "${s.artist} - ${s.title}.${s.ext}" })
                var code = 0
                val ok = try {
                    Online.http.newBuilder().writeTimeout(5, java.util.concurrent.TimeUnit.MINUTES).build()
                        .newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "Tunedrift").put(body).build()).execute().use { code = it.code; it.isSuccessful }
                } catch (e: Exception) { false }
                if (ok) {
                    sent++; inRow = 0; free -= size; pcKeys.add(key(s.title, s.artist)); both.add(key(s.title, s.artist))
                    // Kept as it goes: a sync cut in the middle goes on from there.
                    if (sent % 20 == 0) prefs.pcBoth.value = JSONObject().put("k", org.json.JSONArray(both.toList())).toString()
                } else {
                    failed++
                    // The computer does not answer any more, refuses, or is full: said, instead of trying all the others.
                    // A few songs that cannot be read or are not taken must not block the ones after them: the computer
                    // is asked whether it is still there.
                    val there = code != 0 || ++inRow < 3 || try { get(pc, "/api/sync/hello"); inRow = 0; true } catch (e: Exception) { false }
                    if (code == 403 || code == 507 || !there) {
                        prefs.pcBoth.value = JSONObject().put("k", org.json.JSONArray(both.toList())).toString()
                        throw Exception("$sent of ${todo.size} songs sent, then " + when (code) {
                            403 -> "the computer refused (new code?). Scan its QR code again."
                            507 -> "the computer had no more space."
                            else -> "the computer stopped answering. " + unreachable()
                        })
                    }
                }
            }
            if (failed > 0) missed = failed
        }
        prefs.pcBoth.value = JSONObject().put("k", org.json.JSONArray(both.toList())).toString()
        return listOfNotNull(if (got > 0) "$got songs coming from the computer" else null, if (sent > 0) "$sent songs sent to the computer" else null,
            if (missed > 0) "$missed songs could not be sent" else null,
            if (full > 0) "$full songs wait: not enough space on the phone" else null).joinToString(" · ")
    }

    suspend fun sync(link: String = com.musicflow.play.Td.prefs.pcLink.value): String = withContext(Dispatchers.IO) {
        if (link.isBlank()) throw Exception("Connect the computer first (Import → From your computer).")
        val pc = parse(link)
        val repo = com.musicflow.play.Td.repo
        val lib = repo.library.value
        val fold = com.musicflow.play.data.Library.Companion::fold
        val col = get(pc, "/api/collections")
        val arr = get(pc, "/api/tracks").optJSONArray("tracks")
        // The songs both sides have: computer id ↔ phone song.
        val phoneByKey = lib.songs.filter { !Remote.isRemote(it.uri) }.associateBy { key(it.title, it.artist) }
        val toPhone = HashMap<String, com.musicflow.play.data.Song>()
        val toPc = HashMap<String, String>()
        for (i in 0 until (arr?.length() ?: 0)) {
            val t = arr!!.getJSONObject(i)
            val s = phoneByKey[key(t.optString("title"), t.optString("artist"))] ?: continue
            toPhone[t.optString("id")] = s; toPc[s.uri] = t.optString("id")
        }
        if (toPhone.isEmpty()) throw Exception("No song in common with the computer yet.")
        var favs = 0; var stars = 0; var lists = 0
        // What both sides had at the last sync (song keys): a song in it that is now missing on one side was removed
        // there on purpose, so it is removed on the other side too, instead of coming back.
        val last = try { JSONObject(com.musicflow.play.Td.prefs.pcLast.value.ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
        fun keys(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.toSet()
        val lastFavs = keys(last.optJSONArray("favs"))
        val lastLists = last.optJSONObject("lists") ?: JSONObject()
        val keyOfPc = HashMap<String, String>()
        for ((id, s) in toPhone) keyOfPc[id] = key(s.title, s.artist)
        // Favorites: the union, less the hearts taken off on one side since the last sync.
        val pcFavs = (0 until (col.optJSONArray("favorites")?.length() ?: 0)).map { col.getJSONArray("favorites").optString(it) }.toSet()
        val favNow = HashSet<String>()
        for ((id, s) in toPhone) {
            val k = keyOfPc[id]!!
            val there = id in pcFavs
            if (there == s.favorite) { if (there) favNow.add(k); continue }
            val removedHere = !s.favorite && k in lastFavs
            val removedThere = !there && k in lastFavs
            if (there && !s.favorite) {
                if (removedHere) post(pc, "/api/favorites", JSONObject().put("id", id).put("on", false)) else { repo.setFavorite(s.uri, true); favNow.add(k) }
                favs++
            } else if (s.favorite && !there) {
                if (removedThere) repo.setFavorite(s.uri, false) else { post(pc, "/api/favorites", JSONObject().put("id", id).put("on", true)); favNow.add(k) }
                favs++
            }
        }
        // Stars: the highest.
        val pcStars = col.optJSONObject("ratings")
        for ((id, s) in toPhone) {
            val p = pcStars?.optInt(id, 0) ?: 0
            if (p > s.rating) { repo.setRating(s.uri, p); stars++ }
            else if (s.rating > p) { post(pc, "/api/ratings", JSONObject().put("id", id).put("stars", s.rating)); stars++ }
        }
        // Playlists made by hand: matched by name; the songs added on one side are added on the other, the songs
        // removed on one side since the last sync are removed on the other.
        val pcLists = col.optJSONArray("playlists")
        val pcByName = HashMap<String, JSONObject>()
        for (i in 0 until (pcLists?.length() ?: 0)) pcLists!!.getJSONObject(i).let { if (!it.has("rules")) pcByName[fold(it.optString("name"))] = it }
        val mine = repo.playlists.value.filter { it.row.source.isEmpty() && it.smart == null }
        val nowLists = JSONObject()
        for (p in mine) {
            val ids = p.songs.mapNotNull { toPc[it.uri] }
            val other = pcByName.remove(fold(p.name))
            if (other == null) {
                if (ids.isNotEmpty() && post(pc, "/api/playlists", JSONObject().put("name", p.name).put("tracks", org.json.JSONArray(ids))) != null) lists++
                nowLists.put(fold(p.name), org.json.JSONArray(ids.mapNotNull { keyOfPc[it] }))
                continue
            }
            val before = keys(lastLists.optJSONArray(fold(p.name)))
            val theirs = other.optJSONArray("tracks").let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) } }
            val mineIds = ids.toSet()
            // Removed here (was in both last time, still on the computer): taken off the computer's playlist.
            val goneHere = theirs.filter { it !in mineIds && keyOfPc[it] in before }.toSet()
            // Removed on the computer: taken off here.
            val goneThere = ids.filter { it !in theirs && keyOfPc[it] in before }.toSet()
            for (id in goneThere) toPhone[id]?.let { repo.removeFromPlaylist(p.id, it.uri) }
            val pcNow = theirs.filter { it !in goneHere } + ids.filter { it !in theirs && it !in goneThere }
            if (pcNow != theirs && post(pc, "/api/playlists/" + other.optString("id"), JSONObject().put("tracks", org.json.JSONArray(pcNow))) != null) lists++
            val missingHere = theirs.filter { it !in goneHere }.mapNotNull { toPhone[it]?.uri }.filter { u -> p.songs.none { it.uri == u } }
            if (missingHere.isNotEmpty()) { repo.addToPlaylist(p.id, missingHere); lists++ }
            if (goneThere.isNotEmpty()) lists++
            nowLists.put(fold(p.name), org.json.JSONArray(pcNow.mapNotNull { keyOfPc[it] }))
        }
        // The computer's playlists the phone does not have.
        for (other in pcByName.values) {
            val uris = other.optJSONArray("tracks").let { a -> (0 until (a?.length() ?: 0)).mapNotNull { toPhone[a!!.optString(it)]?.uri } }
            if (uris.isNotEmpty()) { repo.createPlaylist(other.optString("name").ifEmpty { "Playlist" }, uris); lists++ }
            nowLists.put(fold(other.optString("name")), org.json.JSONArray(uris.mapNotNull { u -> lib.byUri[u]?.let { key(it.title, it.artist) } }))
        }
        // Remembered for the next sync: the hearts and the playlists as they are now on both sides.
        com.musicflow.play.Td.prefs.pcLast.value = JSONObject().put("favs", org.json.JSONArray(favNow.toList())).put("lists", nowLists).toString()
        com.musicflow.play.Td.prefs.pcSynced.value = System.currentTimeMillis()
        if (favs + stars + lists == 0) "Already in sync with the computer." else
            listOfNotNull(if (favs > 0) "$favs favorites" else null, if (stars > 0) "$stars ratings" else null, if (lists > 0) "$lists playlists" else null).joinToString(", ") + " synced."
    }

    suspend fun lists(link: String): List<PcList> = withContext(Dispatchers.IO) {
        val pc = parse(link)
        val col = get(pc, "/api/collections")
        val tracks = get(pc, "/api/tracks").optJSONArray("tracks")
        val out = arrayListOf(PcList("all", "All songs", tracks?.length() ?: 0),
            PcList("favorites", "Favorites", col.optJSONArray("favorites")?.length() ?: 0))
        val pl = col.optJSONArray("playlists")
        for (i in 0 until (pl?.length() ?: 0)) {
            val p = pl!!.getJSONObject(i)
            out.add(PcList(p.optString("id"), p.optString("name").ifEmpty { "Playlist" }, p.optJSONArray("tracks")?.length() ?: 0))
        }
        out
    }

    suspend fun preview(link: String, id: String): ImportPreview = withContext(Dispatchers.IO) {
        val pc = parse(link)
        val col = get(pc, "/api/collections")
        val arr = get(pc, "/api/tracks").optJSONArray("tracks")
        val tracks = HashMap<String, JSONObject>()
        val order = ArrayList<String>()
        for (i in 0 until (arr?.length() ?: 0)) { val t = arr!!.getJSONObject(i); tracks[t.optString("id")] = t; order.add(t.optString("id")) }
        fun ids(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }
        val (name, list) = when (id) {
            "all" -> "All songs" to order
            "favorites" -> "Favorites" to ids(col.optJSONArray("favorites"))
            else -> {
                val pl = col.optJSONArray("playlists")
                val p = (0 until (pl?.length() ?: 0)).map { pl!!.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: throw Exception("This playlist is no longer on the computer.")
                p.optString("name").ifEmpty { "Playlist" } to ids(p.optJSONArray("tracks"))
            }
        }
        val q = Uri.encode(pc.token)
        val songs = list.mapNotNull { tid ->
            val t = tracks[tid] ?: return@mapNotNull null
            OnlineSong(
                id = "pc:$tid", title = t.optString("title"), artist = t.optString("artist"), album = t.optString("album"),
                durationSec = t.optDouble("length_s", 0.0).toInt(),
                cover = "${pc.base}/api/cover/$tid?t=$q",
                url = "${pc.base}/api/audio/$tid?t=$q",
                ext = t.optString("format").ifEmpty { "mp3" },
            )
        }.filter { it.title.isNotBlank() }
        if (songs.isEmpty()) throw Exception("No song in this list on the computer.")
        ImportPreview(name, "pc:${pc.base}:$id", songs)
    }
}

/**
 * "Send to a friend": this phone becomes a small Tunedrift "computer" on the Wi-Fi (or on its own hotspot), with the
 * same address form and API as the computer's Tunedrift (/api/tracks, /api/collections, /api/audio/…), so the
 * friend's Tunedrift receives the songs with [PcLink], files copied as they are (cover, tags and lyrics inside).
 * The QR code opens a page in any browser: with Tunedrift, one button brings the list into the app; without it, each
 * song downloads from the page. It runs while the "Send" window is open.
 */
object FriendLink {
    private class Shared(val id: String, val song: com.musicflow.play.data.Song)

    private var server: java.net.ServerSocket? = null
    private var pool: java.util.concurrent.ExecutorService? = null
    private var token = ""
    private var name = ""
    private var songs: List<Shared> = emptyList()
    /** How many songs were sent since the window opened. */
    val sent = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Party mode: the friends see the whole library and add songs to the queue (nothing is downloaded). */
    private var party = false
    /** The songs the friends added to the queue, in party mode. */
    val added = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())

    /** The phone's address on the Wi-Fi or its hotspot, or null when it is on neither. */
    private fun localIp(): String? {
        val all = try { java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() } catch (e: Exception) { emptyList() }
        val found = all.filter { try { it.isUp && !it.isLoopback } catch (e: Exception) { false } }.flatMap { ni ->
            ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().filter { it.isSiteLocalAddress }.map { ni.name to it.hostAddress }
        }
        return (found.firstOrNull { (n, _) -> n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") } ?: found.firstOrNull())?.second
    }

    /** Starts sending [list] (only the songs that are files of the phone). Returns the link the QR code holds. */
    @Synchronized
    fun start(ctx: android.content.Context, listName: String, list: List<com.musicflow.play.data.Song>, partyMode: Boolean = false): String {
        stop()
        val files = list.filter { it.path.isNotEmpty() && !Remote.isRemote(it.uri) }
        if (files.isEmpty()) throw Exception(if (partyMode) "No songs on the phone yet." else "Only songs on the phone can be sent.")
        party = partyMode
        added.value = emptyList()
        val ip = localIp() ?: throw Exception("Connect to Wi-Fi, or turn on your hotspot, then try again.")
        token = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        name = listName
        songs = files.mapIndexed { i, s -> Shared("s$i", s) }
        sent.value = 0
        val ss = java.net.ServerSocket(0)
        server = ss
        val p = java.util.concurrent.Executors.newFixedThreadPool(4)
        pool = p
        val app = ctx.applicationContext
        Thread({
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (e: Exception) { break }
                try { p.execute { serve(app, c) } } catch (e: Exception) { c.close() }
            }
        }, "td-send").start()
        return "http://$ip:${ss.localPort}/?t=$token"
    }

    /** The address of a song served now (for Cast), or null. */
    fun urlOf(uri: String): String? = songs.firstOrNull { it.song.uri == uri }?.let { base()?.let { b -> "$b/api/audio/${it.id}?t=$token" } }
    fun coverOf(uri: String): String? = songs.firstOrNull { it.song.uri == uri }?.let { base()?.let { b -> "$b/api/cover/${it.id}?t=$token" } }
    private fun base(): String? { val ss = server ?: return null; val ip = localIp() ?: return null; return "http://$ip:${ss.localPort}" }

    @Synchronized
    fun stop() {
        try { server?.close() } catch (e: Exception) { }
        server = null
        pool?.shutdownNow(); pool = null
    }

    private fun serve(ctx: android.content.Context, c: java.net.Socket) { c.use { sock ->
        sock.soTimeout = 20_000
        val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = input.readLine() ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val h = input.readLine() ?: break
            if (h.isEmpty()) break
            headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
        }
        val target = line.split(' ').getOrNull(1) ?: "/"
        val uri = android.net.Uri.parse("http://x$target")
        val out = java.io.BufferedOutputStream(sock.getOutputStream())
        fun reply(code: Int, type: String, body: ByteArray, extra: String = "") {
            out.write(("HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$extra" +
                "Access-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(body); out.flush()
        }
        if (uri.getQueryParameter("t") != token) { reply(403, "text/plain", "Wrong key".toByteArray()); return }
        val path = uri.path.orEmpty()
        when {
            path == "/" || path.isEmpty() -> reply(200, "text/html; charset=utf-8", (if (party) partyPage() else page()).toByteArray())
            // Party mode: a friend adds a song at the end of the queue; the page asks what plays.
            party && path.startsWith("/api/queue/") -> {
                val s = songs.firstOrNull { it.id == path.substringAfterLast('/') } ?: run { reply(404, "text/plain", ByteArray(0)); return }
                android.os.Handler(android.os.Looper.getMainLooper()).post { com.musicflow.play.Td.player.addToQueue(listOf(s.song)) }
                added.value = added.value + s.song.title
                reply(200, "application/json", org.json.JSONObject().put("ok", true).toString().toByteArray())
            }
            party && path == "/api/now" -> reply(200, "application/json", org.json.JSONObject()
                .put("title", com.musicflow.play.PlaybackService.title).put("artist", com.musicflow.play.PlaybackService.artist).toString().toByteArray())
            // In party mode nothing else is given: the songs are not downloaded from the phone.
            party && !path.startsWith("/api/cover/") -> reply(403, "text/plain", ByteArray(0))
            path == "/api/tracks" -> reply(200, "application/json", org.json.JSONObject().put("tracks", org.json.JSONArray().apply {
                for (s in songs) put(org.json.JSONObject().put("id", s.id).put("title", s.song.title).put("artist", s.song.artist)
                    .put("album", s.song.album).put("length_s", s.song.durationMs / 1000.0).put("format", s.song.ext.ifEmpty { "mp3" }))
            }).toString().toByteArray())
            path == "/api/collections" -> reply(200, "application/json", org.json.JSONObject().put("favorites", org.json.JSONArray())
                .put("playlists", org.json.JSONArray().put(org.json.JSONObject().put("id", "shared").put("name", name)
                    .put("tracks", org.json.JSONArray(songs.map { it.id })))).toString().toByteArray())
            path.startsWith("/api/cover/") -> {
                val s = songs.firstOrNull { it.id == path.substringAfterLast('/') }
                val bmp = s?.let { kotlinx.coroutines.runBlocking { com.musicflow.play.media.Artwork.load(ctx, it.song.uri, it.song.path, 600, web = false) } }
                if (bmp == null) reply(404, "text/plain", ByteArray(0))
                else reply(200, "image/jpeg", java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray())
            }
            path.startsWith("/api/audio/") -> {
                val s = songs.firstOrNull { it.id == path.substringAfterLast('/') } ?: run { reply(404, "text/plain", ByteArray(0)); return }
                val f = java.io.File(s.song.path)
                val stream = { if (f.canRead()) f.inputStream() else ctx.contentResolver.openInputStream(android.net.Uri.parse(s.song.uri))!! }
                val total = if (f.canRead()) f.length() else s.song.size
                // One range at a time ("bytes=a-b"), as the downloads of the app ask for.
                val range = headers["range"]?.let { Regex("""bytes=(\d*)-(\d*)""").find(it) }
                val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val to = (range?.groupValues?.get(2)?.toLongOrNull() ?: (total - 1)).coerceAtMost(total - 1)
                val len = (to - from + 1).coerceAtLeast(0)
                val file = (s.song.artist.ifBlank { "" }.let { if (it.isEmpty()) "" else "$it - " } + s.song.title)
                    .replace(Regex("""[\\/:*?"<>|]"""), " ").take(120) + "." + s.song.ext.ifEmpty { "mp3" }
                out.write(("HTTP/1.1 ${if (range != null) "206 Partial Content" else "200 OK"}\r\n" +
                    "Content-Type: ${s.song.mime.ifEmpty { "audio/mpeg" }}\r\nContent-Length: $len\r\nAccept-Ranges: bytes\r\n" +
                    (if (range != null) "Content-Range: bytes $from-$to/$total\r\n" else "") +
                    "Content-Disposition: attachment; filename*=UTF-8''${android.net.Uri.encode(file)}\r\nConnection: close\r\n\r\n").toByteArray())
                stream().use { i ->
                    var skip = from
                    while (skip > 0) { val n = i.skip(skip); if (n <= 0) break; skip -= n }
                    val buf = ByteArray(64 * 1024)
                    var left = len
                    while (left > 0) {
                        val n = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
                out.flush()
                if (to >= total - 1) sent.value = sent.value + 1
            }
            else -> reply(404, "text/plain", ByteArray(0))
        }
    } }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** The page the friend's camera opens: works in any browser. */
    private fun page(): String {
        val self = "?t=$token"
        val open = "tunedrift://receive?l=" + android.net.Uri.encode(server?.let { "http://${localIp()}:${it.localPort}/?t=$token" } ?: "")
        val rows = songs.joinToString("") { s ->
            "<a class=row href=\"/api/audio/${s.id}$self\" download><img src=\"/api/cover/${s.id}$self\" onerror=\"this.style.visibility='hidden'\">" +
                "<span><b>${esc(s.song.title)}</b><i>${esc(s.song.artist)}</i></span><em>⬇</em></a>"
        }
        return """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>${esc(name)} · Tunedrift</title><style>
body{margin:0;font-family:system-ui,sans-serif;background:#140f26;color:#f3eefe}
main{max-width:560px;margin:0 auto;padding:20px 16px 40px}h1{font-size:22px;margin:6px 0 2px}p{color:#b7acd6;margin:4px 0 16px}
.btn{display:block;text-align:center;padding:14px;border-radius:14px;background:linear-gradient(90deg,#8b5cf6,#ec4899);color:#fff;font-weight:700;text-decoration:none;margin-bottom:18px}
.row{display:flex;align-items:center;gap:12px;padding:8px;border-radius:12px;color:inherit;text-decoration:none}.row:active{background:#2a2147}
img{width:46px;height:46px;border-radius:9px;object-fit:cover;background:#2a2147}span{flex:1;min-width:0}b,i{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
i{font-style:normal;color:#b7acd6;font-size:14px}em{font-style:normal;color:#ec4899}</style></head><body><main>
<h1>${esc(name)}</h1><p>${songs.size} song${if (songs.size == 1) "" else "s"} sent from Tunedrift</p>
<a class=btn href="${esc(open)}">Open in Tunedrift</a>
<p>No Tunedrift? Tap a song to download it.</p>$rows</main></body></html>"""
    }

    /** The party page: search the library, + adds the song to the queue of the phone. */
    private fun partyPage(): String {
        val self = "?t=$token"
        val data = org.json.JSONArray().apply { for (x in songs) put(org.json.JSONArray().put(x.id).put(x.song.title).put(x.song.artist)) }.toString()
            .replace("</", "<\\/")
        return """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Party · Tunedrift</title><style>
body{margin:0;font-family:system-ui,sans-serif;background:#140f26;color:#f3eefe}
main{max-width:560px;margin:0 auto;padding:16px 16px 40px}h1{font-size:22px;margin:4px 0}p{color:#b7acd6;margin:4px 0 12px}
#now{padding:12px;border-radius:14px;background:linear-gradient(90deg,#8b5cf655,#ec489933);margin-bottom:12px}
input{width:100%;box-sizing:border-box;padding:12px 14px;border-radius:12px;border:1px solid #3a2f60;background:#1f1838;color:inherit;font-size:16px;margin-bottom:8px}
.row{display:flex;align-items:center;gap:12px;padding:8px;border-radius:12px}
img{width:44px;height:44px;border-radius:9px;object-fit:cover;background:#2a2147}span{flex:1;min-width:0}b,i{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
i{font-style:normal;color:#b7acd6;font-size:14px}button{border:0;border-radius:20px;padding:8px 14px;font-weight:700;color:#fff;background:linear-gradient(90deg,#8b5cf6,#ec4899)}
button.done{background:#2a2147;color:#b7acd6}</style></head><body><main>
<h1>Party</h1><p>Find a song and add it: it plays after the others.</p>
<div id=now></div><input id=q placeholder="Search a song or an artist" autocomplete=off><div id=list></div></main>
<script>
const S=$data,T="$self";const fold=s=>s.normalize("NFD").replace(/[\u0300-\u036f]/g,"").toLowerCase();
const F=S.map(s=>fold(s[1]+" "+s[2]));const esc=s=>s.replace(/[&<>"]/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c]));
function show(){const w=fold(q.value).split(" ").filter(x=>x);let r=[];for(let i=0;i<S.length&&r.length<120;i++)if(w.every(x=>F[i].includes(x)))r.push(S[i]);
list.innerHTML=r.map(s=>'<div class=row><img loading=lazy src="/api/cover/'+s[0]+T+'" onerror="this.style.visibility=\'hidden\'"><span><b>'+esc(s[1])+'</b><i>'+esc(s[2])+'</i></span><button data-id="'+s[0]+'">+ Add</button></div>').join("")}
list.onclick=e=>{const b=e.target.closest("button");if(!b||b.disabled)return;b.disabled=true;fetch("/api/queue/"+b.dataset.id+T).then(r=>{b.textContent=r.ok?"Added":"Error";b.className="done"})};
q.oninput=show;show();
function now(){fetch("/api/now"+T).then(r=>r.json()).then(n=>{document.getElementById("now").innerHTML=n.title?"<i>Now playing</i><b>"+esc(n.title)+"</b><i>"+esc(n.artist||"")+"</i>":"<i>Nothing playing yet</i>"}).catch(()=>{})}
now();setInterval(now,5000);
</script></body></html>"""
    }
}
