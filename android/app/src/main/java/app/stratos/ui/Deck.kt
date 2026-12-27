package app.stratos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.stratos.R
import app.stratos.play.EQ_RANGE
import app.stratos.play.EqBands
import app.stratos.play.EqPresets
import app.stratos.play.TAPE
import app.stratos.source.Lrc
import android.view.HapticFeedbackConstants
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The display across the top of every screen. Pull it down, or tap it, for the whole deck. */
@Composable
fun Strip(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    val track = now.track
    Row(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(62.dp), Arrangement.spacedBy(6.dp)) {
        Glass(
            Modifier.weight(1f).fillMaxHeight()
                .pointerInput(track != null) { if (track != null) detectVerticalDragGestures { change, y -> if (y > 6) { change.consume(); shell.panel = Panel.None; shell.playerOpen = true } } }
                .clickable(enabled = track != null, onClickLabel = "Open player") { shell.panel = Panel.None; shell.playerOpen = true },
            align = Alignment.CenterStart,
        ) {
            if (track == null) Column(Modifier.padding(horizontal = 14.dp)) {
                Text("STRATOS", style = Type.dots(25), color = Ink.Glow, maxLines = 1)
                Text("Pick something to play", color = Ink.GlowSoft, style = Type.Figure, maxLines = 1)
            } else Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(position), color = Ink.Glow, style = Type.dots(31), maxLines = 1, softWrap = false)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE), Ink.Glow, style = Type.Mono, maxLines = 1)
                    Text(track.artist, color = Ink.GlowSoft, style = Type.Figure, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                MeterBars(now.playing, Modifier.size(58.dp, 34.dp), 8, 7)
            }
        }
        if (track != null) IconKey(R.drawable.ic_skip_next, "Next", Modifier.size(50.dp, 62.dp), glyph = 25.dp) { shell.player.next() }
    }
}

