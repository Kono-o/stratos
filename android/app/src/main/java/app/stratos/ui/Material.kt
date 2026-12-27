package app.stratos.ui

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/** Bead-blasted metal: single-pixel speckle, too fine to read as a pattern. */
private val grain by lazy {
    val size = 256
    val random = Random(7)
    val pixels = IntArray(size * size) { val v = random.nextFloat() - .5f; ((kotlin.math.abs(v) * 34).toInt() shl 24) or (if (v > 0) 0xFFFFFF else 0) }
    ShaderBrush(ImageShader(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** The moulded body everything is mounted on. */
fun Modifier.body(): Modifier = drawBehind {
    drawRect(Brush.verticalGradient(listOf(Ink.skin.top, Ink.skin.bottom)))
    drawRect(grain)
}

private fun DrawScope.round(color: Color, inset: Float, radius: Float, dy: Float = 0f) =
    drawRoundRect(color, Offset(inset, inset + dy), Size(size.width - inset * 2, size.height - inset * 2), CornerRadius((radius - inset).coerceAtLeast(0f)))

/** A soft shadow built from a few stacked shapes, so it looks the same on every Android version. */
fun DrawScope.shadow(area: Rect, radius: Float, spread: Float, drop: Float, strength: Float) {
    for (i in 5 downTo 1) {
        val grow = spread * i / 5
        drawRoundRect(Color.Black.copy(alpha = strength / 5), Offset(area.left - grow, area.top - grow + drop), Size(area.width + grow * 2, area.height + grow * 2), CornerRadius(radius + grow))
    }
}

/** A dip in the body: dark lip above, light catching the lip below. */
fun Modifier.well(radius: Dp = 8.dp, fill: Color? = null): Modifier = drawBehind { drawWell(radius.toPx(), fill ?: Ink.Well) }

fun DrawScope.drawWell(r: Float, fill: Color) {
    val hair = 1.dp.toPx()
    drawRoundRect(Color.White.copy(alpha = if (Ink.skin.light) .75f else .13f), Offset(0f, hair * 1.3f), size, CornerRadius(r))
    drawRoundRect(lerp(fill, Color.Black, .32f), Offset.Zero, size, CornerRadius(r))
    drawRoundRect(fill, Offset(hair, hair * 1.6f), Size(size.width - hair * 2, size.height - hair * 2.4f), CornerRadius(r - hair))
    drawRoundRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = .16f), 1f to Color.Transparent, endY = 9.dp.toPx()), Offset(hair, hair * 1.6f), Size(size.width - hair * 2, size.height - hair * 2.4f), CornerRadius(r - hair))
}

/** Black glass set into the body. Whatever is inside reads as light. */
val LocalLit = compositionLocalOf { false }
val textColor @Composable get() = if (LocalLit.current) Ink.Glow else Ink.Text
val softColor @Composable get() = if (LocalLit.current) Ink.GlowSoft else Ink.Soft

@Composable
fun Glass(modifier: Modifier = Modifier, radius: Dp = 10.dp, align: Alignment = Alignment.TopStart, content: @Composable BoxScope.() -> Unit) = Box(
    modifier.drawBehind {
        val r = radius.toPx(); val hair = 1.dp.toPx()
        drawRoundRect(Color.White.copy(alpha = if (Ink.skin.light) .8f else .16f), Offset(0f, hair * 1.5f), size, CornerRadius(r))
        drawRoundRect(lerp(Ink.skin.bottom, Color.Black, if (Ink.skin.light) .55f else .8f), Offset.Zero, size, CornerRadius(r))
    }.padding(2.dp).clip(RoundedCornerShape(radius - 2.dp)).drawWithContent {
        drawRect(Ink.Glass)
        drawContent()
        // Shade under the top lip, then a raked reflection.
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = if (Ink.skin.glassLight) .14f else .5f), 1f to Color.Transparent, endY = 7.dp.toPx()))
        val sheen = Color.White.copy(alpha = if (Ink.skin.glassLight) .35f else .055f)
        drawRect(Brush.linearGradient(0f to sheen, .42f to sheen.copy(alpha = sheen.alpha * .35f), .425f to Color.Transparent, start = Offset.Zero, end = Offset(size.width * .75f, size.height.coerceAtLeast(size.width * .35f))))
    },
    align,
) { CompositionLocalProvider(LocalLit provides true, LocalContentColor provides Ink.Glow) { content() } }

/** A small indicator lamp. */
fun DrawScope.lamp(at: Offset, on: Float, radius: Float = 2.4.dp.toPx(), color: Color = Ink.Needle) {
    drawCircle(Color.Black.copy(alpha = .35f), radius * 1.35f, at)
    drawCircle(lerp(lerp(color, Color.Black, .68f), color, on), radius, at)
    if (on > 0) {
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .5f * on), Color.Transparent), at, radius * 4), radius * 4, at)
        drawCircle(Color.White.copy(alpha = .65f * on), radius * .38f, at + Offset(-radius * .25f, -radius * .3f))
    }
}

