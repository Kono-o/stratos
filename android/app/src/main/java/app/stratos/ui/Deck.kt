package app.stratos.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.stratos.R
import app.stratos.data.Track
import app.stratos.play.EQ_RANGE
import app.stratos.play.EqBands
import app.stratos.play.EqPresets
import app.stratos.play.TAPE
import app.stratos.source.Lrc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The one control that's always there: what's playing, the wheel, and where to go. */
@Composable
fun Dock(current: Int, tabs: List<Pair<String, Int>>, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val shell = LocalShell.current
    val track = shell.player.now.watch(shell.player.now.value).track
    Column(modifier.padding(horizontal = 10.dp).widthIn(max = 560.dp).fillMaxWidth().panel(28.dp).pointerInput(Unit) { detectTapGestures { } }.padding(7.dp)) {
        AnimatedVisibility(track != null, enter = expandVertically(spring(.8f, 300f)) + fadeIn(), exit = shrinkVertically() + fadeOut()) { NowRow(Modifier.padding(bottom = 7.dp)) }
        TabRow(current, tabs, onSelect)
    }
}

/** Swipe sideways to change song, up to open the player. The player follows your finger. */
@Composable
private fun NowRow(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val scope = rememberCoroutineScope()
    val now = shell.player.now.watch(shell.player.now.value)
    // Keeps the last song in place while the row folds away.
    var shown by remember { mutableStateOf(now.track) }
    now.track?.let { shown = it }
    val track = shown ?: return
    val slide = remember { Animatable(0f) }
    val view = LocalView.current
    Glass(
        modifier.fillMaxWidth().height(60.dp).pointerInput(Unit) {
            var side = 0f; var up = 0f; var axis = 0
            val speed = VelocityTracker()
            detectDragGestures(
                onDragStart = { side = 0f; up = 0f; axis = 0; speed.resetTracking() },
                onDragEnd = {
                    if (axis == 1) scope.launch {
                        val by = if (side < -56.dp.toPx()) -1 else if (side > 56.dp.toPx()) 1 else 0
                        if (by != 0) {
                            slide.animateTo(by * size.width.toFloat(), tween(130))
                            if (by < 0) shell.player.next() else shell.player.previous()
                            view.tick(HapticFeedbackConstants.VIRTUAL_KEY)
                            slide.snapTo(-by * size.width * .5f)
                        }
                        slide.animateTo(0f, spring(.7f, 400f))
                    } else if (axis == 2) shell.settle(-speed.calculateVelocity().y)
                },
                onDragCancel = { scope.launch { slide.animateTo(0f) }; shell.settle(0f) },
            ) { change, by ->
                change.consume()
                speed.addPosition(change.uptimeMillis, change.position)
                side += by.x; up += by.y
                if (axis == 0 && abs(side) + abs(up) > 6.dp.toPx()) axis = if (abs(side) > abs(up)) 1 else 2
                if (axis == 1) scope.launch { slide.snapTo(side) }
                if (axis == 2) shell.pull(-by.y)
            }
        }.clickable(onClickLabel = "Open player") { shell.panel = Panel.None; shell.playerOpen = true },
        21.dp, Alignment.CenterStart,
    ) {
        Row(Modifier.fillMaxSize().padding(start = 7.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clipToBounds().graphicsLayer { translationX = slide.value; alpha = 1f - (abs(slide.value) / size.width).coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) {
                Art(track.art, Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)))
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp)) {
                    Text(track.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE), Ink.Glow, style = Type.Lit, maxLines = 1)
                    Text(track.artist, color = Ink.GlowSoft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            MeterBars(now.playing, Modifier.size(44.dp, 26.dp), 8, 6)
            IconButton(R.drawable.ic_skip_next, "Next", Modifier.size(50.dp), Ink.Glow, 25.dp) { shell.player.next() }
        }
    }
}

