package app.stratos.play

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.stratos.data.BandTuning
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Ten octave-ish bands, the same centres Winamp used. */
val EqBands = floatArrayOf(60f, 170f, 310f, 600f, 1000f, 3000f, 6000f, 12000f, 14000f, 16000f)
const val EQ_RANGE = 12f

val EqPresets = linkedMapOf(
    "Flat" to List(10) { 0f },
    "Bass" to listOf(7f, 6f, 4.5f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
    "Vocal" to listOf(-3f, -2f, 0f, 2.5f, 4f, 4f, 2.5f, 1f, 0f, -1f),
    "Bright" to listOf(0f, 0f, 0f, 0f, 1f, 3f, 4.5f, 5.5f, 5.5f, 5.5f),
    "Club" to listOf(5f, 4f, 1f, -1f, -1.5f, 0f, 2f, 3.5f, 4f, 4f),
    "Late night" to listOf(-5f, -3f, 0f, 1.5f, 2f, 1.5f, 0f, -2f, -3f, -4f),
)

/** A chain of peaking filters (RBJ cookbook), one set of memory per channel. */
class Equaliser(rate: Int, private val channels: Int, gains: List<Float>, tuning: Map<Int,BandTuning> = emptyMap()) {
    private val centres = EqBands.mapIndexed { i, hz -> tuning[i]?.hz?.coerceIn(20,20000)?.toFloat() ?: hz }
    private val active = EqBands.indices.filter { abs(gains.getOrElse(it) { 0f }) > .05f && centres[it] < rate * .47f }
    private val k = FloatArray(active.size * 5)
    private val memory = FloatArray(active.size * channels * 2)
    /** Boosting a band eats headroom, so the whole signal steps back by half the largest boost. */
    private val trim = 10f.pow(-(active.maxOfOrNull { gains[it] } ?: 0f).coerceAtLeast(0f) / 40f)

    init {
        active.forEachIndexed { n, band ->
            val a = 10.0.pow(gains[band] / 40.0)
            val w = 2 * PI * centres[band] / rate
            val q = tuning[band]?.q?.takeIf { it.isFinite() }?.coerceIn(.2f,10f) ?: 1.1f
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha / a
            k[n * 5] = ((1 + alpha * a) / a0).toFloat()
            k[n * 5 + 1] = (-2 * cos(w) / a0).toFloat()
            k[n * 5 + 2] = ((1 - alpha * a) / a0).toFloat()
            k[n * 5 + 3] = (-2 * cos(w) / a0).toFloat()
            k[n * 5 + 4] = ((1 - alpha / a) / a0).toFloat()
        }
    }

    fun process(sample: Float, channel: Int): Float {
        var x = sample * trim
        for (n in active.indices) {
            val m = (n * channels + channel) * 2
            val y = k[n * 5] * x + memory[m]
            memory[m] = k[n * 5 + 1] * x - k[n * 5 + 3] * y + memory[m + 1]
            memory[m + 1] = k[n * 5 + 2] * x - k[n * 5 + 4] * y
            x = y
        }
        // Rounds off peaks instead of clipping them flat.
        val size = abs(x)
        return if (size <= .85f) x else (if (x < 0) -1 else 1) * (.85f + .15f * (1 - 1 / (1 + (size - .85f) / .15f)))
    }
}

/**
 * What the visuals look at. Audio is processed ahead of when it's heard, so each reading carries the time it's due
 * and [read] hands back the one that matches the sound coming out now.
 */
object Scope {
    const val BANDS = 24
    private const val HISTORY = 128
    private val frames = Array(HISTORY) { FloatArray(BANDS) }
    private val due = LongArray(HISTORY)
    private val levels = FloatArray(HISTORY)
    private var head = 0
    private var lastDue = 0L
    private var stoppedAt = System.nanoTime()
    private var stopped = 0L
    private var running = false

    /** Stands still while paused, so the visuals stay lined up after resuming. */
    private fun clock() = (if (running) System.nanoTime() else stoppedAt) - stopped

    @Synchronized fun running(on: Boolean) {
        if (on == running) return
        if (on) stopped += System.nanoTime() - stoppedAt else stoppedAt = System.nanoTime()
        running = on
    }

    @Synchronized fun flush() { lastDue = 0; due.fill(0) }

    @Synchronized fun push(bands: FloatArray, level: Float, hopNanos: Long) {
        head = (head + 1) % HISTORY
        bands.copyInto(frames[head])
        levels[head] = level
        lastDue = maxOf(lastDue + hopNanos, clock())
        due[head] = lastDue
    }

    /** Fills [out] with 0..1 per band and returns the overall level. Silence when nothing is playing. */
    @Synchronized fun read(out: FloatArray): Float {
        val now = clock()
        if (running) for (back in 0 until HISTORY) {
            val i = (head - back + HISTORY) % HISTORY
            if (due[i] == 0L) break
            if (due[i] > now) continue
            if (now - due[i] > 300_000_000) break
            frames[i].copyInto(out)
            return levels[i]
        }
        out.fill(0f)
        return 0f
    }
}

/** Sorts samples into [Scope.BANDS] log-spaced bands from 40 Hz to 16 kHz. */
class Analyser(private val rate: Int) {
    private val size = 1024
    private val held = FloatArray(size)
    private var filled = 0
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val window = FloatArray(size) { (.5 - .5 * cos(2 * PI * it / (size - 1))).toFloat() }
    private val edges = IntArray(Scope.BANDS + 1) { (40.0 * (400.0).pow(it / Scope.BANDS.toDouble()) * size / rate).toInt().coerceIn(1, size / 2 - 1) }
    private val bands = FloatArray(Scope.BANDS)
    private val db = FloatArray(Scope.BANDS)
    private val usual = FloatArray(Scope.BANDS) { -30f }
    private var ceiling = -30f
    private val hop = size * 1_000_000_000L / rate

    fun add(sample: Float) {
        held[filled++] = sample
        if (filled == size) { filled = 0; Scope.push(analyse(held), level(held), hop) }
    }

    private fun level(x: FloatArray): Float { var sum = 0f; for (v in x) sum += v * v; return (sqrt(sum / x.size) * 1.9f).coerceAtMost(1f) }

    fun analyse(x: FloatArray): FloatArray {
        for (i in 0 until size) { re[i] = x[i] * window[i]; im[i] = 0f }
        fft()
        for (b in bands.indices) {
            var peak = 0f
            for (i in edges[b]..maxOf(edges[b], edges[b + 1] - 1)) peak = maxOf(peak, re[i] * re[i] + im[i] * im[i])
            // Higher bands carry less energy, so they get a lift to share the same scale.
            db[b] = 10 * log10(peak / (size * size / 16f) + 1e-9f) + b * .9f
        }
        // Follows how loud the recording is, so quiet and heavily mastered songs both use the whole scale.
        val top = db.max()
        ceiling = if (top > ceiling) top else maxOf(ceiling - .12f, -48f)
        for (b in bands.indices) {
            usual[b] += (db[b] - usual[b]) * .03f
            // Half how loud the band is, half how much it stands out from its own recent past.
            val loud = ((db[b] - ceiling + 34f) / 34f).coerceIn(0f, 1f)
            val fresh = ((db[b] - usual[b] + 5f) / 16f).coerceIn(0f, 1f)
            bands[b] = if (db[b] < -50f) 0f else loud * (.42f + .62f * fresh).coerceAtMost(1f)
        }
        return bands
    }

    private fun fft() {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val r = re[i]; re[i] = re[j]; re[j] = r; val m = im[i]; im[i] = im[j]; im[j] = m }
        }
        var length = 2
        while (length <= size) {
            val angle = -2 * PI / length
            val stepRe = cos(angle).toFloat(); val stepIm = sin(angle).toFloat()
            var start = 0
            while (start < size) {
                var wr = 1f; var wi = 0f
                for (i in start until start + length / 2) {
                    val o = i + length / 2
                    val tr = re[o] * wr - im[o] * wi; val ti = re[o] * wi + im[o] * wr
                    re[o] = re[i] - tr; im[o] = im[i] - ti
                    re[i] += tr; im[i] += ti
                    val next = wr * stepRe - wi * stepIm; wi = wr * stepIm + wi * stepRe; wr = next
                }
                start += length
            }
            length = length shl 1
        }
    }
}

