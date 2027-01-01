package app.stratos

import app.stratos.data.AppJson
import app.stratos.data.SavedQueue
import app.stratos.data.Track
import app.stratos.play.QueueEdit
import app.stratos.play.QueueUndo
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class QueueEditTest {
    private val tracks = List(12) { Track("t$it", "Song $it", "Artist ${it % 3}") }
    private val links = listOf(listOf("t1", "t2"), listOf("t6", "t7"))
    private val initial = QueueEdit(tracks, 1)

    @Test fun shuffleKeepsPrefixPinnedGroupAndRepeatedManualEntries() {
        val before = initial.pin(7).insert(3, listOf(tracks[11]), true)
        for (seed in 0..80) {
            val shuffled = before.reorder(links, seed % 2 == 0, false, Random(seed))
            assertEquals(before.tracks.take(4), shuffled.tracks.take(4))
            assertEquals(before.tracks.slice(7..8), shuffled.tracks.slice(7..8))
            assertEquals(before.pins, shuffled.pins)
            assertEquals(before.tracks.groupingBy { it }.eachCount(), shuffled.tracks.groupingBy { it }.eachCount())
            assertEquals(before, shuffled.reorder(links, false, true))
        }
    }

    @Test fun rankAndPinFollowTheOccurrenceAcrossEdits() {
        val before = initial.reorder(emptyList(), false, false, Random(2))
        val duplicate = before.insert(2, listOf(before.tracks.last()), true)
        val moved = duplicate.move(2, 6).remove(0)
        assertEquals(setOf(5), moved.pins)
        assertEquals(0, moved.current)
        assertEquals(duplicate.ranks!![2], moved.ranks!![5])
        assertEquals(before.tracks.last(), moved.tracks[5])
        assertEquals(moved, moved.remove(0))
        assertTrue(moved.remove(5).pins.isEmpty())
        assertEquals(1, moved.clearUpcoming().tracks.size)
    }

    @Test fun reshufflingTwiceRestoresOriginalOrderAndSupportsOldQueues() {
        val twice = initial.reorder(links, false, false, Random(1)).reorder(links, true, false, Random(2))
        assertEquals(initial, twice.reorder(links, false, true))
        val old = AppJson.decodeFromString<SavedQueue>("""{"tracks":[],"positionMs":0,"index":0}""")
        assertTrue(old.pins.isEmpty())
        val saved = SavedQueue(twice.tracks, 1, 2356, twice.ranks, setOf(3, 6))
        assertEquals(saved, AppJson.decodeFromString<SavedQueue>(AppJson.encodeToString(saved)))
    }

    @Test fun undoIsBoundedAndDoesNotMutateOlderSnapshots() {
        val undo = QueueUndo()
        repeat(10) { undo.push(initial.pin(it + 2)) }
        for (i in 11 downTo 4) assertEquals(setOf(i), undo.pop()!!.pins)
        assertFalse(undo.available)
        assertNull(undo.pop())
        assertTrue(initial.pins.isEmpty())
        undo.push(initial)
        undo.clear()
        assertFalse(undo.available)
    }

    @Test fun invalidAndCurrentPinsDoNothing() {
        for (i in listOf(-1, 0, 1, tracks.size)) assertEquals(initial, initial.pin(i))
        assertEquals(initial, initial.pin(4).pin(4))
        assertEquals(initial, initial.move(-1, 2))
        assertEquals(initial, initial.remove(99))
    }
}
