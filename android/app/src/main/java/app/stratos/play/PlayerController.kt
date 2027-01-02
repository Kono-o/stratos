package app.stratos.play

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.stratos.StratosApp
import app.stratos.cloud.Room
import app.stratos.cloud.compensate
import app.stratos.cloud.pollDelay
import app.stratos.source.HttpError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import app.stratos.data.Library
import app.stratos.data.Pick
import app.stratos.data.DiscoveryMode
import app.stratos.data.listeningStats
import app.stratos.data.discover
import app.stratos.data.artistKey
import app.stratos.data.Prefs
import app.stratos.data.Track
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerState(
    val track: Track? = null,
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    /** On the clock that keeps counting while the phone sleeps, so changing the time of day can't move it. */
    val sleepAt: Long? = null,
    /** Stop when this song ends, instead of at a time. */
    val sleepAtEnd: Boolean = false,
)

internal suspend fun nextSaved(tracks:List<Track>,current:Int,saved:suspend (List<String>)->List<String>):Int? {
    if(current !in tracks.indices) return null
    var start=current+1
    while(start<tracks.size) {
        val end=minOf(start+400,tracks.size)
        val candidates=tracks.subList(start,end).map { it.id }.filterNot { it==tracks[current].id }
        val available=if(candidates.isEmpty()) emptySet() else saved(candidates).toHashSet()
        for(i in start until end) if(tracks[i].id in available) return i
        start=end
    }
    return null
}

const val TAPE = 120

/** The app's side of the playback session. The queue here mirrors the player's, item for item. */
enum class QueueSource(val label:String) {
    LIBRARY("Match this song"), EXPLORE("Unplayed artists and songs"), REVISIT("Forgotten favorites"), RADIO("YouTube Music radio")
}

class PlayerController(private val context: Context, private val scope: CoroutineScope, private val library: Library, private val prefs: Prefs, private val notify: (String) -> Unit) {
    private var controller: MediaController? = null
    private var waiting = mutableListOf<(MediaController) -> Unit>()

    private val saved = prefs.queue
    @Volatile internal var offlineOnly = saved?.offlineOnly == true
        private set
    // Materialize the order so Media3, the visible queue and lock-screen controls agree.
    internal var originalPositions = saved?.originalPositions?.takeIf { it.size == saved.tracks.size }
        private set
    private val pinned = MutableStateFlow(saved?.let { q -> q.pins.filter { it in q.tracks.indices }.toSet() }.orEmpty())
    val pins: StateFlow<Set<Int>> = pinned
    private val undo = QueueUndo()
    private val undoState = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = undoState
    private var dragging = false
    private var saveJob: kotlinx.coroutines.Job? = null
    private var queueVersion = 0L
    val pickReasons=MutableStateFlow<Map<String,String>>(emptyMap())
    internal var collection: String? = saved?.collection
        private set
    internal val links get() = prefs.settings.value.run {
        if (collections[collection]?.linked ?: linkedPlayback) songGroups else emptyList()
    }
    private var playRequest: kotlinx.coroutines.Job? = null
    val signal = MutableStateFlow("")
    val queue = MutableStateFlow(saved?.tracks.orEmpty())
    private val state = MutableStateFlow(PlayerState(shuffle = originalPositions != null, track = saved?.tracks?.getOrNull(saved.index), index = saved?.index ?: 0, durationMs = saved?.tracks?.getOrNull(saved.index)?.durationMs ?: 0))
    val now: StateFlow<PlayerState> = state
    private val positionState = MutableStateFlow(saved?.positionMs ?: 0L)
    val position: StateFlow<Long> = positionState
    private var failures = 0
    private var retryId: String? = null
    private var steadySince = 0L

