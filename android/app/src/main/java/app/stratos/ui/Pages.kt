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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.stratos.BuildConfig
import app.stratos.R
import app.stratos.data.Track
import app.stratos.data.albumLinks
import app.stratos.data.smartSections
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
private fun Controls(tracks: List<Track>, collection: String? = null, offline:Boolean=false, left: @Composable RowScope.() -> Unit) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    if (collection != null) {
        val prefs = shell.graph.prefs
        val options = prefs.settings.watch(prefs.settings.value).collections[collection]
        SettingRow("Playback preferences", options?.summary ?: "Order, linked songs, offline and explicit tracks", icon = R.drawable.ic_tune) {
            shell.sheet = Sheet.CollectionOptions(collection)
        }
    }
    val here = if (collection != null) now.track != null && shell.player.collection == collection
        else now.track != null && tracks.any { it.id == now.track.id } && shell.player.queue.value.firstOrNull()?.id == tracks.firstOrNull()?.id
    Row(Modifier.fillMaxWidth().padding(start = Gutter - 2.dp, end = Gutter - 2.dp, top = 16.dp, bottom = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        left()
        Spacer(Modifier.weight(1f))
        IconKey(R.drawable.ic_shuffle, "Shuffle", size = 54.dp, enabled = tracks.isNotEmpty()) { shell.player.play(tracks, shuffle = true, offline=offline, collectionId = collection) }
        val playing = here && now.playing
        IconKey(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (playing) "Pause" else "Play all", Modifier.size(80.dp, 54.dp), glyph = 28.dp, finish = Finish.Bright, enabled = tracks.isNotEmpty()) { if (playing) shell.player.toggle() else shell.player.play(tracks, offline=offline, collectionId = collection, playAll = true) }
    }
}

private fun LazyListScope.status(load: Load<*>, shell: Shell, key: String) {
    if (load is Load.Busy) item { RowPlaceholders(8) }
    if (load is Load.Failed) item { Notice("Couldn't load this", load.message, action = "Try again") { shell.reload(key) } }
}

internal fun summary(tracks: List<Track>): String {
    val songs = count(tracks.size, "song")
    val known = tracks.sumOf { it.durationMs.coerceAtLeast(0L) }
    if (known <= 0) return songs
    val time = if (known < 60_000) clock(known) else span(known)
    return if (tracks.any { it.durationMs <= 0 }) "$songs, at least $time" else "$songs, $time"
}

