package app.stratos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.cloud.Person
import app.stratos.data.Track
import app.stratos.source.YouTube
import app.stratos.source.SearchResults
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val focus = LocalFocusManager.current
    val query = shell.query.trim()

    val offline = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).offlineMode
    LaunchedEffect(query, offline) {
        if (offline) { shell.results = null; return@LaunchedEffect }
        if (query.length < 2) { shell.results = null; return@LaunchedEffect }
        if (shell.results?.query == query && shell.results?.pending == 0) return@LaunchedEffect
        delay(350)
        shell.catalog.search(query).collect { shell.results = it }
    }

    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTitle("Search")
        Field(
            shell.query, { shell.query = it }, if (offline) "Search saved music" else "Music, podcasts or people", Modifier.padding(horizontal = Gutter), R.drawable.ic_search,
            KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.None),
            KeyboardActions(onSearch = { focus.clearFocus(); shell.graph.prefs.addSearch(query) }),
        ) { if (shell.query.isNotEmpty()) IconButton(R.drawable.ic_close, "Clear search", tint = Ink.Soft, size = 20.dp) { shell.query = "" } }
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        val results = shell.results
        if (offline) {
            val tracks = shell.library.keep("downloaded tracks") { shell.library.downloadedTracks }.watch(null).orEmpty()
            val downloads = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty()
            val states = remember(downloads) { downloads.associateBy { it.trackId } }
            val matches = remember(tracks, states, query) {
                app.stratos.data.offlineSongs(tracks, states, app.stratos.data.OfflineFilter.READY, query)
            }
            val current = shell.player.now.watch(shell.player.now.value).track?.id
            LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom) {
                if (matches.isEmpty()) item { Notice("No offline matches", "Try another search or import music from your phone.") }
                else {
                    item { PlayBar(matches, count(matches.size, "saved song"), true) }
                    songs(matches, current, states, shell, offline = true)
                }
            }
        } else if (query.length < 2) Browse(bottom) else if (results != null) Results(results, bottom) else RowPlaceholders()
    }
}

@Composable
private fun Browse(padding: PaddingValues) {
    val shell = LocalShell.current
    val searches = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).searches
    Column(Modifier.fillMaxSize()) {
        if (searches.isNotEmpty()) LazyRow(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(searches.size, { searches[it] }) { i -> Key("Search for ${searches[i]}", Modifier.height(42.dp).animateItem(), onClick = { shell.query = searches[i] }) { Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Glyph(R.drawable.ic_history, tint = Ink.Faint, size = 17.dp); Text(searches[i], style = Type.Tab, maxLines = 1)
                Glyph(R.drawable.ic_close, Modifier.clickable(role = Role.Button, onClickLabel = "Forget ${searches[i]}") { val gone = searches[i]; shell.graph.prefs.update { it.copy(searches = it.searches - gone) } }.padding(horizontal = 6.dp, vertical = 12.dp), Ink.Faint, 15.dp) } } }
            item("clear") { Text("Clear", Modifier.height(42.dp).clickable(role = Role.Button, onClickLabel = "Clear recent searches") { shell.graph.prefs.update { it.copy(searches = emptyList()) } }.padding(horizontal = 12.dp, vertical = 11.dp), Ink.Soft, style = Type.Tab) }
        }
        GenreDial(padding, Modifier.weight(1f))
    }
}

