package app.stratos.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.stratos.play.Scope
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** The sound right now, eased so it moves like a needle rather than flickering. Read [frame] while drawing to follow it. */
class Meter {
    private val raw = FloatArray(Scope.BANDS)
    val bands = FloatArray(Scope.BANDS)
    var level = 0f; private set
    var time = 0f; private set
    var frame by mutableLongStateOf(0L); private set

    fun step(seconds: Float, now: Long) {
        val loud = Scope.read(raw)
        for (i in bands.indices) bands[i] += (raw[i] - bands[i]) * min(1f, seconds * if (raw[i] > bands[i]) 26f else 7f)
        level += (loud - level) * min(1f, seconds * if (loud > level) 22f else 5f)
        time += seconds
        frame = now
    }
}

@Composable
fun rememberMeter(running: Boolean): Meter {
    val meter = remember { Meter() }
    LaunchedEffect(running) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        var last = 0L
        var after = 0f
        // Carries on briefly after a pause so everything settles instead of freezing.
        while (running || after < 1.2f) withFrameNanos { now ->
            val seconds = if (last == 0L) .016f else ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            if (!running) after += seconds
            meter.step(seconds, now)
        }
    }
    return meter
}

/** Segmented bars for the strip, two bands to a bar. */
fun DrawScope.bars(bands: FloatArray, count: Int = 12, segments: Int = 7) {
    val gap = size.width / count * .26f
    val w = size.width / count - gap
    val h = size.height / segments
    for (i in 0 until count) {
        val v = max(bands[i * 2], bands[i * 2 + 1])
        for (s in 0 until segments) {
            val on = v * segments > s + .35f
            drawRoundRect(if (on) heat(.25f + .75f * s / (segments - 1)) else Ink.Glow.copy(alpha = .07f), Offset(i * (w + gap), size.height - (s + 1) * h + h * .24f), Size(w, h * .72f), androidx.compose.ui.geometry.CornerRadius.Zero)
        }
    }
}

/**
 * Light split into its colours, like a leak across film: warm above the line, cool below.
 * Worked out on a small grid and stretched up, which is what makes it soft.
 */
class Beams {
    private val cols = 132; private val rows = 84
    private val pixels = IntArray(cols * rows)
    private val picture = android.graphics.Bitmap.createBitmap(cols, rows, android.graphics.Bitmap.Config.ARGB_8888)
    private val image = picture.asImageBitmap()

