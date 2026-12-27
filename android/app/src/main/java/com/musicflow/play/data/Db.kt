package com.musicflow.play.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** One audio file found on the phone. Rebuilt at every scan: what the person adds (favorite, plays…) is in [TrackMeta]. */
@Entity(tableName = "tracks", indices = [Index(value = ["uri"], unique = true)])
data class TrackRow(
    @PrimaryKey val id: Long,
    val uri: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val year: Int,
    val trackNo: Int,
    val durationMs: Long,
    val mime: String,
    val folder: String,
    val size: Long,
    val dateAdded: Long,
    val dateModified: Long,
)

/** What belongs to the person, kept by file (uri) so a new scan never loses it. */
@Entity(tableName = "track_meta")
data class TrackMeta(
    @PrimaryKey val uri: String,
    val favorite: Boolean = false,
    val favoritedAt: Long = 0L,
    val rating: Int = 0,
    val playCount: Int = 0,
    val lastPlayedMs: Long = 0L,
    val skipCount: Int = 0,
)

@Entity(tableName = "playlists")
data class PlaylistRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Where it came from when imported ("spotify:…", "deezer:…", "youtube:…"), to update it later. */
    val source: String = "",
)

@Entity(tableName = "playlist_items", indices = [Index("playlistId")])
data class PlaylistItem(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0L,
    val playlistId: Long,
    val uri: String,
    val position: Int,
)

/** BPM, first beat and cue points of a song, found by the DJ mode (kept so the analysis runs once). */
@Entity(tableName = "dj_analysis")
data class DjAnalysis(
    @PrimaryKey val uri: String,
    val bpm: Float,
    val firstBeatMs: Long,
    val cues: String = "",
)

@Entity(tableName = "dj_mixes")
data class DjMix(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val json: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** A song as the app shows it: the file and what the person added. */
data class Song(
    val id: Long,
    val uri: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val year: Int,
    val trackNo: Int,
    val durationMs: Long,
    val mime: String,
    val folder: String,
    val size: Long,
    val dateAdded: Long,
    val favorite: Boolean,
    val rating: Int,
    val playCount: Int,
    val lastPlayedMs: Long,
) {
    val mainArtist: String get() = Library.mainArtistOf(artist)
    val albumKey: String get() = (albumArtist.ifBlank { mainArtist } + "\u0000" + album).lowercase()
    val ext: String get() = path.substringAfterLast('.', "").lowercase()
}

private const val SONG_COLUMNS = """
    t.id, t.uri, t.path, t.title, t.artist, t.album, t.albumArtist, t.genre, t.year, t.trackNo, t.durationMs, t.mime,
    t.folder, t.size, t.dateAdded,
    COALESCE(m.favorite, 0) AS favorite, COALESCE(m.rating, 0) AS rating,
    COALESCE(m.playCount, 0) AS playCount, COALESCE(m.lastPlayedMs, 0) AS lastPlayedMs
"""

@Dao
interface TrackDao {
    @Query("SELECT $SONG_COLUMNS FROM tracks t LEFT JOIN track_meta m ON m.uri = t.uri")
    fun observeSongs(): Flow<List<Song>>

    @Query("SELECT $SONG_COLUMNS FROM tracks t LEFT JOIN track_meta m ON m.uri = t.uri")
    suspend fun songs(): List<Song>

    @Query("SELECT * FROM tracks")
    suspend fun rows(): List<TrackRow>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun row(id: Long): TrackRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<TrackRow>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT * FROM track_meta WHERE uri = :uri")
    suspend fun meta(uri: String): TrackMeta?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(meta: TrackMeta)

    @Query("SELECT * FROM track_meta")
    suspend fun allMeta(): List<TrackMeta>

    /** The favorites that play from the internet (not downloaded): kept by their tdstream address. */
    @Query("SELECT * FROM track_meta WHERE favorite = 1 AND uri LIKE 'tdstream:%' ORDER BY favoritedAt DESC")
    fun observeWebFavorites(): Flow<List<TrackMeta>>

}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    fun observePlaylists(): Flow<List<PlaylistRow>>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position")
    fun observeItems(): Flow<List<PlaylistItem>>

    @Query("SELECT * FROM playlists")
    suspend fun all(): List<PlaylistRow>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun playlist(id: Long): PlaylistRow?

    @Query("SELECT * FROM playlists WHERE source = :source LIMIT 1")
    suspend fun bySource(source: String): PlaylistRow?

    @Insert
    suspend fun insert(p: PlaylistRow): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long = System.currentTimeMillis())

    /** A smart playlist: its name and its rules (kept in the source). */
    @Query("UPDATE playlists SET name = :name, source = :source, updatedAt = :now WHERE id = :id")
    suspend fun setSmart(id: Long, name: String, source: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    suspend fun clear(id: Long)

    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY position")
    suspend fun items(id: Long): List<PlaylistItem>

    @Insert
    suspend fun insertItems(items: List<PlaylistItem>)

    @Transaction
    suspend fun setItems(id: Long, uris: List<String>) {
        clear(id)
        insertItems(uris.mapIndexed { i, u -> PlaylistItem(playlistId = id, uri = u, position = i) })
        touch(id)
    }

    @Query("UPDATE playlist_items SET uri = :new WHERE playlistId = :id AND uri = :old")
    suspend fun swapUri(id: Long, old: String, new: String)

    /** Some songs get another address (their cover was found): only their lines are written, not the whole playlist. */
    @Transaction
    suspend fun swapUris(id: Long, swap: Map<String, String>) { for ((old, new) in swap) swapUri(id, old, new) }

    @Transaction
    suspend fun remove(id: Long) {
        clear(id)
        deletePlaylist(id)
    }
}

@Dao
interface DjDao {
    @Query("SELECT * FROM dj_analysis WHERE uri = :uri")
    suspend fun analysis(uri: String): DjAnalysis?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAnalysis(a: DjAnalysis)

    @Query("SELECT * FROM dj_mixes ORDER BY createdAt DESC")
    fun observeMixes(): Flow<List<DjMix>>

    @Insert
    suspend fun insertMix(m: DjMix): Long

    @Query("DELETE FROM dj_mixes WHERE id = :id")
    suspend fun deleteMix(id: Long)
}

@Database(
    entities = [TrackRow::class, TrackMeta::class, PlaylistRow::class, PlaylistItem::class, DjAnalysis::class, DjMix::class],
    version = 1,
    exportSchema = false,
)
abstract class TdDatabase : RoomDatabase() {
    abstract fun tracks(): TrackDao
    abstract fun playlists(): PlaylistDao
    abstract fun dj(): DjDao

    companion object {
        /**
         * No "destructive" fallback: a new version of the base without its migration would have wiped every playlist,
         * favorite and play count. Changing a table now needs version + 1 and a Migration that keeps the data;
         * ci/db_guard.py stops the build otherwise.
         */
        fun build(ctx: Context): TdDatabase =
            Room.databaseBuilder(ctx, TdDatabase::class.java, "tunedrift.db")
                .build()
    }
}
