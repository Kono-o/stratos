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
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
    Column(modifier.padding(horizontal = 10.dp).widthIn(max = 560.dp).fillMaxWidth().panel(Corner.Sheet).pointerInput(Unit) { detectTapGestures { } }.padding(6.dp)) {
        AnimatedVisibility(track != null, enter = expandVertically(spring(.8f, 300f)) + fadeIn(), exit = shrinkVertically() + fadeOut()) { NowRow(Modifier.padding(bottom = 6.dp)) }
        TabRow(current, tabs, onSelect)
    }
}

/** Lights up while music plays. Swipe sideways to change song, up to open the player, which follows your finger. */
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
    val position = shell.player.position.watch(0L)
    val done = if (now.durationMs > 0) (position / now.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val live by animateFloatAsState(if (now.playing) 1f else 0f, tween(260), label = "live")
    val ink = Ink.Glow
    Box(
        modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(Corner.Key)).drawBehind {
            drawRect(Brush.horizontalGradient(listOf(lerp(Ink.Glass, Ink.skin.spectrum[1], live * .44f), Ink.Glass)))
            if (live < 1f) edge(Corner.Key.toPx(), Ink.Line.copy(alpha = 1 - live))
            // The bottom edge measures the song.
            ruler(72, 6, size.height - 8.dp.toPx(), 8.dp.toPx(), ink.copy(alpha = .28f), Ink.skin.spectrum[3], 8.dp.toPx()) { i -> if (i <= done * 72) 1f else 0f }
        }.pointerInput(Unit) {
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
        Alignment.CenterStart,
    ) {
        Row(Modifier.fillMaxSize().padding(start = 7.dp, end = 2.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clipToBounds().graphicsLayer { translationX = slide.value; alpha = 1f - (abs(slide.value) / size.width).coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) {
                Disc(track.art, Modifier.size(44.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp)) {
                    Text(track.title, Modifier.basicMarquee(iterations = if (now.playing) Int.MAX_VALUE else 1), ink, style = Type.Lit, maxLines = 1)
                    Text(track.artist, color = ink.copy(alpha = .8f), style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Squiggle(now.playing, ink, Modifier.size(38.dp, 28.dp))
            Text(digits(position), Modifier.padding(start = 10.dp), ink, style = Type.Lit)
            IconButton(R.drawable.ic_skip_next, "Next", Modifier.size(46.dp, 50.dp), ink, 25.dp) { shell.player.next() }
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
            keycap(0f, Corner.Key.toPx(), on = 1f, area = Rect(from + 1.dp.toPx(), 2.dp.toPx() + squash, to - 1.dp.toPx(), size.height - 2.dp.toPx() - squash))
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
                // Large text grows until the longest name would be cut off.
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost((each / 42.dp).coerceAtLeast(1f)))) {
                    Text(label, Modifier.padding(top = 3.dp), if (on) Ink.Text else Ink.Soft, style = Type.Nav, maxLines = 1)
                }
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
    fun toggle() {
        if (shell.player.now.value.track != null) shell.player.toggle()
        else shell.playSelection?.invoke() ?: shell.graph.say("Choose a song to play")
    }
    val core = if (compact) .73f else .56f
    val live by animateFloatAsState(if (now.playing) 1f else 0f, tween(260), label = "live")

    Box(
        modifier.semantics(true) {
            contentDescription = if (now.playing) "Pause. Turn to seek." else "Play. Turn to seek."
            stateDescription = "${clock(at.toLong())} of ${clock(now.durationMs)}"
            role = Role.Button
            onClick(if (now.playing) "Pause" else "Play") { toggle(); true }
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
                        // A touch the system took away, such as a swipe home, ends already consumed.
                        if (held != null) { if (!change.isConsumed) shell.player.seek(spot.toLong()); held = null }
                        else if (!change.isConsumed && moved < viewConfiguration.touchSlop) toggle()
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
            wheel(done, angle, grip, push, core, compact, glow, live, now.playing || held != null, now.durationMs > 0)
        }
        AnimatedContent(now.playing, transitionSpec = { (fadeIn(tween(120)) + scaleIn(spring(.5f, 500f), .5f)) togetherWith (fadeOut(tween(80)) + scaleOut(tween(80), .5f)) }, label = "glyph") { on ->
            Glyph(if (on) R.drawable.ic_pause else R.drawable.ic_play_arrow, Modifier.graphicsLayer { val s = 1 - push * .1f; scaleX = s; scaleY = s }, Ink.OnNeedle.copy(alpha = if (now.buffering) .4f else 1f), if (compact) 27.dp else 42.dp)
        }
    }
}



/** A machined wheel in a dial of marks that light up as the song goes on. */
fun DrawScope.wheel(done: Float, angle: Float, grip: Float, push: Float, core: Float, compact: Boolean, glow: Float, live: Float, awake: Boolean, ringed: Boolean) {
    val r = size.minDimension / 2; val hair = 1.dp.toPx(); val light = Ink.skin.light
    val marks = if (compact) 48 else 100
    val long = (if (compact) 4.5.dp else 9.dp).toPx()
    for (i in 0 until marks) {
        val on = ringed && i < done * marks
        val head = ringed && i == (done * marks).toInt()
        rotate(i * 360f / marks) {
            val high = if (head || !compact && i % 5 == 0) long else long * .62f
            drawLine(if (on || head) Ink.Needle else Ink.Faint.copy(alpha = if (light) .5f else .45f), Offset(center.x, center.y - r + (long - high)), Offset(center.x, center.y - r + long), if (compact) 1.4.dp.toPx() else if (on) 2.dp.toPx() else 1.4.dp.toPx())
        }
    }
    val body = r - long - (if (compact) 2.5.dp else 6.dp).toPx()
    if (light) for (i in 5 downTo 1) drawCircle(Color.Black.copy(alpha = .035f), body + i * hair * 1.4f, center + Offset(0f, i * hair))
    drawCircle(Brush.verticalGradient(if (light) listOf(Color(0xFFFAFCFC), Color(0xFFC9D2D2)) else listOf(Color(0xFF23282A), Color(0xFF0C0E0F)), center.y - body, center.y + body), body)
    // Turned metal: fine rings, and two broad soft reflections that swing round as the phone tilts.
    val inner = body * core
    if (!compact) for (i in 1..9) drawCircle((if (light) Color.Black else Color.White).copy(alpha = if (light) .05f else .045f), inner + (body - inner) * i / 10f, style = Stroke(hair))
    rotate(-28f - Tilt.x * 90f + Tilt.y * 40f) {
        val a = if (light) .8f else .2f
        drawCircle(Brush.sweepGradient(0f to Color.Transparent, .16f to Color.White.copy(alpha = a), .34f to Color.Transparent, .56f to Color.Transparent, .69f to Color.White.copy(alpha = a * .7f), .86f to Color.Transparent, 1f to Color.Transparent, center = center), body)
    }
    drawCircle(if (light) Ink.Line else Color(0xFF343B3D), body - hair / 2, style = Stroke(hair))
    // Grip marks round the edge turn with it
    val grips = if (compact) 28 else 72
    rotate(angle) {
        for (i in 0 until grips) rotate(i * 360f / grips) {
            drawLine((if (light) Color.Black else Color.White).copy(alpha = if (light) .3f else .26f), Offset(center.x, center.y - body + hair * 1.5f), Offset(center.x, center.y - body + (if (compact) 3.dp else 5.5.dp).toPx()), hair)
        }
        val spot = center + Offset(0f, -body * (core + 1f) / 2f); val d = body * (if (compact) .1f else .105f) * (1 + grip * .2f)
        drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = if (light) .25f else .8f), Color.Black.copy(alpha = if (light) .08f else .35f)), spot.y - d, spot.y + d), d, spot)
        if (awake) lamp(spot, 1f, d * (.45f + grip * .2f))
    }
    // The play key
    val key = inner * (1 - push * .05f)
    if (glow > .02f) drawCircle(Brush.radialGradient(listOf(Ink.Needle.copy(alpha = .55f * glow), Color.Transparent), center, key * (1.4f + glow * .3f)), key * (1.4f + glow * .3f))
    drawCircle(Color.Black.copy(alpha = if (light) .25f else .75f), key + 2.dp.toPx())
    val rest = listOf(lerp(Ink.Needle, Color.White, .22f), lerp(Ink.Needle, Color.Black, .18f))
    val hot = listOf(lerp(Ink.Needle, Color.White, .12f), lerp(Ink.Needle, Color.Black, .16f))
    drawCircle(Brush.verticalGradient(listOf(lerp(rest[0], hot[0], live), lerp(rest[1], hot[1], live)), center.y - key, center.y + key), key)
    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .5f), Color.Transparent), center.y - key, center.y + key * .2f), key - hair / 2, style = Stroke(hair))
}

