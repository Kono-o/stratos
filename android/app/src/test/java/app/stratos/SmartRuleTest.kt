package app.stratos

import app.stratos.data.*
import org.junit.Assert.*
import org.junit.Test

class SmartRuleTest {
    private val pool = listOf(
        RuleSong(Track("local:a", "Echo", "Ash", album = "Night", genres = listOf("Jazz","Funk"), releaseDate = "1998-03-11"), true, true),
        RuleSong(Track("yt:b", "Echo", "ASH", genre = "Jazz", releaseDate = "2000"), false, true),
        RuleSong(Track("yt:c", "Amber", "Other", albumArtist = "Ash"), true, false),
    )
    private fun ids(rule: SmartRule, exclude: Set<String> = emptySet()) =
        rule.select(pool, mapOf("local:a" to 2, "yt:b" to 5), exclude).map { it.id }

    @Test fun combinedFiltersUseAllTagsAndInclusiveYears() {
        assertEquals(listOf("local:a"), ids(SmartRule(artist = " ASH ", album = "igh", genre = "funk", fromYear = 1998, toYear = 1998, liked = true, imported = true)))
        assertEquals(listOf("local:a", "yt:b"), ids(SmartRule(offline = true, genre = "jazz")))
        assertEquals(listOf("yt:c", "local:a"), ids(SmartRule(liked = true, artist = "ash")))
        assertTrue(ids(SmartRule(fromYear = 2001)).isEmpty())
    }

    @Test fun limitsApplyAfterManualExclusions() {
        val rule = SmartRule(order = SmartOrder.MOST_PLAYED, limit = 1)
        assertEquals(listOf("yt:b"), ids(rule))
        assertEquals(listOf("local:a"), ids(rule, setOf("yt:b")))
        assertEquals(listOf("yt:c"), ids(rule.copy(order = SmartOrder.LEAST_PLAYED)))
        assertEquals(listOf("yt:b","local:a","yt:c"), ids(SmartRule(order = SmartOrder.NEWEST)))
        assertEquals(listOf("yt:c","local:a","yt:b"), ids(SmartRule()))
    }

    @Test fun serializationAndInvalidRanges() {
        val rule = SmartRule(fromYear = 1990, liked = true, order = SmartOrder.NEWEST)
        assertEquals(rule, AppJson.encodeToString(rule).smartRule())
        assertNull("invalid".smartRule())
        assertNull("""{"order":"NOT_A_MODE","limit":0}""".smartRule())
        assertTrue(ids(SmartRule(limit = 501)).isEmpty())
        assertFalse(SmartRule(fromYear = 2000, toYear = 1989).valid)
    }

    @Test fun tempoMoodAndUnplayedAreInclusive() {
        val tagged = pool.mapIndexed { i, s -> s.copy(track = s.track.copy(bpm = 100 + i,
            tags = if (i == 2) listOf("Upbeat") else emptyList(), mood = if (i == 1) "Upbeat" else null)) }
        val rule = SmartRule(mood = "beat", minBpm = 101, maxBpm = 102, maxPlays = 0)
        assertTrue(rule.needsCounts)
        assertEquals(listOf("yt:c"), rule.select(tagged, mapOf("yt:b" to 1), emptySet()).map { it.id })
        assertEquals(listOf("yt:b"), rule.copy(minPlays = 1, maxPlays = 1)
            .select(tagged, mapOf("yt:b" to 1), emptySet()).map { it.id })
        assertTrue(rule.select(pool, emptyMap(), emptySet()).isEmpty())
        assertFalse(rule.copy(minPlays = 1).valid)
        assertFalse(rule.copy(maxBpm = 100).valid)
        assertFalse(rule.copy(minutes = 0).valid)
        assertEquals(rule, AppJson.encodeToString(rule).smartRule())
    }

    @Test fun timedRuleSkipsUnknownAndLongSongsAndFillsFromBeyondLimit() {
        val songs = listOf(0L, 70000L, 60000L, 51000L, 50000L).mapIndexed { i, duration ->
            RuleSong(Track("yt:$i", "song$i", "Artist", durationMs = duration), false, false)
        }
        val rule = SmartRule(minutes = 2, limit = 2)
        assertEquals(listOf("yt:1", "yt:4"), rule.select(songs, emptyMap(), emptySet()).map { it.id })
        assertEquals(listOf("yt:2","yt:3"), rule.select(songs, emptyMap(), setOf("yt:1")).map { it.id })
        assertEquals(listOf("yt:1"), rule.copy(limit = 1).select(songs, emptyMap(), emptySet()).map { it.id })
    }
}
