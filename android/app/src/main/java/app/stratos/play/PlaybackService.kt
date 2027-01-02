package app.stratos.play

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.stratos.source.CoverArt
import app.stratos.MainActivity
import app.stratos.R
import app.stratos.StratosApp
import app.stratos.data.PlayRow
import app.stratos.data.ListenRow
import android.os.SystemClock
import java.util.UUID
import kotlinx.serialization.json.*
import app.stratos.data.SavedQueue
import app.stratos.data.Track
import app.stratos.data.usableFile
import app.stratos.source.Http
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Items carry a stable "stratos:" address. The real one is looked up when the player opens it. */
fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(Uri.Builder().scheme("stratos").authority("track").appendPath(id).build())
    .setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(StratosApp.graph.catalog.art(art)?.let { if (it.startsWith("https://i.ytimg.com/")) it else CoverArt.at(it, 544) }?.toUri())
            .setMediaType(if (isEpisode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true).setIsBrowsable(false).build(),
    )
    .build()

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var transitions: Transitions? = null
    private var session: MediaLibrarySession? = null
    private val graph get() = StratosApp.graph

    private val sessionId = UUID.randomUUID().toString()
    private val active = MutableStateFlow(false)
    private var listening: Listening? = null
    private inner class Listening(val trackId: String, player: Player) {
        val id = UUID.randomUUID().toString()
        val episode = player.currentMediaItem?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
        val epoch = graph.library.historyEpoch
        val generation = graph.prefs.privacy.session.value.generation
        val started = System.currentTimeMillis()
        val zone = java.util.TimeZone.getDefault().getOffset(started) / 60000
        val position = player.currentPosition
        val index = player.currentMediaItemIndex
        val size = player.mediaItemCount
        val clock = ListenClock()
        val lock = Mutex()
        var detailed = graph.prefs.settings.value.detailedHistory
        var row: Long? = null
        var checkpoint = 0L
        var lastPodcastSync = 0L
        var pauses = 0
        var interruptions = 0
        var peak = position
        var last = position
        var duration = player.duration
        var repeat = player.repeatMode
        var shuffle = player.shuffleModeEnabled || graph.player.originalPositions != null
        var speed = player.playbackParameters.speed
    }

    private fun sample(player: Player) {
        val privacy = graph.prefs.privacy
        if (listening?.let { !privacy.canRecord(it.generation) } == true) listening = null
        if (privacy.active) return
        val enabled = graph.prefs.settings.value.detailedHistory
        if (listening?.epoch != graph.library.historyEpoch) listening = null
        if (listening == null && player.isPlaying) listening = player.currentMediaItem?.let { Listening(it.mediaId, player) }
        val l = listening ?: return
        if (player.currentMediaItem?.mediaId != l.trackId) return
        l.detailed = l.detailed && enabled
        l.last = player.currentPosition
        l.peak = maxOf(l.peak, l.last)
        if (player.duration > 0) l.duration = player.duration
        l.repeat = player.repeatMode
        l.shuffle = player.shuffleModeEnabled || graph.player.originalPositions != null
        l.speed = player.playbackParameters.speed
        l.clock.tick(SystemClock.elapsedRealtime(), player.isPlaying,
            player.playWhenReady && player.playbackState == Player.STATE_BUFFERING, l.last, l.duration)
    }

    override fun onCreate() {
        super.onCreate()
        val network = OkHttpDataSource.Factory(Http.media)
        val source = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, network)) { spec ->
            val id = spec.uri.takeIf { it.scheme == "stratos" }?.lastPathSegment
            if (id == null) spec else spec.withUri(runBlocking { address(id) }.toUri())
        }
        val rack = Rack()
        scope.launch { graph.prefs.settings.collect { rack.set(it) } }
        fun renderers(processor:Rack) = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(processor)).build()
        }
        val player = ExoPlayer.Builder(this, renderers(rack))
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(15_000).setSeekForwardIncrementMs(30_000)
            .build()
        player.attachGain(rack)
        this.player = player
        fun speed() {
            val podcast = player.currentMediaItem?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
            val rate = if (podcast) graph.prefs.settings.value.podcastSpeed.coerceIn(.75f, 2f) else 1f
            if (player.playbackParameters.speed != rate) player.setPlaybackSpeed(rate)
        }
        scope.launch { graph.prefs.settings.collect { player.skipSilenceEnabled = it.skipSilence; speed() } }
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(3_000_000))
        restore(player)
        scope.launch { graph.player.now.map { it.sleepAtEnd }.distinctUntilChanged().collect { player.pauseAtEndOfMediaItems = it } }
        transitions = Transitions(player,graph,scope) {
            val second=Rack(false).apply { set(graph.prefs.settings.value) }
            ExoPlayer.Builder(this,renderers(second)).setMediaSourceFactory(DefaultMediaSourceFactory(source))
                .setAudioAttributes(player.audioAttributes,false).build().apply { attachGain(second) }
        }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) look()
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                graph.player.signal.value=""
                speed()
                record(when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "auto"
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "repeat"
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "skip"
                    else -> "queue"
                })
                sample(player)
                persist(player)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val l = listening ?: return
                if (oldPosition.mediaItem?.mediaId != l.trackId) return
                l.last = oldPosition.positionMs
                l.peak = maxOf(l.peak, l.last)
                // Lining up the two halves of a crossfade isn't the listener seeking.
                if (reason == Player.DISCONTINUITY_REASON_SEEK && oldPosition.mediaItemIndex == newPosition.mediaItemIndex && transitions?.handingOver != true) {
                    l.clock.seek(newPosition.positionMs - oldPosition.positionMs)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) listening?.let {
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) it.pauses++ else it.interruptions++
                }
                sample(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                sample(player)
                if (playbackState == Player.STATE_ENDED) record("ended")
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                record("error", error.errorCode)
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                Scope.running(playing)
                active.value = playing
                sample(player)
                if (!playing) { persist(player); record(paused=true) }
            }
        })
        scope.launch {
            active.collectLatest { playing -> while (playing) {
                delay(1000)
                player.audioFormat?.let { format ->
                    graph.player.signal.value = listOfNotNull(format.sampleMimeType?.removePrefix("audio/"),
                        format.sampleRate.takeIf { it>0 }?.let { "$it Hz" },
                        format.channelCount.takeIf { it>0 }?.let { "$it channels" },
                        format.bitrate.takeIf { it>0 }?.let { "${it/1000} kbps" }).joinToString(" · ")
                }
                sample(player)
                val l = listening ?: continue
                if (l.clock.ms - l.checkpoint >= 10000) { record(); persist(player) }
            } }
        }
        // The player swaps these in place: same address, so the sound isn't touched.
        scope.launch {
            graph.player.refreshed.collect { track ->
                for (i in 0 until player.mediaItemCount) if (player.getMediaItemAt(i).mediaId == track.id) {
                    val item = track.toMediaItem()
                    if (player.getMediaItemAt(i).mediaMetadata != item.mediaMetadata) player.replaceMediaItem(i, item)
                }
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN_PLAYER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        look()
        session = MediaLibrarySession.Builder(this, player, Resume()).setSessionActivity(open)
            .setBitmapLoader(CacheBitmapLoader(Covers(this, scope)))
            .setMediaButtonPreferences(SessionButtons.of(playing.value)).build()
        keepButtons()
        // Signing in, out, or changing a playlist on the phone should show in the car without reopening anything.
        scope.launch {
            graph.prefs.session.map { it?.token }.distinctUntilChanged().drop(1).collect { changed("home", "likes", "lists", "more") }
        }
    }

    private lateinit var player: ExoPlayer
    private val playing = MutableStateFlow(Playing())
    private val playingId = MutableStateFlow<String?>(null)
    private fun playingTrack() = graph.player.queue.value.run { getOrNull(player.currentMediaItemIndex)?.takeIf { it.id == player.currentMediaItem?.mediaId } ?: find { it.id == player.currentMediaItem?.mediaId } }

    /** Notes what the extra buttons depend on. */
    private fun look() {
        val item = player.currentMediaItem
        playingId.value = item?.mediaId
        val episode = item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
        playing.update { it.copy(episode = episode, repeat = player.repeatMode, shuffle = graph.player.originalPositions != null,
            radio = item?.mediaId?.startsWith("yt:") == true && !graph.prefs.settings.value.offlineMode && !graph.player.offlineOnly,
            speed = graph.prefs.settings.value.podcastSpeed) }
    }

    @kotlin.OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun keepButtons() {
        scope.launch { graph.player.now.map { it.shuffle }.distinctUntilChanged().collect { look() } }
        scope.launch { graph.prefs.settings.map { it.podcastSpeed to it.offlineMode }.distinctUntilChanged().collect { look() } }
        scope.launch { playingId.flatMapLatest { id -> if (id == null) flowOf(false) else graph.library.liked(id) }.collect { on -> playing.update { it.copy(liked = on) } } }
        scope.launch {
            var episode: Boolean? = null
            playing.collect { now ->
                val s = session ?: return@collect
                if (now.episode != episode) {
                    episode = now.episode
                    for (c in s.connectedControllers) if (!plain(s, c)) s.setAvailableCommands(c, sessionCommands, SessionButtons.commands(now.episode))
                }
                s.setMediaButtonPreferences(SessionButtons.of(now))
            }
        }
    }

    /** The app's own player screen, which has every control already. */
    private fun plain(session: MediaSession, controller: MediaSession.ControllerInfo) =
        controller.uid == android.os.Process.myUid() && !session.isMediaNotificationController(controller)
    private val sessionCommands by lazy {
        MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().addSessionCommands(SessionButtons.all).build()
    }
    private fun changed(vararg folders: String) { for (f in folders) session?.notifyChildrenChanged(f, Int.MAX_VALUE, null) }

    /** Lets the lock screen and headphone buttons pick up the last queue after a restart. */
    private inner class Resume : CarLibrary(this, graph, scope) {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val own = controller.uid == android.os.Process.myUid()
            val car = controller.packageName == ANDROID_AUTO && packageManager.getPackagesForUid(controller.uid)?.contains(ANDROID_AUTO) == true
            if (!own && !car && !controller.isTrusted) return MediaSession.ConnectionResult.reject()
            if (plain(session, controller)) return super.onConnect(session, controller)
            // The car can start this service with the app closed. Its queue and order come from here.
            if (car) graph.player.connect()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(SessionButtons.commands(playing.value.episode)).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: android.os.Bundle,
        ): ListenableFuture<SessionResult> {
            val track = playingTrack()
            when (command) {
                SessionButtons.LIKE -> if (track != null) graph.scope.launch { graph.library.setLiked(track, !playing.value.liked) }
                SessionButtons.SHUFFLE -> graph.player.toggleShuffle()
                SessionButtons.REPEAT -> graph.player.cycleRepeat()
                SessionButtons.RADIO -> scope.launch {
                    try { graph.player.refreshUpcoming(QueueSource.RADIO) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { graph.say("Couldn’t find similar songs. Try again.") }
                }
                SessionButtons.SPEED -> graph.prefs.update { it.copy(podcastSpeed = nextSpeed(it.podcastSpeed)) }
                else -> return super.onCustomCommand(session, controller, command, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (graph.needsAccount) return Futures.immediateFailedFuture(IllegalStateException("Sign in first"))
            val queue = graph.prefs.queue ?: return Futures.immediateFailedFuture(IllegalStateException("Nothing to resume"))
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(queue.tracks.map { it.toMediaItem() }, queue.index, queue.positionMs),
            )
        }

        // Controllers send items without their address, so rebuild them from the ID.
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
            if (controller.uid != android.os.Process.myUid()) emptyList() else mediaItems.map {
                it.buildUpon().setUri(Uri.Builder().scheme("stratos").authority("track").appendPath(it.mediaId).build()).build()
            },
        )
    }

    private suspend fun address(id: String): String = try {
        val saved = graph.library.dao.download(id)?.takeIf { it.state == "done" }?.usableFile()
        when {
            saved != null -> Uri.fromFile(saved).toString()
            Http.offline || graph.player.offlineOnly || id.startsWith("local:") -> throw IOException("Offline file unavailable")
            else -> graph.catalog.stream(id)
        }
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message, e)
    }

    private fun restore(player: ExoPlayer) {
        val queue = graph.prefs.queue ?: return
        player.setMediaItems(queue.tracks.map { it.toMediaItem() }, queue.index.coerceIn(0, (queue.tracks.size - 1).coerceAtLeast(0)), queue.positionMs)
    }

    private fun persist(player: Player) {
        if (!graph.prefs.privacy.canSaveQueue()) return
        val tracks = graph.player.queue.value
        if (tracks.isEmpty() || tracks.size != player.mediaItemCount) return
        graph.prefs.queue = SavedQueue(tracks, player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0), graph.player.originalPositions, graph.player.pins.value, graph.player.offlineOnly, graph.player.collection)
    }

    private fun record(end: String? = null, error: Int? = null, paused:Boolean=false) {
        val l = listening ?: return
        if (!graph.prefs.privacy.canRecord(l.generation)) {
            listening = null
            return
        }
        val c = l.clock
        if (end != null) {
            listening = null
            c.tick(SystemClock.elapsedRealtime(), false, false, l.last, l.duration)
        }
        val ms = c.ms
        if (ms <= 0) return
        l.checkpoint = ms
        if (l.episode) {
            val account=graph.prefs.session.value?.token
            val publish=account!=null && graph.prefs.autoPlayback.value &&
                podcastSyncDue(ms,l.lastPodcastSync,paused,end!=null)
            if(publish) l.lastPodcastSync=ms
            val progress = app.stratos.data.EpisodeProgress.capture(l.trackId, l.last, l.duration, end, System.currentTimeMillis())
            graph.scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                l.lock.withLock {
                    try {
                        graph.library.saveEpisode(l.epoch, progress)
                        if(publish && graph.library.historyEpoch==l.epoch && graph.prefs.privacy.canRecord(l.generation) &&
                            graph.prefs.session.value?.token==account) graph.cloud.requestPodcastSync()
                    }
                    catch (e: android.database.sqlite.SQLiteException) { android.util.Log.w("Stratos", "Episode progress write failed", e) }
                }
            }
            return
        }
        val prefs = graph.prefs.settings.value
        val detail = if (l.detailed && prefs.detailedHistory) ListenRow(l.id, sessionId, l.trackId, l.started, ms,
            buildJsonObject {
                put("version", 1)
                put("updatedAt", System.currentTimeMillis())
                put("offsetMinutes", l.zone)
                put("outcome", end ?: "checkpoint")
                error?.let { put("error", it) }
                put("startMs", l.position)
                put("lastMs", l.last)
                put("peakMs", l.peak)
                if (l.duration > 0) put("durationMs", l.duration)
                put("queueIndex", l.index)
                put("queueSize", l.size)
                put("pauses", l.pauses)
                put("interruptions", l.interruptions)
                put("seeks", c.seeks)
                put("forwardMs", c.forward)
                put("backwardMs", c.backward)
                put("buffers", c.stalls)
                put("bufferMs", c.stalledMs)
                put("shuffle", l.shuffle)
                put("repeat", l.repeat)
                put("speed", l.speed)
                put("eq", prefs.eqOn)
                put("skipSilence", prefs.skipSilence)
                putJsonArray("positionMsByTwelfth") { c.buckets.forEach { add(it) } }
            }.toString(), skipped = end == "skip") else null
        val play = if (ms >= 10000) PlayRow(trackId = l.trackId, at = l.started, listenedMs = ms, eventId=l.id.replace("-",""),offsetMinutes=l.zone) else null
        if (play == null && detail == null) return
        // Enter the mutex in callback order, even when several transitions happen in one frame.
        graph.scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            l.lock.withLock {
                try {
                    l.row = graph.library.checkpoint(l.epoch, l.row, play, detail)
                    if(end!=null && play!=null && play.trackId.startsWith("yt:") && graph.library.dao.historyPosition()!=null)
                        graph.cloud.requestSync()
                }
                catch (e: android.database.sqlite.SQLiteException) { android.util.Log.w("Stratos", "History write failed", e) }
            }
        }
    }

    // Legacy browser binding supplies a placeholder here. Check the actual caller in onConnect.
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player ?: return
        val stopped = player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED
        if (!player.playWhenReady || player.mediaItemCount == 0 || stopped) stopSelf()
    }

    override fun onDestroy() {
        transitions?.close()
        record("stop")
        Scope.running(false)
        session?.run { persist(player); player.release(); release() }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}


internal fun podcastSyncDue(played:Long,previous:Long,paused:Boolean,finished:Boolean)=
    finished || played-previous>=120000L || (paused && played-previous>=10000L)
