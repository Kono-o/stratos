package app.stratos.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.Album
import app.stratos.data.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

@Composable
fun HomeScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val library = shell.library
    val recent = library.keep("recent") { library.recent(12) }.watch(null)
    val playlists = library.keep("playlists") { library.playlists }.watch(null).orEmpty()
    val albums = library.keep("albums") { library.albums }.watch(null).orEmpty()
    val artists = library.keep("artists") { library.artists }.watch(null).orEmpty()
    val session = shell.cloud.session.watch(null)
    val now = shell.player.now.watch(shell.player.now.value)

    val privacy = shell.graph.prefs.privacy
    val incognito = privacy.session.watch(privacy.session.value).active
    val settings = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
    val offline = settings.offlineMode
    val episodes = if (incognito) emptyList() else library.keep("episodes:$offline") {
        library.dao.unfinishedEpisodes(offline)
    }.watch(null).orEmpty()
    val tastes = settings.tastes
    val local = if (offline) library.keep("downloaded tracks") { library.downloadedTracks }.watch(null).orEmpty() else emptyList()
    val ids = if (offline) library.keep("downloads") { library.downloads }.watch(null).orEmpty().filter { it.state == "done" }.mapTo(hashSetOf()) { it.trackId } else emptySet()
    val chartKey = if (tastes.isEmpty()) "trending" else "mix:" + tastes.joinToString()
    val chart = if (offline) Load.Ready(local.filter { it.id in ids }.take(12)) else load(chartKey) { if (tastes.isEmpty()) shell.catalog.trending() else mix(tastes, shell.catalog::trending) }
    val fresh = if (offline) Load.Ready(emptyList<Album>()) else load("albums") { shell.catalog.newAlbums() }
    val feed = if (session != null && !offline) load("feed:${session.handle}", 60_000) { shell.cloud.feed() } else null
    val likes = library.keep("likes") { library.likes }.watch(null).orEmpty()
    val history = recent.orEmpty().filter { !offline || it.id in ids }

    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = padding) {
        item("top") {
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 4.dp, top = 10.dp, bottom = 2.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.wordmark), "Stratos", Modifier.height(46.dp), Ink.Text)
                Spacer(Modifier.weight(1f))
                IconKey(R.drawable.ic_history, "Listening history") { shell.go(HistoryRoute) }
                IconKey(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) }
            }
        }

        if (offline) item("offlineMode") {
            SettingRow("Offline mode is on", "Tap to reconnect and resume sync", icon = R.drawable.ic_download_done) { shell.graph.setOffline(false) }
        }
        if (incognito) item("incognito") {
            SettingRow("Incognito is on", "Tap to resume history") { shell.setPrivate(false) }
        }

        // Until there's enough of a history, the chart fills up the spindle.
        val young = history.size < 6
        val crate = if (young) (history + chart.value.orEmpty()).filterNot { it.isEpisode }.distinctBy { it.id }.take(12) else history
        if (recent != null) item("recent") {
            SectionTitle(if (young) "On rotation" else "Recently played", first = true)
            if (crate.isNotEmpty()) Spindle(crate, now.track?.id, now.playing) { i -> if (crate[i].id == now.track?.id) shell.player.toggle() else shell.player.play(crate, i) }
            else if (chart is Load.Failed) Notice("Nothing to show yet", chart.message, action = "Try again") { listOf(chartKey, "albums").forEach(shell::reload) }
            else Box(Modifier.fillMaxWidth().height(336.dp), Alignment.TopCenter) { Disc(null, Modifier.width(236.dp)) }
        }

        item("shortcuts") {
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter - 2.dp).padding(top = 6.dp), Arrangement.spacedBy(9.dp)) {
                Shortcut("Liked", R.drawable.ic_favorite) { shell.libraryTab = 1; shell.go(LibraryRoute) }
                Shortcut("Offline", R.drawable.ic_download_done) { shell.libraryTab = 4; shell.go(LibraryRoute) }
                Shortcut("Shuffle", R.drawable.ic_shuffle) {
                    val pool = (likes + history).filterNot { it.isEpisode }.distinctBy { it.id }.ifEmpty { crate }
                    if (pool.isEmpty()) shell.graph.say("Nothing to shuffle yet") else shell.player.play(pool, shuffle = true)
                }
                Shortcut("Add", R.drawable.ic_add) { shell.sheet = Sheet.AddMusic }
            }
        }

        if(!incognito && settings.shows.isNotEmpty()) item("shows") {
            SectionTitle("Followed podcasts")
            androidx.compose.foundation.lazy.LazyRow(contentPadding=PaddingValues(horizontal=Gutter),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                for((id,name) in settings.shows) item(id) {
                    Action(name.take(42),primary=false){shell.go(ShowRoute(id,name))}
                }
            }
        }
        if (episodes.isNotEmpty()) {
            item("episodes") { SectionTitle("Continue listening") }
            for (row in episodes) {
                val episode = app.stratos.data.decodeTrack(row.json)?.takeIf { it.isEpisode } ?: continue
                item("episode:${episode.id}") {
                    TrackRow(episode, playing = now.track?.id == episode.id,
                        detail = "${clock(row.positionMs)} · ${episode.artist}",
                        onMore = { shell.sheet = Sheet.TrackMenu(episode) }) {
                        if (now.track?.id == episode.id && now.playing) shell.playerOpen = true else shell.player.play(listOf(episode))
                    }
                }
            }
        }
        if (!incognito) item("discover") { SettingRow("Made for you", "Discover songs or revisit old favorites", icon = R.drawable.ic_shuffle) { shell.go(ListeningRoute(true)) } }
        item("playlists") {
            SectionTitle("Your playlists", action = "See all".takeIf { playlists.size > 2 }) { shell.libraryTab = 0; shell.go(LibraryRoute) }
            if (playlists.isEmpty()) {
                Key("New playlist", Modifier.padding(horizontal = Gutter).fillMaxWidth().height(74.dp), radius = Corner.Panel, onClick = { shell.sheet = Sheet.NewPlaylist() }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Glyph(R.drawable.ic_add, tint = Ink.Needle, size = 24.dp)
                        Text("New playlist", style = Type.Button)
                    }
                }
            } else Shelf(playlists, { it.id }, trailing = {
                NewPlaylist(Modifier.width(156.dp))
            }) { p -> MiniDisc(p.id, p.name, count(p.count, "song"), p.covers, Modifier.width(156.dp).presses { shell.go(PlaylistRoute(p.id)) }) }
        }

        if (artists.isNotEmpty()) item("artists") {
            SectionTitle("Favourite artists", action = "See all".takeIf { artists.size > 7 }) { shell.libraryTab = 3; shell.go(LibraryRoute) }
            if(!offline) SettingRow("Artist releases","Browse releases from the artists you follow") { shell.go(ReleasesRoute) }
            Reels(artists, now.playing) { shell.go(ArtistRoute(it.id)) }
        }

        if (albums.isNotEmpty()) item("saved albums") {
            SectionTitle("Your albums", action = "See all".takeIf { albums.size > 5 }) { shell.libraryTab = 2; shell.go(LibraryRoute) }
            Stack(albums.take(5)) { a -> Slab(a.title, a.artist, a.art) { shell.open(a) } }
        }

        feed?.value?.takeIf { it.isNotEmpty() }?.let { lists ->
            item("feed") {
                SectionTitle("From people you follow")
                Shelf(lists, { it.id }) { p -> MiniDisc(p.id, p.name, p.ownerName, p.covers, Modifier.width(156.dp).presses { shell.go(SharedRoute(p.id)) }) }
            }
        }

        if (!offline) chart.value?.takeIf { it.isNotEmpty() && history.isNotEmpty() }?.let { list ->
            item("chart") {
                SectionTitle(if (tastes.isEmpty()) "Discover songs" else "Popular in your genres", action = "See all") { shell.go(ChartRoute()) }
                Column { list.take(5).forEachIndexed { i, t -> TrackRow(t, playing = now.track?.id == t.id, onMore = { shell.sheet = Sheet.TrackMenu(t) }) { shell.player.play(list, i) } } }
            }
        }
        fresh.value?.takeIf { it.isNotEmpty() }?.let { found -> item("albums") { SectionTitle("New releases"); Cases(found, "popular") } }
        item("end") { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
fun NewPlaylist(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    Column(modifier.aspectRatio(.94f).well().clip(RoundedCornerShape(Corner.Key)).clickable { shell.sheet = Sheet.NewPlaylist() }, Arrangement.Center, Alignment.CenterHorizontally) {
        Glyph(R.drawable.ic_add, tint = Ink.Soft, size = 28.dp)
        Text("New playlist", Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Tab)
    }
}

@Composable
private fun RowScope.Shortcut(label: String, icon: Int, onClick: () -> Unit) = Key(label, Modifier.weight(1f).height(72.dp), radius = 28.dp, onClick = onClick) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Glyph(icon, tint = Ink.Needle, size = 23.dp)
        Text(label, Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Nav, maxLines = 1)
    }
}

/** One from each genre's chart in turn, so no genre crowds out the others. */
suspend fun mix(genres: List<String>, chart: suspend (String) -> List<Track>): List<Track> = coroutineScope {
    val charts = genres.take(5).map { g -> async { runCatching { chart(g) } } }.awaitAll()
    val lists = charts.mapNotNull { it.getOrNull() }
    if (lists.isEmpty()) charts.first().getOrThrow()
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }.take(30)
}

/** A row of albums in their cases. [place] tells two rows showing the same album apart. */
@Composable
fun Cases(albums: List<Album>, place: String, detail: (Album) -> String? = { it.artist }) {
    val shell = LocalShell.current
    Shelf(albums, { it.id }, 16.dp) { a ->
        val token = "$place ${a.id}"
        Card(a.title, detail(a), 160.dp, { shell.open(a, token) }) { JewelCase(a.art, it.travels(token.takeIf { shell.lifted == token })) }
    }
}