/** Four mode keys around the wheel. */
@Composable
fun Dock(current: Int, tabs: List<Pair<String, Int>>, onSelect: (Int) -> Unit) {
    val shell = LocalShell.current
    Box(
        Modifier.fillMaxWidth().drawBehind {
            // A raised lip where the control panel meets the body.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = if (Ink.skin.light) .16f else .42f)), startY = -10.dp.toPx(), endY = 0f), Offset(0f, -10.dp.toPx()), Size(size.width, 10.dp.toPx()))
            drawRect(Brush.verticalGradient(listOf(lerp(Ink.skin.bottom, Color.White, if (Ink.skin.light) .3f else .08f), Ink.skin.bottom)), size = Size(size.width, size.height + 60.dp.toPx()))
            drawLine(Color.White.copy(alpha = if (Ink.skin.light) .85f else .2f), Offset.Zero, Offset(size.width, 0f), 1.2.dp.toPx())
        }.padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(80.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            tabs.forEachIndexed { i, (label, icon) ->
                if (i == 2) Wheel(Modifier.size(88.dp), compact = true)
                val on = i == current
                Key(label, Modifier.weight(1f).height(62.dp).semantics { stateDescription = if (on) "Selected" else "" }, on, role = Role.Tab, onClick = { onSelect(i) }) {
                    Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Glyph(icon, tint = if (on) Ink.Text else Ink.Soft, size = 22.dp)
                        Text(label, Modifier.padding(top = 2.dp), if (on) Ink.Text else Ink.Soft, style = Type.Nav, maxLines = 1)
                    }
                }
            }
        }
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
    val push by animateFloatAsState(if (pressed) 1f else 0f, spring(.5f, 900f), label = "push")
    // A turn belongs to the song it started on. If that song ends mid-turn, let go.
    LaunchedEffect(now.track?.id) { held = null; pressed = false }
    val length by rememberUpdatedState(now.durationMs.toFloat())
    val start by rememberUpdatedState(position.toFloat())
    val at = held ?: position.toFloat()
    val angle by animateFloatAsState(at / TURN_MS * 360f, if (held != null) tween(0) else tween(260, easing = androidx.compose.animation.core.LinearEasing), label = "turn")
    val done = if (now.durationMs > 0) (at / now.durationMs).coerceIn(0f, 1f) else 0f
    val core = if (compact) .56f else .44f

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
                if (inside) { pressed = true; view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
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
                        if (tick > PI / 12) { tick = 0f; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    }
                    last = change.position
                    change.consume()
                }
                pressed = false
            }
        },
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val hair = 1.dp.toPx()
            val light = Ink.skin.light
            val ring = r * if (compact) .97f else .85f
            // Progress lamps around the outside
            val lamps = if (compact) 0 else 60
            for (i in 0 until lamps) {
                val a = (i / lamps.toFloat() * 2 * PI - PI / 2).toFloat()
                val spot = center + Offset(cos(a), sin(a)) * (r * .945f)
                val head = now.durationMs > 0 && i == (done * lamps).toInt().coerceAtMost(lamps - 1)
                val on = i / lamps.toFloat() < done && now.durationMs > 0
                if (head) lamp(spot, 1f, 2.8.dp.toPx())
                else drawCircle(if (on) Ink.Text else lerp(Ink.skin.bottom, if (light) Color.Black else Color.White, if (light) .2f else .12f), (if (on) 1.8.dp else 1.5.dp).toPx(), spot)
            }
            // Socket, then the metal rim
            drawCircle(Color.White.copy(alpha = if (light) .8f else .14f), ring, center + Offset(0f, hair * 1.4f))
            drawCircle(lerp(Ink.skin.bottom, Color.Black, if (light) .5f else .8f), ring)
            for (i in 4 downTo 1) drawCircle(Color.Black.copy(alpha = .07f), ring * .97f + i * hair, center + Offset(0f, i * hair * 1.2f))
            val metal = ring * .955f
            val a = Ink.skin.keyTop; val b = lerp(Ink.skin.keyBottom, Color.Black, if (light) .2f else .3f)
            drawCircle(Brush.sweepGradient(0f to b, .11f to a, .2f to b, .36f to a, .5f to b, .62f to a, .72f to b, .87f to a, 1f to b, center = center), metal)
            for (i in 1..5) drawCircle(Color.Black.copy(alpha = .05f), metal * (.5f + i * .09f), style = Stroke(hair * .7f))
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (light) .95f else .4f), Color.Black.copy(alpha = .25f))), metal - hair / 2, style = Stroke(hair * 1.3f))
            rotate(angle) {
                // Knurled edge, and the dimple your finger sits in
                val teeth = if (compact) 48 else 96
                for (i in 0 until teeth) {
                    val t = (i / teeth.toFloat() * 2 * PI).toFloat(); val d = Offset(cos(t), sin(t))
                    drawLine(Color.Black.copy(alpha = .26f), center + d * (metal * .945f), center + d * (metal * .985f), hair)
                }
                val spot = center + Offset(0f, -metal * (core + 1f) / 2f)
                val d = metal * if (compact) .1f else .115f
                drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .5f), Color.Black.copy(alpha = .12f)), spot.y - d, spot.y + d), d, spot)
                drawCircle(Color.White.copy(alpha = if (light) .8f else .3f), d, spot, style = Stroke(hair * .8f))
                if (now.playing || held != null) lamp(spot, 1f, d * .34f)
            }
            // The play key
            val key = metal * core
            drawCircle(lerp(Ink.skin.bottom, Color.Black, .7f), key + hair * 1.6f)
            val lift = hair * 2.4f * (1 - push)
            val top = if (light) Color(0xFF43474A) else lerp(Ink.skin.keyTop, Color.White, .1f); val bottom = if (light) Color(0xFF141617) else lerp(Ink.skin.keyBottom, Color.Black, .35f)
            drawCircle(lerp(bottom, Color.Black, .5f), key)
            drawCircle(Brush.verticalGradient(listOf(top, bottom), center.y - key, center.y + key), key - hair, center - Offset(0f, lift))
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = .42f), Color.Transparent), center.y - key, center.y + key * .2f), key - hair * 1.5f, center - Offset(0f, lift), style = Stroke(hair))
        }
        Glyph(
            if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, Modifier.offset { IntOffset(0, (-2.4.dp.toPx() * (1 - push)).toInt()) },
            Color.White.copy(alpha = if (now.buffering) .45f else 1f), if (compact) 28.dp else 40.dp,
        )
    }
}