/** Four places around the wheel. One key slides between them. */
@Composable
private fun TabRow(current: Int, tabs: List<Pair<String, Int>>, onSelect: (Int) -> Unit) {
    val wheel = 74.dp
    BoxWithConstraints(Modifier.fillMaxWidth().height(66.dp)) {
        val each = (maxWidth - wheel - 8.dp) / 4
        fun left(i: Int) = each * i + if (i > 1) wheel + 8.dp else 0.dp
        // The leading edge moves first and the trailing edge catches up, so the key stretches on the way.
        val a by animateDpAsState(left(current), spring(.78f, 420f), label = "lead")
        val b by animateDpAsState(left(current), spring(.82f, 190f), label = "trail")
        Canvas(Modifier.fillMaxSize()) {
            val from = minOf(a, b).toPx(); val to = maxOf(a, b).toPx() + each.toPx()
            val squash = ((to - from) / each.toPx() - 1).coerceIn(0f, 2f) * 5.dp.toPx()
            keycap(0f, 20.dp.toPx(), on = 1f, area = Rect(from + 1.dp.toPx(), 3.dp.toPx() + squash, to - 1.dp.toPx(), size.height - 3.dp.toPx() - squash))
        }
        tabs.forEachIndexed { i, (label, icon) ->
            val on = i == current
            val touch = remember { MutableInteractionSource() }
            val held by touch.collectIsPressedAsState()
            val press by animateFloatAsState(if (held) 1f else 0f, spring(.4f, 700f), label = "press")
            val tint by animateColorAsState(if (on) Ink.Needle else Ink.Soft, tween(200), label = "tint")
            Click(held)
            Column(
                Modifier.offset(x = left(i)).width(each).fillMaxHeight().selectable(on, touch, null, role = Role.Tab) { onSelect(i) }.graphicsLayer { val s = 1 - press * .12f; scaleX = s; scaleY = s },
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Glyph(icon, tint = tint, size = 23.dp)
                Text(label, Modifier.padding(top = 4.dp), if (on) Ink.Text else Ink.Soft, style = Type.Nav, maxLines = 1)
            }
        }
        Wheel(Modifier.align(Alignment.Center).requiredSize(wheel), compact = true)
    }
}

private const val TURN_MS = 30_000f

/**
 * The jog wheel. The middle plays and pauses; turning the rim moves through the song, half a minute per turn.
 * Its dimple turns with the music, so it's always where you left it.
 */
@Composable
fun Wheel(modifier: Modifier = Modifier, compact: Boolean = false) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    val view = LocalView.current
    var held by remember { mutableStateOf<Float?>(null) }
    var pressed by remember { mutableStateOf(false) }
    val push by animateFloatAsState(if (pressed) 1f else 0f, spring(.42f, 700f), label = "push")
    // A turn belongs to the song it started on. If that song ends mid-turn, let go.
    LaunchedEffect(now.track?.id) { held = null; pressed = false }
    val length by rememberUpdatedState(now.durationMs.toFloat())
    val start by rememberUpdatedState(position.toFloat())
    val at = held ?: position.toFloat()
    val angle by animateFloatAsState(at / TURN_MS * 360f, if (held != null) tween(0) else tween(260, easing = LinearEasing), label = "turn")
    val grip by animateFloatAsState(if (held != null) 1f else 0f, spring(.6f, 400f), label = "grip")
    val done = if (now.durationMs > 0) (at / now.durationMs).coerceIn(0f, 1f) else 0f
    val core = if (compact) .6f else .46f

    Box(
        modifier.semantics(true) {
            contentDescription = if (now.playing) "Pause. Turn to seek." else "Play. Turn to seek."
            stateDescription = "${clock(at.toLong())} of ${clock(now.durationMs)}"
            role = Role.Button
            onClick(if (now.playing) "Pause" else "Play") { shell.player.toggle(); true }
            progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f)
            setProgress { shell.player.seek((it * length).toLong()); true }
        }.pointerInput(now.track?.id) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val middle = Offset(size.width / 2f, size.height / 2f)
                val from = (down.position - middle).getDistance()
                if (from > size.width / 2f) return@awaitEachGesture
                val inside = from < size.width / 2f * core
                if (inside) { pressed = true; view.tick(HapticFeedbackConstants.VIRTUAL_KEY) }
                down.consume()
                var last = down.position; var moved = 0f; var spot = start; var tick = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (held != null) { shell.player.seek(spot.toLong()); held = null }
                        else if (moved < viewConfiguration.touchSlop) shell.player.toggle()
                        break
                    }
                    moved += change.positionChange().getDistance()
                    if (moved > viewConfiguration.touchSlop && length > 0) {
                        pressed = false
                        val a = last - middle; val b = change.position - middle
                        var turn = atan2(b.y, b.x) - atan2(a.y, a.x)
                        if (turn > PI) turn -= (2 * PI).toFloat() else if (turn < -PI) turn += (2 * PI).toFloat()
                        spot = (spot + turn / (2 * PI).toFloat() * TURN_MS).coerceIn(0f, length)
                        held = spot
                        tick += abs(turn)
                        if (tick > PI / 12) { tick = 0f; view.tick() }
                    }
                    last = change.position
                    change.consume()
                }
                pressed = false
            }
        },
        Alignment.Center,
    ) {
        val meter = if (compact) null else rememberMeter(now.playing)
        Canvas(Modifier.fillMaxSize()) {
            val glow = meter?.let { it.frame; it.level } ?: 0f
            wheel(done, angle, grip, push, core, compact, glow, now.playing || held != null, now.durationMs > 0)
        }
        AnimatedContent(now.playing, transitionSpec = { (fadeIn(tween(120)) + scaleIn(spring(.5f, 500f), .5f)) togetherWith (fadeOut(tween(80)) + scaleOut(tween(80), .5f)) }, label = "glyph") { on ->
            Glyph(if (on) R.drawable.ic_pause else R.drawable.ic_play_arrow, Modifier.graphicsLayer { val s = 1 - push * .1f; scaleX = s; scaleY = s }, (if (Ink.skin.light) Color.White else Color(0xFF0C0C10)).copy(alpha = if (now.buffering) .4f else 1f), if (compact) 27.dp else 42.dp)
        }
    }
}

