package com.musicflow.play.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Every song of the library put into one folder the person chooses (Settings → Storage). Each song is moved by
 * Android itself when it can (the song keeps its address: nothing else changes); otherwise it is copied, the copy is
 * checked (same size), favorites, stars, plays, playlists, lyrics and stats move to it, and only then the original
 * is deleted. A song that can't be moved stays where it is, with everything attached to it.
 */
object Gather {
    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val moved: Int = 0,
        val failed: Int = 0,
        val current: String = "",
        val folder: String = "",
        /** Originals copied but that Android must allow to delete (one grouped request, asked by the main screen). */
        val originals: List<String> = emptyList(),
        val askDelete: Boolean = false,
        /** Stopped because the device was almost full (it never fills it). */
        val noSpace: Boolean = false,
        /** The same song more than once in the folder after merging (any format): to check in Library → Duplicates. */
        val dups: Int = 0,
        /** Exact copies already in the folder: the original was deleted instead of being copied again. */
        val merged: Int = 0,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** Originals copied but not deleted yet: kept on the phone, so a restart in the middle loses none (and asks again). */
    private val _state = MutableStateFlow(Td.prefs.gatherToDelete.value.toList().let { left ->
        State(originals = left, askDelete = left.isNotEmpty() && Build.VERSION.SDK_INT >= 30)
    })
    val state: StateFlow<State> get() = _state

    /** The songs not already in [to] (only files of the phone or the SD card). */
    fun toMove(songs: List<Song>, to: SongFiles.Place): List<Song> {
        val dir = to.dir.absolutePath.trimEnd('/')
        return songs.filter { it.path.startsWith("/") && File(it.path).parent?.trimEnd('/')?.equals(dir, ignoreCase = true) == false }
    }

    /**
     * Every song into the folder chosen in the picker. [keepSubfolders]: each song keeps its own subfolder inside it
     * (Music/Rap/x.flac → Chosen/Rap/x.flac); a folder of the same name already there is merged. [convertTo]: then
     * the songs of the folder not in this format are converted where they are (the originals replaced).
     */
    fun start(ctx: Context, tree: Uri, songs: List<Song>, keepSubfolders: Boolean = false, convertTo: com.musicflow.play.online.Formats.Format? = null) {
        val to = SongFiles.placeOfTree(tree) ?: return
        val plan = if (keepSubfolders) planKeeping(songs, to) else toMove(songs, to).map { it to to }
        go(ctx, tree, plan, SongFiles.label(to), target = to, convertTo = convertTo)
    }

    /** Each song to [to] + its subfolder, counted from the folder all the songs of its storage share. */
    fun planKeeping(songs: List<Song>, to: SongFiles.Place): List<Pair<Song, SongFiles.Place>> {
        val moving = toMove(songs, to).filter { !it.path.startsWith(to.dir.absolutePath.trimEnd('/') + "/", ignoreCase = true) }
        val byVolume = moving.groupBy { SongFiles.placeOf(File(it.path).parent.orEmpty()).volume }
        val out = ArrayList<Pair<Song, SongFiles.Place>>()
        for ((_, list) in byVolume) {
            val folders = list.map { SongFiles.placeOf(File(it.path).parent.orEmpty()).folder.split('/').filter { p -> p.isNotEmpty() } }
            // The folders shared by all (Music, or Music/Albums): what is below goes into the chosen folder.
            var common = folders.firstOrNull().orEmpty()
            for (f in folders) {
                var n = 0
                while (n < common.size && n < f.size && common[n].equals(f[n], ignoreCase = true)) n++
                common = common.take(n)
            }
            for ((s, f) in list.zip(folders)) {
                val rel = f.drop(common.size).joinToString("/")
                val dest = if (rel.isEmpty()) to else SongFiles.place(to.root, (to.folder.trim('/') + "/" + rel).trim('/'))
                if (!dest.dir.absolutePath.equals(File(s.path).parent.orEmpty(), ignoreCase = true)) out += s to dest
            }
        }
        return out
    }

