package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.data.MusicCopy

@Composable
internal fun StorageReview() {
    val shell=LocalShell.current
    var busy by remember { mutableStateOf(false) }
    var copies by remember { mutableStateOf<List<MusicCopy>?>(null) }
    var selected by remember { mutableStateOf(emptySet<MusicCopy>()) }
    SettingRow(if(busy)"Checking saved music…" else "Review older downloads",
        "Saved over 30 days ago with no recent recorded plays. Excludes imports, podcasts, pins and queued songs.") {
        if(!busy) {
            busy=true
            shell.act {
                try {
                    selected=emptySet()
                    copies=shell.graph.downloads.reviewMusic()
                } finally { busy=false }
            }
        }
    }
    val rows=copies ?: return
    AlertDialog(onDismissRequest={copies=null},title={Text("Review saved music")},text={
        LazyColumn(Modifier.heightIn(max=360.dp)) {
            item { Text(if(rows.isEmpty())"No eligible downloads." else
                "Largest eligible copies, up to 30 at a time. Removing a download keeps the song in your library.") }
            items(rows,key={ it.row.trackId }) { copy ->
                SettingRow(copy.title,"${copy.artist} · ${megabytes(copy.row.bytes)}",copy in selected) {
                    selected=if(copy in selected) selected-copy else selected+copy
                }
            }
        }
    },confirmButton={
        if(rows.isNotEmpty()) Action("Remove ${megabytes(selected.sumOf { it.row.bytes })}",enabled=selected.isNotEmpty()) {
            val choice=selected
            copies=null
            busy=true
            shell.act {
                try {
                    val removed=shell.graph.downloads.removeReviewed(choice)
                    shell.graph.say("Removed $removed of ${choice.size} selected offline copies")
                } finally { busy=false }
            }
        }
    },dismissButton={Action("Close",primary=false){copies=null}})
}
