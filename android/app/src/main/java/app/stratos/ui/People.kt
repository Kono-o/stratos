package app.stratos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Image
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.source.attempt
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun ProfileScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(shell.cloud.session.value)
    val week = remember { shell.library.week() }.watch(List(7) { 0L })
    val top = remember { shell.library.mostPlayed(30, 5) }.watch(emptyList())
    val public = shell.library.playlists.watch(emptyList()).filter { it.isPublic }
    val now = shell.player.now.watch(shell.player.now.value)
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(session?.token) { if (session != null) attempt { shell.cloud.refreshMe() } }

    LazyColumn(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)) {
        item("head") {
            if (session == null) {
                PageTitle("Profile") { IconButton(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) } }
                Column(Modifier.padding(horizontal = Gutter)) {
                    Text("Sign in to keep your library on every phone, share playlists, and follow friends. Listening works without an account.", color = Ink.Soft, style = Type.Body)
                    Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) {
                        Action("Create account") { shell.go(AuthRoute(true)) }
                        Action("Sign in", primary = false) { shell.go(AuthRoute(false)) }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = 12.dp)) {
                    Initial(session.name, Modifier.size(96.dp), big = true)
                    Spacer(Modifier.weight(1f))
                    if (shell.cloud.available) ShareProfile(session.handle)
                    IconButton(R.drawable.ic_settings, "Settings") { shell.go(SettingsRoute) }
                }
                Who(session.name, session.handle, session.bio)
                Figures(session.followers, session.following, public.size, session.handle)
                Action("Edit profile", Modifier.padding(horizontal = Gutter).fillMaxWidth(), primary = false) { editing = true }
            }
        }
        item("week") {
            SectionTitle("Your week")
            Week(week)
        }
        if (top.isNotEmpty()) {
            item { SectionTitle("On repeat this month") }
            items(top.size, { top[it].id }) { i -> TrackRow(top[i], number = i + 1, playing = now.track?.id == top[i].id, onMore = { shell.sheet = Sheet.TrackMenu(top[i]) }) { shell.player.play(top, i) } }
        }
        if (session != null) item("public") {
            SectionTitle("Public playlists")
            if (public.isEmpty()) Text("Playlists are private by default. Edit one to share it here.", Modifier.padding(horizontal = Gutter), Ink.Soft, style = Type.Body)
            else Shelf(public, { it.id }) { p -> Card(p.name, count(p.count, "song"), 148.dp, { shell.go(PlaylistRoute(p.id)) }) { Covers(p.covers, it) } }
        }
    }
    if (editing && session != null) EditProfile(session.name, session.bio) { editing = false }
}

@Composable
private fun ShareProfile(handle: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    IconButton(R.drawable.ic_share, "Share your handle") {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "I'm @$handle on Stratos\n${app.stratos.BuildConfig.SITE_URL}")
        context.startActivity(android.content.Intent.createChooser(send, null))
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
                Text("%,d".format(n), style = Type.Section)
                Text(label, color = Ink.Soft, style = Type.Small)
            }
        }
    }
}

