package app.stratos.ui

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.data.Artist
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val MOST = 7
private const val JOINS = 10

/** A skin stretched over reels and the belts between them, with the sound spreading out from it like rings on water. */
private const val SKIN = """
uniform float2 size; uniform float unit; uniform float bass; uniform float flow; uniform float count; uniform float joins;
uniform float3 node[7]; uniform float4 join[10]; uniform float thin[10];
layout(color) uniform half4 hot; layout(color) uniform half4 deep; layout(color) uniform half4 cold; layout(color) uniform half4 ink; layout(color) uniform half4 base;

float melt(float a, float b, float k) { float h = max(k - abs(a - b), 0.0) / k; return min(a, b) - h * h * k * 0.25; }

half4 main(float2 p) {
    float d = 1e5;
    for (int i = 0; i < 7; i++) { if (float(i) < count) d = melt(d, length(p - node[i].xy) - node[i].z, unit * 26.0); }
    for (int i = 0; i < 10; i++) {
        if (float(i) < joins) {
            float2 a = p - join[i].xy; float2 b = join[i].zw - join[i].xy;
            float t = clamp(dot(a, b) / max(dot(b, b), 1.0), 0.0, 1.0);
            d = melt(d, length(a - b * t) - thin[i] * unit, unit * 26.0);
        }
    }
    float x = d / unit;
    half3 c = base.rgb;
    if (x > 0.0) {
        float far = exp(-x / 34.0);
        c += mix(cold.rgb, deep.rgb, half(exp(-x / 16.0))) * half(exp(-x / (13.0 + 16.0 * bass)) * (0.55 + 0.45 * bass));
        // Contours, closer together near the shape
        float s = 3.2 * sqrt(x + 1.0) - flow;
        float gap = abs(fract(s) - 0.5) / (1.6 / sqrt(x + 1.0));
        c += mix(hot.rgb, ink.rgb, half(smoothstep(4.0, 40.0, x))) * half((1.0 - smoothstep(0.32, 0.75, gap)) * far * 0.62 * smoothstep(3.0, 7.0, x));
    } else {
        c = mix(base.rgb, deep.rgb, half(0.55 + 0.45 * smoothstep(-26.0, 0.0, x)));
        c = mix(c, hot.rgb, half(0.55 * smoothstep(-9.0, 0.0, x) + 0.2 * bass));
    }
    // The rings die away before the edges of the picture
    float2 rim = min(p, size - p) / unit;
    if (x > 1.4) c = mix(base.rgb, c, half(smoothstep(0.0, 34.0, rim.y) * smoothstep(-20.0, 26.0, rim.x)));
    c = mix(c, mix(hot.rgb, ink.rgb, half(0.25 * bass)), half(1.0 - smoothstep(0.7, 1.4, abs(x))));
    return half4(c, 1.0);
}
"""

@RequiresApi(33)
private class Stretch {
    val shader = RuntimeShader(SKIN)
    val brush = ShaderBrush(shader)
    val nodes = FloatArray(MOST * 3); val joins = FloatArray(JOINS * 4); val thin = FloatArray(JOINS)
}

private fun o(x: Float, y: Float) = Offset(x, y)
private val places = listOf(
    listOf(o(.5f, .47f)),
    listOf(o(.27f, .5f), o(.73f, .44f)),
    listOf(o(.25f, .3f), o(.72f, .25f), o(.5f, .73f)),
    listOf(o(.24f, .25f), o(.7f, .2f), o(.32f, .73f), o(.77f, .68f)),
    listOf(o(.23f, .2f), o(.71f, .17f), o(.48f, .5f), o(.2f, .8f), o(.77f, .8f)),
    listOf(o(.21f, .17f), o(.66f, .15f), o(.42f, .47f), o(.83f, .47f), o(.2f, .81f), o(.67f, .81f)),
    listOf(o(.2f, .15f), o(.65f, .14f), o(.4f, .42f), o(.83f, .4f), o(.17f, .69f), o(.6f, .69f), o(.86f, .87f)),
)
private val heights = listOf(200, 210, 300, 340, 400, 420, 480)
private val reels = listOf(54, 48, 45, 42, 40, 38, 36)

