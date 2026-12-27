package app.stratos.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.input.pointer.positionChange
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
import androidx.compose.ui.graphics.drawscope.rotate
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

/** An album: a CD in a slim clear case, hinged on the left. Give it a width; the case keeps its shape. */
@Composable
fun JewelCase(art: String?, modifier: Modifier = Modifier) = Row(
    modifier.aspectRatio(1.055f).drawBehind { shadow(Rect(Offset.Zero, size), 10.dp.toPx(), 10.dp.toPx(), 5.dp.toPx(), if (Ink.skin.light) .2f else .34f) }
        .clip(RoundedCornerShape(10.dp)).background(Color(0xFF101115)).drawWithContent {
            drawContent()
            val hinge = size.width - size.height
            drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = .2f), Color.White.copy(alpha = .05f), Color.Black.copy(alpha = .4f)), endX = hinge), size = Size(hinge, size.height))
            // Room light on the lid. It wanders as you tilt the phone, and has no edge.
            drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .2f), Color.Transparent), Offset(size.width * (.24f - Tilt.x * .9f), size.height * (-.05f + Tilt.y * .5f)), size.width * .85f))
            rim(10.dp.toPx(), if (Ink.skin.light) .3f else 1.5f)
        },
) {
    Box(Modifier.fillMaxHeight().weight(.055f))
    Art(art, Modifier.fillMaxHeight().weight(1f))
}

private val pearl = listOf(0x00FFFFFF, 0x38FFFFFF, 0x2468E0FF, 0x2AFF8AD8, 0x0AFFFFFF, 0x00FFFFFF, 0x30FFFFFF, 0x20FFE28A, 0x207DFFC8, 0x0AFFFFFF, 0x00FFFFFF).map { Color(it) }

/** A picture disc. The label turns; the colours on it follow the light in the room. */
@Composable
fun Disc(art: String?, modifier: Modifier = Modifier, angle: () -> Float = { 0f }) = Box(
    modifier.aspectRatio(1f).clip(CircleShape).background(Color(0xFF1B1C21)).drawWithContent {
        drawContent()
        val r = size.width / 2
        rotate(20f + Tilt.x * 110f + Tilt.y * 50f) { drawCircle(Brush.sweepGradient(pearl, center), r) }
        drawCircle(Color.White.copy(alpha = .22f), r - .6.dp.toPx(), center, style = Stroke(1.2.dp.toPx()))
        // Clear hub, then the hole through to whatever is behind.
        drawCircle(Color(0xFFE9EBF2).copy(alpha = .3f), r * .3f)
        drawCircle(Color.White.copy(alpha = .4f), r * .3f, style = Stroke(1.dp.toPx()))
        drawCircle(Color(0xFF08080A), r * .13f)
    },
) { Art(art, Modifier.fillMaxSize().graphicsLayer { rotationZ = angle() }) }

private val shells = listOf(0xFF27B4C4, 0xFFFF8A4C, 0xFF7CB342, 0xFF8E6CF0, 0xFFF0609A, 0xFF5B7BE8).map { Color(it) }
fun shell(id: String) = shells[(id.hashCode() % shells.size + shells.size) % shells.size]

/** A playlist: a MiniDisc in tinted clear plastic, named on its own label. */
@Composable
fun MiniDisc(id: String, name: String, detail: String?, covers: List<String>, modifier: Modifier = Modifier, big: Boolean = false) {
    val tint = shell(id)
    val round = if (big) 24.dp else 16.dp
    Column(
        modifier.aspectRatio(1.02f).drawBehind {
            val r = round.toPx()
            shadow(Rect(Offset.Zero, size), r, 10.dp.toPx(), 5.dp.toPx(), if (Ink.skin.light) .2f else .3f)
            // Colour pools at the bottom of clear plastic, where it's thickest.
            drawRoundRect(Brush.verticalGradient(listOf(lerp(tint, Color.White, .18f), lerp(tint, Color.Black, .1f), lerp(tint, Color.Black, .26f))), cornerRadius = CornerRadius(r))
            drawRoundRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .42f), Color.Transparent), Offset(size.width * (.3f - Tilt.x * .6f), 0f), size.width * .8f), cornerRadius = CornerRadius(r))
            drawRoundRect(Brush.radialGradient(listOf(lerp(tint, Color.White, .35f).copy(alpha = .6f), Color.Transparent), Offset(size.width * .5f, size.height * 1.05f), size.width * .6f), cornerRadius = CornerRadius(r))
            rim(r, if (Ink.skin.light) .6f else 3f)
        }.padding(if (big) 14.dp else 9.dp),
    ) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(if (big) 12.dp else 8.dp)).background(Color(0xFF17181A))) { Covers(covers, Modifier.fillMaxSize()) }
            // Satin shutter
            Canvas(Modifier.padding(start = if (big) 10.dp else 6.dp).fillMaxHeight().fillMaxWidth(.2f)) {
                val r = CornerRadius((if (big) 10.dp else 7.dp).toPx())
                drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFDDE0E8), Color(0xFFF8F9FC), Color(0xFFCDD1DB))), cornerRadius = r)
                drawRoundRect(Color(0xFF22242B), Offset(size.width * .3f, size.height * .16f), Size(size.width * .4f, size.height * .42f), CornerRadius(size.width * .14f))
            }
        }
        Column(Modifier.padding(top = if (big) 11.dp else 7.dp).fillMaxWidth().clip(RoundedCornerShape(if (big) 12.dp else 8.dp)).background(Color(0xF2FFFFFF)).padding(horizontal = if (big) 13.dp else 9.dp, vertical = if (big) 9.dp else 5.dp)) {
            Text(name, color = Color(0xFF131419), style = if (big) Type.Section else Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = Color(0xFF565966), style = if (big) Type.Small else Type.Small.copy(fontSize = Type.Small.fontSize * .88f, lineHeight = Type.Small.lineHeight * .86f), maxLines = 1)
        }
    }
}