@Composable
fun DeckScreen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    BackHandler(shell.playerOpen) { if (shell.panel != Panel.None) shell.panel = Panel.None else shell.playerOpen = false }
    val awake = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).stayAwake && now.playing && shell.playerOpen
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
    val track = now.track
    if (track == null) { LaunchedEffect(Unit) { shell.playerOpen = false }; return }
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().firstOrNull { it.trackId == track.id }?.state
    val pull = Modifier.pointerInput(Unit) {
        val speed = VelocityTracker()
        detectVerticalDragGestures(onDragStart = { speed.resetTracking() }, onDragEnd = { shell.settle(-speed.calculateVelocity().y) }, onDragCancel = { shell.settle(0f) }) { change, y -> speed.addPosition(change.uptimeMillis, change.position); shell.pull(-y) }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer {
            translationY = (1 - shell.deck.value) * size.height
            val r = (1 - shell.deck.value).coerceIn(0f, 1f)
            if (r > 0) { shape = RoundedCornerShape(topStart = Corner.Sheet * minOf(1f, r * 6), topEnd = Corner.Sheet * minOf(1f, r * 6)); clip = true }
        }.body().pointerInput(Unit) { detectTapGestures { } },
    ) {
        // Not the keyboard: it only opens for a sheet on top, and shouldn't squash what's behind it.
        val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val around = edges.asPaddingValues()
        val high = maxHeight - around.calculateTopPadding() - around.calculateBottomPadding()
        val grown = 90.dp * (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1).coerceAtLeast(0f)
        // Lying down, the screen goes beside the controls.
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        // What the full controls would leave for the screen. A list needs more of it than a cover does.
        val spare = high - 460.dp - grown
        val listing = shell.panel != Panel.None && !(track.isEpisode && shell.panel == Panel.Lyrics)
        val brief = !wide && (high < 420.dp || listing && spare < 240.dp)
        val flat = if (wide) high < 440.dp + grown else spare < 80.dp
        val short = maxHeight < 760.dp
        val wheelSize = minOf(if (short) 148.dp else 174.dp, (maxWidth / (if (wide) 2 else 1) - 168.dp).coerceAtLeast(72.dp))
        val tint by animateColorAsState(rememberTint(track.art)?.let { Color(it) } ?: Ink.Needle, tween(600), label = "album light")
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(tint.copy(alpha = .38f), Color.Transparent), Offset(center.x, size.height * .3f), size.width * .8f))
        }

        @Composable fun Close() = IconKey(R.drawable.ic_keyboard_arrow_down, "Close player", size = 44.dp, glyph = 24.dp) { shell.playerOpen = false }
        @Composable fun More() = IconKey(R.drawable.ic_more_vert, "More options", size = 44.dp) { shell.sheet = Sheet.TrackMenu(track) }
        @Composable fun Play(size: Dp) = IconKey(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (now.playing) "Pause" else "Play", size = size, glyph = 26.dp, finish = Finish.Bright) { shell.player.toggle() }

        @Composable fun Header() = Row(Modifier.fillMaxWidth().then(pull).padding(top = 6.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Close()
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val privacy = shell.graph.prefs.privacy
                val incognito = privacy.session.watch(privacy.session.value).active
                Text(if (incognito) "Incognito · History paused" else if (shell.player.offlineOnly) "Offline queue" else track.album ?: "Playing from ${track.source}", color = Ink.Soft, style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            More()
        }

        @Composable fun Face(modifier: Modifier) = Glass(modifier) {
            AnimatedContent(shell.panel, Modifier.fillMaxSize(), transitionSpec = { (fadeIn(tween(220)) + scaleIn(tween(260), .97f)) togetherWith fadeOut(tween(120)) }, label = "glass") { panel ->
                when (panel) { Panel.Lyrics -> if (track.isEpisode) Screen() else Lyrics(); Panel.Queue -> Queue(); Panel.Eq -> EqPanel(Modifier.fillMaxSize().padding(14.dp)); else -> Screen() }
            }
        }

        @Composable fun RowScope.Name() {
            AnimatedContent(track, Modifier.weight(1f), transitionSpec = { (fadeIn(tween(220, 60)) + slideInHorizontally(spring(.8f, 300f)) { it / 6 }) togetherWith fadeOut(tween(90)) }, contentKey = { it.id }, label = "title") { t ->
                Column {
                    Text(t.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE).semantics { heading() }, style = Type.Title, maxLines = 1)
                    Text(t.artist, Modifier.then(if (t.artistId != null) Modifier.clickable(onClickLabel = "Open artist") { shell.go(ArtistRoute(t.artistId)) } else Modifier).padding(top = 4.dp), Ink.Soft, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        @Composable fun Buttons() {
            Row(Modifier.fillMaxWidth().padding(top = if (short) 4.dp else 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Back(track, Modifier.size(60.dp))
                    IconKey(R.drawable.ic_shuffle, "Shuffle", Modifier.size(60.dp, 48.dp).semantics { stateDescription = if (now.shuffle) "On" else "Off" }, now.shuffle) { shell.player.toggleShuffle() }
                }
                Wheel(Modifier.size(wheelSize))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Forward(track, now.durationMs, Modifier.size(60.dp))
                    Repeat(now.repeat, Modifier.size(60.dp, 48.dp))
                }
            }
        }

        @Composable fun Tabs() {
            fun flip(p: Panel) { shell.panel = if (shell.panel == p) Panel.None else p }
            Row(Modifier.padding(top = if (short) 8.dp else 14.dp, bottom = 10.dp).fillMaxWidth().panel().padding(4.dp)) {
                if (track.isEpisode) {
                    val prefs = shell.graph.prefs
                    val speed = prefs.settings.watch(prefs.settings.value).podcastSpeed
                    DeckTab(R.drawable.ic_timer, "${speed}×", speed != 1f) {
                        prefs.update { it.copy(podcastSpeed = app.stratos.play.nextSpeed(speed)) }
                    }
                } else DeckTab(R.drawable.ic_lyrics, "Lyrics", shell.panel == Panel.Lyrics) { flip(Panel.Lyrics) }
                DeckTab(R.drawable.ic_queue_music, "Queue", shell.panel == Panel.Queue) { flip(Panel.Queue) }
                DeckTab(R.drawable.ic_tune, "Sound", shell.panel == Panel.Eq) { flip(Panel.Eq) }
                DeckTab(R.drawable.ic_timer, "Sleep", now.sleepAt != null || now.sleepAtEnd) { shell.sheet = Sheet.Sleep }
                if (track.canSave && !track.isLocal) DeckTab(if (saved == "done") R.drawable.ic_download_done else R.drawable.ic_download, if (saved == "done") "Saved" else if (saved == null || saved == "failed") "Save" else "Saving", saved == "done") { if (saved == null || saved == "failed") shell.save(listOf(track)) }
                else DeckTab(R.drawable.ic_playlist_add, "Add", false) { shell.sheet = Sheet.AddTo(listOf(track)) }
            }
        }

        // One row of ordinary keys, for when the wheel doesn't fit.
        @Composable fun Flat() = Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (!track.isEpisode) IconKey(R.drawable.ic_shuffle, "Shuffle", Modifier.semantics { stateDescription = if (now.shuffle) "On" else "Off" }, now.shuffle, 48.dp) { shell.player.toggleShuffle() }
            Back(track, Modifier.size(50.dp))
            Play(60.dp)
            Forward(track, now.durationMs, Modifier.size(50.dp))
            if (!track.isEpisode) Repeat(now.repeat, Modifier.size(48.dp))
        }

        val page = Modifier.fillMaxSize().windowInsetsPadding(edges).padding(horizontal = 16.dp)
        if (wide) Column(page) {
            if (!flat) Header()
            Row(Modifier.weight(1f).fillMaxWidth().padding(top = if (flat) 10.dp else 0.dp), Arrangement.spacedBy(20.dp)) {
                Face(Modifier.weight(1f).fillMaxHeight().padding(bottom = 10.dp))
                // Very large text can still outgrow this side, so it scrolls instead of being squashed.
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.Center) {
                    Row(Modifier.fillMaxWidth().then(pull), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (flat) Close()
                        Name()
                        LikeKey(track, 46.dp)
                        if (flat) More()
                    }
                    Tape(Modifier.padding(top = 10.dp))
                    if (flat) Flat() else Buttons()
                    Tabs()
                }
            }
        } else Column(page) {
            Header()
            Face(Modifier.fillMaxWidth().weight(1f))
            Row(Modifier.fillMaxWidth().padding(top = if (brief) 10.dp else 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Name()
                if (brief) { Play(50.dp); Forward(track, now.durationMs, Modifier.size(46.dp)) } else LikeKey(track, 50.dp)
            }
            if (!brief) {
                Tape(Modifier.padding(top = if (short) 8.dp else 14.dp))
                if (flat) Flat() else Buttons()
            }
            Tabs()
        }
    }
}

@Composable
private fun Back(track: Track, modifier: Modifier) {
    val player = LocalShell.current.player
    if (track.isEpisode) Key("Back 15 seconds", modifier, onClick = { player.seek((player.lyricPosition() - 15000L).coerceAtLeast(0)) }) { Text("−15s", style = Type.Figure, maxLines = 1) }
    else IconKey(R.drawable.ic_skip_previous, "Previous", modifier, glyph = 30.dp) { player.previous() }
}

@Composable
private fun Forward(track: Track, length: Long, modifier: Modifier) {
    val player = LocalShell.current.player
    if (track.isEpisode) Key("Forward 30 seconds", modifier, onClick = { player.seek((player.lyricPosition() + 30000L).coerceAtMost(length.takeIf { it > 0 } ?: Long.MAX_VALUE)) }) { Text("+30s", style = Type.Figure, maxLines = 1) }
    else IconKey(R.drawable.ic_skip_next, "Next", modifier, glyph = 30.dp) { player.next() }
}

@Composable
private fun Repeat(mode: Int, modifier: Modifier) {
    val player = LocalShell.current.player
    IconKey(
        if (mode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat, "Repeat",
        modifier.semantics { stateDescription = when (mode) { Player.REPEAT_MODE_ONE -> "One song"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" } },
        mode != Player.REPEAT_MODE_OFF,
    ) { player.cycleRepeat() }
}

/** For labels that share a fixed width. They still grow with the text size, but only so far. */
@Composable
private fun TextStyle.upTo(scale: Float) = copy(fontSize = fontSize * (scale / androidx.compose.ui.platform.LocalDensity.current.fontScale).coerceAtMost(1f))

@Composable
private fun RowScope.DeckTab(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.4f, 700f), label = "press")
    val lit by animateFloatAsState(if (on) 1f else 0f, spring(.7f, 400f), label = "lit")
    Click(held)
    Column(
        Modifier.weight(1f).height(54.dp).drawBehind { if (lit > .01f) keycap(0f, Corner.Key.toPx(), on = lit, area = Rect(center - Offset(size.width / 2, size.height / 2) * (.8f + .2f * lit), Size(size.width, size.height) * (.8f + .2f * lit))) }
            .selectable(on, touch, null, role = Role.Button, onClick = onClick).graphicsLayer { val s = 1 - press * .1f; scaleX = s; scaleY = s },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Glyph(icon, tint = lerp(Ink.Soft, Ink.Needle, lit.coerceIn(0f, 1f)), size = 21.dp)
        Text(label, Modifier.padding(top = 3.dp), if (on) Ink.Text else Ink.Soft, style = Type.Nav.upTo(1.15f), maxLines = 1, softWrap = false)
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
                drawRect(heat(.35f + .65f * (i % 5) / 4f), center + Offset(cos(a) * far - s / 2, sin(a) * far - s / 2), Size(s, s))
            }
        }
    }
}

