package app.stratos.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import app.stratos.R

/** Everything is monochrome except [Signal], which only ever means "this is playing". */
object Ink {
    val Black = Color(0xFF0A0A0B)
    val Raised = Color(0xFF161617)
    val Line = Color(0xFF29292B)
    val White = Color(0xFFF4F4F5)
    val Soft = Color(0xFFA6A6AB)
    val Faint = Color(0xFF77777D)
    val Signal = Color(0xFFFF2B1C)
}

@OptIn(ExperimentalTextApi::class)
private fun face(file: Int, weight: Int, width: Float) =
    Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)))

private val Serif = FontFamily(face(R.font.noto_serif_display, 600, 62.5f))
private val Sans = FontFamily(face(R.font.archivo, 400, 100f), face(R.font.archivo, 500, 100f), face(R.font.archivo, 600, 100f))
private val Wide = FontFamily(face(R.font.archivo, 500, 118f))

private fun serif(size: Int, line: Int) = TextStyle(
    fontFamily = Serif, fontWeight = FontWeight(600), fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.012).em,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
private fun sans(size: Float, line: Int, weight: Int = 400) = TextStyle(
    fontFamily = Sans, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

object Type {
    val Page = serif(46, 48)
    val Title = serif(36, 38)
    val Lead = serif(30, 32)
    val Section = serif(25, 30)
    val Tile = serif(21, 23)
    val Lyric = serif(34, 39)
    val Row = sans(15.5f, 20, 500)
    val Body = sans(15f, 22)
    val Small = sans(13f, 18)
    val Button = sans(14.5f, 20, 600)
    val Tab = sans(15f, 20, 600)
    /** Times and counts: the wide cut with fixed-width figures, so numbers don't jitter. */
    val Figure = TextStyle(fontFamily = Wide, fontWeight = FontWeight(500), fontSize = 11.5.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum")
    val Nav = sans(11f, 14, 500)
}

@Composable
fun StratosTheme(content: @Composable () -> Unit) {
    val square = RoundedCornerShape(0)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ink.White, onPrimary = Ink.Black, background = Ink.Black, onBackground = Ink.White,
            surface = Ink.Black, onSurface = Ink.White, surfaceContainerLow = Ink.Raised, surfaceContainer = Ink.Raised,
            surfaceContainerHigh = Ink.Raised, onSurfaceVariant = Ink.Soft, outline = Ink.Line, outlineVariant = Ink.Line, error = Ink.White,
        ),
        shapes = Shapes(square, square, square, square, square),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ink.White,
            LocalTextStyle provides Type.Body,
            LocalTextSelectionColors provides TextSelectionColors(Ink.White, Ink.White.copy(alpha = .3f)),
            content = content,
        )
    }
}