@Composable
fun DeckScreen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    BackHandler { if (shell.panel != Panel.None) shell.panel = Panel.None else shell.playerOpen = false }
    val track = now.track
    if (track == null) { LaunchedEffect(Unit) { shell.playerOpen = false }; return }
    val liked = shell.library.likes.watch(emptyList()).any { it.id == track.id }
    val saved = shell.library.downloads.watch(emptyList()).firstOrNull { it.trackId == track.id }?.state

    var drag by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxSize().offset { IntOffset(0, drag.toInt()) }.body().windowInsetsPadding(WindowInsets.safeDrawing)
            // Nothing behind the deck should react to a tap that misses a control.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // It came down from the top, so it goes back up.
        val push = Modifier.pointerInput(Unit) {
            detectVerticalDragGestures(onDragEnd = { if (drag < -110.dp.toPx()) shell.playerOpen = false; drag = 0f }, onDragCancel = { drag = 0f }) { _, y -> drag = (drag + y).coerceAtMost(0f) }
        }
        Row(Modifier.fillMaxWidth().then(push).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconKey(R.drawable.ic_keyboard_arrow_up, "Close player", size = 40.dp) { shell.playerOpen = false }
            Text(track.album ?: track.source, Modifier.weight(1f).padding(horizontal = 6.dp), Ink.Soft, style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconKey(R.drawable.ic_more_vert, "More options", size = 40.dp) { shell.sheet = Sheet.TrackMenu(track) }
        }

        AnimatedContent(shell.panel == Panel.Eq, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) }, label = "front") { eq ->
            if (eq) EqPanel()
            else Glass(Modifier.fillMaxSize(), 14.dp) {
                AnimatedContent(shell.panel, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "glass") { panel ->
                    when (panel) { Panel.Lyrics -> Lyrics(); Panel.Queue -> Queue(); else -> Screen() }
                }
            }
        }

        Tape(Modifier.padding(horizontal = 12.dp).padding(top = 10.dp))

        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp)) {
            val wheel = if (maxWidth < 340.dp) 172.dp else 204.dp
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconKey(R.drawable.ic_skip_previous, "Previous", Modifier.size(72.dp, 66.dp), glyph = 30.dp) { shell.player.previous() }
                    IconKey(R.drawable.ic_shuffle, "Shuffle", Modifier.size(72.dp, 48.dp).semantics { stateDescription = if (now.shuffle) "On" else "Off" }, now.shuffle) { shell.player.toggleShuffle() }
                }
                Wheel(Modifier.size(wheel))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconKey(R.drawable.ic_skip_next, "Next", Modifier.size(72.dp, 66.dp), glyph = 30.dp) { shell.player.next() }
                    IconKey(
                        if (now.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat, "Repeat",
                        Modifier.size(72.dp, 48.dp).semantics { stateDescription = when (now.repeat) { Player.REPEAT_MODE_ONE -> "One song"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" } },
                        now.repeat != Player.REPEAT_MODE_OFF,
                    ) { shell.player.cycleRepeat() }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp), Arrangement.spacedBy(5.dp)) {
            DeckKey(if (liked) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (liked) "Unlike" else "Like", "Like", liked) { shell.act { shell.library.setLiked(track, !liked) } }
            DeckKey(R.drawable.ic_lyrics, "Lyrics", "Lyrics", shell.panel == Panel.Lyrics) { shell.panel = if (shell.panel == Panel.Lyrics) Panel.None else Panel.Lyrics }
            DeckKey(R.drawable.ic_tune, "Equaliser", "EQ", shell.panel == Panel.Eq) { shell.panel = if (shell.panel == Panel.Eq) Panel.None else Panel.Eq }
            DeckKey(R.drawable.ic_queue_music, "Queue", "Queue", shell.panel == Panel.Queue) { shell.panel = if (shell.panel == Panel.Queue) Panel.None else Panel.Queue }
            if (track.canSave && !track.isLocal) DeckKey(if (saved == "done") R.drawable.ic_download_done else R.drawable.ic_download, if (saved == "done") "Saved offline" else "Save offline", "Save", saved == "done") { if (saved == null || saved == "failed") shell.save(listOf(track)) }
            else DeckKey(R.drawable.ic_playlist_add, "Add to playlist", "Add", false) { shell.sheet = Sheet.AddTo(listOf(track)) }
        }
    }
}

