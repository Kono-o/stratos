package app.stratos

import app.stratos.data.*
import java.time.ZoneId
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ListeningStatsTest {
    private val zone = ZoneId.of("America/New_York")
    private fun at(day: Int) = ZonedDateTime.of(2026, 3, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val period = Period.endingAt(7, at(10), zone)
    private val track = Track("yt:heard", "Song", "Known", genre = " Jazz ", genres = listOf("jazz", "Rock"),
        bpm = 120, releaseDate = "1998")
    private val total = SongTotal(track.id, at(5), at(6), 90001, 60001, 2, 30000)
    private val taste = TasteBuilder().apply { add(track, total) }.build()

    @Test fun recapHonorsLocalNewYearAndLeapDay() {
        val leap = Period.calendarYear(2024, at(10), zone)
        assertEquals(366L * 86400000, leap.now - leap.start + 1)
        val next = Period.calendarYear(2025, at(10), zone)
        assertEquals(leap.now + 1, next.start)
        assertEquals(leap.start, next.previous)
        assertEquals(at(10), Period.calendarYear(2026, at(10), zone).now)
        val hours = ListeningHours(zone)
        hours.add(PlayTime(1, leap.now, 25000))
        hours.add(PlayTime(2, next.start, 12000))
        assertEquals(25000L, hours.months.last())
        assertEquals(12000L, hours.months.first())
    }

    @Test fun calendarDaysAcrossSpringClockChange() {
        assertEquals(at(4) - 12 * 3600000, period.start)
        assertEquals(period.start - 7 * 86400000L, period.previous)
        val hours = ListeningHours(zone)
        listOf(9, 7, 8, 7, 4).forEach { hours.add(PlayTime(1, at(it), 11000)) }
        assertEquals(4, hours.activeDays)
        assertEquals(3, hours.longestStreak)
        assertEquals(55000L, hours.hours[12])
    }

    @Test fun tagsShareTimeAndIgnoreMissingFields() {
        assertEquals(2, taste.genres.size)
        assertEquals(total.duration, taste.genres.sumOf { it.ms })
        assertEquals(total.lifetime, taste.genres.sumOf { it.lifetime })
        assertEquals("1990s", taste.decades.single().label)
        assertEquals("120–149 BPM", taste.tempo.single().label)
        val empty = TasteBuilder().apply { add(Track("local:a", "A", "Unknown artist"), total) }.build()
        assertTrue(empty.artists.isEmpty() && empty.genres.isEmpty())
    }

    @Test fun detailsAreBoundedAndTolerateSchemaChanges() {
        val rows = listOf("invalid", """{"outcome":"skip","backwardMs":500,"extra":1}""") +
            List(999) { """{"outcome":"end","shuffle":true}""" }
        val b = Behavior.read(rows)
        assertTrue(b.limited)
        assertEquals(999, b.samples)
        assertEquals(998, b.shuffle)
        assertEquals(1, b.skips)
        assertEquals(500L, b.backwardMs)
    }

    @Test fun discoveryFiltersHistoryUnavailableFilesAndHiddenSongs() {
        val stats = ListeningStats(period, mapOf(track.id to total), taste, ListeningHours(zone),
            Behavior.read(emptyList()), emptyList(), emptyList())
        val similar = track.copy(id = "yt:new")
        val fresh = track.copy(id = "local:new", artist = "Different")
        val pool = listOf(RuleSong(track, true, true), RuleSong(fresh, false, true),
            RuleSong(similar, false, false), RuleSong(track.copy(id = "local:missing"), true, false))
        fun picks(mode: DiscoveryMode, offline: Boolean = false, hidden: Set<String> = emptySet()) =
            recommendations(stats, pool, listOf(similar, track), track, mode, offline, hidden, emptyList()).map { it.track }
        assertEquals(listOf(similar, fresh), picks(DiscoveryMode.CLOSE))
        assertEquals(listOf(fresh, similar), picks(DiscoveryMode.EXPLORE))
        assertEquals(listOf(fresh), picks(DiscoveryMode.CLOSE, true))
        assertEquals(listOf(similar), picks(DiscoveryMode.CLOSE, hidden = setOf(fresh.id)))
        assertTrue(picks(DiscoveryMode.RETURN).isEmpty())
    }

    @Test fun revisitUsesOldFavoritesAndRespectsOfflineAndHidden() {
        val old = total.copy(lastAt = period.now - 45 * 86400000L)
        val stats = ListeningStats(period, mapOf(track.id to old), taste, ListeningHours(zone),
            Behavior.read(emptyList()), emptyList(), listOf(RankedSong(track, old)))
        fun picks(saved: Boolean, hidden: Set<String> = emptySet()) = recommendations(stats,
            listOf(RuleSong(track, false, saved)), emptyList(), null, DiscoveryMode.RETURN, true, hidden, emptyList())
        assertEquals("Last played 45 days ago", picks(true).single().reason)
        assertTrue(picks(false).isEmpty())
        assertTrue(picks(true, setOf(track.id)).isEmpty())
    }

    @Test fun firstRunCanUseOnboardingGenresAndDiversifiesArtists() {
        val stats = ListeningStats(period, emptyMap(), TasteBuilder().build(), ListeningHours(zone),
            Behavior.read(emptyList()), emptyList(), emptyList())
        val jazz = track.copy(id = "yt:jazz")
        val other = Track("yt:other", "Other", "New")
        val picks = recommendations(stats, listOf(other, track, jazz).map { RuleSong(it, false, false) },
            emptyList(), null, DiscoveryMode.CLOSE, false, emptySet(), listOf("JAZZ"))
        assertEquals(listOf(track, other, jazz), picks.map { it.track })
    }

    @Test fun customRangeSpansShortDayAndClampsToday() {
        val day=LocalDate.of(2026,3,8)
        val range=Period.dates(day,day,at(10),zone)
        assertEquals(23*3600000L,range.now-range.start+1)
        assertEquals(24*3600000L,range.start-range.previous)
        assertEquals(at(10),Period.dates(day,day.plusDays(2),at(10),zone).now)
    }

    @Test fun memoriesOnlyIncludeEarlierYearsInSameQuarter() {
        val dates=MemoryDates(LocalDate.of(2027,1,10),zone)
        dates.add(PlayTime(1,at(5),500,"a"))
        dates.add(PlayTime(2,at(5)+40*86400000L,500,"b"))
        assertEquals(setOf("a"),dates.quarter.keys)
        assertTrue(dates.month.isEmpty())
    }
}
