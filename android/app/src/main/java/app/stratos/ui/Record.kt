package app.stratos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import app.stratos.play.TAPE
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.sqrt

private const val OUTER = .965f
private const val INNER = .47f
private const val LABEL = .42f

/** The colour records are pressed in: the skin's own, deepened. */
val vinyl get() = lerp(Ink.skin.spectrum[2], Color.Black, .42f)

/**
 * A record playing. Its grooves are the song itself: each ring is as bright as that moment was loud, and the needle
 * rides the ring being heard now, so where the arm sits is how far in you are.
 */
@Composable
fun Turntable(art: String?, meter: Meter, tape: FloatArray, at: Float, playing: Boolean, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.clipToBounds()) {
    val r = minOf(maxHeight * .475f, maxWidth * .53f)
    val x = maxOf(maxWidth * .44f, r * .86f); val y = maxHeight * .5f
    // The arm lifts off to the side when nothing's playing.
    val down by animateFloatAsState(if (playing) 1f else 0f, spring(.75f, 90f), label = "arm")
    val heard by animateFloatAsState(at, spring(1f, 60f), label = "groove")
    Canvas(Modifier.fillMaxSize()) { meter.frame; platter(Offset(x.toPx(), y.toPx()), r.toPx(), tape, heard, meter) }
    val label = r * LABEL * 2
    Box(Modifier.offset(x - label / 2, y - label / 2).size(label).clip(CircleShape)) {
        Art(art, Modifier.fillMaxSize().graphicsLayer { meter.frame; rotationZ = meter.time * 110f })
    }
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(x.toPx(), y.toPx())
        drawCircle(Color.Black, r.toPx() * .034f, c)
        drawCircle(Color(0xFFDCE5E5), r.toPx() * .034f, c, style = Stroke(1.5f * density))
        arm(c, r.toPx(), heard, down)
    }
}

private fun DrawScope.platter(c: Offset, r: Float, tape: FloatArray, at: Float, meter: Meter) {
    val base = vinyl; val hot = lerp(Ink.skin.spectrum[2], Color.White, .12f)
    if (meter.level > .02f) drawCircle(Brush.radialGradient(.8f to Ink.skin.spectrum[2].copy(alpha = .5f * meter.level), 1f to Color.Transparent, center = c, radius = r * 1.18f), r * 1.18f, c)
    drawCircle(Brush.radialGradient(0f to lerp(base, Color.Black, .5f), .5f to lerp(base, Color.Black, .22f), 1f to base, center = c, radius = r), r, c)
    val rings = TAPE / 2; val band = (OUTER - INNER) * r / rings
    val peak = tape.max().coerceAtLeast(.15f)
    for (i in 0 until rings) {
        val v = (maxOf(tape[i * 2], tape[i * 2 + 1]) / peak).coerceIn(0f, 1f)
        val at0 = OUTER * r - (i + .5f) * band
        drawCircle(if (v > 0) lerp(lerp(base, Color.Black, .45f), hot, v * v) else lerp(base, Color.Black, .5f), at0, c, style = Stroke(band * (.34f + .3f * v)))
    }
    // The ring being heard
    drawCircle(Color.White.copy(alpha = .35f + .5f * meter.level), OUTER * r - at * rings * band, c, style = Stroke(1.2f * density))
    // Two wide soft lights, still while the record turns, moving when the phone tilts
    rotate(24f - Tilt.x * 80f + Tilt.y * 40f, c) {
        drawCircle(Brush.sweepGradient(0f to Color.Transparent, .1f to Color.White.copy(alpha = .2f), .22f to Color.Transparent, .5f to Color.Transparent, .6f to Color.White.copy(alpha = .13f), .74f to Color.Transparent, 1f to Color.Transparent, center = c), r, c)
    }
    drawCircle(lerp(base, Color.White, .3f).copy(alpha = .7f), r - density / 2, c, style = Stroke(density))
    drawCircle(Color.Black, r * (LABEL + .022f), c)
}

private fun DrawScope.arm(c: Offset, r: Float, at: Float, down: Float) {
    val pivot = Offset(size.width - 30 * density, 38 * density)
    val d = (pivot - c).getDistance(); val long = d * .93f
    val groove = r * (OUTER - at * (OUTER - INNER)); val reach = groove + (r * 1.1f - groove) * (1 - down)
    // Where a circle round the pivot meets the groove, on the side nearest you
    val a = (long * long - reach * reach + d * d) / (2 * d); val h = sqrt((long * long - a * a).coerceAtLeast(0f))
    val u = (c - pivot) / d; val n = Offset(u.y, -u.x)
    val tip = pivot + u * a + n * h
    val dir = (tip - pivot) / (tip - pivot).getDistance()
    val silver = Color(0xFFD9E2E2); val dark = Color(0xFF7E8A8B)
    val shade = Offset(3f, 5f) * density * (1f + (1 - down))
    drawLine(Color.Black.copy(alpha = .4f), pivot + shade, tip + shade, 6 * density, StrokeCap.Round)
    drawCircle(Color(0xFF0E1011), 23 * density, pivot); drawCircle(Color(0xFF343B3D), 23 * density, pivot, style = Stroke(density))
    // Counterweight behind the pivot
    drawLine(Color(0xFF3B4345), pivot - dir * (12 * density), pivot - dir * (27 * density), 17 * density)
    drawLine(dark, pivot, tip, 5.5f * density); drawLine(silver, pivot, tip, 3.4f * density); drawLine(Color.White, pivot, tip, density)
    drawCircle(Brush.verticalGradient(listOf(silver, dark), pivot.y - 11 * density, pivot.y + 11 * density), 11 * density, pivot)
    drawCircle(Color(0xFF0E1011), 4.5f * density, pivot)
    // Headshell, turned in slightly as real ones are
    val turn = atan2(dir.y, dir.x) * 180f / PI.toFloat() - 90f + 14f
    rotate(turn, tip) {
        drawRoundRect(Brush.horizontalGradient(listOf(silver, dark), tip.x - 6 * density, tip.x + 6 * density), tip - Offset(6f, 22f) * density, Size(12f, 27f) * density, CornerRadius(1.5f * density))
        drawRect(Ink.skin.spectrum[2], tip - Offset(6f, 3f) * density, Size(12f, 3f) * density)
    }
    if (down > .5f) lamp(tip + Offset(0f, 3 * density), down, 1.8f * density, Ink.skin.spectrum[2])
}

private operator fun Offset.div(by: Float) = Offset(x / by, y / by)
