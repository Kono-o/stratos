package app.stratos.ui

import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import app.stratos.data.artistKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.stratos.Messages
import app.stratos.R
import app.stratos.data.playlistIds
import app.stratos.source.Lyrics
import app.stratos.source.YouTube

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bottom(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = RoundedCornerShape(topStart = Corner.Sheet, topEnd = Corner.Sheet), containerColor = Ink.Panel, contentColor = Ink.Text,
    scrimColor = Color(0xB3000000), dragHandle = { Grip() },
) {
    Box {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(bottom = 16.dp), content = content)
        // A sheet has its own window in front of the app, where the usual message would go unseen.
        Messages(Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding().padding(bottom = 16.dp))
    }
}

@Composable
private fun Grip() = Canvas(Modifier.padding(top = 12.dp, bottom = 16.dp).size(38.dp, 3.dp)) { drawRoundRect(Ink.Faint.copy(alpha = .5f), cornerRadius = CornerRadius.Zero) }

@Composable
fun Sheets() {
    val shell = LocalShell.current
    val close = { shell.sheet = null }
    when (val sheet = shell.sheet) {
        null -> Unit
        is Sheet.TrackMenu -> Bottom(close) { TrackMenu(sheet) }
        is Sheet.Info -> Bottom(close) { SongInfo(sheet) }
        is Sheet.PlaylistMenu -> Bottom(close) { PlaylistMenu(sheet.list) }
        is Sheet.AlbumMenu -> Bottom(close) { AlbumMenu(sheet.album) }
        is Sheet.ArtistMenu -> Bottom(close) { ArtistMenu(sheet.artist) }
        is Sheet.Share -> Bottom(close) { androidx.compose.runtime.key(sheet) { ShareSheet(sheet.draft, sheet.made) } }
        is Sheet.Recovery -> Bottom(close) { RecoveryCode(sheet.welcome) }
        is Sheet.Rename -> Bottom(close) { Rename() }
        is Sheet.Password -> Bottom(close) { ChangePassword() }
        is Sheet.EditProfile -> Bottom(close) { EditProfile() }
        is Sheet.AddTo -> Bottom(close) { AddTo(sheet) }
        is Sheet.NewPlaylist -> Bottom(close) { NewPlaylist(sheet) }
        is Sheet.CollectionOptions -> Bottom(close) { CollectionSettings(sheet.id) }
        is Sheet.SmartPlaylist -> Bottom(close) { SmartPlaylist(sheet.id) }
        is Sheet.PlaylistLinks -> Bottom(close) { PlaylistLinks(sheet.id) }
        is Sheet.EditPlaylist -> Bottom(close) { EditPlaylist(sheet.id) }
        is Sheet.LinkSongs -> Bottom(close) { LinkSongs(sheet.track) }
        is Sheet.EditTags -> Bottom(close) { EditTags(sheet.track) }
        is Sheet.Send -> Bottom(close) { SendSheet(sheet.attachment) }
        is Sheet.AddMusic -> Bottom(close) { AddMusic() }
        is Sheet.Link -> Bottom(close) { AddLink(sheet.address) }
        is Sheet.Sleep -> Bottom(close) { SleepTimer() }
    }
}

@Composable
private fun Item(icon: Int, label: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically,
) { Glyph(icon, tint = Ink.Soft, size = 22.dp); Text(label, Modifier.padding(start = 16.dp), style = Type.Row) }

