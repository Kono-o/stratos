package app.stratos.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.stratos.BuildConfig
import app.stratos.R
import app.stratos.cloud.CardLook
import app.stratos.cloud.LinkDraft
import app.stratos.cloud.MadeLink
import app.stratos.cloud.MusicRef
import app.stratos.cloud.OpenedLink
import app.stratos.cloud.Shareable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** The pictures a link can have, with their width over height. */
private enum class Shape(val label: String, val code: String, val ratio: Float) {
    Link("Link", "wide", 1200 / 630f), Square("Square", "square", 1f), Story("Story", "story", 9 / 16f), Code("QR code", "qr", 1f)
}
private val Styles = listOf("case" to "Case", "sleeve" to "Cover", "type" to "Words")
private val Papers = listOf("black" to "Black", "colour" to "Colour", "white" to "White")
/** How long a link works, in hours. */
private val Ends = listOf(null to "Always", 1 to "1 hour", 24 to "1 day", 24 * 7 to "1 week", 24 * 30 to "30 days")
private val Inks = listOf("#e62b3e", "#ff7a1a", "#f2c230", "#4fbf4b", "#18b7a6", "#5b82ff", "#a15cff", "#ff5ba5", "#93a3a5")
internal val site = BuildConfig.SITE_URL.substringAfter("://")

private fun hex(color: Int) = "#%06x".format(color and 0xFFFFFF)
private fun noun(kind: String) = when (kind) { "party" -> "invite"; "profile" -> "profile"; else -> kind }

internal fun Context.copy(text: String, label: String = "Stratos") =
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))

