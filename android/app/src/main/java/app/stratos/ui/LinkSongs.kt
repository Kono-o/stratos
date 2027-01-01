package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.Track
import kotlinx.coroutines.delay

@Composable
fun LinkSongs(track: Track) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    val existing = settings.songGroups.firstOrNull { track.id in it }
    val reserved = remember(settings.songGroups, existing) { settings.songGroups.filterNot { it == existing }.flatten().toSet() }
    var ids by remember(track.id, existing) { mutableStateOf(existing ?: listOf(track.id)) }
    var query by remember { mutableStateOf("") }
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val recent = shell.library.keep("link candidates") { shell.library.recent(16) }.watch(null).orEmpty()
    val matches by produceState(emptyList<Track>(), query) {
        value = emptyList()
        if (query.isNotBlank()) {
            delay(200)
            value = shell.library.search(query.trim())
        }
    }
    val selected by produceState(emptyMap<String, Track>(), ids) {
        value = ids.mapNotNull { shell.library.track(it) }.associateBy { it.id }
    }
    val candidates = remember(queue, recent, matches, ids, query, reserved) {
        val local = if (query.isBlank()) recent else matches
        (queue.asSequence() + local.asSequence())
            .filter { it.id !in ids && it.id !in reserved }
            .filter { query.isBlank() || it in local || it.title.contains(query.trim(), true) || it.artist.contains(query.trim(), true) }
            .distinctBy { it.id }.take(10).toList()
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Text("Linked songs", style = Type.Section)
        Text("When all these songs are in a new queue, they play in this order, even on shuffle. Each song can belong to one group.", color = Ink.Soft, style = Type.Small)
        if (!settings.linkedPlayback) Text("Linked playback is off in Sound settings.", color = Ink.Needle, style = Type.Small)
        ids.forEachIndexed { i, id ->
            val song = if (id == track.id) track else selected[id] ?: queue.firstOrNull { it.id == id }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("${i + 1}. ${song?.title ?: id}", Modifier.weight(1f), style = Type.Body)
                if (i > 0) Action("Up", primary = false) {
                    ids = ids.toMutableList().apply { add(i - 1, removeAt(i)) }
                }
                if (id != track.id) IconKey(R.drawable.ic_close, "Remove ${song?.title ?: id}", size = 46.dp) { ids = ids - id }
            }
        }
        Action("Save group", Modifier.fillMaxWidth(), enabled = ids.size >= 2 && ids != existing) {
            val updated = ids
            val known = (listOf(track) + queue).filter { it.id in updated }.distinctBy { it.id }
            shell.sheet = null
            shell.act("Linked for the next queue") {
                shell.library.remember(known)
                prefs.update { s ->
                    val other = s.songGroups.filterNot { it == existing }
                    check(other.none { group -> group.any { it in updated } }) { "A song is already linked" }
                    s.copy(songGroups = other + listOf(updated))
                }
            }
        }
        if (existing != null) Action("Unlink group", Modifier.fillMaxWidth(), primary = false) {
            prefs.update { s -> s.copy(songGroups = s.songGroups.filterNot { it == existing }) }
            shell.sheet = null
            shell.graph.say("Group unlinked")
        }
        Field(query, { query = it }, "Search library or queue")
        if (candidates.isEmpty()) Text("Add another song to your queue or library to link it here.", color = Ink.Soft, style = Type.Small)
    }
    candidates.forEach { song ->
        SettingRow(song.title, song.artist, icon = R.drawable.ic_add) { ids = ids + song.id; query = "" }
    }
}
