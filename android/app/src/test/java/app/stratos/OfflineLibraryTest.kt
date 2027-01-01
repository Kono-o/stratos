package app.stratos

import app.stratos.data.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class OfflineLibraryTest {
    private val tracks = listOf(Track("local:1","Orange","Echo",album = "Cloud", genres = listOf("Fusion")),
        Track("yt:2","Green","Echo"), Track("yt:3","Blue","Wind"), Track("yt:4","Gray","Wind"))
    private val states = tracks.mapIndexed { i, t -> t.id to DownloadRow(t.id,
        listOf("done","done","active","failed")[i], at = 0) }.toMap()

    @Test fun offlineSearchCombinesTermsAcrossFields() {
        assertEquals(tracks.take(1), offlineSongs(tracks, states, OfflineFilter.ALL, "  FUSION   ech cloud "))
        assertEquals(tracks.take(1), offlineSongs(tracks, states, OfflineFilter.IMPORTED, ""))
        assertEquals(tracks.take(2), offlineSongs(tracks, states, OfflineFilter.READY, ""))
        assertEquals(listOf(tracks[2]), offlineSongs(tracks, states, OfflineFilter.PENDING, ""))
        assertEquals(listOf(tracks[3]), offlineSongs(tracks, states, OfflineFilter.FAILED, ""))
        assertTrue(offlineSongs(tracks, states, OfflineFilter.READY, "wind").isEmpty())
    }

    @Test fun missingTruncatedAndEmptyCopiesAreNeverUsable() {
        val file = File.createTempFile("stratos-test", ".bin")
        try {
            val row = DownloadRow("local:1","done", path = file.path, bytes = 3, at = 1)
            assertNull(row.usableFile())
            file.writeBytes(byteArrayOf(1,2))
            assertNull(row.usableFile())
            file.appendBytes(byteArrayOf(3))
            assertEquals(file, row.usableFile())
            assertTrue(file.delete())
            assertNull(row.usableFile())
        } finally { file.delete() }
    }

    @Test fun offlineQueueSurvivesRestoreAndLegacyQueuesRemainOnline() {
        val old = AppJson.decodeFromString<SavedQueue>("""{"tracks":[],"index":0,"positionMs":0}""")
        assertFalse(old.offlineOnly)
        val current = old.copy(offlineOnly = true)
        assertEquals(current, AppJson.decodeFromString<SavedQueue>(AppJson.encodeToString(current)))
    }
}
