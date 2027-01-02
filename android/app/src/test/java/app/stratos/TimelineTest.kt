package app.stratos

import app.stratos.data.*
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val sample=TimelinePlay(Track("a","A","Artist"),0,30000,"s",PlayDetail("auto",List(12){1000},durationMs=120000))

    @Test fun orderBreaksAndRepeats() {
        val result=sessions(listOf(sample.copy(at=60000),sample,sample.copy(at=30000),
            sample.copy(at=1890000),sample.copy(session="new",at=1900000)))
        assertEquals(3,result.size)
        assertEquals(3,result.last().longestRepeat)
        assertEquals(90000L,result.last().duration)
        assertEquals("new",result.first().first.session)
        assertTrue(sessions(emptyList()).isEmpty())
    }

    @Test fun passageIsEstimatedOnlyForMatchingDurationsAndCompleteBuckets() {
        val peak=sample.copy(detail=sample.detail.copy(positionMsByTwelfth=List(12){ if(it==3) 2000L else 1000L }))
        assertNull(mostPlayedPassage(listOf(sample)))
        assertEquals(Passage(30000,40000,3000),mostPlayedPassage(listOf(sample,peak,
            peak.copy(detail=peak.detail.copy(durationMs=60000)),sample.copy(detail=PlayDetail("skip")))))
    }
}
