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
import androidx.room.OnConflictStrategy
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
    val rule: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "'[]'") val children: String = "[]",
    val dirty: Boolean = true,
    @androidx.room.ColumnInfo(defaultValue = "'[]'") val excluded: String = "[]",
)

@Entity(tableName = "playlist_items", indices = [Index("playlistId")])
data class PlaylistItemRow(
    @PrimaryKey(autoGenerate = true) val key: Long = 0,
    val playlistId: String,
    val trackId: String,
    val position: Int,
)

@Entity(tableName = "plays", indices = [Index("trackId"), Index("at"), Index("eventId",unique=true), Index("pending","key")])
data class PlayRow(
    @PrimaryKey(autoGenerate = true) val key: Long = 0,
    val trackId: String,
    val at: Long,
    val listenedMs: Long,
    val eventId:String?=null,
    val offsetMinutes:Int?=null,
    @androidx.room.ColumnInfo(defaultValue="1") val pending:Boolean=true,
    @androidx.room.ColumnInfo(defaultValue="0") val remote:Boolean=false,
)

@Entity(tableName="history_cursor")
data class HistoryCursor(@PrimaryKey val slot:Int=1,val owner:String,val generation:String,val revision:Long=0)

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

data class PlaylistSummary(val excluded: String, val rule: String?, val children: String, val id: String, val name: String, val isPublic: Boolean, val count: Int, val updatedAt: Long)
data class PlaylistCover(val playlistId: String, val json: String)
data class SavedStamp(val kind: String, val itemId: String, val at: Long, val dirty: Boolean)
data class SlotTotal(val slot: Long, val ms: Long)

@Dao
interface StratosDao {
    @Upsert suspend fun saveEpisode(progress: EpisodeProgress)
    @Query("SELECT * FROM episodes WHERE trackId = :id")
    suspend fun episode(id: String): EpisodeProgress?
    @Query("""SELECT t.json, e.positionMs FROM episodes e JOIN tracks t ON t.id=e.trackId
        WHERE e.finished=0 AND e.positionMs>3000 AND (:offline=0 OR EXISTS
        (SELECT 1 FROM downloads d WHERE d.trackId=e.trackId AND d.state='done'))
        ORDER BY e.updatedAt DESC LIMIT 5""")
    fun unfinishedEpisodes(offline: Boolean): Flow<List<EpisodeEntry>>
    @Query("SELECT * FROM episodes WHERE trackId LIKE 'yt:%' ORDER BY updatedAt DESC LIMIT 500")
    suspend fun episodeBackup():List<EpisodeProgress>
    @Query("DELETE FROM episodes") suspend fun clearEpisodes()

    // An upsert raises and catches an error for every row that exists, which adds up over thousands of songs.
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putTracks(rows: List<TrackRow>)
    @Query("SELECT json FROM tracks WHERE id = :id") suspend fun track(id: String): String?
    @Query("SELECT * FROM tracks WHERE id IN (:ids)") suspend fun trackRows(ids: List<String>): List<TrackRow>
    @Query("UPDATE tracks SET json = :json, search = :search WHERE id = :id") suspend fun updateTrackRow(id: String, json: String, search: String)
    @Query("UPDATE saved SET json = :json WHERE kind = 'track' AND itemId = :id") suspend fun updateSavedTrack(id: String, json: String)

