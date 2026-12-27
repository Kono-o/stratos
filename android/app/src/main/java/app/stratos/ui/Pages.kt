package app.stratos.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.BuildConfig
import app.stratos.R
import app.stratos.data.Track

/** Page frame with a back button. The title appears in the bar once the large one scrolls away. */
@Composable
fun Page(title: String, padding: PaddingValues, actions: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit) {
    val shell = LocalShell.current
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(R.drawable.ic_arrow_back, "Back") { shell.nav.popBackStack() }
            Text(if (scrolled) title else "", Modifier.weight(1f).padding(horizontal = 6.dp), style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        LazyColumn(Modifier.weight(1f), list, PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp), content = content)
    }
}

@Composable
private fun Header(title: String, detail: String, cover: @Composable (Modifier) -> Unit, by: String? = null, onBy: (() -> Unit)? = null, note: String? = null) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        cover(Modifier.padding(top = 4.dp).size(236.dp))
        Text(title, Modifier.padding(top = 20.dp).semantics { heading() }, style = Type.Title, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (by != null) Text(by, Modifier.then(if (onBy != null) Modifier.clickable(onClick = onBy) else Modifier).padding(vertical = 6.dp), style = Type.Row)
        Text(detail, color = Ink.Soft, style = Type.Small)
        if (!note.isNullOrBlank()) Text(note, Modifier.padding(top = 10.dp), Ink.Soft, style = Type.Body)
    }

/** The same row of controls on every album and playlist: keep on the left, play on the right. */
@Composable
private fun Controls(tracks: List<Track>, left: @Composable RowScope.() -> Unit) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val here = now.track != null && tracks.any { it.id == now.track.id } && shell.player.queue.value.firstOrNull()?.id == tracks.firstOrNull()?.id
    Row(Modifier.fillMaxWidth().padding(start = Gutter - 12.dp, end = Gutter, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        left()
        Spacer(Modifier.weight(1f))
        IconButton(R.drawable.ic_shuffle, "Shuffle", enabled = tracks.isNotEmpty()) { shell.player.play(tracks, shuffle = true) }
        val playing = here && now.playing
        Box(
            Modifier.padding(start = 8.dp).size(56.dp).background(if (playing) Ink.Signal else if (tracks.isEmpty()) Ink.Line else Ink.White)
                .clickable(tracks.isNotEmpty()) { if (here) shell.player.toggle() else shell.player.play(tracks) }
                .semantics { contentDescription = if (playing) "Pause" else "Play all" },
            Alignment.Center,
        ) { Glyph(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, tint = Ink.Black, size = 30.dp) }
    }
}

private fun LazyListScope.status(load: Load<*>, shell: Shell, key: String) {
    if (load is Load.Busy) item { RowPlaceholders(8) }
    if (load is Load.Failed) item { Notice("Couldn't load this", load.message, action = "Try again") { shell.reload(key) } }
}

private fun summary(tracks: List<Track>) = "${count(tracks.size, "song")} · ${span(tracks.sumOf { it.durationMs })}"

@Composable
fun AlbumScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "album:$id"
    val load = load(key) { shell.catalog.album(id) }
    val (album, tracks) = load.value ?: (null to emptyList())
    val saved = shell.library.albums.watch(emptyList()).any { it.id == id }
    val states = shell.library.downloads.watch(emptyList()).associateBy { it.trackId }
    val now = shell.player.now.watch(shell.player.now.value)

    Page(album?.title.orEmpty(), padding) {
        status(load, shell, key)
        if (album == null) return@Page
        item("header") {
            Header(
                album.title, listOfNotNull(if (album.isPlaylist) "Playlist" else "Album", album.year, summary(tracks)).joinToString(" · "),
                { Art(album.art, it) }, album.artist, album.artistId?.let { a -> { shell.go(ArtistRoute(a)) } },
            )
            Controls(tracks) {
                IconButton(if (saved) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (saved) "Remove from library" else "Add to library") {
                    shell.act(if (saved) "Removed from your library" else "Added to your library") { shell.library.setSaved(album, !saved) }
                }
                SaveAll(tracks, states.filterValues { it.state == "done" }.keys)
                IconButton(R.drawable.ic_playlist_add, "Add all to a playlist") { shell.sheet = Sheet.AddTo(tracks) }
            }
        }
        if (tracks.isEmpty()) item { Notice("Nothing to play", "The source has no playable songs for this release.") }
        val own = tracks.map { it.artist }.distinct().size == 1
        items(tracks.size, { "${tracks[it].id} $it" }) { i ->
            val t = tracks[i]
            TrackRow(
                t, number = i + 1, showArt = album.isPlaylist, playing = now.track?.id == t.id, saved = states[t.id]?.state == "done",
                detail = if (own && !album.isPlaylist) album.artist else null, onMore = { shell.sheet = Sheet.TrackMenu(t) },
            ) { shell.player.play(tracks, i) }
        }
        item("credit") { Text(listOfNotNull("From ${sourceLabel(id)}", (album.licence ?: tracks.firstOrNull()?.licence)?.let(::licenceName)).joinToString(" · "), Modifier.padding(Gutter), Ink.Faint, style = Type.Small) }
    }
}

