package app.stratos.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.ensureActive
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.time.ZoneId
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

const val KIND_TRACK = "track"
const val KIND_ALBUM = "album"
const val KIND_ARTIST = "artist"

data class PlaylistCard(val id: String, val name: String, val isPublic: Boolean, val count: Int, val covers: List<String>, val children: List<String> = emptyList(), val smart: Boolean = false)

/** A damaged value reads as empty, because every list on screen depends on this. */
fun String.playlistIds(): List<String> = if (this == "[]") emptyList() else runCatching { AppJson.decodeFromString<List<String>>(this) }.getOrDefault(emptyList())

fun decodeTrack(json: String): Track? = runCatching { AppJson.decodeFromString<Track>(json) }.getOrNull()
private fun List<String>.tracks() = mapNotNull(::decodeTrack)

class Library(private val context: Context, private val db: StratosDb, private val scope: CoroutineScope, private val followRelease:(String)->Boolean={ true }, private val onChange: () -> Unit) {
    val dao = db.dao()
    @Volatile var historyEpoch = 0L
        private set

    suspend fun clearHistory() = db.withTransaction {
        historyEpoch++
        dao.stopHistory()
        dao.clearEpisodes()
        dao.clearPlays()
        dao.clearDetails()
    }

    suspend fun saveEpisode(epoch: Long, progress: EpisodeProgress) = db.withTransaction {
        if (epoch == historyEpoch) dao.saveEpisode(progress)
    }

    suspend fun checkpoint(epoch: Long, previous: Long?, play: PlayRow?, detail: ListenRow?): Long? =
        db.withTransaction {
            if (epoch != historyEpoch) return@withTransaction null
            detail?.let { dao.saveListen(it) }
            if (play == null) previous
            else if (previous == null) dao.addPlay(play)
            else { dao.setListened(previous, play.listenedMs); previous }
        }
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
    private val whileVisible = SharingStarted.WhileSubscribed(5000, replayExpirationMillis = 0)
    private val summaries = dao.playlists().distinctUntilChanged().shareIn(scope, whileVisible, replay = 1)
    private val candidates = dao.ruleCandidates().distinctUntilChanged().map { rows ->
        rows.mapNotNull { row -> decodeTrack(row.json)?.let { RuleSong(it, row.liked, row.offline) } }
    }.flowOn(Dispatchers.Default).shareIn(scope, whileVisible, replay = 1)
    internal suspend fun discoveryPool() = candidates.first()
    private val members = dao.ruleMembers().distinctUntilChanged().map { rows ->
        rows.groupBy({ it.playlistId }, { it.trackId })
    }.flowOn(Dispatchers.Default).shareIn(scope, whileVisible, replay = 1)
    private data class Plays(val counts: Map<String, Int> = emptyMap(), val latest: Map<String, Long> = emptyMap())
    private val playCounts = dao.playCounts().distinctUntilChanged().map { rows ->
        Plays(rows.associate { it.trackId to it.total }, rows.associate { it.trackId to it.latest })
    }.flowOn(Dispatchers.Default).shareIn(scope, whileVisible, replay = 1)
    private val lastSkips = dao.lastSkips().distinctUntilChanged().map { rows ->
        rows.associate { it.trackId to it.latest }
    }.flowOn(Dispatchers.Default).shareIn(scope, whileVisible, replay = 1)

    // No background worker. Only date-aware rules with active subscribers need a clock.
    private val calendar = flow {
        while (true) {
            val now = ZonedDateTime.now()
            val today = now.toLocalDate()
            emit(now.zone to today)
            val midnight = today.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
            delay((midnight - System.currentTimeMillis()).coerceIn(1000L, 3_600_000L))
        }
    }.distinctUntilChanged()

