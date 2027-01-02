package app.stratos.cloud

import app.stratos.data.Track
import kotlinx.serialization.Serializable

@Serializable
data class SharedSong(val id:String, val title:String, val artist:String, val durationMs:Long,val genre:String?=null,val decade:Int?=null) {
    fun track() = Track(id,title,artist,durationMs=durationMs,canSave=true,genre=genre)
    companion object {
        fun from(t: Track): SharedSong? {
            if (!t.id.matches(Regex("yt:[A-Za-z0-9_-]{11}")) || t.isEpisode || t.title.isBlank()) return null
            return SharedSong(t.id,t.title.trim().take(400),t.artist.take(400),t.durationMs.coerceIn(0,604800000))
        }
    }
}

@Serializable data class ProfileShare(val category:String,val label:String,val percent:Int)

@Serializable data class RoomMember(val handle:String,val accepted:Boolean,val editor:Boolean)

@Serializable
data class Room(
    val id:String, val revision:Int, val owner:String, val guest:String?=null, val name:String,
    val kind:String, val accepted:Boolean, val mine:Boolean, val editor:Boolean,
    val tracks:List<SharedSong> = emptyList(), val playing:Boolean=false, val current:String="",
    val position:Long=0, val votes:Map<String,Int> = emptyMap(), val undo:Boolean=false,
    val yourTaste:List<ProfileShare> = emptyList(), val peerTaste:List<ProfileShare> = emptyList(),
    val sections:List<app.stratos.data.SmartRule> = emptyList(),
    val links:List<String> = emptyList(),
    val members:List<RoomMember> = emptyList(),
    val hostOffer:String?=null,val canAcceptHost:Boolean=false,
    val scores:List<Int> = emptyList(), val sharedArtists:List<String> = emptyList(),
    val sharedGenres:List<String> = emptyList(),val sharedDecades:List<Int> = emptyList(),
    val compatibility:Int = -1, val history:List<String> = emptyList()
) {
    val live get() = kind=="party" || kind=="device"
    val peer get() = if (mine) guest else owner
}

/** Estimate the response leg only. Never project into a song the server hasn't selected. */
internal fun Room.compensate(roundTripMs:Long):Room {
    if(!playing) return this
    val duration=tracks.find { it.id==current }?.durationMs ?: return this
    val target=position+(roundTripMs/2).coerceIn(0,750)
    return copy(position=if(duration>0) minOf(duration,target) else target)
}

internal fun Room.pollDelay():Long {
    if(!playing) return 6000
    val length=tracks.find { it.id==current }?.durationMs ?: 0
    return if(length>0) (length-position+80).coerceIn(500,3000) else 3000
}
