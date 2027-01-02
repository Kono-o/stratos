package app.stratos.cloud

import app.stratos.data.Track
import kotlinx.serialization.Serializable

@Serializable
data class TransferTrack(val id:String,val title:String,val artist:String,val durationMs:Long,val episode:Boolean=false) {
    fun track()=Track(id,title,artist,durationMs=durationMs,canSave=true,releaseType=if(episode) "Podcast episode" else null)
}

@Serializable
data class TransferQueue(val tracks:List<TransferTrack>,val index:Int,val positionMs:Long,val pins:Set<Int>,val playing:Boolean,val repeat:Int=0,val ranks:List<Int>?=null) {
    init {
        require(repeat in 0..2 && (ranks==null || ranks.sorted()==tracks.indices.toList()))
        require(index in tracks.indices && tracks.size<=2000 && pins.all { it in tracks.indices })
        require(tracks.all { video.matches(it.id) })
    }
    companion object {
        private val video=Regex("yt:[A-Za-z0-9_-]{11}")
        fun capture(queue:List<Track>,index:Int,position:Long,pins:Set<Int>,playing:Boolean,repeat:Int=0,ranks:List<Int>?=null):TransferQueue {
            require(index in queue.indices && video.matches(queue[index].id)) { "Choose a YouTube Music song or podcast first" }
            val order=queue.indices.filter { video.matches(queue[it].id) }
            require(order.size<=2000) { "Transfer up to 2,000 songs at once" }
            val songs=order.map { queue[it].let { t -> TransferTrack(t.id,t.title.take(400),t.artist.take(400),
                t.durationMs.coerceIn(0,604800000),t.isEpisode) } }
            val restored=ranks?.takeIf { it.size==queue.size }?.let { original ->
                val sorted=order.sortedBy { original[it] }.withIndex().associate { it.value to it.index }
                order.map { sorted.getValue(it) }
            }
            return TransferQueue(songs,order.indexOf(index),position.coerceIn(0,604800000),
                order.indices.filterTo(mutableSetOf()){order[it] in pins},playing,repeat,restored)
        }
    }
}
@Serializable data class Handoff(val revision:String,val data:TransferQueue)