    /**
     * Songs on the phone's own storage that came from the SD card (converted by an older version, which wrote the new
     * file on the phone): each goes back to its folder on the card. Its folder is read from where it was put
     * (".../storage/1A2B-3C4D/Music/Rap"), or found from a file of the same name, or from songs of the same album, on
     * the card. A song whose folder can't be found goes to [fallback] (the download folder when it is on the card).
     */
    fun backPlan(songs: List<Song>, fallback: SongFiles.Place?): List<Pair<Song, SongFiles.Place>> {
        val primary = SongFiles.primaryRoot()
        val onCard = songs.filter { it.path.startsWith("/storage/") && !it.path.startsWith("$primary/") && !it.path.startsWith("/storage/emulated/") }
        if (onCard.isEmpty() && fallback?.onCard != true) return emptyList()
        val byName = onCard.groupBy { File(it.path).nameWithoutExtension.lowercase() }
        val byAlbum = onCard.filter { it.album.isNotBlank() }.groupBy { it.albumKey }
        val out = ArrayList<Pair<Song, SongFiles.Place>>()
        for (s in songs) {
            if (!s.path.startsWith("$primary/")) continue
            val rel = s.path.removePrefix("$primary/")
            val dir = File(s.path).parent.orEmpty()
            // 1. The card's path written in the folder: Music/../storage/1A2B-3C4D/Music/Rap/Song.opus
            val m = Regex("""(?:^|/)storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})(/.*)?/[^/]+$""").find(rel)
            val to = if (m != null) SongFiles.placeOf("/storage/" + m.groupValues[1] + m.groupValues[2])
            else {
                // 2. A file of the same name on the card (the .wav made before the .opus, for example).
                val twin = byName[File(s.path).nameWithoutExtension.lowercase()]?.firstOrNull()
                // 3. The folder where most songs of its album are, on the card.
                val album = if (s.album.isNotBlank()) byAlbum[s.albumKey]?.groupBy { File(it.path).parent.orEmpty() }?.maxByOrNull { it.value.size }?.key else null
                when {
                    twin != null -> SongFiles.placeOf(File(twin.path).parent.orEmpty())
                    album != null -> SongFiles.placeOf(album)
                    else -> null
                }
            }
            // Only songs the app made (converted or downloaded) go: other files of the phone stay where they are.
            if (m == null && !isFromApp(s)) continue
            val target = to ?: fallback?.takeIf { it.onCard }
            if (target != null && target.onCard && !target.dir.absolutePath.equals(dir, true)) out += s to target
        }
        return out
    }

    /**
     * A song this app wrote on the phone: a download (in the download folder), or a converted file Android put in
     * Music. Other folders of the phone (WhatsApp, recordings…) are never touched.
     */
    private fun isFromApp(s: Song): Boolean {
        val primary = SongFiles.primaryRoot()
        val dl = "/" + Td.prefs.dlFolder.value.trim('/') + "/"
        return s.path.contains(dl) || s.path.startsWith("$primary/Music/", ignoreCase = true)
    }

    /** Puts the songs of [backPlan] back on the card, then removes the empty folders left on the phone. */
    fun putBack(ctx: Context, tree: Uri?, plan: List<Pair<Song, SongFiles.Place>>) =
        go(ctx, tree, plan, "their own folders", cleanPhone = true)

    private fun go(ctx: Context, tree: Uri?, plan: List<Pair<Song, SongFiles.Place>>, label: String, cleanPhone: Boolean = false,
                   target: SongFiles.Place? = null, convertTo: com.musicflow.play.online.Formats.Format? = null) {
        if (job?.isActive == true) return
        _state.value = State(running = true, total = plan.size, folder = label, originals = _state.value.originals)
        if (plan.isEmpty()) { finish(ctx, target, convertTo); return }
        // The library only reads some folders: these ones are added, so the songs don't disappear from it.
        val f = Td.prefs.folders.value
        val add = plan.map { it.second.folder + "/" }.distinct().filter { d -> f.isNotEmpty() && f.none { d.startsWith(it, ignoreCase = true) } }
        if (add.isNotEmpty()) Td.prefs.folders.value = f + add
        try { com.musicflow.play.WorkService.start(ctx, "Moving songs: 0 / ${plan.size}", 0) } catch (e: Throwable) { }
        val left = HashSet<File>()
        job = scope.launch {
            for ((s, to) in plan) {
                if (!isActive) break
                _state.update { it.copy(current = s.title) }
                val r = try { one(ctx, s, to, tree ?: SongFiles.treeFor(ctx, to.dir.absolutePath)) } catch (e: Throwable) { Result.FAILED }
                if (r == Result.NO_SPACE) { _state.update { it.copy(noSpace = true) }; break }
                if (r != Result.FAILED) File(s.path).parentFile?.let { left += it }
                if (r == Result.COPIED_KEEP) synchronized(this@Gather) { Td.prefs.gatherToDelete.value = Td.prefs.gatherToDelete.value + s.uri }
                _state.update { st -> st.copy(done = st.done + 1,
                    moved = st.moved + if (r != Result.FAILED) 1 else 0,
                    failed = st.failed + if (r == Result.FAILED) 1 else 0,
                    merged = st.merged + if (r == Result.SAME_FILE) 1 else 0,
                    originals = if (r == Result.COPIED_KEEP) st.originals + s.uri else st.originals) }
                val st = _state.value
                try { com.musicflow.play.WorkService.update(ctx, "Moving songs: ${st.done} / ${st.total}", st.done * 100 / st.total.coerceAtLeast(1)) } catch (e: Throwable) { }
            }
            // The folders the songs left, now empty, are removed (never one with a file in it).
            emptyFolders(left)
            finish(ctx, target, convertTo)
        }
    }

