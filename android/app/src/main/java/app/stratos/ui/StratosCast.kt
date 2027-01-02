package app.stratos.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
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
    val output=shell.graph.output
    val sharing=output.active.watch(output.active.value)
    val permission="android.permission.ACCESS_LOCAL_NETWORK"
    var allowed by remember { mutableStateOf(Build.VERSION.SDK_INT<37 ||
        ContextCompat.checkSelfPermission(context,permission)==PackageManager.PERMISSION_GRANTED) }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed=it}
    var endpoint by remember { mutableStateOf("") }
    var dlna by remember { mutableStateOf(false) }
    if(sharing!=null) {
        SettingRow("Stop sharing saved audio","Sharing ends after 15 minutes without a request") { output.stop() }
        if(output.isDlna) {
            SettingRow("Pause DLNA playback"){shell.act { output.control("Pause") }}
            SettingRow("Resume DLNA playback"){shell.act { output.control("Play") }}
            SettingRow("Stop DLNA playback"){shell.act { try { output.control("Stop") } finally { output.stop(sharing) } }}
        }
    }
    if(hidden || settings.offlineMode) {
        Text("Turn off offline mode and incognito to share audio.",Modifier.padding(Gutter),style=Type.Small)
        return
    }
    if(!allowed) {
        SettingRow("Allow nearby audio devices","Grant local network access for Cast and DLNA"){request.launch(permission)}
        return
    }
    SettingRow("DLNA receiver","Send a saved track over your private network",dlna){dlna=!dlna}
    if(dlna) {
        var searching by remember { mutableStateOf(false) }
        var receivers by remember { mutableStateOf(emptyList<app.stratos.play.Renderer>()) }
        LaunchedEffect(searching) {
            if(searching) try {
                receivers=output.discover()
                if(receivers.isEmpty()) shell.graph.say("No receivers replied. You can enter the control URL below.")
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { shell.graph.say("Couldn’t search for receivers on this network") }
            finally { searching=false }
        }
        SettingRow(if(searching)"Searching…" else "Find nearby receivers","Look for DLNA players on this network") {
            if(!searching) { receivers=emptyList(); searching=true }
        }
        receivers.forEach { device ->
            SettingRow(device.name,device.control.host,endpoint==device.control.toString()) {
                endpoint=device.control.toString()
            }
        }
        Field(endpoint,{endpoint=it.take(512)},"AVTransport control URL",Modifier.padding(Gutter))
        SettingRow("Play saved track on DLNA","Use the receiver’s HTTP control URL with its local IPv4 address. Audio travels unencrypted.") {
            if(track==null) shell.graph.say("Choose a track first")
            else shell.act {
                output.dlna(endpoint,track)
                if(shell.player.now.value.let { it.playing && it.track?.id==track.id }) shell.player.toggle()
            }
        }
    }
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
        SettingRow("Cast online queue","Start here and skip imports. Keep Stratos running to send the next stream address.") {
            shell.act { shell.graph.castQueue.send(manager) }
        }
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
                shell.graph.castQueue.stop()
                receiver.load(request).setResultCallback { result ->
                    if(!result.status.isSuccess) shell.graph.say("The receiver couldn’t load this stream")
                    else if(shell.player.now.value.let { it.playing && it.track?.id==track.id }) shell.player.toggle()
                }
            }
        }
    }
    if(track!=null) {
        fun sendSaved(all:Boolean) {
            shell.act {
                val session=manager.currentCastSession ?: error("Choose a receiver first")
                val receiver=session.remoteMediaClient ?: error("Reconnect the receiver")
                val address=session.castDevice?.inetAddress ?: error("Receiver address unavailable")
                val state=shell.player.now.value
                val tracks=if(all) shell.player.queue.value else listOf(track)
                val index=if(all) state.index else 0
                check(tracks.getOrNull(index)?.id==track.id)
                val (server,files)=output.start(address,tracks)
                try {
                    check(receiver===manager.currentCastSession?.remoteMediaClient && shell.player.now.value.track?.id==track.id)
                    val items=tracks.mapIndexed { i,t ->
                        val meta=MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                            putString(MediaMetadata.KEY_TITLE,t.title)
                            putString(MediaMetadata.KEY_ARTIST,t.artist)
                        }
                        val info=MediaInfo.Builder(server.urls[i]).setContentType(files[i].mime)
                            .setMetadata(meta).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED).build()
                        MediaQueueItem.Builder(info).setAutoplay(true).build()
                    }.toTypedArray()
                    shell.graph.castQueue.stop()
                    receiver.queueLoad(items,index,MediaStatus.REPEAT_MODE_REPEAT_OFF,shell.player.position.value,null)
                        .setResultCallback { result ->
                            if(!result.status.isSuccess) {
                                output.stop(server)
                                shell.graph.say("Receiver couldn’t load the saved queue")
                            } else if(output.active.value===server && shell.player.now.value.let { it.playing && it.track?.id==track.id }) shell.player.toggle()
                        }
                } catch(e:Exception) { output.stop(server); throw e }
            }
        }
        SettingRow("Cast saved track","Share a saved file over local HTTP with the selected receiver"){sendSaved(false)}
        SettingRow("Cast saved queue","All songs must be saved. Shares unencrypted audio, titles and artists with the receiver."){sendSaved(true)}
        SettingRow("Previous on receiver"){manager.currentCastSession?.remoteMediaClient?.queuePrev(null)}
        SettingRow("Next on receiver"){manager.currentCastSession?.remoteMediaClient?.queueNext(null)}
    }
    SettingRow("Play or pause receiver") {
        val remote=manager.currentCastSession?.remoteMediaClient
        if(remote==null) shell.graph.say("Choose a receiver first") else if(remote.isPlaying) remote.pause() else remote.play()
    }
    SettingRow("Disconnect receiver") { shell.graph.castQueue.stop(); manager.endCurrentSession(true); output.stop(); enabled=false }
}