    private fun matches(rules: Map<String, List<SmartRule>>, excluded: Map<String, Set<String>>): Flow<Map<String, List<SectionPick>>> {
        if (rules.isEmpty()) return flowOf(emptyMap())
        val active = rules.values.flatten().filter { it.enabled }
        if (active.isEmpty()) return flowOf(emptyMap())
        val history = if (active.any { it.needsHistory }) playCounts else flowOf(Plays())
        val skips = if (active.any { it.skipRestDays != null }) lastSkips else flowOf(emptyMap())
        val dates = if (active.any { it.needsDates }) calendar else flowOf(ZoneId.systemDefault() to LocalDate.now())
        return combine(candidates, members, history, skips, dates) { pool, direct, plays, skipped, date ->
            rules.mapValues { (id, rule) ->
                rule.composeSections(pool, plays.counts, direct[id].orEmpty().toSet() + excluded[id].orEmpty(),
                    plays.latest, skipped, date.first, date.second)
            }
        }.flowOn(Dispatchers.Default)
    }

    fun preview(id: String, prior: List<SmartRule>, rule: SmartRule, excluded: Set<String>) =
        matches(mapOf(id to (prior + rule.copy(enabled = true))), mapOf(id to excluded)).map { result ->
            result[id].orEmpty().filter { it.index == prior.size }.map { it.track }
        }

    private fun List<PlaylistSummary>.blocks() = filter { it.excluded != "[]" }
        .associate { it.id to it.excluded.playlistIds().toSet() }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val automatic = summaries.map { rows ->
        rows.mapNotNull { row -> row.rule.smartSections().takeIf { it.isNotEmpty() }?.let { row.id to it } }.toMap() to rows.blocks()
    }.distinctUntilChanged().flatMapLatest { (rules, excluded) -> matches(rules, excluded) }
        .shareIn(scope, whileVisible, replay = 1)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val linkedMembers = summaries.map { rows -> rows.any { it.children != "[]" } }
        .distinctUntilChanged().flatMapLatest { if (it) members else flowOf(emptyMap()) }

    val playlists: Flow<List<PlaylistCard>> = combine(summaries, dao.playlistCovers(), automatic, linkedMembers) { lists, covers, extra, direct ->
        val art = mutableMapOf<String, String?>()
        val simpleArt = covers.groupBy({ it.playlistId }, { row ->
            decodeTrack(row.json)?.let { track -> art[track.id] = track.art; track.art }
        })
        val children = lists.associate { it.id to it.children.playlistIds() }
        val graph = PlaylistGraph(children, lists.blocks())
        val ruleIds = extra.mapValues { (_, rows) -> rows.map { it.track.id } }
        val ruleArt = extra.values.asSequence().flatten().associate { it.track.id to it.track.art }
        lists.map { p ->
            val links = children.getValue(p.id)
            val images = linkedSetOf<String>()
            val count = if (links.isEmpty()) {
                (simpleArt[p.id].orEmpty().asSequence() + extra[p.id].orEmpty().asSequence().map { it.track.art })
                    .filterNotNull().distinct().take(4).toCollection(images)
                p.count + extra[p.id].orEmpty().size
            } else {
                var size = 0
                graph.visit(p.id, direct, ruleIds, { it }) { _, song, _ ->
                    size++
                    if (images.size < 4) (art[song] ?: ruleArt[song])?.let(images::add)
                }
                size
            }
            PlaylistCard(p.id, p.name, p.isPublic, count, images.toList(), links, p.rule != null)
        }
    }.flowOn(Dispatchers.Default)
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

    private fun searchText(t: Track) = listOfNotNull(
        t.title, t.artist, t.album, t.albumArtist, t.genre, t.releaseType, t.releaseDate,
        t.genres.takeIf { it.isNotEmpty() }?.joinToString(" "), t.tags.takeIf { it.isNotEmpty() }?.joinToString(" "),
    ).filter { it.isNotBlank() }.joinToString(" ").lowercase()

    suspend fun rememberAlbum(tracks: List<Track>) {
        val slot = tracks.firstOrNull()?.albumSlot ?: return remember(tracks)
        var changed = false
        db.withTransaction {
            // One shared member is enough to find every playlist containing the old edition.
            val old = tracks.map { it.id }.chunked(400).firstNotNullOfOrNull { ids ->
                dao.trackRows(ids).firstOrNull { row ->
                    val previous = decodeTrack(row.json)?.inAlbum(slot.release)?.albumSlot
                    previous != null && previous.release == slot.release && previous.size < slot.size
                }
            }
            if (old != null && followRelease(slot.release)) for (list in dao.privateListsContaining(old.id)) {
                val before = playlistTracksNow(list.id)
                val link = albumLinks(before).find { it.release == slot.release } ?: continue
                val after = link.follow(before, tracks)
                if (after !== before) {
                    dao.replaceItems(list.id, after.map { it.id })
                    dao.putPlaylist(list.changed())
                    changed = true
                }
            }
            storeTracks(tracks, refreshAlbum = true)
        }
        if (changed) onChange()
    }