/** A satin wheel, lit by the room, in a ring that fills as the song goes on. */
fun DrawScope.wheel(done: Float, angle: Float, grip: Float, push: Float, core: Float, compact: Boolean, glow: Float, awake: Boolean, ringed: Boolean) {
    val r = size.minDimension / 2; val hair = 1.dp.toPx(); val light = Ink.skin.light
    val thick = (if (compact) 3.dp else 5.dp).toPx()
    val ring = r - thick / 2 - (if (compact) 0f else 2.dp.toPx())
    drawArc(Ink.Faint.copy(alpha = .22f), 0f, 360f, false, center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(thick))
    if (ringed) {
        if (!compact) drawArc(Ink.Needle.copy(alpha = .16f + .2f * glow), -90f, 360f * done, false, center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(thick * 3f, cap = StrokeCap.Round))
        drawArc(Ink.Needle, -90f, 360f * done, false, center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(thick, cap = StrokeCap.Round))
    }
    val body = ring - thick / 2 - (if (compact) 2.5.dp else 9.dp).toPx()
    if (!Ink.skin.black) for (i in 5 downTo 1) drawCircle(Color.Black.copy(alpha = if (light) .035f else .07f), body + i * hair * 1.6f, center + Offset(0f, i * hair * 1.5f))
    val top = if (light) Color.White else lerp(Ink.skin.keyTop, Color.White, .1f)
    val low = if (light) Color(0xFFD5D8E0) else Ink.skin.keyBottom
    drawCircle(Brush.verticalGradient(listOf(top, low), center.y - body, center.y + body), body)
    // Two broad reflections, with a breath of the skin's colours, that swing round as the phone tilts.
    rotate(-28f - Tilt.x * 90f + Tilt.y * 40f) {
        val a = if (light) .75f else .27f; val s = Ink.skin.spectrum
        drawCircle(Brush.sweepGradient(0f to Color.Transparent, .1f to s[3].copy(alpha = a * .35f), .16f to Color.White.copy(alpha = a), .23f to s[1].copy(alpha = a * .4f), .34f to Color.Transparent, .56f to Color.Transparent, .63f to s[2].copy(alpha = a * .3f), .69f to Color.White.copy(alpha = a * .75f), .76f to s[1].copy(alpha = a * .35f), .88f to Color.Transparent, 1f to Color.Transparent, center = center), body)
    }
    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (light) 1f else .26f), Color.White.copy(alpha = .03f)), center.y - body, center.y + body), body - hair / 2, style = Stroke(hair))
    // The dimple your finger sits in
    rotate(angle) {
        val spot = center + Offset(0f, -body * (core + 1f) / 2f); val d = body * (if (compact) .105f else .12f) * (1 + grip * .18f)
        drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = if (light) .22f else .55f), Color.Black.copy(alpha = if (light) .05f else .2f)), spot.y - d, spot.y + d), d, spot)
        if (awake) lamp(spot, 1f, d * (.4f + grip * .2f))
    }
    // The play key
    val key = body * core * (1 - push * .05f)
    if (glow > .02f) drawCircle(Brush.radialGradient(listOf(Ink.Needle.copy(alpha = .5f * glow), Color.Transparent), center, key * (1.35f + glow * .25f)), key * (1.35f + glow * .25f))
    for (i in 4 downTo 1) drawCircle(Color.Black.copy(alpha = if (light) .05f else .09f), key + i * hair * (1 - push * .6f), center + Offset(0f, i * hair * (1 - push * .6f)))
    drawCircle(Brush.verticalGradient(if (light) listOf(Color(0xFF3A3C44), Color(0xFF14151A)) else listOf(Color.White, Color(0xFFCFD2DC)), center.y - key, center.y + key), key)
    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (light) .3f else .9f), Color.Transparent), center.y - key, center.y + key * .4f), key - hair / 2, style = Stroke(hair))
}

