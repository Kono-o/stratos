package app.stratos.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.Insert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Everything we know about a track, kept as JSON because sources differ in what they provide. */
@Entity(tableName = "tracks")
data class TrackRow(@PrimaryKey val id: String, val json: String, val search: String)

/** Liked tracks, saved albums and favourite artists. Removals stay as tombstones until they sync. */
@Entity(tableName = "saved", primaryKeys = ["kind", "itemId"])
data class SavedRow(
    val kind: String,
    val itemId: String,
    val json: String,
    val at: Long,
    val removed: Boolean = false,
    val dirty: Boolean = true,
)

@Entity(tableName = "playlists")
data class PlaylistRow(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val isPublic: Boolean = false,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
)

@Entity(tableName = "playlist_items", indices = [Index("playlistId")])
data class PlaylistItemRow(
    @PrimaryKey(autoGenerate = true) val key: Long = 0,
    val playlistId: String,
    val trackId: String,
    val position: Int,
)

@Entity(tableName = "plays", indices = [Index("trackId"), Index("at")])
data class PlayRow(
    @PrimaryKey(autoGenerate = true) val key: Long = 0,
    val trackId: String,
    val at: Long,
    val listenedMs: Long,
)

@Entity(tableName = "downloads")
data class DownloadRow(
    @PrimaryKey val trackId: String,
    val state: String,
    val progress: Int = 0,
    val path: String? = null,
    val bytes: Long = 0,
    val at: Long,
    val error: String? = null,
)

@Entity(tableName = "lyrics")
data class LyricsRow(
    @PrimaryKey val trackId: String, val synced: String?, val plain: String?, val offsetMs: Long = 0,
    /** True when LRCLIB knows the recording has no words. Null means unknown. */
    val instrumental: Boolean? = null,
    /** True when word-by-word timings exist on LRCLIB. */
    val hasWordSync: Boolean? = null,
)

data class PlaylistSummary(val id: String, val name: String, val isPublic: Boolean, val count: Int, val updatedAt: Long)
data class PlaylistCover(val playlistId: String, val json: String)
data class SlotTotal(val slot: Long, val ms: Long)

@Dao
interface StratosDao {
    @Upsert suspend fun putTracks(rows: List<TrackRow>)
    @Query("SELECT json FROM tracks WHERE id = :id") suspend fun track(id: String): String?
    @Query("SELECT * FROM tracks WHERE id IN (:ids)") suspend fun trackRows(ids: List<String>): List<TrackRow>
    @Query("UPDATE tracks SET json = :json, search = :search WHERE id = :id") suspend fun updateTrackRow(id: String, json: String, search: String)
    @Query("UPDATE saved SET json = :json WHERE kind = 'track' AND itemId = :id") suspend fun updateSavedTrack(id: String, json: String)

    /** Library search covers what the user kept, not everything that ever scrolled past. */
    @Query(
        """SELECT json FROM tracks WHERE search LIKE :pattern AND id IN (
             SELECT itemId FROM saved WHERE kind = 'track' AND removed = 0
             UNION SELECT trackId FROM downloads WHERE state = 'done'
             UNION SELECT trackId FROM playlist_items) LIMIT 30""",
    )
    suspend fun searchLibrary(pattern: String): List<String>

    @Query("SELECT * FROM saved WHERE kind = :kind AND removed = 0 ORDER BY at DESC") fun saved(kind: String): Flow<List<SavedRow>>
    @Query("SELECT * FROM saved WHERE dirty = 1") suspend fun dirtySaved(): List<SavedRow>
    @Query("SELECT * FROM saved") suspend fun allSaved(): List<SavedRow>
    @Upsert suspend fun putSaved(rows: List<SavedRow>)
    @Query("DELETE FROM saved WHERE kind = :kind AND itemId = :id") suspend fun dropSaved(kind: String, id: String)

    @Query(
        """SELECT p.id, p.name, p.isPublic, p.updatedAt,
             (SELECT COUNT(*) FROM playlist_items i WHERE i.playlistId = p.id) AS count
           FROM playlists p WHERE p.deleted = 0 ORDER BY p.updatedAt DESC""",
    )
    fun playlists(): Flow<List<PlaylistSummary>>

