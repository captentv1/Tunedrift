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
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    /** The songs not already in [to] (only files of the phone or the SD card). */
    fun toMove(songs: List<Song>, to: SongFiles.Place): List<Song> {
        val dir = to.dir.absolutePath.trimEnd('/')
        return songs.filter { it.path.startsWith("/") && File(it.path).parent?.trimEnd('/')?.equals(dir, ignoreCase = true) == false }
    }

    /** Every song into the folder chosen in the picker. */
    fun start(ctx: Context, tree: Uri, songs: List<Song>) {
        val to = SongFiles.placeOfTree(tree) ?: return
        go(ctx, tree, toMove(songs, to).map { it to to }, SongFiles.storageName(to) + " · " + to.folder.ifEmpty { "/" })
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
        go(ctx, tree, plan, "SD card (back to their folders)", cleanPhone = true)

    private fun go(ctx: Context, tree: Uri?, plan: List<Pair<Song, SongFiles.Place>>, label: String, cleanPhone: Boolean = false) {
        if (job?.isActive == true) return
        _state.value = State(running = true, total = plan.size, folder = label)
        if (plan.isEmpty()) { finish(); return }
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
                if (r != Result.FAILED) File(s.path).parentFile?.let { left += it }
                _state.update { st -> st.copy(done = st.done + 1,
                    moved = st.moved + if (r != Result.FAILED) 1 else 0,
                    failed = st.failed + if (r == Result.FAILED) 1 else 0,
                    originals = if (r == Result.COPIED_KEEP) st.originals + s.uri else st.originals) }
                val st = _state.value
                try { com.musicflow.play.WorkService.update(ctx, "Moving songs: ${st.done} / ${st.total}", st.done * 100 / st.total.coerceAtLeast(1)) } catch (e: Throwable) { }
            }
            if (cleanPhone) emptyFolders(left)
            finish()
        }
    }

    /** The folders left empty on the phone (and their empty parents) are removed. Never a folder with a file in it. */
    private fun emptyFolders(dirs: Set<File>) {
        if (!SongFiles.direct()) return
        val primary = File(SongFiles.primaryRoot())
        for (d0 in dirs) {
            var d: File? = d0
            while (d != null && d != primary && d.absolutePath.startsWith(primary.absolutePath + "/") && d.parentFile != primary) {
                val kids = d.listFiles() ?: break
                if (kids.isNotEmpty()) break
                if (!d.delete()) break
                d = d.parentFile
            }
        }
    }

    fun stop() { job?.cancel() }

    private fun finish() {
        try {
            if (com.musicflow.play.online.Online.queue.value.none { it.state == "queued" || it.state == "working" } && !com.musicflow.play.online.Shrink.state.value.running)
                com.musicflow.play.WorkService.stop(Td.app)
        } catch (e: Throwable) { }
        _state.update { it.copy(running = false, current = "", askDelete = it.originals.isNotEmpty() && Build.VERSION.SDK_INT >= 30) }
        Td.repo.scanNow()
    }

    /** The grouped request was shown. */
    fun askedDelete() { _state.update { it.copy(askDelete = false) } }

    /** After Android deleted the originals. */
    fun forgetOriginals() { _state.update { it.copy(originals = emptyList(), askDelete = false) } }

    private enum class Result { MOVED, COPIED, COPIED_KEEP, FAILED }

    private suspend fun one(ctx: Context, s: Song, to: SongFiles.Place, tree: Uri?): Result {
        val src = File(s.path)
        val name = src.name
        val from = SongFiles.placeOf(src.parent.orEmpty())
        val taken = File(to.dir, name).exists()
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
        // 2. Copied, checked, then the original deleted.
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
