package app.stratos.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.source.YouTube
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

private const val STEPS = 4

/** First run: start it, colour it, tell it what you like, bring what you have. */
@Composable
fun Welcome() {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    var step by rememberSaveable { mutableIntStateOf(prefs.settings.value.welcomeStep.coerceIn(0, STEPS - 1)) }
    androidx.compose.runtime.LaunchedEffect(step) {
        prefs.update { if (it.welcomed) it else it.copy(welcomeStep = step) }
    }
    fun finish() = shell.graph.prefs.update { it.copy(welcomed = true, welcomeStep = 0) }
    BackHandler(step > 0) { step-- }
    Box(Modifier.fillMaxSize().body().pointerInput(Unit) { detectTapGestures { } }) {
        AnimatedContent(step, Modifier.fillMaxSize(), transitionSpec = {
            val way = if (targetState > initialState) 1 else -1
            (fadeIn(tween(320, 90)) + slideInHorizontally(spring(.86f, 260f)) { way * it / 4 }) togetherWith (fadeOut(tween(160)) + slideOutHorizontally(tween(260)) { -way * it / 5 })
        }, label = "step") { at ->
            when (at) {
                0 -> Start { step = 1 }
                1 -> Step("Pick your colours", "You can change these any time in Settings.", "Next", { step = 2 }) {
                    Glass(Modifier.padding(horizontal = Gutter).fillMaxWidth().height(150.dp)) { Chrome(rememberMeter(true), Modifier.fillMaxSize()) { 1.8f } }
                    ModePicker(Modifier.padding(top = 18.dp, bottom = 20.dp))
                    Colours()
                }
                2 -> Genres { step = 3 }
                else -> Step("Keep your library in sync", "Sign in to sync your favourites, or start listening without an account.", "Continue without an account", ::finish) {
                    Panel {
                        SettingRow("Import audio files", "Choose songs from this device", icon = R.drawable.ic_add) { finish(); shell.importFiles() }
                        SettingRow("Create account", "Choose a username and password", icon = R.drawable.ic_person) { finish(); shell.go(AuthRoute(true)) }
                        SettingRow("Sign in", "Restore your playlists and favourites", icon = R.drawable.ic_person) { finish(); shell.go(AuthRoute(false)) }
                    }
                }
            }
        }
        // How far along you are
        if (step > 0) Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = Gutter, vertical = 14.dp).fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            for (i in 1 until STEPS) {
                val lit by animateFloatAsState(if (i <= step) 1f else 0f, tween(300), label = "step")
                Canvas(Modifier.weight(1f).height(3.dp)) {
                    drawRoundRect(Ink.Faint.copy(alpha = .28f), cornerRadius = CornerRadius.Zero)
                    drawRoundRect(Ink.Needle, size = Size(size.width * lit, size.height), cornerRadius = CornerRadius.Zero)
                }
            }
        }
    }
}

