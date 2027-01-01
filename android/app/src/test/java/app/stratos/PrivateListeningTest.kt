package app.stratos

import app.stratos.data.PrivateListening
import org.junit.Assert.*
import org.junit.Test

class PrivateListeningTest {
    @Test fun privatePlaybackCannotReplacePublicResumePoint() {
        val mode = PrivateListening()
        val public = mode.session.value
        assertTrue(mode.canSaveQueue())
        mode.set(true)
        val hidden = mode.session.value
        assertFalse(mode.canRecord(public.generation))
        assertFalse(mode.canRecord(hidden.generation))
        mode.startedQueue(hidden)
        assertFalse(mode.canSaveQueue())
        mode.set(false)
        assertFalse(mode.canSaveQueue())
        assertFalse(mode.canRecord(hidden.generation))
        assertTrue(mode.canRecord(mode.session.value.generation))
        mode.startedQueue(mode.session.value)
        assertTrue(mode.canSaveQueue())
    }

    @Test fun quickToggleInvalidatesInFlightWrites() {
        val mode = PrivateListening()
        val first = mode.session.value
        mode.set(true)
        mode.set(false)
        mode.startedQueue(first)
        assertFalse(mode.canSaveQueue())
        assertFalse(mode.canRecord(first.generation))
        assertFalse(PrivateListening().active)
    }
}
