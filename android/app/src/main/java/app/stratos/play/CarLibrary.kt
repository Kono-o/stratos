package app.stratos.play

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionError
import app.stratos.Graph
import app.stratos.R
import app.stratos.data.CollectionPlayback
import app.stratos.data.Track
import app.stratos.data.inAlbum
import app.stratos.source.attempt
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

/** Stands in for a song: play the whole list, shuffled. */
private const val ALL = "*"

@OptIn(UnstableApi::class)
internal open class CarLibrary(private val context: Context, private val graph: Graph, private val scope: CoroutineScope) : MediaLibrarySession.Callback {
    private val library get() = graph.library

    /** [grid] shows what's inside as covers. [group] puts neighbours with the same one under a heading. */
    private fun style(grid: Boolean = false, group: String? = null) = Bundle().apply {
        val look = if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, look)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
    }
    private fun icon(@DrawableRes id: Int) = Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE).authority(context.packageName)
        .appendPath(context.resources.getResourceTypeName(id)).appendPath(context.resources.getResourceEntryName(id)).build()
    private fun folder(id: String, title: String, art: Uri? = null, detail: String? = null, grid: Boolean = false) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setSubtitle(detail).setArtworkUri(art).setIsPlayable(false).setIsBrowsable(true)
            .setExtras(style(grid)).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
    private val root = folder("root", "Stratos")
    // Android Auto shows four tabs at most.
    private val tabs by lazy { listOf(folder("home", "Home", icon(R.drawable.ic_home)), folder("likes", "Liked", icon(R.drawable.ic_favorite_fill)),
        folder("lists", "Playlists", icon(R.drawable.ic_queue_music), grid = true), folder("more", "Library", icon(R.drawable.ic_library_music))) }
    private val shelves by lazy { listOf(folder("offline", "Offline songs", icon(R.drawable.ic_download_done)),
        folder("albums", "Albums", icon(R.drawable.ic_album), grid = true), folder("artists", "Artists", icon(R.drawable.ic_person), grid = true),
        folder("recent", "Recently played", icon(R.drawable.ic_history))) }

    private fun shown(items: List<MediaItem>) = items.filterNot { graph.prefs.privacy.active && it.mediaId == "recent" }
    private fun shuffle(source: String, title: String, group: String? = null) = MediaItem.Builder().setMediaId("$source|$ALL").setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtworkUri(icon(R.drawable.ic_shuffle)).setIsPlayable(true).setIsBrowsable(false)
            .setExtras(style(group = group)).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()

    private val signIn = SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, "Open Stratos on your phone to sign in")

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

    private fun Track.browserItem(source: String, group: String? = null): MediaItem {
        val item = toMediaItem()
        return item.buildUpon().setMediaId("$source|$id").setUri(null as String?)
            .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(ArtProvider.of(art)).setExtras(style(group = group)).build()).build()
    }

    private fun collection(source: String) = when {
        source.startsWith("list:") -> "playlist:" + source.removePrefix("list:")
        source.startsWith("album:") -> source
        else -> null
    }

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
        source.startsWith("album:") -> source.removePrefix("album:").let { id ->
            fetch { graph.catalog.album(id).second } ?: saved { it.inAlbum(id) ?: it.takeIf { t -> t.albumId == id } }.sortedBy { it.trackNumber }
        }
        source.startsWith("artist:") -> source.removePrefix("artist:").let { id ->
            fetch { graph.catalog.artist(id).tracks } ?: saved { it.takeIf { t -> t.artistId == id } }
        }
        else -> emptyList()
    }, source)

    /** Looked up online, without keeping the car waiting for a poor connection. */
    private suspend fun fetch(block: suspend () -> List<Track>): List<Track>? =
        if (graph.prefs.settings.value.offlineMode) null else withTimeoutOrNull(8_000) { attempt(block) }?.takeIf { it.isNotEmpty() }
    private suspend fun saved(pick: (Track) -> Track?) = library.discoveryPool().filter { it.offline }.mapNotNull { pick(it.track) }

    private suspend fun home(): List<MediaItem> = buildList {
        val start = "Start listening"
        if (songs("likes").size > 1) add(shuffle("likes", "Shuffle liked songs", start))
        if (songs("offline").size > 1) add(shuffle("offline", "Shuffle offline songs", start))
        songs("recent").mapTo(this) { it.browserItem("recent", "Recently played") }
    }

    private suspend fun children(parent: String): List<MediaItem> = when (parent) {
        "root" -> tabs
        "home" -> home()
        "more" -> shown(shelves)
        "lists" -> library.playlists.first().map { folder("list:${it.id}", it.name, ArtProvider.of(it.covers.firstOrNull()) ?: icon(R.drawable.ic_queue_music), count(it.count)) }
        "albums" -> library.albums.first().map { folder("album:${it.id}", it.title, ArtProvider.of(it.art) ?: icon(R.drawable.ic_album), it.artist) }
        "artists" -> library.artists.first().map { folder("artist:${it.id}", it.name, ArtProvider.of(it.art) ?: icon(R.drawable.ic_person)) }
        else -> songs(parent).let { all -> (if (all.size > 1 && parent != "recent") listOf(shuffle(parent, "Shuffle all")) else emptyList()) + all.map { it.browserItem(parent) } }
    }
    private fun count(songs: Int) = if (songs == 1) "1 song" else "$songs songs"

    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: ControllerInfo, params: LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setRecent(params?.isRecent == true).setExtras(style()).build()))

    override fun onGetChildren(session: MediaLibrarySession, browser: ControllerInfo, parentId: String, page: Int,
        pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = async {
        // The tabs still show, so the car has somewhere to put the message.
        if (graph.needsAccount && parentId != "root") return@async LibraryResult.ofError(signIn)
        LibraryResult.ofItemList(withContext(Dispatchers.Default) { children(parentId).carPage(page, pageSize) }, params)
    }

    override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = async {
        if (graph.needsAccount && mediaId != "root") return@async LibraryResult.ofError(signIn)
        val item = withContext(Dispatchers.Default) {
            when {
                mediaId == "root" -> root
                mediaId.endsWith("|$ALL") -> shuffle(mediaId.substringBefore('|'), "Shuffle all")
                '|' in mediaId -> {
                    val source = mediaId.substringBefore('|')
                    val id = mediaId.substringAfter('|')
                    val tracks = if (source == "search") library.discoveryPool().map { it.track } else songs(source)
                    tracks.firstOrNull { it.id == id }?.browserItem(source)
                }
                mediaId.startsWith("list:") -> children("lists").find { it.mediaId == mediaId }
                mediaId.startsWith("album:") -> children("albums").find { it.mediaId == mediaId }
                mediaId.startsWith("artist:") -> children("artists").find { it.mediaId == mediaId }
                else -> (tabs + shown(shelves)).find { it.mediaId == mediaId }
            }
        }
        if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItem(item, null)
    }

    override fun onSearch(session: MediaLibrarySession, browser: ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = async {
        if (graph.needsAccount) return@async LibraryResult.ofError(signIn)
        val count = search(query).size
        session.notifySearchResultChanged(browser, query, count, params)
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(session: MediaLibrarySession, browser: ControllerInfo, query: String,
        page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = async {
        if (graph.needsAccount) return@async LibraryResult.ofError(signIn)
        LibraryResult.ofItemList(search(query).carPage(page, pageSize).map { it.browserItem("search") }, params)
    }

    override fun onSetMediaItems(mediaSession: MediaSession, controller: ControllerInfo, mediaItems: List<MediaItem>,
        startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (controller.uid == android.os.Process.myUid() && mediaItems.none { it.mediaId.contains('|') || it.requestMetadata.searchQuery != null }) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
        return async {
            check(!graph.needsAccount) { signIn.message }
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
            val shuffled = id == ALL && voice.isNullOrBlank()
            var ranks: List<Int>? = null
            val (tracks, position) = withContext(Dispatchers.Default) {
                val items = when {
                    !voice.isNullOrBlank() -> search(voice).ifEmpty { online(voice, generation.generation) }
                    source == "search" -> available(library.discoveryPool().map { it.track }.filter { it.id == id })
                    else -> songs(source)
                }
                if (shuffled) {
                    require(items.isNotEmpty()) { "Nothing to play here yet" }
                    val groups = if (options.linked ?: before.linkedPlayback) before.songGroups else emptyList()
                    val order = QueueOrder.plan(items, groups, true, options.balanced(before.balancedShuffle), spacing = before.artistSpacing)
                    ranks = order
                    return@withContext order.map(items::get) to 0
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
            graph.player.acceptCarQueue(tracks, source == "offline" || before.offlineMode || options.offline, key, ranks)
            MediaSession.MediaItemsWithStartPosition(resolved, position, resume)
        }
    }
}
