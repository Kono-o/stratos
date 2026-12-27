package app.stratos.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.DownloadRow
import app.stratos.data.Track

@Composable
fun LibraryScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val library = shell.library
    val playlists = library.playlists.watch(emptyList())
    val likes = library.likes.watch(emptyList())
    val albums = library.albums.watch(emptyList())
    val artists = library.artists.watch(emptyList())
    val downloads = library.downloads.watch(emptyList())
    val downloaded = library.downloadedTracks.watch(emptyList())
    val now = shell.player.now.watch(shell.player.now.value)
    val states = downloads.associateBy { it.trackId }

    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTitle("Library") {
            if (shell.libraryTab in listOf(0, 2)) IconButton(if (shell.libraryGrid) R.drawable.ic_list else R.drawable.ic_grid_view, if (shell.libraryGrid) "Show as list" else "Show as grid") { shell.libraryGrid = !shell.libraryGrid }
            IconButton(R.drawable.ic_add, "Add music") { shell.sheet = Sheet.AddMusic }
        }
        Tabs(listOf("Playlists", "Songs", "Albums", "Artists", "Downloads"), shell.libraryTab) { shell.libraryTab = it }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 10.dp, bottom = padding.calculateBottomPadding() + 20.dp)) {
            when (shell.libraryTab) {
                0 -> {
                    item("likes") {
                        ListRow("Liked songs", count(likes.size, "song"), null, { shell.libraryTab = 1 }) {
                            Box(it.background(Ink.White), Alignment.Center) { Glyph(R.drawable.ic_favorite_fill, tint = Ink.Black, size = 26.dp) }
                        }
                    }
                    if (playlists.isEmpty()) item { Notice("Make your first playlist", "Collect songs from any source in one place. Playlists are private until you share them.", action = "New playlist") { shell.sheet = Sheet.NewPlaylist() } }
                    else if (shell.libraryGrid) grid(playlists) { p, m -> Card(p.name, count(p.count, "song"), 0.dp, { shell.go(PlaylistRoute(p.id)) }, m) { Covers(p.covers, it) } }
                    else items(playlists.size, { playlists[it].id }) { i ->
                        val p = playlists[i]
                        ListRow(p.name, "${count(p.count, "song")} · ${if (p.isPublic) "Public" else "Private"}", null, { shell.go(PlaylistRoute(p.id)) }) { Covers(p.covers, it) }
                    }
                }
                1 -> if (likes.isEmpty()) item { Notice("Songs you like go here", "Tap the heart while something's playing to keep it.", action = "Find music") { shell.go(SearchRoute) } }
                else {
                    item("play") { PlayBar(likes, "${count(likes.size, "song")} · ${span(likes.sumOf { it.durationMs })}") }
                    songs(likes, now.track?.id, states, shell)
                }
                2 -> if (albums.isEmpty()) item { Notice("No saved albums yet", "Open an album and tap the heart to keep it here.", action = "Find albums") { shell.go(SearchRoute) } }
                else if (shell.libraryGrid) grid(albums) { a, m -> Card(a.title, a.artist, 0.dp, { shell.open(a) }, m) { Art(a.art, it) } }
                else items(albums.size, { albums[it].id }) { i -> val a = albums[i]; ListRow(a.title, a.artist, a.year, { shell.open(a) }) { Art(a.art, it) } }
                3 -> if (artists.isEmpty()) item { Notice("No favourite artists yet", "Open an artist and tap Favourite. They'll show up here and on Home.", action = "Find artists") { shell.go(SearchRoute) } }
                else {
                    val rows = artists.chunked(3)
                    items(rows.size, { rows[it].first().id }) { i ->
                        Row(Modifier.padding(horizontal = Gutter).padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                            rows[i].forEach { a -> Portrait(a.name, a.art, Modifier.weight(1f).aspectRatio(.74f)) { shell.go(ArtistRoute(a.id)) } }
                            repeat(3 - rows[i].size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                4 -> {
                    item("storage") { Storage(downloads.filter { it.state == "done" }.sumOf { it.bytes }) }
                    if (downloaded.isEmpty()) item { Notice("Nothing saved yet", "Save songs that allow it, or import your own files. They play with no connection and the screen off.", action = "Import files") { shell.importFiles() } }
                    else {
                        val ready = downloaded.filter { states[it.id]?.state == "done" }
                        if (ready.isNotEmpty()) item("play") { PlayBar(ready, count(ready.size, "song")) }
                        songs(downloaded, now.track?.id, states, shell, ready)
                    }
                }
            }
        }
    }
}

private fun <T : Any> LazyListScope.grid(list: List<T>, cell: @Composable (T, Modifier) -> Unit) {
    val rows = list.chunked(2)
    items(rows.size) { i ->
        Row(Modifier.padding(horizontal = Gutter).padding(top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(14.dp)) {
            rows[i].forEach { cell(it, Modifier.weight(1f)) }
            if (rows[i].size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

fun LazyListScope.songs(list: List<Track>, playing: String?, states: Map<String, DownloadRow>, shell: Shell, queue: List<Track> = list) =
    items(list.size, { "${list[it].id} $it" }) { i ->
        val track = list[i]
        val state = states[track.id]
        TrackRow(
            track, playing = playing == track.id, saved = state?.state == "done",
            detail = when (state?.state) {
                "active" -> if (state.progress > 0) "Saving, ${state.progress}%" else "Waiting to save"
                "failed" -> "Couldn't save. ${state.error ?: "Try again."}"
                else -> null
            },
            onMore = { shell.sheet = Sheet.TrackMenu(track) },
        ) {
            if (state?.state == "failed") shell.save(listOf(track))
            else shell.player.play(queue, queue.indexOf(track).coerceAtLeast(0))
        }
    }

@Composable
fun PlayBar(tracks: List<Track>, detail: String) {
    val shell = LocalShell.current
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(detail, Modifier.weight(1f), Ink.Soft, style = Type.Small)
        IconButton(R.drawable.ic_shuffle, "Shuffle") { shell.player.play(tracks, shuffle = true) }
        Action("Play", icon = R.drawable.ic_play_arrow) { shell.player.play(tracks) }
    }
}

@Composable
private fun Storage(used: Long) {
    val context = LocalContext.current
    val free = remember(used) { context.filesDir.usableSpace }
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp)) {
        Row {
            Text("${megabytes(used)} on this phone", Modifier.weight(1f), style = Type.Row)
            Text("${megabytes(free)} free", color = Ink.Soft, style = Type.Small)
        }
        Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).background(Ink.Raised)) {
            Box(Modifier.fillMaxWidth((used.toFloat() / (used + free).coerceAtLeast(1)).coerceIn(if (used > 0) .01f else 0f, 1f)).height(8.dp).background(Ink.White))
        }
    }
}
