package app.stratos.ui

import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.stratos.StratosApp
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/** Which way the phone leans, -1 to 1 each way. Surfaces read it while drawing, so light slides over them as it moves. */
object Tilt {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
}

@Composable
fun TiltSensor(on: Boolean) {
    val context = LocalContext.current
    LifecycleResumeEffect(on) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gravity = if (on) sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val listener = object : SensorEventListener {
            var sx = 0f; var sy = 0f
            override fun onSensorChanged(e: SensorEvent) {
                sx += ((e.values[0] / 9.81f).coerceIn(-1f, 1f) - sx) * .18f
                sy += ((e.values[1] / 9.81f - .7f).coerceIn(-1f, 1f) - sy) * .18f
                // Ignore a hand's tremor, so a phone held still draws nothing.
                if (abs(sx - Tilt.x) > .012f) Tilt.x = sx
                if (abs(sy - Tilt.y) > .012f) Tilt.y = sy
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        if (gravity != null) sensors.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_UI) else { Tilt.x = 0f; Tilt.y = 0f }
        onPauseOrDispose { sensors.unregisterListener(listener) }
    }
}

/** A tick under the finger, unless they've turned those off. */
fun View.tick(kind: Int = HapticFeedbackConstants.CLOCK_TICK) {
    if (StratosApp.graph.prefs.settings.value.haptics) performHapticFeedback(kind)
}