    suspend fun remember(tracks: List<Track>) = storeTracks(tracks, refreshAlbum = false)

    private suspend fun storeTracks(tracks: List<Track>, refreshAlbum: Boolean) {
        if (tracks.isEmpty()) return
        // Fresh listings come from search results that don't carry looked-up details. Keep the richer copy.
        val rows = tracks.map { it.id }.distinct().chunked(400).flatMap { ids -> dao.trackRows(ids) }.associateBy { it.id }
        val known = rows.values.mapNotNull { decodeTrack(it.json) }.associateBy { it.id }
        val merged = tracks.map { fresh ->
            val old = known[fresh.id]
            val best = when {
                fresh.isEpisode -> fresh.copy(showId=fresh.showId ?: old?.showId,
                    chapters=fresh.chapters.ifEmpty { old?.chapters.orEmpty() })
                old != null && (old.isEpisode || old.enrichedAt > fresh.enrichedAt) -> old
                else -> fresh
            }
            val slot = if (refreshAlbum) fresh.albumSlot else old?.albumSlot ?: fresh.albumSlot
            if (slot == null) best else {
                val album = if (slot == old?.albumSlot) old else fresh
                best.copy(albumSlot = slot, otherAlbums=memberships(slot.release,old,fresh), album = album.album, albumId = slot.release,
                    albumArtist = album.albumArtist ?: best.albumArtist, trackNumber = slot.position, trackCount = slot.size)
            }
        }
        // Most listings repeat what's stored already. Writing it again would refresh every list on screen for nothing.
        val changed = merged.map { TrackRow(it.id, AppJson.encodeToString(it), searchText(it)) }.filter { rows[it.id] != it }
        if (changed.isNotEmpty()) dao.putTracks(changed)
    }

    suspend fun track(id: String): Track? = dao.track(id)?.let(::decodeTrack)

    /** Stores enriched details, keeping the liked copy in step so the library shows them too. */
    suspend fun updateTrack(track: Track) = db.withTransaction {
        val previous = this@Library.track(track.id)
        if (previous != null && previous.enrichedAt > track.enrichedAt) return@withTransaction
        if (track.isLocal && previous != null &&
            (previous.title != track.title || previous.artist != track.artist || previous.album != track.album)) {
            dao.forgetLyrics(track.id)
        }
        remember(listOf(track))
        dao.updateSavedTrack(track.id, AppJson.encodeToString(track))
    }

    suspend fun search(query: String): List<Track> {
        val safe = query.lowercase().replace("%", "").replace("_", " ").trim()
        return if (safe.isEmpty()) emptyList() else dao.searchLibrary("%$safe%").tracks()
    }

    fun liked(id: String): Flow<Boolean> = dao.isSaved(KIND_TRACK, id).distinctUntilChanged()
    suspend fun setLiked(track: Track, on: Boolean) {
        // A listing may predate a lookup, so the stored copy can be the fuller one.
        val known = if (on) dao.track(track.id)?.let(::decodeTrack) else null
        val latest = if (known != null && known.enrichedAt > track.enrichedAt) known else track
        remember(listOf(latest))
        setSaved(KIND_TRACK, latest.id, AppJson.encodeToString(latest), on)
    }
    suspend fun setSaved(album: Album, on: Boolean) = setSaved(KIND_ALBUM, album.id, AppJson.encodeToString(album), on)
    suspend fun setSaved(artist: Artist, on: Boolean) = setSaved(KIND_ARTIST, artist.id, AppJson.encodeToString(artist), on)