    private var connecting = false
    /** Safe to call at any time. A session that failed to start, or went away, is opened again. */
    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val gone = object : MediaController.Listener {
            override fun onDisconnected(old: MediaController) {
                if (controller !== old) return
                controller = null
                state.update { it.copy(playing = false, buffering = false) }
            }
        }
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).setListener(gone).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull()
            val actions = waiting.toList()
            waiting.clear()
            if (c == null) {
                if (actions.isNotEmpty()) notify("Couldn't start the player. Try again.")
                return@addListener
            }
            controller = c
            c.addListener(listener)
            read(c)
            actions.forEach { it(c) }
        }, MoreExecutors.directExecutor())
        if (ticker == null) ticker = scope.launch(Dispatchers.Main) {
            // Positions only move while something plays. Everything else arrives as an event.
            state.map { it.playing || it.sleepAt != null }.distinctUntilChanged().collectLatest { active ->
                while (active) {
                    tick()
                    delay(if (positionState.subscriptionCount.value > 0) 250 else 1000)
                }
            }
        }
    }
    private var ticker: kotlinx.coroutines.Job? = null

    private fun tick() {
        controller?.let { c ->
            if (c.mediaItemCount > 0) positionState.value = c.currentPosition.coerceAtLeast(0)
            if (c.isPlaying) {
                trace()
                val now = SystemClock.elapsedRealtime()
                // Only real progress clears a failure. A damaged file plays for an instant on every retry.
                if (steadySince == 0L) steadySince = now
                else if (now - steadySince > 5000) { failures = 0; retryId = null }
            } else steadySince = 0L
        }
        state.value.sleepAt?.let { if (SystemClock.elapsedRealtime() >= it) { controller?.pause(); setSleep(null) } }
    }

    /** Loudness along the current track, filled in as it's heard. Zero means not heard yet. */
    val tape = MutableStateFlow(FloatArray(TAPE))
    private val tapes = object : LinkedHashMap<String, FloatArray>(16, .75f, true) { override fun removeEldestEntry(e: Map.Entry<String, FloatArray>) = size > 40 }
    private val heard = FloatArray(Scope.BANDS)
    private fun trace() {
        val now = state.value
        val id = now.track?.id ?: return
        val level = Scope.read(heard)
        if (now.durationMs <= 0) return
        val old = tapes[id] ?: FloatArray(TAPE)
        val i = (positionState.value * TAPE / now.durationMs).toInt().coerceIn(0, TAPE - 1)
        if (level <= old[i] && tape.value === old) return
        // A fresh copy, so anything drawing it knows it changed.
        tapes[id] = old.copyOf().also { it[i] = maxOf(it[i], level, .04f) }
        tape.value = tapes.getValue(id)
    }

    private fun session(action: (MediaController) -> Unit) {
        val c = controller
        if (c != null) action(c) else { waiting.add(action); connect() }
    }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady:Boolean, reason:Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) setSleep(null)
            val room = following.value ?: return
            if (!playWhenReady && room.playing && collection=="room:${room.id}") leaveRoom(room.id)
        }
        override fun onEvents(player: Player, events: Player.Events) = read(player)
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            // New details for the song that's playing arrive this way too. That isn't a new song.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && item != null && item.mediaId == state.value.track?.id) return
            resetUndo()
            positionState.value = controller?.currentPosition?.coerceAtLeast(0) ?: 0; tape.value = tapes[item?.mediaId] ?: FloatArray(TAPE)
            if (item?.mediaId != retryId) retryId = null
            extendIfNeeded()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if(isPlaying) extendIfNeeded()
        }
        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            steadySince = 0
            // Nobody is listening, so leave it be. Pressing play tries again and reports what happens.
            if (!c.playWhenReady) return
            val id = c.currentMediaItem?.mediaId ?: state.value.track?.id
            val title = state.value.track?.title ?: "this track"
            val index=c.currentMediaItemIndex
            val settings=prefs.settings.value
            val networkError=error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            if(settings.savedFallback && (settings.offlineMode || networkError) && !offlineOnly &&
                following.value==null && c.playWhenReady && index>=0 && failures<2) {
                val snapshot=queue.value
                scope.launch(Dispatchers.Main) {
                    val next=nextSaved(snapshot,index) { library.dao.savedIds(it) }
                    if(controller!==c || c.currentMediaItemIndex!=index ||
                        c.currentMediaItem?.mediaId!=id || !c.playWhenReady || c.playerError==null ||
                        following.value!=null || !prefs.settings.value.savedFallback) return@launch
                    if(next==null || next>=c.mediaItemCount || c.getMediaItemAt(next).mediaId!=snapshot[next].id) {
                        c.pause()
                        notify("No saved music left in this queue.")
                    } else {
                        failures++
                        notify("Continuing with saved music.")
                        c.seekToDefaultPosition(next)
                        c.prepare()
                    }
                }
                return
            }
            if (settings.offlineMode && !offlineOnly) {
                c.pause()
                notify("Offline mode is on. Choose a saved song.")
                return
            }
            // Stream addresses expire or get refused. Drop the saved one and give the same track a
            // second chance with a fresh lookup before treating it as a bad track.
            if (!offlineOnly && !settings.offlineMode && id != null && !id.startsWith("local:") && retryId != id) {
                val resume=c.currentPosition.coerceAtLeast(0)
                retryId = id
                try { StratosApp.graph.catalog.invalidate(id) } catch (_: Exception) { /* best effort; the retry still re-prepares */ }
                scope.launch(Dispatchers.Main) {
                    delay(500)
                    val player = controller ?: return@launch
                    // The queue may be edited meanwhile. What matters is that this song is still the one waiting.
                    if (player !== c || player.currentMediaItem?.mediaId != id || !player.playWhenReady ||
                        player.playerError == null || prefs.settings.value.offlineMode) return@launch
                    player.seekTo(resume)
                    player.prepare()
                }
                return
            }
            retryId = null
            // Move past one bad track, but stop if several fail in a row: that's usually the connection.
            if (++failures < 3 && c.hasNextMediaItem()) {
                notify("Couldn't play $title. Skipping to the next track.")
                c.seekToNextMediaItem(); c.prepare()
            } else {
                notify(if (offlineOnly) "Offline copy unavailable for $title" else "Couldn't play $title. Check your connection and try again.")
                failures = 0
            }
        }
    }

    private fun read(p: Player) {
        if (p.playbackState == Player.STATE_ENDED && state.value.sleepAtEnd) setSleep(null)
        if (p.mediaItemCount > 0) positionState.value = p.currentPosition.coerceAtLeast(0)
        val track = queue.value.getOrNull(p.currentMediaItemIndex)?.takeIf { it.id == p.currentMediaItem?.mediaId }
            ?: queue.value.firstOrNull { it.id == p.currentMediaItem?.mediaId }
        state.update {
            it.copy(
                track = track, index = p.currentMediaItemIndex, playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE,
                buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady, shuffle = originalPositions != null || p.shuffleModeEnabled, repeat = p.repeatMode,
                durationMs = p.duration.takeIf { d -> d > 0 } ?: track?.durationMs ?: 0,
            )
        }
    }

    internal fun stopStreaming() {
        following.value?.let { leaveRoom(it.id) }
        playRequest?.cancel()
        if (!offlineOnly && state.value.track?.isLocal == false) controller?.pause()
    }

    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false, offline: Boolean = false, collectionId: String? = null, playAll: Boolean = false, startMs: Long = 0) {
        if (tracks.isEmpty()) return
        following.value?.let { leaveRoom(it.id) }
        val request = prefs.privacy.session.value
        playRequest?.cancel()
        playRequest = scope.launch(Dispatchers.Main) {
            val settings = prefs.settings.value
            val options = settings.collections[collectionId] ?: app.stratos.data.CollectionPlayback()
            val groups = if (options.linked ?: settings.linkedPlayback) settings.songGroups else emptyList()
            val savedOnly = offline || settings.offlineMode || options.offline
            val shuffled = shuffle || (playAll && options.order != app.stratos.data.CollectionOrder.IN_ORDER)
            val selected = if (savedOnly || options.skipExplicit) kotlinx.coroutines.withContext(Dispatchers.Default) {
                options.eligible(tracks, if (savedOnly) library.dao.savedAudioIds().toHashSet() else null)
            } else null
            val startAt = if (playAll || shuffled) 0 else selected?.indexOf(index) ?: index
            if (selected?.isEmpty() == true || startAt !in tracks.indices) {
                notify(if (options.skipExplicit) "No matching song under these playback preferences" else "This song isn’t available offline")
                return@launch
            }
            val available = selected?.map(tracks::get) ?: tracks
            val priority=if(shuffled && settings.shufflePriority!=0 && !request.active) {
                kotlinx.coroutines.withContext(Dispatchers.Default) {
                    val history=library.dao.playCounts().first().associateBy { it.trackId }
                    val cutoff=System.currentTimeMillis()-30*Library.DAY
                    available.mapNotNullTo(hashSetOf()) { t ->
                        val last=history[t.id]?.latest
                        t.id.takeIf { if(settings.shufflePriority==1) last==null else last!=null && last<cutoff }
                    }
                }
            } else emptySet()
            val order = kotlinx.coroutines.withContext(Dispatchers.Default) {
                if (prefs.privacy.canRecord(request.generation)) library.remember(available)
                QueueOrder.plan(available, groups, shuffled, options.balanced(settings.balancedShuffle), spacing = settings.artistSpacing,priority=priority)
            }
            val ordered = order.map(available::get)
            val start = if (shuffled || playAll) 0 else order.indexOf(startAt).coerceAtLeast(0)
            val episode = ordered[start]
            val resume = if (startMs > 0) startMs else if (episode.isEpisode && !request.active) library.dao.episode(episode.id)?.resumeMs ?: 0L else 0L
            if (prefs.privacy.session.value != request) return@launch
            session { c ->
                saveJob?.cancel()
                val arranged = undo.available || pinned.value.any { it > c.currentMediaItemIndex }
                keepQueue(c)
                resetUndo()
                if (arranged && replaced != null) StratosApp.graph.say("Your queue was replaced", "Undo") { undoQueueEdit() }
                pickReasons.value=priority.associateWith { if(settings.shufflePriority==1) "Unplayed" else "Last heard over 30 days ago" }
                queueVersion++
                collection = collectionId
                offlineOnly = savedOnly
                pinned.value = emptySet()
                prefs.privacy.startedQueue(request)
                originalPositions = order.takeIf { shuffled }
                queue.value = ordered
                c.shuffleModeEnabled = false
                c.setMediaItems(ordered.map { it.toMediaItem() }, start, resume)
                c.prepare(); c.play()
                read(c)
            }
        }
    }

    suspend fun sendQueue() {
        val c=controller ?: error("Player unavailable")
        val before=snapshot(c) ?: error("Start playback first")
        check(following.value==null) { "Leave the listening party before sending your queue" }
        val version=queueVersion
        val transfer=app.stratos.cloud.TransferQueue.capture(before.tracks,before.current,c.currentPosition,before.pins,c.playWhenReady,c.repeatMode,before.ranks)
        StratosApp.graph.cloud.sendQueue(transfer)
        if(version==queueVersion && snapshot(c)==before && transfer.playing && prefs.privacy.canSaveQueue()) c.pause()
    }

    suspend fun receiveQueue(transfer:app.stratos.cloud.Handoff) {
        val c=controller ?: error("Player unavailable")
        val user=prefs.session.value?.token ?: error("Sign in first")
        val version=queueVersion
        val privacy=prefs.privacy.session.value
        val data=transfer.data
        val tracks=data.tracks.map { it.track() }
        val existing=tracks.map { it.id }.distinct().chunked(300).flatMap { library.dao.trackRows(it) }
            .mapNotNull { app.stratos.data.decodeTrack(it.json) }.associateBy { it.id }
        val restored=tracks.map { t -> existing[t.id]?.takeIf { it.isEpisode==t.isEpisode } ?: t }
        fun valid()=version==queueVersion && controller===c && prefs.session.value?.token==user &&
            !prefs.settings.value.offlineMode && prefs.privacy.canRecord(privacy.generation)
        check(valid()) { "Playback changed. Try again." }
        StratosApp.graph.cloud.claimQueue(transfer)
        check(valid()) { "Playback changed during handoff. Send the queue again." }
        acceptCarQueue(restored,false,null)
        pinned.value=data.pins
        originalPositions=data.ranks
        c.repeatMode=data.repeat
        c.shuffleModeEnabled=false
        c.setMediaItems(restored.map { it.toMediaItem() },data.index,data.positionMs)
        c.prepare()
        c.playWhenReady=data.playing
        read(c)
        scope.launch { if(prefs.privacy.canRecord(privacy.generation)) library.remember(restored) }
    }

    internal fun acceptCarQueue(tracks: List<Track>, offline: Boolean, collectionId: String?, ranks: List<Int>? = null) {
        following.value?.let { if (collectionId!="room:${it.id}") leaveRoom(it.id) }
        playRequest?.cancel()
        saveJob?.cancel()
        controller?.let(::keepQueue)
        resetUndo()
        pickReasons.value=emptyMap()
        queueVersion++
        collection = collectionId
        offlineOnly = offline
        pinned.value = emptySet()
        prefs.privacy.startedQueue(prefs.privacy.session.value)
        originalPositions = ranks
        queue.value = tracks
    }

    private val following = MutableStateFlow<Room?>(null)
    val joinedRoom: StateFlow<Room?> = following
    private var partyJob: kotlinx.coroutines.Job? = null

    internal fun leaveRoom(id:String) {
        if (following.value?.id!=id) return
        if(prefs.interruptedRoom==id) prefs.interruptedRoom=null
        following.value=null
        partyJob?.cancel()
        partyJob=null
        if(collection=="room:$id") controller?.pause()
    }

    // Only an explicit join may start playback. Keep one poller across screen changes.
    internal fun joinRoom(room:Room) {
        val token=prefs.session.value?.token ?: return
        if (!room.live || !room.accepted || prefs.privacy.active || prefs.settings.value.offlineMode) return
        following.value?.let { leaveRoom(it.id) }
        prefs.interruptedRoom=room.id
        following.value=room
        partyJob=scope.launch(Dispatchers.Main) {
            val guard=launch {
                combine(prefs.session,prefs.settings,prefs.privacy.session) { user, settings, privacy ->
                    user?.token!=token || settings.offlineMode || privacy.active
                }.first { it }
                leaveRoom(room.id)
            }
            var retries=0
            var idleSince=android.os.SystemClock.elapsedRealtime()
            try {
                while(following.value?.id==room.id && prefs.session.value?.token==token) {
                    try {
                        val requested=android.os.SystemClock.elapsedRealtime()
                        val next=StratosApp.graph.cloud.room(room.id)
                        if(following.value?.id!=room.id || prefs.session.value?.token!=token || !next.accepted) break
                        val time=android.os.SystemClock.elapsedRealtime()
                        if(next.playing) idleSince=time
                        else if(time-idleSince>=300000L) { notify("Left idle listening room"); break }
                        following.value=next
                        followRoom(next.compensate(time-requested))
                        retries=0
                        delay(next.pollDelay())
                    } catch(e:CancellationException) { throw e }
                    catch(e:java.io.IOException) {
                        if((e is HttpError && e.code in listOf(401,403,404)) || ++retries>4) {
                            notify("Lost connection to the listening room")
                            break
                        }
                        delay(1000L shl retries)
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { notify("Couldn’t continue room playback") }
            finally {
                guard.cancel()
                if(partyJob===coroutineContext[kotlinx.coroutines.Job]) leaveRoom(room.id)
            }
        }
    }

    private fun followRoom(room: app.stratos.cloud.Room) {
        if (!room.live || !room.accepted || prefs.privacy.active || prefs.settings.value.offlineMode) return
        val selected = room.tracks.firstOrNull { it.id == room.current }
        if (selected == null && collection != "room:${room.id}") return
        val generation = prefs.privacy.session.value
        val account = prefs.session.value?.handle ?: return
        if (account != room.owner && account != room.guest && room.members.none { it.handle==account && it.accepted }) return
        val c = controller ?: return
        if (selected == null) { c.pause(); return }
        val key = "room:${room.id}"
        if (collection != key || c.currentMediaItem?.mediaId != selected.id) {
            val tracks = listOf(selected.track())
            acceptCarQueue(tracks, false, key)
            scope.launch { if (prefs.privacy.canRecord(generation.generation)) library.remember(tracks) }
            c.repeatMode = Player.REPEAT_MODE_OFF
            c.setMediaItem(tracks.single().toMediaItem(),room.position)
            c.prepare()
        } else if (c.playbackState != Player.STATE_BUFFERING && kotlin.math.abs(c.currentPosition-room.position) > 650) c.seekTo(room.position)
        c.playWhenReady = room.playing
    }

    fun chooseOutput() {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 34 && android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher()) return
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { notify("Open your phone’s sound settings to choose an output") }
    }

    /** Signing out ends what was playing. It stays in the queue for whoever signs in and keeps the library. */
    fun halt() {
        following.value?.let { leaveRoom(it.id) }
        playRequest?.cancel()
        scope.launch(Dispatchers.Main) { controller?.run { pause(); stop() } }
    }

    fun playNext(track: Track) = insert(listOf(track), true)
    fun enqueue(tracks: List<Track>) = insert(tracks, false)
    private fun insert(tracks: List<Track>, next: Boolean) {
        if (tracks.isEmpty()) return
        if (queue.value.isEmpty()) return play(tracks)
        val version = queueVersion
        scope.launch(Dispatchers.Main) {
            val streamed = (offlineOnly || prefs.settings.value.offlineMode) && tracks.any { library.dao.download(it.id)?.state != "done" }
            if (streamed && prefs.settings.value.offlineMode) {
                notify("Offline mode is on, and this isn't saved on your phone.")
                return@launch
            }
            if (!prefs.privacy.active) library.remember(tracks)
            session { c ->
                if (version != queueVersion) return@session
                val before = snapshot(c) ?: return@session
                // Asking for a song that isn't saved means streaming it, even in a queue that started offline.
                if (streamed) offlineOnly = false
                val at = if (next) QueueOrder.afterGroup(before.tracks, before.current, links) else before.tracks.size
                val additions = QueueOrder.plan(tracks, links, false, false).map(tracks::get)
                applyEdit(c, before, before.insert(at, additions, next)) {
                    c.addMediaItems(at, additions.map { it.toMediaItem() })
                }
            }
        }
    }

    /** Replaces the queued copy of a track after its details were enriched, so the player shows them too. */
    fun updateTrack(track: Track) {
        if (queue.value.none { it.id == track.id }) return
        queue.update { list -> list.map { if (it.id == track.id) track else it } }
        state.update { if (it.track?.id == track.id) it.copy(track = track) else it }
        refreshed.tryEmit(track)
    }
    /** Songs whose details changed, for the service to show on the lock screen too. */
    internal val refreshed = MutableSharedFlow<Track>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun resetUndo() {
        undo.clear()
        offerUndo()
        dragging = false
    }

    /** The queue before this one, so starting something new never throws away one you put together. */
    private var replaced: app.stratos.data.SavedQueue? = null
    private fun offerUndo() { undoState.value = undo.available || replaced != null }
    fun forgetQueues() { replaced = null; resetUndo() }
    private fun keepQueue(c: MediaController) {
        if (collection?.startsWith("room:") == true) return
        val old = snapshot(c) ?: return
        replaced = app.stratos.data.SavedQueue(old.tracks, old.current, c.currentPosition.coerceAtLeast(0), old.ranks, old.pins, offlineOnly, collection)
    }
    private fun bringBack(c: MediaController) {
        val old = replaced ?: return
        following.value?.let { leaveRoom(it.id) }
        playRequest?.cancel(); saveJob?.cancel()
        replaced = null
        resetUndo()
        pickReasons.value = emptyMap()
        queueVersion++
        collection = old.collection
        offlineOnly = old.offlineOnly
        pinned.value = old.pins
        originalPositions = old.originalPositions
        prefs.privacy.startedQueue(prefs.privacy.session.value)
        queue.value = old.tracks
        c.setMediaItems(old.tracks.map { it.toMediaItem() }, old.index, old.positionMs)
        c.prepare()
        read(c)
        notify("Previous queue restored")
    }

    private fun snapshot(c: MediaController): QueueEdit? {
        val tracks = queue.value
        val index = c.currentMediaItemIndex
        if (tracks.size != c.mediaItemCount || index !in tracks.indices || tracks[index].id != c.currentMediaItem?.mediaId) return null
        return QueueEdit(tracks, index, originalPositions, pinned.value)
    }

    private fun applyEdit(
        c: MediaController, before: QueueEdit, after: QueueEdit, remember: Boolean = true,
        send: (() -> Unit)? = null,
    ) {
        if (after == before) return
        if (remember) undo.push(before)
        offerUndo()
        originalPositions = after.ranks
        pinned.value = after.pins
        queue.value = after.tracks
        if (send != null) send() else {
            // Keep the playing MediaItem in place, including its decoder and position.
            val oldTail = before.tracks.drop(before.current + 1)
            val newTail = after.tracks.drop(after.current + 1)
            if (oldTail != newTail) c.replaceMediaItems(before.current + 1, before.tracks.size, newTail.map { it.toMediaItem() })
            val prefix = after.tracks.take(after.current)
            if (before.tracks.take(before.current) != prefix) {
                c.replaceMediaItems(0, before.current, prefix.map { it.toMediaItem() })
            }
        }
        read(c)
        // Coalesce drag events. The service also checkpoints during playback and on pause.
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.Main) {
            delay(250)
            val q = snapshot(c) ?: return@launch
            prefs.queue = app.stratos.data.SavedQueue(q.tracks, q.current, c.currentPosition.coerceAtLeast(0), q.ranks, q.pins, offlineOnly, collection)
        }
    }

    private var extendedAt:Pair<Long,Int>?=null
    private fun canExtend(c:MediaController)=prefs.settings.value.autoQueue && !prefs.privacy.active &&
        prefs.privacy.canSaveQueue() && following.value==null && c.repeatMode==Player.REPEAT_MODE_OFF &&
        collection?.startsWith("album:")!=true && collection?.startsWith("room:")!=true &&
        c.isPlaying && c.mediaItemCount in 1..1992 && c.mediaItemCount-c.currentMediaItemIndex<=3 &&
        queue.value.getOrNull(c.currentMediaItemIndex)?.isEpisode==false

    private fun extendIfNeeded() {
        val c=controller ?: return
        if(!canExtend(c)) return
        val key=queueVersion to c.currentMediaItemIndex
        if(extendedAt==key) return
        extendedAt=key
        scope.launch(Dispatchers.Main) {
            if(!canExtend(c) || extendedAt!=key) return@launch
            try { refreshUpcoming(extend=true) }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { /* A missing suggestion must never interrupt the active track. */ }
        }
    }

    suspend fun refreshUpcoming(source:QueueSource=QueueSource.LIBRARY,extend:Boolean=false) {
        val c=controller ?: return
        val before=snapshot(c) ?: return
        val token=queueVersion
        val settings=prefs.settings.value
        val options=settings.collections[collection]
        val local=offlineOnly || settings.offlineMode || prefs.privacy.active
        val groups=links
        val hidden=settings.hiddenPicks.toHashSet()
        val seed=before.tracks[before.current]
        val privacy=prefs.privacy.session.value
        if (privacy.active && source!=QueueSource.LIBRARY) return notify("Choose library matching while incognito")
        if(source==QueueSource.RADIO && (local || !seed.id.startsWith("yt:") || seed.isEpisode))
            return notify("Radio needs an online YouTube Music song")
        val (after,reasons)=kotlinx.coroutines.withContext(Dispatchers.Default) {
            val picks=when(source) {
                QueueSource.EXPLORE,QueueSource.REVISIT -> library.discover(library.listeningStats(30),emptyList(),seed,
                    if(source==QueueSource.EXPLORE) DiscoveryMode.EXPLORE else DiscoveryMode.RETURN,
                    local,hidden+before.tracks.map { it.id },settings.tastes,settings.hiddenArtists)
                QueueSource.RADIO -> StratosApp.graph.catalog.radio(seed).map { Pick(it,"Radio from ${seed.title}") }
                QueueSource.LIBRARY -> library.discoveryPool().filter { !local || it.offline }.map { it.track }
                    .shuffled().sortedByDescending { t ->
                        (if(t.artist==seed.artist) 1 else 0)+(if(seed.genre!=null && t.genre==seed.genre) 2 else 0)
                    }.map { t -> Pick(t,when {
                        seed.genre!=null && seed.genre==t.genre -> "More ${t.genre}"
                        seed.artist==t.artist -> "Same artist as ${seed.title}"
                        else -> "From your library"
                    }) }
            }.filter { it.track.id !in hidden && it.track.artistKey() !in settings.hiddenArtists && (options?.skipExplicit!=true || it.track.explicit!=true) }
            val candidates=picks.map { it.track }
            val result=if(extend) before.extend(candidates,groups) else before.refresh(candidates,groups)
            val added=result.tracks.indices.filter { result.tracks[it].id!=before.tracks.getOrNull(it)?.id }
                .mapTo(hashSetOf()) { result.tracks[it].id }
            result to picks.filter { it.track.id in added }.associate { it.track.id to it.reason }
        }
        if(extend && (!canExtend(c) || before==after || snapshot(c)!=before || token!=queueVersion)) return
        if(token!=queueVersion || snapshot(c)!=before || privacy!=prefs.privacy.session.value || groups!=links ||
            settings.collections[collection]!=options || local!=(offlineOnly || prefs.settings.value.offlineMode || prefs.privacy.active))
            return notify("Your queue changed. Try again.")
        if(before==after) return notify("No other eligible songs for this selection")
        applyEdit(c,before,after)
        val ids=after.tracks.mapTo(hashSetOf()){it.id}
        pickReasons.value=pickReasons.value.filterKeys { it in ids }+reasons
        if(!extend) notify("Refreshed ${reasons.size} · Pinned and linked songs kept")
    }

    fun undoQueueEdit() = session { c ->
        if (!undo.available) return@session bringBack(c)
        val before = snapshot(c) ?: return@session
        val previous = undo.pop() ?: return@session
        offerUndo()
        if (previous.tracks[previous.current].id != before.tracks[before.current].id) {
            resetUndo()
            return@session
        }
        // A metadata lookup or local tag edit may have finished after the original edit.
        val latest = before.tracks.associateBy { it.id }
        val restored = previous.tracks.map { track -> latest[track.id]?.takeIf { it.enrichedAt > track.enrichedAt } ?: track }
        applyEdit(c, before, previous.copy(tracks = restored), remember = false)
    }

    fun togglePin(index: Int) = session { c ->
        val before = snapshot(c) ?: return@session
        applyEdit(c, before, before.pin(index)) {}
    }

    fun endDrag() { dragging = false }
    fun move(from: Int, to: Int, drag: Boolean = false) = session { c ->
        val before = snapshot(c) ?: return@session
        val after = before.move(from, to)
        if (after == before) return@session
        applyEdit(c, before, after, remember = !drag || !dragging) { c.moveMediaItem(from, to) }
        dragging = drag
    }
    fun remove(index: Int) = session { c ->
        val before = snapshot(c) ?: return@session
        if (index == before.current) return@session removeCurrent(c, before)
        applyEdit(c, before, before.remove(index)) { c.removeMediaItem(index) }
    }
    /** Moves on to the next song. After the last one there's nowhere to go, so it waits on the one before. */
    private fun removeCurrent(c: MediaController, before: QueueEdit) {
        keepQueue(c)
        if (before.tracks.size == 1) {
            saveJob?.cancel()
            queueVersion++
            c.pause(); c.clearMediaItems()
            queue.value = emptyList()
            pinned.value = emptySet()
            originalPositions = null
            collection = null
            offlineOnly = false
            prefs.queue = null
            resetUndo()
            read(c)
            StratosApp.graph.say("Queue cleared", "Undo") { undoQueueEdit() }
            return
        }
        val last = before.current == before.tracks.lastIndex
        val to = if (last) before.current - 1 else before.current + 1
        if (last) c.pause()
        c.seekToDefaultPosition(to)
        val moved = before.copy(current = to, pins = before.pins - to)
        applyEdit(c, moved, moved.remove(before.current), remember = false) { c.removeMediaItem(before.current) }
    }
    fun clearUpcoming() = session { c ->
        val before = snapshot(c) ?: return@session
        applyEdit(c, before, before.clearUpcoming()) { c.removeMediaItems(before.current + 1, c.mediaItemCount) }
    }

    fun toggle() = session { c ->
        when {
            c.playbackState == Player.STATE_IDLE -> { retryId = null; c.prepare(); c.play() }
            c.playbackState == Player.STATE_ENDED -> { c.seekToDefaultPosition(0); c.play() }
            c.playWhenReady -> c.pause()
            else -> c.play()
        }
    }
    fun skipGroup() = session { c ->
        val before = snapshot(c) ?: return@session
        val target = QueueOrder.afterGroup(before.tracks, before.current, links)
        if (target <= before.current + 1) return@session
        when {
            target < before.tracks.size -> c.seekToDefaultPosition(target)
            c.repeatMode == Player.REPEAT_MODE_ALL -> c.seekToDefaultPosition(0)
            else -> { c.pause(); c.seekToDefaultPosition(before.tracks.lastIndex) }
        }
    }
    fun next() = session { it.seekToNextMediaItem(); wake(it) }
    fun previous() = session { it.seekToPrevious(); wake(it) }
    /** After an error the player sits idle. Moving to another song should play it. */
    private fun wake(c: Player) { if (c.playbackState == Player.STATE_IDLE && c.playWhenReady) c.prepare() }
    fun jump(index: Int) = session { if (index in 0 until it.mediaItemCount) { it.seekToDefaultPosition(index); it.prepare(); it.play() } }
    /** Sample only while the timed words are visible, on the controller's main thread. */
    fun lyricPosition(): Long = controller?.currentPosition?.coerceAtLeast(0) ?: position.value

    fun seek(ms: Long) = session { val at = ms.coerceAtLeast(0); it.seekTo(at); positionState.value = at }
    fun toggleShuffle() = changeOrder(false)
    fun reshuffle() = changeOrder(true)
    private fun changeOrder(again: Boolean) = session { c ->
        val before = snapshot(c) ?: return@session
        if (c.shuffleModeEnabled) {
            c.shuffleModeEnabled = false
            if (!again && originalPositions == null) return@session
        }
        val restore = !again && before.ranks != null
        val settings = prefs.settings.value
        val balanced = settings.collections[collection]?.balanced(settings.balancedShuffle) ?: settings.balancedShuffle
        val after = before.reorder(links, balanced, restore, spacing = settings.artistSpacing)
        if (again && before.tracks == after.tracks) {
            notify("No change to the upcoming order")
            return@session
        }
        applyEdit(c, before, after)
    }
    fun cycleRepeat() = session { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun setSleepAtEnd() = state.update { it.copy(sleepAt = null, sleepAtEnd = true) }
    fun setSleep(minutes: Int?) = state.update { it.copy(sleepAtEnd = false, sleepAt = minutes?.let { m -> SystemClock.elapsedRealtime() + m * 60_000L }) }
}