/** Barely-there texture. It keeps long gradients from banding. */
private val grain by lazy {
    val size = 256
    val random = Random(7)
    val pixels = IntArray(size * size) { val v = random.nextFloat() - .5f; ((abs(v) * 13).toInt() shl 24) or (if (v > 0) 0xFFFFFF else 0) }
    ShaderBrush(ImageShader(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** What everything sits on. In the dark that's nothing at all, so those pixels stay off. */
fun Modifier.body(): Modifier = drawBehind {
    if (!Ink.skin.light) return@drawBehind drawRect(Ink.skin.top)
    drawRect(Brush.verticalGradient(listOf(Ink.skin.top, Ink.skin.bottom)))
    drawRect(grain)
}

/** A soft shadow built from a few stacked shapes, so it looks the same on every Android version. Black has none to cast. */
fun DrawScope.shadow(area: Rect, radius: Float, spread: Float, drop: Float, strength: Float) {
    if (!Ink.skin.light) return
    for (i in 6 downTo 1) {
        val grow = spread * i / 6
        drawRoundRect(Color.Black.copy(alpha = strength / 6), Offset(area.left - grow, area.top - grow + drop), Size(area.width + grow * 2, area.height + grow * 2), CornerRadius(radius + grow))
    }
}

/** A fine edge. In the dark it's what separates one thing from the next. */
fun DrawScope.edge(r: Float, color: Color = Ink.Line, at: Offset = Offset.Zero, area: Size = size) {
    val hair = 1.dp.toPx()
    drawRoundRect(color, at + Offset(hair / 2, hair / 2), Size(area.width - hair, area.height - hair), CornerRadius(r - hair / 2), style = Stroke(hair))
}

/** Light catching the top of something solid. It slides along as the phone tilts. */
fun DrawScope.rim(r: Float, strength: Float = 1f, at: Offset = Offset.Zero, area: Size = size) {
    val hair = 1.dp.toPx()
    val a = (if (Ink.skin.light) .95f else .2f) * strength
    drawRoundRect(
        Brush.linearGradient(listOf(Color.White.copy(alpha = a), Color.White.copy(alpha = a * .3f), Color.White.copy(alpha = a * .3f)), at + Offset(area.width * (.3f - Tilt.x * .3f), 0f), at + Offset(area.width * (.7f + Tilt.x * .3f), area.height)),
        at + Offset(hair / 2, hair / 2), Size(area.width - hair, area.height - hair), CornerRadius(r - hair / 2), style = Stroke(hair),
    )
}

/** A single light above the left shoulder. In a recess the highlights swap sides. Black glass, [onGlass], has no surface to catch it. */
fun Modifier.relief(radius: Dp, inset: Boolean = false, depth: Dp = 5.dp, onGlass: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    val light = Ink.skin.light
    val shade = Shadow(depth * 1.8f, if (light) Color(0x52465782) else Color(0xC0000000), offset = DpOffset(depth * .8f, depth))
    val shine = Shadow(depth * 1.6f, if (light && !onGlass) Color.White else Color(0x15FFFFFF), offset = DpOffset(-depth * .8f, -depth))
    return if (inset) innerShadow(shape, shade).innerShadow(shape, shine)
    else dropShadow(shape, shine).dropShadow(shape, shade)
}

fun Modifier.panel(radius: Dp = Corner.Panel, fill: Color? = null): Modifier =
    relief(radius).drawBehind { drawPanel(radius.toPx(), fill ?: Ink.Panel) }

fun DrawScope.drawPanel(r: Float, fill: Color) {
    drawRoundRect(Brush.linearGradient(listOf(lerp(fill, Color.White, if (Ink.skin.light) .23f else .03f), fill)), cornerRadius = CornerRadius(r))
    rim(r, .75f)
}

@Composable
fun Panel(modifier: Modifier = Modifier, radius: Dp = Corner.Panel, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter).panel(radius).clip(RoundedCornerShape(radius)), content = content)

fun Modifier.well(radius: Dp = Corner.Key, fill: Color? = null): Modifier =
    relief(radius, inset = true, depth = 3.dp).drawBehind { drawWell(radius.toPx(), fill ?: Ink.Well) }

fun DrawScope.drawWell(r: Float, fill: Color) {
    drawRoundRect(fill, cornerRadius = CornerRadius(r))
}

/** Evenly spaced marks, like the edge of a ruler, with a longer one every [major]. [lit] says how strongly each is on, 0 to 1. */
fun DrawScope.ruler(count: Int, major: Int, top: Float, high: Float, color: Color, on: Color = Ink.Needle, inset: Float = 0f, lit: (Int) -> Float = { 0f }) {
    val step = (size.width - inset * 2) / count; val hair = 1.dp.toPx()
    for (i in 0..count) {
        val v = lit(i); val x = inset + i * step
        drawLine(lerp(color, on, v), Offset(x, top), Offset(x, top + high * (if (i % major == 0) 1f else .55f)), hair * (1f + v * .5f))
    }
}

/** Black glass. Whatever is inside reads as light. */
val LocalLit = compositionLocalOf { false }
val textColor @Composable get() = if (LocalLit.current) Ink.Glow else Ink.Text
val softColor @Composable get() = if (LocalLit.current) Ink.GlowSoft else Ink.Soft

@Composable
fun Glass(modifier: Modifier = Modifier, radius: Dp = Corner.Glass, align: Alignment = Alignment.TopStart, framed: Boolean = true, content: @Composable BoxScope.() -> Unit) = Box(
    modifier.then(if (framed) Modifier.relief(radius, depth = 3.dp, onGlass = LocalLit.current) else Modifier).clip(RoundedCornerShape(radius)).drawWithContent {
        drawRect(Ink.Glass)
        drawContent()
        if (framed && !Ink.skin.light) edge(radius.toPx())
    },
    align,
) { CompositionLocalProvider(LocalLit provides true, LocalContentColor provides Ink.Glow) { content() } }

/** A point of light. */
fun DrawScope.lamp(at: Offset, on: Float, radius: Float = 2.4.dp.toPx(), color: Color = Ink.Needle) {
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .45f * on), Color.Transparent), at, radius * 4.5f), radius * 4.5f, at)
    drawCircle(lerp(lerp(color, Color.Black, .6f), color, on), radius, at)
}

enum class Finish { Plain, Bright }

/**
 * A machined key. [press] sinks it, [on] lights it from underneath.
 */