    // Use only songs explicitly kept in the library. Search and playback caches are excluded.
    @Query("""SELECT t.json, s.itemId IS NOT NULL AS liked, d.trackId IS NOT NULL AS offline
              FROM (SELECT itemId AS id FROM saved WHERE kind='track' AND removed=0
                    UNION SELECT trackId FROM downloads WHERE state='done'
                    UNION SELECT i.trackId FROM playlist_items i JOIN playlists p ON i.playlistId=p.id WHERE p.deleted=0) library
              JOIN tracks t ON t.id=library.id
              LEFT JOIN saved s ON s.kind='track' AND s.itemId=t.id AND s.removed=0
              LEFT JOIN downloads d ON d.trackId=t.id AND d.state='done' ORDER BY t.id""")
    fun ruleCandidates(): Flow<List<RuleCandidate>>
    @Query("SELECT playlistId, trackId FROM playlist_items ORDER BY playlistId, position")
    fun ruleMembers(): Flow<List<RuleMember>>
    @Query("SELECT trackId, count(*) AS total, max(at) AS latest FROM plays GROUP BY trackId")
    fun playCounts(): Flow<List<PlayCount>>
    @Query("SELECT trackId, max(startedAt) AS latest FROM listens WHERE skipped = 1 GROUP BY trackId")
    fun lastSkips(): Flow<List<LastSkip>>
    @Query("""SELECT count(*) AS plays, max(at) AS lastPlay,
              (SELECT max(startedAt) FROM listens WHERE skipped = 1 AND trackId = :id) AS lastSkip
              FROM plays WHERE trackId = :id""")
    fun ruleHistory(id: String): Flow<RuleHistory>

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
    @Query("SELECT kind, itemId, at, dirty FROM saved WHERE itemId NOT LIKE 'local:%'") suspend fun savedStamps(): List<SavedStamp>
    @Query("SELECT COUNT(*) > 0 FROM saved WHERE kind = :kind AND itemId = :id AND removed = 0") fun isSaved(kind: String, id: String): Flow<Boolean>
    @Query("SELECT at FROM saved WHERE kind = :kind AND itemId = :id") suspend fun savedAt(kind: String, id: String): Long?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSaved(rows: List<SavedRow>)
    @Query("DELETE FROM saved WHERE kind = :kind AND itemId = :id") suspend fun dropSaved(kind: String, id: String)

