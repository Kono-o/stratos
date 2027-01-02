package app.stratos.play

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow

/** Conservative channel processing. No gain above unity and no allocations inside the audio loop. */
internal data class ChannelOptions(
    val preampDb: Int = 0, val balance: Int = 0, val mono: Boolean = false, val crossfeed: Int = 0,
)

internal class ChannelMix(rate: Int, options: ChannelOptions) {
    val gain = 10f.pow(options.preampDb.coerceIn(-24, 0) / 20f)
    private val mono = options.mono
    private val amount = options.crossfeed.coerceIn(0, 40) / 100f
    private val alpha = (1 - exp(-2 * PI * 700 / rate.coerceAtLeast(1))).toFloat()
    private val leftGain = (1 - options.balance / 100f).coerceIn(0f, 1f) * gain
    private val rightGain = (1 + options.balance / 100f).coerceIn(0f, 1f) * gain
    private var lowDifference = 0f
    var left = 0f
        private set
    var right = 0f
        private set

    fun process(l: Float, r: Float) {
        val difference = l - r
        val adjust = when {
            mono -> difference * .5f
            amount == 0f -> 0f
            else -> {
                lowDifference += alpha * (difference - lowDifference)
                lowDifference * amount
            }
        }
        left = (l - adjust).coerceIn(-1f, 1f) * leftGain
        right = (r + adjust).coerceIn(-1f, 1f) * rightGain
    }
}

/** Stereo-linked RMS levelling. Measure before the preamp and keep quiet passages at or below unity. */
internal class Leveler(rate:Int) {
    private val block=(rate/20).coerceAtLeast(1)
    private val attack=(1-exp(-1.0/(rate*.12))).toFloat()
    private val release=(1-exp(-1.0/(rate*3.0))).toFloat()
    private var energy=0.0
    private var count=0
    private var target=1f
    private var gain=1f

    fun tick(power:Float):Float {
        energy+=power
        if(++count==block) {
            val rms=kotlin.math.sqrt(energy/block)
            // Freeze on silence so long gaps do not bring back a loud transient.
            if(rms>.003) target=(.126/rms).toFloat().coerceIn(.125f,1f)
            energy=0.0
            count=0
        }
        gain+=(target-gain)*(if(target<gain) attack else release)
        return gain
    }
}
