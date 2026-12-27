package app.stratos

import app.stratos.play.Analyser
import app.stratos.play.EqBands
import app.stratos.play.Equaliser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SoundTest {
    private val rate = 48_000
    private fun tone(hz: Double, amp: Float = .1f, n: Int = rate) = FloatArray(n) { (sin(2 * PI * hz * it / rate) * amp).toFloat() }
    private fun rms(x: List<Float>) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
    private fun gain(eq: Equaliser, hz: Double): Double {
        val x = tone(hz)
        val y = x.map { eq.process(it, 0) }
        return 20 * log10(rms(y.drop(rate / 2)) / rms(x.toList().drop(rate / 2)))
    }

    @Test fun `a boosted band rises by the amount set, less the headroom kept back`() {
        val gains = List(10) { if (EqBands[it] == 1000f) 8f else 0f }
        assertEquals(8.0 - 4.0, gain(Equaliser(rate, 1, gains), 1000.0), .15)
        // Far away from the band, only the headroom is felt.
        assertEquals(-4.0, gain(Equaliser(rate, 1, gains), 60.0), .15)
    }

    @Test fun `a cut band falls without touching the rest`() {
        val gains = List(10) { if (it == 0) -10f else 0f }
        assertEquals(-10.0, gain(Equaliser(rate, 1, gains), 60.0), .2)
        assertEquals(0.0, gain(Equaliser(rate, 1, gains), 6000.0), .1)
    }

    @Test fun `every band at full boost stays inside the digital limit`() {
        val eq = Equaliser(rate, 2, List(10) { 12f })
        assertTrue(tone(1000.0, 1f).all { abs(eq.process(it, 0)) <= 1f })
    }

    @Test fun `channels keep separate filter memory`() {
        val gains = List(10) { 6f }
        val alone = Equaliser(rate, 2, gains); val paired = Equaliser(rate, 2, gains)
        tone(440.0, n = 2000).forEach { x -> val a = alone.process(x, 0); val b = paired.process(x, 0); paired.process(-x * .5f, 1); assertEquals(a, b, 0f) }
    }

    @Test fun `bands above what the recording can hold are left out`() {
        val eq = Equaliser(22_050, 1, List(10) { if (it == 9) 12f else 0f })
        assertTrue(tone(1000.0).all { eq.process(it, 0).isFinite() })
    }

    @Test fun `low notes light the left and high notes the right`() {
        // Rising notes should only ever move right, from the first bars to the last.
        val at = listOf(60.0, 250.0, 1000.0, 4000.0, 12_000.0).map { hz -> Analyser(rate).analyse(tone(hz, .5f, 1024)).let { b -> b.indices.maxBy { b[it] } } }
        assertEquals(at.distinct().sorted(), at)
        assertTrue("$at", at.first() <= 4 && at.last() >= 21)
    }

    @Test fun `silence shows nothing`() = assertTrue(Analyser(rate).analyse(FloatArray(1024)).all { it == 0f })
}
