package com.musicflow.play.online

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.musicflow.play.Td
import com.musicflow.play.data.Song
import com.musicflow.play.media.TagEdit
import com.musicflow.play.media.Tags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/**
 * Songs already on the phone converted into another format (MusicFlow's "shrink"): big FLAC or WAV files made
 * smaller, or a whole library put into one format for a car or an old player. A new file is written next to each
 * song, with the same info, cover and lyrics. Once the new file is checked (it exists, it can be read, same length),
 * favorites, plays, playlists and lyrics move to it, and the original is deleted when "Delete the original after
 * converting" is on (otherwise only when the person asks).
 */
object Shrink {
    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val failed: Int = 0,
        val savedBytes: Long = 0L,
        val current: String = "",
        /** The songs converted: their original files, to delete when the person asks. */
        val originals: List<String> = emptyList(),
        /** When it started, and how much music (ms) is converted out of the total: the time left is measured. */
        val startedAt: Long = 0L,
        val doneMs: Long = 0L,
        val totalMs: Long = 0L,
        /** The originals Android must allow to delete (one grouped request, asked by the main screen). */
        val askDelete: Boolean = false,
        /** Originals deleted by themselves after converting. */
        val deleted: Int = 0,
    ) {
        /** Seconds left, from the real speed of this phone (null until one song is done). */
        val secondsLeft: Long? get() {
            if (doneMs <= 0 || startedAt <= 0) return null
            val spent = (System.currentTimeMillis() - startedAt) / 1000.0
            return (spent / doneMs * (totalMs - doneMs)).toLong().coerceAtLeast(0)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** Originals checked but not deleted yet: kept on the phone, so an update or a restart in the middle loses none. */
    private val _state = MutableStateFlow(Td.prefs.shrinkToDelete.value.toList().let { left ->
        State(originals = left, askDelete = left.isNotEmpty() && Td.prefs.shrinkDeleteOriginal.value && Build.VERSION.SDK_INT >= 30)
    })
    val state: StateFlow<State> get() = _state

    /** "lossless": FLAC, WAV, ALAC and other lossless files; "big": songs above 256 kbps; "all": every song not already in the format. */
    fun candidates(songs: List<Song>, scopeId: String, format: Formats.Format): List<Song> = songs.filter { s ->
        val ext = s.path.substringAfterLast('.', "").lowercase()
        val kbps = if (s.durationMs > 0) s.size * 8 / s.durationMs else 0L
        // AAC and ALAC are both .m4a: told apart by their bitrate.
        val same = when (format.id) {
            "alac" -> ext == "m4a" && kbps > 500
            "aac-256", "m4a" -> ext == "m4a" && kbps <= 500
            else -> ext == format.ext
        }
        !same && when (scopeId) {
            "lossless" -> ext in setOf("flac", "wav", "aiff", "aif") || (ext == "m4a" && kbps > 500)
            "big" -> kbps > 256
            else -> true
        }
    }

    /** Songs converted at the same time: each FFmpeg uses one core, so a few run side by side (2 to 4). */
    private fun workers(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    fun start(ctx: Context, songs: List<Song>, format: Formats.Format) {
        if (job?.isActive == true || songs.isEmpty()) return
        _state.update { State(running = true, total = songs.size, startedAt = System.currentTimeMillis(), totalMs = songs.sumOf { it.durationMs },
            originals = it.originals, deleted = it.deleted) }
        // Already converted (a run stopped in the middle, or an update): the new file next to it is checked and used.
        val made = Td.repo.library.value.songs.filter { it.ext == format.ext && candidates(listOf(it), "all", format).isEmpty() }
            .associateBy { it.path.substringBeforeLast('.').lowercase() }
        val next = java.util.concurrent.atomic.AtomicInteger(0)
        // A notification while it runs: the work is seen, and Android does not stop it in the middle.
        try { com.musicflow.play.WorkService.start(ctx, "Converting songs: 0 / ${songs.size}", 0) } catch (e: Throwable) { }
        job = scope.launch {
            coroutineScope {
                repeat(workers()) {
                    launch {
                        while (isActive) {
                            val s = songs.getOrNull(next.getAndIncrement()) ?: break
                            _state.update { it.copy(current = s.title) }
                            val twin = made[s.path.substringBeforeLast('.').lowercase()]
                            val r = try { if (twin != null) reuse(ctx, s, twin) else one(ctx, s, format) } catch (e: Throwable) { Done(-1L, false) }
                            // Only an original whose new file was checked can be deleted: right away when the app may.
                            val gone = r.checked && Td.prefs.shrinkDeleteOriginal.value && deleteNow(ctx, s.uri)
                            if (r.checked && !gone) keepForLater(s.uri)
                            _state.update { st -> st.copy(
                                done = st.done + 1,
                                failed = st.failed + if (r.saved < 0) 1 else 0,
                                savedBytes = st.savedBytes + r.saved.coerceAtLeast(0),
                                doneMs = st.doneMs + s.durationMs,
                                deleted = st.deleted + if (gone) 1 else 0,
                                originals = if (r.checked && !gone) st.originals + s.uri else st.originals) }
                            val st = _state.value
                            try { com.musicflow.play.WorkService.update(ctx, "Converting songs: ${st.done} / ${st.total}", st.done * 100 / st.total.coerceAtLeast(1)) } catch (e: Throwable) { }
                        }
                    }
                }
            }
            finish()
        }
    }

    /** Deleted without asking (the app's own downloads, older Android). False: Android must ask the person. */
    private fun deleteNow(ctx: Context, uri: String): Boolean =
        try { ctx.contentResolver.delete(android.net.Uri.parse(uri), null, null) > 0 } catch (e: Throwable) { false }

    private val saveLock = Any()
    private fun keepForLater(uri: String) = synchronized(saveLock) { Td.prefs.shrinkToDelete.value = Td.prefs.shrinkToDelete.value + uri }

    /** A song already converted before: its new file is checked, and everything moves to it. */
    private suspend fun reuse(ctx: Context, s: Song, twin: Song): Done = reuse(ctx, s, twin.uri)

    private suspend fun reuse(ctx: Context, s: Song, twinUri: String): Done {
        val uri = android.net.Uri.parse(twinUri)
        val bytes = try { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L } catch (e: Throwable) { -1L }
        val ok = bytes > 0 && check(ctx, uri, bytes, s.durationMs)
        if (!ok) return Done(-1, false)
        Td.repo.moveSong(s.uri, twinUri)
        return Done((s.size - bytes).coerceAtLeast(0), true)
    }

    /** At the end (or after Stop): Android asks once for the originals it did not let the app delete. */
    private fun finish() {
        // The notification goes, unless downloads still use it.
        try {
            if (com.musicflow.play.online.Online.queue.value.none { it.state == "queued" || it.state == "working" }) com.musicflow.play.WorkService.stop(Td.app)
        } catch (e: Throwable) { }
        _state.update { st -> st.copy(running = false, current = "",
            askDelete = Td.prefs.shrinkDeleteOriginal.value && st.originals.isNotEmpty() && Build.VERSION.SDK_INT >= 30) }
        Td.repo.scanNow()
    }

    fun stop() {
        val j = job ?: return
        j.cancel()
        scope.launch { try { j.join() } catch (e: Throwable) { }; finish() }
    }

    /** The grouped request was shown: not shown again. */
    fun askedDelete() { _state.value = _state.value.copy(askDelete = false) }

    /** After the originals were deleted. */
    fun forgetOriginals() {
        synchronized(saveLock) { Td.prefs.shrinkToDelete.value = emptySet() }
        _state.update { it.copy(deleted = it.deleted + it.originals.size, originals = emptyList(), askDelete = false) }
    }

    /** [saved]: bytes saved (negative: failed). [checked]: the new file exists, can be read and has the same length. */
    private class Done(val saved: Long, val checked: Boolean)

    /** The new file exists, has all its bytes, can be read, and lasts as long as the original (2 s or 2 % apart at most). */
    private fun check(ctx: Context, uri: android.net.Uri, bytes: Long, sourceMs: Long): Boolean = try {
        val size = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        if (size != bytes || size <= 0) false
        else {
            val mmr = android.media.MediaMetadataRetriever()
            try {
                mmr.setDataSource(ctx, uri)
                val ms = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                ms > 0 && sourceMs > 0 && kotlin.math.abs(ms - sourceMs) <= maxOf(2000L, sourceMs / 50)
            } finally { try { mmr.release() } catch (e: Throwable) { } }
        }
    } catch (e: Throwable) { false }

    /** The address of [name] in [folder], when that file already exists. */
    private fun existing(ctx: Context, folder: String, name: String, path: String): String? = try {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        val q: Pair<String, Array<String>> = if (Build.VERSION.SDK_INT >= 29)
            "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?" to arrayOf(name, "$folder/")
        else "${MediaStore.Audio.Media.DATA} = ?" to arrayOf(path)
        ctx.contentResolver.query(base, arrayOf(MediaStore.Audio.Media._ID), q.first, q.second, null)?.use { c ->
            if (c.moveToFirst()) android.content.ContentUris.withAppendedId(base, c.getLong(0)).toString() else null
        }
    } catch (e: Throwable) { null }

    /** The length of a local file, read from the file itself. */
    private fun lengthMs(f: File): Long = try {
        val mmr = android.media.MediaMetadataRetriever()
        try { mmr.setDataSource(f.path); mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L }
        finally { try { mmr.release() } catch (e: Throwable) { } }
    } catch (e: Throwable) { 0L }

    private suspend fun one(ctx: Context, s: Song, format: Formats.Format): Done {
        val ext = s.path.substringAfterLast('.', "bin").lowercase()
        // One pair of work files per song: several songs are converted at the same time.
        val src = File(ctx.cacheDir, "shrink-src-${s.id}.$ext")
        val dst = File(ctx.cacheDir, "shrink-out-${s.id}.${format.ext}")
        val name = File(s.path).nameWithoutExtension + "." + format.ext
        @Suppress("DEPRECATION")
        val root = Environment.getExternalStorageDirectory().absolutePath
        val folder = File(s.path).parent.orEmpty().removePrefix(root).trim('/').ifEmpty { "Music" }
        // A file of this name is already there (converted before): checked and used, never a "name (1)" copy.
        existing(ctx, folder, name, File(File(s.path).parentFile, name).path)?.let { u ->
            val r = reuse(ctx, s, u)
            if (r.checked) return r
        }
        try {
            ctx.contentResolver.openInputStream(android.net.Uri.parse(s.uri))?.use { i -> src.outputStream().use { i.copyTo(it) } } ?: return Done(-1, false)
            val sourceMs = lengthMs(src).takeIf { it > 0 } ?: s.durationMs
            val opts = Convert.Options(format, Td.prefs.dlSampleRate.value, false, false,
                mapOf("title" to s.title, "artist" to s.artist, "album" to s.album), sourceIsOpus = ext == "opus")
            if (!Convert.run(src, dst, opts)) return Done(-1, false)
            // Same info, cover and lyrics as the original.
            try {
                val tag = try { AudioFileIO.read(src).tag } catch (e: Throwable) { null }
                fun g(k: FieldKey) = try { tag?.getFirst(k).orEmpty() } catch (e: Exception) { "" }
                Tags.apply(dst, TagEdit(g(FieldKey.TITLE).ifEmpty { s.title }, g(FieldKey.ARTIST).ifEmpty { s.artist }, g(FieldKey.ALBUM).ifEmpty { s.album },
                    g(FieldKey.ALBUM_ARTIST).ifEmpty { s.albumArtist }, g(FieldKey.GENRE).ifEmpty { s.genre },
                    g(FieldKey.YEAR).ifEmpty { if (s.year > 0) "${s.year}" else "" }, g(FieldKey.TRACK).ifEmpty { if (s.trackNo > 0) "${s.trackNo}" else "" },
                    g(FieldKey.LYRICS).ifEmpty { null },
                    (try { tag?.firstArtwork?.binaryData } catch (e: Exception) { null })
                        ?: try { kotlinx.coroutines.runBlocking { com.musicflow.play.media.Covers.bytes(ctx, s.title, s.artist, s.album, (s.durationMs / 1000).toInt()) } } catch (e: Throwable) { null }))
            } catch (e: Throwable) { }
            val newUri: android.net.Uri?
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                    put(MediaStore.Audio.Media.MIME_TYPE, format.mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "$folder/")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv) ?: return Done(-1, false)
                ctx.contentResolver.openOutputStream(uri)!!.use { o -> dst.inputStream().use { it.copyTo(o) } }
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                // The same form of address as the library (content://media/external/audio/media/ID).
                newUri = android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, android.content.ContentUris.parseId(uri))
            } else {
                val f = File(File(s.path).parentFile, name)
                dst.copyTo(f, overwrite = false)
                val latch = java.util.concurrent.CountDownLatch(1)
                var found: android.net.Uri? = null
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(format.mime)) { _, u -> found = u; latch.countDown() }
                latch.await(20, java.util.concurrent.TimeUnit.SECONDS)
                newUri = found?.let { u -> try { android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, android.content.ContentUris.parseId(u)) } catch (e: Throwable) { null } }
            }
            val saved = (src.length() - dst.length()).coerceAtLeast(0)
            // Checked before anything moves: otherwise the original stays as it is, with everything attached to it.
            val ok = newUri != null && check(ctx, newUri, dst.length(), sourceMs)
            if (ok) try { Td.repo.moveSong(s.uri, newUri!!.toString()) } catch (e: Throwable) { return Done(saved, false) }
            return Done(saved, ok)
        } finally { src.delete(); dst.delete() }
    }
}
