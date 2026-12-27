package app.stratos.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.Track

@Composable
fun HomeScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val library = shell.library
    val recent = remember { library.recent(12) }.watch(null)
    val playlists = library.playlists.watch(emptyList())
    val albums = library.albums.watch(emptyList())
    val artists = library.artists.watch(emptyList())
    val session = shell.cloud.session.watch(null)
    val server = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).server
    val now = shell.player.now.watch(shell.player.now.value)

    val trending = load("trending") { shell.catalog.trending() }
    val fresh = load("albums") { shell.catalog.newAlbums() }
    val open = load("open") { shell.catalog.openReleases() }
    val own = if (server != null) load("server") { shell.catalog.serverAlbums() } else null
    val feed = if (session != null) load("feed:${session.handle}", 60_000) { shell.cloud.feed() } else null
    val history = recent.orEmpty()

    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = padding) {
        item("top") {
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.wordmark), "Stratos", Modifier.height(27.dp))
                Spacer(Modifier.weight(1f))
                IconButton(R.drawable.ic_history, "Listening history") { shell.go(HistoryRoute) }
                IconButton(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) }
            }
        }

        // Until there's a history, the top of the chart takes the lead spot.
        val lead = history.firstOrNull() ?: trending.value?.firstOrNull()
        if (recent != null) item("lead") {
            SectionTitle(if (history.isEmpty()) "Start here" else "Recently played", first = true)
            if (lead != null) Lead(lead, now.playing && now.track?.id == lead.id) {
                if (now.track?.id == lead.id) shell.player.toggle()
                else shell.player.play(history.ifEmpty { trending.value.orEmpty() })
            } else if (trending is Load.Failed) Notice("Nothing to show yet", trending.message, action = "Try again") { listOf("trending", "albums", "open").forEach(shell::reload) }
            else Box(Modifier.padding(horizontal = Gutter)) { Hatch(Modifier.fillMaxWidth().height(148.dp).background(Ink.Raised)) }
        }
        if (history.size > 1) item("recent") {
            Box(Modifier.padding(top = 18.dp)) {
                Shelf(history.drop(1), { it.id }) { track ->
                    Card(track.title, track.artist, 112.dp, { shell.player.play(history, history.indexOf(track)) }) { Art(track.art, it) }
                }
            }
        }

        item("playlists") {
            SectionTitle("Your playlists", action = "See all".takeIf { playlists.size > 2 }) { shell.libraryTab = 0; shell.go(LibraryRoute) }
            Shelf(playlists, { it.id }, trailing = {
                Column(Modifier.width(148.dp).clickable { shell.sheet = Sheet.NewPlaylist() }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Ink.Raised), Alignment.Center) { Glyph(R.drawable.ic_add, size = 32.dp) }
                    Text("New playlist", Modifier.padding(top = 10.dp), style = Type.Row)
                }
            }) { p -> Card(p.name, count(p.count, "song"), 148.dp, { shell.go(PlaylistRoute(p.id)) }) { Covers(p.covers, it) } }
        }

        if (albums.isNotEmpty()) item("saved albums") {
            SectionTitle("Your albums", action = "See all".takeIf { albums.size > 2 }) { shell.libraryTab = 2; shell.go(LibraryRoute) }
            Shelf(albums.take(12), { it.id }) { a -> Card(a.title, a.artist, 148.dp, { shell.open(a) }) { Art(a.art, it) } }
        }

        if (artists.isNotEmpty()) item("artists") {
            SectionTitle("Favourite artists", action = "See all".takeIf { artists.size > 3 }) { shell.libraryTab = 3; shell.go(LibraryRoute) }
            Shelf(artists.take(12), { it.id }, 10.dp) { a -> Portrait(a.name, a.art, Modifier.size(120.dp, 164.dp)) { shell.go(ArtistRoute(a.id)) } }
        }

        feed?.value?.takeIf { it.isNotEmpty() }?.let { lists ->
            item("feed") {
                SectionTitle("From people you follow")
                Shelf(lists, { it.id }) { p -> Card(p.name, p.ownerName, 148.dp, { shell.go(SharedRoute(p.id)) }) { Covers(p.covers, it) } }
            }
        }
        own?.value?.takeIf { it.isNotEmpty() }?.let { found ->
            item("server") {
                SectionTitle("New on your server")
                Shelf(found, { it.id }) { a -> Card(a.title, a.artist, 148.dp, { shell.open(a) }) { Art(a.art, it) } }
            }
        }

        trending.value?.let { chart ->
            item("trending title") { SectionTitle("Trending this week", action = "See all") { shell.go(ChartRoute()) } }
            items(minOf(5, chart.size), { "chart ${chart[it].id}" }) { i ->
                TrackRow(chart[i], number = i + 1, playing = now.track?.id == chart[i].id, onMore = { shell.sheet = Sheet.TrackMenu(chart[i]) }) { shell.player.play(chart, i) }
            }
        }
        fresh.value?.takeIf { it.isNotEmpty() }?.let { found ->
            item("albums") {
                SectionTitle("Popular albums")
                Shelf(found, { it.id }) { a -> Card(a.title, a.artist, 148.dp, { shell.open(a) }) { Art(a.art, it) } }
            }
        }
        open.value?.takeIf { it.isNotEmpty() }?.let { found ->
            item("open") {
                SectionTitle("Free to keep")
                Shelf(found, { it.id }) { a -> Card(a.title, a.artist, 148.dp, { shell.open(a) }) { Art(a.art, it) } }
            }
        }
        item("end") { Spacer(Modifier.height(28.dp)) }
    }
}

@Composable
private fun Lead(track: Track, playing: Boolean, onPlay: () -> Unit) {
    val shell = LocalShell.current
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter).height(156.dp).background(Ink.Raised).clickable(onClickLabel = "Play", onClick = onPlay)) {
        Art(track.art, Modifier.size(156.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp, top = 14.dp)) {
            Text(track.title, Modifier.padding(end = 12.dp), style = Type.Lead.copy(fontSize = Type.Section.fontSize, lineHeight = Type.Section.lineHeight * .94f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(track.artist, Modifier.padding(top = 4.dp, end = 12.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (track.durationMs > 0) clock(track.durationMs) else "", Modifier.weight(1f), Ink.Faint, style = Type.Figure)
                IconButton(R.drawable.ic_more_vert, "More options for ${track.title}", tint = Ink.Soft, size = 20.dp) { shell.sheet = Sheet.TrackMenu(track) }
                Box(
                    Modifier.size(52.dp).background(if (playing) Ink.Signal else Ink.White).clickable(onClick = onPlay)
                        .semantics { contentDescription = if (playing) "Pause" else "Play ${track.title}" },
                    Alignment.Center,
                ) { Glyph(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, tint = Ink.Black, size = 28.dp) }
            }
        }
    }
}
