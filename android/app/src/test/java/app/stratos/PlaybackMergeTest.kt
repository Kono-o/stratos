package app.stratos

import app.stratos.cloud.*
import app.stratos.data.CollectionPlayback
import org.junit.Assert.*
import org.junit.Test

class PlaybackMergeTest {
    private val a=listOf("a","b")
    private val b=listOf("c","d")
    private val episode=EpisodeBackup("p",500,900,1,false,"Podcast","Host",listOf(10,20))
    private val base=PlaybackBackup(1,listOf(a),mapOf("x" to CollectionPlayback()),listOf(episode))

    @Test fun independentChangesAndRemovalsConverge() {
        val local=base.copy(groups=listOf(a,b),collections=emptyMap(),
            episodes=listOf(episode.copy(marks=listOf(20,30))))
        val remote=base.copy(groups=emptyList(),collections=base.collections+("y" to CollectionPlayback(crossfade=4)),
            episodes=listOf(episode.copy(updatedAt=2,positionMs=700,marks=listOf(10,40))))
        val merged=reconcilePlayback(base,local,remote)
        assertEquals(listOf(b),merged.groups)
        assertEquals(setOf("y"),merged.collections.keys)
        assertEquals(listOf(40L,30L).sorted(),merged.episodes.single().marks)
        assertEquals(700L,merged.episodes.single().positionMs)
        assertEquals(merged,reconcilePlayback(merged,merged,merged))
    }

    @Test fun firstMergeKeepsLocalOverridesAndRemoteOnlyData() {
        val remote=base.copy(groups=listOf(listOf("a","c"),listOf("d","e")))
        val result=reconcilePlayback(null,base,remote)
        assertEquals(listOf(a,listOf("d","e")),result.groups)
        assertEquals(base.episodes,result.episodes)
    }
}
