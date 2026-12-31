package app.stratos.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

const val KIND_TRACK = "track"
const val KIND_ALBUM = "album"
const val KIND_ARTIST = "artist"

data class PlaylistCard(val id: String, val name: String, val isPublic: Boolean, val count: Int, val covers: List<String>)

fun decodeTrack(json: String): Track? = runCatching { AppJson.decodeFromString<Track>(json) }.getOrNull()
private fun List<String>.tracks() = mapNotNull(::decodeTrack)

class Library(private val context: Context, private val db: StratosDb, private val scope: CoroutineScope, private val onChange: () -> Unit) {
    val dao = db.dao()
    private val kept = ConcurrentHashMap<String, StateFlow<*>>()

    /**
     * Remembers the last value of a query, so a page someone comes back to is complete from its first frame
     * and can restore where it was scrolled to. Null until the first answer.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> keep(key: String, query: () -> Flow<T>): StateFlow<T?> =
        kept.getOrPut(key) { query().stateIn(scope, SharingStarted.WhileSubscribed(5_000), null) } as StateFlow<T?>
    private val audioDir get() = File(context.filesDir, "audio").apply { mkdirs() }

    val likes: Flow<List<Track>> = dao.saved(KIND_TRACK).map { rows -> rows.map { it.json }.tracks() }
    val albums: Flow<List<Album>> = dao.saved(KIND_ALBUM).map { rows ->
        rows.mapNotNull { runCatching { AppJson.decodeFromString<Album>(it.json) }.getOrNull() }
    }
    val artists: Flow<List<Artist>> = dao.saved(KIND_ARTIST).map { rows ->
        rows.mapNotNull { runCatching { AppJson.decodeFromString<Artist>(it.json) }.getOrNull() }
    }
    val playlists: Flow<List<PlaylistCard>> = combine(dao.playlists(), dao.playlistCovers()) { lists, covers ->
        val art = covers.groupBy({ it.playlistId }, { decodeTrack(it.json)?.art })
        lists.map { p -> PlaylistCard(p.id, p.name, p.isPublic, p.count, art[p.id].orEmpty().filterNotNull().distinct().take(4)) }
    }
    val downloads: Flow<List<DownloadRow>> = dao.downloads()
    val downloadedTracks: Flow<List<Track>> = dao.downloadedTracks().map { it.tracks() }
    fun recent(limit: Int): Flow<List<Track>> = dao.recent(limit).map { it.tracks() }
    fun mostPlayed(days: Int, limit: Int): Flow<List<Track>> =
        dao.mostPlayed(System.currentTimeMillis() - days * DAY, limit).map { it.tracks() }

    /** Listening time per two-hour slot for the last [days] days, oldest day first. */
    fun rhythm(days: Int = 16): Flow<List<LongArray>> {
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault().getOffset(now).toLong()
        val today = (now + zone) / DAY
        return dao.slots(now - (days + 1) * DAY, zone).map { rows ->
            val bySlot = rows.associate { it.slot to it.ms }
            (days - 1 downTo 0).map { back -> LongArray(12) { bySlot[(today - back) * 12 + it] ?: 0L } }
        }
    }

    suspend fun remember(tracks: List<Track>) = dao.putTracks(
        tracks.map { TrackRow(it.id, AppJson.encodeToString(it), "${it.title} ${it.artist} ${it.album.orEmpty()}".lowercase()) },
    )

    suspend fun track(id: String): Track? = dao.track(id)?.let(::decodeTrack)

    suspend fun search(query: String): List<Track> {
        val safe = query.lowercase().replace("%", "").replace("_", " ").trim()
        return if (safe.isEmpty()) emptyList() else dao.searchLibrary("%$safe%").tracks()
    }