    // Colours along each beam, worked out once per faceplate. Blending per pixel is then plain integer maths.
    private var made: Skin? = null
    private val warm = IntArray(TONES); private val cool = IntArray(TONES)
    private fun mixTones(s: List<Color>) {
        for (i in 0 until TONES) {
            val t = i / (TONES - 1f) * 1.1f
            warm[i] = (if (t < .3f) lerp(s[4], s[3], t / .3f) else lerp(s[3], s[2], ((t - .3f) / .45f).coerceAtMost(1f))).toArgb()
            cool[i] = (if (t < .14f) lerp(s[4], s[2], t / .14f) else if (t < .4f) lerp(s[2], s[0], (t - .14f) / .26f) else lerp(s[0], s[1], ((t - .4f) / .4f).coerceAtMost(1f))).toArgb()
        }
    }
    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = (t * 256).toInt()
        val rb = ((a and 0xFF00FF) * (256 - k) + (b and 0xFF00FF) * k ushr 8) and 0xFF00FF
        val g = ((a and 0xFF00) * (256 - k) + (b and 0xFF00) * k ushr 8) and 0xFF00
        return 0xFF000000.toInt() or rb or g
    }

    fun draw(scope: DrawScope, meter: Meter) = with(scope) {
        val skin = Ink.skin
        if (made !== skin) { mixTones(skin.spectrum); made = skin }
        val base = skin.glass.toArgb(); val white = skin.spectrum[4].toArgb()
        val lobes = 12
        val mid = rows * .47f
        val core = FloatArray(rows) { y -> val d = mid - y - .5f; exp(-d * d / (2.2f + 16f * meter.level)) }
        for (x in 0 until cols) {
            val at = (x + .5f) / cols * lobes
            val i = at.toInt().coerceIn(0, lobes - 1)
            val across = at - i - .5f
            // Loud lobes swell until they touch; quiet ones stay thin.
            val v = max(meter.bands[i * 2], meter.bands[i * 2 + 1])
            val w = meter.bands[23 - i * 2] * .55f + v * .5f
            val up = exp(-across * across / (.018f + .16f * v * v)); val down = exp(-across * across / (.012f + .13f * w * w))
            val rise = 1.2f + mid * 1.02f * v * up; val fall = 1.2f + (rows - mid) * .98f * w * down
            for (y in 0 until rows) {
                val d = mid - y - .5f
                val t = if (d > 0) d / rise else -d / fall
                val c = core[y]
                val edge = 1f - ((t - .5f) / .52f).coerceIn(0f, 1f)
                val power = edge * edge * (3 - 2 * edge) * max(if (d > 0) up else down, c)
                val tone = (if (d > 0) warm else cool)[(t / 1.1f * (TONES - 1)).toInt().coerceIn(0, TONES - 1)]
                pixels[y * cols + x] = blend(base, blend(tone, white, c * .85f), max(power, c))
            }
        }
        picture.setPixels(pixels, 0, cols, 0, 0, cols, rows)
        drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

private const val TONES = 96

/** The four marks of the step grid, lightest to heaviest. */
fun DrawScope.mark(kind: Int, at: Offset, cell: Float, ink: Color) {
    val pad = cell * .06f; val c = cell - pad * 2; val o = at + Offset(pad, pad); val hair = max(1f, density * .9f)
    val centre = at + Offset(cell / 2, cell / 2)
    when (kind) {
        0 -> { val a = cell * .09f; drawLine(ink.copy(alpha = .55f), centre - Offset(a, 0f), centre + Offset(a, 0f), hair); drawLine(ink.copy(alpha = .55f), centre - Offset(0f, a), centre + Offset(0f, a), hair) }
        1 -> { var d = c * .12f; while (d < c * 2) { drawLine(ink.copy(alpha = .7f), o + Offset(max(0f, d - c), min(d, c)), o + Offset(min(d, c), max(0f, d - c)), hair * .85f); d += c * .24f } }
        2 -> { drawCircle(ink, c * .43f, centre, style = Stroke(hair * 1.15f)); drawCircle(ink, c * .09f, centre) }
        else -> drawRoundRect(ink, o, Size(c, c), androidx.compose.ui.geometry.CornerRadius(c * .06f))
    }
}

/** Sixteen steps of what the song is doing, written one column at a time under a moving head. */
class Steps(val cols: Int = 16, val rows: Int = 10) {
    val kinds = ByteArray(cols * rows)
    var col = 0; private set
    private var wait = 0f
    private var seen = 0f
    fun step(meter: Meter) {
        val dt = (meter.time - seen).coerceIn(0f, .1f)
        seen = meter.time
        wait += dt
        for (r in 0 until rows) {
            val v = meter.bands[(rows - 1 - r) * (meter.bands.size - 1) / (rows - 1)]
            val kind = if (v > .62f) 3 else if (v > .46f) 2 else if (v > .3f) 1 else 0
            val i = r * cols + col
            if (kind > kinds[i]) kinds[i] = kind.toByte()
        }
        if (wait > .18f && meter.level > .004f) { wait = 0f; col = (col + 1) % cols; for (r in 0 until rows) kinds[r * cols + col] = 0 }
    }
}

fun DrawScope.phase(steps: Steps, tape: FloatArray, at: Float) {
    val ink = Ink.Glow
    val margin = 22 * density
    val heard = tape.any { it > 0 }
    val cell = min((size.width - margin * 2) / steps.cols, size.height * (if (heard) .68f else .84f) / steps.rows)
    val wide = cell * steps.cols
    val left = (size.width - wide) / 2; val top = if (heard) margin else (size.height - cell * steps.rows) / 2
    drawRoundRect(Brush.verticalGradient(listOf(Ink.Needle, Ink.Needle.copy(alpha = .55f))), Offset(left + steps.col * cell, top - cell * .1f), Size(cell, cell * steps.rows + cell * .2f), androidx.compose.ui.geometry.CornerRadius(cell * .08f))
    for (r in 0 until steps.rows) for (c in 0 until steps.cols) {
        val kind = steps.kinds[r * steps.cols + c].toInt()
        // Columns cool as the head moves away from them.
        val age = ((steps.col - c + steps.cols) % steps.cols) / steps.cols.toFloat()
        mark(kind, Offset(left + c * cell, top + r * cell), cell, if (c == steps.col) Color.White else if (kind == 0) ink.copy(alpha = .35f) else heat(1f - age * .75f))
    }
    if (!heard) return
    // The whole song so far, underneath
    val base = size.height - margin * .7f
    val high = (base - (top + cell * steps.rows) - margin * .7f).coerceAtLeast(8f)
    val peak = tape.max().coerceAtLeast(.15f)
    val w = wide / tape.size
    tape.forEachIndexed { i, v -> if (v > 0) { val h = high * v * v / (peak * peak); drawLine(ink.copy(alpha = if (i <= at * tape.size) .8f else .3f), Offset(left + (i + .5f) * w, base), Offset(left + (i + .5f) * w, base - h), w * .6f) } }
}

@Composable
fun MeterBars(running: Boolean, modifier: Modifier = Modifier, count: Int = 12, segments: Int = 7) {
    val meter = rememberMeter(running)
    Canvas(modifier) { meter.frame; bars(meter.bands, count, segments) }
}

/** The sound as one restless line. */
@Composable
fun Squiggle(running: Boolean, color: Color, modifier: Modifier = Modifier) {
    val meter = rememberMeter(running)
    val path = remember { Path() }
    Canvas(modifier) {
        meter.frame
        val n = 12; val step = size.width / n; val mid = size.height / 2
        path.rewind(); path.moveTo(0f, mid)
        for (i in 1..n) {
            // Swings one way then the other, and calms down towards both ends.
            val calm = 1f - kotlin.math.abs(i - n / 2f) / (n / 2f) * .8f
            val y = if (i == n) mid else mid + (if (i % 2 == 0) 1 else -1) * (size.height * .06f + size.height * .44f * meter.bands[(i * 2 - 1).coerceAtMost(23)]) * calm
            path.quadraticTo((i - .5f) * step, if (i % 2 == 0) mid - (mid - y) * 1.2f else mid + (y - mid) * 1.2f, i * step, mid)
        }
        drawPath(path, color, style = Stroke(1.6f * density))
    }
}