    private suspend fun setSaved(kind: String, id: String, json: String, on: Boolean) {
        // Newer than any synced copy, even on a phone whose clock runs behind.
        db.withTransaction {
            val at = maxOf(System.currentTimeMillis(), (dao.savedAt(kind, id) ?: 0L) + 1)
            dao.putSaved(listOf(SavedRow(kind, id, json, at, removed = !on)))
        }
        onChange()
    }

    suspend fun createPlaylist(name: String, tracks: List<Track> = emptyList()): String {
        check(tracks.size <= MAX_SONGS) { FULL }
        val id = UUID.randomUUID().toString()
        remember(tracks)
        db.withTransaction {
            dao.putPlaylist(PlaylistRow(id, name.trim().take(100).ifBlank { "Untitled playlist" }, updatedAt = System.currentTimeMillis()))
            dao.replaceItems(id, tracks.map { it.id })
        }
        onChange()
        return id
    }

    private fun PlaylistRow.changed() = copy(updatedAt = maxOf(System.currentTimeMillis(), updatedAt + 1), dirty = true)

    suspend fun editPlaylist(id: String, change: (PlaylistRow) -> PlaylistRow) {
        db.withTransaction {
            val row = dao.playlist(id).first() ?: return@withTransaction
            val updated = change(row)
            check(!updated.isPublic || (updated.children.playlistIds().isEmpty() && updated.rule == null && updated.excluded == "[]")) { "Make a snapshot before sharing a linked playlist" }
            dao.putPlaylist(updated.changed())
        }
        onChange()
    }

    suspend fun setSections(id: String, expected: String?, sections: List<SmartRule>) = editPlaylist(id) { row ->
        check(!row.isPublic && row.rule == expected) { "This playlist changed. Reopen its smart sections." }
        row.copy(rule = sections.encodeSections())
    }

    suspend fun exclude(id: String, song: String, hide: Boolean) = editPlaylist(id) { row ->
        check(!row.isPublic) { "Only private playlists can hide inherited songs" }
        val excluded = row.excluded.playlistIds().toMutableSet()
        if (hide) excluded.add(song) else excluded.remove(song)
        check(!hide || excluded.size <= 500) { "Restore a hidden song before hiding another" }
        row.copy(excluded = AppJson.encodeToString(excluded.toList()))
    }

    suspend fun moveLinkUp(id: String, child: String) = editPlaylist(id) { row ->
        val links = row.children.playlistIds().toMutableList()
        val index = links.indexOf(child)
        check(index > 0) { "This link has already moved" }
        links.add(index - 1, links.removeAt(index))
        row.copy(children = AppJson.encodeToString(links))
    }

    suspend fun updateLinks(id: String, child: String, remove: Boolean) {
        db.withTransaction {
            val lists = dao.allPlaylists().filterNot { it.deleted }.associateBy { it.id }
            val parent = lists[id] ?: error("Playlist no longer available")
            val links = parent.children.playlistIds()
            val changed = if (remove) links - child else {
                check(!parent.isPublic) { "Only private playlists can include live links" }
                check(links.size < 100) { "This playlist already has 100 links" }
                check(PlaylistGraph(lists.mapValues { it.value.children.playlistIds() }).canLink(id, child)) {
                    "This link is unavailable or would create a loop"
                }
                links + child
            }
            dao.putPlaylist(parent.copy(children = AppJson.encodeToString(changed)).changed())
        }
        onChange()
    }

    suspend fun editPlaylistTracks(id: String, change: (MutableList<Track>) -> Unit) {
        db.withTransaction {
            val row = dao.playlist(id).first() ?: error("Playlist no longer available")
            val before = playlistTracksNow(id)
            val tracks = before.toMutableList().also(change)
            check(tracks.size <= maxOf(MAX_SONGS, before.size)) { FULL }
            remember(tracks)
            dao.replaceItems(id, tracks.map { it.id })
            dao.putPlaylist(row.changed())
        }
        onChange()
    }