/** An album seen edge-on in a rack. Pressing pulls it out a little. */
@Composable
fun Spine(title: String, artist: String, art: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val out by animateDpAsState(if (held) 18.dp else 0.dp, spring(.45f, 600f), label = "pull")
    Click(held)
    val base = rememberTint(art)?.let { Color(it) } ?: Color(0xFF33363E)
    val ink = if (base.luminance() > .32f) Color(0xFF101115) else Color.White
    Row(
        modifier.offset { IntOffset(out.roundToPx(), 0) }.padding(bottom = 4.dp).fillMaxWidth().height(50.dp).clip(RoundedCornerShape(11.dp)).clickable(touch, null, onClick = onClick).drawBehind {
            drawRect(Brush.verticalGradient(listOf(lerp(base, Color.White, .12f), base, lerp(base, Color.Black, .12f))))
            drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .16f), Color.Transparent), Offset(size.width * (.6f - Tilt.x), -size.height * .3f), size.width * .5f))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(art, Modifier.size(50.dp))
        Text(title, Modifier.weight(1f).padding(start = 13.dp), ink, style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(artist, Modifier.widthIn(max = 124.dp).padding(start = 12.dp, end = 15.dp), ink.copy(alpha = .85f), style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
    }
}

/** A stack of spines standing in a slot in the body. */
@Composable
fun <T> Rack(items: List<T>, modifier: Modifier = Modifier, spine: @Composable (T) -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter).well(18.dp).padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 3.dp)) { items.forEach { spine(it) } }

/** Flick through what you've been playing. The case facing you is the one that plays. */
@Composable
fun Flow(tracks: List<Track>, playing: String?, onPlay: (Int) -> Unit) {
    val pager = rememberPagerState { tracks.size }
    val scope = rememberCoroutineScope()
    val case = 224.dp
    // The front cover throws its colour on the wall behind.
    val wall by animateColorAsState(rememberWall(tracks.getOrNull(pager.currentPage)?.art), tween(500), label = "wall")
    BoxWithConstraints(Modifier.fillMaxWidth().drawBehind { drawCircle(Brush.radialGradient(listOf(wall.copy(alpha = if (Ink.skin.light) .4f else .5f), Color.Transparent), Offset(size.width / 2, size.height * .44f), size.width * .62f), size.width * .62f, Offset(size.width / 2, size.height * .44f)) }) {
        val side = (maxWidth - case) / 2
        val travel = with(LocalDensity.current) { case.toPx() }
        HorizontalPager(
            pager, Modifier.fillMaxWidth().height(262.dp), PaddingValues(horizontal = side), PageSize.Fixed(case), beyondViewportPageCount = 3,
            flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(6)), key = { tracks[it].id },
        ) { page ->
            fun away() = (pager.currentPage - page) + pager.currentPageOffsetFraction
            val track = tracks[page]
            Column(
                Modifier.zIndex(-abs(pager.currentPage - page).toFloat()).graphicsLayer {
                    val d = away()
                    val near = d.coerceIn(-1f, 1f)
                    cameraDistance = 9f * density
                    rotationY = near * 56f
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
                        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .22f), Color.Transparent)), blendMode = BlendMode.DstIn)
                    },
                ) { Art(track.art, Modifier.padding(start = 12.dp).fillMaxWidth().aspectRatio(1f).graphicsLayer { scaleY = -1f }) }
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
    val view = androidx.compose.ui.platform.LocalView.current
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
                drawPath(edge[0], Brush.linearGradient(Ink.skin.spectrum.drop(1)), alpha = .22f, style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge[0], Brush.linearGradient(Ink.skin.spectrum.drop(1)), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                drawPath(edge[1], Ink.Glow.copy(alpha = .22f), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
            }
            shown.forEachIndexed { i, artist ->
                Text(
                    artist.name,
                    Modifier.offset { val p = home(i) + pulls[i].value; IntOffset((p.x - sizes[i].value.width / 2f).roundToInt(), (p.y - sizes[i].value.height / 2f).roundToInt()) }
                        .onSizeChanged { sizes[i].value = it }.widthIn(max = 190.dp)
                        .pointerInput(artist.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // Sideways picks a name up. Up and down still scrolls the page.
                                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                                view.tick()
                                drag(start.id) { change ->
                                    val by = change.positionChange()
                                    change.consume()
                                    scope.launch { pulls[i].snapTo(pulls[i].value + by) }
                                    // Neighbours get tugged along.
                                    pulls.forEachIndexed { j, p -> if (j != i) scope.launch { p.animateTo(pulls[i].value * .16f, spring(.5f, 200f)) } }
                                }
                                pulls.forEach { p -> scope.launch { p.animateTo(Offset.Zero, spring(.32f, 130f)) } }
                            }
                        }
                        .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Open artist") { onOpen(artist) }.padding(horizontal = 20.dp, vertical = 14.dp),
                    Ink.Glow, style = Type.Lit, maxLines = 1, overflow = TextOverflow.Ellipsis,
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
