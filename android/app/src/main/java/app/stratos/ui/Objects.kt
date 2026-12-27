package app.stratos.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.stratos.data.Artist
import app.stratos.data.Track
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An album: a CD jewel case with its hinge on the left. Give it a width; the case keeps its shape. */
@Composable
fun JewelCase(art: String?, modifier: Modifier = Modifier) = Row(
    modifier.aspectRatio(1.09f).drawBehind { shadow(Rect(Offset.Zero, size), 3.dp.toPx(), 7.dp.toPx(), 3.dp.toPx(), .42f) }
        .clip(RoundedCornerShape(3.dp)).background(Color(0xFF0C0D0E)).drawWithContent {
            drawContent()
            val hinge = size.width - size.height
            // The hinge is ridged black plastic seen through clear plastic.
            drawRect(Brush.horizontalGradient(0f to Color(0xFF3B3E41), .2f to Color(0xFF111213), .8f to Color(0xFF1D1F21), 1f to Color(0xFF050505), endX = hinge), size = Size(hinge, size.height))
            var y = size.height * .05f
            while (y < size.height * .95f) { drawLine(Color.White.copy(alpha = .1f), Offset(hinge * .3f, y), Offset(hinge * .72f, y), 1f); y += 3.dp.toPx() }
            // Raked light across the lid, brightest at the corner.
            drawPath(Path().apply { moveTo(hinge, 0f); lineTo(size.width * .74f, 0f); lineTo(hinge + size.width * .2f, size.height); lineTo(hinge, size.height); close() }, Brush.linearGradient(listOf(Color.White.copy(alpha = .3f), Color.White.copy(alpha = .03f)), Offset(hinge, 0f), Offset(size.width * .62f, size.height)))
            drawRoundRect(Color.White.copy(alpha = .4f), Offset(.5f, .5f), Size(size.width - 1, size.height - 1), CornerRadius(3.dp.toPx()), Stroke(1.dp.toPx() * .8f))
            drawLine(Color.White.copy(alpha = .3f), Offset(hinge, 0f), Offset(hinge, size.height), 1f)
        },
) {
    Box(Modifier.fillMaxHeight().weight(.09f))
    Art(art, Modifier.fillMaxHeight().weight(1f))
}

/** A picture disc. The label turns; the light on it stays put. */
@Composable
fun Disc(art: String?, modifier: Modifier = Modifier, angle: () -> Float = { 0f }) = Box(
    modifier.aspectRatio(1f).drawBehind { drawCircle(Color.Black.copy(alpha = .3f), size.width / 2 + 2.dp.toPx(), center + Offset(0f, 2.dp.toPx())) }.clip(CircleShape).background(Color(0xFFBFC3C7)).drawWithContent {
        drawContent()
        val r = size.width / 2
        val shine = listOf(0x00FFFFFF, 0x66FFFFFF, 0x2650E0FF, 0x33FF6AD5, 0x00FFFFFF, 0x00FFFFFF, 0x4DFFFFFF, 0x26FFE066, 0x264DFFB0, 0x00FFFFFF, 0x00FFFFFF).map { Color(it) }
        drawCircle(Brush.sweepGradient(shine, center), r)
        listOf(.98f, .97f, .43f).forEach { drawCircle(Color.White.copy(alpha = .28f), r * it, center, style = Stroke(1.dp.toPx() * .7f)) }
        // Clear hub, then the hole through to whatever is behind.
        drawCircle(Color(0xFFD9DDE0).copy(alpha = .82f), r * .3f)
        drawCircle(Color.White.copy(alpha = .7f), r * .3f, style = Stroke(1.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = .2f), r * .22f, style = Stroke(1.dp.toPx()))
        drawCircle(Color(0xFF0A0A0B), r * .125f)
    },
) { Art(art, Modifier.fillMaxSize().graphicsLayer { rotationZ = angle() }) }

private val shells = listOf(0xFF1FA8BC, 0xFFEC7626, 0xFF6FA92A, 0xFF8655CB, 0xFFD93F68, 0xFF4F575F).map { Color(it) }