    /** The folders left empty on the phone (and their empty parents) are removed. Never a folder with a file in it. */
    private fun emptyFolders(dirs: Set<File>) {
        if (!SongFiles.direct()) return
        for (d0 in dirs) {
            val root = File(SongFiles.placeOf(d0.absolutePath).root)
            var d: File? = d0
            while (d != null && d != root && d.absolutePath.startsWith(root.absolutePath + "/") && d.parentFile != root) {
                val kids = d.listFiles() ?: break
                if (kids.isNotEmpty()) break
                if (!d.delete()) break
                d = d.parentFile
            }
        }
    }

    fun stop() { job?.cancel() }

    private fun finish(ctx: Context = Td.app, target: SongFiles.Place? = null, convertTo: com.musicflow.play.online.Formats.Format? = null) {
        val stopped = _state.value.noSpace || job?.isCancelled == true
        try {
            if (convertTo == null && com.musicflow.play.online.Online.queue.value.none { it.state == "queued" || it.state == "working" } && !com.musicflow.play.online.Shrink.state.value.running)
                com.musicflow.play.WorkService.stop(Td.app)
        } catch (e: Throwable) { }
        Td.repo.scanNow()
        scope.launch {
            // The library read again, then: the same song more than once in the folder (any format) is counted, and
            // the songs still in another format are converted where they are.
            if (target != null) {
                kotlinx.coroutines.delay(1500)
                var waited = 0
                while (Td.repo.scan.value.running && waited < 120) { kotlinx.coroutines.delay(500); waited++ }
                val inside = target.dir.absolutePath.trimEnd('/') + "/"
                val lib = Td.repo.library.value
                val dups = lib.duplicates.count { g -> g.count { it.path.startsWith(inside, ignoreCase = true) } > 1 }
                _state.update { it.copy(dups = dups) }
                if (convertTo != null && !stopped) {
                    val todo = com.musicflow.play.online.Shrink.candidates(lib.songs.filter { it.path.startsWith(inside, ignoreCase = true) }, "all", convertTo)
                    if (todo.isNotEmpty()) com.musicflow.play.online.Shrink.start(ctx, todo, convertTo)
                    else try { com.musicflow.play.WorkService.stop(Td.app) } catch (e: Throwable) { }
                }
            }
            _state.update { it.copy(running = false, current = "", askDelete = it.originals.isNotEmpty() && Build.VERSION.SDK_INT >= 30) }
        }
    }

    /** The grouped request was shown. */
    fun askedDelete() { _state.update { it.copy(askDelete = false) } }

    /** After Android deleted the originals. */
    fun forgetOriginals() {
        synchronized(this) { Td.prefs.gatherToDelete.value = emptySet() }
        _state.update { it.copy(originals = emptyList(), askDelete = false) }
    }

    private enum class Result { MOVED, COPIED, COPIED_KEEP, SAME_FILE, NO_SPACE, FAILED }

