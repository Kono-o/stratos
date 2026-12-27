package app.stratos.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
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
 * A faceplate. The body is moulded and printed on; the glass is lit from behind.
 * [spectrum] runs from the quietest light to the brightest and colours every picture, meter and visual.
 */
class Skin(
    val id: String, val name: String, val light: Boolean, val glassLight: Boolean,
    val top: Color, val bottom: Color, val well: Color, val line: Color,
    val text: Color, val soft: Color, val faint: Color,
    val keyTop: Color, val keyBottom: Color,
    val glass: Color, val glow: Color, val glowSoft: Color,
    val needle: Color, val spectrum: List<Color>,
)

val Skins = listOf(
    Skin(
        "silver", "Silver", true, false,
        Color(0xFFCDCFCB), Color(0xFFB7BAB6), Color(0xFFACB0AB), Color(0xFF989D98),
        Color(0xFF101211), Color(0xFF383D3A), Color(0xFF4C524E), Color(0xFFEEF0EC), Color(0xFFC6C9C4),
        Color(0xFF070709), Color(0xFFF6F1E8), Color(0xFFA3A099), Color(0xFFD5472C),
        listOf(Color(0xFF2A1EA8), Color(0xFF3C7FD6), Color(0xFFDD432C), Color(0xFFF59A52), Color(0xFFFFEFD6)),
    ),
    Skin(
        "ultraviolet", "Ultraviolet", false, false,
        Color(0xFF2B2538), Color(0xFF17131F), Color(0xFF120F19), Color(0xFF453C58),
        Color(0xFFF0EBFA), Color(0xFFBCB2D2), Color(0xFF9A8FB4), Color(0xFF494059), Color(0xFF2C2539),
        Color(0xFF040206), Color(0xFFF4EAFF), Color(0xFFAC96D2), Color(0xFF4CEB9C),
        listOf(Color(0xFF35107A), Color(0xFF7420D8), Color(0xFFAE55FF), Color(0xFFDDB4FF), Color(0xFFFFFFFF)),
    ),
    Skin(
        "cobalt", "Cobalt", true, true,
        Color(0xFFF4F6FB), Color(0xFFDCE2F0), Color(0xFFCAD3E8), Color(0xFFB3BFDC),
        Color(0xFF14205A), Color(0xFF3B487F), Color(0xFF515E94), Color(0xFFFFFFFF), Color(0xFFDDE4F3),
        Color(0xFFE9EEFC), Color(0xFF2239B4), Color(0xFF4A5CAE), Color(0xFF2B49DB),
        listOf(Color(0xFFC3D0F8), Color(0xFF93A9F0), Color(0xFF6482E6), Color(0xFF3E5DD6), Color(0xFF1B2C96)),
    ),
    Skin(
        "classic", "Classic", false, false,
        Color(0xFF45485F), Color(0xFF2B2D3F), Color(0xFF1E202E), Color(0xFF62667F),
        Color(0xFFF0F1F7), Color(0xFFC3C6D7), Color(0xFFA5A9BF), Color(0xFF7F849E), Color(0xFF4B4E66),
        Color(0xFF000000), Color(0xFF1BF04B), Color(0xFF26B048), Color(0xFFE5B63C),
        listOf(Color(0xFF0A5A12), Color(0xFF1FA822), Color(0xFF6BE01E), Color(0xFFE2C52A), Color(0xFFF0562A)),
    ),
)

/** The colours of whichever faceplate is fitted. Reading one in a composable or a draw block follows changes. */
object Ink {
    var skin by mutableStateOf(Skins.first())
    val Body get() = skin.top
    /** Recessed into the body. */
    val Well get() = skin.well
    val Line get() = skin.line
    val Text get() = skin.text
    val Soft get() = skin.soft
    val Faint get() = skin.faint
    /** Marks the one thing that is happening now. Never decoration. */
    val Needle get() = skin.needle
    val Glass get() = skin.glass
    val Glow get() = skin.glow
    val GlowSoft get() = skin.glowSoft
}

@OptIn(ExperimentalTextApi::class)
private fun face(file: Int, weight: Int, vararg axes: FontVariation.Setting) =
    Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), *axes))

@OptIn(ExperimentalTextApi::class) private val Printed = FontFamily(face(R.font.archivo, 400, FontVariation.width(100f)), face(R.font.archivo, 500, FontVariation.width(100f)), face(R.font.archivo, 600, FontVariation.width(100f)))
@OptIn(ExperimentalTextApi::class) private val PrintedWide = FontFamily(face(R.font.archivo, 600, FontVariation.width(125f)), face(R.font.archivo, 750, FontVariation.width(125f)))
@OptIn(ExperimentalTextApi::class) private val Lit = FontFamily(face(R.font.kode_mono, 500, FontVariation.width(75f)), face(R.font.kode_mono, 600, FontVariation.width(75f)))
@OptIn(ExperimentalTextApi::class) private val Dotted = FontFamily(face(R.font.doto, 900, FontVariation.Setting("ROND", 0f)))

private fun type(family: FontFamily, size: Float, line: Float, weight: Int, spacing: Float = 0f) = TextStyle(
    fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/** Three voices: Archivo is printed on the body, Doto is the big display, Kode Mono is everything else on the glass. */
object Type {
    val Page = type(PrintedWide, 29f, 33f, 750, -.025f)
    val Title = type(PrintedWide, 24f, 28f, 750, -.02f)
    val Section = type(PrintedWide, 17f, 22f, 750, -.01f)
    val Tile = type(PrintedWide, 13f, 16f, 600, -.005f)
    val Button = type(PrintedWide, 13f, 17f, 600)
    val Nav = type(PrintedWide, 9.5f, 12f, 600, .01f)
    val Row = type(Printed, 15.5f, 20f, 500)
    val Body = type(Printed, 15f, 22f, 400)
    val Small = type(Printed, 13f, 18f, 400)
    val Tab = type(Printed, 13.5f, 18f, 600)
    val Figure = type(Lit, 12.5f, 16f, 500)
    val Mono = type(Lit, 15f, 20f, 600)
    val Lyric = type(Dotted, 27f, 33f, 900)
    fun dots(size: Int) = type(Dotted, size.toFloat(), size * 1.08f, 900)
}

@Composable
fun StratosTheme(content: @Composable () -> Unit) {
    val chosen = StratosApp.graph.prefs.settings.watch(StratosApp.graph.prefs.settings.value).skin
    val view = LocalView.current
    val skin = Skins.firstOrNull { it.id == chosen } ?: Skins.first()
    SideEffect {
        Ink.skin = skin
        (view.context as? ComponentActivity)?.window?.let { WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = skin.light; isAppearanceLightNavigationBars = skin.light } }
    }
    val corner = RoundedCornerShape(6.dp)
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Ink.Text, onPrimary = Ink.Body, background = Ink.Body, onBackground = Ink.Text,
            surface = Ink.Body, onSurface = Ink.Text, surfaceContainerLow = Ink.Body, surfaceContainer = Ink.Body,
            surfaceContainerHigh = Ink.Body, onSurfaceVariant = Ink.Soft, outline = Ink.Line, outlineVariant = Ink.Line, error = Ink.Text,
        ),
        shapes = Shapes(corner, corner, corner, corner, corner),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ink.Text,
            LocalTextStyle provides Type.Body,
            LocalTextSelectionColors provides TextSelectionColors(Ink.Needle, Ink.Needle.copy(alpha = .35f)),
            content = content,
        )
    }
}