@Composable
private fun MenuHead(title: String, detail: String, art: @Composable (Modifier) -> Unit) = Row(Modifier.padding(start = Gutter, end = Gutter, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    art(Modifier.size(64.dp).clip(RoundedCornerShape(Corner.Art)))
    Column(Modifier.padding(start = 14.dp)) {
        Text(title, style = Type.Section, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(detail, Modifier.padding(top = 3.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Plays, queues or shares a collection whose songs still have to be read. */
@Composable
private fun PlayItems(from: String, load: suspend () -> List<app.stratos.data.Track>) {
    val shell = LocalShell.current
    fun with(block: (List<app.stratos.data.Track>) -> Unit) { shell.sheet = null; shell.act { block(load().ifEmpty { error("There are no songs here yet") }) } }
    Item(R.drawable.ic_play_arrow, "Play") { with { shell.player.play(it, collectionId = from, playAll = true) } }
    Item(R.drawable.ic_shuffle, "Shuffle") { with { shell.player.play(it, shuffle = true, collectionId = from) } }
    Item(R.drawable.ic_queue_music, "Add to queue") { with { shell.player.enqueue(it); shell.graph.say("Added ${count(it.size, "song")} to the queue") } }
}

@Composable
private fun PlaylistMenu(list: app.stratos.data.PlaylistCard) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    suspend fun songs() = shell.library.playlistEntries(list.id).first().map { it.track }
    MenuHead(list.name, count(list.count, "song") + if (list.isPublic) ", public" else ", private") { Covers(list.covers, it) }
    PlayItems("playlist:${list.id}") { songs() }
    Item(R.drawable.ic_share, "Share") { shell.share(list) }
    Item(R.drawable.ic_edit, "Edit name and details") { shell.sheet = Sheet.EditPlaylist(list.id) }
    Item(R.drawable.ic_playlist_add, "Copy to another playlist") { shell.act { shell.sheet = Sheet.AddTo(songs()) } }
    val pinned = list.id in prefs.settings.watch(prefs.settings.value).pinnedLists
    Item(if (pinned) R.drawable.ic_download_done else R.drawable.ic_download, if (pinned) "Stop keeping offline" else "Keep offline") {
        shell.sheet = null
        prefs.update { it.copy(pinnedLists = if (pinned) it.pinnedLists - list.id else it.pinnedLists + list.id) }
        shell.graph.downloads.schedulePins()
        if (pinned) shell.graph.say("Songs already saved stay on this phone")
        else if (!prefs.settings.value.offlineMode) shell.act { shell.graph.downloads.save(songs(), true); shell.graph.say("Keeping ${list.name} offline") }
    }
    Item(R.drawable.ic_delete, "Delete playlist") { shell.deletePlaylist(list.id) }
}

@Composable
private fun AlbumMenu(album: app.stratos.data.Album) {
    val shell = LocalShell.current
    val saved = shell.library.keep("albums") { shell.library.albums }.watch(null).orEmpty().any { it.id == album.id }
    suspend fun songs() = shell.catalog.album(album.id).second
    MenuHead(album.title, album.artist) { Art(album.art, it) }
    PlayItems("album:${album.id}") { songs() }
    Item(R.drawable.ic_share, "Share") { shell.act { shell.sheet = Sheet.Share(app.stratos.cloud.Shareable.album(album, songs())) } }
    Item(R.drawable.ic_playlist_add, "Add to playlist") { shell.act { shell.sheet = Sheet.AddTo(songs()) } }
    Item(R.drawable.ic_download, "Save offline") { shell.sheet = null; shell.act { shell.save(songs()) } }
    album.artistId?.let { Item(R.drawable.ic_person, "Go to artist") { shell.go(ArtistRoute(it)); shell.sheet = null } }
    Item(if (saved) R.drawable.ic_close else R.drawable.ic_favorite, if (saved) "Remove from library" else "Add to library") { shell.sheet = null; shell.keep(album, !saved) }
}

@Composable
private fun ArtistMenu(artist: app.stratos.data.Artist) {
    val shell = LocalShell.current
    val saved = shell.library.keep("artists") { shell.library.artists }.watch(null).orEmpty().any { it.id == artist.id }
    suspend fun songs() = shell.catalog.artist(artist.id).tracks
    MenuHead(artist.name, if (saved) "Following" else "Artist") { Art(artist.art, it) }
    PlayItems("artist:${artist.id}") { songs() }
    Item(R.drawable.ic_share, "Share") { shell.act { shell.sheet = Sheet.Share(app.stratos.cloud.Shareable.artist(artist, songs())) } }
    Item(if (saved) R.drawable.ic_close else R.drawable.ic_favorite, if (saved) "Stop following" else "Follow") { shell.sheet = null; shell.keep(artist, !saved) }
}

@Composable
private fun TrackMenu(sheet: Sheet.TrackMenu) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val t = sheet.track
    val liked = shell.library.keep("likes") { shell.library.likes }.watch(null).orEmpty().any { it.id == t.id }
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().firstOrNull { it.trackId == t.id }
    fun done(block: () -> Unit): () -> Unit = { shell.sheet = null; block() }

    Row(Modifier.padding(start = Gutter, end = Gutter, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(t.art, Modifier.size(64.dp).clip(RoundedCornerShape(Corner.Art)))
        Column(Modifier.padding(start = 14.dp)) {
            Text(t.title, style = Type.Section, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${t.artist}, from ${t.source}", Modifier.padding(top = 3.dp), Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val privacy = shell.graph.prefs.privacy
    val incognito = privacy.session.watch(privacy.session.value).active
    Item(if (liked) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (liked) "Unlike" else "Like", done {
        shell.act {
            shell.library.setLiked(t, !liked)
            if (liked) shell.graph.say("Removed from Liked songs", "Undo") { shell.act { shell.library.setLiked(t, true) } }
        }
    })
    Item(R.drawable.ic_playlist_play, "Play next", done { shell.player.playNext(t); shell.graph.say("Playing next") })
    Item(R.drawable.ic_queue_music, "Add to queue", done { shell.player.enqueue(listOf(t)); shell.graph.say("Added to queue") })
    Item(R.drawable.ic_playlist_add, "Add to playlist") { shell.sheet = Sheet.AddTo(listOf(t)) }
    if (t.id.startsWith("yt:")) Item(R.drawable.ic_share, "Share") { shell.sheet = Sheet.Share(app.stratos.cloud.Shareable.track(t)) }
    if(t.isEpisode) t.showId?.let { id ->
        Item(R.drawable.ic_album,"Open show · ${t.artist}",done { shell.go(ShowRoute(id,t.artist)) })
        if(shell.player.now.value.track?.id==t.id) t.chapters.forEach { chapter ->
            Item(R.drawable.ic_history,"${clock(chapter.at)} · ${chapter.title}",done { shell.player.seek(chapter.at) })
        }
    }
    if (t.isEpisode && !incognito && shell.player.now.watch(shell.player.now.value).track?.id==t.id) {
        val prefs=shell.graph.prefs
        val marks=prefs.settings.watch(prefs.settings.value).bookmarks[t.id].orEmpty()
        Item(R.drawable.ic_pin, "Bookmark this position", done {
            val at=shell.player.lyricPosition().coerceAtLeast(0)
            prefs.update { it.copy(bookmarks=it.bookmarks+(t.id to (marks+at).distinct().takeLast(30).sorted())) }
            shell.graph.say("Saved at ${clock(at)}")
        })
        marks.forEach { at ->
            Item(R.drawable.ic_history,"Jump to ${clock(at)}",done { shell.player.seek(at) })
        }
        if(marks.isNotEmpty()) Item(R.drawable.ic_undo,"Remove last bookmark") {
            prefs.update { it.copy(bookmarks=it.bookmarks+(t.id to marks.dropLast(1))) }
        }
    }
    sheet.inheritedIn?.let { parent ->
        MatchExplanation(parent, t.id)
        Item(R.drawable.ic_close, "Hide in this playlist", done {
            shell.act("Hidden here · Restore in Linked playlists") { shell.library.exclude(parent, t.id, true) }
        })
        Item(R.drawable.ic_playlist_add, "Keep as a direct song", done {
            shell.act("Kept in this playlist") { shell.library.addToPlaylist(parent, listOf(t)) }
        })
    }
    if (sheet.playlist != null) {
        fun edit(change: (MutableList<app.stratos.data.Track>) -> Unit) = done {
            shell.act { shell.library.editPlaylistTracks(sheet.playlist) { tracks ->
                check(tracks.getOrNull(sheet.index)?.id == t.id) { "This playlist changed. Open the song again." }
                change(tracks)
            } }
        }
        if (sheet.index > 0) Item(R.drawable.ic_drag_indicator, "Move to top", edit { it.add(0, it.removeAt(sheet.index)) })
        Item(R.drawable.ic_close, "Remove from this playlist", done {
            shell.act {
                shell.library.editPlaylistTracks(sheet.playlist) { tracks ->
                    check(tracks.getOrNull(sheet.index)?.id == t.id) { "This playlist changed. Open the song again." }
                    tracks.removeAt(sheet.index)
                }
                shell.graph.say("Removed from this playlist", "Undo") {
                    shell.act { shell.library.editPlaylistTracks(sheet.playlist) { it.add(sheet.index.coerceAtMost(it.size), t) } }
                }
            }
        })
    }
    when {
        t.isLocal -> {
            // Nothing can bring an imported file back, so it takes a second tap.
            var sure by remember { mutableStateOf(false) }
            Item(R.drawable.ic_delete, if (sure) "Tap again to delete from phone" else "Delete from phone") {
                if (sure) done { shell.act("Deleted") { shell.graph.downloads.remove(t.id) } }() else sure = true
            }
        }
        saved != null -> Item(R.drawable.ic_delete, if (saved.state == "done") "Remove offline copy" else "Cancel saving", done { shell.act { shell.graph.downloads.remove(t.id) } })
        t.canSave -> Item(R.drawable.ic_download, "Save offline", done { shell.save(listOf(t)) })
        else -> Item(R.drawable.ic_cloud_off, "Streaming only. The artist hasn't allowed copies.", {})
    }
    if (sheet.fromHistory) Item(R.drawable.ic_delete, "Remove from history", done { shell.act("Removed from this phone's history") { shell.library.forgetPlays(t.id) } })
    t.artistId?.let { Item(R.drawable.ic_person, "Go to artist", done { shell.go(ArtistRoute(it)) }) }
    t.albumId?.let { Item(R.drawable.ic_album, "Go to album", done { shell.go(AlbumRoute(it)) }) }
    if (!t.isEpisode && t.id.startsWith("yt:")) Item(R.drawable.ic_shuffle, "Start song radio", done {
        shell.graph.say("Finding songs like ${t.title}")
        shell.act {
            val related = shell.catalog.radio(t)
            if (related.isEmpty()) error("No related songs for this track")
            shell.player.play(listOf(t) + related)
            shell.playerOpen = true
        }
    })
    if (t.id.startsWith("yt:") && shell.cloud.session.watch(null) != null) Item(R.drawable.ic_person, "Send song") {
        shell.sheet = Sheet.Send(app.stratos.cloud.MusicRef("track", t.id, t.title, t.artist))
    }
    Item(R.drawable.ic_info, "Song info") { shell.sheet = Sheet.Info(t) }
    if (t.isLocal) Item(R.drawable.ic_edit, "Edit song details") { shell.sheet = Sheet.EditTags(t) }
    Item(R.drawable.ic_link, "Linked songs") { shell.sheet = Sheet.LinkSongs(t) }
    if(!incognito && !t.isEpisode && t.artist.isNotBlank()) {
        val prefs=shell.graph.prefs
        val artist=t.artistKey()
        val likedArtist=artist in prefs.settings.watch(prefs.settings.value).favoriteArtists
        Item(R.drawable.ic_person,if(likedArtist)"Stop prioritizing ${t.artist}" else "Recommend more from ${t.artist}",done {
            prefs.update { s -> s.copy(
                favoriteArtists=if(likedArtist)s.favoriteArtists-artist else (s.favoriteArtists+artist).toList().takeLast(500).toSet(),
                hiddenArtists=s.hiddenArtists-artist) }
        })
    }
    t.page?.takeIf { it.startsWith("https://") }?.let { Item(R.drawable.ic_open_in_new, "Open source page", done { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) } }) }
    Item(R.drawable.ic_history, if (incognito) "End incognito" else "Start incognito", done { shell.setPrivate(!incognito) })
}

@Composable
private fun AddTo(sheet: Sheet.AddTo) {
    val shell = LocalShell.current
    val lists = shell.library.keep("playlists") { shell.library.playlists }.watch(null).orEmpty()
    Text("Add to playlist", Modifier.padding(horizontal = Gutter).padding(bottom = 10.dp), style = Type.Section)
    ListRow("New playlist", "Start with ${count(sheet.tracks.size, "song")}", null, { shell.sheet = Sheet.NewPlaylist(sheet.tracks) }) { Box(it.well(Corner.Art), Alignment.Center) { Glyph(R.drawable.ic_add) } }
    var repeats by remember(sheet) { mutableStateOf(false) }
    if (lists.isNotEmpty()) SettingRow("Allow duplicates", "By default, skip songs already added directly", repeats) { repeats = !repeats }
    lists.forEach { p ->
        ListRow(p.name, count(p.count, "song"), null, {
            shell.sheet = null
            shell.act {
                val n = shell.library.addToPlaylist(p.id, sheet.tracks, repeats)
                shell.graph.say(when (n) {
                    0 -> "Already in ${p.name}"
                    sheet.tracks.size -> "Added to ${p.name}"
                    else -> "Added $n · Skipped ${sheet.tracks.size - n} duplicates"
                })
                if (n == 1) sheet.tracks.singleOrNull()?.let { shell.catalog.checkAlbum(p.id, it) }
            }
        }) { Covers(p.covers, it.clip(RoundedCornerShape(Corner.Art))) }
    }
}

@Composable
private fun NewPlaylist(sheet: Sheet.NewPlaylist) {
    val shell = LocalShell.current
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun make() { if (name.isNotBlank()) { shell.sheet = null; shell.act { val id = shell.library.createPlaylist(name, sheet.tracks); if (sheet.tracks.isEmpty()) shell.go(PlaylistRoute(id)) else shell.graph.say("Added to $name") } } }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp)) {
        Text("New playlist", style = Type.Section)
        Field(name, { name = it.take(100) }, "Name", Modifier.focusRequester(focus), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { make() }))
        Action("Create", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { make() }
    }
}

@Composable
private fun EditPlaylist(id: String) {
    val shell = LocalShell.current
    val row = shell.library.keep("playlist $id") { shell.library.dao.playlist(id) }.watch(null) ?: return
    val session = shell.cloud.session.watch(null)
    var name by remember(row.id) { mutableStateOf(row.name) }
    var about by remember(row.id) { mutableStateOf(row.description) }
    var public by remember(row.id) { mutableStateOf(row.isPublic) }
    Text("Edit playlist", Modifier.padding(horizontal = Gutter), style = Type.Section)
    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Field(name, { name = it.take(100) }, "Name")
        Field(about, { about = it.take(500) }, "Description", singleLine = false)
    }
    if (row.rule != null || row.children.playlistIds().isNotEmpty() || row.excluded != "[]") SettingRow("Private dynamic playlist", "Make a snapshot to share an independent copy.") {
        shell.sheet = Sheet.PlaylistLinks(id)
    } else if (session != null) SettingRow("Public", "Shows on your profile, and anyone with the link can open it", public) { public = !public }
    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Action("Save", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { shell.sheet = null; shell.act { shell.library.editPlaylist(id) { it.copy(name = name.trim(), description = about.trim(), isPublic = public) } } }
        Action("Delete playlist", Modifier.fillMaxWidth(), R.drawable.ic_delete, primary = false) {
            shell.deletePlaylist(id)
        }
    }
}

@Composable
private fun AddMusic() {
    val shell = LocalShell.current
    Text("Add music", Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp), style = Type.Section)
    SettingRow("New playlist", icon = R.drawable.ic_playlist_add) { shell.sheet = Sheet.NewPlaylist() }
    SettingRow("Import audio files", "Copy music from this device", icon = R.drawable.ic_add) { shell.importFiles() }
    SettingRow("Add from a link", "A song, album or playlist from YouTube Music, or anything from Stratos", icon = R.drawable.ic_link) { shell.sheet = Sheet.Link() }
}

@Composable
private fun AddLink(start: String) {
    val shell = LocalShell.current
    var link by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val video = remember(link) { YouTube.videoId(link) }
    val playlist = remember(link) { video == null && YouTube.albumKey(link) != null }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp)) {
        Text("Add from a link", style = Type.Section)
        Text("Paste a link from YouTube Music, or one somebody shared from Stratos.", color = Ink.Soft, style = Type.Body)
        Field(link, { link = it.trim() }, "https://", keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
        problem?.let { Text(it, style = Type.Body) }
        if (app.stratos.cloud.Address.of(link) != null) { Action("Open", Modifier.fillMaxWidth()) { shell.sheet = null; shell.visit(link) }; return@Column }
        fun look(add: Boolean) {
            busy = true; problem = null
            // The sheet may be closed, or replaced, before the answer arrives. Then nothing should open or close by itself.
            fun waiting() = shell.sheet is Sheet.Link
            shell.scope.launchCatching({ problem = explain(it); busy = false; if (!waiting()) shell.graph.say(explain(it)) }) {
                if (playlist) {
                    val (album) = shell.catalog.linkAlbum(link)
                    if (add) shell.library.setSaved(album, true)
                    if (waiting()) { shell.sheet = null; shell.open(album) }
                    if (add) shell.graph.say("Added ${album.title}")
                } else {
                    val (track) = shell.catalog.resolve(link)
                    if (add) shell.library.setLiked(track, true) else if (waiting()) { shell.player.play(listOf(track)); shell.playerOpen = true }
                    if (waiting()) { shell.sheet = null; if (add) shell.libraryTab = 1 }
                    if (add) shell.graph.say("Added ${track.title} to Liked songs")
                }
            }
        }
        Action(if (busy) "Looking it up" else if (playlist) "Open" else "Play", Modifier.fillMaxWidth(), enabled = (video != null || playlist) && !busy) { look(false) }
        Action(if (playlist) "Add to library" else "Add to Liked songs", Modifier.fillMaxWidth(), primary = false, enabled = (video != null || playlist) && !busy) { look(true) }
    }
}

@Composable
private fun SleepTimer() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val at = now.sleepAt
    var minutes by remember { mutableStateOf(30f) }
    val length = minutes.roundToInt()
    Text("Sleep timer", Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp), style = Type.Section)
    if (at != null || now.sleepAtEnd) Item(R.drawable.ic_close, if (at == null) "Turn off (stops after this song)" else "Turn off (${span(at - android.os.SystemClock.elapsedRealtime() + 59_000)} left)") { shell.player.setSleep(null); shell.sheet = null }
    if (now.track != null) Item(R.drawable.ic_timer, if (now.track.isEpisode) "At the end of this episode" else "At the end of this song") { shell.player.setSleepAtEnd(); shell.sheet = null; shell.graph.say("Music stops after this one") }
    Column(Modifier.padding(horizontal = Gutter, vertical = 10.dp)) {
        Text("In ${span(length * 60_000L)}", style = Type.Row)
        Slide(minutes, { minutes = (it / 5).roundToInt() * 5f }, 5f..180f, "Minutes until the music stops")
        Action("Start", Modifier.fillMaxWidth().padding(top = 6.dp)) { shell.player.setSleep(length); shell.sheet = null; shell.graph.say("Music stops in ${span(length * 60_000L)}") }
    }
}

