package app.stratos

import app.stratos.play.ListenClock
import org.junit.Assert.assertEquals
import org.junit.Test

class ListenClockTest {
    @Test fun onlyPlayingTimeCounts() {
        val c = ListenClock()
        c.tick(0, true, false, 0, 12000)
        c.tick(415, false, false, 415, 12000)
        c.tick(8000, false, true, 415, 12000)
        c.tick(8500, false, true, 415, 12000)
        c.tick(9100, true, false, 415, 12000)
        c.tick(9700, false, false, 12000, 12000)
        assertEquals(1015L, c.ms)
        assertEquals(1100L, c.stalledMs)
        assertEquals(1, c.stalls)
        assertEquals(1015L, c.buckets.sum())
        assertEquals(600L, c.buckets.last())
    }

    @Test fun seeksAreIndependentOfDuration() {
        val c = ListenClock()
        c.tick(10, true, false, 0, -1)
        c.seek(40000)
        c.seek(-15000)
        c.seek(0)
        c.tick(260, false, false, 25250, -1)
        assertEquals(2, c.seeks)
        assertEquals(40000L, c.forward)
        assertEquals(15000L, c.backward)
        assertEquals(250L, c.ms)
        assertEquals(0L, c.buckets.sum())
    }
}