@Composable
fun DeckScreen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    BackHandler(shell.playerOpen) { if (shell.panel != Panel.None) shell.panel = Panel.None else shell.playerOpen = false }
    val track = now.track
    if (track == null) { LaunchedEffect(Unit) { shell.playerOpen = false }; return }
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().firstOrNull { it.trackId == track.id }?.state
    val pull = Modifier.pointerInput(Unit) {
        val speed = VelocityTracker()
        detectVerticalDragGestures(onDragStart = { speed.resetTracking() }, onDragEnd = { shell.settle(-speed.calculateVelocity().y) }, onDragCancel = { shell.settle(0f) }) { change, y -> speed.addPosition(change.uptimeMillis, change.position); shell.pull(-y) }
    }
    val wall by animateColorAsState(rememberWall(track.art), tween(700), label = "wall")

    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer {
            translationY = (1 - shell.deck.value) * size.height
            val r = (1 - shell.deck.value).coerceIn(0f, 1f)
            if (r > 0) { shape = RoundedCornerShape(topStart = 34.dp * minOf(1f, r * 6), topEnd = 34.dp * minOf(1f, r * 6)); clip = true }
        }.body().drawBehind {
            // The cover lights the room, except in black mode, where the room stays dark.
            if (!Ink.skin.black) drawRect(Brush.radialGradient(listOf(wall.copy(alpha = if (Ink.skin.light) .5f else .42f), Color.Transparent), Offset(size.width / 2, size.height * .28f), size.height * .62f))
        }.pointerInput(Unit) { detectTapGestures { } },
    ) {
        val short = maxHeight < 720.dp
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().then(pull).padding(top = 6.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                IconKey(R.drawable.ic_keyboard_arrow_down, "Close player", size = 44.dp, glyph = 24.dp) { shell.playerOpen = false }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(track.album ?: "Playing from ${track.source}", color = Ink.Soft, style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconKey(R.drawable.ic_more_vert, "More options", size = 44.dp) { shell.sheet = Sheet.TrackMenu(track) }
            }

            Glass(Modifier.fillMaxWidth().weight(1f), 30.dp) {
                AnimatedContent(shell.panel, Modifier.fillMaxSize(), transitionSpec = { (fadeIn(tween(220)) + scaleIn(tween(260), .97f)) togetherWith fadeOut(tween(120)) }, label = "glass") { panel ->
                    when (panel) { Panel.Lyrics -> Lyrics(); Panel.Queue -> Queue(); Panel.Eq -> EqPanel(Modifier.fillMaxSize().padding(14.dp)); else -> Screen() }
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(track, Modifier.weight(1f).padding(end = 14.dp), transitionSpec = { (fadeIn(tween(220, 60)) + slideInHorizontally(spring(.8f, 300f)) { it / 6 }) togetherWith fadeOut(tween(90)) }, contentKey = { it.id }, label = "title") { t ->
                    Column {
                        Text(t.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE).semantics { heading() }, style = Type.Title, maxLines = 1)
                        Text(t.artist, Modifier.then(if (t.artistId != null) Modifier.clickable(onClickLabel = "Open artist") { shell.go(ArtistRoute(t.artistId)) } else Modifier).padding(top = 4.dp), Ink.Soft, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                LikeKey(track, 50.dp)
            }

            Tape(Modifier.padding(top = if (short) 8.dp else 14.dp))

            Row(Modifier.fillMaxWidth().padding(top = if (short) 4.dp else 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconKey(R.drawable.ic_skip_previous, "Previous", Modifier.size(74.dp, if (short) 58.dp else 68.dp), glyph = 30.dp) { shell.player.previous() }
                    IconKey(R.drawable.ic_shuffle, "Shuffle", Modifier.size(74.dp, 50.dp).semantics { stateDescription = if (now.shuffle) "On" else "Off" }, now.shuffle) { shell.player.toggleShuffle() }
                }
                Wheel(Modifier.size(if (short) 156.dp else 196.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconKey(R.drawable.ic_skip_next, "Next", Modifier.size(74.dp, if (short) 58.dp else 68.dp), glyph = 30.dp) { shell.player.next() }
                    IconKey(
                        if (now.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat, "Repeat",
                        Modifier.size(74.dp, 50.dp).semantics { stateDescription = when (now.repeat) { Player.REPEAT_MODE_ONE -> "One song"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" } },
                        now.repeat != Player.REPEAT_MODE_OFF,
                    ) { shell.player.cycleRepeat() }
                }
            }

            fun flip(p: Panel) { shell.panel = if (shell.panel == p) Panel.None else p }
            Row(Modifier.padding(top = if (short) 8.dp else 14.dp, bottom = 10.dp).fillMaxWidth().panel(22.dp).padding(5.dp)) {
                DeckTab(R.drawable.ic_lyrics, "Lyrics", shell.panel == Panel.Lyrics) { flip(Panel.Lyrics) }
                DeckTab(R.drawable.ic_queue_music, "Queue", shell.panel == Panel.Queue) { flip(Panel.Queue) }
                DeckTab(R.drawable.ic_tune, "Sound", shell.panel == Panel.Eq) { flip(Panel.Eq) }
                DeckTab(R.drawable.ic_timer, "Sleep", now.sleepAt != null) { shell.sheet = Sheet.Sleep }
                if (track.canSave && !track.isLocal) DeckTab(if (saved == "done") R.drawable.ic_download_done else R.drawable.ic_download, if (saved == "done") "Saved" else if (saved == null || saved == "failed") "Save" else "Saving", saved == "done") { if (saved == null || saved == "failed") shell.save(listOf(track)) }
                else DeckTab(R.drawable.ic_playlist_add, "Add", false) { shell.sheet = Sheet.AddTo(listOf(track)) }
            }
        }
    }
}

@Composable
private fun RowScope.DeckTab(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.4f, 700f), label = "press")
    val lit by animateFloatAsState(if (on) 1f else 0f, spring(.7f, 400f), label = "lit")
    Click(held)
    Column(
        Modifier.weight(1f).height(54.dp).drawBehind { if (lit > .01f) keycap(0f, 17.dp.toPx(), on = lit, area = Rect(center - Offset(size.width / 2, size.height / 2) * (.8f + .2f * lit), Size(size.width, size.height) * (.8f + .2f * lit))) }
            .selectable(on, touch, null, role = Role.Button, onClick = onClick).graphicsLayer { val s = 1 - press * .1f; scaleX = s; scaleY = s },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Glyph(icon, tint = lerp(Ink.Soft, Ink.Needle, lit.coerceIn(0f, 1f)), size = 21.dp)
        Text(label, Modifier.padding(top = 3.dp), if (on) Ink.Text else Ink.Soft, style = Type.Nav, maxLines = 1)
    }
}

/** Liking something sets off a small burst in the skin's colours. */
@Composable
fun LikeKey(track: Track, size: Dp) {
    val shell = LocalShell.current
    val liked = shell.library.keep("likes") { shell.library.likes }.watch(null).orEmpty().any { it.id == track.id }
    val scope = rememberCoroutineScope()
    val pop = remember { Animatable(1f) }
    Box(contentAlignment = Alignment.Center) {
        IconKey(if (liked) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (liked) "Unlike" else "Like", lamp = liked, size = size, glyph = 23.dp) {
            if (!liked) scope.launch { pop.snapTo(0f); pop.animateTo(1f, tween(620, easing = LinearOutSlowInEasing)) }
            shell.act { shell.library.setLiked(track, !liked) }
        }
        Canvas(Modifier.size(size)) {
            val p = pop.value
            if (p < 1f) for (i in 0 until 14) {
                val a = (i / 14f * 2 * PI + (i % 2) * .2).toFloat(); val far = (if (i % 2 == 0) 46.dp else 34.dp).toPx() * p; val s = (if (i % 3 == 0) 8.dp else 5.dp).toPx() * (1 - p)
                drawRoundRect(heat(.35f + .65f * (i % 5) / 4f), center + Offset(cos(a) * far - s / 2, sin(a) * far - s / 2), Size(s, s), CornerRadius(s * .3f))
            }
        }
    }
}

enum class Visual(val label: String) { Dots("Dots"), Cover("Cover"), Chrome("Chrome"), Beams("Beams"), Disc("Disc"), Steps("Steps") }
val visuals = Visual.entries.filter { it != Visual.Chrome || canShade }

/** The picture on the glass. Tap or swipe to change what it shows. */
@Composable
private fun Screen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val track = now.track ?: return
    val prefs = shell.graph.prefs
    val chosen = visuals[prefs.settings.watch(prefs.settings.value).visual % visuals.size]
    val meter = rememberMeter(now.playing)
    val tape = shell.player.tape.watch(shell.player.tape.value)
    val position = shell.player.position.watch(0L)
    val at = if (now.durationMs > 0) (position / now.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    fun change(by: Int) = prefs.update { it.copy(visual = (it.visual % visuals.size + by + visuals.size) % visuals.size) }
    // Says what it's called when it changes, then gets out of the way.
    var named by remember { mutableStateOf(false) }
    val last = remember { mutableStateOf(chosen) }
    LaunchedEffect(chosen) { if (last.value != chosen) { last.value = chosen; named = true; delay(1400); named = false } }

    Box(
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Change visual") { change(1) }.pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (abs(moved) > 40.dp.toPx()) change(if (moved < 0) 1 else -1) }) { _, x -> moved += x }
        },
    ) {
        AnimatedContent(chosen, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(250)) }, label = "visual") { visual ->
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                val cols = 60; val rows = (cols * (maxHeight / maxWidth)).toInt().coerceIn(20, 110)
                when (visual) {
                    Visual.Dots -> {
                        val dots = rememberDots(track.art, cols, rows)
                        if (dots == null) DotPicture(null, cols, rows, Modifier.fillMaxSize())
                        else Canvas(Modifier.fillMaxSize()) { meter.frame; lit(dots, meter.bands, meter.time) }
                    }
                    Visual.Cover -> {
                        // Arrives as dots, then comes into focus.
                        val dots = rememberDots(track.art, cols, rows)
                        val focus = remember(track.id) { Animatable(0f) }
                        LaunchedEffect(track.id, dots != null) { if (dots != null) focus.animateTo(1f, tween(1100, 350)) }
                        Art(track.art, Modifier.fillMaxSize().graphicsLayer { meter.frame; val s = 1f + meter.level * .03f; scaleX = s; scaleY = s })
                        Canvas(Modifier.fillMaxSize()) {
                            val f = focus.value
                            if (f < 1f) { drawRect(Ink.Glass.copy(alpha = 1f - f)); if (dots != null) lit(dots, fade = 1f - f) }
                        }
                    }
                    Visual.Chrome -> Chrome(meter, Modifier.fillMaxSize()) { 1.45f }
                    Visual.Beams -> { val beams = remember { Beams() }; Canvas(Modifier.fillMaxSize()) { meter.frame; beams.draw(this, meter) } }
                    Visual.Disc -> Disc(track.art, Modifier.size(minOf(maxWidth, maxHeight) - 36.dp)) { meter.frame; meter.time * 70f }
                    Visual.Steps -> { val steps = remember { Steps() }; Canvas(Modifier.fillMaxSize()) { meter.frame; steps.step(meter); phase(steps, tape, at) } }
                }
            }
        }
        AnimatedVisibility(named, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), enter = fadeIn(tween(120)) + scaleIn(spring(.5f, 500f), .8f), exit = fadeOut(tween(400))) {
            Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xCC101115)).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Text(chosen.label, Modifier.padding(end = 6.dp), Color.White, style = Type.Tab)
                visuals.forEach { v -> Canvas(Modifier.size(6.dp)) { drawRoundRect(if (v == chosen) Ink.Needle else Color.White.copy(alpha = .3f), cornerRadius = CornerRadius(2.dp.toPx())) } }
            }
        }
    }
}

