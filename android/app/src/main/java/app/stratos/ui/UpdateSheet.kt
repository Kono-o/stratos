package app.stratos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.stratos.BuildConfig
import app.stratos.data.Update

/** Offers a new release, then shows it downloading and installing. */
@Composable
fun UpdateSheet() {
    val shell = LocalShell.current
    val updates = shell.graph.updates
    val update = updates.state.watch(null) ?: return
    val context = LocalContext.current
    // Android only lets its install question open while Stratos is on screen.
    LifecycleResumeEffect(update.confirm) {
        update.confirm?.let { ask -> updates.confirmShown(); runCatching { context.startActivity(ask) } }
        onPauseOrDispose { }
    }
    val release = update.release
    Bottom(updates::dismiss) {
        Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp)) {
            Text("New release! Update?", Modifier.semantics { heading() }, style = Type.Title)
            Text("Stratos ${release.version} is out. You have ${BuildConfig.VERSION_NAME}.", color = Ink.Soft, style = Type.Body)
            if (update.step == Update.Step.Offered) {
                if (release.notes.isNotEmpty()) Column(Modifier.fillMaxWidth().well().padding(14.dp), Arrangement.spacedBy(6.dp)) {
                    release.notes.take(8).forEach { Text(it, style = Type.Body) }
                }
                update.problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Ink.Needle, style = Type.Body) }
                Action(if (update.problem != null) "Try again" else if (update.ready) "Install now" else "Update", Modifier.fillMaxWidth(), onClick = updates::start)
                Action("Not now", Modifier.fillMaxWidth(), primary = false, onClick = updates::dismiss)
            } else {
                Progress(update)
                Text("Stratos closes when it's ready to update. Open it again to carry on.", color = Ink.Soft, style = Type.Small)
                if (update.step == Update.Step.Downloading) Action("Cancel", Modifier.fillMaxWidth(), primary = false, onClick = updates::dismiss)
                else if (update.asked) Action("Install", Modifier.fillMaxWidth(), onClick = updates::start)
            }
        }
    }
}

@Composable
private fun Progress(update: Update) {
    val installing = update.step == Update.Step.Installing
    val done by animateFloatAsState(update.done, spring(1f, 300f), label = "done")
    val size = update.release.bytes / 1e6f
    Glass(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(update.done, 0f..1f) }, Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
                Text("${(done * 100).toInt()}%", color = Ink.Glow, style = Type.big(52))
                Text(if (installing) "Installing" else "%.1f of %.1f MB".format(size * done, size), Modifier.padding(bottom = 7.dp), Ink.GlowSoft, style = Type.Figure)
            }
            Canvas(Modifier.fillMaxWidth().height(22.dp)) { ruler(60, 10, 0f, this.size.height, Ink.GlowSoft.copy(alpha = .35f)) { i -> if (i > 0 && i <= done * 60) 1f else 0f } }
        }
    }
}
