package app.stratos.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import app.stratos.data.OfflineFilter
import app.stratos.data.offlineSongs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.DownloadRow
import app.stratos.data.Track

@Composable
fun LibraryScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val library = shell.library
    // Null until the first answer, so a full library never flashes "nothing here".
    val knownPlaylists = library.keep("playlists") { library.playlists }.watch(null)
    val playlists = knownPlaylists.orEmpty()
    val knownLikes = library.keep("likes") { library.likes }.watch(null)
    val knownAlbums = library.keep("albums") { library.albums }.watch(null)
    val knownArtists = library.keep("artists") { library.artists }.watch(null)
    val likes = knownLikes.orEmpty(); val albums = knownAlbums.orEmpty(); val artists = knownArtists.orEmpty()
    val downloads = library.keep("downloads") { library.downloads }.watch(null).orEmpty()
    val knownDownloads = library.keep("downloaded tracks") { library.downloadedTracks }.watch(null)
    val downloaded = knownDownloads.orEmpty()
    val now = shell.player.now.watch(shell.player.now.value)
    val states = remember(downloads) { downloads.associateBy { it.trackId } }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(OfflineFilter.ALL) }
    val visible = remember(downloaded, states, filter, query, shell.libraryTab) {
        if (shell.libraryTab == 4) offlineSongs(downloaded, states, filter, query) else emptyList()
    }

    // Covers keep a sensible size on tablets and in landscape.
    val across = (LocalConfiguration.current.screenWidthDp / 200).coerceIn(2, 5)
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTitle("Library") {
            if (shell.libraryTab == 2) IconKey(if (shell.libraryGrid) R.drawable.ic_list else R.drawable.ic_grid_view, if (shell.libraryGrid) "Show as a stack" else "Show covers") { shell.libraryGrid = !shell.libraryGrid }
            IconKey(R.drawable.ic_add, "Add music") { shell.sheet = Sheet.AddMusic }
        }
        Tabs(listOf("Playlists", "Songs", "Albums", "Artists", "Offline"), shell.libraryTab) { shell.libraryTab = it }
        // Each tab keeps its own place.
        val places = List(5) { rememberLazyListState() }
        LazyColumn(Modifier.weight(1f), places[shell.libraryTab], contentPadding = PaddingValues(top = 16.dp, bottom = padding.calculateBottomPadding() + 20.dp)) {
            when (shell.libraryTab) {
                0 -> {
                    item("likes") {
                        Glass(Modifier.padding(horizontal = Gutter).padding(bottom = 12.dp).fillMaxWidth().height(104.dp).clickable { shell.libraryTab = 1 }, align = Alignment.CenterStart) {
                            Hearts(likes.size, Modifier.fillMaxSize())
                            Column(Modifier.padding(horizontal = 20.dp)) {
                                Text("Liked songs", color = Ink.Glow, style = Type.big(23), maxLines = 1)
                                Text(count(likes.size, "song"), Modifier.padding(top = 3.dp), Ink.GlowSoft, style = Type.Lit)
                            }
                        }
                    }
                    if (playlists.isEmpty()) { if (knownPlaylists != null) item { Notice("Make your first playlist", "Collect songs from any source in one place. Playlists are private until you share them.", action = "New playlist") { shell.sheet = Sheet.NewPlaylist() } } }
                    else grid(playlists + null, across) { p, m -> if (p == null) NewPlaylist(m) else MiniDisc(p.id, p.name, "${count(p.count, "song")}${if (p.isPublic) ", public" else ""}", p.covers, m.presses({ shell.sheet = Sheet.PlaylistMenu(p) }) { shell.go(PlaylistRoute(p.id)) }) { shell.sheet = Sheet.PlaylistMenu(p) } }
                }
                1 -> if (knownLikes == null) Unit else if (likes.isEmpty()) item { Notice("Songs you like go here", "Tap the heart while something's playing to keep it.", action = "Find music") { shell.go(SearchRoute) } }
                else {
                    item("play") { PlayBar(likes, "${count(likes.size, "song")}, ${span(likes.sumOf { it.durationMs })}") }
                    songs(likes, now.track?.id, states, shell)
                }
                2 -> if (knownAlbums == null) Unit else if (albums.isEmpty()) item { Notice("No saved albums yet", "Open an album and tap the heart to keep it here.", action = "Find albums") { shell.go(SearchRoute) } }
                else if (shell.libraryGrid) grid(albums, across) { a, m -> val token = "grid ${a.id}"; Card(a.title, a.artist, 0.dp, { shell.open(a, token) }, m, { shell.sheet = Sheet.AlbumMenu(a) }) { JewelCase(a.art, it.travels(token.takeIf { shell.lifted == token })) } }
                else items(albums.size, { albums[it].id }) { i -> val a = albums[i]; Slab(a.title, a.artist, a.art, Modifier.padding(horizontal = Gutter).padding(bottom = 5.dp), { shell.sheet = Sheet.AlbumMenu(a) }) { shell.open(a) } }
                3 -> if (knownArtists == null) Unit else if (artists.isEmpty()) item { Notice("No artists yet", "Open an artist and tap Follow. They'll show up here and on Home.", action = "Find artists") { shell.go(SearchRoute) } }
                else {
                    val rows = artists.chunked(across + 1)
                    items(rows.size, { rows[it].first().id }) { i ->
                        Row(Modifier.padding(horizontal = Gutter).padding(bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
                            rows[i].forEach { a -> Portrait(a.name, a.art, Modifier.weight(1f), 30, 36, { shell.sheet = Sheet.ArtistMenu(a) }) { shell.go(ArtistRoute(a.id)) } }
                            repeat(across + 1 - rows[i].size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                4 -> {
                    item("storage") { Panel(Modifier.padding(bottom = 8.dp)) { Storage(downloads.filter { it.state == "done" }.sumOf { it.bytes }) } }
                    item { SettingRow("Import audio files", "Select one or more songs", icon = R.drawable.ic_add) { shell.importFiles() } }
                    if (knownDownloads == null) Unit else if (downloaded.isEmpty()) item { Notice("Nothing saved yet", "Save a song from YouTube Music to listen offline.") }
                    else {
                        item("find") {
                            Field(query, { query = it }, "Search offline music", Modifier.padding(horizontal = Gutter))
                            Tabs(listOf("All", "Ready", "Imported", "Pending", "Failed"), filter.ordinal, Modifier.padding(vertical = 10.dp)) {
                                filter = OfflineFilter.entries[it]
                            }
                        }
                        val ready = visible.filter { states[it.id]?.state == "done" }
                        if (ready.isNotEmpty()) item("play") { PlayBar(ready, count(ready.size, "song"), offline = true) }
                        if (visible.isEmpty()) item { Notice("No matches", "Try another search or filter.", action = "Show all") {
                            query = ""; filter = OfflineFilter.ALL
                        } }
                        if (filter == OfflineFilter.FAILED && visible.any { !it.isLocal }) item {
                            SettingRow("Retry failed downloads", "Retry the songs shown here", icon = R.drawable.ic_download) {
                                shell.save(visible.filterNot { it.isLocal })
                            }
                        }
                        songs(visible, now.track?.id, states, shell, ready, offline = true)
                    }
                }
            }
        }
    }
}

private fun <T> LazyListScope.grid(list: List<T>, across: Int, cell: @Composable (T, Modifier) -> Unit) {
    val rows = list.chunked(across)
    items(rows.size) { i ->
        Row(Modifier.padding(horizontal = Gutter).padding(top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(14.dp)) {
            rows[i].forEach { cell(it, Modifier.weight(1f)) }
            repeat(across - rows[i].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

fun LazyListScope.songs(list: List<Track>, playing: String?, states: Map<String, DownloadRow>, shell: Shell, queue: List<Track> = list, offline: Boolean = false) =
    items(list.size, { "${list[it].id} $it" }) { i ->
        val track = list[i]
        val state = states[track.id]
        TrackRow(
            track, playing = playing == track.id, saved = state?.state == "done",
            detail = when (state?.state) {
                "active" -> when {
                    state.progress > 0 -> "Saving, ${state.progress}%"
                    state.progress < 0 -> "Saving…"
                    else -> "Waiting to save"
                }
                "failed" -> when {
                    track.isLocal -> "File missing. Tap to import it again."
                    state.error?.startsWith("Missing") == true -> "File incomplete. Tap to retry."
                    else -> "Couldn't save. ${state.error ?: "Tap to retry."}"
                }
                else -> null
            },
            onMore = { shell.sheet = Sheet.TrackMenu(track) },
        ) {
            if (state?.state == "failed" && track.isLocal) shell.importFiles()
            else if (state?.state == "failed") shell.save(listOf(track))
            else if (offline && state?.state != "done") shell.graph.say("This song is still downloading")
            else {
                val start = if (queue === list) i else queue.indexOfFirst { it.id == track.id }
                if (start >= 0) shell.player.play(queue, start, offline = offline)
            }
        }
    }

@Composable
fun PlayBar(tracks: List<Track>, detail: String, offline: Boolean = false, startMs: Long = 0, onStart:()->Unit={}) {
    val shell = LocalShell.current
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(detail, Modifier.weight(1f), Ink.Soft, style = Type.Small)
        IconKey(R.drawable.ic_shuffle, "Shuffle", size = 50.dp) { onStart(); shell.player.play(tracks, shuffle = true, offline = offline) }
        Spacer(Modifier.width(8.dp))
        Action("Play", icon = R.drawable.ic_play_arrow) { onStart(); shell.player.play(tracks, offline = offline, startMs = startMs) }
    }
}

@Composable
fun Storage(used: Long) {
    val context = LocalContext.current
    val free = remember(used) { context.filesDir.usableSpace }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row {
            Text("${megabytes(used)} on this phone", Modifier.weight(1f), style = Type.Row)
            Text("${megabytes(free)} free", color = Ink.Soft, style = Type.Small)
        }
        // Forty cells for the whole phone.
        val part = used.toFloat() / (used + free).coerceAtLeast(1)
        Canvas(Modifier.padding(top = 14.dp).fillMaxWidth().height(22.dp)) {
            val n = 40; val w = size.width / n
            for (i in 0 until n) drawRoundRect(if (used > 0 && i <= part * n) heat(.4f + .4f * i / n) else Ink.Faint.copy(alpha = .24f), Offset(i * w + w * .14f, 0f), Size(w * .72f, size.height), CornerRadius.Zero)
        }
    }
}

/** One small heart for each liked song, up to what fits. */
@Composable
private fun Hearts(n: Int, modifier: Modifier) = Canvas(modifier) {
    val shape = listOf("0110110", "1111111", "1111111", "0111110", "0011100", "0001000")
    val dot = 2.2.dp.toPx(); val wide = dot * 9.5f; val high = dot * 8.5f
    val rows = (size.height / high).toInt(); val cols = (size.width * .46f / wide).toInt()
    var left = n
    for (c in 0 until cols) for (r in 0 until rows) {
        val on = left-- > 0
        val at = Offset(size.width - (c + 1) * wide - dot * 2, r * high + (size.height - rows * high) / 2 + dot)
        shape.forEachIndexed { y, line -> line.forEachIndexed { x, bit -> if (bit == '1') drawRect(if (on) heat(.4f + .55f * (1 - c / cols.toFloat())) else Ink.Glow.copy(alpha = .08f), at + Offset(x * dot, y * dot), Size(dot * .78f, dot * .78f)) } }
    }
}
