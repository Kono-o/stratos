package app.stratos

import app.stratos.data.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HistoryRuleTest {
    private val today = LocalDate.of(2026, 3, 9)
    private val zone = ZoneId.of("America/New_York")
    private fun day(back: Long) = today.minusDays(back).atStartOfDay(zone).toInstant().toEpochMilli()
    private val pool = listOf("new", "old", "never", "middle").map {
        RuleSong(Track(it, it, "Artist"), true, true)
    }
    private val plays = mapOf("new" to day(0), "old" to day(30), "middle" to day(2))
    private val counts = mapOf("old" to 3, "new" to 10, "middle" to 1)
    private fun ids(
        rule: SmartRule, last: Map<String, Long> = plays, skips: Map<String, Long> = emptyMap(),
        date: LocalDate = today,
    ) = rule.select(pool, counts, emptySet(), last, skips, zone, date).map { it.id }

    @Test fun localCalendarWindowCrossesDstAndRollsOverAtMidnight() {
        val rule = SmartRule(playedWithinDays = 3, restDays = 1)
        assertEquals(23 * 3600000L, day(0) - day(1))
        assertEquals(listOf("middle"), ids(rule))
        assertEquals(listOf("new"), ids(rule, date = today.plusDays(1)))
        assertEquals(listOf("new"), ids(SmartRule(playedWithinDays = 2), plays + ("middle" to day(1) - 1)))
        assertEquals(listOf("never", "old"), ids(SmartRule(restDays = 30)))
    }

    @Test fun skipIncludesShortPlaysAndLaterPlaysOverrideIt() {
        val rule = SmartRule(skipRestDays = 7)
        val skipped = mapOf("new" to day(0), "old" to day(7), "never" to day(1), "middle" to day(3))
        assertEquals(listOf("middle", "old"), ids(rule, skips = skipped))
        assertEquals(listOf("middle", "new", "old"), ids(rule, plays + ("new" to day(0) + 1), skipped))
        assertEquals(4, ids(rule).size)
    }

    @Test fun dateSortsPutUnheardSongsLast() {
        assertEquals(listOf("new", "middle", "old", "never"), ids(SmartRule(order = SmartOrder.RECENT)))
        assertEquals(listOf("old", "middle", "new", "never"), ids(SmartRule(order = SmartOrder.LONGEST_AGO)))
        assertEquals(listOf("new", "old"), ids(SmartRule(order = SmartOrder.RECENT, minPlays = 3)))
    }

    @Test fun presetsReplaceOnlyHistoryAndOrdering() {
        val original = SmartRule(genre = "Rock", liked = true, maxPlays = 0, minutes = 30)
        val changed = HistoryPreset.FAVORITES.applyTo(original)
        assertTrue(changed.valid)
        assertEquals("Rock", changed.genre)
        assertEquals(30, changed.minutes)
        assertTrue(changed.liked)
        assertNull(changed.maxPlays)
        assertEquals(listOf("old"), ids(HistoryPreset.FAVORITES.applyTo(SmartRule())))
        assertEquals(listOf("middle"), ids(HistoryPreset.ROTATION.applyTo(SmartRule())))
        assertEquals(listOf("never"), ids(HistoryPreset.UNHEARD.applyTo(SmartRule())))
        assertEquals(original.copy(maxPlays = null), HistoryPreset.RESET.applyTo(changed))
        assertEquals(changed, AppJson.encodeToString(changed).smartRule())
    }

    @Test fun rejectImpossibleOrOutOfRangeWindows() {
        assertFalse(SmartRule(playedWithinDays = 30, restDays = 30).valid)
        assertFalse(SmartRule(playedWithinDays = 30, maxPlays = 0).valid)
        assertFalse(SmartRule(skipRestDays = 3651).valid)
        assertFalse(SmartRule(restDays = 0).valid)
        assertTrue(SmartRule(playedWithinDays = 3650, restDays = 3649).valid)
        assertFalse(SmartRule().needsHistory)
        assertTrue(SmartRule(skipRestDays = 1).needsHistory)
    }

    @Test fun evidenceUsesActualMatchingTagsAndRelevantHistoryOnly() {
        val track = Track("yt:1", "Title", "Guest", albumArtist = "Band",
            genre = "Dance", genres = listOf("Jazz"), tags = listOf("Upbeat"), bpm = 120)
        val history = RuleHistory(3, day(1), day(2))
        val rule = SmartRule(artist = "ban", genre = "jazz", mood = "beat", minBpm = 100, skipRestDays = 7)
        val details = rule.evidence(track, history, zone)
        assertTrue(details.containsAll(listOf("Artist · Band", "Genre · Jazz", "Mood or tag · Upbeat",
            "120 BPM", "Played again after the last skip")))
        assertTrue(details.any { it.startsWith("3 plays") })
        assertEquals(listOf("Kept in your library"), SmartRule().evidence(track, history, zone))
    }
}