@Composable
private fun RowScope.DeckKey(icon: Int, label: String, short: String, on: Boolean, onClick: () -> Unit) = Key(label, Modifier.weight(1f).height(58.dp), on, onClick = onClick) {
    Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Glyph(icon, size = 20.dp)
        Text(short, Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Nav, maxLines = 1)
    }
}

private val visuals = listOf("Dots", "Beams", "Disc", "Steps")

/** The picture on the glass, with the song's name lit across the bottom. Tap to change what it shows. */
@Composable
private fun Screen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val track = now.track ?: return
    val prefs = shell.graph.prefs
    val visual = prefs.settings.watch(prefs.settings.value).visual % visuals.size
    val meter = rememberMeter(now.playing)
    val tape = shell.player.tape.watch(shell.player.tape.value)
    val position = shell.player.position.watch(0L)
    val at = if (now.durationMs > 0) (position / now.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    fun change(by: Int) = prefs.update { it.copy(visual = (it.visual + by + visuals.size) % visuals.size) }

    Column(
        Modifier.fillMaxSize().clickable(onClickLabel = "Change visual") { change(1) }.pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (abs(moved) > 40.dp.toPx()) change(if (moved < 0) 1 else -1) }) { _, x -> moved += x }
        },
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when (visual) {
                0 -> {
                    val cols = 64; val rows = (cols * (maxHeight / maxWidth)).toInt().coerceIn(24, 96)
                    val dots = rememberDots(track.art, cols, rows)
                    if (dots == null) DotPicture(null, cols, rows, Modifier.fillMaxSize())
                    else Canvas(Modifier.fillMaxSize()) { meter.frame; lit(dots, meter.bands, meter.time) }
                }
                1 -> {
                    val beams = remember { Beams() }
                    Canvas(Modifier.fillMaxSize()) { meter.frame; beams.draw(this, meter) }
                }
                2 -> Disc(track.art, Modifier.padding(16.dp).size(minOf(maxWidth, maxHeight) - 32.dp)) { meter.frame; meter.time * 70f }
                else -> {
                    val steps = remember { Steps() }
                    Canvas(Modifier.fillMaxSize()) { meter.frame; steps.step(meter); phase(steps, tape, at) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(track.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE), Ink.Glow, style = Type.dots(29), maxLines = 1)
                Text(track.artist, Modifier.then(if (track.artistId != null) Modifier.clickable(onClickLabel = "Open artist") { shell.go(ArtistRoute(track.artistId)) } else Modifier).padding(top = 3.dp), Ink.GlowSoft, style = Type.Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(start = 12.dp, bottom = 4.dp).semantics { contentDescription = "Showing ${visuals[visual]}" }, Arrangement.spacedBy(5.dp)) {
                visuals.indices.forEach { i -> Canvas(Modifier.size(6.dp)) { drawRect(if (i == visual) Ink.Glow else Ink.Glow.copy(alpha = .25f)) } }
            }
        }
    }
}

