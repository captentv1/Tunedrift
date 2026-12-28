package com.musicflow.play.data

import java.text.Normalizer

data class Artist(val name: String, val songs: List<Song>, val albums: List<Album>) {
    val key: String = name.lowercase()
    val cover: Song? get() = songs.firstOrNull()
}

data class Album(val title: String, val artist: String, val songs: List<Song>) {
    // Worked out once (they were worked out again at every look, for every album on screen).
    val key: String = songs.firstOrNull()?.albumKey ?: (artist + "\u0000" + title).lowercase()
    val year: Int = songs.maxOfOrNull { it.year } ?: 0
    val durationMs: Long = songs.sumOf { it.durationMs }
}

data class FolderNode(val path: String, val name: String, val folders: List<FolderNode>, val songs: List<Song>) {
    val total: Int get() = songs.size + folders.sumOf { it.total }
    fun allSongs(): List<Song> = folders.flatMap { it.allSongs() } + songs
    fun find(p: String): FolderNode? = if (p == path) this else folders.firstNotNullOfOrNull { if (p.startsWith(it.path)) it.find(p) else null }
}

/** An automatic mix (Most played, On repeat…): its songs are computed from the library. */
class Mix(val kind: String, val name: String, val sub: String, val songs: (Library) -> List<Song>)

/** Everything the screens show, computed once per change of the songs (in the background). */
class Library(val songs: List<Song>) {
    init { learn(songs) }
    val byId: Map<Long, Song> = songs.associateBy { it.id }
    val byUri: Map<String, Song> = songs.associateBy { it.uri }
    /** Built only when a search is made (it took time at every change of the library, even a favorite). */
    val norm: Map<Long, String> by lazy { songs.associate { it.id to fold("${it.title} ${it.artist} ${it.album} ${it.albumArtist} ${it.genre}") } }

    val albums: List<Album> by lazy {
        songs.groupBy { it.albumKey }.values.map { list ->
            val first = list.first()
            Album(first.album.ifBlank { "Unknown album" }, first.albumArtist.ifBlank { first.mainArtist },
                list.sortedWith(compareBy({ it.trackNo == 0 }, { it.trackNo }, { fold(it.title) })))
        }.sortedBy { fold(it.title) }
    }

    val artists: List<Artist> by lazy {
        val map = LinkedHashMap<String, MutableList<Song>>()
        val names = HashMap<String, MutableMap<String, Int>>()
        for (s in songs) for (a in splitArtists(s.artist).ifEmpty { listOf("Unknown artist") }) {
            val k = a.lowercase()
            map.getOrPut(k) { mutableListOf() }.add(s)
            names.getOrPut(k) { HashMap() }.merge(a, 1, Int::plus)
        }
        val albumByKey = albums.associateBy { it.key }
        map.map { (k, list) ->
            val name = names[k]?.maxByOrNull { it.value }?.key ?: k
            val sorted = list.sortedBy { fold(it.title) }
            Artist(name, sorted, sorted.map { it.albumKey }.distinct().mapNotNull { albumByKey[it] })
        }.sortedBy { fold(it.name) }
    }

    val folders: FolderNode by lazy { buildTree() }

