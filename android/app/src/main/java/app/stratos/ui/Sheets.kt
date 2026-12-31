package app.stratos.ui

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
import app.stratos.R
import app.stratos.source.Lyrics
import app.stratos.source.YouTube

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bottom(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = RoundedCornerShape(topStart = Corner.Sheet, topEnd = Corner.Sheet), containerColor = Ink.Panel, contentColor = Ink.Text,
    scrimColor = Color(0xB3000000), dragHandle = { Grip() },
) { Column(Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(bottom = 16.dp), content = content) }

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
        is Sheet.AddTo -> Bottom(close) { AddTo(sheet) }
        is Sheet.NewPlaylist -> Bottom(close) { NewPlaylist(sheet) }
        is Sheet.EditPlaylist -> Bottom(close) { EditPlaylist(sheet.id) }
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
    Item(R.drawable.ic_info, "Song info") { shell.sheet = Sheet.Info(t) }
    Item(if (liked) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (liked) "Unlike" else "Like", done { shell.act { shell.library.setLiked(t, !liked) } })
    Item(R.drawable.ic_playlist_play, "Play next", done { shell.player.playNext(t); shell.graph.say("Playing next") })
    Item(R.drawable.ic_queue_music, "Add to queue", done { shell.player.enqueue(listOf(t)); shell.graph.say("Added to queue") })
    Item(R.drawable.ic_playlist_add, "Add to playlist") { shell.sheet = Sheet.AddTo(listOf(t)) }
    if (sheet.playlist != null) {
        fun edit(change: (MutableList<app.stratos.data.Track>) -> Unit) = done {
            shell.act { shell.library.setPlaylistTracks(sheet.playlist, shell.library.playlistTracksNow(sheet.playlist).toMutableList().also(change)) }
        }
        if (sheet.index > 0) Item(R.drawable.ic_drag_indicator, "Move to top", edit { it.add(0, it.removeAt(sheet.index)) })
        Item(R.drawable.ic_close, "Remove from this playlist", edit { it.removeAt(sheet.index) })
    }
    when {
        t.isLocal -> Item(R.drawable.ic_delete, "Delete from phone", done { shell.act("Deleted") { shell.graph.downloads.remove(t.id) } })
        saved != null -> Item(R.drawable.ic_delete, if (saved.state == "done") "Remove offline copy" else "Cancel saving", done { shell.act { shell.graph.downloads.remove(t.id) } })
        t.canSave -> Item(R.drawable.ic_download, "Save offline", done { shell.save(listOf(t)) })
        else -> Item(R.drawable.ic_cloud_off, "Streaming only. The artist hasn't allowed copies.", {})
    }
    t.artistId?.let { Item(R.drawable.ic_person, "Go to artist", done { shell.go(ArtistRoute(it)) }) }
    t.albumId?.let { Item(R.drawable.ic_album, "Go to album", done { shell.go(AlbumRoute(it)) }) }
    t.page?.takeIf { it.startsWith("https://") }?.let { Item(R.drawable.ic_open_in_new, "Open source page", done { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) } }) }
}

@Composable
private fun AddTo(sheet: Sheet.AddTo) {
    val shell = LocalShell.current
    val lists = shell.library.keep("playlists") { shell.library.playlists }.watch(null).orEmpty()
    Text("Add to playlist", Modifier.padding(horizontal = Gutter).padding(bottom = 10.dp), style = Type.Section)
    ListRow("New playlist", "Start with ${count(sheet.tracks.size, "song")}", null, { shell.sheet = Sheet.NewPlaylist(sheet.tracks) }) { Box(it.well(Corner.Art), Alignment.Center) { Glyph(R.drawable.ic_add) } }
    lists.forEach { p ->
        ListRow(p.name, count(p.count, "song"), null, { shell.sheet = null; shell.act("Added to ${p.name}") { shell.library.addToPlaylist(p.id, sheet.tracks) } }) { Covers(p.covers, it.clip(RoundedCornerShape(Corner.Art))) }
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
    var sure by remember { mutableStateOf(false) }
    Text("Edit playlist", Modifier.padding(horizontal = Gutter), style = Type.Section)
    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Field(name, { name = it.take(100) }, "Name")
        Field(about, { about = it.take(500) }, "Description", singleLine = false)
    }
    SettingRow("Public", if (session == null) "Sign in to share playlists" else "Shows on your profile, and anyone with the link can open it", public && session != null) { if (session == null) { shell.sheet = null; shell.go(AuthRoute()) } else public = !public }
    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Action("Save", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { shell.sheet = null; shell.act { shell.library.editPlaylist(id) { it.copy(name = name.trim(), description = about.trim(), isPublic = public) } } }
        Action(if (sure) "Tap again to delete" else "Delete playlist", Modifier.fillMaxWidth(), R.drawable.ic_delete, primary = false) {
            if (!sure) sure = true else { shell.sheet = null; shell.nav.popBackStack(); shell.act("Playlist deleted") { shell.library.deletePlaylist(id) } }
        }
    }
}

