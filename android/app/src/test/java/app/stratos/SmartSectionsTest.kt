package app.stratos

import app.stratos.data.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SmartSectionsTest {
    private val pool = (1..40).map {
        RuleSong(Track("song$it", it.toString().padStart(2, '0'), "Artist", genre = if (it <= 10) "Jazz" else "Rock",
            durationMs = 60000), it % 2 == 0, true)
    }
    private val jazz = SmartRule(name = "Opener", genre = "jazz", limit = 2)
    private val any = SmartRule(limit = 3)
    @Test fun fillAfterEarlierPicksAndDirectExclusions() {
        val picks = listOf(jazz, any).composeSections(pool, emptyMap(), setOf("song1", "song3"))
        assertEquals(listOf("song2", "song4", "song5", "song6", "song7"), picks.map { it.track.id })
        assertEquals(listOf(0, 0, 1, 1, 1), picks.map { it.index })
        assertEquals("Opener", picks.first().rule.name)
        assertEquals(1, listOf(any, jazz.copy(minutes = 1)).composeSections(pool, emptyMap(), emptySet()).count { it.index == 1 })
    }

    @Test fun disabledSectionsReserveNothing() {
        val picks = listOf(jazz.copy(enabled = false), any).composeSections(pool, emptyMap(), emptySet())
        assertEquals(listOf("song1", "song2", "song3"), picks.map { it.track.id })
        assertTrue(picks.all { it.index == 1 })
    }

    @Test fun dailyRotationIsDeterministicAndOrderIndependent() {
        val day = LocalDate.parse("2026-06-10")
        val rule = SmartRule(order = SmartOrder.DAILY, limit = 10)
        val first = rule.select(pool, emptyMap(), emptySet(), today = day)
        assertEquals(first, rule.select(pool.reversed(), emptyMap(), emptySet(), today = day))
        assertNotEquals(first, rule.select(pool, emptyMap(), emptySet(), today = day.plusDays(1)))
        assertEquals(10, first.distinct().size)
    }

    @Test fun roundTripsBothStorageFormatsAndRejectsOutOfBounds() {
        assertEquals(listOf(any), AppJson.encodeToString(any).smartSections())
        assertEquals(any, listOf(any).encodeSections().smartRule())
        val rules = listOf(jazz, any.copy(enabled = false))
        assertEquals(rules, rules.encodeSections().smartSections())
        assertNull(emptyList<SmartRule>().encodeSections())
        assertFalse(rules.legacyCompatible())
        assertFalse(listOf(jazz).legacyCompatible())
        assertTrue(AppJson.encodeToString(List(13) { any }).smartSections().isEmpty())
        assertFalse(any.copy(name = "x".repeat(61)).valid)
    }
}
