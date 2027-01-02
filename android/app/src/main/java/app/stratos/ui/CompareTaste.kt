package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.cloud.ProfileShare
import app.stratos.cloud.Room
import app.stratos.data.ListeningStats
import app.stratos.data.TasteShare
import app.stratos.data.listeningStats
import kotlin.math.roundToInt

internal fun ListeningStats.profileShares():List<ProfileShare> {
    if(time<=0) return emptyList()
    fun rows(category:String,values:List<TasteShare>)=values.take(5).mapNotNull { row ->
        val percent=(row.ms*100.0/time).roundToInt().coerceIn(0,100)
        val name=row.label.take(100).trim()
        if(percent==0 || name.isEmpty()) null else ProfileShare(category,name,percent)
    }.distinctBy { it.label.lowercase() }
    return rows("Artist",taste.artists)+rows("Genre",taste.genres)+rows("Era",taste.decades)
}

@Composable
internal fun CompareTaste(room:Room,busy:Boolean,share:(List<ProfileShare>?)->Unit) {
    val shell=LocalShell.current
    var preview by remember { mutableStateOf<List<ProfileShare>?>(null) }
    var loading by remember { mutableStateOf(false) }
    if(room.peerTaste.isNotEmpty()) {
        SectionTitle("Taste DNA · You and @${room.peer}")
        val keys=(room.yourTaste+room.peerTaste).distinctBy { it.category to it.label.lowercase() }
        for(row in keys) {
            fun value(list:List<ProfileShare>)=list.find { it.category==row.category && it.label.equals(row.label,true) }
                ?.let { "${it.percent}%" } ?: "—"
            Row(Modifier.fillMaxWidth().padding(horizontal=Gutter,vertical=4.dp)) {
                Text("${row.category} · ${row.label}",Modifier.weight(1f),style=Type.Small)
                Text("${value(room.yourTaste)}  /  ${value(room.peerTaste)}",style=Type.Small)
            }
        }
        Text("Last shared 30-day profiles. A dash means the category was outside the shared results.",Modifier.padding(Gutter),style=Type.Small)
    }
    if(room.yourTaste.isNotEmpty()) SettingRow("Withdraw my profile",if(room.peerTaste.isEmpty())"Waiting for the other profile" else "Hide the comparison for both people") {
        if(!busy) share(null)
    }
    SettingRow(if(loading)"Reading history…" else "Preview my Taste DNA","Compare your last 30 days after both people opt in") {
        if(!loading && !busy) {
            loading=true
            shell.act {
                try { preview=shell.library.listeningStats(30).profileShares() }
                finally { loading=false }
            }
        }
    }
    preview?.let { rows ->
        AlertDialog(onDismissRequest={preview=null},title={Text("Share with @${room.peer}?")},text={
            LazyColumn(Modifier.heightIn(max=380.dp)) {
                item { Text(if(rows.isEmpty())"No listening data to compare." else
                    "These percentages include imported music and synced plays. The server stores this snapshot until you withdraw it or the blend closes. Both people must share to compare.") }
                items(rows) { row ->
                    Text("${row.category} · ${row.label} · ${row.percent}%",Modifier.padding(vertical=5.dp),style=Type.Small)
                }
            }
        },confirmButton={Action("Share",enabled=rows.isNotEmpty() && !busy){ preview=null; share(rows) }},
            dismissButton={Action("Cancel",primary=false){preview=null}})
    }
}