@Composable
private fun InfoHeading(text: String) =
    Text(text, Modifier.padding(start = Gutter, end = Gutter, top = 20.dp, bottom = 2.dp), Ink.Soft, style = Type.Nav)

@Composable
private fun InfoLine(label: String, value: String) = Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp), verticalAlignment = Alignment.Top) {
    Text(label, Modifier.width(104.dp), Ink.Faint, style = Type.Small)
    Text(value, Modifier.weight(1f), style = Type.Body)
}

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

/** "2013-05-17" as "17 May 2013"; a year or year-month stays as precise as it was. */
private fun prettyDate(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val m = Regex("""^(\d{4})(?:-(\d{2})(?:-(\d{2}))?)?""").find(text) ?: return text
    val year = m.groupValues[1]
    val month = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 }
    val day = m.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 }
    return when {
        month == null -> year
        day == null -> "${MONTHS[month - 1]} $year"
        else -> "$day ${MONTHS[month - 1]} $year"
    }
}

private fun lyricsPreview(lyrics: Lyrics): String {
    val raw = lyrics.plain?.trim()?.takeIf { it.isNotEmpty() }
        ?: lyrics.lines.map { it.text }.filter { it.isNotBlank() }.joinToString("\n")
    if (raw.isBlank()) return "Lyrics available"
    val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
    var shown = lines.take(8).joinToString("\n")
    if (shown.length > 520) shown = shown.take(520).trimEnd() + "…"
    else if (lines.size > 8) shown += "\n…"
    return shown
}

