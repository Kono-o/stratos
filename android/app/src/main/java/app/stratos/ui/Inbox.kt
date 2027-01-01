package app.stratos.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.stratos.R
import app.stratos.cloud.Conversation
import app.stratos.cloud.DirectMessage
import app.stratos.cloud.MusicRef
import app.stratos.source.attempt
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@Composable
fun InboxScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(null) ?: run {
        LaunchedEffect(Unit) { shell.nav.popBackStack() }
        return
    }
    var chats by remember(session.token) { mutableStateOf<List<Conversation>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session.token, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val result = attempt { shell.cloud.inbox() }
                failed = result == null
                if (result != null) chats = result
                delay(if (failed) 30000 else 12000)
            }
        }
    }
    Page("Messages", padding) {
        title("Messages")
        item { SettingRow("New message", "Find someone by username", icon = R.drawable.ic_add) {
            shell.sheet = Sheet.Send(null)
        } }
        if (failed) item { Notice("Couldn’t refresh", "We’ll try again automatically.") }
        if (chats == null && !failed) item { RowPlaceholders() }
        if (chats?.isEmpty() == true) item { Notice("Your inbox is empty", "Send a song from its menu or start a conversation here.") }
        items(chats.orEmpty(), key = { it.handle }) { chat ->
            ListRow(chat.name, chat.body.ifBlank { "Shared music" }, if (chat.unread > 0) "${chat.unread} new" else null,
                { shell.go(ChatRoute(chat.handle)) }) { Initial(chat.name, it) }
        }
    }
}

@Composable
fun SendSheet(attachment: MusicRef?) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(null) ?: run {
        LaunchedEffect(Unit) { shell.sheet = null }
        return
    }
    var typed by remember { mutableStateOf("") }
    val handle = typed.trim().removePrefix("@").lowercase()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val nonce = remember(handle, text, attachment) { UUID.randomUUID().toString() }
    val matches = produceState(emptyList<app.stratos.cloud.Person>(), handle) {
        value = emptyList()
        if (handle.length >= 2) {
            delay(300)
            value = attempt { shell.cloud.people(handle) }.orEmpty().take(4)
        }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        Text(attachment?.title ?: "New message", style = Type.Section)
        Field(typed, { if (!busy) { typed = it; error = null } }, "Username")
        for (p in matches.value) if (p.handle != handle) {
            Text("@${p.handle}  ·  ${p.name}", Modifier.fillMaxWidth().clickable { if (!busy) typed = p.handle }.padding(8.dp), style = Type.Body)
        }
        if (attachment != null) Field(text, { if (!busy) text = it.take(2000) }, "Add a note (optional)")
        error?.let { Text(it, color = Ink.Needle, style = Type.Body) }
        Action(if (busy) "Sending…" else if (attachment == null) "Open chat" else "Send", Modifier.fillMaxWidth(),
            enabled = !busy && handle != session.handle && handle.matches(Regex("[a-z0-9_]{3,24}"))) {
            busy = true
            scope.launchCatching({ error = explain(it); busy = false }) {
                if (attachment != null) shell.cloud.send(handle, text, attachment, nonce) else shell.cloud.person(handle)
                shell.sheet = null
                shell.go(ChatRoute(handle))
            }
        }
    }
}

@Composable
fun ChatScreen(handle: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val session = shell.cloud.session.watch(null) ?: run {
        LaunchedEffect(Unit) { shell.nav.popBackStack() }
        return
    }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var rows by remember(session.token, handle) { mutableStateOf<List<DirectMessage>>(emptyList()) }
    var draft by remember(session.token, handle) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var older by remember { mutableStateOf(false) }
    var paging by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val nonce = remember(draft) { UUID.randomUUID().toString() }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(session.token, handle, refresh, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    val page = shell.cloud.messages(handle)
                    val gap = rows.isNotEmpty() && page.size == 50 && page.none { it.id == rows.first().id }
                    if (rows.isEmpty() || gap) older = page.size == 50
                    rows = if (gap) page else (page + rows).distinctBy { it.id }
                    problem = null
                    if (page.any { !it.mine && !it.seen } && list.firstVisibleItemIndex == 0)
                        shell.cloud.seen(handle, page.first().id)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { problem = explain(e) }
                delay(if (problem == null) 6000 else 20000)
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = Gutter)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconKey(R.drawable.ic_keyboard_arrow_down, "Back") { shell.nav.popBackStack() }
            Text("@$handle", Modifier.weight(1f).clickable { shell.go(PersonRoute(handle)) }, style = Type.Section)
            IconKey(R.drawable.ic_history, "Refresh") { refresh++ }
        }
        problem?.let { Text(it, color = Ink.Needle, style = Type.Small) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 14.dp)) {
            items(rows, key = { it.id }) { m ->
                Box(Modifier.fillMaxWidth(), contentAlignment = if (m.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                    Panel(Modifier.fillMaxWidth(.87f)) {
                        Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
                            Text((if (m.mine) "You" else "@$handle") + "  ·  " +
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(m.at)) +
                                (if (m.mine && m.seen) "  ·  Seen" else ""), color = Ink.Soft, style = Type.Small)
                            if (m.body.isNotEmpty()) Text(m.body, style = Type.Body)
                            val ref = m.attachment
                            if (ref != null) SettingRow(ref.title, ref.artist ?: ref.kind, icon = R.drawable.ic_album) {
                                when (ref.kind) {
                                    "album" -> shell.go(AlbumRoute(ref.id))
                                    "playlist" -> shell.go(SharedRoute(ref.id))
                                    "track" -> shell.act {
                                        val track = shell.library.track(ref.id) ?: app.stratos.source.YouTube.track(
                                            ref.id.removePrefix("yt:"), ref.title, ref.artist.orEmpty(), 0)
                                        shell.player.play(listOf(track))
                                        shell.playerOpen = true
                                    }
                                }
                            } else if (m.attached) Text("This playlist is no longer shared", color = Ink.Soft, style = Type.Small)
                        }
                    }
                }
            }
            if (older) item { Action("Earlier messages", enabled = !paging) {
                paging = true
                scope.launchCatching({ error = explain(it); paging = false }) {
                    val page = shell.cloud.messages(handle, rows.lastOrNull()?.id)
                    rows = (rows + page).distinctBy { it.id }
                    older = page.size == 50
                    paging = false
                }
            } }
        }
        error?.let { Text(it, color = Ink.Needle, style = Type.Small) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft, { if (!sending) draft = it.take(2000) }, "Message", Modifier.weight(1f))
            Action(if (sending) "…" else "Send", enabled = !sending && draft.isNotBlank()) {
                sending = true
                error = null
                scope.launchCatching({ error = explain(it); sending = false }) {
                    shell.cloud.send(handle, draft, null, nonce)
                    draft = ""
                    sending = false
                    refresh++
                    list.scrollToItem(0)
                }
            }
        }
    }
}
