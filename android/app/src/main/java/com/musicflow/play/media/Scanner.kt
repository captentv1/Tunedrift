package com.musicflow.play.media

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.musicflow.play.data.TrackRow

/** Reads the songs of the phone from Android's media index (MediaStore): fast, no file to open. */
object Scanner {
    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "mp4", "aac", "ogg", "oga", "opus", "wav", "wma", "webm", "amr", "3gp", "mka", "aif", "aiff")

    fun scan(ctx: Context, folders: Set<String>, minDurationSec: Int, progress: (Int) -> Unit): List<TrackRow> {
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ARTIST, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.IS_MUSIC, MediaStore.Audio.Media.IS_RINGTONE, MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_ALARM,
        )
        if (Build.VERSION.SDK_INT >= 29) cols.add(MediaStore.Audio.Media.RELATIVE_PATH)
        if (Build.VERSION.SDK_INT >= 30) cols.add(MediaStore.Audio.Media.GENRE)
        val out = ArrayList<TrackRow>()
        ctx.contentResolver.query(uri, cols.toTypedArray(), null, null, null)?.use { c ->
            fun idx(n: String) = c.getColumnIndex(n)
            val iId = idx(MediaStore.Audio.Media._ID); val iData = idx(MediaStore.Audio.Media.DATA)
            val iName = idx(MediaStore.Audio.Media.DISPLAY_NAME); val iTitle = idx(MediaStore.Audio.Media.TITLE)
            val iArtist = idx(MediaStore.Audio.Media.ARTIST); val iAlbum = idx(MediaStore.Audio.Media.ALBUM)
            val iAlbumArtist = idx(MediaStore.Audio.Media.ALBUM_ARTIST); val iYear = idx(MediaStore.Audio.Media.YEAR)
            val iTrack = idx(MediaStore.Audio.Media.TRACK); val iDur = idx(MediaStore.Audio.Media.DURATION)
            val iMime = idx(MediaStore.Audio.Media.MIME_TYPE); val iSize = idx(MediaStore.Audio.Media.SIZE)
            val iAdded = idx(MediaStore.Audio.Media.DATE_ADDED); val iMod = idx(MediaStore.Audio.Media.DATE_MODIFIED)
            val iMusic = idx(MediaStore.Audio.Media.IS_MUSIC); val iRing = idx(MediaStore.Audio.Media.IS_RINGTONE)
            val iNotif = idx(MediaStore.Audio.Media.IS_NOTIFICATION); val iAlarm = idx(MediaStore.Audio.Media.IS_ALARM)
            val iRel = if (Build.VERSION.SDK_INT >= 29) idx(MediaStore.Audio.Media.RELATIVE_PATH) else -1
            val iGenre = if (Build.VERSION.SDK_INT >= 30) idx(MediaStore.Audio.Media.GENRE) else -1
            fun str(i: Int) = if (i >= 0) c.getString(i)?.trim().orEmpty() else ""
            fun int(i: Int) = if (i >= 0 && !c.isNull(i)) c.getInt(i) else 0
            fun long(i: Int) = if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
            val titleFirst = try { com.musicflow.play.Td.prefs.dlNaming.value == "title-artist" } catch (e: Throwable) { false }
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val path = str(iData)
                val name = str(iName).ifEmpty { path.substringAfterLast('/') }
                val ext = name.substringAfterLast('.', "").lowercase()
                val isMusic = int(iMusic) != 0
                if (int(iRing) != 0 || int(iNotif) != 0 || int(iAlarm) != 0) continue
                if (!isMusic && ext !in AUDIO_EXT) continue
                // No length from Android: the one Tunedrift read in the file itself, if it did (see SongCheck).
                val dur = long(iDur).let { d -> if (d > 0) d else com.musicflow.play.media.SongCheck.known(ContentUris.withAppendedId(uri, id).toString(), long(iSize)) ?: 0L }
                if (dur in 1 until minDurationSec * 1000L) continue
                val rel = if (iRel >= 0) str(iRel) else relativeFromPath(path)
                val folder = rel.ifEmpty { relativeFromPath(path) }
                if (folders.isNotEmpty() && folders.none { folder.startsWith(it, ignoreCase = true) }) continue
                val rawTitle = str(iTitle)
                val base = name.substringBeforeLast('.')
                // Files without tags: "Artist - Title.mp3" gives both.
                var title = rawTitle.ifEmpty { base }
                var artist = str(iArtist).let { if (it == "<unknown>") "" else it }
                if (artist.isEmpty() && (title == base) && base.contains(" - ")) {
                    val (a, t) = com.musicflow.play.data.Library.fromFileName(base, titleFirst)
                    artist = a; title = t
                }
                val album = str(iAlbum).let { if (it == "<unknown>") "" else it }
                val track = int(iTrack)
                out.add(
                    TrackRow(
                        id = id,
                        uri = ContentUris.withAppendedId(uri, id).toString(),
                        path = path,
                        title = title,
                        artist = artist.ifEmpty { "Unknown artist" },
                        album = album,
                        albumArtist = str(iAlbumArtist),
                        genre = str(iGenre),
                        year = int(iYear),
                        trackNo = if (track >= 1000) track % 1000 else track,
                        durationMs = dur,
                        mime = str(iMime),
                        folder = folder,
                        size = long(iSize),
                        dateAdded = long(iAdded),
                        dateModified = long(iMod),
                    )
                )
                if (out.size % 200 == 0) progress(out.size)
            }
        }
        progress(out.size)
        return out
    }

    /** "/storage/emulated/0/Music/Rock/a.mp3" → "Music/Rock/". */
    private fun relativeFromPath(path: String): String {
        val dir = path.substringBeforeLast('/', "")
        val m = Regex("^/storage/(?:emulated/\\d+|[^/]+)/?(.*)$").find(dir) ?: return dir.trimStart('/') + "/"
        val r = m.groupValues[1]
        return if (r.isEmpty()) "" else "$r/"
    }

    /** The folders that hold music, for the folder choice in the settings ("Music/", "Download/"…). */
    fun topFolders(rows: Collection<String>): List<Pair<String, Int>> =
        rows.map { it.trim('/').substringBefore('/') + "/" }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
}
