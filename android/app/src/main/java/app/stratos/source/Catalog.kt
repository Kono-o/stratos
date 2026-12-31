package app.stratos.source

import app.stratos.BuildConfig
import app.stratos.data.Album
import app.stratos.data.Artist
import app.stratos.data.Library
import app.stratos.data.Prefs
import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

class Catalog(private val library: Library, private val prefs: Prefs) {
    private val server get() = prefs.settings.value.server?.let(::MusicServer)
    private fun requireServer() = server ?: error("Connect your music server in Settings to play this")

    /** Emits as each source answers, so one slow source never holds back the others. */
    fun search(query: String): Flow<SearchResults> = channelFlow {
        val settings = prefs.settings.value
        val lock = Mutex()
        var state = SearchResults(query, library = library.search(query))
        suspend fun change(edit: (SearchResults) -> SearchResults) = lock.withLock { state = edit(state); send(state) }
        val jobs = buildList<Pair<String, suspend () -> Unit>> {
            if (settings.youtube) {
                add("YouTube" to { val t = YouTube.search(query); library.remember(t); change { it.copy(tracks = it.tracks + t) } })
                add("YouTube" to { val a = YouTube.searchAlbums(query); change { it.copy(albums = it.albums + a) } })
            }
            if (settings.audius) {
                add("Audius" to { val t = Audius.searchTracks(query); library.remember(t); change { it.copy(tracks = it.tracks + t) } })
                add("Audius" to { val a = Audius.searchArtists(query); change { it.copy(artists = it.artists + a) } })
                add("Audius" to { val a = Audius.searchAlbums(query); change { it.copy(albums = a + it.albums) } })
            }
            if (settings.archive) add("Internet Archive" to { val a = Archive.search(query); change { it.copy(albums = it.albums + a) } })
            server?.let { s ->
                add("Your server" to {
                    val f = s.search(query)
                    library.remember(f.tracks)
                    change { it.copy(tracks = f.tracks + it.tracks, albums = f.albums + it.albums, artists = f.artists + it.artists) }
                })
            }
        }
        state = state.copy(pending = jobs.size)
        send(state)
        jobs.forEach { (name, job) ->
            launch {
                val ok = attempt(job) != null
                change { it.copy(pending = it.pending - 1, failed = if (ok) it.failed else (it.failed + name).distinct()) }
            }
        }
    }

    private val shelves = ConcurrentHashMap<String, Pair<Long, Any>>()
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, load: suspend () -> T): T {
        shelves[key]?.let { (at, value) -> if (System.currentTimeMillis() - at < 30 * 60_000) return value as T }
        return load().also { shelves[key] = System.currentTimeMillis() to it }
    }

    suspend fun trending(genre: String? = null): List<Track> =
        cached("trending:$genre") { Audius.trending(genre).also { library.remember(it) } }
    suspend fun newAlbums(): List<Album> = cached("albums") { Audius.trendingAlbums() }
    suspend fun openReleases(): List<Album> = cached("open") { Archive.popular() }
    suspend fun serverAlbums(): List<Album> = server?.let { s -> cached("server") { s.newest() } }.orEmpty()

    suspend fun album(id: String): Pair<Album, List<Track>> = cached("album:$id") {
        val key = id.substringAfter(':')
        val found = when (id.substringBefore(':')) {
            "audius" -> coroutineScope {
                val tracks = async { Audius.albumTracks(key) }
                val album = Audius.album(key) ?: error("This album is no longer available")
                album to tracks.await().map { if (album.isPlaylist) it else it.copy(album = album.title, albumId = id) }
            }
            "ia" -> Archive.album(key)
            "server" -> requireServer().album(key)
            "yt" -> YouTube.album(key)
            else -> error("Unknown album")
        }
        library.remember(found.second)
        found
    }

    suspend fun artist(id: String): ArtistPage = cached("artist:$id") {
        val key = id.substringAfter(':')
        if (id.startsWith("server:")) {
            val (artist, albums) = requireServer().artist(key)
            ArtistPage(artist, emptyList(), albums)
        } else coroutineScope {
            val tracks = async { Audius.artistTracks(key) }
            val albums = async { attempt { Audius.artistAlbums(key) }.orEmpty() }
            val artist = Audius.artist(key) ?: error("This artist is no longer available")
            ArtistPage(artist, tracks.await().also { library.remember(it) }, albums.await())
        }
    }

    private data class CachedStream(val url: String, val until: Long)
    private val linkStreams = object : LinkedHashMap<String, CachedStream>(8, .75f, true) {
        override fun removeEldestEntry(entry: Map.Entry<String, CachedStream>) = size > 16
    }

    private fun rememberedLink(key: String): String? = synchronized(linkStreams) {
        val hit = linkStreams[key] ?: return null
        if (hit.until > System.currentTimeMillis()) hit.url else { linkStreams.remove(key); null }
    }

    private fun rememberLink(key: String, url: String) {
        synchronized(linkStreams) { linkStreams[key] = CachedStream(url, System.currentTimeMillis() + 10 * 60_000L) }
    }

    /** A fresh address for right now. Called when playback or a download starts. */
    suspend fun stream(trackId: String): String {
        val key = trackId.substringAfter(':')
        return when (trackId.substringBefore(':')) {
            "audius" -> Audius.streamUrl(key)
            "ia" -> Archive.streamUrl(key)
            "server" -> requireServer().streamUrl(key)
            "yt" -> YouTube.streamUrl(key)
            "link" -> rememberedLink(key) ?: resolve(key).second
            else -> error("This file is no longer on your device")
        }
    }

    /** Drops a cached stream address after it fails, so the next attempt looks it up again. */
    fun invalidate(trackId: String) {
        val key = trackId.substringAfter(':')
        when (trackId.substringBefore(':')) {
            "yt" -> YouTube.forget(key)
            "link" -> synchronized(linkStreams) { linkStreams.remove(key) }
        }
    }

    fun art(address: String?): String? =
        if (address?.startsWith("server-art:") == true) server?.coverUrl(address.substringAfter(':')) else address

    /**
     * YouTube links are read on the phone. Anything else goes to the backend, which runs yt-dlp and
     * only answers for recordings published under an open licence.
     */
    suspend fun resolve(link: String): Pair<Track, String> {
        YouTube.videoId(link)?.let { return YouTube.resolve(it) }
        if (BuildConfig.SITE_URL.isEmpty()) error("Link imports aren't set up in this build")
        val body = buildJsonObject { put("url", link) }.toString().toRequestBody("application/json".toMediaType())
        val token = prefs.session.value?.token ?: error("Sign in to add music from a link")
        val r = Http.json(Request.Builder().url("${BuildConfig.SITE_URL}/api/resolve").header("Authorization", "Bearer $token").post(body).build())
        val page = r["page"].text ?: link
        val stream = r["stream"].text ?: error("No playable audio at that link")
        rememberLink(page, stream)
        return Track(
            id = "link:$page", title = r["title"].text ?: "Untitled", artist = r["artist"].text ?: "Unknown artist",
            art = r["art"].text, durationMs = ((r["duration"].number ?: 0.0) * 1000).toLong(),
            licence = r["licence"].text, canSave = true, page = page,
        ) to stream
    }

    /** A YouTube playlist or album link, read on the phone as an album. */
    suspend fun linkAlbum(link: String): Pair<Album, List<Track>> {
        val id = YouTube.playlistId(link) ?: error("That isn't a YouTube album or playlist link")
        return album("yt:VL$id")
    }

    fun forgetServer() = shelves.keys.removeAll { "server" in it }
}

/** Runs [block], returning null on failure. Cancellation still propagates. */
suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
