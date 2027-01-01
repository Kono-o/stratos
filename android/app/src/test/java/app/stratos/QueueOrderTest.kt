package app.stratos

import app.stratos.data.Track
import app.stratos.play.QueueOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class QueueOrderTest {
    private fun songs(vararg ids: String) = ids.map { Track(it, it, it.take(1)) }
    private val pair = listOf(listOf("a1", "a2"))

    @Test fun linkedBlocksStayOrderedWithDuplicates() {
        val tracks = songs("b", "a2", "a1", "c", "a1", "a2")
        repeat(80) { seed ->
            val order = QueueOrder.plan(tracks, pair, true, seed % 2 == 0, random = Random(seed))
            assertEquals(tracks.indices.toList(), order.sorted())
            assertEquals(order.indexOf(2) + 1, order.indexOf(1))
            assertEquals(order.indexOf(4) + 1, order.indexOf(5))
        }
    }

    @Test fun straightPlayAndMissingPartners() {
        val t = songs("a2", "b", "a1", "c", "a2")
        assertEquals(listOf(2, 0, 1, 3, 4), QueueOrder.plan(t, pair, false, false))
        assertEquals(listOf(0, 1), QueueOrder.plan(t.take(2), pair, false, false))
        assertEquals(t.indices.toList(), QueueOrder.plan(t, emptyList(), false, false))
        assertTrue(QueueOrder.plan(emptyList(), pair, true, true).isEmpty())
    }

    @Test fun balancedShuffleAvoidsAdjacentArtistsAndRespectsCurrentArtist() {
        val tracks = songs("a1", "b1", "a2", "b2", "a3", "b3")
        repeat(50) {
            val artists = QueueOrder.plan(tracks, emptyList(), true, true, " A ", Random(it)).map { tracks[it].artist }
            assertEquals(listOf("b", "a", "b", "a", "b", "a"), artists)
        }
    }

    @Test fun playNextLeavesRemainingPartnersTogether() {
        val t = songs("a1", "a2", "a3", "b")
        val triple = listOf(listOf("a1", "a2", "a3"))
        assertEquals(3, QueueOrder.afterGroup(t, 0, triple))
        assertEquals(3, QueueOrder.afterGroup(t, 1, triple))
        assertEquals(1, QueueOrder.afterGroup(t, 0, emptyList()))
        assertEquals(1, QueueOrder.afterGroup(t.take(1), 0, triple))
    }

    @Test fun largeUnevenQueuesNeverLoseAnything() {
        val tracks = List(5000) { Track("id${it % 101}", "Track", if (it < 4750) "One" else "Two") }
        val order = QueueOrder.plan(tracks, listOf(listOf("id1","id2","id3")), true, true)
        assertEquals(tracks.indices.toList(), order.sorted())
    }
}
