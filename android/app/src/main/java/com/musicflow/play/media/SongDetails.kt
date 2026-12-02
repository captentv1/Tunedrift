package com.musicflow.play.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.musicflow.play.data.Song
import java.text.DateFormat
import java.util.Date

/** What a song file really is: format, quality, size and where it is (the "Song details" sheet). */
object SongDetails {
    data class Tech(val codec: String, val sampleRate: Int, val channels: Int, val bitDepth: Int)

    fun read(ctx: Context, s: Song): Tech? = try {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, Uri.parse(s.uri), null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }.firstOrNull { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }?.let { f ->
                fun int(k: String) = if (f.containsKey(k)) f.getInteger(k) else 0
                val enc = if (android.os.Build.VERSION.SDK_INT >= 24) int(MediaFormat.KEY_PCM_ENCODING) else 0
                val bits = int("bits-per-sample").takeIf { it > 0 } ?: when (enc) { 3 -> 8; 2 -> 16; 21 -> 24; 22, 4 -> 32; else -> 0 }
                Tech(f.getString(MediaFormat.KEY_MIME).orEmpty().removePrefix("audio/"), int(MediaFormat.KEY_SAMPLE_RATE), int(MediaFormat.KEY_CHANNEL_COUNT), bits)
            }
        } finally { ex.release() }
    } catch (e: Exception) { null }

    private val LOSSLESS = setOf("flac", "wav", "aiff", "aif")

    fun rows(s: Song, t: Tech?): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun add(k: String, v: String) { if (v.isNotBlank()) out.add(k to v) }
        add("Title", s.title); add("Artist", s.artist); add("Album", s.album); add("Album artist", s.albumArtist)
        add("Genre", s.genre); if (s.year > 0) add("Year", s.year.toString()); if (s.trackNo > 0) add("Track", (s.trackNo % 1000).toString())
        add("Duration", "%d:%02d".format(s.durationMs / 60000, s.durationMs / 1000 % 60))
        val codec = t?.codec.orEmpty()
        val lossless = s.ext in LOSSLESS || codec == "flac" || codec == "alac" || codec.startsWith("raw")
        add("Format", s.ext.uppercase() + (if (codec.isNotEmpty() && !codec.equals(s.ext, true)) " ($codec)" else "") + if (lossless) " · lossless" else "")
        if (s.durationMs > 0 && s.size > 0) add("Bitrate", "${s.size * 8 / s.durationMs} kbps" + if (lossless) "" else " (average)")
        if (t != null && t.sampleRate > 0) add("Sample rate", "%.1f kHz".format(t.sampleRate / 1000.0).replace(".0 ", " "))
        if (t != null && t.bitDepth > 0) add("Bit depth", "${t.bitDepth} bits")
        if (t != null && t.channels > 0) add("Channels", when (t.channels) { 1 -> "Mono"; 2 -> "Stereo"; else -> "${t.channels}" })
        add("Size", "%.1f MB".format(s.size / 1e6))
        add("File", s.path)
        if (s.dateAdded > 0) add("Added", DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(if (s.dateAdded < 10_000_000_000L) s.dateAdded * 1000 else s.dateAdded)))
        add("Plays", s.playCount.toString())
        if (s.lastPlayedMs > 0) add("Last played", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastPlayedMs)))
        return out
    }
}