/** Favourite artists as reels on one stretchy belt. They hum along with the music. Drag one and the rest hang on; tap it to open the artist. */
@Composable
fun Reels(artists: List<Artist>, playing: Boolean, modifier: Modifier = Modifier, onOpen: (Artist) -> Unit) {
    val shown = artists.take(MOST)
    if (shown.isEmpty()) return
    val n = shown.size
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val view = LocalView.current
    val meter = rememberMeter(playing)
    val pulls = remember(shown.map { it.id }) { shown.map { Animatable(Offset.Zero, Pair2) } }
    val links = remember(n) {
        val at = places[n - 1]
        // Each hangs off its nearest neighbour, and every other one off the next nearest too.
        (1 until n).flatMap { i -> (0 until i).sortedBy { hypot(at[i].x - at[it].x, at[i].y - at[it].y) }.take(if (i % 2 == 0) 2 else 1).map { i to it } }.take(JOINS)
    }
    BoxWithConstraints(modifier.then(if (Ink.skin.light) Modifier.padding(horizontal = Gutter).clip(RoundedCornerShape(Corner.Glass)) else Modifier).fillMaxWidth().height(heights[n - 1].dp)) {
        val wide = with(density) { maxWidth.toPx() }; val high = with(density) { maxHeight.toPx() }; val unit = density.density
        val rest = remember(n, wide, high) { places[n - 1].map { Offset(it.x * wide, it.y * high) } }
        fun spot(i: Int): Offset = rest[i] + pulls[i].value + Offset(sin(meter.time * .9f + i * 2.1f), sin(meter.time * .7f + i * 1.3f)) * (unit * 5f * min(1f, meter.level * 2.5f))
        val stretch = remember { if (canShade) Stretch() else null }
        Canvas(Modifier.fillMaxSize()) {
            meter.frame
            val at = List(n) { spot(it) }
            val bass = ((meter.bands[1] + meter.bands[2] + meter.bands[3]) / 3).coerceIn(0f, 1f)
            // A belt gets thinner the further it's pulled.
            val thin = links.map { (a, b) -> (8.5f * ((rest[a] - rest[b]).getDistance() / (at[a] - at[b]).getDistance().coerceAtLeast(1f))).coerceIn(3f, 14f) }
            if (stretch != null && android.os.Build.VERSION.SDK_INT >= 33) {
                at.forEachIndexed { i, p -> stretch.nodes[i * 3] = p.x; stretch.nodes[i * 3 + 1] = p.y; stretch.nodes[i * 3 + 2] = reels[i] * unit * (1 + .07f * bass) }
                links.forEachIndexed { i, (a, b) -> stretch.joins[i * 4] = at[a].x; stretch.joins[i * 4 + 1] = at[a].y; stretch.joins[i * 4 + 2] = at[b].x; stretch.joins[i * 4 + 3] = at[b].y; stretch.thin[i] = thin[i] }
                val s = Ink.skin
                stretch.shader.run {
                    setFloatUniform("size", size.width, size.height); setFloatUniform("unit", unit); setFloatUniform("bass", bass); setFloatUniform("flow", meter.time * .5f)
                    setFloatUniform("count", n.toFloat()); setFloatUniform("joins", links.size.toFloat())
                    setFloatUniform("node", stretch.nodes); setFloatUniform("join", stretch.joins); setFloatUniform("thin", stretch.thin)
                    setColorUniform("hot", s.spectrum[2].toArgb()); setColorUniform("deep", s.spectrum[1].toArgb()); setColorUniform("cold", s.spectrum[0].toArgb())
                    setColorUniform("ink", (if (s.light) s.text else s.glowSoft).toArgb()); setColorUniform("base", s.glass.toArgb())
                }
                drawRect(stretch.brush)
            } else drawPath(outline(size, 5 * unit, at, List(n) { reels[it] * unit }, links, thin.map { it * unit }), Ink.skin.spectrum[2], style = Stroke(2 * unit))
        }
        shown.forEachIndexed { i, artist ->
            val touch = remember { MutableInteractionSource() }
            val held by touch.collectIsPressedAsState()
            val r = reels[i].dp
            Click(held)
            Box(
                Modifier.size(r * 2).graphicsLayer { meter.frame; val p = spot(i); translationX = p.x - size.width / 2; translationY = p.y - size.height / 2 }
                    .pointerInput(artist.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            // Sideways picks a reel up. Up and down still scrolls the page.
                            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                            view.tick()
                            drag(start.id) { change ->
                                val by = change.positionChange()
                                change.consume()
                                scope.launch { pulls[i].snapTo(pulls[i].value + by) }
                                // Neighbours get tugged along.
                                pulls.forEachIndexed { j, p -> if (j != i) scope.launch { p.animateTo(pulls[i].value * .22f, spring(.5f, 200f)) } }
                            }
                            pulls.forEach { p -> scope.launch { p.animateTo(Offset.Zero, spring(.3f, 130f)) } }
                        }
                    }.clickable(touch, null, onClickLabel = "Open artist") { onOpen(artist) }.semantics { contentDescription = artist.name },
                Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    meter.frame
                    // The reel's teeth, turning with the music
                    rotate(meter.time * (40f - i * 4f) * if (i % 2 == 0) 1 else -1) {
                        val out = size.width / 2 - 3.5.dp.toPx()
                        for (k in 0 until 32) rotate(k * 360f / 32) { drawLine(Ink.Glow.copy(alpha = if (k % 4 == 0) .95f else .4f), Offset(center.x, center.y - out), Offset(center.x, center.y - out + 3.dp.toPx()), 1.2.dp.toPx()) }
                    }
                }
                Box(Modifier.size(r * 2 - 17.dp).clip(CircleShape).background(Ink.Glass), Alignment.Center) {
                    DotPicture(artist.art, 34, 34, Modifier.fillMaxSize(), artist.name)
                }
                Text(
                    artist.name, Modifier.align(Alignment.BottomCenter).requiredWidthIn(max = 128.dp).graphicsLayer { translationY = 13.dp.toPx() }
                        .background(Ink.Glass, RoundedCornerShape(Corner.Tiny)).border(1.dp, Ink.skin.spectrum[2], RoundedCornerShape(Corner.Tiny)).padding(horizontal = 6.dp, vertical = 3.dp),
                    Ink.Glow, style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val Pair2 = TwoWayConverter<Offset, AnimationVector2D>({ AnimationVector2D(it.x, it.y) }, { Offset(it.v1, it.v2) })

/** The same shape for phones that can't run the shader, traced by marching squares over a signed-distance field. */
private fun outline(area: Size, step: Float, at: List<Offset>, r: List<Float>, links: List<Pair<Int, Int>>, thin: List<Float>): Path {
    val cols = (area.width / step).toInt() + 2; val rows = (area.height / step).toInt() + 2
    val field = FloatArray(cols * rows); val melt = step * 5.2f
    fun mix(a: Float, b: Float): Float { val h = max(melt - abs(a - b), 0f) / melt; return min(a, b) - h * h * melt * .25f }
    for (row in 0 until rows) for (c in 0 until cols) {
        val x = c * step; val y = row * step
        var d = 1e6f
        for (i in at.indices) d = mix(d, hypot(x - at[i].x, y - at[i].y) - r[i])
        links.forEachIndexed { i, (a, b) ->
            val px = x - at[a].x; val py = y - at[a].y; val bx = at[b].x - at[a].x; val by = at[b].y - at[a].y
            val t = ((px * bx + py * by) / (bx * bx + by * by).coerceAtLeast(1f)).coerceIn(0f, 1f)
            d = mix(d, hypot(px - bx * t, py - by * t) - thin[i])
        }
        field[row * cols + c] = d
    }
    return Path().apply {
        for (row in 0 until rows - 1) for (c in 0 until cols - 1) {
            val i = row * cols + c
            val a = field[i]; val b = field[i + 1]; val e = field[i + cols + 1]; val f = field[i + cols]
            val x = c * step; val y = row * step
            var sx = 0f; var sy = 0f; var open = false
            fun hit(px: Float, py: Float) { if (open) { moveTo(sx, sy); lineTo(px, py); open = false } else { sx = px; sy = py; open = true } }
            if ((a < 0) != (b < 0)) hit(x + step * a / (a - b), y)
            if ((b < 0) != (e < 0)) hit(x + step, y + step * b / (b - e))
            if ((f < 0) != (e < 0)) hit(x + step * f / (f - e), y + step)
            if ((a < 0) != (f < 0)) hit(x, y + step * a / (a - f))
        }
    }
}
