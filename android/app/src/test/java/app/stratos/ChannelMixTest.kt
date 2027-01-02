package app.stratos

import app.stratos.data.Track
import app.stratos.play.Leveler
import app.stratos.play.ChannelMix
import app.stratos.play.ChannelOptions
import app.stratos.play.QueueOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ChannelMixTest {
    @Test fun stereoIdentityMonoAndBalance() {
        val stereo = ChannelMix(48000, ChannelOptions())
        stereo.process(-1f, .875f)
        assertEquals(-1f, stereo.left, 0f)
        assertEquals(.875f, stereo.right, 0f)
        val mono = ChannelMix(48000, ChannelOptions(mono = true, balance = 100, crossfeed = 20))
        mono.process(.5f, 1f)
        assertEquals(0f, mono.left, 0f)
        assertEquals(.75f, mono.right, 0f)
        val cut = ChannelMix(48000, ChannelOptions(preampDb = -6))
        cut.process(1f, -1f)
        assertEquals(.501187f, cut.left, .00001f)
        assertEquals(-cut.left, cut.right, 0f)
    }

    @Test fun crossfeedIsFrequencyDependentAndBounded() {
        val filter = ChannelMix(44100, ChannelOptions(crossfeed = 20))
        filter.process(1f, 0f)
        assertTrue(filter.right > 0f && filter.right < .05f)
        repeat(2000) { filter.process(1f, 0f) }
        assertEquals(.2f, filter.right, .0001f)
        assertEquals(.8f, filter.left, .0001f)
        repeat(500) {
            filter.process(if (it % 2 == 0) -1f else 1f, 1f)
            assertTrue(filter.left in -1f..1f && filter.right in -1f..1f)
        }
    }

    @Test fun spacingIsAdjustableAndRelaxesWhenNecessary() {
        for (artists in 1..6) {
            val tracks = List(artists * 4) { Track("song$it", "Song", "Band${it % artists}") }
            for (gap in 1..5) {
                val order = QueueOrder.plan(tracks, emptyList(), true, true, random = Random(2), spacing = gap)
                assertEquals(tracks.indices.toList(), order.sorted())
                val span = minOf(artists, gap + 1)
                order.windowed(span).forEach { group -> assertEquals(span, group.map { tracks[it].artist }.distinct().size) }
            }
        }
    }

    @Test fun levelingUsesSampleRateAndFreezesDuringSilence() {
        for(rate in listOf(16000,44100,48000)) {
            val level=Leveler(rate)
            repeat(rate) { assertEquals(1f,level.tick(.001f),0f) }
            repeat(rate) { level.tick(.25f) }
            assertEquals(.252f,level.tick(0f),.002f)
            repeat(2*rate) { level.tick(0f) }
            assertEquals(.252f,level.tick(0f),.002f)
            repeat(rate) { level.tick(.001f) }
            assertTrue(level.tick(.001f) in .4f.. .6f)
        }
    }
}
