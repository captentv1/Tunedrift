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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/**
 * Songs already on the phone converted into another format (MusicFlow's "shrink"): big FLAC or WAV files made
 * smaller, or a whole library put into one format for a car or an old player. A new file is written next to each
 * song, with the same info, cover and lyrics; the originals are deleted only when the person asks.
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
    private val _state = MutableStateFlow(State())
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

    fun start(ctx: Context, songs: List<Song>, format: Formats.Format) {
        if (job?.isActive == true || songs.isEmpty()) return
        _state.value = State(running = true, total = songs.size, startedAt = System.currentTimeMillis(), totalMs = songs.sumOf { it.durationMs })
        job = scope.launch {
            for (s in songs) {
                if (!isActive) break
                _state.value = _state.value.copy(current = s.title)
                val saved = try { one(ctx, s, format) } catch (e: Throwable) { -1L }
                _state.value = _state.value.copy(
                    done = _state.value.done + 1,
                    failed = _state.value.failed + if (saved < 0) 1 else 0,
                    savedBytes = _state.value.savedBytes + saved.coerceAtLeast(0),
                    doneMs = _state.value.doneMs + s.durationMs,
                    originals = if (saved >= 0) _state.value.originals + s.uri else _state.value.originals)
            }
            _state.value = _state.value.copy(running = false, current = "")
            Td.repo.scanNow()
        }
    }

    fun stop() { job?.cancel(); _state.value = _state.value.copy(running = false, current = "") }

    /** After the originals were deleted. */
    fun forgetOriginals() { _state.value = _state.value.copy(originals = emptyList()) }

    /** Bytes saved (negative: failed). */
    private fun one(ctx: Context, s: Song, format: Formats.Format): Long {
        val ext = s.path.substringAfterLast('.', "bin").lowercase()
        val src = File(ctx.cacheDir, "shrink-src.$ext")
        val dst = File(ctx.cacheDir, "shrink-out.${format.ext}")
        try {
            ctx.contentResolver.openInputStream(android.net.Uri.parse(s.uri))?.use { i -> src.outputStream().use { i.copyTo(it) } } ?: return -1
            val opts = Convert.Options(format, Td.prefs.dlSampleRate.value, false, false,
                mapOf("title" to s.title, "artist" to s.artist, "album" to s.album), sourceIsOpus = ext == "opus")
            if (!Convert.run(src, dst, opts)) return -1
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
            val name = File(s.path).nameWithoutExtension + "." + format.ext
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory().absolutePath
            val folder = File(s.path).parent.orEmpty().removePrefix(root).trim('/').ifEmpty { "Music" }
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                    put(MediaStore.Audio.Media.MIME_TYPE, format.mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "$folder/")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv) ?: return -1
                ctx.contentResolver.openOutputStream(uri)!!.use { o -> dst.inputStream().use { it.copyTo(o) } }
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            } else {
                val f = File(File(s.path).parentFile, name)
                dst.copyTo(f, overwrite = false)
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(format.mime), null)
            }
            return (src.length() - dst.length()).coerceAtLeast(0)
        } finally { src.delete(); dst.delete() }
    }
}
