package app.stratos.ui

import androidx.annotation.DrawableRes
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

val Gutter = 20.dp

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = Ink.White, size: Dp = 24.dp) =
    Icon(painterResource(id), null, modifier.size(size), tint)

@Composable
fun IconButton(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, tint: Color = Ink.White, size: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Glyph(id, tint = if (enabled) tint else Ink.Line, size = size) }
}

/** Artwork. While it loads, or when there is none, the diagonal hatch from the wordmark stands in. */
@Composable
fun Art(address: String?, modifier: Modifier = Modifier, filter: ColorFilter? = null) {
    Box(modifier.clipToBounds().background(Ink.Raised)) {
        Hatch(Modifier.fillMaxSize())
        if (address != null) AsyncImage(StratosApp.graph.catalog.art(address), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = filter)
    }
}

@Composable
fun Hatch(modifier: Modifier = Modifier, color: Color = Ink.Line) = Canvas(modifier.clipToBounds()) {
    val gap = 7.dp.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), 1.dp.toPx())
        x += gap
    }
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
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Page, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, first: Boolean = false, onAction: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = if (first) 12.dp else 30.dp, bottom = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) Text(action, Modifier.clickable(role = Role.Button, onClick = onAction).padding(12.dp), Ink.Soft, style = Type.Small)
    }

@Composable
fun <T> Shelf(items: List<T>, key: (T) -> Any, gap: Dp = 14.dp, trailing: (@Composable () -> Unit)? = null, item: @Composable (T) -> Unit) =
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(gap)) {
        items(items.size, { key(items[it]) }) { item(items[it]) }
        if (trailing != null) item { trailing() }
    }

@Composable
fun Card(title: String, subtitle: String?, width: Dp, onClick: () -> Unit, modifier: Modifier = Modifier, art: @Composable (Modifier) -> Unit) =
    Column(modifier.then(if (width > 0.dp) Modifier.width(width) else Modifier).clickable(onClick = onClick)) {
        art(Modifier.fillMaxWidth().aspectRatio(1f))
        Text(title, Modifier.padding(top = 10.dp), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** Artists get a tall portrait with the name set on it, so they never read as another album. */
@Composable
fun Portrait(name: String, art: String?, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(onClickLabel = "Open artist", onClick = onClick)) {
        Art(art, Modifier.fillMaxSize(), Monochrome)
        Box(Modifier.fillMaxSize().background(Shade))
        Text(name, Modifier.align(Alignment.BottomStart).padding(10.dp), style = Type.Tile, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
) = Row(
    modifier.fillMaxWidth().combinedClickable(onLongClick = onMore, onLongClickLabel = "More options", onClick = onClick)
        .semantics { if (playing) stateDescription = "Playing" }
        .heightIn(min = 64.dp).padding(start = Gutter, end = 4.dp, top = 7.dp, bottom = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (number != null) Text("$number", Modifier.widthIn(min = 30.dp).padding(end = 10.dp), if (playing) Ink.Signal else Ink.Faint, style = Type.Tile)
    if (showArt) { Art(track.art, Modifier.size(48.dp)); Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
        Text(track.title, color = if (playing) Ink.Signal else Ink.White, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (saved) { Icon(painterResource(R.drawable.ic_download_done), "Saved offline", Modifier.padding(end = 4.dp).size(15.dp), Ink.Soft) }
            Text(detail ?: track.artist, color = Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (trailing != null) trailing()
    else if (track.durationMs > 0) Text(clock(track.durationMs), Modifier.padding(start = 10.dp), Ink.Faint, style = Type.Figure)
    if (onMore != null) IconButton(R.drawable.ic_more_vert, "More options for ${track.title}", tint = Ink.Soft, size = 20.dp, onClick = onMore)
    else Spacer(Modifier.width(16.dp))
}

@Composable
fun Tabs(tabs: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) = Box(modifier.fillMaxWidth()) {
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(Ink.Line))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter - 10.dp)) {
        tabs.forEachIndexed { i, tab ->
            Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).selectable(i == selected, role = Role.Tab) { onSelect(i) }.padding(horizontal = 10.dp)) {
                Text(tab, Modifier.padding(vertical = 14.dp), if (i == selected) Ink.White else Ink.Soft, style = Type.Tab, maxLines = 1)
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (i == selected) Ink.White else Color.Transparent))
            }
        }
    }
}

@Composable
fun Action(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 48.dp)
        .then(if (primary) Modifier.background(if (enabled) Ink.White else Ink.Line) else Modifier.border(1.dp, Ink.Line))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    val color = if (!enabled) Ink.Faint else if (primary) Ink.Black else Ink.White
    if (icon != null) Glyph(icon, tint = color, size = 20.dp)
    Text(text, color = color, style = Type.Button, maxLines = 1)
}

/** Fields sit a step away from whatever they are on, so sheets and dialogs swap this for black. */
val FieldFill = androidx.compose.runtime.compositionLocalOf { Ink.Raised }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
    transform: VisualTransformation = VisualTransformation.None, singleLine: Boolean = true, trailing: @Composable () -> Unit = {},
) = BasicTextField(
    value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = Type.Body.copy(color = Ink.White), cursorBrush = SolidColor(Ink.White),
    singleLine = singleLine, keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = transform,
) { inner ->
    Row(Modifier.background(FieldFill.current).heightIn(min = 52.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Glyph(icon, tint = Ink.Soft, size = 22.dp); Spacer(Modifier.width(12.dp)) }
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (value.isEmpty()) Text(hint, color = Ink.Soft, style = Type.Body, maxLines = 1)
            inner()
        }
        trailing()
        Spacer(Modifier.width(6.dp))
    }
}

/** Square on/off control. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val x by animateDpAsState(if (on) 22.dp else 0.dp, label = "toggle")
    Box(modifier.size(46.dp, 24.dp).background(if (on) Ink.White else Ink.Raised).border(1.dp, if (on) Ink.White else Ink.Faint).padding(3.dp)) {
        Box(Modifier.offset(x = x).size(18.dp).background(if (on) Ink.Black else Ink.Faint))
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
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 36.dp)) {
        Text(title, style = Type.Lead)
        Text(body, Modifier.padding(top = 8.dp).widthIn(max = 420.dp), Ink.Soft, style = Type.Body)
        if (action != null) Action(action, Modifier.padding(top = 20.dp), onClick = onAction)
    }

@Composable
fun RowPlaceholders(count: Int = 6) = Column {
    repeat(count) {
        Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Hatch(Modifier.size(48.dp).background(Ink.Raised))
            Column(Modifier.padding(start = 14.dp)) {
                Box(Modifier.size((150 + it * 23 % 70).dp, 12.dp).background(Ink.Raised))
                Box(Modifier.padding(top = 9.dp).size((80 + it * 31 % 50).dp, 10.dp).background(Ink.Raised))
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