/** The song as a strip of tape. Its waveform appears as you hear it, and you can drag along it. */
@Composable
private fun Tape(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    val tape = shell.player.tape.watch(shell.player.tape.value)
    var held by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val length by rememberUpdatedState(duration)
    val at = held ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(clock((at * duration).toLong()), Modifier.width(48.dp), Ink.Text, style = Type.Mono, maxLines = 1)
        Canvas(
            Modifier.weight(1f).height(44.dp).semantics {
                contentDescription = "Seek"
                stateDescription = "${clock(position)} of ${clock(duration)}"
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                setProgress { shell.player.seek((it * duration).toLong()); true }
            }.pointerInput(Unit) { detectTapGestures { shell.player.seek((it.x / size.width * length).toLong()) } }.pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { held = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { held?.let { h -> shell.player.seek((h * length).toLong()) }; held = null }, onDragCancel = { held = null },
                ) { change, _ -> held = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        ) {
            drawWell(6.dp.toPx(), Ink.Well)
            val pad = 7.dp.toPx(); val w = (size.width - pad * 2) / TAPE; val mid = size.height / 2
            val peak = tape.max().coerceAtLeast(.15f)
            for (i in 0 until TAPE) {
                val v = tape[i]
                val x = pad + (i + .5f) * w
                val h = if (v > 0) (size.height * .37f * (v / peak) * (v / peak)).coerceAtLeast(1.5.dp.toPx()) else .8.dp.toPx()
                drawLine(if (v > 0) Ink.Text.copy(alpha = if (i < at * TAPE) 1f else .5f) else Ink.Faint, Offset(x, mid - h), Offset(x, mid + h), w * .62f)
            }
            val x = pad + (size.width - pad * 2) * at
            drawRect(Ink.Needle, Offset(x - 1.dp.toPx(), 3.dp.toPx()), Size(2.dp.toPx(), size.height - 6.dp.toPx()))
            drawRoundRect(Ink.Needle, Offset(x - 4.dp.toPx(), 2.dp.toPx()), Size(8.dp.toPx(), 5.dp.toPx()), CornerRadius(1.dp.toPx()))
        }
        Text(if (now.durationMs > 0) clock(now.durationMs) else "", Modifier.width(48.dp), Ink.Soft, style = Type.Mono, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun EqPanel() {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val meter = rememberMeter(shell.player.now.watch(shell.player.now.value).playing)
    val view = LocalView.current
    Column(Modifier.fillMaxSize()) {
        Glass(Modifier.fillMaxWidth().height(72.dp)) { Canvas(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) { meter.frame; bars(meter.bands, 12, 8) } }
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)) {
            EqBands.forEachIndexed { i, hz ->
                val gain = s.eq.getOrElse(i) { 0f }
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
                                spot = (spot - y / (size.height - 34.dp.toPx()) * EQ_RANGE * 2).coerceIn(-EQ_RANGE, EQ_RANGE)
                                // It catches in the middle, the way a real fader does.
                                val v = if (abs(spot) < .8f) 0f else spot
                                if ((before > 0) != (spot > 0)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                prefs.update { p -> p.copy(eqOn = true, eq = p.eq.mapIndexed { j, g -> if (j == i) v else g }) }
                            }
                        }.pointerInput(i) { detectTapGestures(onDoubleTap = { prefs.update { p -> p.copy(eq = p.eq.mapIndexed { j, g -> if (j == i) 0f else g }) } }) },
                    ) {
                        val cap = Size((size.width * .82f).coerceAtMost(34.dp.toPx()), 30.dp.toPx())
                        val run = size.height - cap.height; val x = size.width / 2
                        for (t in 0..8) { val y = cap.height / 2 + run * t / 8; val wide = if (t == 4) .42f else .28f; drawLine(Ink.Soft.copy(alpha = if (t == 4) 1f else .55f), Offset(x - size.width * wide, y), Offset(x + size.width * wide, y), 1.dp.toPx()) }
                        // Slot
                        drawRoundRect(Color.White.copy(alpha = if (Ink.skin.light) .7f else .12f), Offset(x - 2.dp.toPx(), cap.height / 2 + 1.5.dp.toPx()), Size(5.dp.toPx(), run), CornerRadius(3.dp.toPx()))
                        drawRoundRect(Color(0xFF0B0C0D), Offset(x - 2.5.dp.toPx(), cap.height / 2), Size(5.dp.toPx(), run), CornerRadius(3.dp.toPx()))
                        val y = run * (.5f - gain / (EQ_RANGE * 2)); val zero = size.height / 2; val centre = y + cap.height / 2
                        if (s.eqOn) drawLine(Ink.Needle, Offset(x, zero), Offset(x, centre), 2.dp.toPx())
                        // Cap
                        val o = Offset(x - cap.width / 2, y); val r = CornerRadius(3.5.dp.toPx())
                        shadow(Rect(o, cap), 3.dp.toPx(), 4.dp.toPx(), 3.dp.toPx(), .4f)
                        drawRoundRect(Brush.verticalGradient(0f to Ink.skin.keyTop, .46f to Ink.skin.keyBottom, .5f to lerp(Ink.skin.keyBottom, Color.Black, .35f), .54f to lerp(Ink.skin.keyTop, Color.Black, .1f), 1f to Ink.skin.keyBottom, startY = y, endY = y + cap.height), o, cap, r)
                        drawRoundRect(Color.White.copy(alpha = if (Ink.skin.light) .9f else .3f), o + Offset(.5f, .5f), Size(cap.width - 1, cap.height - 1), r, Stroke(1.dp.toPx() * .8f))
                        drawLine(if (s.eqOn) Ink.Needle else Ink.Faint, Offset(o.x + 4.dp.toPx(), centre), Offset(o.x + cap.width - 4.dp.toPx(), centre), 2.dp.toPx())
                    }
                    Text(name, Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Figure, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(5.dp)) {
            Key("Equaliser", Modifier.size(58.dp, 44.dp).semantics { stateDescription = if (s.eqOn) "On" else "Off" }, s.eqOn, onClick = { prefs.update { it.copy(eqOn = !it.eqOn) } }) { Text(if (s.eqOn) "On" else "Off", Modifier.padding(top = 8.dp), style = Type.Button) }
            EqPresets.forEach { (name, values) ->
                Key(name, Modifier.height(44.dp), s.eqOn && s.eq == values, onClick = { prefs.update { it.copy(eqOn = true, eq = values) } }) { Text(name, Modifier.padding(top = 8.dp, start = 13.dp, end = 13.dp), style = Type.Button, maxLines = 1) }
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
                LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = 16.dp, end = 16.dp, top = maxHeight * .32f, bottom = maxHeight * .6f)) {
                    items(lyrics.lines.size) { i ->
                        val line = lyrics.lines[i]
                        val color by animateColorAsState(if (i == current) Ink.Glow else Ink.Glow.copy(alpha = if (i < current) .3f else .48f), tween(200), label = "line")
                        Text(line.text.ifEmpty { " " }, Modifier.fillMaxWidth().clickable { shell.player.seek(line.atMs) }.padding(vertical = 7.dp), color, style = Type.Lyric)
                    }
                }
            }
        }
        else -> LazyColumn(contentPadding = PaddingValues(16.dp)) { item { Text(lyrics.plain.orEmpty(), color = Ink.Glow, style = Type.Mono.copy(lineHeight = Type.Mono.lineHeight * 1.25f)) } }
    }
}

@Composable
private fun Queue() {
    val shell = LocalShell.current
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val now = shell.player.now.watch(shell.player.now.value)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${now.index + 1} of ${queue.size}", Modifier.weight(1f), Ink.GlowSoft, style = Type.Mono)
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
