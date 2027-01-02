package app.stratos.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import app.stratos.BuildConfig
import app.stratos.R
import app.stratos.cloud.Privacy
import app.stratos.source.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val USERNAME = Regex("[a-z0-9_]{3,24}")
private const val LETTERS = "abcdefghijkmnpqrstuvwxyz23456789"

/** Picture, name and a few words. The picture changes as it's tapped; the rest waits for Save. */
@Composable
internal fun EditProfile() {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(shell.cloud.session.value) ?: return
    var name by remember { mutableStateOf(session.name) }
    var bio by remember { mutableStateOf(session.bio) }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        Text("Edit profile", style = Type.Section)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Initial(name.ifBlank { session.name }, Modifier.size(112.dp), big = true, face = session.face.ifEmpty { session.name })
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NewPattern()
                if (session.face.isNotEmpty()) Text("Use the one from my name", Modifier.clip(RoundedCornerShape(Corner.Key)).clickable { shell.wear("") }.padding(horizontal = 6.dp, vertical = 12.dp), Ink.Soft, style = Type.Tab)
            }
        }
        Field(name, { name = it.take(50) }, "Name")
        Field(bio, { bio = it.take(200) }, "Bio", singleLine = false)
        Action("Save", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { shell.sheet = null; shell.act("Profile updated") { shell.cloud.saveProfile(name, bio) } }
        Text("Your username is changed in Settings, Account.", color = Ink.Soft, style = Type.Small)
    }
}

/** Each tap draws another pattern. */
@Composable
private fun NewPattern() {
    val shell = LocalShell.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val turn = remember { Animatable(0f) }
    fun draw() {
        view.tick()
        scope.launch { turn.animateTo((turn.targetValue - turn.targetValue % 180) + 180, spring(.6f, 260f)) }
        shell.wear(String(CharArray(8) { LETTERS.random() }))
    }
    Key("New pattern", onClick = ::draw) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 15.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            Glyph(R.drawable.ic_refresh, Modifier.graphicsLayer { rotationZ = turn.value }, size = 19.dp)
            Text("New pattern", style = Type.Button)
        }
    }
}

/** A password field that can show what's typed. */
@Composable
internal fun Secret(value: String, hint: String, last: Boolean, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    var reveal by remember { mutableStateOf(false) }
    Field(value, onChange, hint, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        actions = if (last) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default, transform = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = { Text(if (reveal) "Hide" else "Show", Modifier.clickable { reveal = !reveal }.padding(10.dp), style = Type.Tab) })
}

/** The one way back in without the password. It's made here, shown once, and never stored in a form anyone can read. */
@Composable
internal fun RecoveryCode(welcome: Boolean) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val session = shell.cloud.session.watch(shell.cloud.session.value) ?: return
    // Kept through a rotation, because it can't be asked for twice.
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { to ->
        val now = code
        if (to != null && now != null) shell.act("Recovery code saved") {
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to)!!.use { it.write(note(session.handle, now).toByteArray()) } }
        }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp)) {
        Text(if (welcome) "Get your recovery code" else if (session.hasRecoveryCode == true && code == null) "Replace your recovery code" else "Recovery code", style = Type.Section)
        val shown = code
        if (shown == null) {
            Text("If you ever forget your password, this code lets you set a new one. Stratos has no email address for you, so without the code nobody can get you back in.", color = Ink.Soft, style = Type.Body)
            if (session.hasRecoveryCode == true) Text("The code you have now will stop working.", style = Type.Body)
            problem?.let { Text(it, color = Ink.Needle, style = Type.Body) }
            Action(if (busy) "One moment" else "Show my code", Modifier.fillMaxWidth(), enabled = !busy) {
                busy = true; problem = null
                shell.scope.launchCatching({ problem = explain(it); busy = false }) { code = shell.cloud.newRecoveryCode(); busy = false }
            }
            Action("Not now", Modifier.fillMaxWidth(), primary = false) { shell.sheet = null }
        } else {
            Glass(Modifier.fillMaxWidth(), Corner.Panel) {
                SelectionContainer { Text(shown.split('-').chunked(2).joinToString("\n") { it.joinToString("-") }, Modifier.fillMaxWidth().padding(20.dp), Ink.Glow, style = Type.big(25)) }
            }
            Text("Keep it in a password manager or write it down. It won’t be shown again.", color = Ink.Soft, style = Type.Body)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("Copy", Modifier.weight(1f), R.drawable.ic_copy, primary = false) { context.copySecret(shown); shell.graph.say("Code copied") }
                Action("Save as file", Modifier.weight(1f), R.drawable.ic_download, primary = false) { saver.launch("stratos-recovery-${session.handle}.txt") }
            }
            Action("I have saved it", Modifier.fillMaxWidth()) { shell.sheet = null }
        }
    }
}

private fun note(handle: String, code: String) = "Stratos recovery code\n\nUsername: $handle\nCode: $code\n\nThis code sets a new password without the old one.\nAnyone who has it can get into the account, so keep it private.\nIt works once. Afterwards, make a new one in Settings, Account.\n${BuildConfig.SITE_URL}\n"