/** Genres round the edge of a record far bigger than the phone. Scrolling turns it. */
@Composable
private fun GenreDial(padding: PaddingValues, modifier: Modifier) {
    val shell = LocalShell.current
    val covers = genreCovers()
    val list = rememberLazyListState()
    val pitch = 78.dp
    val view = LocalView.current
    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds().drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(listOf(Ink.skin.top, Ink.skin.top.copy(alpha = 0f)), endY = 44.dp.toPx()), size = Size(size.width, 44.dp.toPx()))
    }) {
        val big = 560.dp; val edge = 74.dp
        val eye = (maxHeight - padding.calculateBottomPadding()) * .46f
        LaunchedEffect(list) { var first = true; snapshotFlow { list.firstVisibleItemIndex }.collect { if (!first) view.tick(); first = false } }
        Canvas(Modifier.fillMaxSize()) {
            val r = big.toPx(); val c = Offset(edge.toPx() - r, eye.toPx())
            val turned = (list.firstVisibleItemIndex * pitch.toPx() + list.firstVisibleItemScrollOffset) / r * 180f / PI.toFloat()
            val base = vinyl
            drawCircle(Brush.radialGradient(.8f to lerp(base, Color.Black, .75f), .985f to lerp(base, Color.Black, .25f), 1f to base, center = c, radius = r), r, c)
            for (i in 1..16) drawCircle(lerp(base, if (i % 5 == 0) Color.White else Color.Black, if (i % 5 == 0) .22f else .4f), r - i * 5.5.dp.toPx(), c, style = Stroke(1.dp.toPx()))
            // Light pools on it where you're looking
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .16f), Color.Transparent), Offset(edge.toPx() * .3f, eye.toPx() - Tilt.y * 200), 190.dp.toPx()), r, c)
            drawCircle(Ink.Needle, r, c, style = Stroke(1.5.dp.toPx()))
            // Marks on the rim, so you can see it turn
            var a = -40f - turned % 1.2f; var k = -(turned / 1.2f).toInt()
            while (a < 40f) { rotate(a, c) { val long = Math.floorMod(-k, 5) == 0; drawLine(Color.White.copy(alpha = if (long) .8f else .32f), c + Offset(r - (if (long) 13.dp else 8.dp).toPx(), 0f), c + Offset(r - 3.dp.toPx(), 0f), 1.dp.toPx()) }; a += 1.2f; k-- }
        }
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(top = 22.dp, bottom = padding.calculateBottomPadding() + 40.dp)) {
            items(YouTube.genres.size, { YouTube.genres[it] }) { i ->
                val genre = YouTube.genres[i]
                val touch = remember { MutableInteractionSource() }
                val held by touch.collectIsPressedAsState()
                val press by animateFloatAsState(if (held) 1f else 0f, spring(.4f, 600f), label = "press")
                Click(held)
                fun far(): Float { val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i } ?: return 0f; return item.offset - list.layoutInfo.viewportStartOffset + item.size / 2f }
                Row(
                    Modifier.fillMaxWidth().height(pitch).graphicsLayer {
                        val r = big.toPx(); val y = far() - eye.toPx()
                        // Rows keep their place down the screen and swing onto the curve.
                        val angle = asin((y / r).coerceIn(-1f, 1f))
                        transformOrigin = TransformOrigin(0f, .5f)
                        translationX = edge.toPx() - r * (1 - cos(angle)) + 8.dp.toPx() + press * 6.dp.toPx()
                        rotationZ = angle * 180f / PI.toFloat() * .8f
                        val near = 1f - (abs(y) / (size.height * 3.6f)).coerceIn(0f, 1f)
                        val s = .8f + .24f * near; scaleX = s; scaleY = s
                        alpha = .5f + .5f * near
                    }.clickable(touch, null, onClickLabel = "Open ${genreName(genre)}") { shell.go(ChartRoute(genre)) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(62.dp).clip(CircleShape).background(Ink.Glass).border(1.dp, Ink.Line, CircleShape)) {
                        DotPicture(covers[genre], 26, 26, Modifier.fillMaxSize())
                        Canvas(Modifier.fillMaxSize()) { drawCircle(Color.Black, 7.dp.toPx()); drawCircle(Color.White.copy(alpha = .5f), 7.dp.toPx(), style = Stroke(1.dp.toPx())) }
                    }
                    Text(genreName(genre), Modifier.padding(start = 15.dp), Ink.Text, style = Type.big(33), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun PadFace(name: String, art: String?, on: Boolean = false) = Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
    Glass(Modifier.fillMaxWidth().weight(1f)) { DotPicture(art, 28, 24, Modifier.fillMaxSize()) }
    Text(name, Modifier.padding(top = 9.dp, start = 4.dp, end = 4.dp), if (on) Ink.Needle else Ink.Text, style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Results(r: SearchResults, padding: PaddingValues) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val episodes = if (shell.searchTab == 5) load("episodes:${r.query}", 300_000) {
        delay(250)
        YouTube.episodes(r.query)
    } else null
    val people = if (session != null && shell.searchTab == 4) load("people:${r.query}", 60_000) { shell.cloud.people(r.query) } else null
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().filter { it.state == "done" }.map { it.trackId }.toSet()

    fun LazyListScope.songs(list: List<Track>, prefix: String, queue: List<Track> = list) = items(list.size, { "$prefix ${list[it].id}" }) { i ->
        TrackRow(list[i], playing = now.track?.id == list[i].id, saved = list[i].id in saved, onMore = { shell.sheet = Sheet.TrackMenu(list[i]) }) {
            shell.graph.prefs.addSearch(r.query)
            shell.player.play(queue, queue.indexOf(list[i]).coerceAtLeast(0))
        }
    }

    val list = rememberLazyListState()
    var dragged by remember(r.query) { mutableStateOf(false) }
    LaunchedEffect(list, r.query) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged = true } }
    val total = r.library.size + r.tracks.size + r.albums.size + r.artists.size
    LaunchedEffect(total) {
        // A slow source adds its songs above the section that's already on screen. Left alone the list
        // stays pinned to that section and the new results sit hidden above it, so come back to the top.
        if (!dragged && list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }

    Column(Modifier.fillMaxSize()) {
        Tabs(listOf("All", "Songs", "Releases", "Artists", "People", "Podcasts"), shell.searchTab, Modifier.padding(top = 12.dp)) { shell.searchTab = it }
        LazyColumn(Modifier.weight(1f), list, contentPadding = padding) {
            val songs = r.tracks.filter { t -> r.library.none { it.id == t.id } }
            when (shell.searchTab) {
                0 -> {
                    val exact = r.artists.firstOrNull { it.name.equals(r.query, true) }
                    val top = r.library.firstOrNull() ?: songs.firstOrNull()
                    if (exact != null) item("top artist") { TopResult(exact.name, "Artist", exact.art, true) { shell.graph.prefs.addSearch(r.query); shell.go(ArtistRoute(exact.id)) } }
                    else if (top != null) item("top") { TopResult(top.title, top.artist, top.art, false, now.track?.id == top.id) { shell.graph.prefs.addSearch(r.query); shell.player.play(r.library + songs) } }
                    if (r.library.isNotEmpty()) { item { SectionTitle("In your library") }; songs(r.library.take(4), "library") }
                    val more = if (exact == null && r.library.isEmpty()) songs.drop(1) else songs
                    if (more.isNotEmpty()) {
                        item { SectionTitle("Songs", action = "See all".takeIf { more.size > 5 }) { shell.searchTab = 1 } }
                        songs(more.take(5), "songs", more)
                    }
                    if (r.artists.isNotEmpty()) item("artists") {
                        SectionTitle("Artists")
                        Shelf(r.artists.take(10), { it.id }, 12.dp) { a -> Portrait(a.name, a.art, Modifier.width(118.dp)) { shell.go(ArtistRoute(a.id)) } }
                    }
                    if (r.albums.isNotEmpty()) item("albums") {
                        SectionTitle("Albums and playlists", action = "See all".takeIf { r.albums.size > 4 }) { shell.searchTab = 2 }
                        Cases(r.albums.take(12), "found")
                    }
                }
                1 -> songs(r.library + songs, "all")
                2 -> items(r.albums.size, { r.albums[it].id }) { i ->
                    val a = r.albums[i]
                    ListRow(a.title, a.artist, if (a.isPlaylist) "Playlist" else "Album", { shell.open(a) }) { JewelCase(a.art, it) }
                }
                3 -> items(r.artists.size, { r.artists[it].id }) { i ->
                    val a = r.artists[i]
                    ListRow(a.name, if (a.followers > 0) count(a.followers, "follower") else "Artist", null, { shell.go(ArtistRoute(a.id)) }) { m -> Glass(m) { DotPicture(a.art, 30, 30, Modifier.fillMaxSize(), a.name) } }
                }
                5 -> when {
                    episodes is Load.Failed -> item { Notice("Couldn’t find episodes", episodes.message, action = "Retry") { shell.reload("episodes:${r.query}") } }
                    episodes?.value == null -> item { RowPlaceholders() }
                    else -> {
                        val found = episodes.value.orEmpty()
                        if (found.isEmpty()) item { Notice("No episodes found", "Try a show name or episode title.") }
                        else {
                            val shows=found.filter { it.showId!=null }.distinctBy { it.showId }.take(5)
                            if(shows.isNotEmpty()) item {
                                SectionTitle("Shows")
                                LazyRow(contentPadding=PaddingValues(horizontal=Gutter),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                    for(t in shows) item(t.showId){Action(t.artist.take(42),primary=false){shell.go(ShowRoute(t.showId!!,t.artist))}}
                                }
                            }
                            item { SectionTitle("Podcast episodes") }
                            items(found.size, { found[it].id }) { i ->
                                val episode = found[i]
                                TrackRow(episode, playing = episode.id == now.track?.id, saved = episode.id in saved,
                                    onMore = { shell.sheet = Sheet.TrackMenu(episode) }) {
                                    shell.graph.prefs.addSearch(r.query)
                                    shell.player.play(listOf(episode))
                                }
                            }
                        }
                    }
                }
                4 -> when {
                    session == null -> item { Notice("Find your friends", "Looking people up needs an account, and this build has no server for them.") }
                    people is Load.Failed -> item { Notice("Couldn't search people", people.message, action = "Try again") { shell.reload("people:${r.query}") } }
                    people?.value?.isEmpty() == true -> item { Notice("Nobody by that name", "Try their exact handle.") }
                    else -> people?.value?.let { found -> items(found.size, { found[it].handle }) { PersonRow(found[it]) } }
                }
            }
            if (shell.searchTab < 4) {
                val none = when (shell.searchTab) { 0 -> r.empty; 1 -> r.library.isEmpty() && songs.isEmpty(); 2 -> r.albums.isEmpty(); else -> r.artists.isEmpty() }
                if (none && r.pending > 0) item { RowPlaceholders() }
                else if (none && r.failed.isEmpty()) item { Notice("No matches for “${r.query}”", "Check the spelling, or try fewer words.") }
                if (r.failed.isNotEmpty()) item("failed") {
                    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (r.pending == 0 && r.empty) "Couldn't reach YouTube Music. Songs you've saved still play." else "${r.failed.joinToString(" and ")} didn't respond", Modifier.weight(1f), Ink.Soft, style = Type.Small)
                        Text("Try again", Modifier.clickable { val q = shell.query; shell.results = null; shell.act { shell.catalog.search(q.trim()).collect { if (shell.query == q) shell.results = it } } }.padding(12.dp), style = Type.Button)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Genre labels, written the way people say them. */
fun genreName(key: String) = when (key) { "Hip-Hop/Rap" -> "Hip-Hop"; "R&B/Soul" -> "R&B and soul"; else -> key }

fun sourceLabel(id: String) = app.stratos.data.sourceName(id)

@Composable
private fun TopResult(title: String, detail: String, art: String?, portrait: Boolean, playing: Boolean = false, onClick: () -> Unit) =
    Glass(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp).height(140.dp).clickable(onClick = onClick)) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            DotPicture(art, 44, 44, Modifier.fillMaxHeight().aspectRatio(1f))
            Column(Modifier.weight(1f).padding(14.dp)) {
                Text(title, color = Ink.Glow, style = Type.big(21), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, Modifier.padding(top = 5.dp), Ink.GlowSoft, style = Type.Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!portrait) Text(if (playing) "Playing" else "Tap to play", Modifier.padding(top = 2.dp), Ink.GlowSoft, style = Type.Figure)
            }
        }
    }

@Composable
fun ListRow(title: String, detail: String, end: String?, onClick: () -> Unit, modifier: Modifier = Modifier, art: @Composable (Modifier) -> Unit) =
    Row(modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        art(Modifier.size(64.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 10.dp)) {
            Text(title, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, Modifier.padding(top = 3.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (end != null) Text(end, color = Ink.Faint, style = Type.Small, maxLines = 1)
    }

@Composable
fun PersonRow(person: Person) {
    val shell = LocalShell.current
    ListRow(person.name, "@${person.handle}", count(person.followers, "follower"), { shell.go(PersonRoute(person.handle)) }) { Initial(person.name, it, face = person.face) }
}

/** People have no uploaded picture, so their initial is lit up on glass. */
@Composable
fun Initial(name: String, modifier: Modifier = Modifier, big: Boolean = false, framed: Boolean = true, face: String = "") = Glass(modifier, if (framed) Corner.Glass else 0.dp, Alignment.Center, framed) {
    Canvas(Modifier.fillMaxSize()) {
        // Everyone's pattern comes from their own name, until they ask for another.
        val seed = face.ifEmpty { name }.trim().lowercase().hashCode(); val n = 9; val cell = size.width / n; val rows = (size.height / cell).roundToInt()
        for (r in 0 until rows) for (c in 0 until n) {
            val bit = (seed * 31 + r * 7919 + minOf(c, n - 1 - c) * 104729).let { it xor (it ushr 13) } * 1274126177
            val v = ((bit ushr 16) and 7) / 7f
            drawRoundRect(heat(v * .75f).copy(alpha = .55f), Offset((c + .5f - .38f * v) * cell, (r + .5f - .38f * v) * cell), Size(cell * .76f * v, cell * .76f * v), CornerRadius.Zero)
        }
    }
    val first = remember(name) {
        // One visible character, which for an emoji can be several.
        val text = name.trim()
        val end = android.icu.text.BreakIterator.getCharacterInstance().run { setText(text); next() }
        if (end > 0) text.substring(0, end).uppercase() else ""
    }
    Text(first, color = Ink.Glow, style = Type.big(if (big) 50 else 23))
}
