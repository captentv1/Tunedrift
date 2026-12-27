package com.musicflow.play.data

import kotlin.math.abs

/** Songs of the library close to other ones (Autoplay): same artists, same genre, same years, the ones liked first. */
object Similar {
    /** [n] songs close to [seeds], without the ones of [avoid] nor the ones heard in the last two hours. */
    fun songs(lib: Library, seeds: List<String>, avoid: Set<String>, n: Int): List<Song> {
        val from = seeds.mapNotNull { lib.byUri[it] }
        if (from.isEmpty()) return emptyList()
        fun artists(s: Song) = Library.splitArtists(s.artist).map { Library.fold(it) }.filter { it.isNotBlank() }
        val artists = from.flatMap { artists(it) }.groupingBy { it }.eachCount()
        val genres = from.map { Library.fold(it.genre) }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
        val year = from.map { it.year }.filter { it > 0 }.average()
        // The same song saved twice (another file, another album) is not played again either.
        fun name(s: Song) = Library.compact(s.title) + "|" + Library.compact(s.mainArtist)
        val names = avoid.mapNotNull { lib.byUri[it]?.let(::name) }.toHashSet()
        val recent = System.currentTimeMillis() - 2 * 3600_000L
        val free = lib.songs.filter { it.uri !in avoid && it.lastPlayedMs < recent && it.durationMs in 30_000L..10 * 60_000L }
        val rnd = java.util.Random()
        val scored = free.mapNotNull { s ->
            var w = 0.0
            for (a in artists(s)) w += 3.0 * (artists[a] ?: 0)
            if (s.genre.isNotBlank()) w += 2.0 * (genres[Library.fold(s.genre)] ?: 0)
            if (!year.isNaN() && s.year > 0 && abs(s.year - year) <= 4) w += 1
            if (w <= 0) null
            else s to w + minOf(2.0, s.playCount / 5.0) + s.rating / 2.0 + (if (s.favorite) 1 else 0) + rnd.nextDouble() * 2.5
        }.sortedByDescending { it.second }
        val out = ArrayList<Song>()
        val perArtist = HashMap<String, Int>()
        for ((s, _) in scored) {
            if (out.size >= n) break
            val a = Library.fold(s.mainArtist)
            // Four songs of the same artist at most.
            if ((perArtist[a] ?: 0) >= 4 || !names.add(name(s))) continue
            perArtist.merge(a, 1, Int::plus)
            out.add(s)
        }
        // Too few songs look alike (no genre written in the files…): completed with others.
        if (out.size < 5) for (s in free.shuffled()) { if (out.size >= n) break; if (names.add(name(s))) out.add(s) }
        return out
    }
}
