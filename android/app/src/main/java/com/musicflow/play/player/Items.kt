package com.musicflow.play.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.musicflow.play.data.Song

/** Songs ↔ the player's items. The media id is the file's uri, the same in the database and the queue. */
object Items {
    const val EXTRA_SONG_ID = "td_song_id"
    /** The song's address, read back by the cover loader of the notification and the widgets. */
    const val EXTRA_URI = "td_uri"

    fun of(s: Song): MediaItem = MediaItem.Builder()
        .setMediaId(s.uri)
        .setUri(Uri.parse(s.uri))
        .setMimeType(s.mime.ifEmpty { null })
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(s.title)
                .setArtist(s.artist)
                .setAlbumTitle(s.album)
                .setAlbumArtist(s.albumArtist.ifEmpty { null })
                .setGenre(s.genre.ifEmpty { null })
                .setTrackNumber(s.trackNo.takeIf { it > 0 })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                // A content:// address of the cover (see AutoArt): Android Auto, its queue and the system's media controls
                // can only show pictures given that way.
                .setArtworkUri(com.musicflow.play.auto.AutoArt.song(s.uri))
                .setExtras(Bundle().apply { putLong(EXTRA_SONG_ID, s.id); putString(EXTRA_URI, s.uri) })
                .build()
        )
        .build()

    /** A live radio (iRadio). Its address is also in the request, so it reaches the player service whole. */
    fun radio(s: com.musicflow.play.online.Radios.Station): MediaItem {
        val uri = Uri.parse(s.url)
        val hls = s.hls || s.url.substringBefore('?').endsWith(".m3u8", true)
        if (!hls) TimeShift.mark(s.url)
        return MediaItem.Builder()
            .setMediaId(s.url)
            .setUri(uri)
            .apply { if (hls) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(s.name)
                    .setArtist(listOf("iRadio", s.country).filter { it.isNotBlank() }.joinToString(" · "))
                    .setStation(s.name)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .setArtworkUri(s.favicon.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) })
                    .setExtras(Bundle().apply {
                        putString(EXTRA_URI, s.url)
                        putBoolean(com.musicflow.play.online.Radios.EXTRA_RADIO, true)
                        putBoolean(com.musicflow.play.online.Radios.EXTRA_HLS, hls)
                        putString(com.musicflow.play.online.Radios.EXTRA_ID, s.id)
                        putStringArrayList(com.musicflow.play.online.Radios.EXTRA_ALTS, ArrayList(s.alts))
                    })
                    .build()
            )
            .build()
    }

    /** True for a live radio of iRadio. */
    fun isRadio(item: MediaItem?): Boolean = item?.mediaMetadata?.extras?.getBoolean(com.musicflow.play.online.Radios.EXTRA_RADIO) == true

    fun folder(id: String, title: String, subtitle: String = "", type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED): MediaItem =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle.ifEmpty { null })
                .setIsBrowsable(true).setIsPlayable(false).setMediaType(type).build()
        ).build()
}
