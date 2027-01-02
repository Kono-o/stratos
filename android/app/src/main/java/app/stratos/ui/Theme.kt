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
import androidx.compose.ui.graphics.luminance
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
 * Everything the app is made of right now: a [Shade] of light on one of the [Modes].
 * [spectrum] runs from the quietest light to the brightest and colours every picture, meter and visual.
 */
class Skin(
    val light: Boolean,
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
        b.light, m { it.top }, m { it.bottom }, m { it.panel }, m { it.well }, m { it.line }, m { it.text }, m { it.soft }, m { it.faint },
        m { it.keyTop }, m { it.keyBottom }, m { it.glass }, m { it.glow }, m { it.glowSoft }, m { it.needle }, a.spectrum.zip(b.spectrum) { x, y -> lerp(x, y, t) },
    )
}

/** A colour the app comes in. [needle] marks what's happening now, and has a deeper version for light mode. */
class Shade(val id: String, val name: String, val tint: Color, val needle: Color, val needleLight: Color, val spectrum: List<Color>)

private fun ramp(vararg c: Long) = c.map { Color(it) }
val Shades = listOf(
    Shade("crimson", "Crimson", Color(0xFF9FB4B5), Color(0xFFFF5360), Color(0xFFD51F3D), ramp(0xFF10403F, 0xFF84192B, 0xFFE62B3E, 0xFFF3B2AC, 0xFFF3F9F9)),
    Shade("silver", "Silver", Color(0xFFA9B4B8), Color(0xFFEDF4F4), Color(0xFF14181A), ramp(0xFF20282A, 0xFF4F5C5F, 0xFF93A3A5, 0xFFCFDADB, 0xFFFFFFFF)),
    Shade("cobalt", "Cobalt", Color(0xFF8FA5D6), Color(0xFF5B82FF), Color(0xFF2443D6), ramp(0xFF14206E, 0xFF2646CF, 0xFF5B82FF, 0xFFB4C6FF, 0xFFF6F8FF)),
    Shade("violet", "Violet", Color(0xFFA894D6), Color(0xFFB891FF), Color(0xFF663CEA), ramp(0xFF2C0F66, 0xFF6A1FC9, 0xFFA15CFF, 0xFFDDB9FF, 0xFFFFFFFF)),
    Shade("candy", "Candy", Color(0xFFD69AB8), Color(0xFFFF5BA5), Color(0xFFBE1E72), ramp(0xFF3E1258, 0xFFA8257F, 0xFFFF5BA5, 0xFFFFB6D2, 0xFFFFF5F0)),
    Shade("acid", "Acid", Color(0xFFA9C89A), Color(0xFFB4F03C), Color(0xFF39720F), ramp(0xFF0B402A, 0xFF1F8A3E, 0xFF7FDB38, 0xFFD2F56A, 0xFFFBFFE8)),
)

val Modes = listOf("dark" to "Dark", "light" to "Light", "auto" to "Auto")

fun skin(shade: Shade, mode: String): Skin {
    fun t(c: Long, by: Float = .05f) = lerp(Color(c), shade.tint, by)
    // Dark is true black: on an OLED screen most of the app is switched off.
    return if (mode == "light") Skin(
        true, t(0xFFF5F7FC, .09f), t(0xFFE1E7F2, .17f), t(0xFFF1F5FC, .09f), t(0xFFDCE2EF, .14f), t(0xFFB8BFD1, .12f),
        Color(0xFF191B29), Color(0xFF515568), Color(0xFF5D6376), Color(0xFFF7FAFA), t(0xFFE2E8F4, .12f),
        Color(0xFF060707), Color(0xFFF1F6F6), Color(0xFFA3B0B1), shade.needleLight, shade.spectrum,
    ) else Skin(
        false, Color.Black, Color.Black, t(0xFF1B1C22, .035f), t(0xFF050606, .01f), t(0xFF222627, .05f),
        Color(0xFFF1F6F6), Color(0xFFA3B0B1), Color(0xFF7C898A), t(0xFF373941, .05f), t(0xFF1C1D23, .03f),
        Color.Black, Color(0xFFF1F6F6), Color(0xFFA3B0B1), shade.needle, shade.spectrum,
    )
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
    /** Readable on top of a block of [Needle]. */
    val OnNeedle get() = if (skin.needle.luminance() > .3f) Color(0xFF060707) else Color.White
    val Glass get() = skin.glass
    val Glow get() = skin.glow
    val GlowSoft get() = skin.glowSoft
}