fun DrawScope.keycap(press: Float, r: Float, finish: Finish = Finish.Plain, on: Float = 0f, area: Rect = Rect(Offset.Zero, size), raised: Boolean = true) {
    val light = Ink.skin.light
    val bright = finish == Finish.Bright
    val top = if (!bright) Ink.skin.keyTop else lerp(Ink.Needle, Color.White, .15f)
    val bottom = if (!bright) Ink.skin.keyBottom else lerp(Ink.Needle, Color.Black, .13f)
    val up = 1 - press
    if (raised) shadow(area, r, 4.dp.toPx() * up + 1f, 2.dp.toPx() * up, .13f)
    val corner = CornerRadius(r)
    drawRoundRect(Brush.verticalGradient(listOf(lerp(top, bottom, press * .8f), lerp(bottom, Color.Black, press * (if (light) .06f else .3f))), area.top, area.bottom), area.topLeft, area.size, corner)
    if (on > 0) drawRoundRect(Brush.radialGradient(listOf(Ink.Needle.copy(alpha = (if (light) .2f else .42f) * on), Color.Transparent), Offset(area.center.x, area.bottom + area.height * .1f), max(area.width * .62f, area.height * .85f)), area.topLeft, area.size, corner)

    rim(r, if (bright) (if (light) .2f else 1.6f) else up, area.topLeft, area.size)
}

/** The little bar on keys that stay on. */
fun DrawScope.bar(on: Float, y: Float = size.height - 6.dp.toPx(), x: Float = size.width / 2) {
    val w = (8 + 10 * on).dp.toPx(); val h = 2.dp.toPx()
    drawRect(lerp(Ink.Faint.copy(alpha = .5f), Ink.Needle, on), Offset(x - w / 2, y - h / 2), Size(w, h))
}

/**
 * A key you can press. It sinks under your finger and springs back.
 * [lamp] is for keys that stay on: null for none, otherwise whether it's lit.
 */
@Composable
fun Key(
    label: String, modifier: Modifier = Modifier, lamp: Boolean? = null, finish: Finish = Finish.Plain, radius: Dp = Corner.Key,
    enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, if (held) tween(50) else spring(.38f, 650f), label = "press")
    val lit by animateFloatAsState(if (lamp == true) 1f else 0f, tween(220), label = "lamp")
    Click(held)
    Box(
        modifier.graphicsLayer { alpha = if (enabled) 1f else .45f; val s = 1f - press * .045f; scaleX = s; scaleY = s }
            // A see-through layer is cut off at its own edges, which would turn the shadow into a square. A key that's off lies flat.
            .then(if (enabled) Modifier.relief(radius, inset = held, depth = 4.dp, onGlass = LocalLit.current) else Modifier)
            .drawBehind {
                keycap(press.coerceIn(0f, 1f), radius.toPx(), finish, lit, raised = enabled)
                if (lamp != null) bar(lit)
            }
            .clickable(touch, null, enabled, role = role, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        val color = if (finish == Finish.Bright) Ink.OnNeedle else lerp(Ink.Text, Ink.Needle, lit)
        CompositionLocalProvider(LocalContentColor provides color, LocalLit provides false) { Box(contentAlignment = Alignment.Center, content = content) }
    }
}

@Composable
fun Click(held: Boolean) {
    val view = LocalView.current
    LaunchedEffect(held) { if (held) view.tick(HapticFeedbackConstants.VIRTUAL_KEY) }
}

@Composable
fun IconKey(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, lamp: Boolean? = null, size: Dp = 46.dp, glyph: Dp = 21.dp, finish: Finish = Finish.Plain, enabled: Boolean = true, onClick: () -> Unit) =
    Key(label, modifier.size(size), lamp, finish, radius = size / 2, enabled = enabled, onClick = onClick) { Glyph(icon, Modifier.padding(bottom = if (lamp != null) 5.dp else 0.dp), LocalContentColor.current, glyph) }

/** Colour at [v] (0..1) along the current spectrum. */
fun heat(v: Float): Color {
    val s = Ink.skin.spectrum
    val x = v.coerceIn(0f, 1f) * (s.size - 1)
    val i = x.toInt().coerceAtMost(s.size - 2)
    return lerp(s[i], s[i + 1], x - i)
}
