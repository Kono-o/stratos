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
