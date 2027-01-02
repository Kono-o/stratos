package app.stratos.ui

import android.content.Intent
import app.stratos.data.BandTuning
import app.stratos.play.EqBands
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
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
import app.stratos.R
import app.stratos.play.ANDROID_AUTO
import app.stratos.play.EqPresets
import app.stratos.source.LyricProvider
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

internal fun LazyListScope.title(text: String, detail: String? = null) = item("title") {
    Text(text, Modifier.padding(horizontal = Gutter).semantics { heading() }, style = Type.Page)
    if (detail != null) Text(detail, Modifier.padding(horizontal = Gutter).padding(top = 6.dp), Ink.Soft, style = Type.Body)
}

@Composable
fun SettingsScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val s = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value)
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    var carHelp by remember { mutableStateOf(false) }
    if (carHelp) CarHelp { carHelp = false }
    fun browse(address: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri())) }


    Page("Settings", padding) {
        title("Settings")
        item("private") {
            val privacy = shell.graph.prefs.privacy
            val mode = privacy.session.watch(privacy.session.value)
            Group {
                SettingRow("Offline mode", "Use saved music and pause network requests, downloads and sync", s.offlineMode) {
                    shell.graph.setOffline(!s.offlineMode)
                }
                SettingRow("Continue with saved music","On connection failure, jump to the next saved song in this queue.",s.savedFallback) {
                    shell.graph.prefs.update { it.copy(savedFallback=!it.savedFallback) }
                }
                SettingRow("Incognito", "Pause listening and search history until you turn this off or the app process ends. The queue won’t be saved. Likes, downloads and messages still work. Providers still receive requests.", mode.active) {
                    shell.setPrivate(!mode.active)
                }
            }
        }
        if (session != null) item("account") {
            Group {
                Row(Modifier.fillMaxWidth().clickable { shell.go(AccountRoute) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Initial(session.name, Modifier.size(54.dp), face = session.face)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(session.name, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("@${session.handle}", color = Ink.Soft, style = Type.Small)
                    }
                    Glyph(R.drawable.ic_chevron_right, tint = Ink.Faint, size = 20.dp)
                }
            }
        }
        if (session?.hasRecoveryCode == false) item("recovery") {
            Group { SettingRow("You have no recovery code yet", "If you forget your password, there’d be no way back into your account. It takes a moment to make one.", icon = R.drawable.ic_key) { shell.sheet = Sheet.Recovery() } }
        }
        item("main") {
            Group {
                SettingRow("Look", "${(Modes.firstOrNull { it.first == s.mode } ?: Modes.first()).second}, ${shade(s.colour).name}", icon = R.drawable.ic_palette) { shell.go(LookRoute) }
                SettingRow("Sound", if (s.eqOn && s.tuning.isNotEmpty()) "Parametric EQ" else if (s.eqOn) "Equaliser on" + (EqPresets.entries.firstOrNull { it.value == s.eq }?.let { ", ${it.key.lowercase()}" } ?: "") else "Equaliser off", icon = R.drawable.ic_tune) { shell.go(SoundRoute) }
                SettingRow("Home", "Choose what’s on it, and in what order", icon = R.drawable.ic_home) { shell.go(HomeChoiceRoute) }
                if (session != null) SettingRow("Your links", "What you shared, and how often it was opened", icon = R.drawable.ic_link) { shell.go(LinksRoute) }
                SettingRow("YouTube Music", "Music catalogue and lyrics libraries", icon = R.drawable.ic_dns) { shell.go(SourcesRoute) }
                SettingRow("Storage and privacy", if (s.wifiOnly) "Saves songs over Wi-Fi only" else "Saves songs over any connection", icon = R.drawable.ic_download) { shell.go(StorageRoute) }
                if (remember { carInstalled(context) }) SettingRow("Android Auto", "Not available while driving? Here’s how to allow it.", icon = R.drawable.ic_car) { carHelp = true }
            }
        }
        item("about") {
            Group("About") {
                SettingRow("Tell me about new versions", "Once for each version, when you open the app. You can always check here instead.", s.updateNotices) {
                    shell.graph.prefs.update { it.copy(updateNotices = !it.updateNotices) }
                }
                SettingRow("Preload updates", "Download verified updates on unmetered networks. You choose when to install.", s.prefetchUpdates) {
                    shell.graph.prefs.update { it.copy(prefetchUpdates = !it.prefetchUpdates) }
                }
                SettingRow("Check for updates", "You have version ${BuildConfig.VERSION_NAME}") {
                    shell.act { if (!shell.graph.updates.check()) shell.graph.say("You have the latest version") }
                }
                SettingRow("See the introduction again") { shell.graph.prefs.update { it.copy(welcomed = false) } }
                SettingRow("Source code and licences", "Stratos is open source under Apache 2.0") { browse("https://github.com/${BuildConfig.REPO}") }
            }
        }
    }
}