@Composable
private fun SaveAll(tracks: List<Track>, done: Set<String>) {
    val shell = LocalShell.current
    val allowed = tracks.filter { it.canSave && !it.isLocal }
    if (allowed.isEmpty()) return
    val all = allowed.all { it.id in done }
    IconButton(if (all) R.drawable.ic_download_done else R.drawable.ic_download, if (all) "Saved offline" else "Save offline", enabled = !all) { shell.save(tracks) }
}

fun licenceName(licence: String): String {
    val path = licence.substringAfter("creativecommons.org/", "")
    return when {
        path.startsWith("licenses/") -> "CC " + path.split('/')[1].uppercase()
        path.startsWith("publicdomain/") -> "Public domain"
        else -> licence
    }
}

@Composable
fun ArtistScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "artist:$id"
    val load = load(key) { shell.catalog.artist(id) }
    val page = load.value
    val saved = shell.library.artists.watch(emptyList()).any { it.id == id }
    val now = shell.player.now.watch(shell.player.now.value)
    var all by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    Page(page?.artist?.name.orEmpty(), padding) {
        status(load, shell, key)
        if (page == null) return@Page
        val artist = page.artist
        item("header") {
            Box(Modifier.fillMaxWidth().height(330.dp)) {
                Art(artist.art ?: artist.banner, Modifier.fillMaxSize(), Monochrome)
                Box(Modifier.fillMaxSize().background(Fade))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = Gutter)) {
                    Text(artist.name, Modifier.semantics { heading() }, style = Type.Page, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (artist.followers > 0) Text(count(artist.followers, "follower"), Modifier.padding(top = 4.dp), Ink.Soft, style = Type.Small)
                }
            }
            Controls(page.tracks) {
                Action(if (saved) "Favourited" else "Favourite", Modifier.padding(start = 12.dp), if (saved) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, primary = false) {
                    shell.act { shell.library.setSaved(artist, !saved) }
                }
            }
        }
        if (page.tracks.isNotEmpty()) {
            item { SectionTitle("Popular", action = if (page.tracks.size > 5) (if (all) "Show less" else "Show all") else null, first = true) { all = !all } }
            val shown = if (all) page.tracks else page.tracks.take(5)
            items(shown.size, { shown[it].id }) { i ->
                TrackRow(shown[i], number = i + 1, playing = now.track?.id == shown[i].id, detail = shown[i].genre, onMore = { shell.sheet = Sheet.TrackMenu(shown[i]) }) { shell.player.play(page.tracks, i) }
            }
        }
        if (page.albums.isNotEmpty()) item("albums") {
            SectionTitle("Albums")
            Shelf(page.albums, { it.id }) { a -> Card(a.title, a.year, 148.dp, { shell.open(a) }) { Art(a.art, it) } }
        }
        if (!artist.bio.isNullOrBlank()) item("bio") {
            SectionTitle("About")
            Text(artist.bio, Modifier.fillMaxWidth().clickable { more = !more }.padding(horizontal = Gutter), Ink.Soft, style = Type.Body, maxLines = if (more) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun PlaylistScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val row = remember(id) { shell.library.dao.playlist(id) }.watch(null)
    val tracks = remember(id) { shell.library.playlistTracks(id) }.watch(emptyList())
    val states = shell.library.downloads.watch(emptyList()).associateBy { it.trackId }
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val playlist = row ?: return Page("", padding) {}

    Page(playlist.name, padding, { if (playlist.isPublic && session != null) ShareButton(id, playlist.name) }) {
        item("header") {
            Header(playlist.name, "${if (playlist.isPublic) "Public" else "Private"} · ${summary(tracks)}", { Covers(tracks.mapNotNull { t -> t.art }.distinct().take(4), it) }, note = playlist.description)
            Controls(tracks) {
                IconButton(R.drawable.ic_edit, "Edit playlist") { shell.sheet = Sheet.EditPlaylist(id) }
                SaveAll(tracks, states.filterValues { it.state == "done" }.keys)
            }
        }
        if (tracks.isEmpty()) item { Notice("This playlist is empty", "Search for a song, open its menu, and choose Add to playlist.", action = "Find songs") { shell.go(SearchRoute) } }
        items(tracks.size, { "${tracks[it].id} $it" }) { i ->
            val t = tracks[i]
            TrackRow(t, playing = now.track?.id == t.id, saved = states[t.id]?.state == "done", onMore = { shell.sheet = Sheet.TrackMenu(t, id, i) }) { shell.player.play(tracks, i) }
        }
    }
}

@Composable
private fun ShareButton(id: String, name: String) {
    val context = LocalContext.current
    IconButton(R.drawable.ic_share, "Share playlist") {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$name on Stratos\n${BuildConfig.SITE_URL}/playlist?id=$id")
        context.startActivity(Intent.createChooser(send, null))
    }
}

/** Someone else's public playlist. */
@Composable
fun SharedScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "shared:$id"
    val load = load(key, 60_000) { shell.cloud.sharedList(id) }
    val list = load.value
    val now = shell.player.now.watch(shell.player.now.value)
    Page(list?.name.orEmpty(), padding, { if (list != null) ShareButton(id, list.name) }) {
        status(load, shell, key)
        if (list == null) return@Page
        // Files on their phone or private server can't be reached from here.
        val tracks = list.tracks.filterNot { it.isLocal || it.id.startsWith("server:") }
        val hidden = list.tracks.size - tracks.size
        item("header") {
            Header(list.name, "Playlist · ${summary(tracks)}", { Covers(list.covers.take(4), it) }, list.ownerName, { shell.go(PersonRoute(list.ownerHandle)) }, list.description)
            Controls(tracks) {
                Action("Save a copy", Modifier.padding(start = 12.dp), R.drawable.ic_playlist_add, primary = false) {
                    shell.act("Copied to your library") { shell.library.createPlaylist(list.name, tracks) }
                }
            }
        }
        items(tracks.size, { "${tracks[it].id} $it" }) { i -> TrackRow(tracks[i], playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
        if (hidden > 0) item { Text("${count(hidden, "song")} only on ${list.ownerName}'s own devices", Modifier.padding(Gutter), Ink.Faint, style = Type.Small) }
    }
}

@Composable
fun ChartScreen(genre: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "trending" + genre.let { if (it.isEmpty()) "" else ":$it" }
    val load = load(key) { shell.catalog.trending(genre.ifEmpty { null }) }
    val tracks = load.value.orEmpty()
    val now = shell.player.now.watch(shell.player.now.value)
    val title = genre.ifEmpty { "Trending" }.let(::genreName)
    Page(title, padding) {
        item("title") {
            Text(title, Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
            Text("Most played on Audius this week", Modifier.padding(horizontal = Gutter, vertical = 4.dp), Ink.Soft, style = Type.Small)
            Controls(tracks) { IconButton(R.drawable.ic_playlist_add, "Add all to a playlist", enabled = tracks.isNotEmpty()) { shell.sheet = Sheet.AddTo(tracks) } }
        }
        status(load, shell, key)
        items(tracks.size, { tracks[it].id }) { i -> TrackRow(tracks[i], number = i + 1, playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
    }
}

@Composable
fun HistoryScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val tracks = remember { shell.library.recent(100) }.watch(emptyList())
    val now = shell.player.now.watch(shell.player.now.value)
    Page("History", padding) {
        item("title") {
            Text("History", Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
            Text("Only you can see this. It stays on this phone.", Modifier.padding(horizontal = Gutter, vertical = 6.dp), Ink.Soft, style = Type.Small)
        }
        if (tracks.isEmpty()) item { Notice("Nothing played yet", "Songs you listen to for more than ten seconds show up here.") }
        items(tracks.size, { tracks[it].id }) { i -> TrackRow(tracks[i], playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
    }
}

@Composable
fun GapRow(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), content = content)