    @Query(
        """SELECT p.excluded, p.rule, p.children, p.id, p.name, p.isPublic, p.updatedAt,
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
    @Query("""SELECT DISTINCT p.* FROM playlists p JOIN playlist_items i ON p.id = i.playlistId
              WHERE p.deleted = 0 AND p.isPublic = 0 AND i.trackId = :track""")
    suspend fun privateListsContaining(track: String): List<PlaylistRow>
    @Query("SELECT * FROM playlists") suspend fun allPlaylists(): List<PlaylistRow>
    @Query("SELECT t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId = :id ORDER BY i.position")
    fun playlistTracks(id: String): Flow<List<String>>
    @Query("SELECT t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId = :id ORDER BY i.position")
    suspend fun playlistTracksNow(id: String): List<String>
    @Query("SELECT i.playlistId, t.json FROM playlist_items i JOIN tracks t ON t.id = i.trackId WHERE i.playlistId IN (:ids) ORDER BY i.playlistId, i.position")
    fun entries(ids: List<String>): Flow<List<PlaylistCover>>
    @Upsert suspend fun putPlaylist(row: PlaylistRow)
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun dropPlaylist(id: String)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") suspend fun clearItems(id: String)
    @Insert suspend fun addItems(rows: List<PlaylistItemRow>)
    @Query("SELECT MAX(position) FROM playlist_items WHERE playlistId = :id") suspend fun lastPosition(id: String): Int?

    @Transaction
    suspend fun replaceItems(id: String, trackIds: List<String>) {
        clearItems(id)
        addItems(trackIds.mapIndexed { i, track -> PlaylistItemRow(playlistId = id, trackId = track, position = i) })
    }

    @Query("SELECT * FROM history_cursor WHERE slot=1") fun historyCursor():Flow<HistoryCursor?>
    @Query("SELECT * FROM history_cursor WHERE slot=1") suspend fun historyPosition():HistoryCursor?
    @Upsert suspend fun moveHistory(cursor:HistoryCursor)
    @Query("DELETE FROM history_cursor") suspend fun stopHistory()
    @Query("DELETE FROM plays WHERE remote=1") suspend fun dropRemotePlays()
    @Query("UPDATE plays SET pending=1 WHERE remote=0 AND trackId LIKE 'yt:%'") suspend fun resendHistory()
    @Query("SELECT * FROM plays WHERE pending=1 AND remote=0 AND trackId LIKE 'yt:%' ORDER BY `key` LIMIT 100")
    suspend fun pendingPlays():List<PlayRow>
    @Query("UPDATE plays SET pending=0 WHERE `key`=:key AND listenedMs=:ms")
    suspend fun acknowledgePlay(key:Long,ms:Long)
    @Query("SELECT * FROM plays WHERE eventId IN (:ids)") suspend fun playsByEvent(ids:List<String>):List<PlayRow>
    @Query("UPDATE plays SET listenedMs=:ms WHERE eventId=:event AND remote=1 AND listenedMs<:ms")
    suspend fun updateRemotePlay(event:String,ms:Long)

    @Insert suspend fun addPlay(row: PlayRow): Long
    @Query("UPDATE plays SET listenedMs = :ms, pending=1 WHERE `key` = :key") suspend fun setListened(key: Long, ms: Long)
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
    @Query("""SELECT trackId, min(at) AS firstAt, max(at) AS lastAt, sum(listenedMs) AS lifetime,
        sum(CASE WHEN at >= :start THEN listenedMs ELSE 0 END) AS duration,
        sum(CASE WHEN at >= :start THEN 1 ELSE 0 END) AS plays,
        sum(CASE WHEN at >= :previous AND at < :start THEN listenedMs ELSE 0 END) AS prior
        FROM plays WHERE at <= :now GROUP BY trackId""")
    suspend fun songTotals(start: Long, previous: Long, now: Long): List<SongTotal>

    @Query("SELECT trackId FROM downloads WHERE state='done'")
    suspend fun savedAudioIds(): List<String>

    @Query("""SELECT trackId, min(at) AS at FROM plays WHERE at >= :start AND at < :end GROUP BY trackId""")
    suspend fun streakSongs(start: Long, end: Long): List<MemorySong>

    @Query("""SELECT `key`, at, listenedMs, trackId FROM plays WHERE at BETWEEN :start AND :now
        AND `key` > :cursor ORDER BY `key` LIMIT 2048""")
    suspend fun playTimes(start: Long, now: Long, cursor: Long): List<PlayTime>

    @Query("SELECT details FROM listens WHERE startedAt BETWEEN :start AND :now ORDER BY startedAt DESC LIMIT 1001")
    suspend fun latestDetails(start: Long, now: Long): List<String>

    @Query("SELECT * FROM listens WHERE startedAt BETWEEN :start AND :now ORDER BY startedAt DESC, id DESC LIMIT 500")
    suspend fun timeline(start:Long,now:Long):List<ListenRow>

    @Upsert suspend fun saveListen(row: ListenRow)
    @Query("DELETE FROM listens") suspend fun clearDetails()
    @Query("DELETE FROM plays") suspend fun clearPlays()

    @Query("SELECT * FROM downloads ORDER BY at DESC") fun downloads(): Flow<List<DownloadRow>>
    @Query("SELECT * FROM downloads WHERE trackId = :id") suspend fun download(id: String): DownloadRow?
    @Query("SELECT t.json FROM downloads d JOIN tracks t ON t.id = d.trackId ORDER BY d.at DESC") fun downloadedTracks(): Flow<List<String>>
    @Query("SELECT coalesce(sum(bytes),0) FROM downloads WHERE state='done' AND trackId NOT LIKE 'local:%'")
    suspend fun downloadedBytes():Long
    @Query("SELECT trackId FROM downloads WHERE trackId IN (:ids)")
    suspend fun knownDownloads(ids:List<String>):List<String>
    @Query("SELECT * FROM downloads WHERE state = 'done'") suspend fun completeDownloads(): List<DownloadRow>
    @Query("UPDATE downloads SET state = 'failed', error = :reason WHERE trackId = :id AND state = 'done' AND at = :savedAt")
    suspend fun markUnavailable(id: String, savedAt: Long, reason: String): Int
    @Query("SELECT trackId FROM downloads WHERE state = 'done' AND trackId IN (:ids)") suspend fun savedIds(ids: List<String>): List<String>
    @Upsert suspend fun putDownload(row: DownloadRow)
    @Query("UPDATE downloads SET progress = :progress WHERE trackId = :id AND state = 'active'") suspend fun setProgress(id: String, progress: Int)
    @Query("DELETE FROM downloads WHERE trackId = :id") suspend fun dropDownload(id: String)

    @Query("SELECT * FROM lyrics WHERE trackId = :id") suspend fun lyrics(id: String): LyricsRow?
    @Query("UPDATE lyrics SET offsetMs = :offset WHERE trackId = :id") suspend fun shiftLyrics(id: String, offset: Long)
    @Query("DELETE FROM lyrics WHERE trackId = :id") suspend fun forgetLyrics(id: String)
    @Upsert suspend fun putLyrics(row: LyricsRow)

    @Query("DELETE FROM plays WHERE trackId = :id") suspend fun dropPlays(id: String)
    @Query("DELETE FROM listens WHERE trackId = :id") suspend fun dropDetails(id: String)
    @Query("UPDATE playlist_items SET playlistId = :to WHERE playlistId = :from") suspend fun moveItems(from: String, to: String)
    @Query("DELETE FROM saved WHERE removed = 1") suspend fun dropRemovals()
    @Query("UPDATE saved SET dirty = 1") suspend fun resendSaved()
    @Query("DELETE FROM saved WHERE itemId NOT LIKE 'local:%'") suspend fun clearSaved()
    @Query("DELETE FROM playlists") suspend fun clearPlaylists()
    @Query("DELETE FROM playlist_items") suspend fun clearAllItems()
}

@Entity(tableName = "listens", indices = [Index("startedAt"), Index("trackId"), Index("skipped", "trackId", "startedAt")])
data class ListenRow(
    @PrimaryKey val id: String, val sessionId: String, val trackId: String,
    val startedAt: Long, val listenedMs: Long, val details: String,
    @androidx.room.ColumnInfo(defaultValue = "0") val skipped: Boolean = false,
)

@Database(
    entities = [
        TrackRow::class, SavedRow::class, PlaylistRow::class, PlaylistItemRow::class,
        HistoryCursor::class, EpisodeProgress::class, PlayRow::class, ListenRow::class, DownloadRow::class, LyricsRow::class,
    ],
    version = 9,
)
abstract class StratosDb : RoomDatabase() {
    abstract fun dao(): StratosDao

    companion object {
        val MIGRATIONS: Array<Migration> = arrayOf(
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE plays ADD COLUMN eventId TEXT")
                    db.execSQL("ALTER TABLE plays ADD COLUMN offsetMinutes INTEGER")
                    db.execSQL("ALTER TABLE plays ADD COLUMN pending INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE plays ADD COLUMN remote INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE plays SET eventId=lower(hex(randomblob(16)))")
                    db.execSQL("CREATE UNIQUE INDEX index_plays_eventId ON plays(eventId)")
                    db.execSQL("CREATE INDEX index_plays_pending_key ON plays(pending,`key`)")
                    db.execSQL("CREATE TABLE history_cursor(slot INTEGER NOT NULL PRIMARY KEY, owner TEXT NOT NULL, generation TEXT NOT NULL, revision INTEGER NOT NULL)")
                }
            },
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("""CREATE TABLE episodes (trackId TEXT NOT NULL PRIMARY KEY, positionMs INTEGER NOT NULL,
                        durationMs INTEGER NOT NULL, updatedAt INTEGER NOT NULL, finished INTEGER NOT NULL)""")
                }
            },
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE listens ADD COLUMN skipped INTEGER NOT NULL DEFAULT 0")
                    // The recorder writes compact JSON. Older Android SQLite versions may lack JSON functions.
                    db.execSQL("""UPDATE listens SET skipped = 1 WHERE instr(details, '"outcome":"skip"') > 0""")
                    db.execSQL("CREATE INDEX index_listens_skipped_trackId_startedAt ON listens(skipped, trackId, startedAt)")
                }
            },
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE playlists ADD COLUMN excluded TEXT NOT NULL DEFAULT '[]'")
                }
            },
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE playlists ADD COLUMN rule TEXT")
                }
            },
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE playlists ADD COLUMN children TEXT NOT NULL DEFAULT '[]'")
                }
            },
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE listens (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL, trackId TEXT NOT NULL, startedAt INTEGER NOT NULL, listenedMs INTEGER NOT NULL, details TEXT NOT NULL)")
                    db.execSQL("CREATE INDEX index_listens_startedAt ON listens(startedAt)")
                    db.execSQL("CREATE INDEX index_listens_trackId ON listens(trackId)")
                }
            },
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE lyrics ADD COLUMN instrumental INTEGER")
                    db.execSQL("ALTER TABLE lyrics ADD COLUMN hasWordSync INTEGER")
                }
            },
        )
    }
}
