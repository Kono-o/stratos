package app.stratos.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.*
import com.google.android.gms.cast.framework.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

class StratosCastOptions : OptionsProvider {
    override fun getCastOptions(context:Context) = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build()
    override fun getAdditionalSessionProviders(context:Context) = emptyList<SessionProvider>()
}

@Composable
fun CastOutput() {
    val shell=LocalShell.current
    val context=LocalContext.current
    val prefs=shell.graph.prefs
    val settings=prefs.settings.watch(prefs.settings.value)
    val track=shell.player.now.watch(shell.player.now.value).track
    val hidden=prefs.privacy.session.watch(prefs.privacy.session.value).active
    var enabled by remember { mutableStateOf(false) }
    var cast by remember { mutableStateOf<CastContext?>(null) }
    var failed by remember { mutableStateOf(false) }
    if (!enabled) {
        SettingRow("Chromecast","Find a cast receiver on your network") {
            if (settings.offlineMode || hidden) shell.graph.say("Reconnect and leave incognito to cast") else enabled=true
        }
        return
    }
    LaunchedEffect(Unit) {
        runCatching {
            CastContext.getSharedInstance(context.applicationContext, Dispatchers.IO.asExecutor())
                .addOnSuccessListener { cast=it }.addOnFailureListener { failed=true }
        }.onFailure { failed=true }
    }
    val manager=cast?.sessionManager
    if (manager==null) {
        Text(if(failed)"Cast unavailable. Check Google Play services." else "Starting Cast…",Modifier.padding(Gutter),style=Type.Small)
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=Gutter),verticalAlignment=Alignment.CenterVertically) {
        Text("Choose a receiver",Modifier.weight(1f),style=Type.Body)
        AndroidView(factory={ ctx ->
            MediaRouteButton(ctx).apply {
                CastButtonFactory.setUpMediaRouteButton(ctx, Dispatchers.IO.asExecutor(),this)
                    .addOnFailureListener { failed=true }
            }
        },modifier=Modifier.size(54.dp))
    }
    if(failed) Text("Couldn’t start the Cast picker.",Modifier.padding(Gutter),style=Type.Small)
    if(track!=null && !hidden && !settings.offlineMode && track.id.startsWith("yt:")) {
        SettingRow("Cast current track",track.title+" · Sends the stream address to your selected receiver") {
            shell.act {
                val receiver=manager.currentCastSession?.remoteMediaClient ?: error("Choose a receiver first")
                val url=withContext(Dispatchers.IO) { shell.catalog.stream(track.id) }
                if(receiver!==manager.currentCastSession?.remoteMediaClient || prefs.privacy.active ||
                    prefs.settings.value.offlineMode || shell.player.now.value.track?.id!=track.id) return@act
                val address=url.toHttpUrl()
                require(address.isHttps)
                val meta=MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                    putString(MediaMetadata.KEY_TITLE,track.title)
                    putString(MediaMetadata.KEY_ARTIST,track.artist)
                }
                val media=MediaInfo.Builder(url).setMetadata(meta).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                    .setContentType(address.queryParameter("mime")?.substringBefore(';') ?: "audio/mp4").build()
                val request=MediaLoadRequestData.Builder().setMediaInfo(media)
                    .setCurrentTime(shell.player.position.value).setAutoplay(true).build()
                receiver.load(request).setResultCallback { result ->
                    if(!result.status.isSuccess) shell.graph.say("The receiver couldn’t load this stream")
                    else if(shell.player.now.value.let { it.playing && it.track?.id==track.id }) shell.player.toggle()
                }
            }
        }
    }
    SettingRow("Play or pause receiver") {
        val remote=manager.currentCastSession?.remoteMediaClient
        if(remote==null) shell.graph.say("Choose a receiver first") else if(remote.isPlaying) remote.pause() else remote.play()
    }
    SettingRow("Disconnect receiver") { manager.endCurrentSession(true); enabled=false }
}