/** Everything about a link in one place: what it looks like, what it says, and where it goes. [made] is one being changed. */
@Composable
internal fun ShareSheet(first: LinkDraft, made: MadeLink?) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val prefs = shell.graph.prefs
    val person = first.kind == "profile" || first.kind == "artist"
    val cover = rememberTint(first.art)?.let(::hex)
    var draft by remember {
        val s = prefs.settings.value
        mutableStateOf(if (made != null) first else first.copy(
            look = CardLook(s.linkStyle.takeUnless { person && it == "sleeve" } ?: "case", cover ?: Inks.first(), s.linkPaper),
            signed = s.linkSigned, hours = if (first.kind == "party") 24 else null,
        ))
    }
    // The cover's own colour, as soon as it's known and unless another was picked first.
    var picked by remember { mutableStateOf(made != null) }
    LaunchedEffect(cover) { if (!picked && cover != null) draft = draft.copy(look = draft.look.copy(colour = cover)) }
    var link by remember { mutableStateOf(made) }
    // What the link says at the moment. Anything newer is sent along before it's handed on.
    var sent by remember { mutableStateOf(if (made != null) first else null) }
    var shape by remember { mutableStateOf(Shape.Link) }
    var more by remember { mutableStateOf(made != null) }
    var endChanged by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picture by remember { mutableStateOf<Pair<Shape, ByteArray>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }

    LaunchedEffect(draft.look, draft.note, draft.signed, draft.slug.takeIf { shape != Shape.Link }, shape, again) {
        failed = null
        // Typing and dragging settle first.
        if (picture != null) delay(350)
        try { picture = shape to shell.cloud.linkPicture(draft, shape.code) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = explain(e) }
    }

    /** Makes the link the first time it's needed, and keeps that one up to date afterwards. */
    fun hand(done: suspend (MadeLink) -> Unit) {
        if (busy) return
        busy = true; problem = null
        shell.scope.launchCatching({ problem = explain(it); busy = false }) {
            val now = draft
            val before = link
            val ready = when {
                before == null -> shell.cloud.makeLink(now)
                now != sent -> shell.cloud.changeLink(before, now, now.hours, !endChanged)
                else -> before
            }
            link = ready; sent = now; endChanged = false
            shell.reload("links")
            prefs.update { it.copy(linkStyle = now.look.style, linkPaper = now.look.paper, linkSigned = now.signed) }
            try { done(ready) } finally { busy = false }
        }
    }
    suspend fun bytes(now: MadeLink): ByteArray = shell.cloud.linkPicture(draft.copy(slug = now.slug), shape.code)
    val name = "stratos-" + (draft.title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').take(40).ifEmpty { noun(draft.kind) }) + ".png"
    var waiting by remember { mutableStateOf<ByteArray?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { to ->
        val data = waiting
        waiting = null
        if (to != null && data != null) shell.act("Picture saved") { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to)!!.use { it.write(data) } } }
    }

    Column(Modifier.padding(horizontal = Gutter), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(if (shape == Shape.Link) 190.dp else 300.dp), Alignment.Center) {
            Crossfade(picture, label = "card") { shown ->
                val image = remember(shown) { shown?.second?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                val form = Modifier.then(if (shape == Shape.Link) Modifier.fillMaxWidth() else Modifier.height(300.dp)).aspectRatio((shown?.first ?: shape).ratio, shape != Shape.Link).clip(RoundedCornerShape(Corner.Art))
                if (image != null) Image(image, "How the link looks", form) else Box(form) { Blank(Modifier.fillMaxSize()) }
            }
            failed?.let {
                Column(Modifier.clip(RoundedCornerShape(Corner.Art)).clickable { again++ }.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(it, color = Ink.Text, style = Type.Body)
                    Text("Try again", Modifier.padding(top = 8.dp), Ink.Needle, style = Type.Button)
                }
            }
        }
    }
    Tabs(Shape.entries.map { it.label }, shape.ordinal, Modifier.padding(top = 14.dp)) { shape = Shape.entries[it] }

    if (shape != Shape.Code) {
        val styles = if (person) listOf("case" to "Picture", "type" to "Words") else Styles
        Tabs(styles.map { it.second }, styles.indexOfFirst { it.first == draft.look.style }.coerceAtLeast(0), Modifier.padding(top = 10.dp)) { draft = draft.copy(look = draft.look.copy(style = styles[it].first)) }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter - 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            (listOfNotNull(cover) + Inks).distinct().forEachIndexed { i, c -> Dab(c, c == draft.look.colour, if (i == 0 && cover != null) "The cover’s colour" else "Colour $c") { picked = true; draft = draft.copy(look = draft.look.copy(colour = c)) } }
        }
        Tabs(Papers.map { it.second }, Papers.indexOfFirst { it.first == draft.look.paper }.coerceAtLeast(0), Modifier.padding(top = 10.dp)) { draft = draft.copy(look = draft.look.copy(paper = Papers[it].first)) }
    }
    Field(draft.note, { draft = draft.copy(note = it.take(200)) }, "Add a note", Modifier.padding(horizontal = Gutter).padding(top = 14.dp), singleLine = false)

    if (!more) SettingRow("More options", if (draft.kind in listOf("song", "episode")) "Starting point, your own ending, and when it stops" else "Your own ending, your name, and when it stops") { more = true }
    else Column(Modifier.padding(top = 6.dp)) {
        if (draft.kind == "song" || draft.kind == "episode") {
            val length = ((draft.tracks.firstOrNull()?.durationMs ?: 0) / 1000).toInt()
            val here = shell.player.now.value.track?.id == draft.target
            if (length > 10) Column(Modifier.padding(horizontal = Gutter)) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (draft.start == 0) "Starts at the beginning" else "Starts at ${clock(draft.start * 1000L)}", Modifier.weight(1f), style = Type.Row)
                    if (here) Text("Use where I am", Modifier.clickable(role = Role.Button) { draft = draft.copy(start = (shell.player.lyricPosition() / 1000).toInt().coerceIn(0, length - 5)) }.padding(vertical = 12.dp), Ink.Soft, style = Type.Tab)
                }
                Slide(draft.start.toFloat().coerceIn(0f, length - 5f), { draft = draft.copy(start = it.roundToInt()) }, 0f..(length - 5f), "Where the song starts")
            }
        }
        Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
            val typed = draft.slug ?: link?.slug.orEmpty()
            Field(typed, { draft = draft.copy(slug = it.lowercase().replace(' ', '-').filter { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' }.take(40).ifEmpty { null }) }, "Your own ending", keyboard = KeyboardOptions(autoCorrectEnabled = false))
            Text(if (typed.isEmpty()) "$site/s/…  Leave it empty for a random one." else "$site/s/$typed", Modifier.padding(top = 6.dp), Ink.Soft, style = Type.Small)
        }
        SettingRow("Show that it’s from you", "Your name on the picture and the page", draft.signed) { draft = draft.copy(signed = !draft.signed) }
        Text(link?.expiresAt?.takeIf { !endChanged }?.let { "Works until ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it))}" } ?: "Works for", Modifier.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 8.dp), style = Type.Row)
        Tabs(Ends.map { it.second }, Ends.indexOfFirst { it.first == draft.hours }.coerceAtLeast(0)) { draft = draft.copy(hours = Ends[it].first); endChanged = true }
    }
    when {
        draft.kind == "playlist" && !draft.target.startsWith("yt:") -> Text("Anyone with the link can see and play this playlist, and it follows your changes. Turn the link off in Settings, Your links.", Modifier.padding(horizontal = Gutter).padding(top = 14.dp), Ink.Soft, style = Type.Small)
        draft.kind == "party" -> Text("Anyone signed in to Stratos can join with this link until it stops working.", Modifier.padding(horizontal = Gutter).padding(top = 14.dp), Ink.Soft, style = Type.Small)
    }
    problem?.let { Text(it, Modifier.padding(horizontal = Gutter).padding(top = 12.dp), Ink.Needle, style = Type.Body) }

    val fine = !busy && (draft.slug == null || draft.slug!!.length >= 3 && !draft.slug!!.startsWith("-") && !draft.slug!!.endsWith("-"))
    Row(Modifier.padding(horizontal = Gutter).padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
        Action(if (busy) "One moment" else "Copy link", Modifier.weight(1f), R.drawable.ic_link, enabled = fine) { hand { context.copy(it.url); shell.graph.say("Link copied") } }
        Action("Share", Modifier.weight(1f), R.drawable.ic_share, primary = false, enabled = fine) {
            hand { ready ->
                val send = Intent(Intent.ACTION_SEND)
                if (shape == Shape.Link) send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, ready.url)
                else {
                    val file = lend(context, bytes(ready), name)
                    send.setType("image/png").putExtra(Intent.EXTRA_STREAM, file).putExtra(Intent.EXTRA_TEXT, ready.url).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).clipData = ClipData.newRawUri(null, file)
                }
                context.startActivity(Intent.createChooser(send, null))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(top = 16.dp), Arrangement.SpaceBetween) {
        val ref = when (draft.kind) { "song" -> "track"; "album" -> "album"; "playlist" -> if (draft.target.startsWith("yt:")) "album" else null; else -> null }
        if (ref != null) Small("Friend", R.drawable.ic_send, fine) { shell.sheet = Sheet.Send(MusicRef(ref, draft.target, draft.title, draft.subtitle.takeIf { draft.kind == "song" })) }
        Small("Copy picture", R.drawable.ic_image, fine) { hand { ready ->
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(context.contentResolver, name, lend(context, bytes(ready), name)))
            shell.graph.say("Picture copied")
        } }
        Small("Save picture", R.drawable.ic_download, fine) { hand { ready ->
            val data = bytes(ready)
            if (Build.VERSION.SDK_INT >= 29) { keep(context, data, name); shell.graph.say("Saved in Pictures, Stratos") } else { waiting = data; saver.launch(name) }
        } }
        if (draft.kind !in listOf("profile", "party")) Small("Embed", R.drawable.ic_code, fine) { hand { context.copy(embed(it)); shell.graph.say("Player code copied. Paste it into a web page.") } }
    }
    link?.takeIf { made != null }?.let { old ->
        var sure by remember { mutableStateOf(false) }
        Action(if (sure) "Tap again to turn it off" else "Turn off this link", Modifier.padding(horizontal = Gutter).padding(top = 18.dp).fillMaxWidth(), R.drawable.ic_delete, primary = false, enabled = !busy) {
            if (!sure) sure = true else { shell.sheet = null; shell.act("Link turned off") { shell.cloud.deleteLink(old.slug); shell.reload("links") } }
        }
    }
}

