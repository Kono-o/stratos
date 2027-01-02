package app.stratos.cloud

import app.stratos.data.PlayRow
import app.stratos.data.Track
import kotlinx.serialization.Serializable

private val ytId=Regex("yt:[A-Za-z0-9_-]{11}")
private val eventKey=Regex("[a-f0-9]{32}")

@Serializable
internal data class HistoryEvent(
    val event:String,val trackId:String,val at:Long,val listenedMs:Long,
    val title:String,val artist:String,val album:String?=null,val genre:String?=null,
    val releaseDate:String?=null,val offsetMinutes:Int?=null
) {
    fun row()=PlayRow(trackId=trackId,at=at,listenedMs=listenedMs,eventId=event,
        offsetMinutes=offsetMinutes,pending=false,remote=true)
    fun track()=Track(trackId,title,artist,album=album,genre=genre,releaseDate=releaseDate,canSave=true)
}

internal fun PlayRow.upload(track:Track?):HistoryEvent? {
    if(remote || !pending || !ytId.matches(trackId) || eventId==null || !eventKey.matches(eventId) ||
        track?.isEpisode==true || at<0 || listenedMs<10000) return null
    return HistoryEvent(eventId,trackId,at,listenedMs.coerceAtMost(604800000L),
        track?.title?.take(400) ?: trackId,track?.artist?.take(400).orEmpty(),
        track?.album?.take(400),track?.genre?.take(100),track?.releaseDate?.take(50),
        offsetMinutes?.takeIf { it in -1080..1080 })
}

@Serializable internal data class HistoryPage(val cursor:Long,val events:List<HistoryEvent>,val more:Boolean)
