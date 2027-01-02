package app.stratos.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import app.stratos.data.Artist
import app.stratos.data.PlaylistCard
import app.stratos.data.artistKey
import java.time.LocalDate
import java.util.Locale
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

/** The parts of Home someone can arrange or leave out, in the order they start in. */
internal val HomeParts = linkedMapOf(
    "playlists" to ("Your playlists" to "The ones you changed last"),
    "similar" to ("More like what you played" to "Picked from the songs you played last"),
    "releases" to ("New from your artists" to "From artists you follow or play often"),
    "artists" to ("Favourite artists" to "The ones you follow"),
    "albums" to ("Your albums" to "The ones you saved last"),
    "people" to ("From people you follow" to "Their public playlists"),
    "chart" to ("Most played albums" to "Apple Music’s chart for your country"),
)
internal fun homeOrder(s: app.stratos.data.Settings) = (s.homeOrder.filter { it in HomeParts } + HomeParts.keys).distinct()
internal fun country() = Locale.getDefault().country.lowercase().ifEmpty { "us" }

@Composable
fun HomeScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val library = shell.library
    val recent = library.keep("recent") { library.recent(30) }.watch(null)
    val playlists = library.keep("playlists") { library.playlists }.watch(null).orEmpty()
    val artists = library.keep("artists") { library.artists }.watch(null).orEmpty()
    val albums = library.keep("albums") { library.albums }.watch(null).orEmpty()
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val privacy = shell.graph.prefs.privacy
    val incognito = privacy.session.watch(privacy.session.value).active
    val settings = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
    val offline = settings.offlineMode
    val episodes = if (incognito) emptyList() else library.keep("episodes:$offline") { library.dao.unfinishedEpisodes(offline) }.watch(null).orEmpty()
    val tastes = settings.tastes
    val local = if (offline) library.keep("downloaded tracks") { library.downloadedTracks }.watch(null).orEmpty() else emptyList()
    val ids = if (offline) library.keep("downloads") { library.downloads }.watch(null).orEmpty().filter { it.state == "done" }.mapTo(hashSetOf()) { it.trackId } else emptySet()
    val likes = library.keep("likes") { library.likes }.watch(null).orEmpty()
    val history = recent.orEmpty().filter { !offline || it.id in ids }
    val parts = homeOrder(settings).filterNot { it in settings.homeHidden }
    // Until there's enough of a history, popular songs fill up the spindle.
    val young = recent != null && history.size < 6
    val chartKey = if (tastes.isEmpty()) "trending" else "mix:" + tastes.joinToString()
    val chart = if (offline) Load.Ready(local.filter { it.id in ids }.take(12)) else if (young) load(chartKey) { if (tastes.isEmpty()) shell.catalog.trending() else mix(tastes, shell.catalog::trending) } else Load.Busy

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
        if (incognito) item("incognito") { SettingRow("Incognito is on", "Tap to resume history") { shell.setPrivate(false) } }

        val crate = if (young) (history + chart.value.orEmpty()).filterNot { it.isEpisode }.distinctBy { it.id }.take(12) else history
        item("recent") {
            if (crate.isNotEmpty()) Box(Modifier.padding(top = 10.dp)) { Column { Spindle(crate, now.track?.id, now.playing) { i -> if (crate[i].id == now.track?.id) shell.player.toggle() else shell.player.play(crate, i) } } }
            else if (chart is Load.Failed) Notice("Nothing to show yet", chart.message, action = "Try again") { shell.reload(chartKey) }
            else Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(336.dp), Alignment.TopCenter) { Disc(null, Modifier.width(236.dp)) }
        }
        item("strip") {
            // One strip of keys, like the front of a deck.
            Row(Modifier.padding(horizontal = Gutter).padding(top = 10.dp).fillMaxWidth().panel().clip(RoundedCornerShape(Corner.Panel))) {
                Cell("Liked", R.drawable.ic_favorite) { shell.libraryTab = 1; shell.go(LibraryRoute) }
                Cell("Offline", R.drawable.ic_download_done) { shell.libraryTab = 4; shell.go(LibraryRoute) }
                Cell("Shuffle", R.drawable.ic_shuffle) {
                    val pool = (likes + history).filterNot { it.isEpisode }.distinctBy { it.id }.ifEmpty { crate }
                    if (pool.isEmpty()) shell.graph.say("Nothing to shuffle yet") else shell.player.play(pool, shuffle = true)
                }
                if (!incognito) Cell("For you", R.drawable.ic_album) { shell.go(ListeningRoute(true)) }
                Cell("Add", R.drawable.ic_add) { shell.sheet = Sheet.AddMusic }
            }
        }
        if (episodes.isNotEmpty() || !incognito && settings.shows.isNotEmpty()) item("podcasts") {
            SectionTitle("Podcasts")
            for (row in episodes) {
                val episode = app.stratos.data.decodeTrack(row.json)?.takeIf { it.isEpisode } ?: continue
                TrackRow(episode, playing = now.track?.id == episode.id, detail = "Carry on from ${clock(row.positionMs)}", onMore = { shell.sheet = Sheet.TrackMenu(episode) }) {
                    if (now.track?.id == episode.id && now.playing) shell.playerOpen = true else shell.player.play(listOf(episode))
                }
            }
            if (!incognito) settings.shows.forEach { (id, name) -> SettingRow(name, "Show") { shell.go(ShowRoute(id, name)) } }
        }

        for (part in parts) when (part) {
            "playlists" -> item(part) { Playlists(playlists) }
            "similar" -> if (!offline && !incognito && !young) item(part) { Similar(history, now.track?.id) }
            "releases" -> if (!offline && !incognito && recent != null) item(part) { Releases(artists) }
            "artists" -> if (artists.isNotEmpty()) item(part) {
                SectionTitle("Favourite artists", action = "See all".takeIf { artists.size > 7 }) { shell.libraryTab = 3; shell.go(LibraryRoute) }
                Reels(artists, now.playing) { shell.go(ArtistRoute(it.id)) }
            }
            "albums" -> if (albums.isNotEmpty()) item(part) {
                SectionTitle("Your albums", action = "See all".takeIf { albums.size > 5 }) { shell.libraryTab = 2; shell.go(LibraryRoute) }
                Stack(albums.take(5)) { a -> Slab(a.title, a.artist, a.art, onHold = { shell.sheet = Sheet.AlbumMenu(a) }) { shell.open(a) } }
            }
            "people" -> if (session != null && !offline) item(part) {
                val lists = load("feed:${session.handle}", 60_000) { shell.cloud.feed() }.value.orEmpty()
                if (lists.isNotEmpty()) {
                    SectionTitle("From people you follow")
                    Shelf(lists, { it.id }) { p -> MiniDisc(p.id, p.name, p.ownerName, p.covers, Modifier.width(156.dp).presses { shell.go(SharedRoute(p.id)) }) }
                }
            }
            "chart" -> if (!offline) item(part) { MostPlayed() }
        }
        item("end") {
            Text("Arrange Home", Modifier.padding(start = Gutter - 12.dp, top = 30.dp, bottom = 24.dp).clip(RoundedCornerShape(Corner.Key)).clickable { shell.go(HomeChoiceRoute) }.padding(horizontal = 12.dp, vertical = 14.dp), Ink.Soft, style = Type.Tab)
        }
    }
}

