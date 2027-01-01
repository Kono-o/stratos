package app.stratos

import app.stratos.data.Track
import app.stratos.ui.summary
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistDurationTest {
    private val short = Track("local:short", "Short", "Artist", durationMs = 14000)

    @Test fun shortAndMissingDurations() {
        val unknown = short.copy(durationMs = 0)
        assertEquals("4 songs, 0:56", summary(List(4) { short }))
        assertEquals("1 song", summary(listOf(unknown)))
        assertEquals("2 songs, at least 0:14", summary(listOf(short, unknown)))
        assertEquals("1 song, 1 hr 5 min", summary(listOf(short.copy(durationMs = 3900000))))
    }
}
