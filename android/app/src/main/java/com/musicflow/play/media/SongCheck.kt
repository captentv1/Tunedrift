package com.musicflow.play.media

import android.content.Context
import android.net.Uri
import com.musicflow.play.Td
import com.musicflow.play.data.SameSong
import com.musicflow.play.data.Song
import com.musicflow.play.online.Online
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The songs that show 0:00. Android gives no length to an .opus file cut in the middle or to a "fragmented" M4A, and
 * keeps showing songs whose file is gone; other players refuse them. Here, after each reading of the library:
 *  - the file is gone: its entry is taken out of Android's music list;
 *  - the file plays but is badly built: it is rebuilt, same sound, same address (playlists and favorites kept);
 *  - the file is cut or unreadable, and Tunedrift downloaded it: it is downloaded again, the old one stays until then.
 * A file that can't be repaired is left as it is, never deleted.
 */
object SongCheck {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    /** A sentence for the screen once something was repaired (emptied when shown). */
    val message = MutableStateFlow("")

    /** The length Android itself reads (0: it can't, other players won't either). */
    fun androidMs(f: File): Long = try {
        val r = android.media.MediaMetadataRetriever()
        try { r.setDataSource(f.absolutePath); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L } finally { r.release() }
    } catch (e: Throwable) { 0L }

    /** The real length of a file, read by FFmpeg when Android can't (0: not a song, or nothing in it). */
    fun lengthMs(f: File): Long {
        androidMs(f).let { if (it > 0) return it }
        return try {
            ((com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(f.absolutePath)?.mediaInformation?.duration?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        } catch (e: Throwable) { 0L }
    }

    /** What was found for a file Android gives no length to: kept with its size, so each file is looked at once. */
    private fun note(uri: String) = "len:" + uri.substringAfterLast('/')
    private fun remember(uri: String, size: Long, ms: Long) = Td.prefs.sp.edit().putString(note(uri), "$size:$ms:${SongFiles.direct()}").apply()

    /** The length found before for this file (null: never looked at, or it changed since). */
    fun known(uri: String, size: Long): Long? = try {
        Td.prefs.sp.getString(note(uri), null)?.split(':')?.takeIf { it[0].toLong() == size }?.get(1)?.toLong()
    } catch (e: Exception) { null }

    /** Looked at already? Again once when the access to all files was given since: it can be repaired now. */
    private fun done(s: Song) = known(s.uri, s.size) != null && (!SongFiles.direct() || Td.prefs.sp.getString(note(s.uri), "").orEmpty().endsWith("true"))

    /** Called when the library has just been read. */
    fun start(ctx: Context) {
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try { run(ctx.applicationContext) } catch (e: Throwable) { android.util.Log.w("Tunedrift", "Song check", e) } finally { busy.set(false) }
        }
    }

    /** All the files looked for once each time the app starts, not only the ones without a length. */
    private var all = true
    /** Taken out once: asked again and again, Android would make the check go round in circles. */
    private val takenOut = HashSet<String>()

    private suspend fun run(ctx: Context) {
        if (com.musicflow.play.online.Shrink.state.value.running || Gather.state.value.running) return
        val songs = Td.db.tracks().songs()
        var gone = 0; var fixed = 0; var again = 0; var measured = 0
        for (s in songs) if ((all || s.durationMs <= 0) && s.uri !in takenOut && SongFiles.missing(ctx, s.uri, s.path)) { takenOut += s.uri; if (SongFiles.deleteForGood(ctx, s.uri, s.path)) gone++ }
        all = false
        for (s in songs) {
            // Its length is Android's own, or the one noted here for a file that could not be repaired then.
            if ((s.durationMs > 0 && known(s.uri, s.size) == null) || s.path.isEmpty() || done(s) || SongFiles.missing(ctx, s.uri, s.path)) continue
            when (one(ctx, s)) { Done.FIXED -> fixed++; Done.AGAIN -> again++; Done.MEASURED -> measured++; else -> { } }
        }
        if (gone + fixed + again + measured == 0) return
        Td.repo.scanNow()
        fun n(k: Int, what: String) = if (k == 0) null else "$k song${if (k > 1) "s" else ""} $what"
        message.value = listOfNotNull(n(fixed, "repaired"), n(again, "downloading again"), n(gone, "already deleted taken out of the list")).joinToString(", ")
    }

    private enum class Done { FIXED, MEASURED, AGAIN, LEFT }

    private suspend fun one(ctx: Context, s: Song): Done {
        val tmp = File(ctx.cacheDir, "check-${s.id}.${s.ext.ifEmpty { "bin" }}")
        try {
            ctx.contentResolver.openInputStream(Uri.parse(s.uri))?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: return Done.LEFT
            val ms = lengthMs(tmp)
            val mine = Online.isOwnDownload(s)
            // Cut in the middle? Compared with the length of the song in the catalog, only for the app's own downloads.
            val expected = if (!mine || ms <= 0) 0 else try {
                com.musicflow.play.online.Deezer.searchTracks(s.title, s.artist, 0)
                    .firstOrNull { SameSong.title(it.title) == SameSong.title(s.title) && SameSong.artists(it.artist).any { a -> a in SameSong.artists(s.artist) } }?.durationSec ?: 0
            } catch (e: Exception) { 0 }
            if (mine && (ms <= 0 || (expected > 0 && ms < expected * 900L))) {
                // Without the internet it waits for the next time: nothing is deleted meanwhile.
                if (!Online.hasInternet(ctx)) return Done.LEFT
                if (Online.repair(s, expected)) return Done.AGAIN
            }
            if (ms > 0) {
                val out = File(ctx.cacheDir, "check-${s.id}-out.${s.ext}")
                try {
                    // Not a file of this app and no right to change it: Android refuses, the length is only noted.
                    fun put() = try { SongFiles.overwrite(ctx, s.uri, s.path, out) } catch (e: SecurityException) { false }
                    if (Tags.rebuild(tmp, out) && kotlin.math.abs(androidMs(out) - ms) <= 2000 && put()) {
                        SongFiles.scan(ctx, s.path, null)
                        remember(s.uri, out.length(), ms)
                        return Done.FIXED
                    }
                } finally { out.delete() }
            }
            remember(s.uri, s.size, ms)
            return if (ms > 0) Done.MEASURED else Done.LEFT
        } finally { tmp.delete() }
    }
}