/** Sits between the decoder and the speaker: equalises the sound and shows it to the visuals. */
@OptIn(UnstableApi::class)
class Rack(private val analyse:Boolean=true) : BaseAudioProcessor() {
    private data class Curve(val gains:List<Float>,val tuning:Map<Int,BandTuning>)
    @Volatile private var curve: Curve? = null
    private var applied: Curve? = null
    private var eq: Equaliser? = null
    private var analyser: Analyser? = null

    @Volatile private var options: ChannelOptions? = null
    private var activeOptions: ChannelOptions? = null
    private var mixer: ChannelMix? = null
    private var tags=emptyMap<String,String>()
    private var replayMode=0
    @Volatile private var replayGain=1f
    internal fun tagGain(values:Map<String,String>) {
        tags=values
        replayGain=replayScale(tags,replayMode)
    }
    @Volatile private var levelAudio=false
    private var leveler:Leveler?=null

    internal fun set(settings: app.stratos.data.Settings) {
        replayMode=settings.replayGain
        replayGain=replayScale(tags,replayMode)
        levelAudio=settings.levelAudio
        curve = if (settings.eqOn && settings.eq.any { abs(it) > .05f }) Curve(settings.eq,settings.tuning) else null
        options = ChannelOptions(settings.preampDb, settings.balance, settings.mono, settings.crossfeed)
            .takeUnless { it == ChannelOptions() }
    }

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        return format
    }

    override fun queueInput(input: ByteBuffer) {
        val format = inputAudioFormat
        val next = curve
        if (applied != next) {
            applied = next
            eq = next?.let { Equaliser(format.sampleRate, format.channelCount, it.gains, it.tuning) }
        }
        val requested = options
        if (activeOptions != requested) {
            activeOptions = requested
            mixer = requested?.let { ChannelMix(format.sampleRate, it) }
        }
        if(!levelAudio) leveler=null
        else if(leveler==null) leveler=Leveler(format.sampleRate)
        val scale=replayGain
        val level=leveler
        val mixChannels = mixer
        val scope = if(analyse) analyser ?: Analyser(format.sampleRate).also { analyser = it } else null
        val filter = eq
        val out = replaceOutputBuffer(input.remaining())
        val channels = format.channelCount
        while (input.remaining() >= channels * 2) {
            var attenuation=scale
            if(level!=null) {
                var energy=0f
                for(c in 0 until channels) {
                    val sample=input.getShort(input.position()+c*2)/32768f
                    energy+=sample*sample
                }
                attenuation*=level.tick(energy/channels*scale*scale)
            }
            if (channels == 2 && mixChannels != null) {
                mixChannels.process(input.short / 32768f * attenuation, input.short / 32768f * attenuation)
                val l = filter?.process(mixChannels.left, 0) ?: mixChannels.left
                val r = filter?.process(mixChannels.right, 1) ?: mixChannels.right
                out.putShort((l * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort((r * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                scope?.add((l + r) * .5f)
                continue
            }
            var mix = 0f
            for (c in 0 until channels) {
                val raw = input.short
                val sample = raw / 32768f * attenuation * (mixChannels?.gain ?: 1f)
                val x = filter?.process(sample, c) ?: sample
                out.putShort(if (filter == null && mixChannels == null && level==null && scale==1f) raw else (x * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                mix += x
            }
            scope?.add(mix / channels)
        }
        out.flip()
    }

    override fun onFlush() = clear()
    override fun onReset() = clear()
    private fun clear() { leveler=null; activeOptions = null; mixer = null; applied = null; eq = null; analyser = null; if(analyse) Scope.flush() }
}