    suspend fun addToPlaylist(id: String, tracks: List<Track>, repeats: Boolean = false, privateOnly:Boolean=false): Int {
        var added = 0
        db.withTransaction {
            val row = dao.playlist(id).first() ?: error("Playlist no longer available")
            check(!privateOnly || !row.isPublic) { "Choose a private playlist" }
            val existing = playlistTracksNow(id)
            val append = additions(existing, tracks, repeats)
            if (append.isEmpty()) return@withTransaction
            check(existing.size + append.size <= MAX_SONGS) { FULL }
            val from = (dao.lastPosition(id) ?: -1) + 1
            remember(append)
            dao.addItems(append.mapIndexed { i, t -> PlaylistItemRow(playlistId = id, trackId = t.id, position = from + i) })
            dao.putPlaylist(row.changed())
            added = append.size
        }
        if (added > 0) onChange()
        return added
    }

    /** Takes one song out of this phone's history. */
    suspend fun forgetPlays(id: String) = db.withTransaction { dao.dropPlays(id); dao.dropDetails(id) }

    /** What a deleted playlist needs to come back. */
    class Deleted internal constructor(internal val row: PlaylistRow, internal val tracks: List<String>, internal val parents: List<String>) { val name get() = row.name }

    suspend fun hasPlaylist(id: String) = dao.allPlaylists().any { it.id == id && !it.deleted }

    suspend fun restorePlaylist(old: Deleted) {
        db.withTransaction {
            val rows = dao.allPlaylists().associateBy { it.id }
            val at = maxOf(old.row.updatedAt, rows[old.row.id]?.updatedAt ?: 0L)
            dao.putPlaylist(old.row.copy(updatedAt = at).changed())
            dao.replaceItems(old.row.id, old.tracks)
            for (id in old.parents) rows[id]?.takeIf { !it.deleted && !it.isPublic && old.row.id !in it.children.playlistIds() }?.let {
                dao.putPlaylist(it.copy(children = AppJson.encodeToString(it.children.playlistIds() + old.row.id)).changed())
            }
        }
        onChange()
    }

    suspend fun deletePlaylist(id: String): Deleted? = db.withTransaction {
        val rows = dao.allPlaylists().filterNot { it.deleted }
        val before = rows.firstOrNull { it.id == id }?.let { row ->
            Deleted(row, dao.playlistTracksNow(id).tracks().map { it.id }, rows.filter { id in it.children.playlistIds() }.map { it.id })
        }
        rows.forEach { row ->
            val links = row.children.playlistIds()
            when {
                row.id == id -> dao.putPlaylist(row.copy(deleted = true, children = "[]", rule = null, excluded = "[]").changed())
                id in links -> dao.putPlaylist(row.copy(children = AppJson.encodeToString(links - id)).changed())
            }
        }
        before
    }.also { onChange() }

    // Sync and edits use direct entries only. Never flatten a private child into an upload.
    suspend fun playlistTracksNow(id: String) = dao.playlistTracksNow(id).tracks()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun playlistEntries(id: String): Flow<List<PlaylistEntry>> = dao.playlists().flatMapLatest { lists ->
        val byId = lists.associateBy { it.id }
        val graph = PlaylistGraph(lists.associate { it.id to it.children.playlistIds() }, lists.blocks())
        val ids = graph.sources(id)
        if (ids.isEmpty()) return@flatMapLatest kotlinx.coroutines.flow.flowOf(emptyList())
        val direct = combine(ids.chunked(400).map { dao.entries(it) }) { batches ->
            batches.flatMap { it }.groupBy { it.playlistId }
        }
        combine(direct, automatic) { entries, extra ->
            val manual = entries.mapValues { (_, rows) -> rows.mapNotNull { decodeTrack(it.json) } }
            val picks = ids.associateWith { source -> extra[source].orEmpty().associateBy { it.track.id } }
            val songs = picks.mapValues { (_, matches) -> matches.values.map { it.track } }
            buildList {
                graph.visit(id, manual, songs, Track::id) { source, track, smart ->
                    val pick = if (smart) picks[source]?.get(track.id) else null
                    add(PlaylistEntry(track, source, byId.getValue(source).name, smart, pick?.index, pick?.rule))
                }
            }
        }.flowOn(Dispatchers.Default)
    }

    fun audioFile(trackId: String) = File(audioDir, trackId.hashCode().toUInt().toString(16) + "-" + UUID.nameUUIDFromBytes(trackId.toByteArray()))

