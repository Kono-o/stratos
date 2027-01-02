package app.stratos.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.StratosApp
import app.stratos.data.Track
import app.stratos.source.CoverArt
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import kotlin.math.abs
import kotlinx.coroutines.launch

val Gutter = 20.dp

/** A slider in the app's own colours, so it's clear how far along it is. */
@Composable
fun Slide(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, label: String) = androidx.compose.material3.Slider(
    value, onChange, Modifier.semantics { contentDescription = label }, valueRange = range,
    colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Ink.Needle, activeTrackColor = Ink.Needle, inactiveTrackColor = Ink.Faint.copy(alpha = .3f)),
)

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = textColor, size: Dp = 24.dp) =
    Icon(painterResource(id), null, modifier.size(size), tint)

@Composable
fun IconButton(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, tint: Color = textColor, size: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Glyph(id, tint = if (enabled) tint else if (LocalLit.current) Ink.Glow.copy(alpha = .25f) else Ink.Line, size = size) }
}

/** Artwork. While it loads, or when there is none, unlit dots stand in. */
@Composable
fun Art(address: String?, modifier: Modifier = Modifier, filter: ColorFilter? = null) {
    Box(modifier.clipToBounds().background(Color(0xFF17181A))) {
        Blank(Modifier.fillMaxSize())
        val source = StratosApp.graph.catalog.art(address)
        if (source != null) {
            val context = LocalContext.current
            // Whatever size is already in memory stands in while a sharper one loads, so covers never blink.
            val request = remember(source) {
                val memory = SingletonImageLoader.get(context).memoryCache
                val near = (CoverArt.all(source) + source).firstOrNull { memory?.get(MemoryCache.Key(it)) != null }
                ImageRequest.Builder(context).data(source).placeholderMemoryCacheKey(near).build()
            }
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = filter)
        }
    }
}

/** A small cover for lists. */
@Composable
fun Thumb(address: String?, modifier: Modifier = Modifier) = Art(address, modifier.clip(RoundedCornerShape(Corner.Art)))

@Composable
fun Blank(modifier: Modifier = Modifier, color: Color = Color(0xFF3A3D40)) = Canvas(modifier.clipToBounds()) {
    val gap = 6.dp.toPx(); val dot = 1.6.dp.toPx()
    var y = gap / 2
    while (y < size.height) { var x = gap / 2; while (x < size.width) { drawRoundRect(color, Offset(x - dot / 2, y - dot / 2), Size(dot, dot), CornerRadius.Zero); x += gap }; y += gap }
}

/** A playlist's cover: its first artwork, or a grid once it has four different ones. */
@Composable
fun Covers(covers: List<String>, modifier: Modifier = Modifier) {
    if (covers.size < 4) Art(covers.firstOrNull(), modifier)
    else Column(modifier) {
        for (row in 0..1) Row(Modifier.weight(1f)) {
            for (col in 0..1) Art(covers[row * 2 + col], Modifier.weight(1f).fillMaxSize())
        }
    }
}

@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 2.dp, top = 14.dp, bottom = 12.dp).heightIn(min = 46.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Page, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, first: Boolean = false, onAction: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 12.dp, top = if (first) 8.dp else 30.dp, bottom = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) Text(action, Modifier.clip(RoundedCornerShape(Corner.Key)).clickable(role = Role.Button, onClickLabel = "$action, $text", onClick = onAction).padding(horizontal = 12.dp, vertical = 13.dp), Ink.Soft, style = Type.Tab)
    }

@Composable
fun <T> Shelf(items: List<T>, key: (T) -> Any, gap: Dp = 14.dp, trailing: (@Composable () -> Unit)? = null, item: @Composable (T) -> Unit) {
    // Sources sometimes list the same thing twice, and a lazy row can't hold two of one key.
    val once = remember(items) { items.distinctBy(key) }
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(gap)) {
        items(once.size, { key(once[it]) }) { item(once[it]) }
        if (trailing != null) item { trailing() }
    }
}