/** The song so far. Its shape appears as you hear it, and you can drag along it. */
@Composable
private fun Tape(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    val tape = shell.player.tape.watch(shell.player.tape.value)
    val view = LocalView.current
    var held by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val length by rememberUpdatedState(duration)
    val at = held ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    val grip by animateFloatAsState(if (held != null) 1f else 0f, spring(.5f, 500f), label = "grip")
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(40.dp).semantics {
                contentDescription = "Seek"
                stateDescription = "${clock(position)} of ${clock(duration)}"
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                setProgress { shell.player.seek((it * duration).toLong()); true }
            }.pointerInput(Unit) { detectTapGestures { view.tick(); shell.player.seek((it.x / size.width * length).toLong()) } }.pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { view.tick(); held = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { held?.let { h -> shell.player.seek((h * length).toLong()) }; held = null }, onDragCancel = { held = null },
                ) { change, _ -> held = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        ) {
            val n = 60; val each = TAPE / n; val w = size.width / n; val mid = size.height / 2
            val peak = tape.max().coerceAtLeast(.15f)
            for (i in 0 until n) {
                var v = 0f; for (k in 0 until each) v = maxOf(v, tape[i * each + k])
                val near = (1f - abs((i + .5f) / n - at) * 9f).coerceIn(0f, 1f) * grip
                val h = (if (v > 0) (size.height * .42f * (v / peak) * (v / peak)).coerceAtLeast(2.dp.toPx()) else 1.6.dp.toPx()) + near * 5.dp.toPx()
                val x = (i + .5f) * w
                drawLine(if (i + .5f < at * n) Ink.Text else Ink.Faint.copy(alpha = .5f), Offset(x, mid - h), Offset(x, mid + h), w * .55f, StrokeCap.Round)
            }
            val x = (size.width * at).coerceIn(2.dp.toPx(), size.width - 2.dp.toPx()); val high = size.height * (.42f + .08f * grip)
            drawLine(Ink.Needle.copy(alpha = .25f), Offset(x, mid - high), Offset(x, mid + high), 11.dp.toPx(), StrokeCap.Round)
            drawLine(Ink.Needle, Offset(x, mid - high), Offset(x, mid + high), 4.dp.toPx(), StrokeCap.Round)
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
            Text(clock((at * duration).toLong()), color = Ink.Text, style = Type.Figure)
            Text(if (now.durationMs > 0) clock(now.durationMs) else "", color = Ink.Soft, style = Type.Figure)
        }
    }
}