    suspend fun setLiked(track: Track, on: Boolean) {
        remember(listOf(track))
        setSaved(KIND_TRACK, track.id, AppJson.encodeToString(track), on)
    }
    suspend fun setSaved(album: Album, on: Boolean) = setSaved(KIND_ALBUM, album.id, AppJson.encodeToString(album), on)
    suspend fun setSaved(artist: Artist, on: Boolean) = setSaved(KIND_ARTIST, artist.id, AppJson.encodeToString(artist), on)

    private suspend fun setSaved(kind: String, id: String, json: String, on: Boolean) {
        dao.putSaved(listOf(SavedRow(kind, id, json, System.currentTimeMillis(), removed = !on)))
        onChange()
    }

    suspend fun createPlaylist(name: String, tracks: List<Track> = emptyList()): String {
        val id = UUID.randomUUID().toString()
        remember(tracks)
        db.withTransaction {
            dao.putPlaylist(PlaylistRow(id, name.trim(), updatedAt = System.currentTimeMillis()))
            dao.replaceItems(id, tracks.map { it.id })
        }
        onChange()
        return id
    }

    suspend fun editPlaylist(id: String, change: (PlaylistRow) -> PlaylistRow) {
        val row = dao.playlist(id).first() ?: return
        dao.putPlaylist(change(row).copy(updatedAt = System.currentTimeMillis(), dirty = true))
        onChange()
    }

    suspend fun setPlaylistTracks(id: String, tracks: List<Track>) {
        val row = dao.playlist(id).first() ?: return
        remember(tracks)
        db.withTransaction {
            dao.replaceItems(id, tracks.map { it.id })
            dao.putPlaylist(row.copy(updatedAt = System.currentTimeMillis(), dirty = true))
        }
        onChange()
    }

    suspend fun addToPlaylist(id: String, tracks: List<Track>) =
        setPlaylistTracks(id, dao.playlistTracksNow(id).tracks() + tracks)

    suspend fun deletePlaylist(id: String) = editPlaylist(id) { it.copy(deleted = true) }

    suspend fun playlistTracksNow(id: String) = dao.playlistTracksNow(id).tracks()
    fun playlistTracks(id: String): Flow<List<Track>> = dao.playlistTracks(id).map { it.tracks() }

    fun audioFile(trackId: String) = File(audioDir, trackId.hashCode().toUInt().toString(16) + "-" + UUID.nameUUIDFromBytes(trackId.toByteArray()))

    suspend fun removeDownload(trackId: String) = withContext(Dispatchers.IO) {
        val saved = audioFile(trackId)
        File(saved.path + ".part").delete()
        saved.delete()
        dao.download(trackId)?.path?.let { File(it).delete() }
        dao.dropDownload(trackId)
    }

    /** Copies a file the user picked into app storage, so it keeps working if the original moves. */
    suspend fun importFile(uri: Uri): Track = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Imported track"
        val id = "local:${UUID.randomUUID()}"
        val file = audioFile(id)
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use(input::copyTo) }
                ?: error("Couldn't open $name")
            val tags = MediaMetadataRetriever()
            val track = try {
                tags.setDataSource(file.path)
                fun tag(key: Int) = tags.extractMetadata(key)?.trim()?.ifEmpty { null }
                val art = tags.embeddedPicture?.let { bytes -> File(file.path + ".img").apply { writeBytes(bytes) }.path }
                Track(
                    id = id,
                    title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name.substringBeforeLast('.'),
                    artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Unknown artist",
                    album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                    art = art?.let { "file://$it" },
                    canSave = true,
                )
            } finally {
                tags.release()
            }
            remember(listOf(track))
            dao.putDownload(DownloadRow(id, "done", 100, file.path, file.length(), System.currentTimeMillis()))
            track
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    /** Signing out of a shared phone clears the account's library. Downloads stay unless removed. */
    suspend fun clearAccountData() = db.withTransaction {
        dao.clearSaved(); dao.clearPlaylists(); dao.clearAllItems()
    }

    companion object { const val DAY = 86_400_000L }
}
