package app.stratos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import app.stratos.R
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.stratos.data.Track
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.max

/** An album: a CD in a slim clear case, hinged on the left. Give it a width; the case keeps its shape. */
@Composable
fun JewelCase(art: String?, modifier: Modifier = Modifier) = Row(
    modifier.aspectRatio(1.055f).drawBehind { shadow(Rect(Offset.Zero, size), Corner.Art.toPx(), 8.dp.toPx(), 4.dp.toPx(), .2f) }
        .clip(RoundedCornerShape(Corner.Art)).background(Color(0xFF101115)).drawWithContent {
            drawContent()
            val hinge = size.width - size.height
            drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = .2f), Color.White.copy(alpha = .05f), Color.Black.copy(alpha = .4f)), endX = hinge), size = Size(hinge, size.height))
            // Room light on the lid. It wanders as you tilt the phone, and has no edge.
            drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .14f), Color.Transparent), Offset(size.width * (.24f - Tilt.x * .9f), size.height * (-.05f + Tilt.y * .5f)), size.width * .85f))
            rim(Corner.Art.toPx(), if (Ink.skin.light) .3f else 1.5f)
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

/** Playlists come in the skin's own colours, always the same one for the same playlist. */
fun shell(id: String): Color {
    val s = Ink.skin.spectrum
    val all = listOf(lerp(s[2], Color.Black, .12f), Color(0xFFAFBCBD), lerp(s[0], Color.White, .16f), lerp(s[1], Color.Black, .1f), Color(0xFF3A4244), lerp(s[3], s[2], .25f))
    return all[(id.hashCode() % all.size + all.size) % all.size]
}

/** A playlist: a MiniDisc in tinted clear plastic, named on its own label. */
@Composable
fun MiniDisc(id: String, name: String, detail: String?, covers: List<String>, modifier: Modifier = Modifier, big: Boolean = false) {
    val tint = shell(id)
    val round = if (big) 8.dp else 5.dp
    Column(
        modifier.aspectRatio(if (detail != null) .94f else 1.02f).drawBehind {
            val r = round.toPx()
            shadow(Rect(Offset.Zero, size), r, 8.dp.toPx(), 4.dp.toPx(), .2f)
            drawRoundRect(Brush.verticalGradient(listOf(lerp(tint, Color.White, .1f), tint, lerp(tint, Color.Black, .3f))), cornerRadius = CornerRadius(r))
            drawRoundRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .26f), Color.Transparent), Offset(size.width * (.3f - Tilt.x * .6f), 0f), size.width * .8f), cornerRadius = CornerRadius(r))
            rim(r, if (Ink.skin.light) .5f else 2.2f)
            // The notches that tell a player which way round it goes
            val hair = 1.dp.toPx()
            for (i in 0..4) drawRect(Color.Black.copy(alpha = .35f), Offset(size.width - (if (big) 30.dp else 20.dp).toPx() + i * 3 * hair, size.height - (if (big) 7.dp else 4.5.dp).toPx()), Size(hair * 1.4f, (if (big) 4.dp else 2.5.dp).toPx()))
        }.padding(start = if (big) 12.dp else 7.dp, end = if (big) 12.dp else 7.dp, top = if (big) 12.dp else 7.dp, bottom = if (big) 13.dp else 8.dp),
    ) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Corner.Art)).background(Color(0xFF17181A))) { Covers(covers, Modifier.fillMaxSize()) }
            // Satin shutter
            Canvas(Modifier.padding(start = if (big) 9.dp else 5.dp).fillMaxHeight().fillMaxWidth(.19f)) {
                val r = CornerRadius(Corner.Art.toPx())
                drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFBECACA), Color(0xFFF3F8F8), Color(0xFFA7B4B5))), cornerRadius = r)
                drawRect(Color(0xFF0C0E0F), Offset(size.width * .3f, size.height * .14f), Size(size.width * .4f, size.height * .46f))
                for (i in 0..3) drawRect(Color.Black.copy(alpha = .25f), Offset(size.width * .22f, size.height * (.76f + i * .045f)), Size(size.width * .56f, 1.dp.toPx()))
            }
        }
        Column(Modifier.padding(top = if (big) 9.dp else 5.dp).fillMaxWidth().clip(RoundedCornerShape(Corner.Art)).background(Color(0xFFEFF4F4)).padding(horizontal = if (big) 11.dp else 7.dp, vertical = if (big) 8.dp else 5.dp)) {
            Text(name, color = Color(0xFF060707), style = if (big) Type.Section else Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = Color(0xFF465153), style = if (big) Type.Small else Type.Small.copy(fontSize = Type.Small.fontSize * .88f, lineHeight = Type.Small.lineHeight * .86f), maxLines = 1)
        }
    }
}