/** Ten faders over the live sound, with presets underneath. */
@Composable
fun EqPanel(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val meter = rememberMeter(shell.player.now.watch(shell.player.now.value).playing)
    val view = LocalView.current
    val lit by animateFloatAsState(if (s.eqOn) 1f else 0f, tween(200), label = "on")
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            EqBands.forEachIndexed { i, hz ->
                val gain = s.eq.getOrElse(i) { 0f }
                val shown by animateFloatAsState(gain, spring(.65f, 500f), label = "gain")
                val current by rememberUpdatedState(gain)
                val name = if (hz >= 1000) "${(hz / 1000).toInt()}k" else "${hz.toInt()}"
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(
                        Modifier.weight(1f).fillMaxWidth().semantics {
                            contentDescription = "$name hertz"
                            stateDescription = "%+.0f decibels".format(gain)
                            progressBarRangeInfo = ProgressBarRangeInfo(gain, -EQ_RANGE..EQ_RANGE)
                            setProgress { v -> prefs.update { p -> p.copy(eqOn = true, eq = p.eq.mapIndexed { j, g -> if (j == i) v.coerceIn(-EQ_RANGE, EQ_RANGE) else g }) }; true }
                        }.pointerInput(i) {
                            var spot = 0f
                            detectVerticalDragGestures(onDragStart = { spot = current }) { change, y ->
                                change.consume()
                                val before = spot
                                spot = (spot - y / (size.height - 26.dp.toPx()) * EQ_RANGE * 2).coerceIn(-EQ_RANGE, EQ_RANGE)
                                // It catches in the middle, the way a real fader does.
                                val v = if (abs(spot) < .8f) 0f else spot
                                if ((before > 0) != (spot > 0)) view.tick()
                                prefs.update { p -> p.copy(eqOn = true, eq = p.eq.mapIndexed { j, g -> if (j == i) v else g }) }
                            }
                        }.pointerInput(i) { detectTapGestures(onDoubleTap = { prefs.update { p -> p.copy(eq = p.eq.mapIndexed { j, g -> if (j == i) 0f else g }) } }) },
                    ) {
                        meter.frame
                        val cap = Size((size.width * .8f).coerceAtMost(30.dp.toPx()), 22.dp.toPx())
                        val run = size.height - cap.height; val x = size.width / 2; val slot = 8.dp.toPx(); val r = CornerRadius(3.dp.toPx())
                        // Each slot shows its own part of the music, so you can see what you're changing.
                        drawRoundRect(Ink.Glow.copy(alpha = .1f), Offset(x - slot / 2, cap.height / 2), Size(slot, run), r)
                        val v = maxOf(meter.bands[i * 24 / 10], meter.bands[(i * 24 / 10 + 1).coerceAtMost(23)])
                        if (v > .02f) drawRoundRect(Brush.verticalGradient(Ink.skin.spectrum.reversed(), cap.height / 2, cap.height / 2 + run), Offset(x - slot / 2, cap.height / 2 + run * (1 - v)), Size(slot, run * v), r, alpha = .85f)
                        val y = run * (.5f - shown / (EQ_RANGE * 2))
                        val area = Rect(Offset(x - cap.width / 2, y), cap)
                        keycap(0f, 8.dp.toPx(), on = lit * .6f, area = area)
                        drawLine(lerp(Ink.Faint, Ink.Needle, lit), Offset(area.left + 7.dp.toPx(), area.center.y), Offset(area.right - 7.dp.toPx(), area.center.y), 2.5.dp.toPx(), StrokeCap.Round)
                    }
                    Text(name, Modifier.padding(top = 6.dp), softColor, style = Type.Nav, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(7.dp)) {
            Key("Equaliser", Modifier.size(62.dp, 46.dp).semantics { stateDescription = if (s.eqOn) "On" else "Off" }, s.eqOn, onClick = { prefs.update { it.copy(eqOn = !it.eqOn) } }) { Text(if (s.eqOn) "On" else "Off", Modifier.padding(bottom = 5.dp), LocalContentColor.current, style = Type.Tab) }
            EqPresets.forEach { (name, values) ->
                Key(name, Modifier.height(46.dp), s.eqOn && s.eq == values, onClick = { prefs.update { it.copy(eqOn = true, eq = values) } }) { Text(name, Modifier.padding(start = 15.dp, end = 15.dp, bottom = 5.dp), LocalContentColor.current, style = Type.Tab, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun Lyrics() {
    val shell = LocalShell.current
    val track = shell.player.now.watch(shell.player.now.value).track ?: return
    val enabled = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).lyrics
    if (!enabled) return Notice("Lyrics are off", "Looking up lyrics sends the song's title and artist to LRCLIB.", action = "Turn on") { shell.graph.prefs.update { it.copy(lyrics = true) } }
    val key = "lyrics:${track.id}"
    val load = load(key) { java.util.Optional.ofNullable(shell.graph.lyrics.find(track)) }
    val lyrics = load.value?.orElse(null)
    when {
        load is Load.Busy -> Text("Finding lyrics", Modifier.padding(Gutter), Ink.GlowSoft, style = Type.Lyric)
        load is Load.Failed -> Notice("Couldn't load lyrics", load.message, action = "Try again") { shell.reload(key) }
        lyrics == null -> Notice("No lyrics for this one", "LRCLIB is community-run, so newer and smaller releases are often missing.")
        lyrics.synced -> {
            val current = Lrc.lineAt(lyrics.lines, shell.player.position.watch(0L) + 250)
            val list = rememberLazyListState()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Follow the song, but leave the list alone while someone is reading ahead.
                LaunchedEffect(current) { if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current) }
                LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 20.dp, end = 20.dp, top = maxHeight * .32f, bottom = maxHeight * .6f)) {
                    items(lyrics.lines.size) { i ->
                        val line = lyrics.lines[i]
                        val color by animateColorAsState(if (i == current) Ink.Glow else Ink.Glow.copy(alpha = if (i < current) .3f else .46f), tween(260), label = "line")
                        val size by animateFloatAsState(if (i == current) 1f else .93f, spring(.6f, 300f), label = "size")
                        Text(line.text.ifEmpty { " " }, Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { shell.player.seek(line.atMs) }.graphicsLayer { transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f); scaleX = size; scaleY = size }.padding(vertical = 8.dp), color, style = Type.Lyric)
                    }
                }
            }
        }
        else -> LazyColumn(contentPadding = PaddingValues(16.dp)) { item { Text(lyrics.plain.orEmpty(), color = Ink.Glow, style = Type.Lit.copy(lineHeight = Type.Lit.lineHeight * 1.25f)) } }
    }
}

