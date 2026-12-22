package com.musicflow.play.data

import kotlin.math.abs

/**
 * Is it the same song? One answer for the whole app: the import of a playlist, the downloads and the computer's sync
 * each compared titles in their own way, so a song already on the phone ("There's Nothing Holdin' Me Back") was
 * downloaded again when a playlist wrote it another way ("There's Nothing Holdin' Me Back - 2017 Remaster").
 */
object SameSong {
    private val PAREN = Regex("""[(\[]([^)\]]*)[)\]]""")
    /** Words that say nothing about which recording it is. */
    private val NOISE = Regex("""\b(feat|ft|featuring|with|prod|official|officiel|lyrics?|paroles|audio|video|clip|visuali[sz]er|remaster(ed)?|hd|hq|4k|mono|stereo|explicit|album version|single version|original mix|soundtrack|from)\b""")
    private val GUESTS = Regex("""\s(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
    private val CHANNEL = Regex("""\s*(- topic|vevo)$""", RegexOption.IGNORE_CASE)

    /** The title alone: no guests, "remastered", "official video"…, no accents, spaces or signs. */
    fun title(t: String): String {
        var s = PAREN.replace(t) { if (NOISE.containsMatchIn(Library.fold(it.groupValues[1]))) " " else it.value }
        s = s.split(" - ").filterIndexed { i, p -> i == 0 || !NOISE.containsMatchIn(Library.fold(p)) }.joinToString(" ")
        s = GUESTS.replace(s, "")
        return Library.compact(s).ifEmpty { Library.compact(t) }
    }

    private fun name(a: String) = Library.compact(CHANNEL.replace(a.trim(), "")).let { if (it.length > 6) it.removePrefix("the") else it }

    fun artists(a: String): Set<String> =
        if (a.isBlank() || a.equals("Unknown artist", true) || a == "<unknown>") emptySet()
        else (Library.splitArtists(a).map { name(it) } + name(a)).filter { it.isNotEmpty() }.toSet()

    /** The same length, 12 s apart at most. A length of 0 is not known: it says nothing. */
    fun sameLength(a: Int, b: Int) = a <= 0 || b <= 0 || abs(a - b) <= 12

    /** Songs ready to be looked for by title, artist and length. [T]: a song of the phone, of the computer… */
    class Index<T>(items: Iterable<T>, title: (T) -> String, artist: (T) -> String, private val seconds: (T) -> Int) {
        private class Line<T>(val item: T, val artists: Set<String>, val words: Set<String>)
        private val byTitle = HashMap<String, MutableList<Line<T>>>()

        init {
            for (x in items) {
                val t = title(x)
                byTitle.getOrPut(SameSong.title(t)) { ArrayList(1) }.add(Line(x, artists(artist(x)), com.musicflow.play.online.Online.versionWords(t)))
            }
        }

        fun find(title: String, artist: String, sec: Int): T? {
            val words = com.musicflow.play.online.Online.versionWords(title)
            val who = artists(artist)
            return byTitle[SameSong.title(title)].orEmpty().filter { l ->
                // A live, a remix, an acoustic version… is another song.
                val s = seconds(l.item)
                l.words == words && sameLength(s, sec) &&
                    // An artist not known on one side: only when both lengths are known and nearly the same.
                    (if (who.isEmpty() || l.artists.isEmpty()) s > 0 && sec > 0 && abs(s - sec) <= 3 else who.any { it in l.artists })
            }.minByOrNull { l -> val s = seconds(l.item); if (s <= 0) 1000 else if (sec <= 0) 0 else abs(s - sec) }?.item
        }
    }

    @Volatile private var last: Pair<Library, Index<Song>>? = null

    /** The library's songs, indexed once per change of the library. */
    fun of(lib: Library): Index<Song> {
        last?.let { (l, i) -> if (l === lib) return i }
        return Index(lib.songs, { it.title }, { it.artist }, { (it.durationMs / 1000).toInt() }).also { last = lib to it }
    }
}