@OptIn(ExperimentalTextApi::class)
private fun face(file: Int, weight: Int, width: Float) =
    Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)))

private val Machine = FontFamily(listOf(400, 500, 600, 700).map { face(R.font.kode_mono, it, 75f) })
private val Reading = FontFamily(listOf(400, 500, 600).map { face(R.font.instrument_sans, it, 92f) })

private fun type(family: FontFamily, size: Float, line: Float, weight: Int, spacing: Float = 0f, features: String? = null) = TextStyle(
    fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em, fontFeatureSettings = features,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/** Kode Mono, narrow and tightly set, is the voice of the machine. Instrument Sans is for sentences. */
object Type {
    val Page = type(Reading, 38f, 44f, 600, -0.045f)
    val Title = type(Reading, 27f, 32f, 600, -0.035f)
    val Section = type(Reading, 23f, 28f, 600, -0.035f)
    val Tile = type(Reading, 16f, 20f, 600, -0.02f)
    val Button = type(Reading, 17f, 21f, 600, -0.015f)
    val Nav = type(Reading, 13f, 16f, 600, 0f)
    val Row = type(Reading, 17f, 22f, 600, -0.015f)
    val Body = type(Reading, 15.5f, 23f, 400)
    val Small = type(Reading, 13.5f, 18f, 400)
    val Tab = type(Reading, 15f, 19f, 600, -0.01f)
    val Figure = type(Machine, 15f, 18f, 500, -.03f)
    val Lit = type(Machine, 17.5f, 21f, 500, -.05f)
    val Lyric = type(Reading, 29f, 35f, 600, -0.03f)
    fun big(size: Int) = type(Machine, size.toFloat(), size * 1.04f, 500, -.065f)
}


object Corner {
    val Tiny = 4.dp
    val Art = 10.dp
    val Key = 18.dp
    val Glass = 26.dp
    val Panel = 24.dp
    val Sheet = 32.dp
}

@Composable
fun StratosTheme(content: @Composable () -> Unit) {
    val s = StratosApp.graph.prefs.settings.watch(StratosApp.graph.prefs.settings.value)
    val view = LocalView.current
    val night = isSystemInDarkTheme()
    val mode = if (s.mode == "light" || s.mode == "auto" && !night) "light" else "dark"
    // The very first frame is already right; later changes wash across.
    val first = remember { skin(shade(s.colour), mode).also { Ink.skin = it } }
    val change = remember { Animatable(1f) }
    var from by remember { mutableStateOf(first) }
    var to by remember { mutableStateOf(first) }
    val applied = remember { arrayOf(mode, s.colour) }
    LaunchedEffect(mode, s.colour) {
        if (applied[0] == mode && applied[1] == s.colour) return@LaunchedEffect
        applied[0] = mode; applied[1] = s.colour
        from = Ink.skin; to = skin(shade(s.colour), mode)
        if (ValueAnimator.areAnimatorsEnabled()) { change.snapTo(0f); change.animateTo(1f, tween(420)) { Ink.skin = blend(from, to, value) } }
        Ink.skin = to
    }
    SideEffect {
        (view.context as? ComponentActivity)?.window?.let { WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = mode == "light"; isAppearanceLightNavigationBars = mode == "light" } }
    }
    TiltSensor(s.tilt)
    val corner = RoundedCornerShape(Corner.Key)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ink.Text, onPrimary = Ink.Body, background = Ink.Body, onBackground = Ink.Text,
            surface = Ink.Panel, onSurface = Ink.Text, surfaceContainerLow = Ink.Panel, surfaceContainer = Ink.Panel,
            surfaceContainerHigh = Ink.Panel, onSurfaceVariant = Ink.Soft, outline = Ink.Line, outlineVariant = Ink.Line, error = Ink.Text,
        ),
        shapes = Shapes(corner, corner, corner, corner, RoundedCornerShape(Corner.Sheet)),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ink.Text,
            LocalTextStyle provides Type.Body,
            LocalTextSelectionColors provides TextSelectionColors(Ink.Needle, Ink.Needle.copy(alpha = .35f)),
            content = content,
        )
    }
}