@Composable
private fun Queue() {
    val shell = LocalShell.current
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val now = shell.player.now.watch(shell.player.now.value)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${now.index + 1} of ${queue.size}", Modifier.weight(1f), Ink.GlowSoft, style = Type.Lit)
            Text("Clear upcoming", Modifier.clickable(role = Role.Button) { shell.player.clearUpcoming() }.padding(12.dp), Ink.Glow, style = Type.Figure)
        }
        LazyColumn(Modifier.weight(1f), rememberLazyListState((now.index - 1).coerceAtLeast(0)), PaddingValues(bottom = 10.dp)) {
            // Rows are keyed by position, so a drag keeps hold of its row while songs move through it.
            items(queue.size) { i ->
                val track = queue[i]
                TrackRow(track, showArt = false, number = i + 1, playing = i == now.index, trailing = {
                    IconButton(R.drawable.ic_close, "Remove ${track.title}", Modifier.size(38.dp, 48.dp), softColor, 17.dp, enabled = i != now.index) { shell.player.remove(i) }
                    Box(
                        Modifier.size(38.dp, 48.dp).pointerInput(i) {
                            var from = i
                            var moved = 0f
                            val row = 60.dp.toPx()
                            detectVerticalDragGestures(onDragStart = { from = i; moved = 0f }) { change, y ->
                                change.consume()
                                moved += y
                                val step = if (moved > row / 2) 1 else if (moved < -row / 2) -1 else 0
                                if (step != 0 && from + step in shell.player.queue.value.indices) { shell.player.move(from, from + step); from += step; moved -= step * row }
                            }
                        }.semantics {
                            contentDescription = "Reorder ${track.title}"
                            customActions = listOf(
                                androidx.compose.ui.semantics.CustomAccessibilityAction("Move up") { shell.player.move(i, i - 1); true },
                                androidx.compose.ui.semantics.CustomAccessibilityAction("Move down") { shell.player.move(i, i + 1); true },
                            )
                        },
                        Alignment.Center,
                    ) { Glyph(R.drawable.ic_drag_indicator, tint = softColor, size = 20.dp) }
                }) { shell.player.jump(i) }
            }
        }
    }
}
