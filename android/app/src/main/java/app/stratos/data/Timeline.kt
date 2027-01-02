package app.stratos.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class PlayDetail(
    val outcome:String,
    val positionMsByTwelfth:List<Long> = emptyList(),
    val pauses:Int=0,
    val seeks:Int=0,
    val backwardMs:Long=0,
    val durationMs:Long=0,
    val offsetMinutes:Int?=null,
)

internal data class TimelinePlay(val track:Track,val at:Long,val ms:Long,val session:String,val detail:PlayDetail)

internal data class ListeningSession(val plays:List<TimelinePlay>) {
    val duration=plays.sumOf { it.ms }
    val first=plays.first()
    val longestRepeat:Int = run {
        var run=0
        var last:String?=null
        var best=0
        for(play in plays) {
            run=if(last==play.track.id) run+1 else 1
            last=play.track.id
            best=maxOf(best,run)
        }
        best
    }
}

/** Preserve repeated songs. A configured break in the same player process starts a fresh session. */
internal fun sessions(rows:List<TimelinePlay>,breakMinutes:Int=30):List<ListeningSession> {
    val groups=mutableListOf<MutableList<TimelinePlay>>()
    for(row in rows.sortedBy { it.at }) {
        val prior=groups.lastOrNull()?.last()
        if(prior==null || prior.session!=row.session || row.at-prior.at-prior.ms>=breakMinutes.coerceIn(1,180)*60000L)
            groups.add(mutableListOf())
        groups.last().add(row)
    }
    return groups.asReversed().map(::ListeningSession)
}

internal data class Passage(val start:Long,val end:Long,val listened:Long)

internal fun mostPlayedPassage(plays:List<TimelinePlay>):Passage? {
    val buckets=LongArray(12)
    val duration=plays.firstOrNull { it.detail.durationMs>0 }?.detail?.durationMs ?: return null
    for(play in plays) {
        val detail=play.detail
        if(detail.durationMs!=duration || detail.positionMsByTwelfth.size!=12) continue
        for(i in buckets.indices) buckets[i]+=detail.positionMsByTwelfth[i].coerceAtLeast(0)
    }
    val index=buckets.indices.maxBy { buckets[it] }
    if(buckets[index]==0L || buckets.all { it==buckets[index] }) return null
    return Passage(duration*index/12,duration*(index+1)/12,buckets[index])
}

internal suspend fun Library.timeline(period:Period,breakMinutes:Int=30):List<ListeningSession> = withContext(Dispatchers.Default) {
    val rows=dao.timeline(period.start,period.now)
    val tracks=rows.map { it.trackId }.distinct().chunked(250).flatMap { dao.trackRows(it) }
        .mapNotNull { decodeTrack(it.json) }.associateBy { it.id }
    sessions(rows.mapNotNull { row ->
        val t=tracks[row.trackId] ?: return@mapNotNull null
        val detail=runCatching { AppJson.decodeFromString<PlayDetail>(row.details) }.getOrNull() ?: return@mapNotNull null
        TimelinePlay(t,row.startedAt,row.listenedMs,row.sessionId,detail)
    },breakMinutes)
}
