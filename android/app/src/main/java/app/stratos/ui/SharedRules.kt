package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.cloud.Room
import app.stratos.data.SmartRule
import app.stratos.data.encodeSections
import app.stratos.data.smartSections

@Composable
internal fun SharedRules(room:Room,busy:Boolean,share:(List<SmartRule>)->Unit) {
    val shell=LocalShell.current
    val library=shell.library
    var choosing by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val prefs=shell.graph.prefs
    val follows=prefs.settings.watch(prefs.settings.value).followedRules
    val watch=follows[room.id]
    if(watch!=null) {
        SettingRow("Follow room rules","Updates during library sync. Turn off to keep your current copy.",true) {
            prefs.update { it.copy(followedRules=it.followedRules-room.id) }
        }
        SettingRow("Open followed playlist","Editing its rules stops automatic updates") {
            shell.go(PlaylistRoute(watch.playlist))
        }
    } else if(room.sections.isNotEmpty() && follows.size<20) {
        SettingRow("Follow room rules","Create a private playlist and update its rules during library sync on this phone.",false) {
            val token=prefs.session.value?.token
            shell.act {
                val encoded=requireNotNull(room.sections.encodeSections())
                val id=library.createPlaylist(room.name+" · Following")
                library.editPlaylist(id) { it.copy(rule=encoded) }
                if(token!=null && prefs.session.value?.token==token) prefs.update { settings ->
                    settings.copy(followedRules=settings.followedRules+(room.id to app.stratos.data.RuleFollow(id,encoded)))
                }
                shell.go(PlaylistRoute(id))
            }
        }
    }
    if(room.sections.isNotEmpty()) {
        SettingRow("Save smart rules as a playlist",room.sections.joinToString(" · ") { it.name.ifBlank { it.order.label } }) {
            shell.act("Smart playlist saved") {
                val encoded=room.sections.encodeSections()
                val id=library.createPlaylist(room.name+" · Smart")
                library.editPlaylist(id) { it.copy(rule=encoded) }
                shell.go(PlaylistRoute(id))
            }
        }
    }
    if(!room.mine && !room.editor) return
    SettingRow("Share smart rules","Let members apply these rules to their own libraries. Songs stay separate.") {
        choosing=true
    }
    if(room.sections.isNotEmpty()) SettingRow("Clear shared rules","Saved copies stay in members’ libraries") { clearing=true }
    if(!choosing && !clearing) return
    val revision=remember { room.revision }
    val close={ choosing=false; clearing=false; playlist=null }
    val id=playlist
    if(id==null && !clearing) {
        val lists=library.keep("playlists"){library.playlists}.watch(null).orEmpty().filter { it.smart && !it.isPublic }
        AlertDialog(onDismissRequest=close,title={Text("Choose smart rules")},text={
            LazyColumn(Modifier.heightIn(max=340.dp)) {
                if(lists.isEmpty()) item { Text("Create a private smart playlist or save the room’s rules first.") }
                items(lists,key={it.id}) { p -> SettingRow(p.name,"Preview rules"){ playlist=p.id } }
            }
        },confirmButton={Action("Cancel"){close()}})
        return
    }
    val rules=if(id==null) emptyList() else key(id) {
        library.keep("playlist $id"){library.dao.playlist(id)}.watch(null)?.rule.smartSections()
    }
    val stale=room.revision!=revision
    AlertDialog(onDismissRequest=close,title={Text(if(clearing)"Clear shared rules?" else "Replace shared rules?")},text={
        LazyColumn(Modifier.heightIn(max=360.dp)) {
            item { Text(when {
                stale -> "The room changed. Reopen the preview before publishing."
                clearing -> "This removes the filters for everyone in the room."
                rules.isEmpty() -> "No rules available."
                else -> "All accepted members can see section names, search terms and filters. Listening history, local files and song selections stay private."
            }) }
            items(rules) { rule ->
                val filters=listOf(rule.artist,rule.album,rule.genre,rule.mood)+rule.groups.flatMap { group -> group.conditions.map { it.text } }
                Text((listOf(rule.name.ifBlank { rule.order.label })+filters.filter { it.isNotBlank() }).joinToString(" · "),Modifier.padding(vertical=6.dp),style=Type.Small)
            }
        }
    },confirmButton={Action(if(clearing)"Clear" else "Share",enabled=!busy && !stale && (clearing || rules.isNotEmpty())) {
        close()
        share(rules)
    }},dismissButton={Action("Cancel",primary=false){close()}})
}
