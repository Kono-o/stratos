package app.stratos.ui

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.stratos.BuildConfig
import app.stratos.R
import app.stratos.data.Track
import kotlinx.coroutines.delay

/** Page frame with a back button. The title appears in the bar once the large one scrolls away. */
@Composable
fun Page(title: String, padding: PaddingValues, actions: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit) {
    val shell = LocalShell.current
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter - 4.dp).padding(top = 4.dp).height(62.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconKey(R.drawable.ic_arrow_back, "Back") { shell.nav.popBackStack() }
            Text(if (scrolled) title else "", Modifier.weight(1f).padding(horizontal = 6.dp), style = Type.Tile, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        LazyColumn(
            Modifier.weight(1f).drawWithContent {
                drawContent()
                // Rows melt away under the bar instead of being cut.
                if (list.canScrollBackward) drawRect(Brush.verticalGradient(listOf(Ink.skin.top, Ink.skin.top.copy(alpha = 0f)), endY = 22.dp.toPx()), size = androidx.compose.ui.geometry.Size(size.width, 22.dp.toPx()))
            },
            list, PaddingValues(top = 10.dp, bottom = padding.calculateBottomPadding() + 24.dp), content = content,
        )
    }
}

@Composable
private fun Header(title: String, detail: String, by: String? = null, onBy: (() -> Unit)? = null, note: String? = null, showTitle: Boolean = true, cover: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 18.dp)) { cover() }
        if (showTitle) Text(title, Modifier.semantics { heading() }, style = Type.Title, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (by != null) Text(by, Modifier.then(if (onBy != null) Modifier.clickable(onClick = onBy) else Modifier).padding(vertical = 5.dp), style = Type.Row)
        Text(detail, color = Ink.Soft, style = Type.Small)
        if (!note.isNullOrBlank()) Text(note, Modifier.padding(top = 10.dp), Ink.Soft, style = Type.Body)
    }

/** The case with its disc sliding out of the side. The disc turns while this album plays. */
@Composable
private fun OpenCase(art: String?, playing: Boolean, token: String?) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val case = minOf(maxWidth * .68f, 270.dp); val high = case / 1.055f
    val out = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(180); out.animateTo(1f, spring(.62f, 110f)) }
    val meter = rememberMeter(playing)
    Disc(art, Modifier.padding(top = high * .035f).offset { IntOffset(((case - high * .93f) * .6f + (maxWidth - case) * out.value * 1.02f + (case - high * .93f) * .4f * out.value).roundToPx(), 0) }.graphicsLayer { alpha = (out.value * 5f).coerceIn(0f, 1f) }.size(high * .93f)) { meter.frame; meter.time * 120f }
    JewelCase(art, Modifier.travels(token).width(case))
}

/** The same row of controls on every album and playlist: keep on the left, play on the right. */
@Composable
private fun Controls(tracks: List<Track>, left: @Composable RowScope.() -> Unit) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val here = now.track != null && tracks.any { it.id == now.track.id } && shell.player.queue.value.firstOrNull()?.id == tracks.firstOrNull()?.id
    Row(Modifier.fillMaxWidth().padding(start = Gutter - 2.dp, end = Gutter - 2.dp, top = 16.dp, bottom = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        left()
        Spacer(Modifier.weight(1f))
        IconKey(R.drawable.ic_shuffle, "Shuffle", size = 54.dp, enabled = tracks.isNotEmpty()) { shell.player.play(tracks, shuffle = true) }
        val playing = here && now.playing
        IconKey(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (playing) "Pause" else "Play all", Modifier.size(80.dp, 54.dp), glyph = 28.dp, finish = Finish.Bright, enabled = tracks.isNotEmpty()) { if (here) shell.player.toggle() else shell.player.play(tracks) }
    }
}

private fun LazyListScope.status(load: Load<*>, shell: Shell, key: String) {
    if (load is Load.Busy) item { RowPlaceholders(8) }
    if (load is Load.Failed) item { Notice("Couldn't load this", load.message, action = "Try again") { shell.reload(key) } }
}

private fun summary(tracks: List<Track>) = count(tracks.size, "song") + if (tracks.isEmpty()) "" else ", ${span(tracks.sumOf { it.durationMs })}"

@Composable
fun AlbumScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "album:$id"
    val load = load(key) { shell.catalog.album(id) }
    val tracks = load.value?.second.orEmpty()
    val album = load.value?.first ?: shell.peek?.takeIf { it.id == id }
    val saved = shell.library.keep("albums") { shell.library.albums }.watch(null).orEmpty().any { it.id == id }
    val states = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().associateBy { it.trackId }
    val now = shell.player.now.watch(shell.player.now.value)

    Page(album?.title.orEmpty(), padding) {
        if (album == null) return@Page status(load, shell, key)
        item("header") {
            Header(album.title, listOfNotNull(album.year, if (load is Load.Ready) summary(tracks) else null).joinToString(", "), album.artist, album.artistId?.let { a -> { shell.go(ArtistRoute(a)) } }) {
                OpenCase(album.art, now.playing && tracks.any { it.id == now.track?.id }, shell.lifted?.takeIf { it.endsWith(" $id") })
            }
            Controls(tracks) {
                IconKey(if (saved) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (saved) "Remove from library" else "Add to library", lamp = saved, size = 54.dp) {
                    shell.act(if (saved) "Removed from your library" else "Added to your library") { shell.library.setSaved(album, !saved) }
                }
                SaveAll(tracks, states.filterValues { it.state == "done" }.keys)
                IconKey(R.drawable.ic_playlist_add, "Add all to a playlist", size = 54.dp) { shell.sheet = Sheet.AddTo(tracks) }
            }
        }
        status(load, shell, key)
        if (tracks.isEmpty() && load is Load.Ready) item { Notice("Nothing to play", "The source has no playable songs for this release.") }
        val own = tracks.map { it.artist }.distinct().size == 1
        items(tracks.size, { "${tracks[it].id} $it" }) { i ->
            val t = tracks[i]
            TrackRow(
                t, number = i + 1, showArt = album.isPlaylist, playing = now.track?.id == t.id, saved = states[t.id]?.state == "done",
                detail = if (own && !album.isPlaylist) album.artist else null, onMore = { shell.sheet = Sheet.TrackMenu(t) },
            ) { shell.player.play(tracks, i) }
        }
        item("credit") { Text(listOfNotNull("From ${sourceLabel(id)}", (album.licence ?: tracks.firstOrNull()?.licence)?.let(::licenceName)).joinToString(", "), Modifier.padding(Gutter), Ink.Faint, style = Type.Small) }
    }
}

