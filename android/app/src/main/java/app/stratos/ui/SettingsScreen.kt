package app.stratos.ui

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.stratos.BuildConfig
import app.stratos.data.Server
import app.stratos.R
import app.stratos.play.EqPresets
import app.stratos.source.MusicServer
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Ask { None, SignOut, Force, Delete, History, Pictures, Server, Blocked }

/** Rows that belong together share a card. */
@Composable
private fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, Modifier.padding(start = Gutter + 4.dp, top = 26.dp, bottom = 11.dp).semantics { heading() }, style = Type.Section) else Spacer(Modifier.height(14.dp))
    Panel(content = content)
}

private fun LazyListScope.title(text: String, detail: String? = null) = item("title") {
    Text(text, Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
    if (detail != null) Text(detail, Modifier.padding(horizontal = Gutter).padding(top = 6.dp), Ink.Soft, style = Type.Body)
}

@Composable
fun SettingsScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val s = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    fun browse(address: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri())) }
    val sources = listOfNotNull("YouTube".takeIf { s.youtube }, "Audius".takeIf { s.audius }, "Internet Archive".takeIf { s.archive }, "your server".takeIf { s.server != null })

    Page("Settings", padding) {
        title("Settings")
        item("account") {
            Group {
                if (session == null) SettingRow("Sign in or create an account", "Keep your library on every phone", icon = R.drawable.ic_person) { shell.go(AccountRoute) }
                else Row(Modifier.fillMaxWidth().clickable { shell.go(AccountRoute) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Initial(session.name, Modifier.size(54.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(session.name, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("@${session.handle}", color = Ink.Soft, style = Type.Small)
                    }
                    Glyph(R.drawable.ic_chevron_right, tint = Ink.Faint, size = 20.dp)
                }
            }
        }
        item("main") {
            Group {
                SettingRow("Look", "${(Modes.firstOrNull { it.first == s.mode } ?: Modes.first()).second}, ${shade(s.colour).name}", icon = R.drawable.ic_palette) { shell.go(LookRoute) }
                SettingRow("Sound", if (s.eqOn) "Equaliser on" + (EqPresets.entries.firstOrNull { it.value == s.eq }?.let { ", ${it.key.lowercase()}" } ?: "") else "Equaliser off", icon = R.drawable.ic_tune) { shell.go(SoundRoute) }
                SettingRow("Music sources", if (sources.isEmpty()) "None switched on" else sources.joinToString(", "), icon = R.drawable.ic_dns) { shell.go(SourcesRoute) }
                SettingRow("Storage and privacy", if (s.wifiOnly) "Saves songs over Wi-Fi only" else "Saves songs over any connection", icon = R.drawable.ic_download) { shell.go(StorageRoute) }
            }
        }
        item("about") {
            Group("About") {
                SettingRow("Check for updates", "You have version ${BuildConfig.VERSION_NAME}") {
                    shell.act { if (!shell.graph.updates.check()) shell.graph.say("You have the latest version") }
                }
                SettingRow("See the introduction again") { shell.graph.prefs.update { it.copy(welcomed = false) } }
                SettingRow("Source code and licences", "Stratos is open source under Apache 2.0") { browse("https://github.com/${BuildConfig.REPO}") }
            }
        }
    }
}

/** A block of one of the app's colours. */
@Composable
fun Swatch(shade: Shade, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val held by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.4f, 600f), label = "press")
    val ring by animateFloatAsState(if (on) 1f else 0f, spring(.55f, 400f), label = "ring")
    Click(held)
    Column(modifier.selectable(on, touch, null, role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.18f).graphicsLayer { val s = 1 - press * .07f; scaleX = s; scaleY = s }) {
            val gap = 5.dp.toPx() * ring.coerceIn(0f, 1f); val r = Corner.Panel.toPx()
            if (ring > .01f) drawRoundRect(Ink.Needle.copy(alpha = ring.coerceIn(0f, 1f)), Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), CornerRadius(r), style = Stroke(2.2.dp.toPx()))
            // A corner of a record, pressed in that colour
            val inset = 1.dp.toPx() + gap
            val window = Path().apply { addRoundRect(RoundRect(inset, inset, size.width - inset, size.height - inset, CornerRadius(r - inset))) }
            clipPath(window) {
                drawRect(Color.Black)
                val c = Offset(size.width * .5f, size.height * .98f); val r = size.width * .56f
                drawCircle(Brush.radialGradient(.3f to shade.spectrum[1], 1f to shade.spectrum[2], center = c, radius = r), r, c)
                for (i in 1..9) drawCircle(Color.Black.copy(alpha = .28f), r * (.98f - i * .062f), c, style = Stroke(1.dp.toPx()))
                drawCircle(Brush.sweepGradient(0f to Color.Transparent, .58f to Color.Transparent, .68f + Tilt.x * .08f to Color.White.copy(alpha = .45f), .78f to Color.Transparent, .9f to Color.White.copy(alpha = .16f), 1f to Color.Transparent, center = c), r, c)
                drawCircle(shade.spectrum[3], r * .36f, c); drawCircle(Color.Black, r * .06f, c)
            }
            if (ring < .99f) edge(r, Ink.Line.copy(alpha = 1 - ring.coerceIn(0f, 1f)))
        }
        Text(shade.name, Modifier.padding(top = 8.dp), if (on) Ink.Text else Ink.Soft, style = Type.Tab, maxLines = 1)
    }
}

