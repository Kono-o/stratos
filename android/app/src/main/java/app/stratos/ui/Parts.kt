package app.stratos.ui

import androidx.annotation.DrawableRes
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.StratosApp
import app.stratos.data.Track
import coil3.compose.AsyncImage

val Gutter = 18.dp

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = textColor, size: Dp = 24.dp) =
    Icon(painterResource(id), null, modifier.size(size), tint)

@Composable
fun IconButton(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, tint: Color = textColor, size: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Glyph(id, tint = if (enabled) tint else Ink.Line, size = size) }
}

/** Artwork. While it loads, or when there is none, unlit dots stand in. */
@Composable
fun Art(address: String?, modifier: Modifier = Modifier, filter: ColorFilter? = null) {
    Box(modifier.clipToBounds().background(Color(0xFF17181A))) {
        Blank(Modifier.fillMaxSize())
        if (address != null) AsyncImage(StratosApp.graph.catalog.art(address), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = filter)
    }
}

/** A small cover for lists. */
@Composable
fun Thumb(address: String?, modifier: Modifier = Modifier) = Art(address, modifier.clip(RoundedCornerShape(4.dp)))

@Composable
fun Blank(modifier: Modifier = Modifier, color: Color = Color(0xFF3A3D40)) = Canvas(modifier.clipToBounds()) {
    val gap = 6.dp.toPx(); val dot = 1.6.dp.toPx()
    var y = gap / 2
    while (y < size.height) { var x = gap / 2; while (x < size.width) { drawRect(color, Offset(x - dot / 2, y - dot / 2), Size(dot, dot)); x += gap }; y += gap }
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
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 2.dp, top = 12.dp, bottom = 10.dp).heightIn(min = 46.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Page, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, first: Boolean = false, onAction: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 2.dp, top = if (first) 10.dp else 30.dp, bottom = 10.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) Key(action, Modifier.height(34.dp), onClick = onAction) { Text(action, Modifier.padding(horizontal = 13.dp), style = Type.Button) }
    }

@Composable
fun <T> Shelf(items: List<T>, key: (T) -> Any, gap: Dp = 14.dp, trailing: (@Composable () -> Unit)? = null, item: @Composable (T) -> Unit) =
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(gap)) {
        items(items.size, { key(items[it]) }) { item(items[it]) }
        if (trailing != null) item { trailing() }
    }

