package app.stratos.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.Album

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
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 2.dp, top = 8.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.wordmark), "Stratos", Modifier.height(24.dp), Ink.Text)
                Spacer(Modifier.weight(1f))
                IconKey(R.drawable.ic_history, "Listening history", size = 42.dp) { shell.go(HistoryRoute) }
                IconKey(R.drawable.ic_settings, "Settings", size = 42.dp) { shell.go(SettingsRoute) }
            }
        }

        // Until there's a history, this week's chart fills the crate.
        val crate = history.ifEmpty { trending.value.orEmpty().take(12) }
        if (recent != null) item("recent") {
            SectionTitle(if (history.isEmpty()) "Start here" else "Recently played", first = true)
            if (crate.isNotEmpty()) Flow(crate, now.track?.id) { i -> if (crate[i].id == now.track?.id) shell.player.toggle() else shell.player.play(crate, i) }
            else if (trending is Load.Failed) Notice("Nothing to show yet", trending.message, action = "Try again") { listOf("trending", "albums", "open").forEach(shell::reload) }
            else Box(Modifier.fillMaxWidth().height(272.dp), Alignment.Center) { JewelCase(null, Modifier.width(206.dp)) }
        }

        item("playlists") {
            SectionTitle("Your playlists", action = "All".takeIf { playlists.size > 2 }) { shell.libraryTab = 0; shell.go(LibraryRoute) }
            Shelf(playlists, { it.id }, trailing = {
                Column(Modifier.width(150.dp).aspectRatio(1.02f).well(8.dp).clickable { shell.sheet = Sheet.NewPlaylist() }, Arrangement.Center, Alignment.CenterHorizontally) {
                    Glyph(R.drawable.ic_add, tint = Ink.Soft, size = 28.dp)
                    Text("New playlist", Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Tile)
                }
            }) { p -> MiniDisc(p.id, p.name, count(p.count, "song"), p.covers, Modifier.width(150.dp).clickable { shell.go(PlaylistRoute(p.id)) }) }
        }

        if (albums.isNotEmpty()) item("saved albums") {
            SectionTitle("Your albums", action = "All".takeIf { albums.size > 5 }) { shell.libraryTab = 2; shell.go(LibraryRoute) }
            Rack(albums.take(6)) { a -> Spine(a.title, a.artist, a.art) { shell.open(a) } }
        }

        if (artists.isNotEmpty()) item("artists") {
            SectionTitle("Favourite artists", action = "All".takeIf { artists.size > 7 }) { shell.libraryTab = 3; shell.go(LibraryRoute) }
            Web(artists, Modifier.padding(horizontal = Gutter).fillMaxWidth().height(listOf(120, 190, 250, 290, 310, 330, 350)[artists.size.coerceAtMost(7) - 1].dp)) { shell.go(ArtistRoute(it.id)) }
        }

        feed?.value?.takeIf { it.isNotEmpty() }?.let { lists ->
            item("feed") {
                SectionTitle("From people you follow")
                Shelf(lists, { it.id }) { p -> MiniDisc(p.id, p.name, p.ownerName, p.covers, Modifier.width(150.dp).clickable { shell.go(SharedRoute(p.id)) }) }
            }
        }
        own?.value?.takeIf { it.isNotEmpty() }?.let { found -> item("server") { SectionTitle("New on your server"); Cases(found) } }

        trending.value?.let { chart ->
            item("trending") {
                SectionTitle("Trending this week", action = "All") { shell.go(ChartRoute()) }
                Glass(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        chart.take(6).forEachIndexed { i, t -> TrackRow(t, number = i + 1, showArt = false, playing = now.track?.id == t.id, onMore = { shell.sheet = Sheet.TrackMenu(t) }) { shell.player.play(chart, i) } }
                    }
                }
            }
        }
        fresh.value?.takeIf { it.isNotEmpty() }?.let { found -> item("albums") { SectionTitle("Popular albums"); Cases(found) } }
        open.value?.takeIf { it.isNotEmpty() }?.let { found -> item("open") { SectionTitle("Free to keep"); Cases(found) } }
        item("end") { Spacer(Modifier.height(30.dp)) }
    }
}

/** A row of albums in their cases. */
@Composable
fun Cases(albums: List<Album>, detail: (Album) -> String? = { it.artist }) {
    val shell = LocalShell.current
    Shelf(albums, { it.id }, 16.dp) { a -> Card(a.title, detail(a), 154.dp, { shell.open(a) }) { JewelCase(a.art, it) } }
}
