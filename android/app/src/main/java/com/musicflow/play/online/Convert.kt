package com.musicflow.play.online

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File

/**
 * The download formats (GitHub version). YouTube gives AAC (M4A, ~128 kbps) and Opus (WebM, ~130-160 kbps):
 * "Original" formats keep that sound as it is (nothing re-encoded, fastest, smallest); the others are converted
 * on the phone with FFmpeg, as in Tunedrift 1.x.
 */
object Formats {
    data class Format(
        val id: String,
        val label: String,
        /** Shown under the chips. */
        val about: String,
        val ext: String,
        val mime: String,
        /** About how many MB for a 4-minute song. */
        val mbPer4Min: Double,
        val converted: Boolean,
        val lossless: Boolean = false,
        /** Bitrate in kbps (nominal for compressed formats, typical for lossless ones). */
        val kbps: Int = 0,
        /** Sound quality, 1 to 5 (5 = the exact sound of the source). */
        val stars: Int = 3,
        /** What you hear in practice (the quality table). */
        val hear: String = "",
    ) {
        /** About how many MB for one minute. */
        val mbPerMin: Double get() = mbPer4Min / 4
    }

    val all = listOf(
        Format("m4a", "AAC original", "The sound YouTube gives, kept as it is (M4A). Fastest, small, plays everywhere.", "m4a", "audio/mp4", 3.9, false, kbps = 128, stars = 3, hear = "Good on phone speakers and earbuds; on good headphones the cymbals and reverb are a little less clean."),
        Format("opus", "Opus original", "YouTube's best sound, kept as it is (.opus). Fast and small; a bit better than AAC.", "opus", "audio/ogg", 4.2, false, kbps = 140, stars = 4, hear = "Very close to the source for most people: Opus sounds better than MP3 or AAC at the same size."),
        Format("mp3-320", "MP3 320", "MP3 at 320 kbps: the best MP3, plays on every device and car.", "mp3", "audio/mpeg", 9.6, true, kbps = 320, stars = 4, hear = "Almost nobody hears a difference with the original, even on good headphones."),
        Format("mp3-256", "MP3 256", "MP3 at 256 kbps.", "mp3", "audio/mpeg", 7.7, true, kbps = 256, stars = 4, hear = "Very hard to tell from 320; a good choice for a big library."),
        Format("mp3-192", "MP3 192", "MP3 at 192 kbps: good sound, smaller files.", "mp3", "audio/mpeg", 5.8, true, kbps = 192, stars = 3, hear = "Good for the car, earbuds and the phone; small details are lost on very good headphones."),
        Format("mp3-128", "MP3 128", "MP3 at 128 kbps: the smallest MP3, to save space.", "mp3", "audio/mpeg", 3.9, true, kbps = 128, stars = 2, hear = "Fine on phone speakers; a little dull or swirly (cymbals, applause) on good headphones."),
        Format("aac-256", "AAC 256", "AAC (M4A) at 256 kbps, made from the best source.", "m4a", "audio/mp4", 7.7, true, kbps = 256, stars = 4, hear = "Like Apple Music: transparent for almost everyone."),
        Format("flac", "FLAC", "Lossless FLAC: an exact copy of the best sound YouTube gives (it can't add detail the source does not have).", "flac", "audio/flac", 26.0, true, true, kbps = 870, stars = 5, hear = "Exactly the sound of its source, bit for bit. Only better than MP3 320 when the source itself is lossless (CD, FLAC)."),
        Format("alac", "ALAC", "Apple Lossless (M4A): lossless like FLAC, for iPhone, iTunes and Apple Music.", "m4a", "audio/mp4", 27.0, true, true, kbps = 900, stars = 5, hear = "The same sound as FLAC (exact copy), in Apple's format."),
        Format("wav", "WAV", "Uncompressed WAV: for editing software and DJ gear. Very big files.", "wav", "audio/wav", 42.0, true, true, kbps = 1411, stars = 5, hear = "The same sound as FLAC, not compressed at all: 1.6 times bigger for nothing more to hear."),
    )

    /** Old saved values (2.1 to 2.5 had "m4a" and "opus"; 1.x had "aac") are read as the closest format. */
    fun of(id: String): Format = all.firstOrNull { it.id == id } ?: when (id) {
        "aac" -> all.first { it.id == "aac-256" }
        else -> all.first()
    }
}

/** FFmpeg (the same audio build as Tunedrift 1.x) run inside the app. */
object Convert {
    @Volatile private var broken = false

    class Options(
        val format: Formats.Format,
        val sampleRate: Int,
        val trimSilence: Boolean,
        val sameLoudness: Boolean,
        val tags: Map<String, String>,
        /** The downloaded file is already Opus (then "Opus original" only changes its container). */
        val sourceIsOpus: Boolean,
        /** The source lost sound when it was compressed (dull highs): they are brought back while converting. */
        val repair: Boolean = false,
        /** The source is saturated (peaks cut flat, it crackles): the cut peaks are rebuilt. */
        val declip: Boolean = false,
    ) {
        /** The sound is encoded again (filters can then apply). */
        val reencode: Boolean get() = format.converted || (format.id == "opus" && !sourceIsOpus)
    }

