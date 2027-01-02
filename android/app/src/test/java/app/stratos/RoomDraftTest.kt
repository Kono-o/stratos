package app.stratos

import app.stratos.cloud.*
import app.stratos.data.*
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class RoomDraftTest {
    private fun songs(ids:String)=ids.map { SharedSong(it.toString(),it.toString(),"",10000) }
    private fun merge(local:String,remote:String,links:String="")=
        mergeDraft(songs("abcd").map { it.id },songs(local),songs(remote),links.map { it.toString() })
    private fun DraftPreview.ids()=songs.joinToString(""){it.id}

    @Test fun storageReviewProtectsImportsEpisodesAndUncertainPins() {
        val song=Track("yt:test","Song","A")
        assertTrue(reviewableMusic(song,emptySet()))
        assertFalse(reviewableMusic(song.copy(id="local:mine"),emptySet()))
        assertFalse(reviewableMusic(song.copy(releaseType="Podcast episode"),emptySet()))
        assertFalse(reviewableMusic(song,setOf("album")))
        assertFalse(reviewableMusic(song.copy(albumId="album"),setOf("album")))
        assertTrue(reviewableMusic(song.copy(albumId="other"),setOf("album")))
    }

    @Test fun independentChangesCombine() {
        assertEquals("baxdc",merge("baxcd","abdc").ids())
        assertEquals("axycd",merge("aycd","abxcd").ids())
        assertEquals("abcdx",merge("abcdx","abcdx").ids())
        assertEquals("ad",merge("abd","acd").ids())
    }
    @Test fun conflictingOrderAndDeletionAreReported() {
        assertNotNull(merge("bacd","acbd").conflict)
        assertNotNull(merge("acd","bacd").conflict)
        assertNotNull(merge("axbcd","abcdx").conflict)
        assertNotNull(merge("axbcd","abcd","a").conflict)
        assertEquals("cd",merge("cd","abcd","a").ids())
    }
    @Test fun unchangedSideNeverRevertsTheOther() {
        listOf("dcba","cad","xyz","abcdx","xbacy","b").forEach {
            assertEquals(it,merge("abcd",it).ids())
            assertEquals(it,merge(it,"abcd").ids())
        }
    }
    @Test fun roomTimingIsBoundedAndDoesNotAdvancePausedPlayback() {
        val r=Room("id",1,"host",name="Test",kind="party",accepted=true,mine=true,editor=true,
            tracks=songs("ab"),current="a",playing=true,position=9500)
        assertEquals(9600L,r.compensate(200).position)
        assertEquals(10000L,r.compensate(9000).position)
        assertEquals(580L,r.pollDelay())
        assertEquals(3000L,r.copy(position=0).pollDelay())
        assertEquals(9500L,r.copy(playing=false).compensate(1000).position)
        assertEquals(6000L,r.copy(playing=false).pollDelay())
    }
    @Test fun monthBucketsSeparateYearsAndUseLocalMidnight() {
        val hours=ListeningHours(ZoneId.of("Asia/Kolkata"))
        val a=Instant.parse("2024-12-31T18:30:00Z").toEpochMilli()
        val b=Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        listOf(a,a+30000,b).forEach { hours.add(PlayTime(1,it,10000)) }
        hours.firstListen(a)
        assertEquals(MonthSummary(20000,2,1,1),hours.trend[YearMonth.of(2025,1)])
        assertEquals(MonthSummary(10000,1,1,0),hours.trend[YearMonth.of(2026,1)])
    }
}