@Composable
fun AlbumScreen(id: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "album:$id"
    val prefs=shell.graph.prefs
    val settings=prefs.settings.watch(prefs.settings.value)
    val savedAlbum=shell.library.keep("albums") { shell.library.albums }.watch(null).orEmpty().find { it.id==id }
    val saved=savedAlbum!=null
    val states = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().associateBy { it.trackId }
    val online=if(settings.offlineMode) null else load(key) { shell.catalog.album(id) }
    val fallback=if(online==null || online is Load.Failed) {
        val downloads=shell.library.keep("downloaded tracks"){shell.library.downloadedTracks}.watch(null).orEmpty()
        val copies=app.stratos.data.offlineAlbum(id,downloads,states)
        copies.firstOrNull()?.let { t ->
            Load.Ready((savedAlbum ?: app.stratos.data.Album(id,t.album ?: "Album",t.albumArtist ?: t.artist,art=t.art)) to copies)
        }
    } else null
    val load=fallback ?: online ?: Load.Failed("No offline copies. Connect to load this album.")
    val tracks = load.value?.second.orEmpty()
    val album = load.value?.first ?: savedAlbum ?: shell.peek?.takeIf { it.id == id }
    val now = shell.player.now.watch(shell.player.now.value)

    Page(album?.title.orEmpty(), padding) {
        if (album == null) return@Page status(load, shell, key)
        item("header") {
            Header(album.title, listOfNotNull(album.year, if (load is Load.Ready) summary(tracks) else null).joinToString(", "), album.artist, album.artistId?.let { a -> { shell.go(ArtistRoute(a)) } }) {
                OpenCase(album.art, now.playing && tracks.any { it.id == now.track?.id }, shell.lifted?.takeIf { it.endsWith(" $id") })
            }
            if (shell.cloud.session.watch(null) != null) SettingRow(if (album.isPlaylist) "Send playlist" else "Send album") {
                shell.sheet = Sheet.Send(app.stratos.cloud.MusicRef("album", album.id, album.title))
            }
            if(fallback!=null) Text("Showing saved tracks only",Modifier.padding(Gutter),style=Type.Small)
            val pinned=id in settings.pinnedAlbums
            if(id.startsWith("yt:MPREb_") && (pinned || tracks.isNotEmpty())) {
                SettingRow("Follow album additions","Add new tracks to complete private playlists when this album refreshes on this phone.",id !in settings.frozenAlbums) {
                    prefs.update { it.copy(frozenAlbums=if(id in it.frozenAlbums) it.frozenAlbums-id else it.frozenAlbums+id) }
                }
                SettingRow("Keep album offline","Check for missing downloads periodically. Turning off keeps saved songs.",pinned) {
                    prefs.update { it.copy(pinnedAlbums=if(pinned) it.pinnedAlbums-id else it.pinnedAlbums+id) }
                    shell.graph.downloads.schedulePins()
                    if(!pinned && fallback==null) shell.act { shell.graph.downloads.save(tracks,true) }
                }
            }
            Controls(tracks, "album:$id", offline=fallback!=null) {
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
            ) { shell.player.play(tracks, i, offline=fallback!=null, collectionId = "album:$id") }
        }
        item("credit") { Text(listOfNotNull("From ${sourceLabel(tracks.firstOrNull()?.id ?: "yt:")}", (album.licence ?: tracks.firstOrNull()?.licence)?.let(::licenceName)).joinToString(", "), Modifier.padding(Gutter), Ink.Faint, style = Type.Small) }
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
            Glass(Modifier.fillMaxWidth().padding(horizontal = Gutter).height(380.dp)) {
                DotPicture(artist.art ?: artist.banner, 56, 56, Modifier.fillMaxSize(), artist.name)
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Ink.Glass.copy(alpha = 0f), Ink.Glass.copy(alpha = .88f), Ink.Glass))).padding(start = 20.dp, end = 20.dp, top = 70.dp, bottom = 20.dp)) {
                    Text(artist.name, Modifier.semantics { heading() }, Ink.Glow, style = Type.big(34), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (artist.followers > 0) Text(count(artist.followers, "follower"), Modifier.padding(top = 4.dp), Ink.GlowSoft, style = Type.Lit)
                }
            }
            Controls(page.tracks) {
                Action(if (saved) "Following" else "Follow", Modifier, if (saved) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, primary = false) {
                    shell.act { shell.library.setSaved(artist, !saved) }
                }
            }
        }
        if (page.tracks.isNotEmpty()) {
            item { SectionTitle("Popular", action = if (page.tracks.size > 5) (if (all) "Show less" else "Show all") else null, first = true) { all = !all } }
            val shown = if (all) page.tracks else page.tracks.take(5)
            items(shown.size, { "${shown[it].id} $it" }) { i ->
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
    val entries = shell.library.keep("entries $id") { shell.library.playlistEntries(id) }.watch(null).orEmpty()
    val tracks = remember(entries) { entries.map { it.track } }
    val links = remember(entries, id) {
        albumLinks(entries.takeWhile { it.sourceId == id && !it.automatic }.map { it.track })
    }
    var expanded by remember(id) { mutableStateOf(emptySet<String>()) }
    val starts = remember(links) { links.associateBy { it.start } }
    val visible = remember(links, expanded, tracks.size) {
        val hidden = links.filter { it.contiguous && it.release !in expanded }
            .flatMapTo(hashSetOf()) { it.positions.drop(1) }
        tracks.indices.filterNot { it in hidden }
    }
    val states = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().associateBy { it.trackId }
    val now = shell.player.now.watch(shell.player.now.value)
    val session = shell.cloud.session.watch(null)
    val playlist = row ?: return Page("", padding) {}
    val sections = remember(playlist.rule) { playlist.rule.smartSections() }

    Page(playlist.name, padding, { if (playlist.isPublic && session != null) ShareButton(id, playlist.name) }) {
        item("header") {
            Header(playlist.name, "${if (playlist.isPublic) "Public" else "Private"}, ${summary(tracks)}", note = playlist.description, showTitle = playlist.name.length > 22) {
                MiniDisc(id, playlist.name, null, tracks.mapNotNull { t -> t.art }.distinct().take(4), Modifier.width(262.dp), big = true)
            }
            if (!playlist.isPublic) SettingRow("Smart sections", when {
                sections.isEmpty() -> "Automatically add matching library songs"
                else -> "${sections.count { it.enabled }} of ${sections.size} active · Edit and reorder"
            }, icon = R.drawable.ic_tune) {
                shell.sheet = Sheet.SmartPlaylist(id)
            }
            if (!playlist.isPublic) SettingRow("Linked playlists", "Order sources, manage hidden songs and see where this playlist is used", icon = R.drawable.ic_link) {
                shell.sheet = Sheet.PlaylistLinks(id)
            }
            val prefs=shell.graph.prefs
            val pinned=id in prefs.settings.watch(prefs.settings.value).pinnedLists
            SettingRow("Keep offline","Save additions about every six hours. Turning off keeps saved copies.",pinned) {
                prefs.update { it.copy(pinnedLists=if(pinned) it.pinnedLists-id else it.pinnedLists+id) }
                shell.graph.downloads.schedulePins()
                if(!pinned && !prefs.settings.value.offlineMode) shell.act { shell.graph.downloads.save(tracks,true) }
            }
            val ready = tracks.filter { states[it.id]?.state == "done" }
            if (ready.isNotEmpty()) SettingRow("Play offline copies", "${ready.size} of ${tracks.size} songs · No audio streaming", icon = R.drawable.ic_download_done) {
                shell.player.play(ready, offline = true, collectionId = "playlist:$id", playAll = true)
            }
            if (session != null && playlist.isPublic) SettingRow("Send playlist") {
                shell.sheet = Sheet.Send(app.stratos.cloud.MusicRef("playlist", id, playlist.name))
            }
            Controls(tracks, "playlist:$id") {
                IconKey(R.drawable.ic_edit, "Edit playlist", size = 54.dp) { shell.sheet = Sheet.EditPlaylist(id) }
                SaveAll(tracks, states.filterValues { it.state == "done" }.keys)
            }
        }
        if (tracks.isEmpty()) item { Notice("This playlist is empty", "Search for a song, open its menu, and choose Add to playlist.", action = "Find songs") { shell.go(SearchRoute) } }
        items(visible.size, { "${tracks[visible[it]].id} ${visible[it]}" }) { rowIndex ->
            val i = visible[rowIndex]
            val link = starts[i]
            if (link != null) {
                val open = link.release in expanded
                val info = if (!link.contiguous) "Across this playlist" else if (open) "Hide tracks" else "Show tracks"
                SettingRow(link.title, "Linked album · ${count(link.songs.size, "song")} · $info", icon = R.drawable.ic_album) {
                    expanded = if (open) expanded - link.release else expanded + link.release
                }
                if (open) {
                    SettingRow("Play album in release order", icon = R.drawable.ic_play_arrow) {
                        shell.player.play(link.songs)
                    }
                    if (!link.contiguous || link.positions.map { tracks[it].id } != link.ordered) {
                        SettingRow("Group in album order", "Keep the first song’s position and move the other songs next to it", icon = R.drawable.ic_link) {
                            shell.act("Grouped in album order") {
                                shell.library.editPlaylistTracks(id) { current ->
                                    check(albumLinks(current).contains(link)) { "The album changed. Reopen this playlist." }
                                    val grouped = link.gather(current)
                                    current.clear()
                                    current.addAll(grouped)
                                }
                            }
                        }
                    }
                    if (link.release.startsWith("yt:")) SettingRow("Open album", "Manage whether private playlists follow new tracks") {
                        shell.go(AlbumRoute(link.release))
                    }
                }
                if (link.contiguous && !open) return@items
            }
            val t = tracks[i]
            val entry = entries[i]
            TrackRow(t, playing = now.track?.id == t.id, saved = states[t.id]?.state == "done",
                detail = when {
                    entry.sourceId != id -> "${t.artist} · From ${entry.sourceName}"
                    entry.automatic -> "${t.artist} · ${entry.sectionLabel}"
                    else -> null
                },
                onMore = { shell.sheet = if (entry.sourceId == id && !entry.automatic) Sheet.TrackMenu(t, id, i) else Sheet.TrackMenu(t, inheritedIn = id) }) { shell.player.play(tracks, i, collectionId = "playlist:$id") }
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
    val title = if (mixed) "Your genres" else genre.ifEmpty { "Discover" }.let(::genreName)
    Page(title, padding) {
        item("title") {
            Text(title, Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
            Text("From YouTube Music", Modifier.padding(horizontal = Gutter, vertical = 4.dp), Ink.Soft, style = Type.Small)
            Controls(tracks) { IconKey(R.drawable.ic_playlist_add, "Add all to a playlist", enabled = tracks.isNotEmpty(), size = 54.dp) { shell.sheet = Sheet.AddTo(tracks) } }
        }
        status(load, shell, key)
        items(tracks.size, { "${tracks[it].id} $it" }) { i -> TrackRow(tracks[i], number = i + 1, playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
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
            Text("History is private. Manage optional history sync in Account settings.", Modifier.padding(horizontal = Gutter, vertical = 6.dp), Ink.Soft, style = Type.Small)
        }
        item { SettingRow("Listening stats", "See your top songs and Taste DNA", icon = R.drawable.ic_history) { shell.go(ListeningRoute()) } }
        if (tracks.isEmpty()) item { Notice("Nothing played yet", "Songs you listen to for more than ten seconds show up here.") }
        items(tracks.size, { tracks[it].id }) { i -> TrackRow(tracks[i], playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i], fromHistory = true) }) { shell.player.play(tracks, i) } }
    }
}