    /** Codec arguments for a format. */
    private fun codec(o: Options): List<String> {
        val rate = if (o.sampleRate > 0) listOf("-ar", o.sampleRate.toString()) else emptyList()
        return when (o.format.id) {
            "mp3-320" -> listOf("-c:a", "libmp3lame", "-b:a", "320k")
            "mp3-256" -> listOf("-c:a", "libmp3lame", "-b:a", "256k")
            "mp3-192" -> listOf("-c:a", "libmp3lame", "-b:a", "192k")
            "mp3-128" -> listOf("-c:a", "libmp3lame", "-b:a", "128k")
            // "fast": the quick AAC coder (several times faster; at 256 kbps nobody hears a difference).
            "aac-256" -> listOf("-c:a", "aac", "-aac_coder", "fast", "-b:a", "256k", "-movflags", "+faststart")
            "flac" -> listOf("-c:a", "flac", "-sample_fmt", "s16", "-compression_level", "8") + rate
            "alac" -> listOf("-c:a", "alac", "-sample_fmt", "s16p", "-movflags", "+faststart") + rate
            "wav" -> listOf("-c:a", "pcm_s16le") + rate
            // Opus kept as it is: only its container changes (WebM to Ogg). No Opus stream: made from the AAC one.
            "opus" -> if (o.sourceIsOpus) listOf("-c:a", "copy") else listOf("-c:a", "libopus", "-b:a", "160k")
            else -> listOf("-c:a", "copy")
        }
    }

    /** Silences cut at the start and the end (a quiet intro is kept: only near-digital silence is cut). */
    private const val TRIM = "silenceremove=start_periods=1:start_threshold=-60dB:start_silence=0.2," +
        "areverse,silenceremove=start_periods=1:start_threshold=-60dB:start_silence=0.6,areverse"
    /** Saturated songs: the peaks the source cut flat are rebuilt (FFmpeg's declipper). */
    private const val DECLIP = "adeclip"
    /**
     * Songs that lost their highs when compressed (YouTube, small MP3s): the missing brightness (cymbals, voices'
     * air) is rebuilt from the sound itself, above 7.5 kHz, gently, so it sounds clearer without hiss.
     */
    private const val EXCITE = "aexciter=amount=1:drive=6:blend=0:freq=7500:ceil=16000"
    /** Never over the maximum after a repair. */
    private const val SAFE = "alimiter=limit=0.97:level=0"

    /** A lossy song that lost sound: compressed at 192 kbps or less (MP3, AAC, Opus, Ogg, WebM). */
    fun damaged(ext: String, kbps: Long): Boolean = ext.lowercase() in setOf("mp3", "m4a", "aac", "opus", "ogg", "webm", "wma") && kbps in 1..192

    /** Every song at about the same loudness (-14 LUFS, like the streaming apps), never clipping. */
    private const val LOUD = "loudnorm=I=-14:TP=-1.0:LRA=11"

    /**
     * Converts [src] into [dst]. False when FFmpeg is not usable on this phone or the conversion failed: the caller
     * then keeps the original file.
     */
    fun run(src: File, dst: File, o: Options): Boolean {
        if (broken) return false
        val args = ArrayList<String>()
        args += listOf("-y", "-hide_banner", "-loglevel", "error", "-i", src.absolutePath, "-vn", "-map_metadata", "-1")
        if (o.reencode) {
            val filters = buildList {
                if (o.declip) add(DECLIP)
                if (o.repair) add(EXCITE)
                if (o.trimSilence) add(TRIM)
                if (o.sameLoudness) add(LOUD)
                // After a repair, the louder peaks never go over the maximum (no new crackle).
                if ((o.repair || o.declip) && !o.sameLoudness) add(SAFE)
            }
            if (filters.isNotEmpty()) args += listOf("-af", filters.joinToString(","))
        }
        args += codec(o)
        if (o.format.id.startsWith("mp3")) args += listOf("-id3v2_version", "3")
        for ((k, v) in o.tags) if (v.isNotBlank()) args += listOf("-metadata", "$k=$v")
        args += dst.absolutePath
        return try {
            dst.delete()
            val session = FFmpegKit.executeWithArguments(args.toTypedArray())
            val ok = ReturnCode.isSuccess(session.returnCode) && dst.isFile && dst.length() > 1024
            if (!ok) dst.delete()
            // A repair this phone's FFmpeg can't do: converted again without it, never lost.
            if (!ok && (o.repair || o.declip)) return run(src, dst, Options(o.format, o.sampleRate, o.trimSilence, o.sameLoudness, o.tags, o.sourceIsOpus))
            ok
        } catch (e: Throwable) {
            // The native library could not load (a phone FFmpeg does not support): no more tries this session.
            broken = true
            dst.delete()
            false
        }
    }

    /**
     * Saturated at the source: the peak sits at the maximum and many samples touch it (the sound is cut flat,
     * it crackles). Read with FFmpeg's volumedetect, as MusicFlow did.
     */
    fun saturated(f: File): Boolean {
        if (broken) return false
        return try {
            val session = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-nostats", "-i", f.absolutePath, "-vn", "-af", "volumedetect", "-f", "null", "-"))
            val out = session.allLogsAsString ?: session.output ?: ""
            val max = Regex("""max_volume:\s*(-?[\d.]+) dB""").find(out)?.groupValues?.get(1)?.toDoubleOrNull() ?: return false
            val atTop = Regex("""histogram_0db:\s*(\d+)""").find(out)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            max >= -0.1 && atTop >= 2000
        } catch (e: Throwable) { false }
    }

    /** Usable on this phone? (It loads the native library once.) */
    val available: Boolean
        get() = !broken && try { com.arthenica.ffmpegkit.FFmpegKitConfig.getFFmpegVersion() != null } catch (e: Throwable) { broken = true; false }
}
