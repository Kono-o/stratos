package app.stratos

import app.stratos.data.QueueStore
import app.stratos.data.SavedQueue
import app.stratos.data.Track
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QueueStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Executor { it.run() }
    private fun tracks(n: Int) = List(n) { Track("yt:$it", "Song $it", "Artist") }

    @Test fun restoresTheLastQueueAndPosition() {
        val queue = SavedQueue(tracks(3), 1, 4000, listOf(2, 0, 1), setOf(2), true, "playlist:x")
        QueueStore(folder.root, now).save(queue)
        assertEquals(queue, QueueStore(folder.root, now).load())
    }

    @Test fun aCheckpointOnlyWritesThePosition() {
        val store = QueueStore(folder.root, now)
        val queue = SavedQueue(tracks(500), 0, 0)
        store.save(queue)
        val list = folder.root.resolve("queue.json")
        assertTrue(list.setLastModified(1_000_000))
        // A fresh list with the same songs is still the same queue.
        store.save(queue.copy(tracks = queue.tracks.toList(), index = 7, positionMs = 61_000))
        assertEquals(1_000_000, list.lastModified())
        val restored = QueueStore(folder.root, now).load()!!
        assertEquals(7, restored.index)
        assertEquals(61_000, restored.positionMs)
        assertEquals(500, restored.tracks.size)
    }

    @Test fun aPositionFromAnotherQueueIsIgnored() {
        val store = QueueStore(folder.root, now)
        store.save(SavedQueue(tracks(9), 8, 9000))
        val stale = folder.root.resolve("position.json").readText()
        store.save(SavedQueue(tracks(2), 1, 500))
        folder.root.resolve("position.json").writeText(stale)
        val restored = QueueStore(folder.root, now).load()!!
        assertEquals(1, restored.index)
        assertEquals(500, restored.positionMs)
    }

    @Test fun damageAndNonsenseNeverBreakStartup() {
        folder.root.resolve("queue.json").writeText("{\"tracks\":[")
        assertNull(QueueStore(folder.root, now).load())
        val store = QueueStore(folder.root, now)
        store.save(SavedQueue(tracks(2), 5, -4, listOf(0), setOf(1, 9)))
        val restored = QueueStore(folder.root, now).load()!!
        assertEquals(1, restored.index)
        assertEquals(0, restored.positionMs)
        assertNull(restored.originalPositions)
        assertEquals(setOf(1), restored.pins)
    }

    @Test fun onlyTheLatestOfManyPendingSavesIsWritten() {
        val waiting = ArrayDeque<Runnable>()
        val store = QueueStore(folder.root, { waiting.add(it) })
        repeat(20) { store.save(SavedQueue(tracks(2), it % 2, it * 10L)) }
        assertEquals(1, waiting.size)
        assertEquals(190, store.load()!!.positionMs)
        waiting.removeFirst().run()
        assertEquals(190, QueueStore(folder.root, now).load()!!.positionMs)
        store.save(null)
        waiting.removeFirst().run()
        assertNull(QueueStore(folder.root, now).load())
        assertTrue(folder.root.listFiles().isNullOrEmpty())
    }
}
