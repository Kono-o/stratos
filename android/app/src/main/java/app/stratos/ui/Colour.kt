package app.stratos.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix

val Monochrome: ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
/** Keeps white type readable over any artwork. */
val Shade: Brush = Brush.verticalGradient(0f to Color(0x33000000), .4f to Color(0x4D000000), .75f to Color(0xB3000000), 1f to Color(0xE6000000))
val Fade: Brush = Brush.verticalGradient(0f to Color(0x66000000), .3f to Color.Transparent, .62f to Color(0x590A0A0B), 1f to Ink.Black)
