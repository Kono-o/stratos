package app.stratos.play

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionError
import app.stratos.Graph
import app.stratos.data.CollectionPlayback
import app.stratos.data.Track
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun <T> List<T>.carPage(page: Int, size: Int): List<T> {
    if (page < 0 || size <= 0) return emptyList()
    val from = page.toLong() * size
    if (from >= this.size) return emptyList()
    return subList(from.toInt(), (from + size).coerceAtMost(this.size.toLong()).toInt())
}

@OptIn(UnstableApi::class)
internal open class CarLibrary(private val graph: Graph, private val scope: CoroutineScope) : MediaLibrarySession.Callback {
    private val library get() = graph.library
    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsPlayable(false).setIsBrowsable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
    private val root = folder("root", "Stratos")
    private val folders = listOf(folder("likes", "Liked songs"), folder("offline", "Offline"),
        folder("lists", "Playlists"), folder("recent", "Recently played"))

    private fun <T> async(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        val job = scope.launch {
            try { future.set(block()) }
            catch (e: Exception) { future.setException(e) }
        }
        job.invokeOnCompletion { if (it != null) future.cancel(false) }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return future
    }

    private fun Track.browserItem(source: String): MediaItem {
        val item = toMediaItem()
        return item.buildUpon().setMediaId("$source|$id").setUri(null as String?)
            .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(null)
                .build()).build()
    }

    private fun collection(source: String) = source.takeIf { it.startsWith("list:") }?.let { "playlist:" + it.removePrefix("list:") }

    private suspend fun available(items: List<Track>, source: String = ""): List<Track> {
        val settings = graph.prefs.settings.value
        val options = settings.collections[collection(source)] ?: CollectionPlayback()
        val ready = if (settings.offlineMode || options.offline) library.dao.savedAudioIds().toHashSet() else null
        return items.filter { (!options.skipExplicit || it.explicit != true) && (it.isLocal || it.id.startsWith("yt:")) && (ready == null || it.id in ready) }
    }

    private suspend fun search(query: String) = available(library.search(query.take(200)))

    /** Asked for something that isn't in the library: look it up. */
    private suspend fun online(query: String, generation: Long): List<Track> {
        if (graph.prefs.settings.value.offlineMode) return emptyList()
        val found = withTimeoutOrNull(8_000) { graph.catalog.search(query).first { it.pending == 0 } }?.tracks.orEmpty().take(20)
        if (found.isNotEmpty() && graph.prefs.privacy.canRecord(generation)) library.remember(found)
        return available(found)
    }

    private suspend fun songs(source: String): List<Track> = available(when {
        source == "likes" -> library.likes.first()
        source == "offline" -> library.discoveryPool().filter { it.offline }.map { it.track }
        source == "recent" && !graph.prefs.privacy.active -> {
            val episodes = library.dao.unfinishedEpisodes(graph.prefs.settings.value.offlineMode).first()
                .mapNotNull { app.stratos.data.decodeTrack(it.json) }
            (episodes + library.recent(50).first()).distinctBy { it.id }
        }
        source.startsWith("list:") -> library.playlistEntries(source.removePrefix("list:")).first().map { it.track }
        else -> emptyList()
    }, source)

    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: ControllerInfo, params: LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItem(root, params))

    override fun onGetChildren(session: MediaLibrarySession, browser: ControllerInfo, parentId: String, page: Int,
        pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = async {
        val items = withContext(Dispatchers.Default) {
            when (parentId) {
                "root" -> folders.filterNot { graph.prefs.privacy.active && it.mediaId == "recent" }.carPage(page, pageSize)
                "lists" -> library.playlists.first().carPage(page, pageSize).map { folder("list:${it.id}", it.name) }
                else -> songs(parentId).carPage(page, pageSize).map { it.browserItem(parentId) }
            }
        }
        LibraryResult.ofItemList(items, params)
    }

    override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = async {
        val item = withContext(Dispatchers.Default) {
            when {
                mediaId == "root" -> root
                '|' in mediaId -> {
                    val source = mediaId.substringBefore('|')
                    val id = mediaId.substringAfter('|')
                    val tracks = if (source == "search") library.discoveryPool().map { it.track } else songs(source)
                    tracks.firstOrNull { it.id == id }?.browserItem(source)
                }
                mediaId.startsWith("list:") -> library.playlists.first().find { "list:${it.id}" == mediaId }?.let { folder(mediaId, it.name) }
                else -> folders.find { it.mediaId == mediaId }
            }
        }
        if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItem(item, null)
    }

    override fun onSearch(session: MediaLibrarySession, browser: ControllerInfo, query: String, params: LibraryParams?) = async {
        val count = search(query).size
        session.notifySearchResultChanged(browser, query, count, params)
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(session: MediaLibrarySession, browser: ControllerInfo, query: String,
        page: Int, pageSize: Int, params: LibraryParams?) = async {
        LibraryResult.ofItemList(search(query).carPage(page, pageSize).map { it.browserItem("search") }, params)
    }

    override fun onSetMediaItems(mediaSession: MediaSession, controller: ControllerInfo, mediaItems: List<MediaItem>,
        startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (controller.uid == android.os.Process.myUid() && mediaItems.none { it.mediaId.contains('|') || it.requestMetadata.searchQuery != null }) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
        return async {
            val request = mediaItems.getOrNull(startIndex) ?: mediaItems.first()
            val source = if (request.requestMetadata.searchQuery.isNullOrBlank()) request.mediaId.substringBefore('|') else "search"
            val id = request.mediaId.substringAfter('|')
            val voice = request.requestMetadata.searchQuery?.trim()?.take(200)
            val generation = graph.prefs.privacy.session.value
            // "Play music", without saying what: carry on, or start with something they like.
            if (voice?.isEmpty() == true && '|' !in request.mediaId) {
                val queue = graph.player.queue.value
                if (queue.isNotEmpty()) {
                    val index = graph.player.now.value.index.coerceIn(queue.indices)
                    val at = graph.player.position.value
                    graph.player.acceptCarQueue(queue, graph.player.offlineOnly, graph.player.collection)
                    return@async MediaSession.MediaItemsWithStartPosition(queue.map { it.toMediaItem() }, index, at)
                }
                val choice = listOf("likes", "recent", "offline").firstNotNullOfOrNull { name -> songs(name).takeIf { it.isNotEmpty() } }
                    ?: throw IllegalStateException("Nothing to play yet")
                graph.player.acceptCarQueue(choice, graph.prefs.settings.value.offlineMode, null)
                return@async MediaSession.MediaItemsWithStartPosition(choice.map { it.toMediaItem() }, 0, 0)
            }
            val key = collection(source)
            val before = graph.prefs.settings.value
            val options = before.collections[key] ?: CollectionPlayback()
            val (tracks, position) = withContext(Dispatchers.Default) {
                val items = when {
                    !voice.isNullOrBlank() -> search(voice).ifEmpty { online(voice, generation.generation) }
                    source == "search" -> available(library.discoveryPool().map { it.track }.filter { it.id == id })
                    else -> songs(source)
                }
                val selected = if (voice.isNullOrBlank()) items.indexOfFirst { it.id == id } else 0
                require(selected in items.indices) { "This item is no longer available" }
                if (source == "recent" && items[selected].isEpisode) return@withContext listOf(items[selected]) to 0
                val order = QueueOrder.plan(items, if (options.linked ?: before.linkedPlayback) before.songGroups else emptyList(), false, false)
                order.map(items::get) to order.indexOf(selected)
            }
            check(graph.prefs.privacy.session.value == generation)
            val current = graph.prefs.settings.value
            check(current.offlineMode == before.offlineMode && current.collections[key] == before.collections[key]) {
                "Playback preferences changed. Select the song again."
            }
            val selected = tracks[position]
            val resume = if (selected.isEpisode && !graph.prefs.privacy.active && startPositionMs <= 0)
                library.dao.episode(selected.id)?.resumeMs ?: 0L else startPositionMs.coerceAtLeast(0)
            check(graph.prefs.privacy.session.value == generation)
            val resolved = tracks.map { it.toMediaItem() }
            graph.player.acceptCarQueue(tracks, source == "offline" || before.offlineMode || options.offline, key)
            MediaSession.MediaItemsWithStartPosition(resolved, position, resume)
        }
    }
}