/** Turning the wheel gathers the drops into one. A full turn, or a tap, starts the app. */
@Composable
private fun Start(onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val turn = remember { Animatable(0f) }
    var left by remember { mutableStateOf(false) }
    val burst = remember { Animatable(0f) }
    fun go() {
        if (left) return
        left = true
        scope.launch {
            turn.animateTo(1f, tween((700 * (1 - turn.value)).toInt() + 80, easing = FastOutSlowInEasing))
            view.tick(HapticFeedbackConstants.LONG_PRESS)
            burst.animateTo(1f, tween(420))
            onDone()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 700.dp
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glass(Modifier.padding(top = 14.dp, bottom = 12.dp).weight(1f).fillMaxWidth(), radius = Corner.Sheet) {
                Chrome(rememberMeter(true), Modifier.fillMaxSize()) { 1.9f - 1.5f * turn.value + 3.4f * burst.value }
            }
            Icon(painterResource(R.drawable.wordmark), "Stratos", Modifier.height(if (short) 80.dp else 100.dp), Ink.Text)
            Text("Stream, save and collect music in a player that's fun to hold.", Modifier.padding(top = 4.dp).widthIn(max = 300.dp), Ink.Soft, style = Type.Body, textAlign = TextAlign.Center)
            Box(
                Modifier.padding(top = if (short) 18.dp else 30.dp).size(if (short) 150.dp else 184.dp).semantics(true) {
                    contentDescription = "Turn to start"; role = Role.Button; onClick("Start") { go(); true }
                }.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(); down.consume()
                        val middle = Offset(size.width / 2f, size.height / 2f)
                        var last = down.position; var moved = 0f; var sum = turn.value; var tick = 0f
                        while (!left) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (moved < viewConfiguration.touchSlop && !change.isConsumed) go() else scope.launch { turn.animateTo(0f, spring(.6f, 120f)) }
                                break
                            }
                            moved += change.positionChange().getDistance()
                            val a = last - middle; val b = change.position - middle
                            var by = atan2(b.y, b.x) - atan2(a.y, a.x)
                            if (by > PI) by -= (2 * PI).toFloat() else if (by < -PI) by += (2 * PI).toFloat()
                            // Either direction works; a full turn is more than anyone needs.
                            sum = (sum + abs(by) / (1.5f * PI).toFloat()).coerceIn(0f, 1f)
                            tick += abs(by)
                            if (tick > PI / 12) { tick = 0f; view.tick() }
                            val now = sum
                            scope.launch { turn.snapTo(now) }
                            if (sum >= 1f) go()
                            last = change.position; change.consume()
                        }
                    }
                },
                Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) { wheel(turn.value, turn.value * 270f, 0f, 0f, .46f, false, turn.value * .8f, turn.value, true, true) }
                Glyph(R.drawable.ic_play_arrow, tint = Ink.OnNeedle, size = 40.dp)
            }
            Text("Tap or turn the wheel to start", Modifier.padding(top = 14.dp, bottom = if (short) 18.dp else 34.dp).graphicsLayer { alpha = 1 - turn.value }, Ink.Text, style = Type.Tab)
        }
    }
}

@Composable
private fun Step(title: String, body: String, next: String, onNext: () -> Unit, skip: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 34.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(title, Modifier.padding(start = Gutter, end = Gutter, top = 20.dp).semantics { heading() }, style = Type.Page)
            Text(body, Modifier.padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 24.dp), Ink.Soft, style = Type.Body)
            content()
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.padding(horizontal = Gutter).padding(top = 10.dp, bottom = 14.dp)) {
            Action(next, Modifier.fillMaxWidth(), onClick = onNext)
            if (skip != null) Text(skip, Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Key)).clickable(role = Role.Button, onClick = onNext).padding(14.dp), Ink.Soft, style = Type.Tab, textAlign = TextAlign.Center)
        }
    }

@Composable
private fun Genres(onNext: () -> Unit) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val chosen = prefs.settings.watch(prefs.settings.value).tastes
    val covers = genreCovers()
    Step("What do you like?", "Pick a few and Home will start with them.", if (chosen.isEmpty()) "Skip for now" else "Next", onNext) {
        Column(Modifier.padding(horizontal = Gutter - 4.dp), Arrangement.spacedBy(10.dp)) {
            YouTube.genres.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { g ->
                        val on = g in chosen
                        Key(genreName(g), Modifier.weight(1f).aspectRatio(.9f), lamp = on, role = Role.Checkbox, onClick = { prefs.update { s -> s.copy(tastes = if (g in s.tastes) s.tastes - g else s.tastes + g) } }) {
                            PadFace(genreName(g), covers[g], on)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Share one set of cover thumbnails across onboarding and the search dial. */
@Composable
fun genreCovers(): Map<String, String?> {
    val shell = LocalShell.current
    val covers = load("albums") { shell.catalog.newAlbums() }.value.orEmpty().mapNotNull { it.art }
    return YouTube.genres.zip(covers).toMap()
}