    val favorites: List<Song> get() = songs.filter { it.favorite }
    val recentlyAdded: List<Song> by lazy { songs.sortedByDescending { it.dateAdded }.take(60) }
    val mostPlayed: List<Song> by lazy { songs.filter { it.playCount > 0 }.sortedByDescending { it.playCount }.take(60) }
    val recentlyPlayed: List<Song> by lazy { songs.filter { it.lastPlayedMs > 0 }.sortedByDescending { it.lastPlayedMs }.take(60) }
    /** Smart lists. */
    val topRated: List<Song> by lazy { songs.filter { it.rating >= 4 }.sortedWith(compareByDescending<Song> { it.rating }.thenByDescending { it.playCount }) }
    /** Loved once (played 3 times or more), not heard for 3 months. */
    val forgotten: List<Song> by lazy {
        val old = System.currentTimeMillis() - 90L * 24 * 3600_000
        songs.filter { it.playCount >= 3 && it.lastPlayedMs in 1 until old }.sortedByDescending { it.playCount }
    }
    val addedThisMonth: List<Song> by lazy {
        val from = System.currentTimeMillis() - 30L * 24 * 3600_000
        songs.filter { (if (it.dateAdded < 10_000_000_000L) it.dateAdded * 1000 else it.dateAdded) >= from }.sortedByDescending { it.dateAdded }
    }
    /** The same song more than once (same title and artist, about the same length): the best file first in each group. */
    val duplicates: List<List<Song>> by lazy {
        songs.groupBy { compact(it.title) + "|" + compact(it.mainArtist) }
            // Same length, 4 s apart at most, whatever the format (an M4A and a FLAC of the same song are a duplicate).
            .values.flatMap { g ->
                val out = ArrayList<MutableList<Song>>()
                for (s in g.filter { it.durationMs > 0 }.sortedBy { it.durationMs }) {
                    val last = out.lastOrNull()
                    if (last != null && s.durationMs - last.last().durationMs <= 4000) last += s else out += mutableListOf(s)
                }
                // A copy without a length (0:00) goes with the first good one.
                val broken = g.filter { it.durationMs <= 0 }
                if (broken.isNotEmpty()) { if (out.isEmpty()) out += broken.toMutableList() else out.first() += broken }
                out
            }
            .filter { it.size > 1 }
            // The best first: lossless (FLAC, WAV, ALAC), then the highest bitrate.
            .map { g -> g.sortedWith(compareByDescending<Song> { it.durationMs > 0 }.thenByDescending { it.ext in setOf("flac", "wav", "alac", "aiff") }.thenByDescending { if (it.durationMs > 0) it.size * 1000 / it.durationMs else it.size }) }
            .sortedBy { fold(it.first().title) }
    }
    /** Shuffled once a day, so the list does not move while it is looked at or played. */
    val neverPlayed: List<Song> by lazy { dayShuffle(songs.filter { it.playCount == 0 }, 1).take(60) }
    /** On repeat: played twice or more, and in the last 2 weeks. */
    val onRepeat: List<Song> by lazy {
        val from = System.currentTimeMillis() - 14L * 24 * 3600_000
        songs.filter { it.playCount >= 2 && it.lastPlayedMs >= from }.sortedByDescending { it.playCount }.take(40)
    }
    /** The favorites, shuffled (a new order each day). */
    val favoritesMix: List<Song> by lazy { dayShuffle(favorites, 2).take(60) }

    /** The words of each song, written loosely (see [loose]): built at the first search that needs them. */
    private val looseWords: Map<Long, List<String>> by lazy { songs.associate { s -> s.id to loose(norm[s.id] ?: "").split(' ').filter { it.isNotBlank() }.distinct() } }

    fun search(q: String): List<Song> {
        val words = fold(q).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val exact = songs.filter { s -> val n = norm[s.id] ?: ""; words.all { n.contains(it) } }
            .sortedWith(compareBy({ !fold(it.title).startsWith(words.first()) }, { fold(it.title) }))
        if (exact.size >= 8) return exact
        // Typos and other spellings ("beyonse", "chab khaled", "الشاب خالد"): a near word is enough, after the exact ones.
        val loose = loose(fold(q)).split(' ').filter { it.isNotBlank() }
        if (loose.isEmpty()) return exact
        val seen = exact.mapTo(HashSet()) { it.id }
        val near = songs.filter { s -> s.id !in seen && loose.all { w -> looseWords[s.id].orEmpty().any { t -> t.startsWith(w) || close(t, w) } } }
            .sortedBy { fold(it.title) }
        return exact + near
    }

    private val artistByKey: Map<String, Artist> by lazy { artists.associateBy { it.key } }
    private val albumByKey: Map<String, Album> by lazy { albums.associateBy { it.key } }
    fun artist(key: String): Artist? = artistByKey[key.lowercase()]
    fun album(key: String): Album? = albumByKey[key]

    private fun buildTree(): FolderNode {
        class Node(val path: String, val name: String) {
            val kids = LinkedHashMap<String, Node>()
            val songs = mutableListOf<Song>()
            fun freeze(): FolderNode = FolderNode(path, name, kids.values.map { it.freeze() }.sortedBy { fold(it.name) }, songs.sortedBy { fold(it.title) })
        }
        val root = Node("", "Folders")
        for (s in songs) {
            var n = root
            val parts = s.folder.trim('/').split('/').filter { it.isNotEmpty() }
            var p = ""
            for (part in parts) {
                p += "$part/"
                n = n.kids.getOrPut(part) { Node(p, part) }
            }
            n.songs.add(s)
        }
        // Skip the levels that hold a single folder and nothing else (storage/emulated/0/…).
        var top = root
        while (top.songs.isEmpty() && top.kids.size == 1) top = top.kids.values.first()
        return top.freeze()
    }

