package app.stratos

import app.stratos.data.*
import app.stratos.play.carPage
import org.junit.Assert.*
import org.junit.Test

class CollectionPlaybackTest {
    private val clean = Track("yt:clean", "Title", "Band", explicit = false)
    private val songs = listOf(clean, clean.copy(id = "yt:marked", explicit = true),
        clean.copy(id = "local:missing", explicit = null), clean)

    @Test fun savedAndExplicitFiltersPreserveOccurrenceOrder() {
        val options = CollectionPlayback(skipExplicit = true)
        assertEquals(listOf(0, 2, 3), options.eligible(songs, null))
        assertEquals(listOf(0, 3), options.eligible(songs, setOf("yt:clean", "yt:marked")))
        assertEquals(listOf(1), CollectionPlayback().eligible(songs, setOf("yt:marked")))
        assertEquals(emptyList<Int>(), options.eligible(songs, emptySet()))
    }

    @Test fun shuffleOverridesAndQueueRestore() {
        assertTrue(CollectionPlayback().balanced(true))
        assertFalse(CollectionPlayback(CollectionOrder.RANDOM).balanced(true))
        assertTrue(CollectionPlayback(CollectionOrder.BALANCED).balanced(false))
        val old = AppJson.decodeFromString<SavedQueue>("""{"tracks":[],"index":0,"positionMs":0}""")
        assertNull(old.collection)
        val updated = old.copy(collection = "playlist:one")
        assertEquals(updated, AppJson.decodeFromString<SavedQueue>(AppJson.encodeToString(updated)))
    }

    @Test fun browserPaginationBounds() {
        assertEquals(songs, songs.carPage(0, Int.MAX_VALUE))
        assertTrue(songs.carPage(Int.MAX_VALUE, Int.MAX_VALUE).isEmpty())
        assertTrue(songs.carPage(-1, 2).isEmpty())
        assertEquals(songs.takeLast(1), songs.carPage(1, 3))
    }
}
