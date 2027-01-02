package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.Artist
import app.stratos.data.Library
import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

data class SearchResults(
    val query: String,
    val library: List<Track> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val pending: Int = 0,
    val failed: List<String> = emptyList(),
) {
    val empty get() = library.isEmpty() && tracks.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

data class ArtistPage(val artist: Artist, val tracks: List<Track>, val albums: List<Album>)

class Catalog(private val library: Library, private val privacy: app.stratos.data.PrivateListening) {
    fun search(query: String): Flow<SearchResults> = channelFlow {
        val generation = privacy.session.value.generation
        val lock = Mutex()
        var state = SearchResults(query, library = library.search(query).filter { it.id.startsWith("yt:") || it.isLocal })
        suspend fun change(edit: (SearchResults) -> SearchResults) = lock.withLock { state = edit(state); send(state) }
        val jobs = listOf<Pair<String, suspend () -> Unit>>(
            "Songs" to { val songs = YouTube.search(query); if (privacy.canRecord(generation)) library.remember(songs); change { it.copy(tracks = songs) } },
            "Albums" to { val albums = YouTube.searchAlbums(query); change { it.copy(albums = albums + it.albums) } },
            "Playlists" to { val lists = YouTube.searchPlaylists(query); change { it.copy(albums = it.albums + lists) } },
            "Artists" to { val artists = YouTube.searchArtists(query); change { it.copy(artists = artists) } },
        )
        state = state.copy(pending = jobs.size)
        send(state)
        jobs.forEach { (name, job) ->
            launch(Dispatchers.IO) {
                val ok = attempt(job) != null
                change { it.copy(pending = it.pending - 1, failed = if (ok) it.failed else (it.failed + name).distinct()) }
            }
        }
    }

    private val shelves = ConcurrentHashMap<String, Pair<Long, Any>>()
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, load: suspend () -> T): T {
        shelves[key]?.let { (at, value) -> if (System.currentTimeMillis() - at < 30 * 60_000) return value as T }
        return withContext(Dispatchers.IO) { load() }.also {
            val now = System.currentTimeMillis()
            shelves.values.removeIf { (at) -> now - at >= 30 * 60_000 }
            shelves[key] = now to it
        }
    }

    suspend fun trending(genre: String? = null): List<Track> =
        cached("mix:$genre") { YouTube.search(genre ?: "popular songs").also { if (!privacy.active) library.remember(it) } }

    suspend fun newAlbums(): List<Album> = cached("albums") { YouTube.releases() }

    private fun musicKey(id: String): String {
        require(id.startsWith("yt:")) { "This source is retired. Search YouTube Music for this release." }
        return id.substringAfter(':')
    }

    suspend fun album(id: String): Pair<Album, List<Track>> {
        val generation = privacy.session.value.generation
        if (privacy.active) return withContext(Dispatchers.IO) { YouTube.album(musicKey(id)) }
        return cached("album:$id") {
            YouTube.album(musicKey(id)).also { if (privacy.canRecord(generation)) library.rememberAlbum(it.second) }
        }
    }

    /** An individual search result may only have an album ID. Resolve it once a second song is kept. */
    suspend fun checkAlbum(playlist: String, added: Track) {
        val release = added.albumId?.takeIf { it.startsWith("yt:MPREb_") } ?: return
        if (added.albumSlot != null || privacy.active || !added.id.startsWith("yt:")) return
        val generation = privacy.session.value.generation
        attempt {
            val needsListing = withContext(Dispatchers.Default) {
                val members = library.playlistTracksNow(playlist).filter { it.albumId == release }
                members.any { it.id != added.id } && members.any { it.id == added.id && it.albumSlot == null }
            }
            if (needsListing && privacy.canRecord(generation)) album(release)
        }
    }

    suspend fun artist(id: String) = cached("artist:$id") {
        YouTube.artist(musicKey(id)).also { if (!privacy.active) library.remember(it.tracks) }
    }

    suspend fun radio(seed: Track) = withContext(Dispatchers.IO) { YouTube.radio(seed) }

    suspend fun stream(trackId: String) = YouTube.streamUrl(musicKey(trackId))

    fun invalidate(trackId: String) {
        if (trackId.startsWith("yt:")) YouTube.forget(musicKey(trackId))
    }

    fun art(address: String?) = address?.takeUnless { it.startsWith("server-art:") }

    suspend fun resolve(link: String) =
        YouTube.resolve(YouTube.videoId(link) ?: error("Paste a YouTube Music song link"))

    /** A YouTube playlist or album link, read on the phone as an album. */
    suspend fun linkAlbum(link: String): Pair<Album, List<Track>> {
        val key = YouTube.albumKey(link) ?: error("That isn't a YouTube album or playlist link")
        return album("yt:$key")
    }

}

/** Runs [block], returning null on failure. Cancellation still propagates. */
suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