@Composable
fun Colours(modifier: Modifier = Modifier) {
    val prefs = LocalShell.current.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter), Arrangement.spacedBy(16.dp)) {
        Shades.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { c -> Swatch(c, c.id == s.colour, Modifier.weight(1f)) { prefs.update { it.copy(colour = c.id) } } } } }
    }
}

@Composable
fun ModePicker(modifier: Modifier = Modifier) {
    val prefs = LocalShell.current.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    Tabs(Modes.map { it.second }, Modes.indexOfFirst { it.first == s.mode }.coerceAtLeast(0), modifier) { i -> prefs.update { it.copy(mode = Modes[i].first) } }
}

@Composable
fun LookScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    Page("Look", padding) {
        title("Look")
        item("preview") {
            Glass(Modifier.padding(horizontal = Gutter).padding(top = 14.dp).fillMaxWidth().height(170.dp)) { Chrome(rememberMeter(true), Modifier.fillMaxSize()) { 1.7f } }
        }
        item("mode") {
            ModePicker(Modifier.padding(top = 16.dp))
            Text(
                when (s.mode) { "light" -> "Bright, for daylight"; "auto" -> "Follows your phone's setting"; else -> "True black, easy on OLED batteries" },
                Modifier.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 20.dp), Ink.Soft, style = Type.Small,
            )
        }
        item("colours") { Colours() }
        item("player") {
            Text("Player screen", Modifier.padding(start = Gutter + 4.dp, top = 30.dp, bottom = 11.dp).semantics { heading() }, style = Type.Section)
            Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(9.dp)) {
                visuals.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        row.forEach { v -> val at = visuals.indexOf(v); Key(v.label, Modifier.weight(1f).height(52.dp), visualIndex(s.visual) == at, onClick = { prefs.update { it.copy(visual = at) } }) { Text(v.label, Modifier.padding(bottom = 6.dp), LocalContentColor.current, style = Type.Tab) } }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        item("feel") {
            Group("Feel") {
                SettingRow("Light follows the phone", "Surfaces catch the light as you tilt", s.tilt) { prefs.update { it.copy(tilt = !it.tilt) } }
                SettingRow("Clicks and ticks", "Small vibrations when you press and turn things", s.haptics) { prefs.update { it.copy(haptics = !it.haptics) } }
            }
        }
    }
}

@Composable
fun SoundScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val sleep = shell.player.now.watch(shell.player.now.value).sleepAt
    Page("Sound", padding) {
        title("Sound")
        item("eq") { Panel(Modifier.padding(top = 14.dp)) { EqPanel(Modifier.fillMaxWidth().height(330.dp).padding(14.dp)) } }
        item("more") {
            Group {
                SettingRow("Skip silence", "Jumps over quiet gaps in and between songs", s.skipSilence) { prefs.update { it.copy(skipSilence = !it.skipSilence) } }
                SettingRow("Sleep timer", if (sleep == null) "Off" else "${span(sleep - System.currentTimeMillis() + 59_000)} left") { shell.sheet = Sheet.Sleep }
                SettingRow("Look up lyrics", "Sends the title and artist to LRCLIB", s.lyrics) { prefs.update { it.copy(lyrics = !it.lyrics) } }
                SettingRow("Fetch song details", "Genres, release dates, credits and artwork from MusicBrainz and iTunes", s.metadata) { prefs.update { it.copy(metadata = !it.metadata) } }
            }
        }
    }
}