@Composable
private fun SongInfo(sheet: Sheet.Info) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    val scope = rememberCoroutineScope()
    var track by remember(sheet.track.id) { mutableStateOf(sheet.track) }
    var looking by remember(sheet.track.id) { mutableStateOf(false) }
    var problem by remember(sheet.track.id) { mutableStateOf<String?>(null) }

    fun fetch(force: Boolean) {
        if (looking) return
        looking = true
        problem = null
        scope.launchCatching({ e -> problem = explain(e); looking = false }) {
            val updated = shell.graph.metadata.enrich(track, force)
            shell.library.updateTrack(updated)
            shell.player.updateTrack(updated)
            track = updated
            looking = false
        }
    }

    LaunchedEffect(sheet.track.id, settings.metadata) {
        if (!track.isLocal && settings.metadata && track.enrichedAt == 0L) fetch(false)
    }

    Row(Modifier.padding(horizontal = Gutter, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(track.art, Modifier.size(84.dp).clip(RoundedCornerShape(Corner.Art)))
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(track.title, style = Type.Section, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(track.artist, Modifier.padding(top = 3.dp), Ink.Soft, style = Type.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("From ${track.source}", Modifier.padding(top = 3.dp), Ink.Faint, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    if (!settings.metadata) {
        Notice(
            "Song details are off",
            "Looking up genres, release dates, credits and artwork sends the song's title and artist to MusicBrainz and the iTunes Search API.",
            action = "Turn on",
        ) { prefs.update { it.copy(metadata = true) } }
    } else when {
        looking -> Text("Looking up details", Modifier.padding(horizontal = Gutter).padding(top = 16.dp), Ink.Soft, style = Type.Small)
        problem != null -> Text("Couldn't fetch details: $problem", Modifier.padding(horizontal = Gutter).padding(top = 16.dp), Ink.Soft, style = Type.Small)
    }

    val date = prettyDate(track.releaseDate)?.let { d -> track.era?.let { "$d · $it" } ?: d }
    val genres = (track.genres + listOfNotNull(track.genre)).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    val tags = track.tags.filter { tag -> genres.none { it.equals(tag, true) } }
    val basics = buildList {
        add("Artist" to track.artist)
        track.albumArtist?.takeIf { !it.equals(track.artist, ignoreCase = true) }?.let { add("Album artist" to it) }
        track.album?.let { add("Album" to it) }
        date?.let { add("Released" to it) }
        track.releaseType?.let { add("Release" to it) }
        if (track.trackNumber != null || track.discNumber != null) {
            val parts = buildList {
                track.discNumber?.let { d -> add("Disc $d" + (track.discCount?.takeIf { it > 1 }?.let { " of $it" }.orEmpty())) }
                track.trackNumber?.let { n -> add("Track $n" + (track.trackCount?.takeIf { it > 0 }?.let { " of $it" }.orEmpty())) }
            }
            add("Position" to parts.joinToString(", "))
        }
        if (genres.isNotEmpty()) add("Genres" to genres.joinToString(", ") { it.replaceFirstChar { c -> c.uppercase() } })
        if (tags.isNotEmpty()) add("Tags" to tags.joinToString(", ") { it.replaceFirstChar { c -> c.uppercase() } })
        track.mood?.let { add("Mood" to it) }
        track.explicit?.let { add("Explicit" to if (it) "Yes" else "No") }
    }
    val tech = buildList {
        track.bpm?.let { add("Tempo" to "$it BPM") }
        track.musicalKey?.let { add("Key" to it) }
    }
    val ids = buildList {
        track.isrc?.let { add("ISRC" to it) }
        track.label?.let { add("Label" to it) }
        track.mbid?.let { add("MusicBrainz" to it) }
        track.releaseMbid?.let { add("Release ID" to it) }
        track.copyright?.let { add("Copyright" to it) }
        track.metadataSource?.let { add("Details from" to it) }
    }

    if (settings.metadata && !looking && basics.size <= 1 && track.credits.isEmpty() && tech.isEmpty() && ids.isEmpty()) {
        Text("No extra details found for this song yet.", Modifier.padding(horizontal = Gutter).padding(top = 16.dp), Ink.Soft, style = Type.Body)
    }
    if (basics.isNotEmpty()) { InfoHeading("About"); basics.forEach { (k, v) -> InfoLine(k, v) } }
    if (track.credits.isNotEmpty()) {
        InfoHeading("Credits")
        track.credits.forEach { credit ->
            val colon = credit.indexOf(':')
            if (colon > 0) InfoLine(credit.substring(0, colon), credit.substring(colon + 1).trim()) else InfoLine("Credit", credit)
        }
    }
    if (tech.isNotEmpty()) { InfoHeading("Sound"); tech.forEach { (k, v) -> InfoLine(k, v) } }
    if (ids.isNotEmpty()) { InfoHeading("Details"); ids.forEach { (k, v) -> InfoLine(k, v) } }

    InfoHeading("Lyrics")
    if (!settings.lyrics) {
        InfoLine("Lyrics", "Turned off in YouTube Music settings")
    } else {
        val key = "lyrics:${track.id}:${settings.lyricLibraries.sorted()}"
        val load = load(key) { java.util.Optional.ofNullable(shell.graph.lyrics.find(track, settings.lyricLibraries)) }
        val lyrics = load.value?.orElse(null)
        when {
            load is Load.Busy -> InfoLine("Lyrics", "Looking up lyrics…")
            load is Load.Failed -> InfoLine("Lyrics", "Couldn't load lyrics")
            lyrics == null -> InfoLine("Lyrics", "No lyrics found")
            lyrics.instrumental -> InfoLine("Lyrics", "Instrumental, no words")
            else -> {
                InfoLine("Lyrics", lyricsPreview(lyrics))
                InfoLine("Library", lyrics.provider)
                InfoLine("Timing", if (lyrics.synced) (if (lyrics.wordSync) "Synced word by word" else "Synced to the song") else "Plain text")
            }
        }
    }

    if (settings.metadata) {
        Action(
            if (looking) "Looking up…" else "Refresh details", Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(top = 22.dp),
            icon = R.drawable.ic_info, primary = false, enabled = !looking,
        ) { fetch(true) }
        Text(
            "Genres, credits, artwork and identifiers come from MusicBrainz and the iTunes Search API whenever a song plays or you open Song info. They are kept on this phone.",
            Modifier.padding(horizontal = Gutter).padding(top = 10.dp, bottom = 8.dp), Ink.Faint, style = Type.Small,
        )
    }
}

@Composable
private fun EditTags(track: app.stratos.data.Track) {
    val shell = LocalShell.current
    var title by remember { mutableStateOf(track.title) }
    var artist by remember { mutableStateOf(track.artist) }
    var album by remember { mutableStateOf(track.album.orEmpty()) }
    var genre by remember { mutableStateOf(track.genres.ifEmpty { listOfNotNull(track.genre) }.joinToString(", ")) }
    var year by remember { mutableStateOf(track.releaseYear?.toString().orEmpty()) }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Text("Edit song details", style = Type.Section)
        Field(title, { title = it }, "Title")
        Field(artist, { artist = it }, "Artist")
        Field(album, { album = it }, "Album")
        Field(genre, { genre = it }, "Genres, separated by commas")
        Field(year, { year = it.filter(Char::isDigit).take(4) }, "Release year")
        Action("Save on device", Modifier.fillMaxWidth(), enabled = title.isNotBlank() && artist.isNotBlank() &&
            (year.isEmpty() || year.toIntOrNull() in 1000..9999)) {
            val genres = genre.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
            val edited = track.copy(title = title.trim(), artist = artist.trim(), album = album.trim().ifEmpty { null },
                genre = genres.firstOrNull(), genres = genres, enrichedAt = System.currentTimeMillis(),
                releaseDate = if (year == track.releaseYear?.toString().orEmpty()) track.releaseDate else year.ifEmpty { null })
            shell.sheet = null
            shell.act("Song details saved") {
                shell.library.updateTrack(edited)
                shell.player.updateTrack(edited)
                if (edited.title != track.title || edited.artist != track.artist || edited.album != track.album) {
                    shell.reload("lyrics:${track.id}:${shell.graph.prefs.settings.value.lyricLibraries.sorted()}")
                }
            }
        }
    }
}
