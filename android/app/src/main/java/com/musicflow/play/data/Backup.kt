package com.musicflow.play.data

import androidx.room.withTransaction
import com.musicflow.play.Td
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backup in one JSON file: playlists, favorites, ratings, play counts and settings.
 * Songs are kept with their title and artist too, so a backup also works on a new phone (where the ids change).
 */
object Backup {

    suspend fun export(): String {
        val lib = Td.repo.library.value
        fun song(uri: String) = JSONObject().put("uri", uri).apply {
            lib.byUri[uri]?.let { put("title", it.title); put("artist", it.artist) }
        }
        val o = JSONObject().put("app", "Tunedrift").put("format", 2).put("savedAt", System.currentTimeMillis())
        o.put("playlists", JSONArray().apply {
            for (p in Td.repo.playlists.value) put(JSONObject().put("name", p.name).put("source", p.row.source)
                .put("createdAt", p.row.createdAt)
                .put("songs", JSONArray().apply { Td.db.playlists().items(p.id).forEach { put(song(it.uri)) } }))
        })
        o.put("meta", JSONArray().apply {
            for (m in Td.db.tracks().allMeta()) put(song(m.uri).put("favorite", m.favorite).put("favoritedAt", m.favoritedAt)
                .put("rating", m.rating).put("playCount", m.playCount).put("lastPlayedMs", m.lastPlayedMs).put("skipCount", m.skipCount))
        })
        o.put("settings", JSONObject().apply {
            for ((k, v) in Td.prefs.sp.all) {
                if (k.startsWith("last")) continue
                val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; is Set<*> -> "set"; else -> continue }
                put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) JSONArray(v.map { it.toString() }) else v))
            }
        })
        return o.toString(1)
    }

    /** Returns a short sentence of what came back. */
    suspend fun import(text: String): String {
        val o = JSONObject(text)
        val lib = Td.repo.library.value
        val byKey = lib.songs.associateBy { Library.fold(it.title) + "|" + Library.fold(it.artist) }
        fun find(j: JSONObject): String? {
            val uri = j.optString("uri")
            if (lib.byUri.containsKey(uri)) return uri
            // A song of an imported playlist, not downloaded: kept as it is (it plays from the internet).
            if (com.musicflow.play.online.Remote.isRemote(uri)) return uri
            val k = Library.fold(j.optString("title")) + "|" + Library.fold(j.optString("artist"))
            return byKey[k]?.uri
        }
        var lists = 0; var metas = 0
        Td.db.withTransaction {
            val pl = o.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until pl.length()) {
                val p = pl.getJSONObject(i)
                val songs = p.optJSONArray("songs") ?: JSONArray()
                val uris = (0 until songs.length()).mapNotNull { find(songs.getJSONObject(it)) }.distinct()
                val source = p.optString("source")
                val existing = Td.db.playlists().all().firstOrNull {
                    (source.isNotEmpty() && it.source == source) || it.name == p.optString("name")
                }
                val id = existing?.id ?: Td.db.playlists().insert(PlaylistRow(name = p.optString("name", "Playlist"), source = source,
                    createdAt = p.optLong("createdAt", System.currentTimeMillis())))
                val now = if (existing != null) Td.db.playlists().items(id).map { it.uri } else emptyList()
                Td.db.playlists().setItems(id, (now + uris).distinct())
                lists++
            }
            val ms = o.optJSONArray("meta") ?: JSONArray()
            for (i in 0 until ms.length()) {
                val j = ms.getJSONObject(i)
                val uri = find(j) ?: continue
                val old = Td.db.tracks().meta(uri) ?: TrackMeta(uri)
                Td.db.tracks().putMeta(old.copy(
                    favorite = old.favorite || j.optBoolean("favorite"),
                    favoritedAt = maxOf(old.favoritedAt, j.optLong("favoritedAt")),
                    rating = if (old.rating > 0) old.rating else j.optInt("rating"),
                    playCount = maxOf(old.playCount, j.optInt("playCount")),
                    lastPlayedMs = maxOf(old.lastPlayedMs, j.optLong("lastPlayedMs")),
                    skipCount = maxOf(old.skipCount, j.optInt("skipCount")),
                ))
                metas++
            }
        }
        o.optJSONObject("settings")?.let { s ->
            val e = Td.prefs.sp.edit()
            for (k in s.keys()) {
                val j = s.optJSONObject(k) ?: continue
                when (j.optString("t")) {
                    "b" -> e.putBoolean(k, j.optBoolean("v"))
                    "i" -> e.putInt(k, j.optInt("v"))
                    "l" -> e.putLong(k, j.optLong("v"))
                    "f" -> e.putFloat(k, j.optDouble("v").toFloat())
                    "s" -> e.putString(k, j.optString("v"))
                    "set" -> j.optJSONArray("v")?.let { a -> e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
                }
            }
            e.commit()
            Td.prefs.reload()
            Td.applySound()
        }
        return "Restored $lists playlists and $metas songs' stats"
    }
}
