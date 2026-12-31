package app.stratos.play

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.stratos.StratosApp
import app.stratos.data.Library
import app.stratos.data.Prefs
import app.stratos.data.Track
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    val sleepAt: Long? = null,
)

const val TAPE = 120

/** The app's side of the playback session. The queue here mirrors the player's, item for item. */
class PlayerController(private val context: Context, private val scope: CoroutineScope, private val library: Library, prefs: Prefs, private val notify: (String) -> Unit) {
    private var controller: MediaController? = null
    private var waiting = mutableListOf<(MediaController) -> Unit>()

    private val saved = prefs.queue
    val queue = MutableStateFlow(saved?.tracks.orEmpty())
    private val state = MutableStateFlow(PlayerState(track = saved?.tracks?.getOrNull(saved.index), index = saved?.index ?: 0, durationMs = saved?.tracks?.getOrNull(saved.index)?.durationMs ?: 0))
    val now: StateFlow<PlayerState> = state
    private val positionState = MutableStateFlow(saved?.positionMs ?: 0L)
    val position: StateFlow<Long> = positionState
    private var failures = 0
    private var retryId: String? = null

    fun connect() {
        if (controller != null) return
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            read(c)
            waiting.forEach { it(c) }
            waiting.clear()
        }, MoreExecutors.directExecutor())
        scope.launch(Dispatchers.Main) {
            while (true) {
                controller?.let { if (it.mediaItemCount > 0) { positionState.value = it.currentPosition.coerceAtLeast(0); if (it.isPlaying) trace() } }
                state.value.sleepAt?.let { if (System.currentTimeMillis() >= it) { controller?.pause(); setSleep(null) } }
                delay(250)
            }
        }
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
        controller?.let(action) ?: waiting.add(action)
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = read(player)
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            positionState.value = 0; tape.value = tapes[item?.mediaId] ?: FloatArray(TAPE)
            if (item?.mediaId != retryId) retryId = null
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) { failures = 0; retryId = null }
        }
        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            val id = c.currentMediaItem?.mediaId ?: state.value.track?.id
            val title = state.value.track?.title ?: "this track"
            // Stream addresses expire or get refused. Drop the saved one and give the same track a
            // second chance with a fresh lookup before treating it as a bad track.
            if (id != null && !id.startsWith("local:") && retryId != id) {
                retryId = id
                try { StratosApp.graph.catalog.invalidate(id) } catch (_: Exception) { /* best effort; the retry still re-prepares */ }
                scope.launch(Dispatchers.Main) {
                    delay(500)
                    val player = controller ?: return@launch
                    if (player.currentMediaItem?.mediaId != id || !player.playWhenReady || player.isPlaying) return@launch
                    player.seekToDefaultPosition(player.currentMediaItemIndex)
                    player.prepare()
                    player.play()
                }
                return
            }
            retryId = null
            // Move past one bad track, but stop if several fail in a row: that's usually the connection.
            if (++failures < 3 && c.hasNextMediaItem()) {
                notify("Couldn't play $title. Skipping to the next track.")
                c.seekToNextMediaItem(); c.prepare(); c.play()
            } else {
                notify("Couldn't play $title. Check your connection and try again.")
                failures = 0
            }
        }
    }

    private fun read(p: Player) {
        val track = queue.value.getOrNull(p.currentMediaItemIndex)?.takeIf { it.id == p.currentMediaItem?.mediaId }
            ?: queue.value.firstOrNull { it.id == p.currentMediaItem?.mediaId }
        state.update {
            it.copy(
                track = track, index = p.currentMediaItemIndex, playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE,
                buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady, shuffle = p.shuffleModeEnabled, repeat = p.repeatMode,
                durationMs = p.duration.takeIf { d -> d > 0 } ?: track?.durationMs ?: 0,
            )
        }
    }

    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        scope.launch(Dispatchers.Main) {
            library.remember(tracks)
            queue.value = tracks
            session { c ->
                c.shuffleModeEnabled = shuffle
                c.setMediaItems(tracks.map { it.toMediaItem() }, if (shuffle) tracks.indices.random() else index, 0)
                c.prepare(); c.play()
            }
        }
    }

    fun playNext(track: Track) = insert(listOf(track), (state.value.index + 1).coerceAtMost(queue.value.size))
    fun enqueue(tracks: List<Track>) = insert(tracks, queue.value.size)
    private fun insert(tracks: List<Track>, at: Int) {
        if (queue.value.isEmpty()) return play(tracks)
        scope.launch(Dispatchers.Main) {
            library.remember(tracks)
            queue.update { it.toMutableList().apply { addAll(at, tracks) } }
            session { it.addMediaItems(at, tracks.map { t -> t.toMediaItem() }) }
        }
    }

    /** Replaces the queued copy of a track after its details were enriched, so the player shows them too. */
    fun updateTrack(track: Track) {
        if (queue.value.none { it.id == track.id }) return
        queue.update { list -> list.map { if (it.id == track.id) track else it } }
        state.update { if (it.track?.id == track.id) it.copy(track = track) else it }
    }

    fun move(from: Int, to: Int) {
        if (from == to || to !in queue.value.indices) return
        queue.update { it.toMutableList().apply { add(to, removeAt(from)) } }
        session { it.moveMediaItem(from, to) }
    }
    fun remove(index: Int) {
        queue.update { it.toMutableList().apply { removeAt(index) } }
        session { it.removeMediaItem(index) }
    }
    fun clearUpcoming() = session { c ->
        val from = c.currentMediaItemIndex + 1
        queue.update { it.take(from) }
        c.removeMediaItems(from, c.mediaItemCount)
    }

    fun toggle() = session { c ->
        when {
            c.playbackState == Player.STATE_IDLE -> { c.prepare(); c.play() }
            c.playbackState == Player.STATE_ENDED -> { c.seekToDefaultPosition(0); c.play() }
            c.playWhenReady -> c.pause()
            else -> c.play()
        }
    }
    fun next() = session { it.seekToNextMediaItem() }
    fun previous() = session { it.seekToPrevious() }
    fun jump(index: Int) = session { it.seekToDefaultPosition(index); it.prepare(); it.play() }
    fun seek(ms: Long) = session { it.seekTo(ms); positionState.value = ms }
    fun toggleShuffle() = session { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = session { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun setSleep(minutes: Int?) = state.update { it.copy(sleepAt = minutes?.let { m -> System.currentTimeMillis() + m * 60_000L }) }
}