@Composable
fun SourcesScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    var server by remember { mutableStateOf(false) }
    Page("Music sources", padding) {
        title("Music sources", "Search and Home use everything that's switched on.")
        item("catalogues") {
            Group {
                SettingRow("YouTube", "Songs, albums and playlists from YouTube, on your phone", s.youtube) { prefs.update { it.copy(youtube = !it.youtube) } }
                SettingRow("Audius", "Artists post their own music here to stream", s.audius) { prefs.update { it.copy(audius = !it.audius) } }
                SettingRow("Internet Archive", "Netlabel releases and live concerts; open-licence releases can be saved", s.archive) { prefs.update { it.copy(archive = !it.archive) } }
            }
        }
        item("own") {
            Group("Your own music") {
                SettingRow("Import audio files", "Copies them into Stratos so they always work offline", icon = R.drawable.ic_upload_file) { shell.importFiles() }
                SettingRow("Music server", s.server?.let { "${it.user} at ${it.url.substringAfter("://")}" } ?: "Navidrome, Funkwhale and other Subsonic servers", icon = R.drawable.ic_dns) { server = true }
                SettingRow("Add from a link", "A YouTube video, album or playlist link, or a recording published under an open licence", icon = R.drawable.ic_link) { shell.sheet = Sheet.Link() }
            }
        }
    }
    if (server) ServerSheet(s.server) { server = false }
}

@Composable
fun StorageScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().filter { it.state == "done" }
    var ask by remember { mutableStateOf(Ask.None) }
    var pictures by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { pictures = withContext(Dispatchers.IO) { SingletonImageLoader.get(context).diskCache?.size ?: 0L } }
    Page("Storage and privacy", padding) {
        title("Storage and privacy")
        item("used") { Panel(Modifier.padding(top = 14.dp)) { Storage(saved.sumOf { it.bytes }) } }
        item("rows") {
            Group {
                SettingRow("Offline songs", count(saved.size, "song")) { shell.libraryTab = 4; shell.go(LibraryRoute) }
                SettingRow("Save over Wi-Fi only", "Offline copies wait until you're on Wi-Fi", s.wifiOnly) { prefs.update { it.copy(wifiOnly = !it.wifiOnly) } }
                SettingRow("Clear stored pictures", "${megabytes(pictures)}. They download again when needed.") { ask = Ask.Pictures }
            }
        }
        item("history") { Group("Listening history") { SettingRow("Clear listening history", "It only exists on this phone") { ask = Ask.History } } }
    }
    val close = { ask = Ask.None }
    when (ask) {
        Ask.History -> Confirm("Clear listening history?", "This also resets your listening time.", "Clear", close) { shell.act("History cleared") { shell.library.dao.clearPlays() } }
        Ask.Pictures -> Confirm("Clear stored pictures?", "Covers will need a connection to show again, including for offline songs.", "Clear", close) { shell.act("Pictures cleared") { withContext(Dispatchers.IO) { SingletonImageLoader.get(context).diskCache?.clear() }; pictures = 0 } }
        else -> Unit
    }
}

@Composable
fun AccountScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    val syncing = shell.cloud.syncing.watch(false)
    var ask by remember { mutableStateOf(Ask.None) }
    Page("Account", padding) {
        if (session == null) {
            title("Account", "An account keeps your library on every phone, and lets you share playlists and follow friends. Listening works without one.")
            item("join") {
                Column(Modifier.padding(horizontal = Gutter, vertical = 22.dp), Arrangement.spacedBy(10.dp)) {
                    Action("Create account", Modifier.fillMaxWidth()) { shell.go(AuthRoute(true)) }
                    Action("Sign in", Modifier.fillMaxWidth(), primary = false) { shell.go(AuthRoute(false)) }
                }
            }
        } else {
            title("Account", "Signed in as @${session.handle}")
            item("rows") {
                Group {
                    SettingRow("Sync now", if (syncing) "Syncing" else "Your library syncs by itself as you change it") { shell.act("Your library is up to date") { shell.cloud.sync() } }
                    SettingRow("Your profile") { shell.go(ProfileRoute) }
                    SettingRow("Blocked people") { ask = Ask.Blocked }
                }
                Group {
                    SettingRow("Sign out") { ask = Ask.SignOut }
                    SettingRow("Delete account", "Removes your profile, playlists and likes for good") { ask = Ask.Delete }
                }
            }
        }
    }
    val close = { ask = Ask.None }
    when (ask) {
        Ask.SignOut -> Confirm("Sign out?", "Your playlists and likes stay in your account and leave this phone. Offline songs stay.", "Sign out", close) {
            shell.scope.launchCatching({ ask = Ask.Force }) { shell.cloud.signOut(); shell.graph.say("Signed out") }
        }
        Ask.Force -> Confirm("Sign out without syncing?", "Stratos couldn't reach the server, so your latest changes would be lost.", "Sign out anyway", close) { shell.act("Signed out") { shell.cloud.signOut(force = true) } }
        Ask.Delete -> Prompt("Delete your account?", "Password", "Delete", close, password = true, body = "Your profile, playlists and likes are removed right away. This can't be undone.") { p -> shell.act("Account deleted") { shell.cloud.deleteAccount(p) } }
        Ask.Blocked -> Blocked(close)
        else -> Unit
    }
}

@Composable
private fun Confirm(title: String, body: String, confirm: String, onClose: () -> Unit, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Ink.Panel, title = { Text(title, style = Type.Section) }, text = { Text(body, color = Ink.Soft, style = Type.Body) },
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
fun ServerSheet(current: Server?, onClose: () -> Unit) {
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
            Field(address, { address = it.trim() }, "Address", keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
            Field(user, { user = it }, "Username", keyboard = KeyboardOptions(autoCorrectEnabled = false))
            Field(password, { password = it }, "Password", keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), transform = PasswordVisualTransformation())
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
