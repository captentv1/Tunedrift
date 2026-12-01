package com.musicflow.play.data

import org.json.JSONArray
import org.json.JSONObject

/** One rule of a smart playlist: "Genre contains rock", "Stars more than 3", "Last played in the last 30 days". */
data class Rule(val field: String, val op: String, val value: String)

/** The rules of a smart playlist: kept in the playlist's source as "smart:{json}", so no database change is needed. */
data class SmartRules(
    val match: String = "all",
    val rules: List<Rule> = listOf(Rule("rating", "gt", "3")),
    val sort: String = "plays",
    val limit: Int = 0,
) {
    fun encode(): String = PREFIX + JSONObject()
        .put("match", match).put("sort", sort).put("limit", limit)
        .put("rules", JSONArray().apply { rules.forEach { put(JSONObject().put("f", it.field).put("op", it.op).put("v", it.value)) } })
        .toString()

    companion object {
        const val PREFIX = "smart:"

        fun decode(source: String): SmartRules? {
            if (!source.startsWith(PREFIX)) return null
            return try {
                val o = JSONObject(source.removePrefix(PREFIX))
                val arr = o.optJSONArray("rules") ?: JSONArray()
                SmartRules(
                    match = if (o.optString("match") == "any") "any" else "all",
                    rules = (0 until arr.length()).mapNotNull { i ->
                        val r = arr.optJSONObject(i) ?: return@mapNotNull null
                        val f = r.optString("f")
                        if (Smart.FIELDS.none { it.id == f }) null else Rule(f, r.optString("op"), r.optString("v"))
                    },
                    sort = o.optString("sort", "title").ifBlank { "title" },
                    limit = o.optInt("limit", 0).coerceIn(0, 100_000),
                )
            } catch (e: Exception) { SmartRules(rules = emptyList(), sort = "title") }
        }
    }
}

/** Smart playlists: songs chosen by rules, updated by themselves (as in Tunedrift 1.x). */
object Smart {
    enum class Kind { TEXT, NUM, DATE, BOOL }
    data class Field(val id: String, val name: String, val kind: Kind)

    val FIELDS = listOf(
        Field("title", "Title", Kind.TEXT), Field("artist", "Artist", Kind.TEXT), Field("album", "Album", Kind.TEXT),
        Field("genre", "Genre", Kind.TEXT), Field("folder", "Folder", Kind.TEXT), Field("format", "Format", Kind.TEXT),
        Field("year", "Year", Kind.NUM), Field("length", "Length (min)", Kind.NUM), Field("rating", "Stars", Kind.NUM),
        Field("plays", "Plays", Kind.NUM), Field("played", "Last played", Kind.DATE), Field("added", "Added", Kind.DATE),
        Field("favorite", "Favorite", Kind.BOOL),
    )

    val OPS: Map<Kind, List<Pair<String, String>>> = mapOf(
        Kind.TEXT to listOf("has" to "contains", "lacks" to "does not contain", "is" to "is", "not" to "is not"),
        Kind.NUM to listOf("gt" to "more than", "lt" to "less than", "is" to "is"),
        Kind.DATE to listOf("within" to "in the last (days)", "before" to "not in the last (days)"),
        Kind.BOOL to listOf("is" to "is"),
    )

    /** Sorts offered for a smart playlist ("random" changes once a day). */
    val SORTS = Library.SORTS + ("random" to "Random")

    fun field(id: String): Field = FIELDS.firstOrNull { it.id == id } ?: FIELDS.first()

    /** A new rule on that field, with its first operator and an empty value. */
    fun fresh(fieldId: String): Rule {
        val k = field(fieldId).kind
        return Rule(fieldId, OPS.getValue(k).first().first, if (k == Kind.BOOL) "yes" else "")
    }

    private fun num(v: String): Double = v.trim().replace(',', '.').toDoubleOrNull() ?: 0.0

    /** Milliseconds, whatever MediaStore gave (it stores seconds). */
    private fun ms(t: Long): Long = if (t in 1 until 10_000_000_000L) t * 1000 else t

    fun ok(s: Song, r: Rule, now: Long = System.currentTimeMillis()): Boolean {
        val f = field(r.field)
        return when (f.kind) {
            Kind.TEXT -> {
                val a = Library.fold(when (r.field) {
                    "title" -> s.title
                    "artist" -> s.artist + " " + s.albumArtist
                    "album" -> s.album
                    "genre" -> s.genre
                    "folder" -> s.path.ifBlank { s.folder }
                    else -> s.ext.ifBlank { s.mime.substringAfter('/') }
                }).trim()
                val b = Library.fold(r.value).trim()
                when (r.op) { "lacks" -> !a.contains(b); "is" -> a == b; "not" -> a != b; else -> a.contains(b) }
            }
            Kind.NUM -> {
                val a = when (r.field) {
                    "year" -> s.year.toDouble()
                    "length" -> s.durationMs / 60_000.0
                    "rating" -> s.rating.toDouble()
                    else -> s.playCount.toDouble()
                }
                val b = num(r.value)
                when (r.op) { "lt" -> a < b; "is" -> Math.round(a) == Math.round(b); else -> a > b }
            }
            Kind.DATE -> {
                val t = if (r.field == "played") s.lastPlayedMs else ms(s.dateAdded)
                val since = now - (num(r.value) * 86_400_000L).toLong()
                // "Not in the last N days" also takes the songs never played.
                if (r.op == "before") t < since else t >= since && t > 0
            }
            Kind.BOOL -> s.favorite == (r.value != "no")
        }
    }

    fun songs(lib: Library, rules: SmartRules): List<Song> {
        val now = System.currentTimeMillis()
        val rs = rules.rules
        val hit = lib.songs.filter { s -> rs.isEmpty() || if (rules.match == "any") rs.any { ok(s, it, now) } else rs.all { ok(s, it, now) } }
        val sorted = if (rules.sort == "random") Library.dayShuffle(hit, 17) else Library.sorted(hit, rules.sort)
        return if (rules.limit > 0) sorted.take(rules.limit) else sorted
    }

    /** "Stars more than 3 · Genre contains rock", to show under the name. */
    fun describe(rules: SmartRules): String {
        if (rules.rules.isEmpty()) return "Every song"
        val parts = rules.rules.map { r ->
            val f = field(r.field)
            val op = OPS.getValue(f.kind).firstOrNull { it.first == r.op }?.second ?: ""
            when (f.kind) {
                Kind.BOOL -> "${f.name}: ${if (r.value == "no") "no" else "yes"}"
                Kind.DATE -> "${f.name} ${op.substringBefore(" (")} ${r.value.ifBlank { "0" }} days"
                else -> "${f.name} $op ${r.value.ifBlank { "…" }}"
            }
        }
        return parts.joinToString(if (rules.match == "any") " or " else " · ")
    }
}
