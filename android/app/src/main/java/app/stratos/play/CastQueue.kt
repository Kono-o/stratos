package app.stratos.play

import app.stratos.Graph
import app.stratos.data.Track
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import com.google.android.gms.common.images.WebImage
import androidx.core.net.toUri
import app.stratos.source.CoverArt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.UUID

internal fun onlineTail(queue:List<Track>,index:Int):List<Track> {
    require(index in queue.indices && queue[index].id.startsWith("yt:")) { "Start with an online track." }
    return queue.subList(index,queue.size).filter { it.id.startsWith("yt:") }
}

/** Application-scoped sender. Keep one lookahead and never retain an Activity or a Compose screen. */
internal class CastQueue(private val graph:Graph) {
    private var job:Job?=null
    fun stop() { job?.cancel(); job=null }

    fun send(manager:SessionManager) {
        val receiver=manager.currentCastSession?.remoteMediaClient ?: error("Choose a receiver first")
        val state=graph.player.now.value
        val source=graph.player.queue.value
        val songs=onlineTail(source,state.index)
        val privacy=graph.prefs.privacy
        val generation=privacy.session.value.generation
        val session=UUID.randomUUID().toString()
        fun valid()=manager.currentCastSession?.remoteMediaClient===receiver &&
            privacy.canRecord(generation) && privacy.canSaveQueue() && !graph.prefs.settings.value.offlineMode
        check(valid()) { "Choose a public listening queue first" }
        stop()
        job=graph.scope.launch(Dispatchers.Main) {
            val changes=Channel<Unit>(Channel.CONFLATED)
            val callback=object:RemoteMediaClient.Callback() {
                override fun onStatusUpdated() { changes.trySend(Unit) }
                override fun onMetadataUpdated() { changes.trySend(Unit) }
            }
            val owner=coroutineContext.job
            val guard=launch {
                combine(privacy.session,graph.prefs.settings) { mode,settings ->
                    mode.generation!=generation || settings.offlineMode
                }.first { it }
                owner.cancel()
            }
            fun current():Int?=receiver.mediaInfo?.customData?.takeIf { it.optString("session")==session }
                ?.optInt("index",-1)?.takeIf { it in songs.indices }
            try {
                receiver.registerCallback(callback)
                var sent = -1
                while(valid() && sent<songs.lastIndex) {
                    ensureActive()
                    if(sent>=0) {
                        if(withTimeoutOrNull(15*60_000L){ changes.receive() }==null) break
                        if(!valid()) break
                        val at=current() ?: continue
                        if(at!=sent) continue
                    }
                    val index=sent+1
                    val track=songs[index]
                    val url=withContext(Dispatchers.IO) { graph.catalog.stream(track.id) }
                    if(!valid() || (sent>=0 && current()!=sent)) break
                    val address=url.toHttpUrl()
                    require(address.isHttps)
                    val meta=MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                        putString(MediaMetadata.KEY_TITLE,track.title)
                        putString(MediaMetadata.KEY_ARTIST,track.artist)
                        track.art?.takeIf { it.startsWith("https://") }?.let { addImage(WebImage(CoverArt.at(it,1200).toUri())) }
                    }
                    val info=MediaInfo.Builder(url).setMetadata(meta).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                        .setCustomData(JSONObject().put("session",session).put("index",index))
                        .setContentType(address.queryParameter("mime")?.substringBefore(';') ?: "audio/mp4").build()
                    val item=MediaQueueItem.Builder(info).setAutoplay(true).build()
                    if(index==0) {
                        if(graph.player.queue.value!==source || graph.player.now.value.index!=state.index) break
                        receiver.queueLoad(arrayOf(item),0,MediaStatus.REPEAT_MODE_REPEAT_OFF,graph.player.position.value,null).checkLoad()
                        graph.output.stop()
                        if(valid() && graph.player.queue.value===source && graph.player.now.value.let { it.index==state.index && it.playing })
                            graph.player.toggle()
                        changes.trySend(Unit)
                    } else receiver.queueAppendItem(item,null).checkLoad()
                    sent=index
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { graph.say("Couldn’t continue the Cast queue. Check the receiver and reconnect.") }
            finally {
                guard.cancel()
                changes.close()
                runCatching { receiver.unregisterCallback(callback) }
            }
        }
    }
}

private suspend fun PendingResult<RemoteMediaClient.MediaChannelResult>.checkLoad() {
    val success=CompletableDeferred<Boolean>()
    setResultCallback { success.complete(it.status.isSuccess) }
    check(withTimeoutOrNull(20000){ success.await() }==true)
}