private fun embed(link: MadeLink): String {
    val title = link.title.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    val high = if (link.kind == "song" || link.kind == "episode") 200 else 420
    return """<iframe src="${BuildConfig.SITE_URL}/embed/s/${link.slug}" width="100%" height="$high" style="border:0;border-radius:8px" title="$title on Stratos" allow="autoplay; encrypted-media; picture-in-picture; clipboard-write" loading="lazy" allowfullscreen></iframe>"""
}

/** Puts a picture where other apps can be given it, and clears away earlier ones. */
private suspend fun lend(context: Context, data: ByteArray, name: String) = withContext(Dispatchers.IO) {
    val folder = File(context.cacheDir, "shared").apply { mkdirs() }
    folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
    val file = File(folder, name).apply { writeBytes(data) }
    FileProvider.getUriForFile(context, "${context.packageName}.shared", file)
}

private suspend fun keep(context: Context, data: ByteArray, name: String) = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < 29) return@withContext
    val about = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Stratos"); put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val store = context.contentResolver
    val at = store.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, about) ?: error("This phone wouldn't save the picture")
    try {
        (store.openOutputStream(at) ?: error("This phone wouldn't save the picture")).use { it.write(data) }
        store.update(at, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { store.delete(at, null, null); throw e }
}

@Composable
private fun Dab(colour: String, on: Boolean, label: String, onClick: () -> Unit) = Canvas(
    Modifier.size(48.dp).selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label },
) {
    val ink = Color(android.graphics.Color.parseColor(colour))
    drawCircle(ink, if (on) 12.dp.toPx() else 15.dp.toPx())
    drawCircle(if (on) Ink.Text else Ink.Line, if (on) 17.dp.toPx() else 15.dp.toPx(), style = Stroke((if (on) 2.2.dp else 1.dp).toPx()))
}

