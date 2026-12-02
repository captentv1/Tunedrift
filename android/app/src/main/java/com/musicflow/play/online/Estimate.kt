package com.musicflow.play.online

import com.musicflow.play.data.Song

/**
 * What a conversion will give, before it starts: the size after, about how long it takes on the phone, and whether
 * sound is lost (per kind of source file: FLAC to MP3 is not the same as MP3 to FLAC).
 */
object Estimate {
    /** From "no loss" to "audible loss". NO_GAIN: nothing lost but nothing gained either, only a bigger file. */
    enum class Loss(val label: String) {
        NONE("No loss"),
        NO_GAIN("No gain"),
        INAUDIBLE("Tiny loss"),
        SMALL("Small loss"),
        AUDIBLE("Audible loss"),
    }

    /** The kind of a song file: its codec name, lossless or not, and its real bitrate. */
    data class Source(val name: String, val lossless: Boolean, val kbps: Int)

    data class Group(
        val from: String,
        val count: Int,
        val bytesNow: Long,
        val bytesAfter: Long,
        val loss: Loss,
        /** One sentence: what you hear after the conversion. */
        val why: String,
    )

    data class Result(
        val groups: List<Group>,
        val bytesNow: Long,
        val bytesAfter: Long,
        /** About how long, in seconds (a range: phones are not all as fast). */
        val secondsMin: Long,
        val secondsMax: Long,
    ) {
        /** The worst loss of all the groups. */
        val worst: Loss get() = groups.maxOfOrNull { it.loss } ?: Loss.NONE
    }

    fun source(s: Song): Source {
        val ext = s.path.substringAfterLast('.', "").lowercase()
        val kbps = if (s.durationMs > 0) (s.size * 8 / s.durationMs).toInt() else 0
        return when (ext) {
            "flac" -> Source("FLAC", true, kbps)
            "wav" -> Source("WAV", true, kbps)
            "aiff", "aif" -> Source("AIFF", true, kbps)
            "m4a", "mp4", "aac" -> if (kbps > 500) Source("ALAC", true, kbps) else Source("AAC", false, kbps)
            "mp3" -> Source("MP3", false, kbps)
            "opus", "webm" -> Source("Opus", false, kbps)
            "ogg", "oga" -> Source("Ogg", false, kbps)
            else -> Source(ext.uppercase().ifEmpty { "Other" }, kbps > 600, kbps)
        }
    }

    /** The source and target rounded to the bitrates people know (a 318 kbps MP3 is an MP3 320). */
    private fun nice(kbps: Int): Int = listOf(96, 128, 160, 192, 256, 320).minByOrNull { kotlin.math.abs(it - kbps) } ?: kbps

    /** Opus and AAC sound like an MP3 about 1.4 times their bitrate. */
    private fun mp3Like(name: String, kbps: Int): Int = if (name == "Opus" || name == "AAC" || name == "Ogg") (kbps * 1.4).toInt() else kbps

    /** Bitrate the target will really have. */
    private fun targetKbps(src: Source, f: Formats.Format, sampleRate: Int): Int = when (f.id) {
        "opus" -> if (src.name == "Opus") src.kbps else 160
        "wav" -> if (sampleRate == 44100 || src.lossless) 1411 else 1536
        "flac" -> when {
            src.name == "FLAC" -> src.kbps
            src.lossless -> (src.kbps * 0.62).toInt().coerceAtLeast(400)
            else -> if (sampleRate == 44100) 850 else 920
        }
        "alac" -> when {
            src.name == "ALAC" -> src.kbps
            src.lossless -> (src.kbps * 0.65).toInt().coerceAtLeast(420)
            else -> if (sampleRate == 44100) 880 else 950
        }
        else -> f.kbps
    }

    /** The codec of a compressed target format. */
    private fun codec(f: Formats.Format): String = when {
        f.id.startsWith("mp3") -> "MP3"
        f.id == "opus" -> "Opus"
        else -> "AAC"
    }