/** Copied without showing up in the clipboard's preview. */
private fun android.content.Context.copySecret(text: String) {
    val clip = android.content.ClipData.newPlainText("Stratos", text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
}

@Composable
internal fun Rename() {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(shell.cloud.session.value) ?: return
    var typed by remember { mutableStateOf(session.handle) }
    val next = typed.trim().removePrefix("@").lowercase()
    val valid = next.matches(USERNAME)
    var free by remember(next) { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(next) { if (valid && next != session.handle) { delay(400); free = attempt { shell.cloud.availableName(next) } } }
    fun save() {
        if (busy || !valid || next == session.handle) return
        busy = true; problem = null
        shell.scope.launchCatching({ problem = explain(it); busy = false }) { shell.cloud.rename(next); shell.sheet = null; shell.graph.say("You’re @$next now") }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
        Text("Change username", style = Type.Section)
        Text("You sign in with this name, and it’s part of your links. Links with your old name will still lead to you.", color = Ink.Soft, style = Type.Body)
        Field(typed, { typed = it; problem = null }, "Username", keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { save() }))
        Text(when {
            next == session.handle -> "This is your username now."
            !valid -> "Use 3–24 letters a–z, numbers or underscores."
            // Names someone gave up stay theirs for a while, so the server has the last word.
            free == false -> "@$next is taken, unless it used to be yours."
            else -> "Your profile will be $site/@$next"
        }, color = if (free == false) Ink.Needle else Ink.Soft, style = Type.Small)
        problem?.let { Text(it, color = Ink.Needle, style = Type.Body) }
        Action(if (busy) "One moment" else "Change username", Modifier.fillMaxWidth(), enabled = valid && !busy && next != session.handle) { save() }
    }
}

@Composable
internal fun ChangePassword() {
    val shell = LocalShell.current
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = current.isNotEmpty() && next.length in 8..128 && next != current && !busy
    fun save() {
        if (!ready) return
        busy = true; problem = null
        shell.scope.launchCatching({ problem = explain(it); busy = false }) { shell.cloud.changePassword(current, next); shell.sheet = null; shell.graph.say("Password changed. Your other devices are signed out.") }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
        Text("Change password", style = Type.Section)
        Text("Every other phone signed in to your account will have to sign in again.", color = Ink.Soft, style = Type.Body)
        Secret(current, "Current password", false) { current = it; problem = null }
        Secret(next, "New password, 8–128 characters", true, ::save) { next = it; problem = null }
        if (next.isNotEmpty() && next == current) Text("That’s the password you have now.", color = Ink.Needle, style = Type.Small)
        problem?.let { Text(it, color = Ink.Needle, style = Type.Body) }
        Action(if (busy) "One moment" else "Change password", Modifier.fillMaxWidth(), enabled = ready) { save() }
    }
}

private val Who = listOf("everyone" to "Everyone", "following" to "People I follow", "nobody" to "Nobody")

/** Who can reach you. Each choice is saved as it's made, and goes back if that fails. */
@Composable
internal fun PrivacyChoices() {
    val shell = LocalShell.current
    val load = load("privacy", 0) { shell.cloud.privacy() }
    var choice by remember(load) { mutableStateOf(load.value) }
    fun set(next: Privacy) {
        val before = choice
        choice = next
        shell.scope.launchCatching({ choice = before; shell.graph.say(explain(it)) }) { shell.cloud.savePrivacy(next); shell.slot("privacy").state = Load.Ready(next) }
    }
    val now = choice
    if (load is Load.Failed) return SettingRow("Couldn’t load your privacy choices", "${load.message}. Tap to try again.") { shell.reload("privacy") }
    Text("Who can message you", Modifier.padding(start = Gutter - 2.dp, top = 16.dp, bottom = 10.dp), style = Type.Row)
    Tabs(Who.map { it.second }, Who.indexOfFirst { it.first == now?.messages }.coerceAtLeast(0)) { if (now != null) set(now.copy(messages = Who[it].first)) }
    Text("Who can invite you to rooms", Modifier.padding(start = Gutter - 2.dp, top = 16.dp, bottom = 10.dp), style = Type.Row)
    Tabs(Who.map { it.second }, Who.indexOfFirst { it.first == now?.invites }.coerceAtLeast(0), Modifier.padding(bottom = 6.dp)) { if (now != null) set(now.copy(invites = Who[it].first)) }
    SettingRow("Show me in search", "When this is off, only people who know your username can find you", now?.listed != false) { if (now != null) set(now.copy(listed = !now.listed)) }
}

/** Everything the account holds, as one file. */
@Composable
internal fun Export() {
    val shell = LocalShell.current
    val context = LocalContext.current
    val handle = shell.cloud.session.watch(shell.cloud.session.value)?.handle ?: return
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { to ->
        if (to != null) { busy = true; shell.act("Your data is saved") {
            try { withContext(Dispatchers.IO) { (context.contentResolver.openOutputStream(to, "wt") ?: error("Couldn't write to that file")).use { shell.cloud.export(it) } } }
            catch (e: Exception) {
                // Half a file would look like a whole one.
                runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, to) }
                throw e
            } finally { busy = false }
        } }
    }
    SettingRow("Download your data", if (busy) "Downloading" else "Profile, playlists, likes, messages, rooms and links, in one JSON file") { if (!busy) pick.launch("stratos-$handle.json") }
}