@Composable
private fun Small(label: String, icon: Int, enabled: Boolean, onClick: () -> Unit) = Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    IconKey(icon, label, size = 50.dp, enabled = enabled, onClick = onClick)
    Text(label, Modifier.padding(top = 7.dp), Ink.Soft, style = Type.Nav, maxLines = 1)
}

/** The links someone made, and how each is doing. */
@Composable
fun LinksScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val load = load("links", 15_000) { shell.cloud.links() }
    Page("Your links", padding) {
        title("Your links", "Tap one to change how it looks, or to turn it off.")
        if (load is Load.Busy) item { RowPlaceholders() }
        if (load is Load.Failed) item { Notice("Couldn't load your links", load.message, action = "Try again") { shell.reload("links") } }
        val links = load.value ?: return@Page
        if (links.isEmpty()) item { Notice("You haven't shared anything yet", "Open the menu of a song, album, artist or playlist and choose Share.") }
        items(links.size, { links[it].slug }) { i ->
            val l = links[i]
            val ended = l.expiresAt != null && l.expiresAt < System.currentTimeMillis()
            ListRow(l.title, "/s/${l.slug}", if (ended) "Ended" else if (l.plays > 0) "${count(l.views, "visit")}, ${count(l.plays, "play")}" else count(l.views, "visit"), { shell.sheet = Sheet.Share(l.draft(), l) }, if (i == 0) Modifier.padding(top = 14.dp) else Modifier) {
                if (l.kind == "profile") Initial(l.title, it) else Thumb(l.art, it)
            }
        }
    }
}
/** The server keeps what a link leads to, so only its look and its words are sent when it changes. */
private fun MadeLink.draft() = LinkDraft(kind, target, title, subtitle, art, look = look, note = note, start = start, signed = signed)