    suspend fun removeDownload(trackId: String) = withContext(Dispatchers.IO) {
        val saved = audioFile(trackId)
        Partial(saved).delete()
        saved.delete()
        File(saved.path + ".img").delete()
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
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var remaining = file.parentFile!!.usableSpace - 8L * 1024 * 1024
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    remaining -= n
                    if (remaining < 0) throw java.io.IOException("Not enough space to copy this song")
                    out.write(buffer, 0, n)
                }
            } }
                ?: error("Couldn't open $name")
            require(file.length() > 0)
            val tags = MediaMetadataRetriever()
            val track = try {
                tags.setDataSource(file.path)
                fun tag(key: Int) = tags.extractMetadata(key)?.trim()?.ifEmpty { null }
                require(tag(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                val art = tags.embeddedPicture?.let { bytes -> File(file.path + ".img").apply { writeBytes(bytes) }.path }
                val genre = if (Build.VERSION.SDK_INT >= 30) tag(MediaMetadataRetriever.METADATA_KEY_GENRE) else null
                val albumArtist = if (Build.VERSION.SDK_INT >= 30) tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) else null
                val composer = tag(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                val writer = tag(MediaMetadataRetriever.METADATA_KEY_WRITER)?.takeIf { it != composer }
                val date = tag(MediaMetadataRetriever.METADATA_KEY_DATE)?.takeIf { it.take(4).all(Char::isDigit) }
                val year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR)?.takeIf { it.take(4).all(Char::isDigit) }
                val number = tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                val disc = tag(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                Track(
                    trackNumber = number?.substringBefore('/')?.toIntOrNull(),
                    trackCount = number?.substringAfter('/', "")?.toIntOrNull()
                        ?: tag(MediaMetadataRetriever.METADATA_KEY_NUM_TRACKS)?.toIntOrNull()?.takeIf { it > 1 },
                    discNumber = disc?.substringBefore('/')?.toIntOrNull(),
                    discCount = disc?.substringAfter('/', "")?.toIntOrNull(),
                    id = id,
                    title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name.substringBeforeLast('.'),
                    artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Unknown artist",
                    album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    albumArtist = albumArtist,
                    durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                    art = art?.let { "file://$it" },
                    genre = genre,
                    genres = listOfNotNull(genre),
                    releaseDate = date ?: year,
                    credits = listOfNotNull(composer?.let { "Composer: $it" }, writer?.let { "Writer: $it" }),
                    canSave = true,
                )
            } finally {
                tags.release()
            }
            db.withTransaction {
                remember(listOf(track))
                dao.putDownload(DownloadRow(id, "done", 100, file.path, file.length(), System.currentTimeMillis()))
            }
            track
        } catch (e: Exception) {
            File(file.path + ".img").delete()
            file.delete()
            throw e
        }
    }

    /** Signing out of a shared phone clears the account's library. Downloads stay unless removed. */
    suspend fun clearAccountData() = db.withTransaction {
        dao.stopHistory()
        dao.dropRemotePlays()
        dao.clearSaved(); dao.clearPlaylists(); dao.clearAllItems()
    }

    /**
     * Makes the library on this phone ready for another account. Playlists get new IDs, because the old ones still belong to
     * the account they came from. Returns old ID to new, for anything that points at them.
     */
    suspend fun adoptLibrary(): Map<String, String> = db.withTransaction {
        dao.stopHistory()
        dao.dropRemotePlays()
        dao.dropRemovals()
        dao.resendSaved()
        val rows = dao.allPlaylists()
        val ids = rows.filterNot { it.deleted }.associate { it.id to UUID.randomUUID().toString() }
        for (row in rows) {
            val id = ids[row.id]
            if (id == null) dao.clearItems(row.id) else {
                dao.moveItems(row.id, id)
                dao.putPlaylist(row.copy(id = id, isPublic = false, children = AppJson.encodeToString(row.children.playlistIds().mapNotNull(ids::get))).changed())
            }
            dao.dropPlaylist(row.id)
        }
        ids
    }

    companion object {
        const val DAY = 86_400_000L
        const val MAX_SONGS = 2000
        private const val FULL = "A playlist can hold up to 2,000 direct songs"
    }
}