/**
 * An album lying flat in a stack. Its title is on the edge facing you, and you see over the top of the ones below
 * your eye and under the ones above it, so the stack turns as you scroll.
 */
@Composable
fun Slab(title: String, artist: String, art: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val near by animateFloatAsState(if (held) 1f else 0f, spring(.45f, 600f), label = "near")
    Click(held)
    val base = lerp(rememberTint(art)?.let { Color(it) } ?: Color(0xFF2A3032), Color.Black, .08f)
    val ink = if (base.luminance() > .3f) Color(0xFF060707) else Color.White
    val cover = rememberCover(art)
    var middle by remember { mutableFloatStateOf(0f) }
    val screen = LocalWindowInfo.current.containerSize.height.toFloat()
    fun look() = if (screen == 0f) 0f else ((middle - screen * .4f) / (screen * .42f)).coerceIn(-1f, 1f)
    val matrix = remember { android.graphics.Matrix() }; val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val from = remember { FloatArray(8) }; val to = remember { FloatArray(8) }
    val front = 46.dp
    Box(
        modifier.fillMaxWidth().height(86.dp).onGloballyPositioned { middle = it.positionInWindow().y + it.size.height / 2f }
            .graphicsLayer { val s = 1 + near * .025f; scaleX = s; scaleY = s }.clickable(touch, null, onClickLabel = "Open album", onClick = onClick).drawBehind {
                val e = look(); val f = front.toPx(); val room = size.height - f
                val y = room / 2 * (1 + e); val deep = room * abs(e) * .96f; val inset = size.width * .085f
                if (deep > 1f) {
                    val far = if (e > 0) y - deep else y + f + deep; val close = if (e > 0) y else y + f
                    val quad = Path().apply { moveTo(inset, far); lineTo(size.width - inset, far); lineTo(size.width, close); lineTo(0f, close); close() }
                    drawPath(quad, lerp(base, Color.Black, .35f))
                    if (cover != null) drawIntoCanvas {
                        val w = cover.width.toFloat(); val h = cover.height.toFloat()
                        from[0] = 0f; from[1] = 0f; from[2] = w; from[3] = 0f; from[4] = w; from[5] = h; from[6] = 0f; from[7] = h
                        to[0] = inset; to[1] = far; to[2] = size.width - inset; to[3] = far; to[4] = size.width; to[5] = close; to[6] = 0f; to[7] = close
                        matrix.setPolyToPoly(from, 0, to, 0, 4)
                        it.nativeCanvas.drawBitmap(cover, matrix, paint)
                    }
                    // The underside is in shadow; the top catches the light near you.
                    if (e < 0) drawPath(quad, Brush.verticalGradient(listOf(Color.Black.copy(alpha = .35f), Color.Black.copy(alpha = .8f)), close, far))
                    else drawPath(quad, Brush.verticalGradient(listOf(Color.Black.copy(alpha = .4f), Color.White.copy(alpha = .1f)), far, close))
                }
                val at = Offset(0f, y); val area = Size(size.width, f)
                drawRect(base, at, area)
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .14f), Color.Transparent, Color.Black.copy(alpha = .22f)), y, y + f), at, area)
                drawRect(Color.White.copy(alpha = .3f), Offset(0f, if (e >= 0) y else y + f - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            },
    ) {
        Row(Modifier.fillMaxWidth().height(front).graphicsLayer { translationY = (86.dp - front).toPx() / 2 * (1 + look()) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), ink, style = Type.Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, Modifier.widthIn(max = 130.dp).padding(start = 12.dp), ink.copy(alpha = .85f), style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        }
    }
}

