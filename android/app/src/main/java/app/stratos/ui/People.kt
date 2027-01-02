package app.stratos.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.cloud.Shareable
import app.stratos.source.attempt
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.Locale
import kotlin.math.min

@Composable
fun ProfileScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    val rhythm = remember { shell.library.rhythm() }.watch(List(16) { LongArray(12) })
    val top = shell.library.keep("top") { shell.library.mostPlayed(30, 5) }.watch(null).orEmpty()
    val public = shell.library.keep("playlists") { shell.library.playlists }.watch(null).orEmpty().filter { it.isPublic }
    val now = shell.player.now.watch(shell.player.now.value)
    LaunchedEffect(session?.token) { if (session != null) attempt { shell.cloud.refreshMe() } }

    LazyColumn(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)) {
        item("head") {
            if (session == null) {
                PageTitle("Profile") { IconKey(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) } }
            } else {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter - 2.dp, top = 12.dp), Arrangement.spacedBy(8.dp)) {
                    Initial(session.name, Modifier.size(112.dp).clickable(onClickLabel = "Edit profile") { shell.sheet = Sheet.EditProfile }, big = true, face = session.face)
                    Spacer(Modifier.weight(1f))
                    ShareKey { Shareable.person(session.handle, session.name) }
                    IconKey(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) }
                }
                Who(session.name, session.handle, session.bio)
                Figures(session.followers, session.following, public.size, session.handle)
                SettingRow("Listening rooms", "Shared playlists, parties, blends and other devices") { shell.go(RoomsRoute()) }
                SettingRow("Messages", "Chat and share music") { shell.go(InboxRoute) }
                Action("Edit profile", Modifier.padding(horizontal = Gutter).fillMaxWidth(), primary = false) { shell.sheet = Sheet.EditProfile }
            }
        }
        item("listening") { SettingRow("Listening stats", "Taste DNA, playback habits and discovery", icon = R.drawable.ic_history) { shell.go(ListeningRoute()) } }
        item("rhythm") {
            SectionTitle("When you listen")
            Rhythm(rhythm)
        }
        if (top.isNotEmpty()) {
            item { SectionTitle("On repeat this month") }
            items(top.size, { top[it].id }) { i -> TrackRow(top[i], number = i + 1, playing = now.track?.id == top[i].id, onMore = { shell.sheet = Sheet.TrackMenu(top[i]) }) { shell.player.play(top, i) } }
        }
        if (session != null) item("public") {
            SectionTitle("Public playlists")
            if (public.isEmpty()) Text("Playlists are private by default. Edit one to share it here.", Modifier.padding(horizontal = Gutter), Ink.Soft, style = Type.Body)
            else Shelf(public, { it.id }) { p -> MiniDisc(p.id, p.name, count(p.count, "song"), p.covers, Modifier.width(160.dp).presses({ shell.sheet = Sheet.PlaylistMenu(p) }) { shell.go(PlaylistRoute(p.id)) }) { shell.sheet = Sheet.PlaylistMenu(p) } }
        }
    }
}

@Composable
private fun Who(name: String, handle: String, bio: String) = Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp)) {
    Text(name, Modifier.semantics { heading() }, style = Type.Page, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text("@$handle", Modifier.padding(top = 2.dp), Ink.Soft, style = Type.Body)
    if (bio.isNotBlank()) Text(bio, Modifier.padding(top = 10.dp), style = Type.Body)
}

@Composable
private fun Figures(followers: Int, following: Int, playlists: Int, handle: String) {
    val shell = LocalShell.current
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 18.dp)) {
        listOf(Triple(followers, if (followers == 1) "Follower" else "Followers", "followers"), Triple(following, "Following", "following"), Triple(playlists, if (playlists == 1) "Playlist" else "Playlists", null)).forEach { (n, label, kind) ->
            Column(Modifier.weight(1f).then(if (kind != null) Modifier.clickable { shell.go(PeopleRoute(handle, kind)) } else Modifier).padding(vertical = 4.dp)) {
                Text("%,d".format(n), style = Type.big(26))
                Text(label, color = Ink.Soft, style = Type.Small)
            }
        }
    }
}