private fun carInstalled(context: android.content.Context) = runCatching { context.packageManager.getPackageInfo(ANDROID_AUTO, 0) }.isSuccess

/** Android Auto only trusts the Play Store until it's told otherwise, and no app can change that for you. */
@Composable
internal fun CarHelp(onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose, containerColor = Ink.Panel,
        title = { Text("Use Stratos in your car", style = Type.Section) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text("Android Auto holds back apps from outside the Play Store. You can allow them once, while you’re parked.", color = Ink.Soft, style = Type.Body)
                listOf("Open Android Auto’s settings with the button below.", "Scroll to the bottom and tap Version, then tap “Version and permission info” ten times. Tap OK.",
                    "Open the menu in the top corner, choose Developer settings, and turn on Unknown sources.", "Disconnect your phone from the car, then connect it again.").forEachIndexed { i, step ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text("${i + 1}", color = Ink.Needle, style = Type.Button); Text(step, style = Type.Body) }
                }
            }
        },
        confirmButton = {
            Action("Open settings") {
                onClose()
                // Its own settings page where the phone offers it, and its app info page otherwise.
                listOf(Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(ANDROID_AUTO), Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$ANDROID_AUTO".toUri()))
                    .firstOrNull { runCatching { context.startActivity(it) }.isSuccess }
            }
        },
        dismissButton = { Action("Close", primary = false, onClick = onClose) },
    )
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
        item("covers") {
            Group("Covers") {
                Text("Video covers", Modifier.padding(start = Gutter - 2.dp, top = 16.dp), style = Type.Row)
                Text("Some albums have a cover that’s a short film. On mobile data a small one is used, a megabyte or two.", Modifier.padding(start = Gutter - 2.dp, end = Gutter, top = 2.dp, bottom = 10.dp), Ink.Soft, style = Type.Small)
                val choices = listOf("wifi", "always", "off")
                Tabs(listOf("On Wi-Fi", "Always", "Off"), choices.indexOf(s.movingCovers).coerceAtLeast(0), Modifier.padding(bottom = 6.dp)) { i -> prefs.update { it.copy(movingCovers = choices[i]) } }
                SettingRow("Show them in the player", "They take the place of the player screen. Tap to go back to yours.", s.filmsFill) { prefs.update { it.copy(filmsFill = !it.filmsFill) } }
                SettingRow("Smaller covers on mobile data", "Less sharp, and about a fifth of the data", s.smallCovers) { prefs.update { it.copy(smallCovers = !it.smallCovers) } }
            }
        }
        item("feel") {
            Group("Feel") {
                Text("Open on", Modifier.padding(start = Gutter - 2.dp, top = 16.dp, bottom = 10.dp), style = Type.Row)
                val starts = listOf("home", "search", "library", "profile")
                Tabs(listOf("Home", "Search", "Library", "Profile"), starts.indexOf(s.startTab).coerceAtLeast(0), Modifier.padding(bottom = 6.dp)) { i -> prefs.update { it.copy(startTab = starts[i]) } }
                SettingRow("Keep the screen on", "While the player is open and music is playing", s.stayAwake) { prefs.update { it.copy(stayAwake = !it.stayAwake) } }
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
    val playing = shell.player.now.watch(shell.player.now.value)
    val sleep = playing.sleepAt
    Page("Sound", padding) {
        title("Sound")
        item("eq") { Panel(Modifier.padding(top = 14.dp)) { EqPanel(Modifier.fillMaxWidth().height(330.dp).padding(14.dp)) } }
        item("parametric") {
            Group("Parametric EQ") {
                var expanded by remember { mutableStateOf(false) }
                SettingRow(if(expanded) "Close band editor" else "Edit frequency and width",
                    "Higher Q narrows the band. Presets reset frequency and Q.") { expanded = !expanded }
                if (expanded) {
                    var band by remember { mutableStateOf(0) }
                    Tabs(EqBands.indices.map { "Band ${it+1}" }, band) { band = it }
                    val base = BandTuning(EqBands[band].toInt(),1.1f)
                    val current = s.tuning[band] ?: base
                    fun tune(change:(BandTuning)->BandTuning) {
                        prefs.update { state ->
                            val value = change(state.tuning[band] ?: base)
                            state.copy(eqOn=true,tuning=if(value==base) state.tuning-band else state.tuning+(band to value))
                        }
                    }
                    Column(Modifier.padding(horizontal=Gutter)) {
                        Text("Frequency · ${current.hz} Hz",style=Type.Body)
                        Slide(log10(current.hz.toFloat()), { x -> tune { it.copy(hz=10f.pow(x).roundToInt().coerceIn(20,20000)) } },
                            log10(20f)..log10(20000f), "Frequency")
                        Text("Q · %.1f".format(current.q),style=Type.Body)
                        Slide(current.q, { x -> tune { it.copy(q=(x*10).roundToInt()/10f) } },.2f..10f, "Q")
                        val gain=s.eq[band]
                        Text("Gain · %+.1f dB".format(gain),style=Type.Body)
                        Slide(gain, { x -> prefs.update { state -> state.copy(eqOn=true,eq=state.eq.mapIndexed { i,g ->
                            if(i==band) (x*2).roundToInt()/2f else g
                        }) } },-12f..12f, "Gain")
                    }
                    SettingRow("Reset band ${band+1}", "Restore ${base.hz} Hz, Q 1.1 and 0 dB") {
                        prefs.update { state -> state.copy(tuning=state.tuning-band,eq=state.eq.mapIndexed { i,g -> if(i==band) 0f else g }) }
                    }
                }
            }
        }
        item("profiles") {
            Group("Sound profiles") {
                val names=listOf("Headphones","Speakers","Car")
                var profile by remember { mutableStateOf(0) }
                val name=names[profile]
                Tabs(names,profile,Modifier.padding(top=12.dp,bottom=4.dp)){profile=it}
                s.soundProfiles[name]?.let { saved ->
                    SettingRow("Apply $name","Restore EQ, gain, balance, mono and crossfeed") {
                        prefs.update { saved.applyTo(it) }
                    }
                }
                SettingRow(if(name in s.soundProfiles) "Update $name" else "Save as $name","Store current sound settings on this device") {
                    prefs.update { it.copy(soundProfiles=it.soundProfiles+(name to app.stratos.data.SoundProfile.capture(it))) }
                    shell.graph.say("Saved $name")
                }
            }
        }
        item("channels") {
            Group("Output") {
                val signal=shell.player.signal.watch("")
                if(signal.isNotBlank()) Text("Source · $signal", Modifier.padding(Gutter),style=Type.Small)
                CastOutput()
                SettingRow("System audio output", "Bluetooth, wired and available network routes") {
                    shell.player.chooseOutput()
                }
                Text("Crossfade · ${s.crossfade}s",Modifier.padding(Gutter),style=Type.Body)
                val seconds = listOf(0,2,4,6,8,10)
                Tabs(seconds.map { if(it==0)"Off" else "${it}s" },seconds.indexOf(s.crossfade).coerceAtLeast(0)) { i ->
                    prefs.update { it.copy(crossfade=seconds[i]) }
                }
                Text("Keeps albums, linked pairs and spoken episodes intact.",Modifier.padding(Gutter),style=Type.Small,color=Ink.Soft)
                Text("ReplayGain",Modifier.padding(Gutter),style=Type.Body)
                Tabs(listOf("Off","Track","Album"),s.replayGain.coerceIn(0,2)) { mode ->
                    prefs.update { it.copy(replayGain=mode) }
                }
                Text("Uses embedded gain and peak tags. Album mode falls back to track gain. Untagged audio stays unchanged.",
                    Modifier.padding(Gutter),style=Type.Small,color=Ink.Soft)
                SettingRow("Adaptive volume","Reduce sustained loud passages without boosting quiet recordings. Uses average signal level.",s.levelAudio) {
                    prefs.update { it.copy(levelAudio=!it.levelAudio) }
                }
                Text("Preamp · ${s.preampDb} dB", Modifier.padding(Gutter), style = Type.Body)
                val gains = listOf(-12, -9, -6, -3, 0)
                Tabs(gains.map { "$it dB" }, gains.indexOf(s.preampDb).coerceAtLeast(0)) { i ->
                    prefs.update { it.copy(preampDb = gains[i]) }
                }
                Text("Balance", Modifier.padding(Gutter), style = Type.Body)
                val positions = listOf(-100, -50, -25, 0, 25, 50, 100)
                Tabs(listOf("Left", "L 50", "L 25", "Center", "R 25", "R 50", "Right"), positions.indexOf(s.balance).coerceAtLeast(0)) { i ->
                    prefs.update { it.copy(balance = positions[i]) }
                }
                SettingRow("Mono", "Combine left and right channels before applying balance", s.mono) {
                    prefs.update { it.copy(mono = !it.mono) }
                }
                if (!s.mono) {
                    Text("Headphone crossfeed", Modifier.padding(Gutter), style = Type.Body)
                    Tabs(listOf("Off", "Light", "Medium", "Strong"), (s.crossfeed / 10).coerceIn(0, 3)) { i ->
                        prefs.update { it.copy(crossfeed = i * 10) }
                    }
                }
                SettingRow("Reset output", "Restore stereo, centered balance and 0 dB preamp. Keep the equaliser.") {
                    prefs.update { it.copy(replayGain=0,levelAudio=false, preampDb = 0, mono = false, balance = 0, crossfeed = 0) }
                }
            }
        }
        item("sequence") {
            Group("Queue order") {
                SettingRow("Keep playing","Add up to eight library suggestions near the end. Skips albums, podcasts, repeat, rooms and incognito.",s.autoQueue) {
                    prefs.update { it.copy(autoQueue=!it.autoQueue) }
                }
                Text("Play first in new shuffled queues",Modifier.padding(Gutter),style=Type.Body)
                Tabs(listOf("Any song","Unplayed","Forgotten"),s.shufflePriority.coerceIn(0,2)) { i ->
                    prefs.update { it.copy(shufflePriority=i) }
                }
                Text("Forgotten songs were last heard over 30 days ago. Links and artist spacing still apply.",Modifier.padding(Gutter),style=Type.Small,color=Ink.Soft)
                SettingRow("Balanced shuffle", "Spread artists apart when possible. Turn off for random shuffle.", s.balancedShuffle) {
                    prefs.update { it.copy(balancedShuffle = !it.balancedShuffle) }
                }
                if (s.balancedShuffle) {
                    Text("Artist spacing · songs between repeats when possible", Modifier.padding(Gutter), style = Type.Small)
                    Tabs((1..5).map { "$it" }, s.artistSpacing.coerceIn(1, 5) - 1) { i ->
                        prefs.update { it.copy(artistSpacing = i + 1) }
                    }
                }
                SettingRow("Keep linked songs together", "Use Linked songs in a song’s menu to set the order. Applies to new queues and shuffles.", s.linkedPlayback) {
                    prefs.update { it.copy(linkedPlayback = !it.linkedPlayback) }
                }
            }
        }
        item("more") {
            Group {
                SettingRow("Skip silence", "Jumps over quiet gaps in and between songs", s.skipSilence) { prefs.update { it.copy(skipSilence = !it.skipSilence) } }
                SettingRow("Sleep timer", if (playing.sleepAtEnd) "After this song" else if (sleep == null) "Off" else "${span(sleep - android.os.SystemClock.elapsedRealtime() + 59_000)} left") { shell.sheet = Sheet.Sleep }
                SettingRow("Look up lyrics", "Choose libraries in YouTube Music settings", s.lyrics) { prefs.update { it.copy(lyrics = !it.lyrics) } }
                if (android.os.Build.VERSION.SDK_INT >= 29) SettingRow("Romanised lyrics", "Show Latin letters below supported scripts. Converted on this device.", s.latinLyrics) {
                    prefs.update { it.copy(latinLyrics = !it.latinLyrics) }
                }
                if(android.os.Build.VERSION.SDK_INT>=29 && s.latinLyrics) {
                    Text("Reading for Han characters",Modifier.padding(Gutter),style=Type.Small)
                    Tabs(listOf("Auto","Japanese","Chinese"),s.readingMode.coerceIn(0,2)) { selected ->
                        prefs.update { it.copy(readingMode=selected) }
                    }
                }
                SettingRow("Fetch song details", "Genres, release dates, credits and artwork, looked up as songs play", s.metadata) { prefs.update { it.copy(metadata = !it.metadata) } }
            }
        }
    }
}

@Composable
fun SourcesScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    Page("YouTube Music", padding) {
        title("YouTube Music", "Songs, artists and albums come from YouTube Music.")
        item("link") {
            Group {
                SettingRow("Add from a link", "Song, album or playlist", icon = R.drawable.ic_link) { shell.sheet = Sheet.Link() }
            }
        }
        item("libraries") {
            Group("Lyrics libraries") {
                SettingRow("Look up lyrics", "Enabled libraries receive song details when you open lyrics or Song info.", s.lyrics) {
                    prefs.update { it.copy(lyrics = !it.lyrics) }
                }
                if (s.lyrics) LyricProvider.entries.forEach { source ->
                    SettingRow(source.label, source.detail, source.name in s.lyricLibraries) {
                        prefs.update { current ->
                            val chosen = current.lyricLibraries
                            current.copy(lyricLibraries = if (source.name in chosen) chosen - source.name else chosen + source.name)
                        }
                    }
                    if (source == LyricProvider.BETTER && source.name in s.lyricLibraries) {
                        var key by remember { mutableStateOf(prefs.betterLyricsKey) }
                        Field(key, { key = it }, "Optional BetterLyrics API key", Modifier.padding(horizontal = 14.dp),
                            transform = androidx.compose.ui.text.input.PasswordVisualTransformation())
                        SettingRow("Save key", "Stored on this device. Save an empty field to remove it.") {
                            prefs.betterLyricsKey = key
                            shell.graph.say(if (key.isBlank()) "Key removed" else "Key saved")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StorageScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val prefs = shell.graph.prefs
    val s = prefs.settings.watch(prefs.settings.value)
    val saved = shell.library.keep("downloads") { shell.library.downloads }.watch(null).orEmpty().filter { it.state == "done" }
    var ask by remember { mutableStateOf(Ask.None) }
    var scanning by remember { mutableStateOf(false) }
    var pictures by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { pictures = withContext(Dispatchers.IO) { SingletonImageLoader.get(context).diskCache?.size ?: 0L } }
    Page("Storage and privacy", padding) {
        title("Storage and privacy")
        item("used") { Panel(Modifier.padding(top = 14.dp)) { Storage(saved.sumOf { it.bytes }) } }
        item("rows") {
            Group {
                SettingRow("Offline songs", count(saved.size, "song")) { shell.libraryTab = 4; shell.go(LibraryRoute) }
                SettingRow(if (scanning) "Checking files…" else "Check offline files", "Find missing or incomplete copies without downloading anything") {
                    if (!scanning) {
                        scanning = true
                        shell.act {
                            try {
                                val missing = shell.graph.downloads.checkOfflineFiles()
                                shell.graph.say(if (missing == 0) "All offline files are available" else "${count(missing, "file")} unavailable. See Offline → Failed.")
                            } finally { scanning = false }
                        }
                    }
                }
                StorageReview()
                Text("Download budget · Imported music is excluded",Modifier.padding(Gutter),style=Type.Small)
                val limits=listOf(0,1,4,8,16,32)
                Tabs(limits.map { if(it==0)"No limit" else "$it GiB" },limits.indexOf(s.downloadLimitGiB).coerceAtLeast(0)) { i ->
                    prefs.update { it.copy(downloadLimitGiB=limits[i]) }
                }
                SettingRow("Save over Wi-Fi only", "Offline copies wait until you're on Wi-Fi", s.wifiOnly) { prefs.update { it.copy(wifiOnly = !it.wifiOnly) }; shell.graph.downloads.schedulePins() }
                SettingRow("Clear stored pictures", "${megabytes(pictures)}. They download again when needed.") { ask = Ask.Pictures }
            }
        }
        item("history") { Group("Listening history") {
            SettingRow("Detailed listening history", "Keep skips, seeks, pauses and playback patterns on this device for your annual recap.", s.detailedHistory) {
                prefs.update { it.copy(detailedHistory = !it.detailedHistory) }
            }
            SettingRow("Clear listening history", "Clear this phone’s history and stop sync. Account copies stay available.") { ask = Ask.History } } }
    }
    val close = { ask = Ask.None }
    when (ask) {
        Ask.History -> Confirm("Clear listening history?", "This resets your listening time and podcast progress and turns off history and playback sync. Delete account copies separately.", "Clear", close) { shell.act("History cleared") { shell.cloud.playbackBackup("Disable"); shell.library.clearHistory(); prefs.update { it.copy(mixChoices=emptyMap()) } } }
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
    var keep by remember { mutableStateOf(true) }
    Page("Account", padding) {
        if (session == null) {
            title("Account", "This build has no server, so there are no accounts.")
        } else {
            title("Account", "Signed in as @${session.handle}")
            item("signing") {
                Group("Signing in") {
                    SettingRow("Username", "@${session.handle}") { shell.sheet = Sheet.Rename }
                    SettingRow("Password", "Changing it signs out your other devices") { shell.sheet = Sheet.Password }
                    SettingRow("Recovery code", when (session.hasRecoveryCode) { true -> "You have one. Make another if you lost it or used it."; false -> "None yet. It’s the only way back in without your password."; null -> "The only way back in without your password" }) { shell.sheet = Sheet.Recovery() }
                    androidx.compose.runtime.key(session.handle) { DeviceSessions() }
                }
            }
            item("privacy") {
                Group("Privacy") {
                    PrivacyChoices()
                    SettingRow("Blocked people") { ask = Ask.Blocked }
                }
            }
            item("rows") {
                Group("Sync") {
                    SettingRow("Sync now", if (syncing) "Syncing" else "Your library syncs by itself as you change it") { shell.act("Your library is up to date") { shell.cloud.sync() } }
                    var operation by remember { mutableStateOf<String?>(null) }
                    val history=shell.library.dao.historyCursor().watch(null)
                    var historyTask by remember { mutableStateOf<String?>(null) }
                    SettingRow("Sync listening history","Combine music plays across your devices. Imported files and detailed records stay local.",history!=null) {
                        historyTask=if(history==null) "Enable" else "Disable"
                    }
                    SettingRow("Delete account listening history","Keep original plays on the phones that recorded them") { historyTask="Delete" }
                    historyTask?.let { task ->
                        val body=when(task) {
                            "Enable" -> "Upload past and future YouTube Music plays from this phone, including song details, times, time zone offsets and listening duration. Combine them with account history. This can restore previously deleted account plays."
                            "Disable" -> "Remove plays copied from other devices here. Your original plays and account history stay available."
                            else -> "Delete the account copy and disable history sync. Other phones remove synced copies when they reconnect. Local originals stay on their own phones."
                        }
                        Confirm(if(task=="Delete") "Delete account history?" else "$task history sync?",body,task,{ historyTask=null }) {
                            shell.act("History settings updated") { shell.cloud.changeHistory(task) }
                        }
                    }
                    val enabled=shell.graph.prefs.autoPlayback.watch(shell.graph.prefs.autoPlayback.value)
                    SettingRow("Sync playback","Merge linked songs, collection options and podcast progress with your account during library sync.",enabled) {
                        if(enabled) shell.act("Playback sync off"){shell.cloud.playbackBackup("Disable")}
                        else operation="Enable"
                    }
                    SettingRow("Save playback backup","Linked songs, collection options and recent podcast progress"){operation="Save"}
                    SettingRow("Restore playback backup","Merge with this phone, keeping local options and newer progress"){operation="Restore"}
                    SettingRow("Delete playback backup"){operation="Delete"}
                    operation?.let { task ->
                        val detail=when(task){
                            "Enable" -> "Merge this phone’s song links, options and up to 500 podcast positions and bookmarks with your account. Future changes sync automatically. This phone’s options win conflicts."
                            "Save" -> "Replace your private account backup with settings, YouTube song groups and up to 500 podcast positions and bookmarks on this phone."
                            "Restore" -> "Add missing settings and merge podcast progress from this account into this phone."
                            else -> "Remove the account copy. Music and progress on this device stay here."
                        }
                        Confirm(if(task=="Enable") "Enable playback sync?" else "$task playback backup?",detail,task,{operation=null}) {
                            shell.act("Backup updated"){shell.cloud.playbackBackup(task)}
                        }
                    }
                }
                Group("Your data") {
                    SettingRow("Your links", "What you shared, and how often it was opened") { shell.go(LinksRoute) }
                    Export()
                    SettingRow("Sign out") { ask = Ask.SignOut }
                    SettingRow("Delete account", "Removes your profile, playlists and likes for good") { ask = Ask.Delete }
                }
            }
        }
    }
    val close = { ask = Ask.None }
    when (ask) {
        Ask.SignOut -> {
            fun leave(stay: Boolean) { keep = stay; close(); shell.scope.launchCatching({ ask = Ask.Force }) { shell.cloud.signOut(stay); shell.graph.say(if (stay) "Signed out. Your library is waiting on this phone." else "Signed out") } }
            Choice("Sign out?", "Your playlists and likes stay in your account. You’ll need to sign in again to use Stratos. Should they stay on this phone until then? Offline songs stay either way.",
                "Keep on this phone" to { leave(true) }, "Remove from this phone" to { leave(false) }, close)
        }
        Ask.Force -> Confirm("Sign out without the server?", if (keep) "Stratos couldn't reach the server. Your library stays here, but this phone may still be listed as signed in." else "Stratos couldn't reach the server, so your latest changes would be lost. Cancel to keep them.",
            "Sign out anyway", close) { shell.act("Signed out") { shell.cloud.signOut(keep, force = true) } }
        Ask.Delete -> Prompt("Delete your account?", "Password", "Delete", close, password = true, body = "Your profile, playlists and likes are removed right away. This can't be undone.") { p -> shell.act("Account deleted") { shell.cloud.deleteAccount(p) } }
        Ask.Blocked -> Blocked(close)
        else -> Unit
    }
}

/** A question with two real answers. */
@Composable
internal fun Choice(title: String, body: String, first: Pair<String, () -> Unit>, second: Pair<String, () -> Unit>, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, containerColor = Ink.Panel, title = { Text(title, style = Type.Section) }, text = { Text(body, color = Ink.Soft, style = Type.Body) },
    confirmButton = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Action(first.first, Modifier.fillMaxWidth(), onClick = first.second)
            Action(second.first, Modifier.fillMaxWidth(), primary = false, onClick = second.second)
            Action("Cancel", Modifier.fillMaxWidth(), primary = false, onClick = onClose)
        }
    },
)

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
private fun DeviceSessions() {
    val shell=LocalShell.current
    var devices by remember { mutableStateOf<List<app.stratos.cloud.DeviceSession>?>(null) }
    var revoke by remember { mutableStateOf<app.stratos.cloud.DeviceSession?>(null) }
    var loading by remember { mutableStateOf(false) }
    var others by remember { mutableStateOf(false) }
    fun refresh() {
        if(loading) return
        loading=true
        shell.act { try { devices=shell.cloud.devices() } finally { loading=false } }
    }
    SettingRow("Signed-in devices",if(loading) "Checking…" else "Review sign-ins and revoke access on another device") {
        if(devices==null) refresh() else devices=null
    }
    devices?.let { rows ->
        val format=java.text.DateFormat.getDateTimeInstance()
        rows.forEach { device ->
            val stamp=format.format(java.util.Date(device.started))
            SettingRow(if(device.current) "This device" else "Sign out · $stamp",
                device.agent.ifBlank { "Stratos" } + if(device.current) " · $stamp" else "") {
                if(!device.current) revoke=device
            }
        }
        if(rows.any { !it.current }) SettingRow("Sign out everywhere else","Only this phone stays signed in") { others=true }
        SettingRow("Refresh devices"){refresh()}
    }
    if(others) Confirm("Sign out everywhere else?","Your other devices keep their library and saved files, but stop syncing until you sign in on them again.","Sign out",{others=false}) {
        shell.act {
            val ended=shell.cloud.endOtherDevices()
            devices=devices?.filter { it.current }
            shell.graph.say("Signed out ${count(ended,"device")}")
        }
    }
    revoke?.let { device ->
        Confirm("Sign out this device?","This ends the sign-in from ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(device.started))}. Its library and saved files stay on it, but it stops syncing.","Sign out",{revoke=null}) {
            revoke=null
            shell.act("Device signed out") {
                shell.cloud.revokeDevice(device)
                devices=devices?.filterNot { it.id==device.id }
            }
        }
    }
}