    private suspend fun one(ctx: Context, s: Song, to: SongFiles.Place, tree: Uri?): Result {
        val src = File(s.path)
        val name = src.name
        val from = SongFiles.placeOf(src.parent.orEmpty())
        val there = File(to.dir, name)
        val taken = there.exists()
        // The very same file is already in the folder (same name, same size): the original is not copied again,
        // everything attached to it moves to the one there, and the original is deleted.
        if (taken && src.isFile && there.length() == src.length() && !there.absolutePath.equals(src.absolutePath, true)) {
            val twin = SongFiles.uriOfPath(ctx, there.absolutePath) ?: SongFiles.scan(ctx, there.absolutePath, s.mime.ifEmpty { null })
            if (twin != null && twin != s.uri) {
                Td.repo.moveSong(s.uri, twin)
                val gone = try { ctx.contentResolver.delete(Uri.parse(s.uri), null, null) > 0 } catch (e: Exception) { false } ||
                    (SongFiles.direct() && try { src.delete().also { if (it) SongFiles.scan(ctx, src.absolutePath, null) } } catch (e: Exception) { false })
                return if (gone) Result.SAME_FILE else Result.COPIED_KEEP
            }
        }
        // 1. Moved by Android on the same storage: the song keeps its address, so nothing else has to change.
        if (Build.VERSION.SDK_INT >= 30 && from.volume == to.volume && !taken) try {
            val n = ctx.contentResolver.update(Uri.parse(s.uri), ContentValues().apply {
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (to.folder.isEmpty()) "" else to.folder + "/")
            }, null, null)
            if (n > 0 && File(to.dir, name).exists() && !src.exists()) { sidecars(src, to.dir); return Result.MOVED }
        } catch (e: Exception) { }
        // 1b. Directly (access to all files), on the same storage: a simple rename, then Android reads both folders again.
        if (SongFiles.direct() && from.volume == to.volume && !taken) try {
            to.dir.mkdirs()
            val dst = File(to.dir, name)
            if (src.renameTo(dst)) {
                sidecars(src, to.dir)
                val newUri = SongFiles.scan(ctx, dst.absolutePath, s.mime.ifEmpty { null })
                SongFiles.scan(ctx, src.absolutePath, null)
                if (newUri != null && newUri != s.uri) Td.repo.moveSong(s.uri, newUri)
                return Result.MOVED
            }
        } catch (e: Exception) { }
        // 2. Copied, checked, then the original deleted. Never when the device would be almost full.
        if (!SongFiles.roomFor(to.dir.absolutePath, if (src.isFile) src.length() else s.size)) return Result.NO_SPACE
        val mime = s.mime.ifEmpty { "audio/mpeg" }
        val newUri = SongFiles.write(ctx, to, name, mime, tree) { o ->
            ctx.contentResolver.openInputStream(Uri.parse(s.uri))!!.use { it.copyTo(o) }
        }?.takeIf { it.startsWith("content://") } ?: return Result.FAILED
        val size = try { ctx.contentResolver.openFileDescriptor(Uri.parse(newUri), "r")?.use { it.statSize } ?: -1L } catch (e: Exception) { -1L }
        val want = if (src.isFile) src.length() else s.size
        if (size <= 0 || (want > 0 && size != want)) {
            try { ctx.contentResolver.delete(Uri.parse(newUri), null, null) } catch (e: Exception) { }
            return Result.FAILED
        }
        Td.repo.moveSong(s.uri, newUri)
        sidecars(src, to.dir, copy = true)
        val gone = try { ctx.contentResolver.delete(Uri.parse(s.uri), null, null) > 0 } catch (e: Exception) { false } ||
            (SongFiles.direct() && try { src.delete().also { if (it) SongFiles.scan(ctx, src.absolutePath, null) } } catch (e: Exception) { false })
        return if (gone) Result.COPIED else Result.COPIED_KEEP
    }

    /** The song's lyrics file (.lrc) follows it, when the app may write there directly. */
    private fun sidecars(src: File, dir: File, copy: Boolean = false) {
        if (!SongFiles.direct()) return
        try {
            val lrc = File(src.parentFile, src.nameWithoutExtension + ".lrc")
            if (!lrc.isFile) return
            val dst = File(dir, lrc.name)
            if (dst.exists()) return
            if (copy || !lrc.renameTo(dst)) { lrc.copyTo(dst); lrc.delete() }
        } catch (e: Exception) { }
    }
}
