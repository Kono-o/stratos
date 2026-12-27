package app.stratos.ui

import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.cloud.Person
import app.stratos.data.Track
import app.stratos.source.Audius
import app.stratos.source.SearchResults
import app.stratos.source.attempt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val focus = LocalFocusManager.current
    val query = shell.query.trim()

    LaunchedEffect(query) {
        if (query.length < 2) { shell.results = null; return@LaunchedEffect }
        if (shell.results?.query == query && shell.results?.pending == 0) return@LaunchedEffect
        delay(350)
        shell.catalog.search(query).collect { shell.results = it }
    }

    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTitle("Search")
        Field(
            shell.query, { shell.query = it }, "Songs, artists, albums or people", Modifier.padding(horizontal = Gutter), R.drawable.ic_search,
            KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.None),
            KeyboardActions(onSearch = { focus.clearFocus(); shell.graph.prefs.addSearch(query) }),
        ) { if (shell.query.isNotEmpty()) IconButton(R.drawable.ic_close, "Clear search", tint = Ink.GlowSoft, size = 20.dp) { shell.query = "" } }
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        val results = shell.results
        if (query.length < 2) Browse(bottom) else if (results != null) Results(results, bottom) else RowPlaceholders()
    }
}

@Composable
private fun Browse(padding: PaddingValues) {
    val shell = LocalShell.current
    val searches = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).searches
    // Each genre is fronted by the artwork of whatever leads its chart this week.
    val covers = load("genre covers", 6 * 3_600_000L) {
        coroutineScope {
            Audius.genres.map { g -> async { g to attempt { shell.catalog.trending(g).firstNotNullOfOrNull { it.art } } } }.associate { it.await() }
        }
    }.value.orEmpty()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        if (searches.isNotEmpty()) {
            item { SectionTitle("Recent", action = "Clear") { shell.graph.prefs.update { it.copy(searches = emptyList()) } } }
            items(searches.take(4).size, { "recent ${searches[it]}" }) { i ->
                Row(Modifier.fillMaxWidth().clickable { shell.query = searches[i] }.heightIn(min = 48.dp).padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.ic_history, tint = Ink.Faint, size = 20.dp)
                    Text(searches[i], Modifier.weight(1f).padding(horizontal = 14.dp), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(R.drawable.ic_close, "Remove ${searches[i]}", tint = Ink.Faint, size = 18.dp) {
                        shell.graph.prefs.update { s -> s.copy(searches = s.searches - searches[i]) }
                    }
                }
            }
        }
        item { SectionTitle("Browse by genre") }
        val rows = Audius.genres.chunked(3)
        items(rows.size, { rows[it].first() }) { i ->
            Row(Modifier.padding(horizontal = Gutter - 2.dp).padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
                rows[i].forEach { genre -> Pad(genreName(genre), covers[genre], Modifier.weight(1f)) { shell.go(ChartRoute(genre)) } }
                repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

/** A pad, like on a drum machine, with a window onto whatever leads that chart this week. */
@Composable
private fun Pad(name: String, art: String?, modifier: Modifier, onClick: () -> Unit) = Key(name, modifier.aspectRatio(.93f), radius = 9.dp, onClick = onClick) {
    Column(Modifier.fillMaxSize().padding(start = 9.dp, end = 9.dp, top = 12.dp, bottom = 5.dp)) {
        Glass(Modifier.fillMaxWidth().weight(1f), 6.dp) { DotPicture(art, 30, 22, Modifier.fillMaxSize()) }
        Text(name, Modifier.padding(top = 7.dp, start = 1.dp), style = Type.Tile.copy(fontSize = Type.Tile.fontSize * .92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Results(r: SearchResults, padding: PaddingValues) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val people = if (session != null) load("people:${r.query}", 60_000) { shell.cloud.people(r.query) } else null
    val saved = shell.library.downloads.watch(emptyList()).filter { it.state == "done" }.map { it.trackId }.toSet()

    fun LazyListScope.songs(list: List<Track>, prefix: String, queue: List<Track> = list) = items(list.size, { "$prefix ${list[it].id}" }) { i ->
        TrackRow(list[i], playing = now.track?.id == list[i].id, saved = list[i].id in saved, onMore = { shell.sheet = Sheet.TrackMenu(list[i]) }) {
            shell.graph.prefs.addSearch(r.query)
            shell.player.play(queue, queue.indexOf(list[i]).coerceAtLeast(0))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Tabs(listOf("All", "Songs", "Albums", "Artists", "People"), shell.searchTab, Modifier.padding(top = 12.dp)) { shell.searchTab = it }
        LazyColumn(Modifier.weight(1f), contentPadding = padding) {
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
                        Cases(r.albums.take(12))
                    }
                }
                1 -> songs(r.library + songs, "all")
                2 -> items(r.albums.size, { r.albums[it].id }) { i ->
                    val a = r.albums[i]
                    ListRow(a.title, a.artist, sourceLabel(a.id), { shell.open(a) }) { JewelCase(a.art, it) }
                }
                3 -> items(r.artists.size, { r.artists[it].id }) { i ->
                    val a = r.artists[i]
                    ListRow(a.name, if (a.followers > 0) count(a.followers, "follower") else "Artist", null, { shell.go(ArtistRoute(a.id)) }) { m -> Glass(m, 7.dp) { DotPicture(a.art, 30, 30, Modifier.fillMaxSize()) } }
                }
                4 -> when {
                    session == null -> item { Notice("Find your friends", "Sign in to look people up and follow their playlists.", action = "Sign in") { shell.go(AuthRoute()) } }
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
                        Text(if (r.pending == 0 && r.empty) "Couldn't reach any music sources. Songs you've saved still play." else "${r.failed.joinToString(" and ")} didn't respond", Modifier.weight(1f), Ink.Soft, style = Type.Small)
                        Text("Try again", Modifier.clickable { val q = shell.query; shell.results = null; shell.act { shell.catalog.search(q.trim()).collect { if (shell.query == q) shell.results = it } } }.padding(12.dp), style = Type.Button)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Audius's own genre keys, written the way people say them. */
fun genreName(key: String) = when (key) { "Hip-Hop/Rap" -> "Hip-Hop"; "R&B/Soul" -> "R&B and soul"; else -> key }

fun sourceLabel(id: String) = app.stratos.data.sourceName(id)

@Composable
private fun TopResult(title: String, detail: String, art: String?, portrait: Boolean, playing: Boolean = false, onClick: () -> Unit) =
    Glass(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp).height(132.dp).clickable(onClick = onClick), 12.dp) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            DotPicture(art, 44, 44, Modifier.fillMaxHeight().aspectRatio(1f))
            Column(Modifier.weight(1f).padding(14.dp)) {
                Text(title, color = Ink.Glow, style = Type.dots(25), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, Modifier.padding(top = 5.dp), Ink.GlowSoft, style = Type.Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    ListRow(person.name, "@${person.handle}", count(person.followers, "follower"), { shell.go(PersonRoute(person.handle)) }) { Initial(person.name, it) }
}

/** People have no uploaded picture, so their initial is lit up on glass. */
@Composable
fun Initial(name: String, modifier: Modifier = Modifier, big: Boolean = false) = Glass(modifier, if (big) 12.dp else 7.dp, Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
        // Everyone's pattern comes from their own name.
        val seed = name.trim().lowercase().hashCode(); val n = 9; val cell = size.width / n
        for (r in 0 until n) for (c in 0 until n) {
            val bit = (seed * 31 + r * 7919 + minOf(c, n - 1 - c) * 104729).let { it xor (it ushr 13) } * 1274126177
            val v = ((bit ushr 16) and 7) / 7f
            drawRect(heat(v * .75f).copy(alpha = .5f), Offset((c + .5f - .36f * v) * cell, (r + .5f - .36f * v) * cell), Size(cell * .72f * v, cell * .72f * v))
        }
    }
    Text(name.trim().take(1).uppercase(), color = Ink.Glow, style = Type.dots(if (big) 76 else 34))
}
