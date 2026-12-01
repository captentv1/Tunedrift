package com.musicflow.play.data

import java.text.Normalizer

data class Artist(val name: String, val songs: List<Song>, val albums: List<Album>) {
    val key: String get() = name.lowercase()
    val cover: Song? get() = songs.firstOrNull()
}

data class Album(val title: String, val artist: String, val songs: List<Song>) {
    val key: String get() = songs.firstOrNull()?.albumKey ?: (artist + "\u0000" + title).lowercase()
    val year: Int get() = songs.maxOfOrNull { it.year } ?: 0
    val durationMs: Long get() = songs.sumOf { it.durationMs }
}

data class FolderNode(val path: String, val name: String, val folders: List<FolderNode>, val songs: List<Song>) {
    val total: Int get() = songs.size + folders.sumOf { it.total }
    fun allSongs(): List<Song> = folders.flatMap { it.allSongs() } + songs
    fun find(p: String): FolderNode? = if (p == path) this else folders.firstNotNullOfOrNull { if (p.startsWith(it.path)) it.find(p) else null }
}

/** Everything the screens show, computed once per change of the songs (in the background). */
class Library(val songs: List<Song>) {
    val byId: Map<Long, Song> = songs.associateBy { it.id }
    val byUri: Map<String, Song> = songs.associateBy { it.uri }
    val norm: Map<Long, String> = songs.associate { it.id to fold("${it.title} ${it.artist} ${it.album} ${it.albumArtist} ${it.genre}") }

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
        songs.groupBy { fold(it.title).replace(Regex("[^\\p{L}\\p{N}]"), "") + "|" + fold(it.mainArtist).replace(Regex("[^\\p{L}\\p{N}]"), "") }
            .values.flatMap { g -> g.groupBy { it.durationMs / 4000 }.values }
            .filter { it.size > 1 }
            .map { g -> g.sortedByDescending { if (it.durationMs > 0) it.size * 1000 / it.durationMs else it.size } }
            .sortedBy { fold(it.first().title) }
    }
    val neverPlayed: List<Song> by lazy { songs.filter { it.playCount == 0 }.shuffled().take(60) }

    fun search(q: String): List<Song> {
        val words = fold(q).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return songs.filter { s -> val n = norm[s.id] ?: ""; words.all { n.contains(it) } }
            .sortedWith(compareBy({ !fold(it.title).startsWith(words.first()) }, { fold(it.title) }))
    }

    fun artist(key: String): Artist? = artists.firstOrNull { it.key == key.lowercase() }
    fun album(key: String): Album? = albums.firstOrNull { it.key == key }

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
        val EMPTY = Library(emptyList())
        private val SPLIT = Regex("""\s*(?:;|/|,|\s&\s|\sfeat\.?\s|\sft\.?\s|\sfeaturing\s|\sx\s|\svs\.?\s)\s*""", RegexOption.IGNORE_CASE)
        private val MARKS = Regex("\\p{Mn}+")

        fun splitArtists(a: String): List<String> = a.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() && !it.equals("<unknown>", true) }

        /** Lower case, without accents: "Beyoncé" is found with "beyonce". */
        fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")
            .replace('œ', 'o').replace('æ', 'a').replace('ß', 's')
    }
}
