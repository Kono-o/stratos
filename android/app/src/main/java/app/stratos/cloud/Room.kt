package app.stratos.cloud

import app.stratos.data.Track
import kotlinx.serialization.Serializable

@Serializable
data class SharedSong(val id:String, val title:String, val artist:String, val durationMs:Long) {
    fun track() = Track(id,title,artist,durationMs=durationMs,canSave=true)
    companion object {
        fun from(t: Track): SharedSong? {
            if (!t.id.matches(Regex("yt:[A-Za-z0-9_-]{11}")) || t.isEpisode || t.title.isBlank()) return null
            return SharedSong(t.id,t.title.trim().take(400),t.artist.take(400),t.durationMs.coerceIn(0,604800000))
        }
    }
}

@Serializable data class RoomMember(val handle:String,val accepted:Boolean,val editor:Boolean)

@Serializable
data class Room(
    val id:String, val revision:Int, val owner:String, val guest:String?=null, val name:String,
    val kind:String, val accepted:Boolean, val mine:Boolean, val editor:Boolean,
    val tracks:List<SharedSong> = emptyList(), val playing:Boolean=false, val current:String="",
    val position:Long=0, val votes:Map<String,Int> = emptyMap(), val undo:Boolean=false,
    val members:List<RoomMember> = emptyList(),
    val hostOffer:String?=null,val canAcceptHost:Boolean=false,
    val scores:List<Int> = emptyList(), val sharedArtists:List<String> = emptyList(),
    val compatibility:Int = -1, val history:List<String> = emptyList()
) {
    val live get() = kind=="party" || kind=="device"
    val peer get() = if (mine) guest else owner
}