/** Seven days of listening, today on the right. */
@Composable
private fun Week(days: List<Long>) {
    val most = days.max().coerceAtLeast(1)
    val today = LocalDate.now()
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        val total = days.sum()
        Text(if (total < 60_000) "Your listening time will build up here." else "${span(total)} of listening", color = Ink.Soft, style = Type.Body)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(112.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            days.forEachIndexed { i, ms ->
                val day = today.minusDays((6 - i).toLong())
                val label = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                Column(Modifier.weight(1f).semantics(true) { contentDescription = "$label, ${span(ms)}" }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height((3 + 84 * ms / most).toInt().dp).background(if (ms == 0L) Ink.Line else if (i == 6) Ink.White else Ink.Faint))
                    Text(label, Modifier.padding(top = 8.dp), if (i == 6) Ink.White else Ink.Soft, style = Type.Nav, maxLines = 1)
                }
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
    Page(person?.name.orEmpty(), padding, { if (session != null && person?.isMe == false) IconButton(R.drawable.ic_more_vert, "More options") { menu = true } }) {
        if (load is Load.Busy) item { RowPlaceholders(4) }
        if (load is Load.Failed) item { Notice("Profile unavailable", load.message, action = "Try again") { shell.reload(key) } }
        if (person == null) return@Page
        item("head") {
            Initial(person.name, Modifier.padding(start = Gutter).size(96.dp), big = true)
            Who(person.name, person.handle, person.bio)
            Figures(person.followers, person.following, person.playlists.size, person.handle)
            if (!person.isMe) Action(if (person.isFollowed) "Following" else "Follow", Modifier.padding(horizontal = Gutter).fillMaxWidth(), if (person.isFollowed) R.drawable.ic_check else null, !person.isFollowed) {
                if (session == null) shell.go(AuthRoute()) else shell.act {
                    shell.cloud.follow(handle, !person.isFollowed)
                    shell.reload(key); shell.reload("feed:${session.handle}")
                }
            }
            SectionTitle("Playlists")
            if (person.playlists.isEmpty()) Text("${person.name} hasn't shared any playlists.", Modifier.padding(horizontal = Gutter), Ink.Soft, style = Type.Body)
        }
        items(person.playlists.size, { person.playlists[it].id }) { i ->
            val p = person.playlists[i]
            ListRow(p.name, count(p.count, "song"), null, { shell.go(SharedRoute(p.id)) }) { Covers(p.covers.take(4), it) }
        }
    }
    if (menu && person != null) Bottom({ menu = false }) {
        SettingRow("Block ${person.name}", "You won't see each other anywhere in Stratos", icon = R.drawable.ic_block) {
            menu = false
            shell.act("Blocked. You can undo this in Settings.") { shell.cloud.block(handle, true); shell.reload(key); shell.nav.popBackStack() }
        }
        SettingRow("Report ${person.name}", icon = R.drawable.ic_flag) { menu = false; reporting = true }
    }
    if (reporting) Prompt("Report @$handle", "What's wrong?", "Send report", { reporting = false }) { reason -> shell.act("Report sent. Thank you.") { shell.cloud.report(handle, reason) } }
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

@Composable
private fun EditProfile(name: String, bio: String, onClose: () -> Unit) {
    val shell = LocalShell.current
    var newName by remember { mutableStateOf(name) }
    var newBio by remember { mutableStateOf(bio) }
    Bottom(onClose) {
        Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
            Text("Edit profile", style = Type.Section)
            Field(newName, { newName = it.take(50) }, "Name")
            Field(newBio, { newBio = it.take(200) }, "Bio", singleLine = false)
            Action("Save", Modifier.fillMaxWidth(), enabled = newName.isNotBlank()) { shell.act("Profile updated") { shell.cloud.saveProfile(newName, newBio); onClose() } }
        }
    }
}

@Composable
fun AuthScreen(create: Boolean, padding: PaddingValues) {
    val shell = LocalShell.current
    var creating by rememberSaveable { mutableStateOf(create) }
    var name by rememberSaveable { mutableStateOf("") }
    var handle by rememberSaveable { mutableStateOf("") }
    var login by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = login.isNotBlank() && if (creating) name.isNotBlank() && handle.length >= 3 && '@' in login && password.length >= 8 else password.isNotEmpty()

    fun submit() {
        if (!ready || busy) return
        busy = true; problem = null
        shell.scope.launchCatching({ problem = explain(it); busy = false }) {
            if (creating) shell.cloud.signUp(name, handle, login, password) else shell.cloud.signIn(login, password)
            busy = false
            shell.graph.say("You're signed in")
            shell.nav.popBackStack()
        }
    }
    Page("", padding) {
        item {
            Column(Modifier.padding(horizontal = Gutter).imePadding(), Arrangement.spacedBy(10.dp)) {
                Image(painterResource(R.drawable.wordmark), "Stratos", Modifier.height(40.dp))
                Text(if (creating) "Create your account" else "Welcome back", Modifier.padding(top = 22.dp, bottom = 8.dp).semantics { heading() }, style = Type.Title)
                if (creating) {
                    Field(name, { name = it.take(50) }, "Name", keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next))
                    Field(handle, { v -> handle = v.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(24) }, "Handle, like night_owl", keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
                }
                Field(login, { login = it }, if (creating) "Email" else "Email or handle", keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
                Field(password, { password = it }, if (creating) "Password, 8 characters or more" else "Password", keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { submit() }), transform = PasswordVisualTransformation())
                problem?.let { Row(Modifier.padding(vertical = 4.dp)) { Glyph(R.drawable.ic_error, size = 20.dp); Text(it, Modifier.padding(start = 10.dp), style = Type.Body) } }
                Action(if (busy) "One moment" else if (creating) "Create account" else "Sign in", Modifier.fillMaxWidth(), enabled = ready && !busy) { submit() }
                Text(if (creating) "I already have an account" else "I'm new here", Modifier.fillMaxWidth().clickable { creating = !creating; problem = null }.padding(vertical = 14.dp), Ink.Soft, style = Type.Button)
            }
        }
    }
}

/** One-line question in a dialog. */
@Composable
fun Prompt(title: String, hint: String, confirm: String, onClose: () -> Unit, password: Boolean = false, body: String? = null, onDone: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, containerColor = Ink.Raised,
        title = { Text(title, style = Type.Section) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (body != null) Text(body, color = Ink.Soft, style = Type.Body)
                androidx.compose.runtime.CompositionLocalProvider(FieldFill provides Ink.Black) { Field(value, { value = it }, hint, transform = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, keyboard = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default) }
            }
        },
        confirmButton = { Action(confirm, enabled = value.isNotBlank()) { onClose(); onDone(value.trim()) } },
        dismissButton = { Action("Cancel", primary = false, onClick = onClose) },
    )
}