    @Query(
        """SELECT i.playlistId, t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId
           WHERE i.position < 12 ORDER BY i.playlistId, i.position""",
    )
    fun playlistCovers(): Flow<List<PlaylistCover>>

    @Query("SELECT * FROM playlists WHERE id = :id AND deleted = 0") fun playlist(id: String): Flow<PlaylistRow?>
    @Query("SELECT * FROM playlists") suspend fun allPlaylists(): List<PlaylistRow>
    @Query("SELECT t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId = :id ORDER BY i.position")
    fun playlistTracks(id: String): Flow<List<String>>
    @Query("SELECT t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId = :id ORDER BY i.position")
    suspend fun playlistTracksNow(id: String): List<String>
    @Upsert suspend fun putPlaylist(row: PlaylistRow)
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun dropPlaylist(id: String)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") suspend fun clearItems(id: String)
    @Insert suspend fun addItems(rows: List<PlaylistItemRow>)

    @Transaction
    suspend fun replaceItems(id: String, trackIds: List<String>) {
        clearItems(id)
        addItems(trackIds.mapIndexed { i, track -> PlaylistItemRow(playlistId = id, trackId = track, position = i) })
    }

    @Insert suspend fun addPlay(row: PlayRow): Long
    @Query("UPDATE plays SET listenedMs = :ms WHERE `key` = :key") suspend fun setListened(key: Long, ms: Long)
    @Query(
        """SELECT t.json FROM tracks t JOIN (SELECT trackId, MAX(at) AS latest FROM plays GROUP BY trackId) p
           ON p.trackId = t.id ORDER BY p.latest DESC LIMIT :limit""",
    )
    fun recent(limit: Int): Flow<List<String>>
    @Query(
        """SELECT t.json FROM tracks t JOIN (SELECT trackId, SUM(listenedMs) AS total FROM plays WHERE at > :since GROUP BY trackId) p
           ON p.trackId = t.id ORDER BY p.total DESC LIMIT :limit""",
    )
    fun mostPlayed(since: Long, limit: Int): Flow<List<String>>
    @Query("SELECT (at + :zoneMs) / 7200000 AS slot, SUM(listenedMs) AS ms FROM plays WHERE at > :since GROUP BY slot")
    fun slots(since: Long, zoneMs: Long): Flow<List<SlotTotal>>
    @Query("DELETE FROM plays") suspend fun clearPlays()

    @Query("SELECT * FROM downloads ORDER BY at DESC") fun downloads(): Flow<List<DownloadRow>>
    @Query("SELECT * FROM downloads WHERE trackId = :id") suspend fun download(id: String): DownloadRow?
    @Query("SELECT t.json FROM downloads d JOIN tracks t ON t.id = d.trackId ORDER BY d.at DESC") fun downloadedTracks(): Flow<List<String>>
    @Upsert suspend fun putDownload(row: DownloadRow)
    @Query("UPDATE downloads SET progress = :progress WHERE trackId = :id AND state = 'active'") suspend fun setProgress(id: String, progress: Int)
    @Query("DELETE FROM downloads WHERE trackId = :id") suspend fun dropDownload(id: String)

    @Query("SELECT * FROM lyrics WHERE trackId = :id") suspend fun lyrics(id: String): LyricsRow?
    @Upsert suspend fun putLyrics(row: LyricsRow)

    @Query("DELETE FROM saved") suspend fun clearSaved()
    @Query("DELETE FROM playlists") suspend fun clearPlaylists()
    @Query("DELETE FROM playlist_items") suspend fun clearAllItems()
}

@Database(
    entities = [
        TrackRow::class, SavedRow::class, PlaylistRow::class, PlaylistItemRow::class,
        PlayRow::class, DownloadRow::class, LyricsRow::class,
    ],
    version = 2,
)
abstract class StratosDb : RoomDatabase() {
    abstract fun dao(): StratosDao

    companion object {
        /** Adds what LRCLIB tells us about lyrics beyond the text itself. */
        val MIGRATIONS: Array<Migration> = arrayOf(
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE lyrics ADD COLUMN instrumental INTEGER")
                    db.execSQL("ALTER TABLE lyrics ADD COLUMN hasWordSync INTEGER")
                }
            },
        )
    }
}
