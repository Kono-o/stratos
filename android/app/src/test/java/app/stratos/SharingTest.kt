package app.stratos

import app.stratos.cloud.*
import app.stratos.data.*
import app.stratos.play.overlapMs
import org.junit.Test
import org.junit.Assert.*

class SharingTest {
    val a=Track("yt:abcdefghijk","Alpha","One",durationMs=120000)
    val b=Track("yt:12345678901","Beta","Two",durationMs=15000)
    @Test fun downloadCapsAvoidOverflowAndRespectExactLimit() {
        assertTrue(fitsBudget(0,Long.MAX_VALUE,0))
        assertTrue(fitsBudget(1024,1073741824L-1024,1))
        assertFalse(fitsBudget(1024,1073741824L,1))
        assertFalse(fitsBudget(1024,Long.MAX_VALUE,1))
    }
    @Test fun queueRefreshPreservesPinnedAndLinkedEntries(){
        val q=app.stratos.play.QueueEdit(listOf(a,b,a.copy(id="keep"),b.copy(id="replace")),0,pins=setOf(2))
        val fresh=a.copy(id="new")
        val result=q.refresh(listOf(a,b,fresh),listOf(listOf(a.id,b.id)))
        assertEquals(q.tracks.take(3)+fresh,result.tracks)
        assertEquals(q.pins,result.pins)
        assertEquals(result,result.refresh(listOf(a,fresh),emptyList()))
    }
    @Test fun soundProfileDoesNotOverwritePrivacyOrOfflineSettings() {
        val s=Settings(mono=true,eqOn=true,crossfeed=20,preampDb=-6)
        val local=Settings(offlineMode=true,detailedHistory=false)
        val result=SoundProfile.capture(s).applyTo(local)
        assertEquals(s.copy(offlineMode=true,detailedHistory=false),result)
    }
    @Test fun transitionBoundaries() {
        assertEquals(5000L,overlapMs(a,b,10,emptyList()))
        assertEquals(0L,overlapMs(a,b,4,listOf(listOf(a.id,b.id))))
        assertEquals(0L,overlapMs(a,b.copy(releaseType="Podcast episode"),4,emptyList()))
        assertEquals(0L,overlapMs(a.copy(albumId="x"),b.copy(albumId="x"),4,emptyList()))
        assertEquals(0L,overlapMs(a,b.copy(durationMs=0),4,emptyList()))
        assertEquals(0L,overlapMs(a,b,0,emptyList()))
    }
    @Test fun sharingDoesNotForwardLocalPathsOrEpisodeHistory() {
        assertNull(SharedSong.from(a.copy(id="local:private")))
        assertNull(SharedSong.from(a.copy(releaseType="Podcast episode")))
        val t=SharedSong.from(a.copy(art="file:///private",page="https://example.org"))!!.track()
        assertNull(t.art)
        assertNull(t.page)
        assertEquals(a.id,t.id)
    }
    @Test fun groupMergeKeepsLocalOrderingAndIsIdempotent(){
        val local=listOf(listOf("a","b"))
        val remote=listOf(listOf("b","c"),listOf("c","d"),listOf("d","e"),listOf("x","x"))
        val first=mergeGroups(local,remote)
        assertEquals(local+listOf(listOf("c","d")),first)
        assertEquals(first,mergeGroups(first,remote))
    }
}
