package app.stratos.play

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.stratos.Graph
import app.stratos.data.Track
import kotlinx.coroutines.*
import kotlin.math.sqrt

internal fun overlapMs(a: Track, b: Track, seconds: Int, groups: List<List<String>>): Long {
    if (seconds<=0 || a.isEpisode || b.isEpisode || a.id==b.id) return 0
    if (a.albumId!=null && a.albumId==b.albumId ||
        !a.album.isNullOrBlank() && a.album==b.album && a.artist==b.artist) return 0
    if (groups.any { group -> group.indexOf(a.id).let { it>=0 && group.getOrNull(it+1)==b.id } }) return 0
    return minOf(seconds.coerceAtMost(10)*1000L,a.durationMs/3,b.durationMs/3).takeIf { it>=1000 } ?: 0
}

@OptIn(UnstableApi::class)
internal class Transitions(
    val main:ExoPlayer, val graph:Graph, scope:CoroutineScope, val create:()->ExoPlayer
):Player.Listener {
    private var incoming:ExoPlayer?=null
    private var target:String?=null
    private var attempted=false
    private var base=1f
    private var handingOver=false
    private var heardMs=0L
    private val job=scope.launch {
        while(isActive){
            tick()
            delay(if (incoming!=null) 40L else if (main.isPlaying && graph.prefs.settings.value.let { (it.collections[graph.player.collection]?.crossfade ?: it.crossfade)>0 }) 400L else 1500L)
        }
    }
    init { main.addListener(this) }

    private fun tick(){
        if(handingOver) return
        val settings=graph.prefs.settings.value
        val music=graph.player
        val fade=(settings.collections[music.collection]?.crossfade ?: settings.crossfade).coerceIn(0,10)
        val index=main.currentMediaItemIndex
        val tracks=music.queue.value
        val current=tracks.getOrNull(index)
        val next=tracks.getOrNull(index+1)
        val remaining=main.duration-main.currentPosition
        // ExoPlayer can report the final position for several ticks before dispatching
        // the transition. Keep the overlap alive until the new item is actually selected.
        if (remaining<=0 && incoming!=null && main.isPlaying && target==next?.id && fade>0 &&
            main.nextMediaItemIndex==index+1 && main.repeatMode!=Player.REPEAT_MODE_ONE) return
        if(!main.isPlaying || fade==0 || main.repeatMode==Player.REPEAT_MODE_ONE || main.nextMediaItemIndex!=index+1 ||
            current==null || next==null || remaining<=0 || remaining>fade*1000+3500 ||
            main.currentMediaItem?.mediaId!=current.id || main.getMediaItemAt(index+1).mediaId!=next.id){
            clear()
            if(remaining>fade*1000+3500) attempted=false
            return
        }
        val length=overlapMs(current,next,fade,settings.songGroups)
        if(length==0L || remaining>length+3500 || target!=null && target!=next.id){clear();return}
        if(incoming==null && !attempted && remaining>500) {
            attempted=true
            base=main.volume
            target=next.id
            incoming=create().also {
                it.volume=0f
                it.setMediaItem(next.toMediaItem())
                it.prepare()
            }
        }
        val other=incoming ?: return
        if(other.playerError!=null || other.playbackState==Player.STATE_ENDED){ clear();return }
        if(remaining>length || other.playbackState!=Player.STATE_READY) return
        if(!other.playWhenReady) other.play()
        if(!other.isPlaying) return
        heardMs=other.currentPosition
        val f=(1f-remaining.toFloat()/length).coerceIn(0f,1f)
        other.volume=base*sqrt(f)
        main.volume=base*sqrt(1f-f)
    }
    override fun onMediaItemTransition(item:MediaItem?,reason:Int){
        val other=incoming
        attempted=false
        val consumed=maxOf(heardMs,other?.currentPosition ?: 0L)
        if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && consumed>0 && target==item?.mediaId){
            handingOver=true
            main.volume=0f
            main.seekTo(consumed)
        }
        clear()
    }
    override fun onIsPlayingChanged(isPlaying:Boolean){
        if(!isPlaying && !handingOver) { clear();attempted=false }
    }
    override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int) {
        if(reason==Player.DISCONTINUITY_REASON_SEEK && !handingOver) { clear();attempted=false }
    }
    private fun clear(){
        val player=incoming ?: return
        incoming=null
        target=null
        heardMs=0L
        player.release()
        main.volume=base
        handingOver=false
    }
    fun close(){ job.cancel();main.removeListener(this);clear() }
}
