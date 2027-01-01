package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.CollectionOrder
import app.stratos.data.CollectionPlayback

@Composable
internal fun CollectionSettings(id: String) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    val value = settings.collections[id] ?: CollectionPlayback()
    fun change(next: CollectionPlayback) {
        prefs.update { it.copy(collections = if (next == CollectionPlayback()) it.collections - id else it.collections + (id to next)) }
    }
    Text("Playback preferences", Modifier.padding(horizontal = Gutter), style = Type.Section)
    Text("Applies on this device the next time you start this collection. Tapping a song starts there in list order.",
        Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
    Text("Play all", Modifier.padding(horizontal = Gutter, vertical = 8.dp), style = Type.Body)
    Tabs(CollectionOrder.entries.map { it.label }, value.order.ordinal) { change(value.copy(order = CollectionOrder.entries[it])) }
    Text("Linked songs", Modifier.padding(Gutter), style = Type.Body)
    val choices = listOf(null, true, false)
    Tabs(listOf("Default", "On", "Off"), choices.indexOf(value.linked)) { change(value.copy(linked = choices[it])) }
    SettingRow("Saved songs only", "Skip unavailable tracks without streaming", value.offline) { change(value.copy(offline = !value.offline)) }
    SettingRow("Skip explicit songs", "Applies to songs marked explicit. Untagged songs remain eligible.", value.skipExplicit) {
        change(value.copy(skipExplicit = !value.skipExplicit))
    }
    Text("Crossfade", Modifier.padding(Gutter), style=Type.Body)
    val lengths=listOf(null,0,2,4,6,8,10)
    Tabs(listOf("Default","Off","2s","4s","6s","8s","10s"),lengths.indexOf(value.crossfade).coerceAtLeast(0)) {
        change(value.copy(crossfade=lengths[it]))
    }
    SettingRow("Reset preferences", icon = R.drawable.ic_undo) { change(CollectionPlayback()) }
}