/** Sixteen days across, the hours of each day down. The heavier the mark, the longer you listened. */
@Composable
private fun Rhythm(days: List<LongArray>) {
    val today = LocalDate.now()
    val total = days.sumOf { it.sum() }
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val month = java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter).panel().padding(horizontal = 14.dp, vertical = 16.dp)) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.27f).semantics { contentDescription = "Listening over the last 16 days, ${span(total)} in total" }) {
            val ink = Ink.Text
            val gutter = 24.dp.toPx(); val head = 24.dp.toPx()
            val cell = min((size.width - gutter) / 16, (size.height - head) / 12)
            fun label(text: String, x: Float, y: Float, centre: Boolean) { val t = measure.measure(text, Type.Figure); drawText(t, ink, Offset(if (centre) (x - t.size.width / 2).coerceIn(0f, size.width - t.size.width) else x, y - t.size.height / 2)) }
            drawRoundRect(Ink.Needle.copy(alpha = .2f), Offset(gutter + 15 * cell, head - cell * .1f), Size(cell, cell * 12.2f), CornerRadius(cell * .08f))
            listOf(0, 5, 10).forEach { c -> label(today.minusDays((15 - c).toLong()).format(month), gutter + (c + .5f) * cell, 7.dp.toPx(), true) }
            label("Today", gutter + 15.5f * cell, 7.dp.toPx(), true)
            for (r in 0 until 12) {
                if (r % 3 == 0) label("%02d".format(r * 2), 0f, head + (r + .5f) * cell, false)
                for (c in 0 until 16) {
                    val minutes = days[c][r] / 60_000f
                    mark(if (minutes < .5f) 0 else if (minutes < 10) 1 else if (minutes < 30) 2 else 3, Offset(gutter + c * cell, head + r * cell), cell, if (minutes < .5f) Ink.Faint else if (c == 15) Ink.Needle else ink)
                }
            }
        }
        Text(if (total < 60_000) "Fills in as you listen" else "${span(total)} in 16 days", Modifier.padding(top = 12.dp), style = Type.Lit)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            listOf("Under 10 min" to 1, "10 to 30" to 2, "Over 30" to 3).forEach { (text, kind) ->
                Canvas(Modifier.size(15.dp)) { mark(kind, Offset.Zero, size.width, Ink.Text) }
                Text(text, Modifier.padding(end = 6.dp), Ink.Soft, style = Type.Figure)
            }
        }
    }
}

