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

    // ---- Automatic backup ----
    // The same file, written by itself in the app's folder (at most every 6 hours, when the app is left). Android
    // copies that folder and the settings to the person's Google account (Google Drive backup, see
    // res/xml/backup_rules.xml), and puts them back when Tunedrift is installed again or on a new phone: the first
    // start then restores the playlists, favorites and play counts from it, matched by title and artist.

    private fun autoFile(ctx: android.content.Context) = java.io.File(java.io.File(ctx.filesDir, "backup").apply { mkdirs() }, "auto-backup.json")
    /** Kept on this phone only (not in the Google backup): the restore is tried once per install. */
    private fun device(ctx: android.content.Context) = ctx.getSharedPreferences("td_device", android.content.Context.MODE_PRIVATE)

    /** When the automatic backup was last written (0: never). */
    fun autoSavedAt(ctx: android.content.Context): Long = autoFile(ctx).let { if (it.exists()) it.lastModified() else 0L }

    /** Writes the automatic backup if the last one is older than [minAgeMs]. */
    suspend fun autoSave(ctx: android.content.Context, minAgeMs: Long = 6 * 3600_000L) {
        val f = autoFile(ctx)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < minAgeMs) return
        if (!Td.repo.loaded.value || Td.repo.library.value.songs.isEmpty()) return
        val text = export()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val tmp = java.io.File(f.parentFile, "auto-backup.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        try { android.app.backup.BackupManager(ctx).dataChanged() } catch (e: Exception) { }
    }

    /**
     * First start after an install: if Android brought back an automatic backup and the app has no playlists and
     * no stats yet, it is restored. Returns what came back, or null.
     */
    suspend fun autoRestore(ctx: android.content.Context): String? {
        val dev = device(ctx)
        if (dev.getBoolean("auto_restore_done", false)) return null
        val f = autoFile(ctx)
        val empty = Td.db.playlists().all().isEmpty() && Td.db.tracks().allMeta().isEmpty()
        if (!f.exists() || !empty) { dev.edit().putBoolean("auto_restore_done", true).apply(); return null }
        // Wait for the songs of the phone, so the playlists find them.
        if (Td.repo.library.value.songs.isEmpty()) return null
        dev.edit().putBoolean("auto_restore_done", true).apply()
        return try { import(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.readText() }) } catch (e: Exception) { null }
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
