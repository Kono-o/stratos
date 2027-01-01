package app.stratos.data

import kotlinx.serialization.Serializable

@Serializable data class Chapter(val at:Long,val title:String)

private val timestamp = Regex("""^\s*\[?(?:(\d{1,2}):)?(\d{1,3}):([0-5]\d)\]?\s*[-–—:|]?\s+(.{1,150})$""")

internal fun chapters(description:String,durationMs:Long):List<Chapter> {
    val marks = mutableListOf<Chapter>()
    for (line in description.take(32000).lineSequence()) {
        val (hours,minutes,seconds,title)=timestamp.matchEntire(line)?.destructured ?: continue
        if(hours.isNotEmpty() && minutes.toLong()>=60) continue
        val at=((hours.toLongOrNull() ?: 0)*3600+minutes.toLong()*60+seconds.toLong())*1000
        if (durationMs>0 && at>=durationMs || title.isBlank() || at<=(marks.lastOrNull()?.at ?: -1)) continue
        marks.add(Chapter(at,title.trim()))
        if(marks.size==100) break
    }
    return marks.takeIf { it.size>=2 }.orEmpty()
}

internal fun newEpisodes(previous:List<String>?, current:List<Track>):List<Track> {
    if(current.isEmpty()) return emptyList()
    if(previous==null) return current.take(1)
    val known=previous.toHashSet()
    return current.takeWhile { it.id !in known }.distinctBy { it.id }.take(5)
}
