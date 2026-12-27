package app.stratos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import app.stratos.StratosApp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import app.stratos.source.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** A picture reduced to a coarse grid of brightness steps, for drawing as lit dots. */
class Dots(val cols: Int, val rows: Int, val steps: ByteArray) {
    /** Grid positions grouped by step, because each group is one draw call. */
    val groups = Array(STEPS + 1) { s -> steps.indices.filter { steps[it].toInt() == s }.toIntArray() }
    companion object { const val STEPS = 9 }
}

private val made = LruCache<String, Dots>(80)
private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

fun dither(pixels: IntArray, cols: Int, rows: Int): Dots {
    val light = FloatArray(pixels.size) { val p = pixels[it]; ((p shr 16 and 255) * .299f + (p shr 8 and 255) * .587f + (p and 255) * .114f) / 255f }
    // Stretch contrast to the picture's own range, so dark covers still read.
    val sorted = light.sortedArray()
    val low = sorted[(sorted.size * .04f).toInt()]; val high = sorted[(sorted.size * .97f).toInt()]
    return Dots(cols, rows, ByteArray(light.size) { i ->
        val v = ((light[i] - low) / max(high - low, .08f)).coerceIn(0f, 1f).pow(.9f)
        val threshold = (bayer[(i / cols % 4) * 4 + i % cols % 4] + .5f) / 16f
        floor(v * Dots.STEPS + threshold * .9f).toInt().coerceIn(1, Dots.STEPS).toByte()
    })
}

/** Picture servers run by volunteers come and go, so a failure is tried again a few times, further and further apart. */
private suspend fun bitmap(context: Context, address: String, size: Int): Bitmap? {
    for (wait in longArrayOf(0, 2_000, 8_000, 25_000)) {
        delay(wait)
        val request = ImageRequest.Builder(context).data(address).size(size).allowHardware(false).build()
        (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.let { return it.image.toBitmap() }
    }
    return null
}

private val covers = LruCache<String, Bitmap>(24)

/** A small square copy of a cover, for drawing in perspective. */
@Composable
fun rememberCover(art: String?): Bitmap? {
    val address = StratosApp.graph.catalog.art(art) ?: return null
    val context = LocalContext.current.applicationContext
    val cover by produceState(covers[address], address) {
        value = covers[address] ?: withContext(Dispatchers.Default) { attempt { bitmap(context, address, 320) }?.also { covers.put(address, it) } }
    }
    return cover
}

/** Centre-crops into exactly [cols] by [rows] pixels. */
private fun Bitmap.fit(cols: Int, rows: Int): IntArray {
    var from = this
    while (from.width > cols * 3 && from.height > rows * 3) from = Bitmap.createScaledBitmap(from, from.width / 2, from.height / 2, true)
    val out = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
    val scale = max(cols / from.width.toFloat(), rows / from.height.toFloat())
    Canvas(out).drawBitmap(from, Matrix().apply { setScale(scale, scale); postTranslate((cols - from.width * scale) / 2, (rows - from.height * scale) / 2) }, Paint(Paint.FILTER_BITMAP_FLAG))
    return IntArray(cols * rows).also { out.getPixels(it, 0, cols, 0, 0, cols, rows) }
}

@Composable
fun rememberDots(art: String?, cols: Int, rows: Int): Dots? {
    val address = StratosApp.graph.catalog.art(art) ?: return null
    val key = "$cols $rows $address"
    val context = LocalContext.current.applicationContext
    val dots by produceState(made[key], key) {
        value = made[key] ?: withContext(Dispatchers.Default) {
            attempt { bitmap(context, address, max(cols, rows) * 4)?.fit(cols, rows)?.let { dither(it, cols, rows) } }?.also { made.put(key, it) }
        }
    }
    return dots
}

private val tints = LruCache<String, Int>(200)

/** The average colour of a cover, used for the spine of its case. */
@Composable
fun rememberTint(art: String?): Int? {
    val address = StratosApp.graph.catalog.art(art) ?: return null
    val context = LocalContext.current.applicationContext
    val tint by produceState(tints[address], address) {
        value = tints[address] ?: withContext(Dispatchers.Default) {
            attempt {
                bitmap(context, address, 64)?.fit(8, 8)?.let { p ->
                    // Weighted towards the more colourful pixels, so spines don't all come out grey.
                    var r = 0f; var g = 0f; var b = 0f; var total = 0f
                    for (c in p) {
                        val cr = c shr 16 and 255; val cg = c shr 8 and 255; val cb = c and 255
                        val weight = 6f + max(cr, max(cg, cb)) - minOf(cr, cg, cb)
                        r += cr * weight; g += cg * weight; b += cb * weight; total += weight
                    }
                    android.graphics.Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
                }
            }?.also { tints.put(address, it) }
        }
    }
    return tint
}

private val brush = Paint().apply { strokeCap = Paint.Cap.SQUARE; style = Paint.Style.STROKE }
private var points = FloatArray(0)

/** Draws [dots] over the whole area. With [bands], columns lift with the music and bright dots swell. */
fun DrawScope.lit(dots: Dots, bands: FloatArray? = null, time: Float = 0f, fade: Float = 1f) {
    val cell = max(size.width / dots.cols, size.height / dots.rows)
    val left = (size.width - cell * dots.cols) / 2 + cell / 2
    val top = (size.height - cell * dots.rows) / 2 + cell / 2
    val bass = bands?.let { (it[1] + it[2] + it[3]) / 3 } ?: 0f
    if (points.size < dots.steps.size * 2) points = FloatArray(dots.steps.size * 2)
    drawIntoCanvas { canvas ->
        for (step in 1..Dots.STEPS) {
            val group = dots.groups[step]
            if (group.isEmpty()) continue
            val v = step / Dots.STEPS.toFloat()
            var n = 0
            for (i in group) {
                val col = i % dots.cols; val row = i / dots.cols
                var y = top + row * cell
                if (bands != null) {
                    val band = bands[col * bands.size / dots.cols]
                    y -= band * cell * 2.6f * v * (.55f + .45f * sin(row * .33f + time * 3f + col * .12f))
                }
                points[n++] = left + col * cell; points[n++] = y
            }
            brush.color = heat(v * .94f + .06f).copy(alpha = fade * (.55f + .45f * v)).toArgb()
            brush.strokeWidth = cell * (.26f + .6f * v * (1 + bass * .3f)).coerceAtMost(1.05f)
            canvas.nativeCanvas.drawPoints(points, 0, n, brush)
        }
    }
}

@Composable
fun DotPicture(art: String?, cols: Int, rows: Int, modifier: Modifier = Modifier, name: String? = null) {
    val dots = rememberDots(art, cols, rows)
    // Until there's a picture, or if there never is one, their initial stands in.
    if (dots == null && name != null) return Initial(name, modifier, framed = false)
    Canvas(modifier) {
        if (dots != null) lit(dots)
        else {
            val cell = size.width / cols
            brush.color = heat(0f).copy(alpha = .5f).toArgb(); brush.strokeWidth = cell * .26f
            val blank = FloatArray(cols * rows * 2) { if (it % 2 == 0) (it / 2 % cols + .5f) * cell else (it / 2 / cols + .5f) * cell }
            drawIntoCanvas { it.nativeCanvas.drawPoints(blank, brush) }
        }
    }
}