enum class Finish { Plain, Dark }

/** Draws a keycap standing [1 - press] out of its socket. */
fun DrawScope.keycap(press: Float, r: Float, finish: Finish = Finish.Plain) {
    val hair = 1.dp.toPx()
    val light = Ink.skin.light
    var top = Ink.skin.keyTop; var bottom = Ink.skin.keyBottom
    if (finish == Finish.Dark) { top = if (light) Color(0xFF3A3D3F) else Ink.skin.glow; bottom = if (light) Color(0xFF17191A) else lerp(Ink.skin.glow, Color.Black, .22f); if (Ink.skin.id == "cobalt") { top = Color(0xFF4A66EC); bottom = Color(0xFF2239B4) } }
    // Socket
    drawRoundRect(Color.White.copy(alpha = if (light) .7f else .12f), Offset(0f, hair * 1.2f), size, CornerRadius(r))
    drawRoundRect(lerp(Ink.skin.bottom, Color.Black, if (light) .36f else .62f), Offset.Zero, size, CornerRadius(r))
    val inset = hair * 1.5f
    val lift = hair * 2.6f * (1 - press)
    val cap = Size(size.width - inset * 2, size.height - inset * 2 - hair * 2.6f)
    val at = Offset(inset, inset + hair * 2.6f - lift)
    // Side wall, then the face
    drawRoundRect(lerp(bottom, Color.Black, .34f), Offset(inset, inset + hair * 2.6f), cap, CornerRadius(r - inset))
    drawRoundRect(Brush.verticalGradient(listOf(lerp(top, Color.Black, press * .16f), lerp(bottom, Color.Black, press * .12f)), at.y, at.y + cap.height), at, cap, CornerRadius(r - inset))
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (finish == Finish.Dark && light) .3f else if (light) .95f else .28f), Color.White.copy(alpha = .02f)), at.y, at.y + cap.height * .7f), at + Offset(hair / 2, hair / 2), Size(cap.width - hair, cap.height - hair), CornerRadius(r - inset), style = Stroke(hair))
}

/**
 * A moulded key. It travels when pressed and clicks under your finger.
 * [lamp] adds an indicator: null for none, otherwise whether it's lit.
 */
@Composable
fun Key(
    label: String, modifier: Modifier = Modifier, lamp: Boolean? = null, finish: Finish = Finish.Plain, radius: Dp = 7.dp,
    enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, if (held) tween(40) else spring(.5f, 900f), label = "press")
    val lit by animateFloatAsState(if (lamp == true) 1f else 0f, tween(160), label = "lamp")
    Click(held)
    Box(
        modifier.graphicsLayer { alpha = if (enabled) 1f else .5f }
            .drawBehind {
                keycap(press.coerceIn(0f, 1f), radius.toPx(), finish)
                if (lamp != null) lamp(Offset(size.width / 2, 8.5.dp.toPx() + 2.dp.toPx() * press), lit)
            }
            .clickable(touch, null, enabled, role = role, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        val color = if (finish == Finish.Dark) (if (Ink.skin.light) Color.White else Color.Black) else Ink.Text
        CompositionLocalProvider(LocalContentColor provides color, LocalLit provides false) {
            Box(Modifier.graphicsLayer { translationY = (press - .55f) * 2.4.dp.toPx() }, Alignment.Center, content = content)
        }
    }
}

@Composable
fun Click(held: Boolean) {
    val view = LocalView.current
    LaunchedEffect(held) { if (held) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
}

@Composable
fun IconKey(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, lamp: Boolean? = null, size: Dp = 44.dp, glyph: Dp = 21.dp, finish: Finish = Finish.Plain, enabled: Boolean = true, onClick: () -> Unit) =
    Key(label, modifier.size(size), lamp, finish, enabled = enabled, onClick = onClick) { Glyph(icon, Modifier.padding(top = if (lamp != null) 7.dp else 0.dp), LocalContentColor.current, glyph) }

/** Corner marks around a readout. */
fun DrawScope.brackets(color: Color, arm: Float = 9.dp.toPx(), inset: Float = 0f) {
    val w = size.width - inset; val h = size.height - inset; val t = 1.2.dp.toPx()
    for ((x, y, dx, dy) in listOf(listOf(inset, inset, 1f, 1f), listOf(w, inset, -1f, 1f), listOf(inset, h, 1f, -1f), listOf(w, h, -1f, -1f))) {
        drawLine(color, Offset(x, y), Offset(x + arm * dx, y), t); drawLine(color, Offset(x, y), Offset(x, y + arm * dy), t)
    }
}

/** Colour at [v] (0..1) along the fitted faceplate's spectrum. */
fun heat(v: Float): Color {
    val s = Ink.skin.spectrum
    val x = v.coerceIn(0f, 1f) * (s.size - 1)
    val i = x.toInt().coerceAtMost(s.size - 2)
    return lerp(s[i], s[i + 1], x - i)
}