@Composable
private fun RowScope.Cell(label: String, icon: Int, onClick: () -> Unit) = Column(
    Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Glyph(icon, tint = Ink.Text, size = 23.dp)
    Text(label, Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Nav, maxLines = 1)
}

/** The playlist touched last lies in front at full size, with the two before it beside it. The rest are a tap away. */
@Composable
private fun Playlists(lists: List<PlaylistCard>) {
    val shell = LocalShell.current
    SectionTitle("Your playlists", action = if (lists.isEmpty()) null else "See all") { shell.libraryTab = 0; shell.go(LibraryRoute) }
    if (lists.isEmpty()) return SettingRow("Make your first playlist", "Collect songs in one place. It’s private until you share it.", icon = R.drawable.ic_add) { shell.sheet = Sheet.NewPlaylist() }
    @Composable fun One(p: PlaylistCard, modifier: Modifier, big: Boolean) {
        val menu = { shell.sheet = Sheet.PlaylistMenu(p) }
        MiniDisc(p.id, p.name, count(p.count, "song"), p.covers, modifier.presses(menu) { shell.go(PlaylistRoute(p.id)) }, big, if (big) menu else null)
    }
    val gap = 12.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        // The two small ones together are exactly as tall as the large one.
        val wide = minOf(maxWidth, 460.dp); val small = (wide - gap - gap * .94f) / 3
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            One(lists[0], Modifier.width(wide - gap - small), true)
            Column(Modifier.width(small), Arrangement.spacedBy(gap)) {
                if (lists.size > 1) One(lists[1], Modifier.fillMaxWidth(), false) else NewPlaylist(Modifier.fillMaxWidth())
                if (lists.size > 2) One(lists[2], Modifier.fillMaxWidth(), false) else if (lists.size == 2) NewPlaylist(Modifier.fillMaxWidth())
            }
        }
    }
}

/** "(Radio Edit)", "[Remastered]" and the like. */
private val ASIDE = Regex("""(?<=\S)\s*[(\[].*$""")

/** A handful of songs that go with one that was played lately. A different one each day, and the same all day. */
@Composable
private fun Similar(history: List<Track>, playing: String?) {
    val shell = LocalShell.current
    val day = LocalDate.now().toEpochDay()
    // Settled once, so playing something else doesn't swap the list out from under a finger.
    val seed = remember(day) { history.filter { it.id.startsWith("yt:") && !it.isEpisode }.take(6).let { if (it.isEmpty()) null else it[(day % it.size).toInt()] } } ?: return
    val blocked = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).hiddenArtists
    val found = load("similar:$day:${seed.id}", 6 * 3600_000L) { shell.catalog.radio(seed) }.value.orEmpty()
    val heard = remember(seed) { history.mapTo(hashSetOf()) { it.id } }
    val songs = remember(found, blocked) { found.filter { it.id != seed.id && it.id !in heard && it.artistKey() !in blocked }.take(30) }
    if (songs.size < 4) return
    SectionTitle("Goes with ${seed.title.replace(ASIDE, "")}", action = "Play all") { shell.player.play(songs) }
    songs.take(4).forEachIndexed { i, t -> TrackRow(t, playing = playing == t.id, onMore = { shell.sheet = Sheet.TrackMenu(t) }) { shell.player.play(songs, i) } }
}

