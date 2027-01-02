package app.stratos

import app.stratos.data.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class CollectionsTest {
    private val zone = ZoneId.of("America/New_York")
    private val stats = ListeningStats(Period(0, 0, 0), emptyMap(), TasteBuilder().build(), ListeningHours(zone),
        Behavior.read(emptyList()), emptyList(), emptyList())
    private val first = Track("yt:1", "One", "A", genre = "Jazz", bpm = 80, durationMs = 180000)
    private val second = Track("yt:2", "Two", "B", genre = "Dance", bpm = 150, durationMs = 180000)
    private val pool = listOf(RuleSong(first, false, true), RuleSong(second, false, false))
    private fun mix(mode: ContextMix, minutes: Int, offline: Boolean = false, hidden: Set<String> = emptySet(),
                    links: List<List<String>> = emptyList()) =
        makeMix(pool, stats, mode, minutes, offline, hidden, links, 5).map { it.track }

    @Test fun contextAndLimits() {
        assertEquals(listOf(first), mix(ContextMix.EVENING, 5))
        assertEquals(listOf(second), mix(ContextMix.WORKOUT, 5))
        assertEquals(listOf(first), mix(ContextMix.WORKOUT, 5, offline = true))
        assertEquals(listOf(first), mix(ContextMix.WORKOUT, 15, hidden = setOf(second.id)))
        assertTrue(mix(ContextMix.FOCUS, 2).isEmpty())
        assertEquals(210000L, first.copy(durationMs = 0).mixDuration())
    }

    @Test fun linksAreAtomicEvenIfOnePartnerIsHiddenOrOffline() {
        val links = listOf(listOf(second.id, first.id))
        assertEquals(listOf(second, first), mix(ContextMix.COMMUTE, 6, links = links))
        assertTrue(mix(ContextMix.COMMUTE, 5, links = links).isEmpty())
        assertTrue(mix(ContextMix.COMMUTE, 6, true, links = links).isEmpty())
        assertTrue(mix(ContextMix.COMMUTE, 6, hidden = setOf(first.id), links = links).isEmpty())
    }

    private fun midnight(day: String) = LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test fun memoriesUseLocalDatesAndExcludeCurrentYear() {
        val memory = MemoryDates(LocalDate.parse("2026-03-08"), zone)
        fun add(day: String, id: String) = memory.add(PlayTime(1, midnight(day), 10000, id))
        add("2025-03-08", "a")
        add("2024-03-08", "a")
        add("2025-03-09", "b")
        add("2026-03-08", "c")
        add("2025-04-08", "d")
        assertEquals(mapOf("a" to midnight("2025-03-08")), memory.anniversaries)
        assertEquals(setOf("a", "b"), memory.month.keys)
    }

    @Test fun streakReturnsMostRecentTieAcrossDstWithExclusiveEnd() {
        val hours = ListeningHours(zone)
        assertNull(hours.bestRun())
        for (day in listOf("08", "01", "07", "02")) hours.add(PlayTime(1, midnight("2026-03-$day"), 10000))
        assertEquals(midnight("2026-03-07") to midnight("2026-03-09"), hours.bestRun())
    }

    @Test fun fittingCanTradeOneLongSongForTwoWithoutIncludingPodcasts() {
        val songs=listOf(first.copy(durationMs=240000),second.copy(durationMs=150000),
            second.copy(id="yt:3",durationMs=150000),first.copy(id="yt:pod",releaseType="Podcast episode",durationMs=60000))
        val picks=makeMix(songs.map { RuleSong(it,false,true) },stats,ContextMix.EVENING,5,false,emptySet(),emptyList(),5)
        assertEquals(setOf("yt:2","yt:3"),picks.map { it.track.id }.toSet())
        assertEquals(300000L,picks.sumOf { it.track.durationMs })
    }
}
