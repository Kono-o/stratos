package app.stratos

import app.stratos.play.SPEEDS
import app.stratos.play.nextSpeed
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionButtonsTest {
    @Test fun `speed button goes through every speed and comes back`() {
        assertEquals(SPEEDS.drop(1) + SPEEDS.first(), SPEEDS.map(::nextSpeed))
    }

    @Test fun `an unlisted speed goes to one the button knows`() = assertEquals(SPEEDS.first(), nextSpeed(1.1f))
}