/** The newest record from an artist they care about, and a list of what else came out. */
@Composable
private fun Releases(followed: List<Artist>) {
    val shell = LocalShell.current
    val often = shell.library.keep("often") { shell.library.mostPlayed(90, 60) }.watch(null) ?: return
    val from = remember(followed.size, often.isEmpty()) { (followed.map { it.id } + often.mapNotNull { it.artistId }).filter { it.startsWith("yt:UC") }.distinct().take(16) }
    if (from.isEmpty()) return
    val out = load("new:${from.hashCode()}", 3 * 3600_000L) { shell.catalog.newFrom(from) }.value.orEmpty()
    val first = out.firstOrNull() ?: return
    SectionTitle("New from your artists", action = "All releases".takeIf { followed.isNotEmpty() }) { shell.go(ReleasesRoute) }
    val token = "new ${first.id}"
    Row(Modifier.fillMaxWidth().presses({ shell.sheet = Sheet.AlbumMenu(first) }) { shell.open(first, token) }.padding(horizontal = Gutter), verticalAlignment = Alignment.Bottom) {
        JewelCase(first.art, Modifier.travels(token.takeIf { shell.lifted == token }).weight(1.15f).widthIn(max = 260.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp, bottom = 4.dp)) {
            Text(first.title, style = Type.Title, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text(first.artist, Modifier.padding(top = 6.dp), style = Type.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            first.year?.let { Text(it, Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Lit) }
        }
    }
    Spacer(Modifier.height(10.dp))
    out.drop(1).take(4).forEach { a -> ListRow(a.title, a.artist, a.year, { shell.open(a) }) { Thumb(a.art, it) } }
}

/** A real chart, so the numbers mean something. */
@Composable
private fun MostPlayed() {
    val shell = LocalShell.current
    val code = country()
    val list = load("popular:$code", 3 * 3600_000L) { shell.catalog.popularAlbums(code) }.value.orEmpty()
    if (list.isEmpty()) return
    var looking by remember { mutableStateOf<String?>(null) }
    SectionTitle("Most played albums")
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list.size, { list[it].id }) { i ->
            val a = list[i]
            Row(Modifier.presses { if (looking == null) { looking = a.id; shell.act { try { shell.open(shell.catalog.find(a)) } finally { looking = null } } } }, verticalAlignment = Alignment.Bottom) {
                Text("${i + 1}", Modifier.width(if (i < 9) 40.dp else 64.dp).padding(bottom = 40.dp), if (looking == a.id) Ink.Needle else Ink.Faint, style = Type.big(if (i < 3) 62 else 48), maxLines = 1, softWrap = false)
                Column(Modifier.width(132.dp)) {
                    Art(a.art, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(Corner.Art)))
                    Text(a.title, Modifier.padding(top = 8.dp), style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.artist, color = Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    Text("Apple Music’s chart for ${Locale.Builder().setRegion(code.uppercase()).build().displayCountry.ifEmpty { "your country" }}", Modifier.padding(horizontal = Gutter).padding(top = 12.dp), Ink.Faint, style = Type.Small)
}

/** Which parts Home has, and in what order. */
@Composable
fun HomeChoice(padding: PaddingValues) {
    val prefs = LocalShell.current.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val order = homeOrder(s)
    fun move(i: Int, to: Int) = prefs.update { it.copy(homeOrder = homeOrder(it).toMutableList().apply { add(to, removeAt(i)) }) }
    Page("Arrange Home", padding) {
        title("Arrange Home", "Your recent songs always come first.")
        items(order.size, { order[it] }) { i ->
            val (name, detail) = HomeParts.getValue(order[i])
            val on = order[i] !in s.homeHidden
            Row(Modifier.animateItem().padding(top = if (i == 0) 14.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SettingRow(name, detail, on) { prefs.update { it.copy(homeHidden = if (on) it.homeHidden + order[i] else it.homeHidden - order[i]) } } }
                IconButton(R.drawable.ic_keyboard_arrow_down, "Move $name up", Modifier.graphicsLayer { rotationZ = 180f }, Ink.Soft, enabled = i > 0) { move(i, i - 1) }
                IconButton(R.drawable.ic_keyboard_arrow_down, "Move $name down", Modifier.padding(end = 8.dp), Ink.Soft, enabled = i < order.lastIndex) { move(i, i + 1) }
            }
        }
        if (s.homeOrder.isNotEmpty() || s.homeHidden.isNotEmpty()) item("reset") { SettingRow("Put it back", "Show everything in the usual order", icon = R.drawable.ic_undo) { prefs.update { it.copy(homeOrder = emptyList(), homeHidden = emptySet()) } } }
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
