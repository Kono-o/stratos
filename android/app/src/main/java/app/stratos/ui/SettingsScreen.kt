package app.stratos.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.stratos.BuildConfig
import app.stratos.data.Server
import app.stratos.source.Http
import app.stratos.source.MusicServer
import app.stratos.source.get
import app.stratos.source.text
import app.stratos.source.url

private enum class Ask { None, SignOut, Force, Delete, History, Server, Blocked }

@Composable
fun SettingsScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    val syncing = shell.cloud.syncing.watch(false)
    var ask by remember { mutableStateOf(Ask.None) }
    fun browse(address: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri())) }

    Page("Settings", padding) {
        item { Text("Settings", Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page) }
        item {
            SectionTitle("Account", first = true)
            if (session == null) SettingRow("Sign in or create an account", "Sync your library, share playlists and follow friends") { shell.go(AuthRoute(true)) }
            else {
                SettingRow("Sync now", if (syncing) "Syncing" else "Signed in as @${session.handle}") { shell.act("Your library is up to date") { shell.cloud.sync() } }
                SettingRow("Blocked people") { ask = Ask.Blocked }
                SettingRow("Sign out") { ask = Ask.SignOut }
                SettingRow("Delete account", "Removes your profile, playlists and likes for good") { ask = Ask.Delete }
            }
        }
        item {
            SectionTitle("Where music comes from")
            SettingRow("Audius", "Streaming catalogue where artists post their own music", s.audius) { prefs.update { it.copy(audius = !it.audius) } }
            SettingRow("Internet Archive", "Netlabel releases under open licences", s.archive) { prefs.update { it.copy(archive = !it.archive) } }
            SettingRow("Your music server", s.server?.let { "${it.user} at ${it.url.substringAfter("://")}" } ?: "Navidrome, Funkwhale and other Subsonic servers") { ask = Ask.Server }
        }
        item {
            SectionTitle("Playback and storage")
            SettingRow("Save over Wi-Fi only", "Offline copies wait until you're on Wi-Fi", s.wifiOnly) { prefs.update { it.copy(wifiOnly = !it.wifiOnly) } }
            SettingRow("Look up lyrics", "Sends the title and artist to LRCLIB", s.lyrics) { prefs.update { it.copy(lyrics = !it.lyrics) } }
            SettingRow("Clear listening history") { ask = Ask.History }
        }
        item {
            SectionTitle("About")
            SettingRow("Check for updates", "You have version ${BuildConfig.VERSION_NAME}") {
                shell.act {
                    val latest = Http.json(url("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest"))["tag_name"].text?.removePrefix("v")
                    if (latest == null || latest == BuildConfig.VERSION_NAME) shell.graph.say("You have the latest version") else browse("https://github.com/${BuildConfig.REPO}/releases/latest")
                }
            }
            SettingRow("Source code and licences", "Stratos is open source under Apache 2.0") { browse("https://github.com/${BuildConfig.REPO}") }
        }
    }

    val close = { ask = Ask.None }
    when (ask) {
        Ask.None -> Unit
        Ask.SignOut -> Confirm("Sign out?", "Your playlists and likes stay in your account and leave this phone. Offline songs stay.", "Sign out", close) {
            shell.scope.launchCatching({ ask = Ask.Force }) { shell.cloud.signOut(); shell.graph.say("Signed out") }
        }
        Ask.Force -> Confirm("Sign out without syncing?", "Stratos couldn't reach the server, so your latest changes would be lost.", "Sign out anyway", close) { shell.act("Signed out") { shell.cloud.signOut(force = true) } }
        Ask.History -> Confirm("Clear listening history?", "This also resets your listening time.", "Clear", close) { shell.act("History cleared") { shell.library.dao.clearPlays() } }
        Ask.Delete -> Prompt("Delete your account?", "Password", "Delete", close, password = true, body = "Your profile, playlists and likes are removed right away. This can't be undone.") { p -> shell.act("Account deleted") { shell.cloud.deleteAccount(p) } }
        Ask.Server -> ServerSheet(s.server, close)
        Ask.Blocked -> Blocked(close)
    }
}

@Composable
private fun Confirm(title: String, body: String, confirm: String, onClose: () -> Unit, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Ink.Raised, title = { Text(title, style = Type.Section) }, text = { Text(body, color = Ink.Soft, style = Type.Body) },
    confirmButton = { Action(confirm) { onClose(); onDone() } }, dismissButton = { Action("Cancel", primary = false, onClick = onClose) },
)

@Composable
private fun Blocked(onClose: () -> Unit) {
    val shell = LocalShell.current
    val load = load("blocked", 0) { shell.cloud.blocked() }
    Bottom(onClose) {
        Text("Blocked people", Modifier.padding(horizontal = Gutter), style = Type.Section)
        val people = load.value
        if (load is Load.Failed) Notice("Couldn't load this", load.message)
        if (people?.isEmpty() == true) Text("You haven't blocked anyone.", Modifier.padding(Gutter), Ink.Soft, style = Type.Body)
        people?.forEach { p -> SettingRow(p.name, "@${p.handle}. Tap to unblock.") { shell.act("Unblocked") { shell.cloud.block(p.handle, false); shell.reload("blocked") } } }
    }
}

@Composable
private fun ServerSheet(current: Server?, onClose: () -> Unit) {
    val shell = LocalShell.current
    var address by remember { mutableStateOf(current?.url ?: "https://") }
    var user by remember { mutableStateOf(current?.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Bottom(onClose) {
        Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
            Text("Your music server", style = Type.Section)
            Text("Stream a collection you host yourself. Your sign-in stays on this phone.", color = Ink.Soft, style = Type.Body)
            Box(Modifier.background(Ink.Black)) { Field(address, { address = it.trim() }, "Address", keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)) }
            Box(Modifier.background(Ink.Black)) { Field(user, { user = it }, "Username", keyboard = KeyboardOptions(autoCorrectEnabled = false)) }
            Box(Modifier.background(Ink.Black)) { Field(password, { password = it }, "Password", keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), transform = PasswordVisualTransformation()) }
            if (address.startsWith("http://")) Text("This address isn't encrypted. Only use it on a network you trust.", color = Ink.Soft, style = Type.Small)
            problem?.let { Text(it, style = Type.Body) }
            Action(if (busy) "Connecting" else "Connect", Modifier.fillMaxWidth(), enabled = !busy && user.isNotBlank() && password.isNotBlank()) {
                busy = true; problem = null
                shell.scope.launchCatching({ problem = explain(it); busy = false }) {
                    val server = Server(address.trimEnd('/'), user, password)
                    MusicServer(server).check()
                    shell.graph.prefs.update { it.copy(server = server) }
                    shell.catalog.forgetServer(); shell.reload("server")
                    shell.graph.say("Connected")
                    onClose()
                }
            }
            if (current != null) Action("Disconnect", Modifier.fillMaxWidth(), primary = false) { shell.graph.prefs.update { it.copy(server = null) }; shell.catalog.forgetServer(); onClose() }
        }
    }
}
