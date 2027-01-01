package app.stratos.cloud

import app.stratos.data.CollectionPlayback
import app.stratos.data.EpisodeProgress
import kotlinx.serialization.Serializable

@Serializable
internal data class EpisodeBackup(
    val trackId:String,val positionMs:Long,val durationMs:Long,val updatedAt:Long,val finished:Boolean,
    val title:String,val artist:String,val marks:List<Long> = emptyList()
) {
    fun progress()=EpisodeProgress(trackId,positionMs,durationMs,updatedAt,finished)
}

@Serializable
internal data class PlaybackBackup(
    val version:Int,val groups:List<List<String>>,val collections:Map<String,CollectionPlayback>,
    val episodes:List<EpisodeBackup>
)

internal fun mergeGroups(local:List<List<String>>,remote:List<List<String>>):List<List<String>> {
    val used=local.flatten().toMutableSet()
    return local+remote.filter { group ->
        group.size>=2 && group.distinct().size==group.size && group.none { it in used } && used.addAll(group)
    }
}