    companion object {
        // Before EMPTY: building EMPTY already uses it.
        private val mains = java.util.concurrent.ConcurrentHashMap<String, String>()
        val EMPTY = Library(emptyList())

        /** The sorts of the song lists (Library → Songs, smart playlists, playlist order). */
        val SORTS = listOf(
            "title" to "Title", "artist" to "Artist", "album" to "Album", "added" to "Date added", "year" to "Year", "genre" to "Genre",
            "length" to "Length", "plays" to "Most played", "played" to "Recently played", "rating" to "Rating",
        )

        fun sorted(list: List<Song>, by: String): List<Song> = when (by) {
            "artist" -> list.sortedWith(compareBy({ it.artist.isBlank() }, { fold(it.artist) }, { fold(it.album) }, { it.trackNo }, { fold(it.title) }))
            "album" -> list.sortedWith(compareBy({ it.album.isBlank() }, { fold(it.album) }, { it.trackNo }, { fold(it.title) }))
            "added" -> list.sortedByDescending { it.dateAdded }
            "year" -> list.sortedWith(compareByDescending<Song> { it.year }.thenBy { fold(it.album) }.thenBy { it.trackNo })
            "genre" -> list.sortedWith(compareBy({ it.genre.isBlank() }, { fold(it.genre) }, { fold(it.artist) }, { fold(it.title) }))
            "length" -> list.sortedByDescending { it.durationMs }
            "plays" -> list.sortedWith(compareByDescending<Song> { it.playCount }.thenByDescending { it.lastPlayedMs }.thenBy { fold(it.title) })
            "played" -> list.sortedWith(compareByDescending<Song> { it.lastPlayedMs }.thenBy { fold(it.title) })
            "rating" -> list.sortedWith(compareByDescending<Song> { it.rating }.thenByDescending { it.playCount }.thenBy { fold(it.title) })
            else -> list.sortedBy { fold(it.title) }
        }

        /** A shuffle that stays the same all day (and changes the next day). */
        fun dayShuffle(list: List<Song>, salt: Int): List<Song> {
            val day = System.currentTimeMillis() / 86_400_000L
            return list.sortedBy { it.id }.shuffled(java.util.Random(day * 31 + salt))
        }

        /** The automatic mixes, as in Tunedrift 1.x (and a few more). */
        val MIXES = listOf(
            Mix("top", "Most played", "Your most played songs") { it.mostPlayed },
            Mix("repeat", "On repeat", "Most played in the last 2 weeks") { it.onRepeat },
            Mix("recent", "Recently added", "The last songs added") { it.recentlyAdded },
            Mix("month", "Added this month", "New in the last 30 days") { it.addedThisMonth },
            Mix("forgotten", "Forgotten gems", "Loved once, not heard for 3 months") { it.forgotten },
            Mix("never", "Never played", "Songs you have but never heard") { it.neverPlayed },
            Mix("rated", "Best rated", "4 and 5 stars") { it.topRated },
            Mix("favmix", "Favorites mix", "Your favorites, shuffled") { it.favoritesMix },
            Mix("played", "Played lately", "The last songs heard") { it.recentlyPlayed },
        )
        /** Song of the day: a song of the library, a new one each day (loved or played ones first). */
        fun songOfTheDay(lib: Library): Song? {
            if (lib.songs.isEmpty()) return null
            val c = java.util.Calendar.getInstance()
            val pool = lib.songs.filter { it.rating >= 3 || it.favorite || it.playCount > 0 }.ifEmpty { lib.songs }
            return pool[((c.get(java.util.Calendar.YEAR) * 400 + c.get(java.util.Calendar.DAY_OF_YEAR)) * 7919 % pool.size + pool.size) % pool.size]
        }

        fun mix(kind: String): Mix? = MIXES.firstOrNull { it.kind == kind }
        private val MARKS = Regex("\\p{Mn}+")

        /**
         * Names that hold a separator but are one artist (AC/DC, Earth, Wind & Fire…): never cut. A "/" without
         * spaces around it is also kept when one side is very short (AC/DC, K/DA): only "A / B" or "Long/Long" is two artists.
         */
        private val WHOLE = listOf("AC/DC", "K/DA", "Earth, Wind & Fire", "Simon & Garfunkel", "Hall & Oates",
            "Crosby, Stills, Nash & Young", "Crosby, Stills & Nash", "Emerson, Lake & Palmer", "Tyler, The Creator",
            "Peter, Paul and Mary", "Blood, Sweat & Tears", "Sly & the Family Stone", "Kool & the Gang", "Iron & Wine", "Mumford & Sons",
            "Marina & the Diamonds", "Echo & the Bunnymen", "Bob Marley & The Wailers", "Tom Petty & the Heartbreakers", "Brooks & Dunn",
            "Sam & Dave", "Ike & Tina Turner", "Chase & Status", "Above & Beyond", "Years & Years", "Hootie & the Blowfish",
            "DJ Jazzy Jeff & The Fresh Prince", "Bigflo & Oli", "Lil Nas X")
            .map { Regex(Regex.escape(it), RegexOption.IGNORE_CASE) }
        private val MARK = Regex("\u0001(\\d+)\u0001")
        private val SLASH = Regex("""(?<=\S)/(?=\S)""")

        /** Separators that always mean "with": feat., ft., featuring, x, vs, ";". */
        private val STRONG = Regex("""\s*(?:;|\sfeat\.?\s|\sft\.?\s|\sfeaturing\s|\sx\s|\svs\.?\s)\s*""", RegexOption.IGNORE_CASE)
        /** Separators that are sometimes part of a band's name: ",", "&", "/". */
        private val WEAK = Regex("""\s*(?:/|,|\s&\s)\s*""")

        /** Artists the library shows alone (no separator), and names with a separator the library uses as one name. */
        @Volatile private var alone: Set<String> = emptySet()
        @Volatile private var wholes: Set<String> = emptySet()
        private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")
        private fun key(n: String) = fold(n).replace(NON_WORD, " ").trim()

        /**
         * A title or a name as simple words, to compare songs: no accents, no "(feat. …)" or "(Official video)", no
         * punctuation. One function for the whole app (covers, Deezer, lyrics, the online songs used their own copy).
         */
        fun words(s: String): String = fold(com.musicflow.play.media.LyricsStore.cleanTitle(s)).replace(NON_WORD, " ").trim()

        /** Letters and digits only, without accents: "AC/DC" and "acdc" are the same. */
        fun compact(s: String): String = fold(s).replace(NON_WORD, "")

        /** The first artist of a song ("A feat. B" → "A"), worked out once per name (it was read again and again). */
        fun mainArtistOf(a: String): String = mains[a] ?: (splitArtists(a).firstOrNull() ?: a).also { if (mains.size < 50_000) mains[a] = it }

        /**
         * Learned from the library itself, so any band works without a list: a name with "&", "," or "/" is one
         * artist when it is an album's artist, or when it is on several songs and none of its parts is ever an
         * artist alone (Earth, Wind & Fire; Simon & Garfunkel). "Drake & Rihanna" is cut: both are artists alone.
         */
        fun learn(songs: List<Song>) {
            val al = HashSet<String>()
            val seen = HashMap<String, Int>()
            val albumNames = HashSet<String>()
            for (s in songs) {
                for (chunk in s.artist.split(STRONG)) {
                    val c = chunk.trim(); if (c.isEmpty()) continue
                    if (WEAK.containsMatchIn(c)) seen.merge(key(c), 1, Int::plus) else al += key(c)
                }
                val aa = s.albumArtist.trim()
                if (aa.isNotEmpty()) { if (WEAK.containsMatchIn(aa)) albumNames += key(aa) else al += key(aa) }
            }
            val wh = HashSet(albumNames).apply { for ((k, n) in seen) if (n >= 2) add(k) }
            // A repeated name stays whole only if none of its parts is an artist alone.
            val keep = HashSet<String>()
            for (s in songs) for (chunk in s.artist.split(STRONG)) {
                val c = chunk.trim(); val k = key(c)
                if (k !in wh || k in keep) continue
                if (k in albumNames || c.split(WEAK).none { key(it) in al }) keep += k
            }
            alone = al; wholes = keep
            mains.clear()
        }

        fun splitArtists(a: String): List<String> {
            if (a.none { it == '/' || it == ',' || it == ';' || it == '&' } && !a.contains(' ')) return listOfNotNull(a.trim().takeIf { it.isNotEmpty() && !it.equals("<unknown>", true) })
            val out = ArrayList<String>()
            for (chunk in a.split(STRONG)) {
                val c = chunk.trim()
                if (c.isEmpty()) continue
                // One name: a known band, a name the library uses whole, or "AC/DC"-like (a "/" next to a short word).
                if (!WEAK.containsMatchIn(c) || WHOLE.any { it.matches(c) } || key(c) in wholes) { out += c; continue }
                var t = c
                val kept = ArrayList<String>()
                for (w in WHOLE) {
                    val m = w.find(t) ?: continue
                    kept += m.value; t = t.replaceRange(m.range, "\u0001${kept.size - 1}\u0001")
                }
                t = SLASH.replace(t) { m ->
                    val left = t.substring(0, m.range.first).takeLastWhile { !it.isWhitespace() && it != ',' && it != ';' }
                    val right = t.substring(m.range.last + 1).takeWhile { !it.isWhitespace() && it != ',' && it != ';' && it != '/' }
                    if (left.length <= 3 || right.length <= 3) "\u0002" else "/"
                }
                for (part in t.split(WEAK)) out += MARK.replace(part) { kept[it.groupValues[1].toInt()] }.replace('\u0002', '/').trim()
            }
            return out.filter { it.isNotEmpty() && !it.equals("<unknown>", true) }
        }

        private val ARABIC = mapOf(
            'ا' to "a", 'أ' to "a", 'إ' to "i", 'آ' to "a", 'ب' to "b", 'ت' to "t", 'ث' to "t", 'ج' to "j", 'ح' to "h", 'خ' to "h",
            'د' to "d", 'ذ' to "d", 'ر' to "r", 'ز' to "z", 'س' to "s", 'ش' to "ch", 'ص' to "s", 'ض' to "d", 'ط' to "t", 'ظ' to "z",
            'ع' to "a", 'غ' to "g", 'ف' to "f", 'ق' to "k", 'ك' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h", 'ة' to "a",
            'و' to "ou", 'ي' to "i", 'ى' to "a", 'ئ' to "i", 'ؤ' to "ou", 'ء' to "", 'ڨ' to "g", 'پ' to "p", 'چ' to "ch", 'ڤ' to "v",
        )

        private val ARTICLE = Regex("""\b(?:al|el|l)[- ](?=\p{L})""")
        private val ARTICLE_JOINED = Regex("""\b(?:al|el)(?=ch|s|t|d|r|z|n|l)""")
        private val DOUBLE = Regex("""(\p{L})\1+""")
        private val NOT_WORD_SPACE = Regex("""[^\p{L}\p{N} ]""")

        /**
         * A loose spelling, to find a word written another way: Arabic letters written in Latin, then the sounds
         * that are spelled in many ways made the same (ou/u/w, ch/sh, kh/h, c/k/q, y/i, ee/i, double letters).
         * "الشاب خالد", "cheb khaled" and "chab khalid" come out (almost) the same.
         */
        fun loose(s: String): String {
            val b = StringBuilder(s.length + 8)
            for (c in s) b.append(ARABIC[c] ?: c.toString())
            var t = b.toString()
            // "al-"/"el-" before a word (Arabic article): left out.
            t = t.replace(ARTICLE, "").replace(ARTICLE_JOINED, "")
            t = t.replace("sh", "ch").replace("kh", "h").replace("ou", "u").replace('w', 'u').replace("ph", "f").replace("ee", "i")
                .replace("ck", "k").replace('q', 'k').replace('c', 'k').replace("kh", "h").replace('y', 'i').replace('e', 'a').replace('o', 'u')
            return t.replace(DOUBLE, "$1").replace(NOT_WORD_SPACE, " ")
        }

        /** Near enough: one letter off (two for long words). */
        fun close(a: String, b: String): Boolean {
            val limit = when { b.length <= 3 -> 0; b.length <= 6 -> 1; else -> 2 }
            if (limit == 0 || kotlin.math.abs(a.length - b.length) > limit) return false
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1); cur[0] = i
                var best = cur[0]
                for (j in 1..b.length) {
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                    if (cur[j] < best) best = cur[j]
                }
                if (best > limit) return false
                prev = cur
            }
            return prev[b.length] <= limit
        }

        /**
         * Artist and title of a file without tags, from its name: "Artist - Title", or "Title - Artist" when the
         * downloads are named that way (Settings → Downloads → File names), else "Back In Black - ACDC" showed
         * "ACDC" as the title and "Back In Black" as the artist.
         */
        fun fromFileName(base: String, titleFirst: Boolean): Pair<String, String> {
            val a = base.substringBefore(" - ").trim(); val b = base.substringAfter(" - ").trim()
            return if (titleFirst) b to a else a to b
        }

        /** Folded names already computed: the sorts ask for the same names thousands of times. */
        private val folded = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** Lower case, without accents: "Beyoncé" is found with "beyonce". */
        fun fold(s: String): String {
            folded[s]?.let { return it }
            val r = MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")
                .replace('œ', 'o').replace('æ', 'a').replace('ß', 's')
            if (folded.size > 60_000) folded.clear()
            folded[s] = r
            return r
        }
    }
}