    /** Whether sound is lost going from [src] to [f], and what it means. */
    fun verdict(src: Source, f: Formats.Format): Pair<Loss, String> {
        val tk = if (f.id == "opus") 160 else f.kbps
        return when {
            src.lossless && f.lossless -> Loss.NONE to "Exactly the same sound, in another format."
            src.lossless -> when {
                mp3Like(codec(f), tk) >= 256 || f.id == "opus" -> Loss.INAUDIBLE to "A tiny loss that almost nobody hears, in a much smaller file."
                tk >= 192 -> Loss.SMALL to "Small loss: heard only on very good headphones."
                else -> Loss.AUDIBLE to "Audible loss on good headphones (cymbals, reverb), fine on a phone speaker."
            }
            f.lossless -> Loss.NO_GAIN to "Nothing lost, but nothing gained: a ${src.name} can't become better than it is, the file is only much bigger."
            f.id == "opus" && src.name == "Opus" -> Loss.NONE to "Kept as it is: only the file type changes."
            else -> {
                val srcLike = mp3Like(src.name, nice(src.kbps))
                val tgtLike = mp3Like(codec(f), tk)
                when {
                    tgtLike >= srcLike -> Loss.INAUDIBLE to "No gain and a very slight loss: a compressed file compressed again can't sound better than the ${src.name} ${nice(src.kbps)} it comes from."
                    tgtLike >= 192 -> Loss.SMALL to "Small loss: a compressed file compressed again to a lower quality; heard only on good headphones."
                    else -> Loss.AUDIBLE to "Audible loss: a compressed file compressed again to a low quality."
                }
            }
        }
    }

    /** About how many times faster than the music plays FFmpeg converts on a phone (decoding included). */
    private fun speed(f: Formats.Format, src: Source): Double = when (f.id) {
        "opus" -> if (src.name == "Opus") 300.0 else 25.0
        "aac-256" -> 30.0
        "flac", "alac" -> 60.0
        "wav" -> 90.0
        else -> 20.0 // MP3 (LAME)
    }

    fun of(songs: List<Song>, f: Formats.Format, sampleRate: Int = 0): Result {
        val groups = songs.groupBy { val s = source(it); s.name to s.lossless }.map { (_, list) ->
            // Each song's own bitrate (two MP3s at 128 and 320 do not give the same result).
            var after = 0L
            for (s in list) after += targetKbps(source(s), f, sampleRate).toLong() * s.durationMs / 8 + 40_000
            // The group's average bitrate, for its name and its verdict.
            val src = source(list.first()).copy(kbps = (list.sumOf { it.size * 8 } / list.sumOf { it.durationMs }.coerceAtLeast(1)).toInt())
            val (loss, why) = verdict(src, f)
            Group(src.name + (if (!src.lossless) " " + nice(src.kbps) else ""), list.size, list.sumOf { it.size }, after, loss, why)
        }.sortedByDescending { it.count }
        var sec = 0.0
        for (s in songs) sec += s.durationMs / 1000.0 / speed(f, source(s)) + 0.8 // + copying and the tags
        return Result(groups, songs.sumOf { it.size }, groups.sumOf { it.bytesAfter }, (sec * 0.6).toLong(), (sec * 1.8).toLong() + 1)
    }

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1f GB".format(java.util.Locale.US, bytes / 1e9)
        bytes >= 10_000_000 -> "%.0f MB".format(java.util.Locale.US, bytes / 1e6)
        else -> "%.1f MB".format(java.util.Locale.US, bytes / 1e6)
    }

    fun time(sec: Long): String = when {
        sec < 60 -> "under a minute"
        sec < 3600 -> "${sec / 60} min"
        else -> "${sec / 3600} h %02d".format(java.util.Locale.US, (sec % 3600) / 60)
    }

    fun timeRange(min: Long, max: Long): String {
        if (max < 60) return "under a minute"
        val a = min.coerceAtLeast(60)
        return when {
            a / 60 == max / 60 -> "about ${time(max)}"
            max < 3600 -> "${a / 60}–${max / 60} min"
            else -> "${time(a)} to ${time(max)}"
        }
    }
}
