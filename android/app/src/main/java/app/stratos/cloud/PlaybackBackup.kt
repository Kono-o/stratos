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

/** Reconcile edits against the last successful sync. Local changes win a same-key conflict. */
internal fun reconcilePlayback(base:PlaybackBackup?,local:PlaybackBackup,remote:PlaybackBackup):PlaybackBackup {
    val options=remote.collections.toMutableMap()
    val old=base?.collections.orEmpty()
    for(key in old.keys+local.collections.keys) {
        val value=local.collections[key]
        if(value!=old[key]) {
            val before=old[key]
            val other=options[key]
            when {
                value==null -> options.remove(key)
                before==null || other==null -> options[key]=value
                else -> options[key]=CollectionPlayback(
                    order=if(value.order==before.order) other.order else value.order,
                    offline=if(value.offline==before.offline) other.offline else value.offline,
                    linked=if(value.linked==before.linked) other.linked else value.linked,
                    skipExplicit=if(value.skipExplicit==before.skipExplicit) other.skipExplicit else value.skipExplicit,
                    crossfade=if(value.crossfade==before.crossfade) other.crossfade else value.crossfade)
            }
        }
    }
    val prior=base?.groups.orEmpty().toSet()
    val here=local.groups.toSet()
    val groups=mergeGroups(local.groups.filterNot { it in prior },
        remote.groups.filter { it !in prior || it in here })
    val episodes=remote.episodes.associateBy { it.trackId }.toMutableMap()
    val last=base?.episodes.orEmpty().associateBy { it.trackId }
    for(entry in local.episodes) {
        val other=episodes[entry.trackId]
        val previous=last[entry.trackId]
        val latest=if(other!=null && other.updatedAt>entry.updatedAt) other else entry
        val oldMarks=previous?.marks.orEmpty().toSet()
        val marks=if(other==null) entry.marks else
            ((other.marks - (oldMarks-entry.marks)) + (entry.marks-oldMarks)).distinct().takeLast(30).sorted()
        episodes[entry.trackId]=latest.copy(marks=marks)
    }
    return PlaybackBackup(1,groups,options,episodes.values.sortedByDescending { it.updatedAt }.take(500))
}
