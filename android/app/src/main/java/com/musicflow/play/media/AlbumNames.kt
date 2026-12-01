package com.musicflow.play.media

/** Album names: the long endings that only describe the release, removed on demand or everywhere (setting). */
object AlbumNames {
    private val WORDS = Regex("""soundtrack|motion picture|original score|music from|songs from|from the|inspired by|bande originale|\bost\b|du film|de la s[ée]rie|deluxe|edition|[ée]dition|remaster|expanded|anniversary|bonus|version|special|collector|super|complete|\bvol\b""", RegexOption.IGNORE_CASE)

    /** "Album (Original Motion Picture Soundtrack)" → "Album", "Album - Deluxe Edition" → "Album". */
    fun short(a: String): String {
        var out = a
        while (true) {
            val n = out.replace(Regex("""\s*[(\[]([^()\[\]]*)[)\]]\s*$""")) { if (WORDS.containsMatchIn(it.groupValues[1])) "" else it.value }
                .replace(Regex("""\s+[-–—:]\s+([^-–—:]*)$""")) { if (WORDS.containsMatchIn(it.groupValues[1])) "" else it.value }
            if (n == out) return out.trim().ifEmpty { a }
            out = n
        }
    }

    /** The album name as the app writes it: shortened when the setting "Short album names" is on. */
    fun written(a: String): String = if (a.isNotBlank() && com.musicflow.play.Td.prefs.shortAlbums.value) short(a) else a
}
