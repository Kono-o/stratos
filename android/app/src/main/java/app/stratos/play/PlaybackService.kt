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
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.stratos.MainActivity
import app.stratos.R
import app.stratos.StratosApp
import app.stratos.data.PlayRow
import app.stratos.data.SavedQueue
import app.stratos.data.Track
import app.stratos.source.Http
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/** Items carry a stable "stratos:" address. The real one is looked up when the player opens it. */
fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(Uri.Builder().scheme("stratos").authority("track").appendPath(id).build())
    .setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(StratosApp.graph.catalog.art(art)?.toUri())
            .setIsPlayable(true).setIsBrowsable(false).build(),
    )
    .build()

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session: MediaSession? = null
    private val graph get() = StratosApp.graph

    // Listening time for the current track. Paused time doesn't count.
    private var listening = Listening(null)
    private class Listening(val trackId: String?) { var ms = 0L; var row: Long? = null; val lock = Mutex() }

    override fun onCreate() {
        super.onCreate()
        val network = OkHttpDataSource.Factory(Http.client)
        val source = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, network)) { spec ->
            val id = spec.uri.takeIf { it.scheme == "stratos" }?.lastPathSegment
            if (id == null) spec else spec.withUri(runBlocking { address(id) }.toUri())
        }
        val rack = Rack()
        scope.launch { graph.prefs.settings.collect { rack.set(it.eqOn, it.eq) } }
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(rack)).build()
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        scope.launch { graph.prefs.settings.collect { player.skipSilenceEnabled = it.skipSilence } }
        restore(player)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                record(listening)
                listening = Listening(item?.mediaId)
                persist(player)
            }
            override fun onIsPlayingChanged(playing: Boolean) { Scope.running(playing); if (!playing) { persist(player); record(listening) } }
        })
        listening = Listening(player.currentMediaItem?.mediaId)
        scope.launch {
            while (true) {
                delay(1000)
                if (!player.isPlaying) continue
                listening.ms += 1000
                // Saved as it goes, so history and the resume point survive the app being killed.
                if (listening.ms % 10_000 == 0L) { record(listening); persist(player) }
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN_PLAYER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(Resume()).build()
    }

    /** Lets the lock screen and headphone buttons pick up the last queue after a restart. */
    private inner class Resume : MediaSession.Callback {
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val queue = graph.prefs.queue ?: return Futures.immediateFailedFuture(IllegalStateException("Nothing to resume"))
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(queue.tracks.map { it.toMediaItem() }, queue.index, queue.positionMs),
            )
        }

        // Controllers send items without their address, so rebuild them from the ID.
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
            mediaItems.map {
                it.buildUpon().setUri(Uri.Builder().scheme("stratos").authority("track").appendPath(it.mediaId).build()).build()
            },
        )
    }

    private suspend fun address(id: String): String = try {
        val saved = graph.library.dao.download(id)?.takeIf { it.state == "done" }?.path?.let(::File)
        if (saved?.exists() == true) Uri.fromFile(saved).toString() else graph.catalog.stream(id)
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
        val tracks = graph.player.queue.value
        if (tracks.isEmpty() || tracks.size != player.mediaItemCount) return
        graph.prefs.queue = SavedQueue(tracks, player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0))
    }

    private fun record(l: Listening) {
        val id = l.trackId ?: return
        val ms = l.ms
        // Skipping past something in a few seconds isn't listening to it.
        if (ms < 10_000) return
        graph.scope.launch {
            l.lock.withLock {
                val row = l.row
                if (row == null) l.row = graph.library.dao.addPlay(PlayRow(trackId = id, at = System.currentTimeMillis(), listenedMs = ms))
                else graph.library.dao.setListened(row, ms)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player ?: return
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        record(listening)
        Scope.running(false)
        session?.run { persist(player); player.release(); release() }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