enum class Visual(val label: String) { Record("Record"), Dots("Dots"), Cover("Cover"), Chrome("Chrome"), Beams("Beams"), Steps("Steps"), CD("Picture CD"), Bloom("Bloom") }
val visuals = Visual.entries.filter { it != Visual.Chrome || canShade }

// A new install starts on the last visual, even on phones without the Chrome shader.
fun visualIndex(saved: Int) = Math.floorMod(saved, visuals.size)

/** The picture on the glass. Tap or swipe to change what it shows. */
@Composable
private fun Screen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val track = now.track ?: return
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    // A film takes over the glass when the album has one. A tap puts the visual you chose back, until the next album.
    val film = rememberFilm(null, null, track)
    var aside by remember { mutableStateOf<String?>(null) }
    val picked = visuals[visualIndex(settings.visual)]
    val filling = film != null && settings.filmsFill && aside != film && picked != Visual.Cover
    val chosen = if (filling) Visual.Cover else picked
    val meter = rememberMeter(now.playing)
    val tape = shell.player.tape.watch(shell.player.tape.value)
    val position = shell.player.position.watch(0L)
    val at = if (now.durationMs > 0) (position / now.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val view = LocalView.current
    fun change(by: Int) { if (film != null) aside = film; if (!filling) prefs.update { it.copy(visual = visualIndex(it.visual + by)) } }
    // Says what it's called when it changes, then gets out of the way.
    var named by remember { mutableStateOf(false) }
    val last = remember { mutableStateOf(chosen) }
    LaunchedEffect(chosen) { if (last.value != chosen) { last.value = chosen; named = true; delay(1400); named = false } }

    Box(
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Change visual") { change(1) }.pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (abs(moved) > 56.dp.toPx()) { view.tick(HapticFeedbackConstants.VIRTUAL_KEY); if (moved < 0) shell.player.next() else shell.player.previous() } }) { _, x -> moved += x }
        },
    ) {
        AnimatedContent(chosen, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(250)) }, label = "visual") { visual ->
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                val cols = 60; val rows = (cols * (maxHeight / maxWidth)).toInt().coerceIn(20, 110)
                when (visual) {
                    Visual.Bloom -> {
                        val side = minOf(maxWidth, maxHeight) * .8f
                        val tint by animateColorAsState(rememberTint(track.art)?.let { Color(it) } ?: Ink.Needle, tween(800), label = "halo")
                        Box(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                meter.frame
                                drawRect(Ink.Glass)
                                val t = meter.time * .35f
                                for (i in 0..2) {
                                    val phase = t + i * 2.0944f
                                    val spot = center + Offset(cos(phase) * size.width * .38f, sin(phase) * size.height * .38f)
                                    val light = lerp(tint, Ink.Glow, i * .13f)
                                    drawRect(Brush.radialGradient(listOf(light.copy(alpha = .55f + meter.level.coerceIn(0f, 1f) * .3f), Color.Transparent), spot, size.maxDimension * .64f))
                                }
                            }
                            Box(Modifier.size(side).graphicsLayer {
                                meter.frame
                                val t = meter.time * .6f
                                rotationY = sin(t) * 9f
                                rotationX = cos(t * .67f) * 6f
                                translationY = sin(t * .8f) * size.height * .025f
                                cameraDistance = 18f * density
                                scaleX = 1f + meter.level * .04f
                                scaleY = scaleX
                                shadowElevation = 16.dp.toPx()
                                shape = RoundedCornerShape(18.dp)
                                clip = true
                            }) {
                                MovingArt(track.art, film, Modifier.fillMaxSize(), now.playing)
                                Canvas(Modifier.fillMaxSize()) {
                                    meter.frame
                                    val x = (.5f + sin(meter.time * .42f) * .95f) * size.width
                                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = .15f), Color.Transparent),
                                        Offset(x - size.width * .32f, 0f), Offset(x + size.width * .24f, size.height * .24f)))
                                }
                            }
                        }
                    }
                    Visual.CD -> {
                        val tint by animateColorAsState(rememberTint(track.art)?.let { Color(it) } ?: Ink.Needle, label = "tray")
                        Canvas(Modifier.fillMaxSize()) {
                            meter.frame
                            drawRect(Brush.radialGradient(listOf(tint, Ink.Glass), center, size.maxDimension * .71f))
                            // The spectrum wraps round the platter in two mirrored arcs.
                            val r = size.minDimension * .43f
                            for (i in 0 until 120) rotate(i * 3f) {
                                val band = meter.bands[abs(i % 60 - 30) * (meter.bands.size - 1) / 30]
                                val h = r * (.02f + .11f * band)
                                drawLine(if (i < at * 120) Ink.skin.spectrum[3] else Color.White.copy(alpha = .44f),
                                    Offset(center.x, center.y - r), Offset(center.x, center.y - r - h), 1.5.dp.toPx())
                            }
                        }
                        Disc(track.art, Modifier.size(minOf(maxWidth, maxHeight) * .81f), film, now.playing) { meter.frame; meter.time * 26f }
                    }
                    Visual.Dots -> {
                        val dots = rememberDots(track.art, cols, rows)
                        if (dots == null) DotPicture(null, cols, rows, Modifier.fillMaxSize())
                        else Canvas(Modifier.fillMaxSize()) { meter.frame; lit(dots, meter.bands, meter.time) }
                    }
                    Visual.Cover -> {
                        // Arrives as dots, then comes into focus.
                        val dots = rememberDots(track.art, cols, rows)
                        val focus = remember(track.id) { Animatable(0f) }
                        // A cover that's slow or missing mustn't leave the glass dark, least of all with a film behind it.
                        LaunchedEffect(track.id, dots != null) { if (dots == null) delay(700); focus.animateTo(1f, tween(1100, 350)) }
                        MovingArt(track.art, film, Modifier.fillMaxSize().graphicsLayer {
                            meter.frame
                            // A cover without a film of its own drifts slowly instead.
                            val t = meter.time * .11f
                            val s = (if (film != null) 1f else 1.07f + .05f * sin(t)) + meter.level * .03f; scaleX = s; scaleY = s
                            if (film == null) { translationX = cos(t * .7f) * size.width * .02f; translationY = sin(t * .9f) * size.height * .02f }
                        }, now.playing)
                        Canvas(Modifier.fillMaxSize()) {
                            val f = focus.value
                            if (f < 1f) { drawRect(Ink.Glass.copy(alpha = 1f - f)); if (dots != null) lit(dots, fade = 1f - f) }
                        }
                    }
                    Visual.Chrome -> Chrome(meter, Modifier.fillMaxSize()) { 1.45f }
                    Visual.Beams -> { val beams = remember { Beams() }; Canvas(Modifier.fillMaxSize()) { meter.frame; beams.draw(this, meter) } }
                    Visual.Record -> Turntable(track.art, meter, tape, at, now.playing, Modifier.fillMaxSize())
                    Visual.Steps -> { val steps = remember { Steps() }; Canvas(Modifier.fillMaxSize()) { meter.frame; steps.step(meter); phase(steps, tape, at) } }
                }
            }
        }
        AnimatedVisibility(named, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), enter = fadeIn(tween(120)) + scaleIn(spring(.5f, 500f), .8f), exit = fadeOut(tween(400))) {
            Row(Modifier.clip(RoundedCornerShape(Corner.Key)).background(Color(0xE6060707)).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Text(chosen.label, Modifier.padding(end = 6.dp), Color.White, style = Type.Tab)
                visuals.forEach { v -> Canvas(Modifier.size(6.dp)) { drawRect(if (v == chosen) Ink.Needle else Color.White.copy(alpha = .3f)) } }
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
    val length by rememberUpdatedState(now.durationMs)
    LaunchedEffect(now.track?.id) { held = null }
    val at = held ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    val grip by animateFloatAsState(if (held != null) 1f else 0f, spring(.5f, 500f), label = "grip")
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().well().padding(horizontal = 14.dp, vertical = 6.dp).height(38.dp).semantics {
                contentDescription = "Seek"
                stateDescription = "${clock(position)} of ${clock(duration)}"
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                setProgress { if (length > 0) shell.player.seek((it * length).toLong()); length > 0 }
            }.pointerInput(Unit) { detectTapGestures { if (length > 0) { view.tick(); shell.player.seek((it.x / size.width * length).toLong()) } } }.pointerInput(now.track?.id) {
                detectHorizontalDragGestures(
                    onDragStart = { view.tick(); held = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { held?.let { h -> if (length > 0) shell.player.seek((h * length).toLong()) }; held = null }, onDragCancel = { held = null },
                ) { change, _ -> held = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        ) {
            // What you've heard, over a ruler with a mark every five seconds and a long one every half minute.
            val n = TAPE; val w = size.width / n; val under = size.height - 11.dp.toPx(); val mid = under / 2 + 2.dp.toPx(); val hair = 1.dp.toPx()
            val peak = tape.max().coerceAtLeast(.15f)
            for (i in 0 until n) {
                val v = tape[i]
                val near = (1f - abs((i + .5f) / n - at) * 9f).coerceIn(0f, 1f) * grip
                val h = (if (v > 0) (mid * .82f * (v / peak) * (v / peak)).coerceAtLeast(1.5.dp.toPx()) else hair * .6f) + near * 5.dp.toPx()
                val x = (i + .5f) * w
                drawLine(if (i + .5f < at * n) Ink.Text else Ink.Faint.copy(alpha = .6f), Offset(x, mid - h), Offset(x, mid + h), w * .5f)
            }
            val unit = if (duration > 20 * 60_000) 60_000f else 5_000f
            val marks = (duration / unit).toInt()
            for (i in 0..marks) {
                val x = i * unit / duration * size.width; val major = i % 6 == 0
                drawLine(if (x <= at * size.width) Ink.Needle else Ink.Faint.copy(alpha = if (major) .9f else .5f), Offset(x, size.height), Offset(x, size.height - (if (major) 9.dp else 5.dp).toPx()), hair)
            }
            val x = (size.width * at).coerceIn(hair, size.width - hair); val head = (4 + 1.5f * grip).dp.toPx()
            drawLine(Ink.Needle, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            drawPath(Path().apply { moveTo(x - head, 0f); lineTo(x + head, 0f); lineTo(x + head, head * .9f); lineTo(x, head * 2f); lineTo(x - head, head * .9f); close() }, Ink.Needle)
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(digits((at * duration).toLong()), color = Ink.Text, style = Type.Lit)
            Text(if (now.durationMs > 0) digits(now.durationMs) else "", color = Ink.Soft, style = Type.Lit)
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
    val groove = textColor.copy(alpha = .1f)
    // Ten labels share the width, so these grow less than other text does.
    val small = Type.Nav.upTo(1.1f)
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            EqBands.forEachIndexed { i, centre ->
                val hz = s.tuning[i]?.hz?.toFloat() ?: centre
                val gain = s.eq.getOrElse(i) { 0f }
                val shown by animateFloatAsState(gain, spring(.65f, 500f), label = "gain")
                val current by rememberUpdatedState(gain)
                val name = if (hz >= 1000) "${"%.1f".format(java.util.Locale.ROOT, hz / 1000).removeSuffix(".0")}k" else "${hz.toInt()}"
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(
                        Modifier.weight(1f).fillMaxWidth().semantics {
                            contentDescription = "${hz.toInt()} hertz"
                            stateDescription = "%+.0f decibels".format(gain)
                            progressBarRangeInfo = ProgressBarRangeInfo(gain, -EQ_RANGE..EQ_RANGE)
                            setProgress { v -> prefs.update { p -> p.copy(eqOn = true, eq = p.eq.mapIndexed { j, g -> if (j == i) v.coerceIn(-EQ_RANGE, EQ_RANGE) else g }) }; true }
                        }.pointerInput(i) {
                            var spot = 0f
                            detectVerticalDragGestures(onDragStart = { spot = current }) { change, y ->
                                change.consume()
                                val before = spot
                                spot = (spot - y / (size.height - 26.dp.toPx()).coerceAtLeast(1f) * EQ_RANGE * 2).coerceIn(-EQ_RANGE, EQ_RANGE)
                                // It catches in the middle, the way a real fader does.
                                val v = if (abs(spot) < .8f) 0f else spot
                                if ((before > 0) != (spot > 0)) view.tick()
                                prefs.update { p -> p.copy(eqOn = true, eq = p.eq.mapIndexed { j, g -> if (j == i) v else g }) }
                            }
                        }.pointerInput(i) { detectTapGestures(onDoubleTap = { prefs.update { p -> p.copy(eq = p.eq.mapIndexed { j, g -> if (j == i) 0f else g }) } }) },
                    ) {
                        meter.frame
                        val cap = Size((size.width * .8f).coerceAtMost(30.dp.toPx()), 22.dp.toPx())
                        val run = size.height - cap.height; val x = size.width / 2; val slot = 6.dp.toPx(); val r = CornerRadius.Zero
                        // Each slot shows its own part of the music, so you can see what you're changing.
                        drawRoundRect(groove, Offset(x - slot / 2, cap.height / 2), Size(slot, run), r)
                        val v = maxOf(meter.bands[i * 24 / 10], meter.bands[(i * 24 / 10 + 1).coerceAtMost(23)])
                        if (v > .02f) drawRoundRect(Brush.verticalGradient(Ink.skin.spectrum.reversed(), cap.height / 2, cap.height / 2 + run), Offset(x - slot / 2, cap.height / 2 + run * (1 - v)), Size(slot, run * v), r, alpha = .85f)
                        val y = run * (.5f - shown / (EQ_RANGE * 2))
                        val area = Rect(Offset(x - cap.width / 2, y), cap)
                        keycap(0f, 3.dp.toPx(), on = lit * .6f, area = area)
                        drawLine(lerp(Ink.Faint, Ink.Needle, lit), Offset(area.left + 7.dp.toPx(), area.center.y), Offset(area.right - 7.dp.toPx(), area.center.y), 2.dp.toPx())
                    }
                    Text(name, Modifier.padding(top = 6.dp), softColor, style = small, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(7.dp)) {
            Key("Equaliser", Modifier.size(62.dp, 46.dp).semantics { stateDescription = if (s.eqOn) "On" else "Off" }, s.eqOn, onClick = { prefs.update { it.copy(eqOn = !it.eqOn) } }) { Text(if (s.eqOn) "On" else "Off", Modifier.padding(bottom = 5.dp), LocalContentColor.current, style = Type.Tab) }
            EqPresets.forEach { (name, values) ->
                Key(name, Modifier.height(46.dp), s.eqOn && s.tuning.isEmpty() && s.eq == values, onClick = { prefs.update { it.copy(eqOn = true, eq = values, tuning = emptyMap()) } }) { Text(name, Modifier.padding(start = 15.dp, end = 15.dp, bottom = 5.dp), LocalContentColor.current, style = Type.Tab, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun Lyrics() {
    val shell = LocalShell.current
    val track = shell.player.now.watch(shell.player.now.value).track ?: return
    val settings = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
    if (!settings.lyrics) return Notice("Lyrics are off", "Looking up lyrics sends the song's title and artist to your selected libraries.", action = "Turn on") { shell.graph.prefs.update { it.copy(lyrics = true) } }
    if (settings.lyricLibraries.isEmpty()) return Notice("No libraries selected", "Choose at least one lyrics library.", action = "Choose libraries") { shell.go(SourcesRoute) }
    val key = "lyrics:${track.id}:${settings.lyricLibraries.sorted()}"
    val load = load(key) { java.util.Optional.ofNullable(shell.graph.lyrics.find(track, settings.lyricLibraries)) }
    val lyrics = load.value?.orElse(null)
    when {
        load is Load.Busy -> Text("Finding lyrics", Modifier.padding(Gutter), Ink.GlowSoft, style = Type.Lyric)
        load is Load.Failed -> Notice("Couldn't load lyrics", load.message, action = "Try again") { shell.reload(key) }
        lyrics == null -> Notice("No lyrics for this one", "Try another library in YouTube Music settings.")
        lyrics.instrumental && !lyrics.synced && lyrics.plain == null -> Notice("This one is instrumental", "The library lists no words for this recording.")
        lyrics.synced -> {
            var offset by remember(track.id) { mutableStateOf(0L) }
            LaunchedEffect(track.id) { offset = shell.library.dao.lyrics(track.id)?.offsetMs ?: 0L }
            val playing = shell.player.now.watch(shell.player.now.value).playing
            var clock by remember(track.id) { mutableStateOf(shell.player.position.value) }
            val position = shell.player.position.watch(0L)
            LaunchedEffect(track.id, playing, lyrics.wordSync) {
                while (playing && lyrics.wordSync) {
                    clock = shell.player.lyricPosition()
                    delay(50)
                }
            }
            val at = (if (playing && lyrics.wordSync) clock else position) + offset
            val current = Lrc.lineAt(lyrics.lines, at)
            val latin = romanised(settings.latinLyrics, lyrics, settings.readingMode) { lyrics.lines.map { it.text } }
            val list = rememberLazyListState()
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (android.os.Build.VERSION.SDK_INT >= 29) Text("Latin", Modifier.clickable {
                        shell.graph.prefs.update { it.copy(latinLyrics = !it.latinLyrics) }
                    }.padding(10.dp), if (settings.latinLyrics) Ink.Glow else Ink.GlowSoft, style = Type.Figure)
                    Text(lyrics.provider, Modifier.weight(1f), Ink.GlowSoft, style = Type.Figure, maxLines = 1)
                    fun shift(value: Long) {
                        val amount = value.coerceIn(-10000L, 10000L)
                        offset = amount
                        shell.act { shell.library.dao.shiftLyrics(track.id, amount) }
                    }
                    Text("−", Modifier.clickable(onClickLabel = "Delay lyrics by 100 milliseconds") { shift(offset - 100) }.padding(12.dp), Ink.Glow, style = Type.Lit)
                    Text("${offset} ms", Modifier.clickable(onClickLabel = "Reset timing") { shift(0) }.padding(8.dp), Ink.GlowSoft, style = Type.Figure)
                    Text("+", Modifier.clickable(onClickLabel = "Advance lyrics by 100 milliseconds") { shift(offset + 100) }.padding(12.dp), Ink.Glow, style = Type.Lit)
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Follow the song, but leave the list alone while someone is reading ahead.
                    LaunchedEffect(current) { if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current) }
                    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 20.dp, end = 20.dp, top = maxHeight * .32f, bottom = maxHeight * .6f)) {
                        items(lyrics.lines.size) { i ->
                            val line = lyrics.lines[i]
                            val color by animateColorAsState(if (i == current) Ink.Glow else Ink.Glow.copy(alpha = if (i < current) .3f else .46f), tween(260), label = "line")
                            val size by animateFloatAsState(if (i == current) 1f else .93f, spring(.6f, 300f), label = "size")
                            val words = buildAnnotatedString {
                                if (i != current || line.cues.isEmpty()) append(line.text.ifEmpty { " " })
                                else for (cue in line.cues) {
                                    val shade = if (cue.atMs > at) Ink.Glow.copy(alpha = .38f)
                                        else if (cue.endMs != null && at >= cue.endMs) Ink.Glow.copy(alpha = .8f)
                                        else Ink.Glow
                                    withStyle(SpanStyle(color = shade)) { append(cue.text) }
                                }
                            }
                            Column {
                            Text(words, Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { shell.player.seek((line.atMs - offset).coerceAtLeast(0)) }.graphicsLayer { transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f); scaleX = size; scaleY = size }.padding(vertical = 8.dp), color, style = Type.Lyric)
                            latin.getOrNull(i)?.let { text ->
                                Text(text, Modifier.fillMaxWidth().clickable { shell.player.seek((line.atMs - offset).coerceAtLeast(0)) }
                                    .padding(bottom = 10.dp), color, style = Type.Lit)
                            }
                            }
                        }
                    }
                }
            }
        }
        else -> {
            val lines = remember(lyrics) { lyrics.plain.orEmpty().lines() }
            val latin = romanised(settings.latinLyrics, lyrics, settings.readingMode) { lines }
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                items(lines.size) { i ->
                    Text(lines[i], color = Ink.Glow, style = Type.Lit.copy(lineHeight = Type.Lit.lineHeight * 1.25f))
                    latin.getOrNull(i)?.let { Text(it, Modifier.padding(bottom = 8.dp), Ink.GlowSoft, style = Type.Lit) }
                }
            }
        }
    }
}

@Composable
private fun Queue() {
    val shell = LocalShell.current
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val pins = shell.player.pins.watch(shell.player.pins.value)
    val reasons=shell.player.pickReasons.watch(emptyMap())
    var chooseSource by remember { mutableStateOf(false) }
    val undo = shell.player.canUndo.watch(false)
    val now = shell.player.now.watch(shell.player.now.value)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
            Text("${now.index + 1}${if (narrow) "/" else " of "}${queue.size}", Modifier.weight(1f), Ink.GlowSoft, style = Type.Lit.upTo(1.2f), maxLines = 1)
            val upcoming = now.index < queue.lastIndex
            Box {
                IconButton(R.drawable.ic_refresh_stats,"Choose how to replace unpinned songs",tint=Ink.Glow,size=20.dp,enabled=upcoming) {
                    chooseSource=true
                }
                androidx.compose.material3.DropdownMenu(expanded=chooseSource,onDismissRequest={chooseSource=false}) {
                    app.stratos.play.QueueSource.entries.forEach { source ->
                        androidx.compose.material3.DropdownMenuItem(text={Text(source.label)},onClick={
                            chooseSource=false
                            shell.act { shell.player.refreshUpcoming(source) }
                        })
                    }
                }
            }
            IconButton(R.drawable.ic_undo, "Undo queue change", tint = Ink.Glow, size = 20.dp, enabled = undo) { shell.player.undoQueueEdit() }
            IconButton(R.drawable.ic_shuffle, "Reshuffle unpinned songs", tint = Ink.Glow, size = 22.dp, enabled = upcoming) { shell.player.reshuffle() }
            Text("Clear", Modifier.clickable(enabled = upcoming, role = Role.Button, onClickLabel = "Clear upcoming songs") {
                shell.player.clearUpcoming()
            }.padding(12.dp), if (upcoming) Ink.Glow else Ink.GlowSoft, style = Type.Figure.upTo(1.2f), maxLines = 1)
        }
        val settings = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
        val after = app.stratos.play.QueueOrder.afterGroup(queue, now.index, shell.player.links)
        if (after > now.index + 1 && after < queue.size) Text("Skip linked group · Next: ${queue[after].title}",
            Modifier.fillMaxWidth().clickable { shell.player.skipGroup() }.padding(Gutter), Ink.Glow, style = Type.Figure, maxLines = 1)
        val rows = rememberLazyListState((now.index - 1).coerceAtLeast(0))
        LazyColumn(Modifier.weight(1f), rows, PaddingValues(bottom = 10.dp)) {
            // Rows are keyed by position, so a drag keeps hold of its row while songs move through it.
            items(queue.size) { i ->
                val track = queue[i]
                TrackRow(track, showArt = false, number = i + 1, playing = i == now.index,
                    detail=reasons[track.id]?.let { "${track.artist} · $it" },trailing = {
                    if (i > now.index) {
                        val pinned = i in pins
                        IconButton(if (pinned) R.drawable.ic_pin_fill else R.drawable.ic_pin,
                            if (pinned) "Unpin ${track.title}" else "Pin ${track.title}",
                            Modifier.size(38.dp, 48.dp), if (pinned) Ink.Glow else softColor, 18.dp) { shell.player.togglePin(i) }
                    }
                    IconButton(R.drawable.ic_close, "Remove ${track.title}", Modifier.size(38.dp, 48.dp), softColor, 17.dp) { shell.player.remove(i) }
                    Box(
                        Modifier.size(38.dp, 48.dp).pointerInput(i) {
                            var from = i
                            var moved = 0f
                            // Large text makes rows taller, so the finger is matched to what's on screen.
                            val row = (rows.layoutInfo.visibleItemsInfo.find { it.index == i }?.size ?: 64.dp.roundToPx()).toFloat()
                            detectVerticalDragGestures(onDragStart = { from = i; moved = 0f },
                                onDragCancel = shell.player::endDrag, onDragEnd = shell.player::endDrag) { change, y ->
                                change.consume()
                                moved += y
                                val step = if (moved > row / 2) 1 else if (moved < -row / 2) -1 else 0
                                if (step != 0 && from + step in shell.player.queue.value.indices) { shell.player.move(from, from + step, drag = true); from += step; moved -= step * row }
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
