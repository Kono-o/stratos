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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.stratos.source.attempt
import kotlinx.coroutines.delay

/** Whether a film may be fetched now: the person's choice, then the connection and the battery. */
private fun allowed(context: Context): Boolean {
    val graph = StratosApp.graph
    val settings = graph.prefs.settings.value
    if (settings.movingCovers == "off" || settings.offlineMode || graph.prefs.privacy.active) return false
    if (context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) return false
    val net = context.getSystemService(ConnectivityManager::class.java)
    val now = net?.getNetworkCapabilities(net.activeNetwork) ?: return false
    if (settings.movingCovers == "wifi" && !now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return false
    return now.linkDownstreamBandwidthKbps.let { it == 0 || it >= 3000 }
}

/** The moving cover of an album, once one has been found. */
@Composable
fun rememberFilm(album: String?, artist: String?, track: Track? = null): String? {
    val context = LocalContext.current.applicationContext
    val graph = StratosApp.graph
    val choice = graph.prefs.settings.watch(graph.prefs.settings.value).movingCovers
    val film by produceState<String?>(null, album, artist, track?.id, track?.album, choice) {
        value = null
        if (!allowed(context)) return@produceState
        // Skipping through songs shouldn't look every one of them up.
        delay(if (track != null) 700 else 300)
        value = attempt { if (track != null) graph.films.of(track) else if (album != null && artist != null) graph.films.of(album, artist) else null }
    }
    return film
}

/** A cover that moves where the album has a film for it. The still one stays underneath, and shows until the first frame is there. */
@Composable
fun MovingArt(art: String?, film: String?, modifier: Modifier = Modifier, playing: Boolean = true) = Box(modifier.clipToBounds()) {
    Art(art, Modifier.fillMaxSize())
    if (film != null) Film(film, playing)
}

@OptIn(UnstableApi::class)
@Composable
private fun Film(address: String, playing: Boolean) {
    val context = LocalContext.current.applicationContext
    val graph = StratosApp.graph
    var shown by remember(address) { mutableStateOf(false) }
    var failed by remember(address) { mutableStateOf(false) }
    if (failed) return
    val player = remember(address) {
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 12_000, 500, 1_000).build())
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).setMaxVideoSize(1080, 1080).build()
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
            override fun onRenderedFirstFrame() { shown = true }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        player.addListener(listener)
        player.prepare()
        onDispose { player.release() }
    }
    LaunchedEffect(failed) { if (failed) graph.films.forget(address) }
    // A connection too slow for the first picture isn't going to manage the rest.
    LaunchedEffect(player) { delay(9_000); if (!shown) failed = true }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(player, playing, resumed, shown) { player.playWhenReady = resumed && (playing || !shown) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(700), label = "film")
    AndroidView({ TextureView(it).apply { isOpaque = false; player.setVideoTextureView(this) } }, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }, update = { player.setVideoTextureView(it) }, onRelease = { player.clearVideoTextureView(it) })
}
