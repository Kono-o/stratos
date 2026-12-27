package app.stratos.ui

import android.animation.ValueAnimator
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.stratos.R
import app.stratos.StratosApp

/**
 * Everything the app is made of right now: a [Shade] of plastic under some [Modes] of light.
 * [spectrum] runs from the quietest light to the brightest and colours every picture, meter and visual.
 */
class Skin(
    val light: Boolean, val black: Boolean,
    val top: Color, val bottom: Color, val panel: Color, val well: Color, val line: Color,
    val text: Color, val soft: Color, val faint: Color,
    val keyTop: Color, val keyBottom: Color,
    val glass: Color, val glow: Color, val glowSoft: Color,
    val needle: Color, val spectrum: List<Color>,
)

private fun blend(a: Skin, b: Skin, t: Float): Skin {
    if (t >= 1f) return b
    fun m(pick: (Skin) -> Color) = lerp(pick(a), pick(b), t)
    return Skin(
        b.light, b.black, m { it.top }, m { it.bottom }, m { it.panel }, m { it.well }, m { it.line }, m { it.text }, m { it.soft }, m { it.faint },
        m { it.keyTop }, m { it.keyBottom }, m { it.glass }, m { it.glow }, m { it.glowSoft }, m { it.needle }, a.spectrum.zip(b.spectrum) { x, y -> lerp(x, y, t) },
    )
}

/** A colour the app comes in. [needle] marks what's happening now, and has a deeper version for light mode. */
class Shade(val id: String, val name: String, val tint: Color, val needle: Color, val needleLight: Color, val spectrum: List<Color>)

private fun ramp(vararg c: Long) = c.map { Color(it) }
val Shades = listOf(
    Shade("ember", "Ember", Color(0xFF8E93A6), Color(0xFFFF8652), Color(0xFFC2410C), ramp(0xFF2C22B0, 0xFF3F83E0, 0xFFE8604A, 0xFFFFAA66, 0xFFFFF1DC)),
    Shade("violet", "Violet", Color(0xFFA06BFF), Color(0xFF6EF0B4), Color(0xFF6A2BD9), ramp(0xFF35107A, 0xFF7420D8, 0xFFAE55FF, 0xFFDDB4FF, 0xFFFFFFFF)),
    Shade("cobalt", "Cobalt", Color(0xFF4C74FF), Color(0xFF86A8FF), Color(0xFF2B49DB), ramp(0xFF14227A, 0xFF2B49DB, 0xFF6C8DFF, 0xFFB4C6FF, 0xFFF6F8FF)),
    Shade("aqua", "Aqua", Color(0xFF2FC4C4), Color(0xFFFFC073), Color(0xFF0B6E78), ramp(0xFF083C52, 0xFF0C7F96, 0xFF2CC7C4, 0xFF9DF3DC, 0xFFF5FFF7)),
    Shade("candy", "Candy", Color(0xFFFF6FB0), Color(0xFFFF8FC4), Color(0xFFBE1E72), ramp(0xFF4B1266, 0xFFB0288F, 0xFFFF66AE, 0xFFFFB3CF, 0xFFFFF3EC)),
    Shade("acid", "Acid", Color(0xFF7BE04A), Color(0xFFB9F24A), Color(0xFF3B7A12), ramp(0xFF0B4A2A, 0xFF1C9A46, 0xFF7BE04A, 0xFFD6F56A, 0xFFFBFFE4)),
)

val Modes = listOf("dark" to "Dark", "black" to "Black", "light" to "Light", "auto" to "Auto")

fun skin(shade: Shade, mode: String): Skin {
    fun t(c: Long, by: Float = .05f) = lerp(Color(c), shade.tint, by)
    return when (mode) {
        "light" -> Skin(
            true, false, t(0xFFEFF0F3, .02f), t(0xFFE3E5EA, .05f), t(0xFFF9FAFB, .01f), t(0xFFD9DCE2, .05f), t(0xFFCBCED6, .06f),
            Color(0xFF131419), Color(0xFF4B4E59), Color(0xFF636672), Color(0xFFFFFFFF), t(0xFFEDEFF3, .03f),
            t(0xFF0C0C10, .03f), Color(0xFFF7F7FA), Color(0xFFA6A8B4), shade.needleLight, shade.spectrum,
        )
        "black" -> Skin(
            false, true, Color.Black, Color.Black, t(0xFF0C0C0E, .025f), t(0xFF08080A, .02f), t(0xFF26272C),
            Color(0xFFF4F4F7), Color(0xFFABADB8), Color(0xFF858793), t(0xFF222328, .04f), t(0xFF161719, .035f),
            Color.Black, Color(0xFFF7F7FA), Color(0xFFA0A2AE), shade.needle, shade.spectrum,
        )
        else -> Skin(
            false, false, t(0xFF17181C), t(0xFF101114, .04f), t(0xFF1E1F24, .06f), t(0xFF0E0F12, .05f), t(0xFF34363E, .08f),
            Color(0xFFF4F4F7), Color(0xFFB0B2BD), Color(0xFF8C8E9A), t(0xFF383A42, .09f), t(0xFF26272D, .07f),
            t(0xFF060608, .02f), Color(0xFFF7F7FA), Color(0xFFA6A8B4), shade.needle, shade.spectrum,
        )
    }
}