@Composable
private fun SaveAll(tracks: List<Track>, done: Set<String>) {
    val shell = LocalShell.current
    val allowed = tracks.filter { it.canSave && !it.isLocal }
    if (allowed.isEmpty()) return
    val all = allowed.all { it.id in done }
    IconKey(if (all) R.drawable.ic_download_done else R.drawable.ic_download, if (all) "Saved offline" else "Save offline", lamp = all, size = 54.dp) { if (!all) shell.save(tracks) }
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
    val saved = shell.library.keep("artists") { shell.library.artists }.watch(null).orEmpty().any { it.id == id }
    val now = shell.player.now.watch(shell.player.now.value)
    var all by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    Page(page?.artist?.name.orEmpty(), padding) {
        status(load, shell, key)
        if (page == null) return@Page
        val artist = page.artist
        item("header") {
            Glass(Modifier.fillMaxWidth().padding(horizontal = Gutter).height(370.dp), 32.dp) {
                DotPicture(artist.art ?: artist.banner, 56, 56, Modifier.fillMaxSize())
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Ink.Glass.copy(alpha = 0f), Ink.Glass.copy(alpha = .88f), Ink.Glass))).padding(start = 20.dp, end = 20.dp, top = 70.dp, bottom = 20.dp)) {
                    Text(artist.name, Modifier.semantics { heading() }, Ink.Glow, style = Type.big(34), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (artist.followers > 0) Text(count(artist.followers, "follower"), Modifier.padding(top = 4.dp), Ink.GlowSoft, style = Type.Lit)
                }
            }
            Controls(page.tracks) {
                Action(if (saved) "Favourited" else "Favourite", Modifier, if (saved) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, primary = false) {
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
            Cases(page.albums, "artist") { it.year }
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
    val row = shell.library.keep("playlist $id") { shell.library.dao.playlist(id) }.watch(null)
    val tracks = shell.library.keep("tracks $id") { shell.library.playlistTracks(id) }.watch(null).orEmpty()
    val states = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().associateBy { it.trackId }
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val playlist = row ?: return Page("", padding) {}

    Page(playlist.name, padding, { if (playlist.isPublic && session != null) ShareButton(id, playlist.name) }) {
        item("header") {
            Header(playlist.name, "${if (playlist.isPublic) "Public" else "Private"}, ${summary(tracks)}", note = playlist.description, showTitle = playlist.name.length > 22) {
                MiniDisc(id, playlist.name, null, tracks.mapNotNull { t -> t.art }.distinct().take(4), Modifier.width(262.dp), big = true)
            }
            Controls(tracks) {
                IconKey(R.drawable.ic_edit, "Edit playlist", size = 54.dp) { shell.sheet = Sheet.EditPlaylist(id) }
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
    IconKey(R.drawable.ic_share, "Share playlist") {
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
            Header(list.name, summary(tracks), list.ownerName, { shell.go(PersonRoute(list.ownerHandle)) }, list.description, showTitle = list.name.length > 22) {
                MiniDisc(id, list.name, null, list.covers.take(4), Modifier.width(262.dp), big = true)
            }
            Controls(tracks) {
                Action("Save a copy", Modifier, R.drawable.ic_playlist_add, primary = false) {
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
    val tastes = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).tastes
    // Without a genre, this is the same chart Home shows.
    val mixed = genre.isEmpty() && tastes.isNotEmpty()
    val key = if (mixed) "mix:" + tastes.joinToString() else "trending" + if (genre.isEmpty()) "" else ":$genre"
    val load = load(key) { if (mixed) mix(tastes, shell.catalog::trending) else shell.catalog.trending(genre.ifEmpty { null }) }
    val tracks = load.value.orEmpty()
    val now = shell.player.now.watch(shell.player.now.value)
    val title = if (mixed) "Your genres" else genre.ifEmpty { "Trending" }.let(::genreName)
    Page(title, padding) {
        item("title") {
            Text(title, Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
            Text("Most played on Audius this week", Modifier.padding(horizontal = Gutter, vertical = 4.dp), Ink.Soft, style = Type.Small)
            Controls(tracks) { IconKey(R.drawable.ic_playlist_add, "Add all to a playlist", enabled = tracks.isNotEmpty(), size = 54.dp) { shell.sheet = Sheet.AddTo(tracks) } }
        }
        status(load, shell, key)
        items(tracks.size, { tracks[it].id }) { i -> TrackRow(tracks[i], number = i + 1, playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
    }
}

@Composable
fun HistoryScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val tracks = shell.library.keep("history") { shell.library.recent(100) }.watch(null).orEmpty()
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
