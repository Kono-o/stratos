package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.PlaylistGraph
import app.stratos.data.playlistIds
import app.stratos.data.decodeTrack
import androidx.compose.ui.draw.rotate
import kotlinx.coroutines.flow.first

@Composable
fun PlaylistLinks(id: String) {
    val shell = LocalShell.current
    val library = shell.library
    val lists = library.keep("playlists") { library.playlists }.watch(null) ?: return
    val current = library.keep("playlist $id") { library.dao.playlist(id) }.watch(null) ?: return
    val excluded = remember(current.excluded) { current.excluded.playlistIds() }
    val byId = remember(lists) { lists.associateBy { it.id } }
    val parent = byId[id] ?: return
    val choices = remember(lists, id) {
        val graph = PlaylistGraph(lists.associate { it.id to it.children })
        lists.filter { graph.canLink(id, it.id) }
    }
    var search by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Text("Linked playlists", style = Type.Section)
        Text("Direct songs play first, then smart matches and linked playlists. If sources overlap, the first source wins. Repeats in that source are preserved.", style = Type.Small, color = Ink.Soft)
    }
    for ((index, child) in parent.children.withIndex()) {
        val row = byId[child]
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SettingRow(row?.name ?: "Unavailable playlist", row?.let { count(it.count, "song") }) {
                    if (row != null) { shell.sheet = null; shell.go(PlaylistRoute(child)) }
                }
            }
            if (index > 0) IconButton(R.drawable.ic_keyboard_arrow_down, "Move ${row?.name} up", Modifier.rotate(180f)) {
                shell.act { library.moveLinkUp(id, child) }
            }
            IconButton(R.drawable.ic_close, "Unlink ${row?.name ?: "playlist"}", Modifier.padding(end = Gutter)) {
                shell.act("Playlist unlinked") { library.updateLinks(id, child, remove = true) }
            }
        }
    }
    if (excluded.isNotEmpty()) {
        var show by remember { mutableStateOf(false) }
        SettingRow("Hidden songs", "${excluded.size} hidden in this playlist · Tap to manage") { show = !show }
        if (show) {
            var page by remember { mutableIntStateOf(0) }
            val last = excluded.lastIndex / 12
            val at = page.coerceAtMost(last)
            val ids = excluded.drop(at * 12).take(12)
            val titles by produceState<Map<String, String>>(emptyMap(), ids) {
                value = library.dao.trackRows(ids).associate { it.id to (decodeTrack(it.json)?.title ?: it.id) }
            }
            ids.forEach { song ->
                SettingRow(titles[song] ?: song, "Restore in this playlist", icon = R.drawable.ic_add) {
                    shell.act("Restored") { library.exclude(id, song, false) }
                }
            }
            if (at > 0) SettingRow("Previous hidden songs") { page = at - 1 }
            if (at < last) SettingRow("More hidden songs") { page = at + 1 }
        }
    }
    val parents = remember(lists, id) { lists.filter { id in it.children } }
    if (parents.isNotEmpty()) {
        var showParents by remember { mutableStateOf(false) }
        SettingRow("Used by ${count(parents.size, "playlist")}", "Edits here flow through to these playlists") { showParents = !showParents }
        if (showParents) parents.forEach { source ->
            SettingRow(source.name, count(source.count, "song"), icon = R.drawable.ic_link) {
                shell.sheet = null
                shell.go(PlaylistRoute(source.id))
            }
        }
    }
    if (parent.smart || parent.children.isNotEmpty()) {
        SettingRow("Make a snapshot", "Create an independent copy of the current songs", icon = R.drawable.ic_playlist_add) {
            shell.act {
                val entries = library.playlistEntries(id).first()
                check(entries.size <= 2000) { "Snapshots can contain up to 2,000 songs" }
                shell.sheet = Sheet.NewPlaylist(entries.map { it.track })
            }
        }
    }
    if (choices.isEmpty()) {
        Text("Only other playlists that won’t create a loop can be added.", Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
    } else {
        Field(search, { search = it }, "Find a playlist to include", Modifier.padding(horizontal = Gutter))
        choices.filter { it.name.contains(search.trim(), ignoreCase = true) }.take(20).forEach { option ->
            SettingRow(option.name, count(option.count, "song"), icon = R.drawable.ic_add) {
                shell.act("Linked ${option.name}") { library.updateLinks(id, option.id, remove = false) }
            }
        }
    }
}
