package app.stratos.play

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.stratos.Graph
import app.stratos.data.Track
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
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
    /** The next song is already being heard from [incoming] while [main] catches up with it. */
    var handingOver=false
        private set
    private var deadline=0L
    private var swapFrom=0L
    private var alignments=0
    private var lead=0L
    private var ownSeeks=0
    private val wanted=MutableStateFlow(false)
    // Nothing can overlap while paused, so nothing is checked.
    private val job=scope.launch {
        wanted.collectLatest { on -> while(on){
            tick()
            delay(when {
                handingOver -> 20L
                incoming!=null -> 40L
                graph.prefs.settings.value.let { (it.collections[graph.player.collection]?.crossfade ?: it.crossfade)>0 } -> 400L
                else -> 3000L
            })
        } }
    }
    init { main.addListener(this) }
    override fun onEvents(player:Player,events:Player.Events){
        wanted.value=main.playWhenReady && main.playbackState!=Player.STATE_IDLE && main.playbackState!=Player.STATE_ENDED
    }

    /** Keeps the song sounding from [incoming] until [main] is ready at the same moment, then swaps them quickly. */
    private fun handOver(){
        val other=incoming
        val now=SystemClock.elapsedRealtime()
        if(other==null || main.playerError!=null || other.playerError!=null || other.playbackState==Player.STATE_ENDED || now>deadline){ clear();return }
        if(!main.isPlaying || !other.isPlaying) return
        if(swapFrom==0L){
            val drift=other.currentPosition-main.currentPosition
            if(abs(drift)>25 && alignments<3){ alignments++; align(drift); return }
            swapFrom=now
        }
        val f=((now-swapFrom)/80f).coerceIn(0f,1f)
        main.volume=base*f
        other.volume=base*(1f-f)
        if(f>=1f) clear()
    }
    /** Seeking takes a moment, so aim ahead by as much as the last attempt missed. */
    private fun align(missed:Long){
        val other=incoming ?: return
        lead=(lead+missed).coerceIn(0,1500)
        ownSeeks++
        main.seekTo(other.currentPosition+lead)
    }

    private fun tick(){
        if(handingOver) return handOver()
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
        if(!main.isPlaying || fade==0 || main.pauseAtEndOfMediaItems || main.repeatMode==Player.REPEAT_MODE_ONE || main.nextMediaItemIndex!=index+1 ||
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
        val f=(1f-remaining.toFloat()/length).coerceIn(0f,1f)
        other.volume=base*sqrt(f)
        main.volume=base*sqrt(1f-f)
    }
    override fun onMediaItemTransition(item:MediaItem?,reason:Int){
        val other=incoming
        attempted=false
        if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && other!=null && target==item?.mediaId && other.playWhenReady && other.currentPosition>0){
            handingOver=true
            deadline=SystemClock.elapsedRealtime()+6000
            swapFrom=0; alignments=0; lead=0
            main.volume=0f
            other.volume=base
            align(60)
        } else clear()
    }
    // Buffering also counts as not playing, so a pause is recognised by what was asked for.
    override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
        if(!playWhenReady){ clear();attempted=false }
    }
    override fun onIsPlayingChanged(isPlaying:Boolean){
        if(!isPlaying && !handingOver){ clear();attempted=false }
    }
    override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int){
        if(reason!=Player.DISCONTINUITY_REASON_SEEK) return
        if(ownSeeks>0){ ownSeeks--; return }
        clear();attempted=false
    }
    private fun clear(){
        handingOver=false
        ownSeeks=0
        val player=incoming ?: return
        incoming=null
        target=null
        player.release()
        main.volume=base
    }
    fun close(){ job.cancel();main.removeListener(this);clear() }
}