/** What somebody sent: what it is, what they wrote, and a way to play it. */
@Composable
fun LinkScreen(slug: String, padding: PaddingValues) {
    val shell = LocalShell.current
    val key = "link:$slug"
    val load = load(key, 60_000) { shell.cloud.openLink(slug) }
    val link = load.value
    val now = shell.player.now.watch(shell.player.now.value)
    var joining by remember { mutableStateOf(false) }
    val page = link?.let(::pageOf)
    // With nothing written on it, a link is just a way to the thing itself.
    LaunchedEffect(link) { if (link != null && link.note.isBlank() && page != null) { shell.nav.popBackStack(); shell.go(page) } }
    Page(link?.title.orEmpty(), padding, { if (link != null && link.kind != "party") IconKey(R.drawable.ic_share, "Share") { shell.sheet = Sheet.Share(LinkDraft(link.kind, link.target, link.title, link.subtitle, link.art, link.tracks)) } }) {
        if (load is Load.Busy) item { RowPlaceholders(6) }
        if (load is Load.Failed) item { Notice("This link doesn't open", load.message, action = "Try again") { shell.reload(key) } }
        if (link == null || link.note.isBlank() && page != null) return@Page
        val tracks = link.tracks.map { it.track() }
        item("header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter)) {
                when (link.kind) {
                    "profile" -> Initial(link.title, Modifier.size(150.dp), big = true)
                    "playlist" -> MiniDisc(link.target, link.title, null, link.tracks.mapNotNull { it.art }.distinct().take(4), Modifier.width(262.dp), big = true)
                    "party" -> Unit
                    else -> JewelCase(link.art, Modifier.width(262.dp))
                }
                Text(link.title, Modifier.padding(top = 18.dp), style = Type.Title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (link.subtitle.isNotBlank()) Text(link.subtitle, Modifier.padding(top = 3.dp), Ink.Soft, style = Type.Row)
                if (link.note.isNotBlank()) Glass(Modifier.padding(top = 16.dp).fillMaxWidth(), Corner.Key) { Text(link.note, Modifier.padding(16.dp), Ink.Glow, style = Type.Row) }
                link.by?.let { by -> Text("From ${by.name}", Modifier.clickable { shell.go(PersonRoute(by.handle)) }.padding(vertical = 12.dp), Ink.Soft, style = Type.Tab) }
                if (link.kind == "party") Action(if (joining) "Joining" else "Join", Modifier.padding(top = 18.dp).fillMaxWidth(), enabled = !joining) {
                    joining = true
                    shell.scope.launchCatching({ joining = false; shell.graph.say(explain(it)) }) { val room = shell.cloud.joinByLink(slug); shell.nav.popBackStack(); shell.go(RoomsRoute(room)) }
                }
                if (page != null) Action("Open ${noun(link.kind)}", Modifier.padding(top = 14.dp).fillMaxWidth(), primary = tracks.isEmpty()) { shell.go(page) }
            }
            if (tracks.isNotEmpty()) PlayBar(tracks, if (link.start > 0) "Starts at ${clock(link.start * 1000L)}" else summary(tracks), startMs = link.start * 1000L) { shell.scope.launchCatching({}) { shell.cloud.linkPlayed(slug) } }
            if (link.kind == "playlist") SettingRow("Save a copy", "Keep these songs as your own playlist", icon = R.drawable.ic_playlist_add) { shell.act("Copied to your library") { shell.library.createPlaylist(link.title, tracks) } }
        }
        items(tracks.size, { "${tracks[it].id} $it" }) { i -> TrackRow(tracks[i], playing = now.track?.id == tracks[i].id, onMore = { shell.sheet = Sheet.TrackMenu(tracks[i]) }) { shell.player.play(tracks, i) } }
        if (link.count > tracks.size && tracks.isNotEmpty()) item { Text("${count(link.count - tracks.size, "more song")} can't be played from here", Modifier.padding(Gutter), Ink.Faint, style = Type.Small) }
    }
}

/** The page in the app for what a link leads to. Songs and playlists are shown on the link's own page. */
private fun pageOf(link: OpenedLink): Any? = when (link.kind) {
    "album" -> AlbumRoute(link.target)
    "artist" -> ArtistRoute(link.target)
    "show" -> ShowRoute(link.target, link.title)
    "profile" -> PersonRoute(link.target)
    "playlist" -> if (link.target.startsWith("yt:")) AlbumRoute(link.target) else null
    else -> null
}

/** Opens a shared song by its address, where nobody made a link with words on it. */
internal fun Shell.openSong(id: String) = act {
    val (track) = catalog.resolve("https://music.youtube.com/watch?v=" + id.removePrefix("yt:"))
    player.play(listOf(track)); playerOpen = true
}

@Composable
internal fun ShareKey(draft: () -> LinkDraft) {
    val shell = LocalShell.current
    if (shell.cloud.session.watch(shell.cloud.session.value) != null) IconKey(R.drawable.ic_share, "Share") { shell.sheet = Sheet.Share(draft()) }
}
internal fun Shell.share(list: app.stratos.data.PlaylistCard) = act {
    sheet = Sheet.Share(Shareable.playlist(list.id, list.name, library.playlistTracksNow(list.id)))
}