@Composable
fun PersonScreen(handle: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "person:$handle"
    val load = load(key, 30_000) { shell.cloud.person(handle) }
    val person = load.value
    val session = shell.cloud.session.watch(null)
    var menu by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    Page(person?.name.orEmpty(), padding, { if (person != null) ShareKey { Shareable.person(person.handle, person.name) }; if (session != null && person?.isMe == false) IconKey(R.drawable.ic_more_vert, "More options") { menu = true } }) {
        if (load is Load.Busy) item { RowPlaceholders(4) }
        if (load is Load.Failed) item { Notice("Profile unavailable", load.message, action = "Try again") { shell.reload(key) } }
        if (person == null) return@Page
        item("head") {
            Initial(person.name, Modifier.padding(start = Gutter).size(112.dp), big = true, face = person.face)
            Who(person.name, person.handle, person.bio)
            Figures(person.followers, person.following, person.playlists.size, person.handle)
            if (!person.isMe) Action(if (person.isFollowed) "Following" else "Follow", Modifier.padding(horizontal = Gutter).fillMaxWidth(), if (person.isFollowed) R.drawable.ic_check else null, !person.isFollowed) {
                if (session != null) shell.act {
                    shell.cloud.follow(handle, !person.isFollowed)
                    shell.reload(key); shell.reload("feed:${session.handle}")
                }
            }
            if (!person.isMe && session != null) SettingRow("Message @${person.handle}") { shell.go(ChatRoute(handle)) }
            SectionTitle("Playlists")
            if (person.playlists.isEmpty()) Text("${person.name} hasn't shared any playlists.", Modifier.padding(horizontal = Gutter), Ink.Soft, style = Type.Body)
        }
        val pairs = person.playlists.chunked(2)
        items(pairs.size, { pairs[it].first().id }) { i ->
            Row(Modifier.padding(horizontal = Gutter).padding(bottom = 16.dp), Arrangement.spacedBy(14.dp)) {
                pairs[i].forEach { p -> MiniDisc(p.id, p.name, count(p.count, "song"), p.covers.take(4), Modifier.weight(1f).presses { shell.go(SharedRoute(p.id)) }) }
                if (pairs[i].size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (menu && person != null) Bottom({ menu = false }) {
        SettingRow("Block ${person.name}", "You won't see each other anywhere in Stratos", icon = R.drawable.ic_block) {
            menu = false
            shell.act("Blocked. You can undo this in Settings.") { shell.cloud.block(handle, true); shell.reload(key); shell.nav.popBackStack() }
        }
        SettingRow("Report ${person.name}", icon = R.drawable.ic_flag) { menu = false; reporting = true }
    }
    if (reporting) Prompt("Report @$handle", "What's wrong?", "Send report", { reporting = false }) { reason -> shell.act("Report sent. Thank you.") { shell.cloud.report(handle, reason.take(1000)) } }
}

@Composable
fun PeopleScreen(handle: String, kind: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "$kind:$handle"
    val load = load(key, 30_000) { shell.cloud.connections(handle, kind) }
    val title = if (kind == "followers") "Followers" else "Following"
    Page(title, padding) {
        item { Text(title, Modifier.padding(horizontal = Gutter).padding(bottom = 10.dp).semantics { heading() }, style = Type.Page) }
        if (load is Load.Busy) item { RowPlaceholders() }
        if (load is Load.Failed) item { Notice("Couldn't load this", load.message, action = "Try again") { shell.reload(key) } }
        val people = load.value ?: return@Page
        if (people.isEmpty()) item { Notice(if (kind == "followers") "No followers yet" else "Not following anyone", "Use Search to find people by name or handle.") }
        items(people.size, { people[it].handle }) { PersonRow(people[it]) }
    }
}

/** Shown instead of the app while nobody is signed in. Nothing on the phone is touched in the meantime. */
@Composable
fun Gate() {
    val shell = LocalShell.current
    val owner = remember { shell.graph.prefs.keptOwner }
    val holds by androidx.compose.runtime.produceState(false) {
        value = attempt { shell.library.likes.first().isNotEmpty() || shell.library.playlists.first().isNotEmpty() } == true
    }
    GatePage(when {
        owner != null -> "Your library is still on this phone. It opens again once you’re signed in."
        holds -> "Stratos now needs an account. Everything on this phone stays, and joins the account you use."
        else -> "Stratos needs an account. Your library follows you to every phone."
    })
}

@Composable
private fun GatePage(note: String) = Column(
    Modifier.fillMaxSize().body().pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(WindowInsets.safeDrawing)
        .verticalScroll(rememberScrollState()).padding(top = 48.dp, bottom = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(Modifier.widthIn(max = 480.dp)) {
        Icon(painterResource(R.drawable.wordmark), "Stratos", Modifier.padding(start = Gutter, bottom = 22.dp).height(34.dp), Ink.Text)
        AccountForm(note)
    }
}

private enum class Way { Create, SignIn, Recover }

/** Creates an account, signs in to one, or gets back into one with its recovery code. */
@Composable
internal fun AccountForm(note: String, onDone: () -> Unit = {}) {
    val shell = LocalShell.current
    val owner = remember { shell.graph.prefs.keptOwner }
    val offline = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).offlineMode
    var way by rememberSaveable { mutableStateOf(if (owner == null) Way.Create else Way.SignIn) }
    val creating = way == Way.Create
    var login by rememberSaveable { mutableStateOf(owner.orEmpty()) }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val username = login.trim().removePrefix("@").lowercase()
    val valid = username.matches(USERNAME)
    var available by remember(username, creating) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(username, creating, offline) {
        if (creating && valid && !offline) {
            kotlinx.coroutines.delay(400)
            available = attempt { shell.cloud.availableName(username) }
        }
    }
    val ready = valid && password.length in (if (way == Way.SignIn) 1 else 8)..128 && (!creating || available != false) && (way != Way.Recover || code.count(Char::isLetterOrDigit) >= 20)

    var mix by remember { mutableStateOf<String?>(null) }
    fun submit(merge: Boolean? = null) {
        if (!ready || busy || offline) return
        if (merge == null) shell.cloud.otherLibrary(username)?.let { mix = it; return }
        busy = true
        problem = null
        val how = way
        // This form goes away as soon as it works, which mustn't cut the sign-in short.
        shell.scope.launchCatching({ problem = explain(it); busy = false }) {
            if (how == Way.Recover) {
                shell.cloud.recover(username, code, password)
                // The code is used up now. If signing in fails after this, the new password is all it takes.
                way = Way.SignIn; code = ""
            }
            shell.cloud.authenticate(username, password, how == Way.Create, merge)
            password = ""
            onDone()
            if (how == Way.Recover) shell.graph.say("You have a new password, and need a new recovery code") else shell.graph.say("Signed in as @$username")
            if (how != Way.SignIn) shell.sheet = Sheet.Recovery(how == Way.Create)
        }
    }
    fun turn(to: Way) { way = to; problem = null; password = "" }
    mix?.let { owner ->
        Choice("Keep @$owner's library?", "This phone still holds playlists and likes from @$owner. They can join @$username, or leave this phone. @$owner keeps whatever was already synced.",
            "Add them to @$username" to { mix = null; submit(true) }, "Remove from this phone" to { mix = null; submit(false) }, { mix = null })
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        Text(when (way) { Way.Create -> "Create your account"; Way.SignIn -> "Welcome back"; Way.Recover -> "Set a new password" }, Modifier.semantics { heading() }, style = Type.Title)
        Text(if (way == Way.Recover) "Use the recovery code you saved from Settings. It works once, and signs out every phone that’s still signed in." else note, Modifier.padding(bottom = 8.dp), Ink.Soft, style = Type.Body)
        if (offline) Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
            Text("Offline mode is on, and signing in needs the internet.", color = Ink.Needle, style = Type.Body)
            Action("Turn off offline mode", Modifier.fillMaxWidth()) { shell.graph.setOffline(false) }
        }
        Field(login, { if (!busy) { login = it; problem = null } }, "Username",
            keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
        if (creating) Text(when {
            !valid -> "Use 3–24 letters a–z, numbers or underscores."
            available == false -> "That username is unavailable."
            available == true -> "@$username is available."
            else -> "Your profile will appear as @$username."
        }, color = if (available == false) Ink.Needle else Ink.Soft, style = Type.Small)
        if (way == Way.Recover) Field(code, { if (!busy) { code = it.take(80); problem = null } }, "Recovery code", singleLine = false,
            keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Next))
        Secret(password, when (way) { Way.Create -> "Password, 8–128 characters"; Way.SignIn -> "Password"; Way.Recover -> "New password, 8–128 characters" }, true, { submit() }) { if (!busy) { password = it; problem = null } }
        if (creating) Text("You’ll get a recovery code next, in case you forget it.", color = Ink.Soft, style = Type.Small)
        problem?.let { Text(it, color = Ink.Needle, style = Type.Body) }
        Action(if (busy) "One moment" else when (way) { Way.Create -> "Create account"; Way.SignIn -> "Sign in"; Way.Recover -> "Set password and sign in" }, Modifier.padding(top = 6.dp).fillMaxWidth(), enabled = ready && !busy && !offline) { submit() }
        @Composable fun Other(text: String, to: Way) = Text(text, Modifier.fillMaxWidth().clickable(enabled = !busy) { turn(to) }.padding(vertical = 14.dp), Ink.Soft, style = Type.Button)
        when (way) {
            Way.Create -> Other("I already have an account", Way.SignIn)
            Way.SignIn -> { Other("I forgot my password", Way.Recover); Other("I’m new here", Way.Create) }
            Way.Recover -> {
                Text("No code? Nobody can open the account without one. You can create a new account and bring this phone’s library along.", color = Ink.Soft, style = Type.Small)
                Other("Back to sign in", Way.SignIn)
            }
        }
    }
}

/** One-line question in a dialog. */
@Composable
fun Prompt(title: String, hint: String, confirm: String, onClose: () -> Unit, password: Boolean = false, body: String? = null, onDone: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, containerColor = Ink.Panel,
        title = { Text(title, style = Type.Section) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (body != null) Text(body, color = Ink.Soft, style = Type.Body)
                Field(value, { value = it }, hint, transform = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, keyboard = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default)
            }
        },
        confirmButton = { Action(confirm, enabled = value.isNotBlank()) { onClose(); onDone(if (password) value else value.trim()) } },
        dismissButton = { Action("Cancel", primary = false, onClick = onClose) },
    )
}