/** A playlist: a MiniDisc in coloured clear plastic, named on its own label. */
@Composable
fun MiniDisc(id: String, name: String, detail: String?, covers: List<String>, modifier: Modifier = Modifier, big: Boolean = false) {
    val shell = shells[(id.hashCode() % shells.size + shells.size) % shells.size]
    Column(
        modifier.aspectRatio(1.02f).drawBehind {
            val r = (if (big) 9.dp else 6.dp).toPx()
            shadow(Rect(Offset.Zero, size), r, 7.dp.toPx(), 3.dp.toPx(), .36f)
            drawRoundRect(Brush.linearGradient(listOf(lerp(shell, Color.White, .3f), shell, lerp(shell, Color.Black, .3f))), cornerRadius = CornerRadius(r))
            // The disc inside, showing through.
            val c = Offset(size.width * .5f, size.height * .44f)
            drawCircle(Color.Black.copy(alpha = .2f), size.width * .405f, c)
            drawCircle(Color.White.copy(alpha = .2f), size.width * .405f, c, style = Stroke(1.dp.toPx()))
            drawRoundRect(Color.White.copy(alpha = .55f), Offset(.7f, .7f), Size(size.width - 1.4f, size.height - 1.4f), CornerRadius(r), Stroke(1.dp.toPx()))
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .35f), Color.Transparent), endY = size.height * .16f), Offset(3f, 3f), Size(size.width - 6f, size.height * .16f), CornerRadius(r))
        }.padding(if (big) 14.dp else 9.dp),
    ) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color(0xFF17181A))) { Covers(covers, Modifier.fillMaxSize()) }
            // Sliding metal shutter
            Canvas(Modifier.padding(start = if (big) 10.dp else 6.dp).fillMaxHeight().fillMaxWidth(.24f)) {
                val r = 2.dp.toPx()
                drawRoundRect(Color.Black.copy(alpha = .35f), Offset(-1f, 1f), size, CornerRadius(r))
                drawRoundRect(Brush.horizontalGradient(0f to Color(0xFF9EA3A6), .25f to Color(0xFFF7F9FA), .55f to Color(0xFFB9BEC1), .8f to Color(0xFFE6E9EA), 1f to Color(0xFF8D9396)), cornerRadius = CornerRadius(r))
                drawRoundRect(Color(0xFF26292B), Offset(size.width * .3f, size.height * .2f), Size(size.width * .4f, size.height * .44f), CornerRadius(1.dp.toPx()))
                for (i in 0..2) drawLine(Color.Black.copy(alpha = .3f), Offset(size.width * .25f, size.height * (.8f + i * .05f)), Offset(size.width * .75f, size.height * (.8f + i * .05f)), 1.dp.toPx())
            }
        }
        Column(Modifier.padding(top = if (big) 10.dp else 6.dp).fillMaxWidth().clip(RoundedCornerShape(2.dp)).background(Color(0xFFF4F4F0)).padding(horizontal = if (big) 10.dp else 7.dp, vertical = if (big) 7.dp else 4.dp)) {
            Text(name, color = Color(0xFF141516), style = if (big) Type.Section else Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = Color(0xFF55595C), style = if (big) Type.Small else Type.Small.copy(fontSize = Type.Small.fontSize * .86f, lineHeight = Type.Small.lineHeight * .84f), maxLines = 1)
        }
    }
}