/** Gives under your finger and springs back. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.presses(onHold: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.42f, 500f), label = "press")
    Click(held)
    return this.graphicsLayer { val s = 1 - press * .05f; scaleX = s; scaleY = s; rotationZ = -press * 1.2f }.combinedClickable(touch, null, onLongClick = onHold, onLongClickLabel = "Options".takeIf { onHold != null }, onClick = onClick)
}

/** Something you can pick up, with its name underneath. It tips towards your finger. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Card(title: String, subtitle: String?, width: Dp, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null, art: @Composable (Modifier) -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val lift by animateFloatAsState(if (held) 1f else 0f, spring(.42f, 500f), label = "lift")
    var side by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(touch) { touch.interactions.collect { if (it is PressInteraction.Press) side = it.pressPosition.x } }
    Click(held)
    Column(modifier.then(if (width > 0.dp) Modifier.width(width) else Modifier).combinedClickable(touch, null, onLongClick = onHold, onLongClickLabel = "Options".takeIf { onHold != null }, onClick = onClick)) {
        art(Modifier.fillMaxWidth().graphicsLayer { cameraDistance = 10f * density; rotationY = lift * ((side / size.width) - .5f).coerceIn(-.5f, .5f) * 26f; rotationX = lift * 7f; scaleX = 1 - lift * .05f; scaleY = 1 - lift * .05f })
        Text(title, Modifier.padding(top = 11.dp), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, Modifier.padding(top = 1.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Artists are shown on glass, drawn in light, so they never read as another album. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Portrait(name: String, art: String?, modifier: Modifier = Modifier, cols: Int = 40, rows: Int = 48, onHold: (() -> Unit)? = null, onClick: () -> Unit) = Column(modifier.combinedClickable(onLongClick = onHold, onLongClickLabel = "Options".takeIf { onHold != null }, onClickLabel = "Open artist", onClick = onClick)) {
    Glass(Modifier.fillMaxWidth().aspectRatio(cols / rows.toFloat())) { DotPicture(art, cols, rows, Modifier.fillMaxSize(), name) }
    Text(name, Modifier.padding(top = 9.dp, start = 2.dp), style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    modifier: Modifier = Modifier,
    number: Int? = null,
    showArt: Boolean = true,
    playing: Boolean = false,
    saved: Boolean = false,
    detail: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val onGlass = LocalLit.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = if (onGlass) 8.dp else Gutter - 9.dp).clip(RoundedCornerShape(Corner.Key))
            .then(if (playing) Modifier.background(if (onGlass) Ink.Glow.copy(alpha = .1f) else Ink.Panel) else Modifier)
            .combinedClickable(onLongClick = onMore, onLongClickLabel = "More options", onClick = onClick)
            .semantics { if (playing) stateDescription = "Playing" }
            .heightIn(min = 64.dp).padding(start = 9.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Text("$number", Modifier.widthIn(min = 26.dp).padding(end = 9.dp), softColor, style = Type.Lit, textAlign = TextAlign.Center)
        if (showArt) { Thumb(track.art, Modifier.size(50.dp)); Spacer(Modifier.width(13.dp)) }
        Column(Modifier.weight(1f)) {
            Text(track.title, color = if (playing) Ink.Needle.let { if (onGlass && Ink.skin.light) Ink.Glow else it } else textColor, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (saved) { Icon(painterResource(R.drawable.ic_download_done), "Saved offline", Modifier.padding(end = 4.dp).size(14.dp), softColor) }
                Text(detail ?: track.artist, color = softColor, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (playing) Glass(Modifier.padding(start = 10.dp).size(40.dp, 28.dp), Corner.Art) { MeterBars(StratosApp.graph.player.now.watch(StratosApp.graph.player.now.value).playing, Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp), 6, 5) }
        if (trailing != null) trailing()
        else if (track.durationMs > 0 && !playing) Text(clock(track.durationMs), Modifier.padding(start = 10.dp), softColor, style = Type.Figure)
        if (onMore != null) IconButton(R.drawable.ic_more_vert, "More options for ${track.title}", Modifier.size(42.dp, 48.dp), softColor, 19.dp, onClick = onMore)
        else Spacer(Modifier.width(14.dp))
    }
}

/** A track with one key in it. Choosing slides the key across. */
@Composable
fun Tabs(tabs: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val spots = remember(tabs.size) { mutableStateListOf<Pair<Float, Float>>().apply { repeat(tabs.size) { add(0f to 0f) } } }
    val at = remember { Animatable(0f) }; val wide = remember { Animatable(0f) }
    val spot = spots[selected.coerceIn(tabs.indices)]
    val scroll = rememberScrollState()
    LaunchedEffect(spot) {
        if (spot.second == 0f) return@LaunchedEffect
        if (wide.value == 0f) { at.snapTo(spot.first); wide.snapTo(spot.second) }
        launch { at.animateTo(spot.first, spring(.72f, 420f)) }
        launch { wide.animateTo(spot.second, spring(.8f, 300f)) }
        scroll.animateScrollTo((spot.first - 40).toInt().coerceAtLeast(0))
    }
    val ruler = rememberTextMeasurer(); val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = Gutter - 4.dp).well(Corner.Panel).clip(RoundedCornerShape(Corner.Panel))) {
        // Equal shares look best, but never at the cost of cutting a word off.
        val share = (maxWidth - 8.dp) / tabs.size
        val even = tabs.size <= 4 && remember(tabs, share, density) { tabs.all { with(density) { ruler.measure(it, Type.Tab, maxLines = 1).size.width.toDp() } + 22.dp <= share } }
        Row(
            Modifier.horizontalScroll(scroll).widthIn(min = maxWidth).height(50.dp).padding(4.dp).drawBehind { if (wide.value > 0) keycap(0f, Corner.Key.toPx(), on = .8f, area = Rect(Offset(at.value, 0f), Size(wide.value, size.height))) },
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { i, tab ->
                val touch = remember { MutableInteractionSource() }
                Click(touch.collectIsPressedAsState().value)
                val tint by animateColorAsState(if (i == selected) Ink.Text else Ink.Soft, label = "tint")
                Box(
                    Modifier.fillMaxHeight().onPlaced { spots[i] = it.positionInParent().x to it.size.width.toFloat() }.then(if (even) Modifier.width(share) else Modifier)
                        .selectable(i == selected, touch, null, role = Role.Tab) { onSelect(i) }.padding(horizontal = 11.dp),
                    Alignment.Center,
                ) { Text(tab, color = tint, style = Type.Tab, maxLines = 1) }
            }
        }
    }
}

