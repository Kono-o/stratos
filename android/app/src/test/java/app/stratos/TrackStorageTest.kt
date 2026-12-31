package app.stratos

import app.stratos.data.AppJson
import app.stratos.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackStorageTest {
    @Test fun libraryCanAccessTrackSerializer() {
        // Explicit access catches a private companion at compile time, before Android loads the APK.
        val serializer = Track.serializer()
        val track = Track("local:1", "Test", "Artist", releaseDate = "1995")
        val json = AppJson.encodeToString(serializer, track)
        assertEquals(track, AppJson.decodeFromString(serializer, json))
    }
}