@Composable
fun <T> Stack(items: List<T>, modifier: Modifier = Modifier, slab: @Composable (T) -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter), Arrangement.spacedBy(5.dp)) { items.forEach { slab(it) } }

/** What you've been playing, threaded on a spindle. Turn it, and the disc in the middle comes round to face you. */
@Composable
fun Spindle(recent: List<Track>, playing: String?, running: Boolean, onPlay: (Int) -> Unit) {
    // The pager asks for sizes and keys outside composition, so both have to come from the same, current list.
    val tracks by rememberUpdatedState(recent)
    val pager = rememberPagerState { tracks.size }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val meter = rememberMeter(running)
    val disc = 236.dp; val pitch = 58.dp
    LaunchedEffect(pager) { var first = true; snapshotFlow { pager.currentPage }.collect { if (!first) view.tick(); first = false } }
    // A song that starts elsewhere joins the front, and the spindle turns to it.
    LaunchedEffect(playing, recent.firstOrNull()?.id) { val i = recent.indexOfFirst { it.id == playing }; if (i >= 0 && !pager.isScrollInProgress) pager.animateScrollToPage(i) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(disc + 14.dp)) {
        val side = (maxWidth - pitch) / 2
        // The rod they're all on
        Canvas(Modifier.fillMaxSize()) {
            val h = 7.dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color(0xFFE6EEEE), Color(0xFF596567)), center.y - h / 2, center.y + h / 2), Offset(0f, center.y - h / 2), Size(size.width, h))
        }
        HorizontalPager(
            pager, Modifier.fillMaxSize(), PaddingValues(horizontal = side), PageSize.Fixed(pitch), beyondViewportPageCount = 6,
            flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(8)), key = { tracks[it].id },
        ) { page ->
            fun away() = (pager.currentPage - page) + pager.currentPageOffsetFraction
            val track = tracks.getOrNull(page) ?: return@HorizontalPager
            val here = track.id == playing
            Box(Modifier.fillMaxSize().zIndex(-abs(pager.currentPage - page).toFloat()), Alignment.Center) {
                Box(
                    Modifier.requiredSize(disc).graphicsLayer {
                        val d = -away(); val near = d.coerceIn(-1f, 1f)
                        cameraDistance = 11f * density
                        // The front one leans a little, so it always reads as a disc and never as a picture.
                        rotationY = near * -73f + (1 - near.absoluteValue) * -9f
                        // The middle one needs room to turn; the rest pack together.
                        translationX = (near * 96f + (d - near) * 30f) * density - d * pitch.toPx()
                        alpha = (6.6f - d.absoluteValue).coerceIn(0f, 1f)
                    }.clip(CircleShape).clickable(onClickLabel = "Play ${track.title}") {
                        if (page == pager.currentPage) onPlay(page) else scope.launch { pager.animateScrollToPage(page) }
                    }.semantics { contentDescription = "${track.title} by ${track.artist}" },
                ) { Disc(track.art, Modifier.fillMaxSize()) { if (here) { meter.frame; meter.time * 90f } else 0f } }
            }
        }
    }
    val front = tracks.getOrNull(pager.currentPage) ?: return
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(front.title, color = if (front.id == playing) Ink.Needle else Ink.Text, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(front.artist, Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val on = front.id == playing && running
        IconKey(if (on) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (on) "Pause" else "Play ${front.title}", Modifier.padding(start = 14.dp).size(64.dp, 46.dp), glyph = 24.dp, finish = Finish.Bright) { onPlay(pager.currentPage) }
    }
    // One mark for every disc
    Canvas(Modifier.padding(horizontal = Gutter).padding(top = 14.dp).fillMaxWidth().height(10.dp)) {
        val n = tracks.size; val at = pager.currentPage + pager.currentPageOffsetFraction
        val per = 5; val all = ((n - 1) * per).coerceAtLeast(1)
        ruler(all, per, 0f, size.height, Ink.Faint.copy(alpha = .5f)) { i -> (1f - abs(i / per.toFloat() - at) * 1.6f).coerceIn(0f, 1f) }
    }
}