fun shade(id: String) = Shades.firstOrNull { it.id == id } ?: Shades.first()

/** The colours in use. Reading one in a composable or a draw block follows changes. */
object Ink {
    var skin by mutableStateOf(skin(Shades.first(), "dark"))
    val Body get() = skin.top
    val Panel get() = skin.panel
    /** Recessed into the body. */
    val Well get() = skin.well
    val Line get() = skin.line
    val Text get() = skin.text
    val Soft get() = skin.soft
    val Faint get() = skin.faint
    /** Marks what is on, playing or chosen. Never decoration. */
    val Needle get() = skin.needle
    val Glass get() = skin.glass
    val Glow get() = skin.glow
    val GlowSoft get() = skin.glowSoft
}

@OptIn(ExperimentalTextApi::class)
private fun face(file: Int, weight: Int, width: Float) =
    Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)))

private val Shaped = FontFamily(face(R.font.anybody, 500, 122f), face(R.font.anybody, 600, 118f), face(R.font.anybody, 700, 116f))
private val Reading = FontFamily(face(R.font.instrument_sans, 400, 100f), face(R.font.instrument_sans, 500, 100f), face(R.font.instrument_sans, 600, 100f))

private fun type(family: FontFamily, size: Float, line: Float, weight: Int, spacing: Float = 0f, features: String? = null) = TextStyle(
    fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em, fontFeatureSettings = features,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/** Anybody, with its television-screen curves, names things. Instrument Sans is for reading. */
object Type {
    val Page = type(Shaped, 29f, 33f, 700, -.015f)
    val Title = type(Shaped, 24f, 28f, 700, -.01f)
    val Section = type(Shaped, 17.5f, 22f, 600, -.005f)
    val Tile = type(Shaped, 13f, 17f, 600)
    val Button = type(Reading, 15f, 19f, 600)
    val Nav = type(Reading, 11.5f, 14f, 600)
    val Row = type(Reading, 16.5f, 21f, 500, -.005f)
    val Body = type(Reading, 15.5f, 23f, 400)
    val Small = type(Reading, 13.5f, 18f, 400)
    val Tab = type(Reading, 14.5f, 18f, 600)
    val Figure = type(Reading, 13f, 16f, 500, features = "tnum")
    val Lit = type(Reading, 15.5f, 20f, 600, features = "tnum")
    val Lyric = type(Shaped, 25f, 33f, 600)
    fun big(size: Int) = type(Shaped, size.toFloat(), size * 1.1f, 600, -.01f)
}

@Composable
fun StratosTheme(content: @Composable () -> Unit) {
    val s = StratosApp.graph.prefs.settings.watch(StratosApp.graph.prefs.settings.value)
    val view = LocalView.current
    val night = isSystemInDarkTheme()
    val mode = if (s.mode == "auto") (if (night) "dark" else "light") else s.mode
    // The very first frame is already right; later changes wash across.
    val first = remember { skin(shade(s.colour), mode).also { Ink.skin = it } }
    val change = remember { Animatable(1f) }
    var from by remember { mutableStateOf(first) }
    var to by remember { mutableStateOf(first) }
    LaunchedEffect(mode, s.colour) {
        from = Ink.skin; to = skin(shade(s.colour), mode)
        if (ValueAnimator.areAnimatorsEnabled()) { change.snapTo(0f); change.animateTo(1f, tween(420)) { Ink.skin = blend(from, to, value) } }
        Ink.skin = to
    }
    SideEffect {
        (view.context as? ComponentActivity)?.window?.let { WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = mode == "light"; isAppearanceLightNavigationBars = mode == "light" } }
    }
    TiltSensor(s.tilt)
    val corner = RoundedCornerShape(14.dp)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ink.Text, onPrimary = Ink.Body, background = Ink.Body, onBackground = Ink.Text,
            surface = Ink.Panel, onSurface = Ink.Text, surfaceContainerLow = Ink.Panel, surfaceContainer = Ink.Panel,
            surfaceContainerHigh = Ink.Panel, onSurfaceVariant = Ink.Soft, outline = Ink.Line, outlineVariant = Ink.Line, error = Ink.Text,
        ),
        shapes = Shapes(corner, corner, corner, corner, RoundedCornerShape(26.dp)),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ink.Text,
            LocalTextStyle provides Type.Body,
            LocalTextSelectionColors provides TextSelectionColors(Ink.Needle, Ink.Needle.copy(alpha = .35f)),
            content = content,
        )
    }
}
