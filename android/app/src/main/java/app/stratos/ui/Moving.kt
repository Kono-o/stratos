package app.stratos.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import app.stratos.StratosApp
import app.stratos.data.Track
import app.stratos.source.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** How sharp a film may be right now: the person's choice, then the connection and the battery. Null means none. */
private fun sharpest(context: Context): Int? {
    val graph = StratosApp.graph
    val settings = graph.prefs.settings.value
    if (settings.movingCovers == "off" || settings.offlineMode || graph.prefs.privacy.active) return null
    if (context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) return null
    val net = context.getSystemService(ConnectivityManager::class.java)
    val free = net?.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    // On mobile data the small one is used: a megabyte or two, once.
    return if (free) 1080 else if (settings.movingCovers == "wifi") null else 490
}

/** The moving cover of an album, once one has been found. */
@Composable
fun rememberFilm(album: String?, artist: String?, track: Track? = null): String? {
    val context = LocalContext.current.applicationContext
    val graph = StratosApp.graph
    val settings = graph.prefs.settings.watch(graph.prefs.settings.value)
    val film by produceState<String?>(null, album, artist, track?.id, track?.album, settings.movingCovers, settings.offlineMode) {
        value = if (track != null && sharpest(context) != null) graph.films.known(track) else null
        if (track == null && (album == null || artist == null)) return@produceState
        // Skipping through songs shouldn't look every one of them up. A lookup that failed is tried again, more slowly each time.
        for (wait in longArrayOf(if (track != null) 500 else 200, 3_000, 12_000, 45_000)) {
            delay(wait)
            if (sharpest(context) == null) continue
            try {
                value = if (track != null) graph.films.of(track) else graph.films.of(album!!, artist!!)
                break
            } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        }
    }
    return film
}

/**
 * A cover that moves where the album has a film for it. The still one lies on top until the first frame is there.
 * [turn] spins the still cover only: a film stays upright, so it can be watched.
 */
@Composable
fun MovingArt(art: String?, film: String?, modifier: Modifier = Modifier, playing: Boolean = true, turn: () -> Float = { 0f }) = Box(modifier.clipToBounds(), Alignment.Center) {
    var shown by remember(film) { mutableStateOf(false) }
    val still by animateFloatAsState(if (shown) 0f else 1f, tween(700), label = "still")
    if (film != null) Film(film, playing, shown) { shown = it }
    Art(art, Modifier.fillMaxSize().graphicsLayer { rotationZ = turn(); alpha = still })
}

@OptIn(UnstableApi::class)
@Composable
private fun Film(address: String, playing: Boolean, shown: Boolean, show: (Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val graph = StratosApp.graph
    var tries by remember(address) { mutableIntStateOf(0) }
    LaunchedEffect(tries) { if (tries == TRIES) graph.films.forget(address) }
    if (tries >= TRIES) return
    val player = remember(address, tries) {
        val size = sharpest(context) ?: 490
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 30_000, 500, 1_000).build())
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).setMaxVideoSize(size, size)
                    .setMaxVideoBitrate(if (size < 1000) 900_000 else 6_000_000).build()
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                // Kept on the phone, so going round again costs no data.
                val source = CacheDataSource.Factory().setCache(graph.filmCache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(Http.client))
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                setMediaSource(HlsMediaSource.Factory(source).createMediaSource(MediaItem.fromUri(address)))
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() = show(true)
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.w("Film", "This moving cover stopped: ${error.errorCodeName}", error)
                show(false); tries++
            }
        }
        player.addListener(listener)
        player.prepare()
        onDispose { player.release() }
    }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(player, playing, resumed, shown) { player.playWhenReady = resumed && (playing || !shown) }
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        // Films are square. One that fills another shape is cropped like a still cover, never stretched.
        val side = maxOf(maxWidth, maxHeight)
        key(player) {
            AndroidView({ TextureView(it).apply { isOpaque = false; player.setVideoTextureView(this) } }, Modifier.requiredSize(side), onRelease = { player.clearVideoTextureView(it) })
        }
    }
}

private const val TRIES = 2