/** Something you can pick up, with its name underneath. */
@Composable
fun Card(title: String, subtitle: String?, width: Dp, onClick: () -> Unit, modifier: Modifier = Modifier, art: @Composable (Modifier) -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val lift by animateFloatAsState(if (held) 1f else 0f, spring(.5f, 800f), label = "lift")
    Click(held)
    Column(modifier.then(if (width > 0.dp) Modifier.width(width) else Modifier).clickable(touch, null, onClick = onClick).graphicsLayer { scaleX = 1 - lift * .04f; scaleY = 1 - lift * .04f; rotationZ = -lift * 1.5f }) {
        art(Modifier.fillMaxWidth())
        Text(title, Modifier.padding(top = 10.dp), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, Modifier.padding(top = 1.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Artists are shown on glass, drawn in light, so they never read as another album. */
@Composable
fun Portrait(name: String, art: String?, modifier: Modifier = Modifier, cols: Int = 40, rows: Int = 48, onClick: () -> Unit) = Column(modifier.clickable(onClickLabel = "Open artist", onClick = onClick)) {
    Glass(Modifier.fillMaxWidth().aspectRatio(cols / rows.toFloat()), 8.dp) { DotPicture(art, cols, rows, Modifier.fillMaxSize()) }
    Text(name, Modifier.padding(top = 7.dp), style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    // The row that's playing lights up as a strip of glass.
    val onGlass = LocalLit.current
    val lit = playing || onGlass
    CompositionLocalProvider(LocalLit provides lit) {
        Row(
            modifier.fillMaxWidth().padding(horizontal = if (onGlass) 4.dp else Gutter - 8.dp).then(
                when {
                    playing && !onGlass -> Modifier.drawBehind { drawWell(8.dp.toPx(), Ink.Glass) }
                    playing -> Modifier.drawBehind { drawRoundRect(Ink.Glow.copy(alpha = .16f), cornerRadius = CornerRadius(6.dp.toPx())) }
                    else -> Modifier
                },
            ).combinedClickable(onLongClick = onMore, onLongClickLabel = "More options", onClick = onClick)
                .semantics { if (playing) stateDescription = "Playing" }
                .heightIn(min = 60.dp).padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (number != null) Text("$number", Modifier.widthIn(min = 28.dp).padding(end = 8.dp), softColor, style = Type.Mono, textAlign = TextAlign.Center)
            if (showArt) { Thumb(track.art, Modifier.size(46.dp)); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(track.title, color = textColor, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (saved) { Icon(painterResource(R.drawable.ic_download_done), "Saved offline", Modifier.padding(end = 4.dp).size(14.dp), softColor) }
                    Text(detail ?: track.artist, color = softColor, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (playing) MeterBars(StratosApp.graph.player.now.watch(StratosApp.graph.player.now.value).playing, Modifier.padding(start = 10.dp).size(30.dp, 20.dp), 6, 5)
            if (trailing != null) trailing()
            else if (track.durationMs > 0 && !playing) Text(clock(track.durationMs), Modifier.padding(start = 10.dp), softColor, style = Type.Figure)
            if (onMore != null) IconButton(R.drawable.ic_more_vert, "More options for ${track.title}", Modifier.size(42.dp, 48.dp), softColor, 19.dp, onClick = onMore)
            else Spacer(Modifier.width(12.dp))
        }
    }
}

/** A row of latching keys: one stays down and lit. */
@Composable
fun Tabs(tabs: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        // Shares the width evenly until text is enlarged, then scrolls.
        val each = maxOf((maxWidth - 3.dp * (tabs.size - 1)) / tabs.size, (LocalDensity.current.fontScale * 62).dp)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(3.dp)) {
            tabs.forEachIndexed { i, tab ->
                Latch(tab, i == selected, Modifier.width(each).height(46.dp)) { onSelect(i) }
            }
        }
    }
}

@Composable
private fun Latch(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val down by animateFloatAsState(if (held) 1f else if (on) .8f else 0f, spring(.55f, 800f), label = "latch")
    val lit by animateFloatAsState(if (on) 1f else 0f, label = "lit")
    Click(held)
    Box(modifier.drawBehind { keycap(down.coerceIn(0f, 1f), 6.dp.toPx()); lamp(Offset(size.width / 2, 9.5.dp.toPx() + 2.dp.toPx() * down), lit) }.selectable(on, touch, null, role = Role.Tab, onClick = onClick), Alignment.Center) {
        Text(text, Modifier.graphicsLayer { translationY = (down + 1.6f) * 2.dp.toPx() }, if (on) Ink.Text else Ink.Soft, style = Type.Tab.copy(fontSize = Type.Tab.fontSize * .9f), maxLines = 1)
    }
}

@Composable
fun Action(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) =
    Key(text, modifier.heightIn(min = 50.dp), finish = if (primary) Finish.Dark else Finish.Plain, radius = 8.dp, enabled = enabled, onClick = onClick) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, tint = LocalContentColor.current, size = 19.dp)
            Text(text, color = LocalContentColor.current, style = Type.Button, maxLines = 1)
        }
    }

/** Text goes into a little display. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
    transform: VisualTransformation = VisualTransformation.None, singleLine: Boolean = true, trailing: @Composable () -> Unit = {},
) = BasicTextField(
    value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = Type.Mono.copy(color = Ink.Glow), cursorBrush = SolidColor(Ink.Needle),
    singleLine = singleLine, keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = transform,
) { inner ->
    Glass(Modifier.fillMaxWidth(), 9.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Glyph(icon, tint = Ink.GlowSoft, size = 21.dp); Spacer(Modifier.width(11.dp)) }
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (value.isEmpty()) Text(hint, color = Ink.GlowSoft, style = Type.Mono.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(500)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
            trailing()
            Spacer(Modifier.width(6.dp))
        }
    }
}

/** A slide switch with a lamp behind it. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val x by animateFloatAsState(if (on) 1f else 0f, spring(.6f, 700f), label = "toggle")
    Canvas(modifier.size(54.dp, 28.dp)) {
        drawWell(6.dp.toPx(), lerp(Ink.Well, Ink.Glass, .55f))
        lamp(Offset(size.width * .25f, size.height / 2), x, 3.dp.toPx())
        val w = size.width * .5f; val at = Offset(2.dp.toPx() + (size.width - w - 4.dp.toPx()) * x, 2.dp.toPx()); val s = Size(w, size.height - 4.5.dp.toPx())
        drawRoundRect(Color.Black.copy(alpha = .35f), at + Offset(0f, 1.5.dp.toPx()), s, CornerRadius(4.5.dp.toPx()))
        drawRoundRect(Brush.verticalGradient(listOf(Ink.skin.keyTop, Ink.skin.keyBottom)), at, s, CornerRadius(4.5.dp.toPx()))
        for (i in -1..1) { val lx = at.x + w / 2 + i * 4.dp.toPx(); drawLine(Color.Black.copy(alpha = .35f), Offset(lx, at.y + s.height * .28f), Offset(lx, at.y + s.height * .72f), 1.2.dp.toPx()) }
    }
}

@Composable
fun SettingRow(title: String, detail: String? = null, on: Boolean? = null, @DrawableRes icon: Int? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth()
        .then(if (on != null) Modifier.toggleable(on, role = Role.Switch) { onClick() } else Modifier.clickable(onClick = onClick))
        .heightIn(min = 60.dp).padding(horizontal = Gutter, vertical = 11.dp),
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
            Box(Modifier.size(46.dp).well(4.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Box(Modifier.size((150 + it * 23 % 70).dp, 13.dp).well(3.dp))
                Box(Modifier.padding(top = 8.dp).size((80 + it * 31 % 50).dp, 11.dp).well(3.dp))
            }
        }
    }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
fun span(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60} hr ${m % 60} min" else "$m min"
}
fun count(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)
fun megabytes(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${(bytes / 1e6).toInt()} MB"
