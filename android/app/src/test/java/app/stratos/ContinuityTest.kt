package app.stratos

import app.stratos.cloud.*
import app.stratos.data.*
import app.stratos.play.QueueOrder
import app.stratos.play.QueueEdit
import org.junit.Assert.*
import org.junit.Test

class ContinuityTest {
    private val first=Track("yt:abcdefghijk","Morning","Test",album="One",genre="Rock")
    private val episode=first.copy(id="yt:12345678901",releaseType="Podcast episode")
    private val local=first.copy(id="local:file")
    @Test fun savedFallbackScansBoundedPagesWithoutRetryingFailedIds() = kotlinx.coroutines.runBlocking {
        val queue=listOf(first,first)+List(405){ first.copy(id="unavailable$it") }+listOf(local,episode)
        var calls=0
        val next=app.stratos.play.nextSaved(queue,0) { ids ->
            assertTrue(ids.size<=400 && first.id !in ids)
            calls++
            ids.filter { it==local.id || it==episode.id }.reversed()
        }
        assertEquals(407,next)
        assertEquals(2,calls)
        assertNull(app.stratos.play.nextSaved(queue,queue.lastIndex){error("no wrap")})
    }
    @Test fun artistOverridesRespectGlobalSettings() {
        val s=Settings(releasePlaylist="p",releaseAlerts=true,mutedReleases=setOf("a"),excludedReleases=setOf("b"))
        assertFalse(s.alertFor("a"))
        assertEquals("p",s.releaseTarget("a"))
        assertTrue(s.alertFor("b"))
        assertNull(s.releaseTarget("b"))
        assertFalse(Settings().alertFor("c"))
        assertNull(Settings().releaseTarget("c"))
    }
    @Test fun queuePreservesDuplicatePositionsAndPinIndices() {
        val transfer=TransferQueue.capture(listOf(local,first,episode,local,first),2,13500,setOf(0,3,4),true,2,listOf(3,1,0,2,4))
        assertEquals(listOf(first.id,episode.id,first.id),transfer.tracks.map { it.id })
        assertEquals(1,transfer.index)
        assertEquals(2,transfer.repeat)
        assertEquals(listOf(1,0,2),transfer.ranks)
        assertEquals(setOf(2),transfer.pins)
        assertTrue(transfer.tracks[1].track().isEpisode)
        assertEquals(transfer,AppJson.decodeFromString<TransferQueue>(AppJson.encodeToString(transfer)))
        assertTrue(runCatching { TransferQueue.capture(listOf(local),0,0,emptySet(),false) }.isFailure)
    }
    @Test fun localAndRemoteEventsAreNeverReuploaded() {
        val play=PlayRow(trackId=first.id,at=1,listenedMs=10000,eventId="a".repeat(32),offsetMinutes=330)
        val event=play.upload(first)!!
        assertEquals(330,event.offsetMinutes)
        assertNull(event.row().upload(first))
        assertNull(play.copy(trackId=local.id).upload(local))
        assertNull(play.copy(trackId=episode.id).upload(episode))
        assertNull(play.copy(pending=false).upload(first))
    }
    @Test fun groupedConditionsAndExclusionsRoundTrip() {
        val genre=ConditionGroup(listOf(Condition(MatchField.GENRE,"jazz"),Condition(MatchField.GENRE,"rock")),true)
        val title=ConditionGroup(listOf(Condition(MatchField.TITLE,"morning",true)))
        val rule=SmartRule(groups=listOf(genre,title))
        val pool=listOf(first,first.copy(id="2",title="Night"),first.copy(id="3",genre="Pop")).map { RuleSong(it,false,true) }
        assertEquals(listOf("2"),rule.select(pool,emptyMap(),emptySet()).map { it.id })
        assertEquals(2,rule.copy(anyGroup=true).select(pool,emptyMap(),emptySet()).size)
        assertEquals(listOf(rule),listOf(rule).encodeSections().smartSections())
        assertFalse(rule.copy(groups=List(7){genre}).valid)
    }
    @Test fun differentPreferencesOnOneAlbumMerge() {
        val base=PlaybackBackup(1,emptyList(),mapOf("x" to CollectionPlayback()),emptyList())
        val here=base.copy(collections=mapOf("x" to CollectionPlayback(crossfade=4)))
        val there=base.copy(collections=mapOf("x" to CollectionPlayback(skipExplicit=true)))
        assertEquals(CollectionPlayback(crossfade=4,skipExplicit=true),reconcilePlayback(base,here,there).collections["x"])
    }

    @Test fun prioritiesMoveWholeGroupsAndAutoplayDoesNotPin() {
        val pool=List(8){first.copy(id="t$it",artist="artist$it")}
        val links=listOf(listOf("t4","t2"))
        for(balanced in listOf(true,false)){
            val plan=QueueOrder.plan(pool,links,true,balanced,priority=setOf("t2"))
            assertEquals(listOf(4,2),plan.take(2))
            assertEquals(pool.indices.toList(),plan.sorted())
        }
        val before=QueueEdit(pool.take(2),0,pins=setOf(1))
        val after=before.extend(pool+episode,links)
        assertEquals(setOf(1),after.pins)
        assertEquals(listOf("t0","t1","t3","t5","t6","t7"),after.tracks.map { it.id })
    }

    @Test fun multiDiscNeedsEverySlotOnEveryDisc() {
        val songs=List(4){i->local.copy(id="local:$i",trackNumber=i%2+1,trackCount=2,discNumber=i/2+1,discCount=2)}
        assertEquals(songs,albumLinks(songs.reversed()).single().songs)
        assertTrue(albumLinks(songs.take(2)).isEmpty())
        assertTrue(albumLinks(songs.dropLast(1)).isEmpty())
    }
}