@Composable
fun Action(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) =
    Key(text, modifier.heightIn(min = 52.dp), finish = if (primary) Finish.Bright else Finish.Plain, enabled = enabled, onClick = onClick) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 15.dp), Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, tint = LocalContentColor.current, size = 19.dp)
            Text(text, color = LocalContentColor.current, style = Type.Button, maxLines = 1)
        }
    }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
    transform: VisualTransformation = VisualTransformation.None, singleLine: Boolean = true, trailing: @Composable () -> Unit = {},
) {
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val ring by animateFloatAsState(if (focused) 1f else 0f, label = "focus")
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = Type.Row.copy(color = Ink.Text), cursorBrush = SolidColor(Ink.Needle),
        singleLine = singleLine, keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = transform, interactionSource = touch,
    ) { inner ->
        Row(
            Modifier.fillMaxWidth().well(Corner.Key).drawBehind { if (ring > 0) drawRoundRect(Ink.Needle.copy(alpha = ring), Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), CornerRadius(Corner.Key.toPx() - 1.dp.toPx()), style = Stroke(1.5.dp.toPx())) }
                .heightIn(min = 54.dp).padding(start = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) { Glyph(icon, tint = Ink.Soft, size = 22.dp); Spacer(Modifier.width(12.dp)) }
            Box(Modifier.weight(1f).padding(vertical = 15.dp)) {
                if (value.isEmpty()) Text(hint, color = Ink.Faint, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
            trailing()
            Spacer(Modifier.width(6.dp))
        }
    }
}

/** A switch. The knob is a small key; the track lights up behind it. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val x by animateFloatAsState(if (on) 1f else 0f, spring(.55f, 500f), label = "toggle")
    Canvas(modifier.size(52.dp, 28.dp)) {
        val lit = x.coerceIn(0f, 1f)
        drawWell(Corner.Key.toPx(), lerp(Ink.Well, Ink.Needle, lit))
        val pad = 3.dp.toPx(); val w = 22.dp.toPx() + 4.dp.toPx() * (1 - abs(lit * 2 - 1))
        keycap(0f, 3.dp.toPx(), if (Ink.skin.light) Finish.Plain else if (on) Finish.Bright else Finish.Plain, area = Rect(Offset(pad + (size.width - w - pad * 2) * x, pad), Size(w, size.height - pad * 2)))
    }
}

@Composable
fun SettingRow(title: String, detail: String? = null, on: Boolean? = null, @DrawableRes icon: Int? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth()
        .then(if (on != null) Modifier.toggleable(on, role = Role.Switch) { onClick() } else Modifier.clickable(onClick = onClick))
        .heightIn(min = 64.dp).padding(horizontal = Gutter - 2.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) { Glyph(icon, tint = Ink.Soft, size = 22.dp); Spacer(Modifier.width(16.dp)) }
    Column(Modifier.weight(1f).padding(end = 14.dp)) {
        Text(title, style = Type.Row)
        if (detail != null) Text(detail, Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Small)
    }
    if (on != null) Toggle(on) else Glyph(R.drawable.ic_chevron_right, tint = Ink.Faint, size = 20.dp)
}

@Composable
fun Notice(title: String, body: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) =
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 32.dp)) {
        Text(title, color = textColor, style = Type.Title)
        Text(body, Modifier.padding(top = 8.dp).widthIn(max = 420.dp), softColor, style = Type.Body)
        if (action != null) Action(action, Modifier.padding(top = 20.dp), onClick = onAction)
    }

@Composable
fun RowPlaceholders(count: Int = 6) = Column {
    repeat(count) {
        Row(Modifier.padding(horizontal = Gutter, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).well(Corner.Art))
            Column(Modifier.padding(start = 12.dp)) {
                Box(Modifier.size((150 + it * 23 % 70).dp, 14.dp).well(Corner.Tiny))
                Box(Modifier.padding(top = 8.dp).size((80 + it * 31 % 50).dp, 11.dp).well(Corner.Tiny))
            }
        }
    }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
/** Always two and two, so it doesn't jump about as it counts. */
fun digits(ms: Long) = if (ms >= 3_600_000) clock(ms) else "%02d:%02d".format(ms / 60_000, ms / 1000 % 60)
fun span(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60} hr ${m % 60} min" else "$m min"
}
fun count(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)
fun megabytes(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${(bytes / 1e6).toInt()} MB"