@Composable
private fun AddMusic() {
    val shell = LocalShell.current
    Text("Add music", Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp), style = Type.Section)
    SettingRow("New playlist", icon = R.drawable.ic_playlist_add) { shell.sheet = Sheet.NewPlaylist() }
    SettingRow("Import audio files", "Copies them into Stratos so they always work offline", icon = R.drawable.ic_upload_file) { shell.importFiles() }
    SettingRow("Add from a link", "A YouTube video, album or playlist, or a recording under an open licence", icon = R.drawable.ic_link) { shell.sheet = Sheet.Link() }
    SettingRow("Connect a music server", "Navidrome, Funkwhale and other Subsonic servers", icon = R.drawable.ic_dns) { shell.sheet = null; shell.go(SourcesRoute) }
}

@Composable
private fun AddLink(start: String) {
    val shell = LocalShell.current
    var link by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val session = shell.cloud.session.watch(null)
    val video = remember(link) { YouTube.videoId(link) }
    val playlist = remember(link) { video == null && YouTube.albumKey(link) != null }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp)) {
        Text("Add from a link", style = Type.Section)
        Text("Paste a YouTube video, album or playlist link to play and save it. Pages from Wikimedia Commons, the Internet Archive and other sites work too when the uploader gave the recording a Creative Commons or public domain licence.", color = Ink.Soft, style = Type.Body)
        Field(link, { link = it.trim() }, "https://", keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
        problem?.let { Text(it, style = Type.Body) }
        if (session == null && video == null && !playlist) return@Column Action("Sign in to add links from other sites", Modifier.fillMaxWidth()) { shell.sheet = null; shell.go(AuthRoute()) }
        Action(if (busy) "Looking it up" else "Add to library", Modifier.fillMaxWidth(), enabled = link.startsWith("https://") && !busy) {
            busy = true; problem = null
            shell.scope.launchCatching({ problem = explain(it); busy = false }) {
                if (playlist) {
                    val (album) = shell.catalog.linkAlbum(link)
                    shell.library.setSaved(album, true)
                    shell.sheet = null
                    shell.open(album)
                    shell.graph.say("Added ${album.title}")
                } else {
                    val (track) = shell.catalog.resolve(link)
                    shell.library.setLiked(track, true)
                    shell.sheet = null
                    shell.libraryTab = 1
                    shell.graph.say("Added ${track.title}")
                }
            }
        }
    }
}

@Composable
private fun SleepTimer() {
    val shell = LocalShell.current
    val at = shell.player.now.watch(shell.player.now.value).sleepAt
    Text("Sleep timer", Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp), style = Type.Section)
    listOf(15, 30, 45, 60).forEach { m -> Item(R.drawable.ic_timer, "$m minutes") { shell.player.setSleep(m); shell.sheet = null; shell.graph.say("Music stops in $m minutes") } }
    if (at != null) Item(R.drawable.ic_close, "Turn off (${span(at - System.currentTimeMillis() + 59_000)} left)") { shell.player.setSleep(null); shell.sheet = null }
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
        if (settings.metadata && track.enrichedAt == 0L) fetch(false)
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
        looking -> Text("Looking up details", Modifier.padding(horizontal = Gutter).padding(top = 16.dp), Ink.GlowSoft, style = Type.Small)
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
            add("Position" to listOfNotNull(track.discNumber?.let { "Disc $it" }, track.trackNumber?.let { "Track $it" }).joinToString(", "))
        }
        if (genres.isNotEmpty()) add("Genres" to genres.joinToString(", "))
        if (tags.isNotEmpty()) add("Tags" to tags.joinToString(", "))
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
        InfoLine("Lyrics", "Turned off in Sound settings")
    } else {
        val key = "lyrics:${track.id}"
        val load = load(key) { java.util.Optional.ofNullable(shell.graph.lyrics.find(track)) }
        val lyrics = load.value?.orElse(null)
        when {
            load is Load.Busy -> InfoLine("Lyrics", "Looking up lyrics…")
            load is Load.Failed -> InfoLine("Lyrics", "Couldn't load lyrics")
            lyrics == null -> InfoLine("Lyrics", "No lyrics found")
            lyrics.instrumental -> InfoLine("Lyrics", "Instrumental, no words")
            else -> {
                InfoLine("Lyrics", lyricsPreview(lyrics))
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
            "Genres, credits, artwork and identifiers come from MusicBrainz and the iTunes Search API. They are kept on this phone.",
            Modifier.padding(horizontal = Gutter).padding(top = 10.dp, bottom = 8.dp), Ink.Faint, style = Type.Small,
        )
    }
}