/** An album seen edge-on in a rack. Pressing pulls it out a little. */
@Composable
fun Spine(title: String, artist: String, art: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val out by animateDpAsState(if (held) 16.dp else 0.dp, spring(.55f, 700f), label = "pull")
    Click(held)
    val base = rememberTint(art)?.let { Color(it) } ?: Color(0xFF33373A)
    val ink = if (base.luminance() > .32f) Color(0xFF101112) else Color.White
    Row(
        modifier.offset { IntOffset(out.roundToPx(), 0) }.fillMaxWidth().height(46.dp).clickable(touch, null, onClick = onClick).drawBehind {
            drawRect(Brush.verticalGradient(0f to lerp(base, Color.White, .34f), .09f to lerp(base, Color.White, .1f), .5f to base, .93f to lerp(base, Color.Black, .22f), 1f to Color.Black))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(art, Modifier.size(46.dp))
        Text(title, Modifier.weight(1f).padding(start = 12.dp), ink, style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(artist, Modifier.widthIn(max = 124.dp).padding(start = 12.dp, end = 14.dp), ink.copy(alpha = .82f), style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
    }
}

/** A stack of spines standing in a slot in the body. */
@Composable
fun <T> Rack(items: List<T>, modifier: Modifier = Modifier, spine: @Composable (T) -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter).well(6.dp).padding(horizontal = 6.dp, vertical = 7.dp)) { items.forEach { spine(it) } }

/** Flick through what you've been playing. The case facing you is the one that plays. */
@Composable
fun Flow(tracks: List<Track>, playing: String?, onPlay: (Int) -> Unit) {
    val pager = rememberPagerState { tracks.size }
    val scope = rememberCoroutineScope()
    val case = 206.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = (maxWidth - case) / 2
        val travel = with(LocalDensity.current) { case.toPx() }
        HorizontalPager(
            pager, Modifier.fillMaxWidth().height(236.dp), PaddingValues(horizontal = side), PageSize.Fixed(case), beyondViewportPageCount = 3,
            flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(6)), key = { tracks[it].id },
        ) { page ->
            fun away() = (pager.currentPage - page) + pager.currentPageOffsetFraction
            val track = tracks[page]
            Column(
                Modifier.zIndex(-abs(pager.currentPage - page).toFloat()).graphicsLayer {
                    val d = away()
                    val near = d.coerceIn(-1f, 1f)
                    cameraDistance = 9f * density
                    rotationY = near * 62f
                    // Side cases overlap like records in a crate.
                    translationX = d * travel * .64f - near * travel * .06f
                    val s = 1f - near.absoluteValue * .2f
                    scaleX = s; scaleY = s
                    alpha = (4.2f - d.absoluteValue * 1.1f).coerceIn(0f, 1f)
                },
            ) {
                JewelCase(track.art, Modifier.width(case).padding(horizontal = 2.dp).clickable(onClickLabel = "Play ${track.title}") {
                    if (page == pager.currentPage) onPlay(page) else scope.launch { pager.animateScrollToPage(page) }
                }.semantics { contentDescription = "${track.title} by ${track.artist}" })
                Box(
                    Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp).fillMaxWidth().height(40.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }.drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .3f), Color.Transparent)), blendMode = BlendMode.DstIn)
                    },
                ) { Art(track.art, Modifier.padding(start = 17.dp).fillMaxWidth().aspectRatio(1f).graphicsLayer { scaleY = -1f }) }
            }
        }
    }
    val front = tracks.getOrNull(pager.currentPage) ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(front.title, color = if (front.id == playing) Ink.Needle else Ink.Text, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(front.artist, Modifier.padding(top = 1.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Favourite artists in one stretchy web. Drag a name and the rest hangs on; tap it to open the artist. */
@Composable
fun Web(artists: List<Artist>, modifier: Modifier = Modifier, onOpen: (Artist) -> Unit) {
    val shown = artists.take(7)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var room by remember { mutableStateOf(IntSize.Zero) }
    val spots = listOf(Offset(.5f, .13f), Offset(.24f, .36f), Offset(.72f, .4f), Offset(.38f, .62f), Offset(.8f, .67f), Offset(.2f, .86f), Offset(.62f, .88f))
    val pulls = remember(shown.map { it.id }) { shown.map { Animatable(Offset.Zero, Offset.VectorConverter) } }
    val sizes = remember(shown.map { it.id }) { shown.map { mutableStateOf(IntSize.Zero) } }
    // Someone with one or two favourites gets a tighter shape in the middle.
    fun home(i: Int): Offset {
        val s = when (shown.size) { 1 -> Offset(.5f, .5f); 2 -> listOf(Offset(.34f, .34f), Offset(.66f, .66f))[i]; 3 -> listOf(Offset(.5f, .22f), Offset(.27f, .62f), Offset(.73f, .74f))[i]; else -> spots[i] }
        val half = sizes[i].value.width / 2f + with(density) { 12.dp.toPx() }
        return Offset((s.x * room.width).coerceIn(half, max(half, room.width - half)), s.y * room.height)
    }
    Glass(modifier) {
        Box(Modifier.fillMaxSize().onSizeChanged { room = it }) {
            Canvas(Modifier.fillMaxSize()) {
                if (shown.isEmpty() || sizes.any { it.value == IntSize.Zero }) return@Canvas
                val at = shown.indices.map { home(it) + pulls[it].value }
                val halves = sizes.map { Offset(it.value.width / 2f, it.value.height / 2f) }
                val links = shown.indices.drop(1).flatMap { i -> if (i >= 3) listOf(i to i - 1, i to i - 2) else listOf(i to 0) }
                val edge = contour(size, 5.dp.toPx(), at, halves, links, 1.dp.toPx(), listOf(0f, -6.5.dp.toPx()))
                drawPath(edge[0], Ink.Glow.copy(alpha = .16f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge[0], Ink.Glow, style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge[1], Ink.Glow.copy(alpha = .42f), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
            }
            shown.forEachIndexed { i, artist ->
                Text(
                    artist.name,
                    Modifier.offset { val p = home(i) + pulls[i].value; IntOffset((p.x - sizes[i].value.width / 2f).roundToInt(), (p.y - sizes[i].value.height / 2f).roundToInt()) }
                        .onSizeChanged { sizes[i].value = it }.widthIn(max = 190.dp)
                        .pointerInput(artist.id) {
                            detectDragGestures(onDragEnd = { scope.launch { pulls[i].animateTo(Offset.Zero, spring(.32f, 130f)) } }, onDragCancel = { scope.launch { pulls[i].animateTo(Offset.Zero) } }) { change, by ->
                                change.consume()
                                scope.launch { pulls[i].snapTo(pulls[i].value + by) }
                                // Neighbours get tugged along.
                                pulls.forEachIndexed { j, p -> if (j != i) scope.launch { p.animateTo(pulls[i].value * .16f, spring(.5f, 200f)) } }
                            }
                        }
                        .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open artist") { onOpen(artist) }.padding(horizontal = 20.dp, vertical = 14.dp),
                    Ink.Glow, style = Type.Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val Offset.Companion.VectorConverter get() = androidx.compose.animation.core.TwoWayConverter<Offset, androidx.compose.animation.core.AnimationVector2D>({ androidx.compose.animation.core.AnimationVector2D(it.x, it.y) }, { Offset(it.v1, it.v2) })

/**
 * Melts rounded boxes and the links between them into one shape, and traces its outline at each distance in [levels].
 * Marching squares over a signed-distance field.
 */
private fun contour(area: Size, step: Float, at: List<Offset>, half: List<Offset>, links: List<Pair<Int, Int>>, thin: Float, levels: List<Float>): List<Path> {
    val cols = (area.width / step).toInt() + 2; val rows = (area.height / step).toInt() + 2
    val field = FloatArray(cols * rows)
    val melt = step * 5.2f
    fun mix(a: Float, b: Float): Float { val h = max(melt - abs(a - b), 0f) / melt; return min(a, b) - h * h * melt * .25f }
    for (r in 0 until rows) for (c in 0 until cols) {
        val x = c * step; val y = r * step
        var d = 1e6f
        for (i in at.indices) {
            val round = half[i].y * .96f
            val qx = abs(x - at[i].x) - half[i].x + round; val qy = abs(y - at[i].y) - half[i].y + round
            d = mix(d, hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - round)
        }
        for ((a, b) in links) {
            val px = x - at[a].x; val py = y - at[a].y; val bx = at[b].x - at[a].x; val by = at[b].y - at[a].y
            val t = ((px * bx + py * by) / (bx * bx + by * by).coerceAtLeast(1f)).coerceIn(0f, 1f)
            d = mix(d, hypot(px - bx * t, py - by * t) - thin * 7f)
        }
        field[r * cols + c] = d
    }
    return levels.map { level ->
        Path().apply {
            for (r in 0 until rows - 1) for (c in 0 until cols - 1) {
                val i = r * cols + c
                val a = field[i] - level; val b = field[i + 1] - level; val e = field[i + cols + 1] - level; val f = field[i + cols] - level
                val x = c * step; val y = r * step
                var sx = 0f; var sy = 0f; var open = false
                fun hit(px: Float, py: Float) { if (open) { moveTo(sx, sy); lineTo(px, py); open = false } else { sx = px; sy = py; open = true } }
                if ((a < 0) != (b < 0)) hit(x + step * a / (a - b), y)
                if ((b < 0) != (e < 0)) hit(x + step, y + step * b / (b - e))
                if ((f < 0) != (e < 0)) hit(x + step * f / (f - e), y + step)
                if ((a < 0) != (f < 0)) hit(x, y + step * a / (a - f))
            }
        }
    }
}
