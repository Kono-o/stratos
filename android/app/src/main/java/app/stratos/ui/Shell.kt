package app.stratos.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import app.stratos.Graph
import app.stratos.data.Album
import app.stratos.data.Track
import app.stratos.source.SearchResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object SearchRoute
@Serializable object LibraryRoute
@Serializable object ProfileRoute
@Serializable object SettingsRoute
@Serializable data class ShowRoute(val id:String,val name:String)
@Serializable object ReleasesRoute
@Serializable data class RoomsRoute(val room: String = "")
@Serializable data class LinkRoute(val slug: String)
@Serializable object LinksRoute
@Serializable object HomeChoiceRoute
@Serializable object HistoryRoute
@Serializable data class ListeningRoute(val discover: Boolean = false)
@Serializable object LookRoute
@Serializable object SoundRoute
@Serializable object SourcesRoute
@Serializable object StorageRoute
@Serializable object AccountRoute
@Serializable data object InboxRoute
@Serializable data class ChatRoute(val handle: String)
@Serializable data class AlbumRoute(val id: String)
@Serializable data class ArtistRoute(val id: String)
@Serializable data class PlaylistRoute(val id: String)
@Serializable data class SharedRoute(val id: String)
@Serializable data class PersonRoute(val handle: String)
@Serializable data class PeopleRoute(val handle: String, val kind: String)
@Serializable data class ChartRoute(val genre: String = "")

sealed interface Load<out T> {
    data object Busy : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}
val <T> Load<T>.value: T? get() = (this as? Load.Ready<T>)?.value

sealed interface Sheet {
    /** [playlist] and [index] are set when the track was opened from a playlist the user can edit. */
    data class TrackMenu(val track: Track, val playlist: String? = null, val index: Int = -1, val inheritedIn: String? = null, val fromHistory: Boolean = false) : Sheet
    /** Extra details for one song: genres, release date, credits, identifiers and lyrics. */
    data class Info(val track: Track) : Sheet
    /** What can be done with something kept in the library, from wherever it's shown. */
    data class PlaylistMenu(val list: app.stratos.data.PlaylistCard) : Sheet
    data class AlbumMenu(val album: Album) : Sheet
    data class ArtistMenu(val artist: app.stratos.data.Artist) : Sheet
    data class Share(val draft: app.stratos.cloud.LinkDraft, val made: app.stratos.cloud.MadeLink? = null) : Sheet
    /** Makes a recovery code. [welcome] when the account was made a moment ago. */
    data class Recovery(val welcome: Boolean = false) : Sheet
    data object Rename : Sheet
    data object Password : Sheet
    data object EditProfile : Sheet
    data class AddTo(val tracks: List<Track>) : Sheet
    data class NewPlaylist(val tracks: List<Track> = emptyList()) : Sheet
    data class CollectionOptions(val id: String) : Sheet
    data class SmartPlaylist(val id: String) : Sheet
    data class PlaylistLinks(val id: String) : Sheet
    data class EditPlaylist(val id: String) : Sheet
    data class Send(val attachment: app.stratos.cloud.MusicRef?) : Sheet
    data class LinkSongs(val track: Track) : Sheet
    data class EditTags(val track: Track) : Sheet
    data object AddMusic : Sheet
    data class Link(val address: String = "") : Sheet
    data object Sleep : Sheet
}

/** The bottom tabs, in order. */
val tabRoutes = listOf(HomeRoute, SearchRoute, LibraryRoute, ProfileRoute)

enum class Panel { None, Lyrics, Queue, Eq }

/** State that outlives any one screen: what's open, what was loaded, and the current search. */
class Shell(val graph: Graph, val nav: NavHostController, val scope: CoroutineScope, private val pickFiles: () -> Unit) {
    fun importFiles() { sheet = null; pickFiles() }
    var sheet by mutableStateOf<Sheet?>(null)
    var playSelection: (() -> Unit)? = null
    var playerOpen by mutableStateOf(false)
    /** How far up the player is: 0 is away, 1 is open. It follows a finger, then [playerOpen]. */
    val deck = Animatable(0f)
    /** Height the player travels, for turning a drag into a distance. */
    var tall = 1f
    var panel by mutableStateOf(Panel.None)
    var query by mutableStateOf("")
    var results by mutableStateOf<SearchResults?>(null)
    var searchTab by mutableIntStateOf(0)
    var libraryTab by mutableIntStateOf(0)
    var libraryGrid by mutableStateOf(false)

    val player get() = graph.player
    val library get() = graph.library
    val cloud get() = graph.cloud
    val catalog get() = graph.catalog

    fun setPrivate(active: Boolean) {
        player.forgetQueues()
        graph.prefs.privacy.set(active)
        query = ""
        results = null
        graph.say(if (active) "Incognito on" else "History resumed")
    }

    fun go(route: Any) {
        playerOpen = false
        if (route in tabRoutes) openTab(route, restore = false) else nav.navigate(route) { launchSingleTop = true }
    }

    /** Home is always the bottom of the stack. Every other tab sits on it, and keeps its own pages while you're elsewhere. */
    fun openTab(route: Any, restore: Boolean = true) {
        playerOpen = false
        if (route == HomeRoute) nav.navigate(route) { popUpTo(HomeRoute) { saveState = true }; launchSingleTop = true }
        else nav.navigate(route) { popUpTo(HomeRoute) { saveState = true }; launchSingleTop = true; restoreState = restore }
    }

    /** Opens an address that belongs to Stratos. False when it isn't one. */
    fun visit(address: String): Boolean {
        when (val to = app.stratos.cloud.Address.of(address) ?: return false) {
            is app.stratos.cloud.Address.Link -> go(LinkRoute(to.slug))
            is app.stratos.cloud.Address.Song -> openSong(to.id)
            is app.stratos.cloud.Address.Person -> go(PersonRoute(to.handle))
            // One of their own opens as their own, with everything they can do to it.
            is app.stratos.cloud.Address.Playlist -> act { go(if (library.hasPlaylist(to.id)) PlaylistRoute(to.id) else SharedRoute(to.id)) }
        }
        return true
    }

    fun deletePlaylist(id: String) {
        sheet = null
        if (nav.currentBackStackEntry?.takeIf { it.destination.hasRoute(PlaylistRoute::class) }?.toRoute<PlaylistRoute>()?.id == id) nav.popBackStack()
        act {
            val old = library.deletePlaylist(id) ?: return@act
            graph.say("Deleted ${old.name}", "Undo") { act { library.restorePlaylist(old) } }
        }
    }
    fun keep(album: Album, on: Boolean) = act {
        library.setSaved(album, on)
        if (on) graph.say("Added to your library") else graph.say("Removed from your library", "Undo") { act { library.setSaved(album, true) } }
    }
    fun keep(artist: app.stratos.data.Artist, on: Boolean) = act {
        library.setSaved(artist, on)
        if (!on) graph.say("Stopped following ${artist.name}", "Undo") { act { library.setSaved(artist, true) } }
    }

    private var facing: kotlinx.coroutines.Job? = null
    /** The face the server has, while another is being tried on. */
    private var faceBefore: String? = null
    /** Shows a pattern at once and saves it once the tapping stops. If that fails, the old one comes back. */
    fun wear(face: String) {
        val session = cloud.session.value ?: return
        val before = faceBefore ?: session.face.also { faceBefore = it }
        graph.prefs.setSession(session.copy(face = face))
        facing?.cancel()
        facing = graph.scope.launch {
            kotlinx.coroutines.delay(700)
            try { cloud.saveFace(face); faceBefore = null }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                faceBefore = null
                cloud.session.value?.takeIf { it.token == session.token && it.face == face }?.let { graph.prefs.setSession(it.copy(face = before)) }
                graph.say(explain(e))
            }
        }
    }

    fun pull(by: Float) { scope.launch { deck.snapTo((deck.value + by / tall).coerceIn(0f, 1f)) } }
    /** Lets go of the player: a flick decides, otherwise whichever end is nearer. [speed] is upwards, in pixels a second. */
    fun settle(speed: Float) {
        val open = if (kotlin.math.abs(speed) > 900) speed > 0 else deck.value > .5f
        playerOpen = open
        scope.launch { deck.animateTo(if (open) 1f else 0f, spring(.9f, 380f), speed / tall) }
    }

    /** The cover that was tapped. It travels to the page it opens. */
    var lifted by mutableStateOf<String?>(null)
    /** What's already known about the album being opened, so its page isn't empty while it loads. */
    var peek: Album? = null
    fun open(album: Album, from: String? = null) { lifted = from; peek = album; go(AlbumRoute(album.id)) }


    /** Runs a user action and reports a failure in plain words. */
    fun act(done: String? = null, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            done?.let(graph::say)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            graph.say(explain(e))
        }
    }

    fun save(tracks: List<Track>) = act {
        val n = graph.downloads.save(tracks)
        if (n > 0 && graph.downloads.waitsForWifi) return@act graph.say("Saves ${if (n == 1) "this song" else "$n songs"} once you're on Wi-Fi", "Use data now") {
            act { graph.downloads.save(tracks, anyNetwork = true); graph.say("Saving now") }
        }
        graph.say(
            when {
                n == 0 && tracks.any { it.canSave } -> "Already saved"
                n == 0 -> "The source only allows streaming"
                n < tracks.count { !it.isLocal } -> "Saving $n of ${tracks.size}. The rest are streaming only or already saved."
                n == 1 -> "Saving ${tracks.first { it.canSave }.title}"
                else -> "Saving $n songs"
            },
        )
    }

    // The pages visited most recently. Without a limit, a long session would keep every album it ever opened.
    private val loads = object : LinkedHashMap<String, Slot>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Slot>) = size > 80
    }
    class Slot { var state by mutableStateOf<Load<Any>>(Load.Busy); var at = 0L; var attempt by mutableIntStateOf(0) }
    fun slot(key: String) = loads.getOrPut(key) { Slot() }
    fun reload(key: String) { slot(key).apply { state = Load.Busy; at = 0; attempt++ } }
}

/** Lets a cover travel between the page it was tapped on and the one it opens. */
class Stage(val shared: SharedTransitionScope, val visible: AnimatedVisibilityScope)
val LocalStage = compositionLocalOf<Stage?> { null }

@Composable
fun Modifier.travels(token: String?): Modifier {
    val stage = LocalStage.current
    if (stage == null || token == null) return this
    return with(stage.shared) { this@travels.sharedElement(rememberSharedContentState(token), stage.visible, boundsTransform = { _, _ -> spring(.82f, 340f) }) }
}

val LocalShell = staticCompositionLocalOf<Shell> { error("No shell") }

/** Loads once and keeps the result, so going back to a page shows it instantly at the same scroll position. */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T : Any> load(key: String, freshMs: Long = 30 * 60_000L, block: suspend () -> T): Load<T> {
    val slot = LocalShell.current.slot(key)
    LaunchedEffect(slot, slot.attempt) {
        if (slot.state is Load.Ready && System.currentTimeMillis() - slot.at < freshMs) return@LaunchedEffect
        val next = try {
            Load.Ready(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(explain(e))
        }
        // A failed refresh shouldn't replace something that's already on screen.
        if (next is Load.Ready || slot.state !is Load.Ready) slot.state = next
        if (next is Load.Ready) slot.at = System.currentTimeMillis()
    }
    return slot.state as Load<T>
}

@Composable
fun <T> Flow<T>.watch(initial: T): T {
    val flow = remember { this }
    // A flow that already has an answer shows it from the first frame. Nothing is collected while the app is out of sight.
    @Suppress("UNCHECKED_CAST")
    val value by flow.collectAsStateWithLifecycle(if (flow is StateFlow<*>) flow.value as T else initial)
    return value
}

fun explain(e: Throwable): String = when (e) {
    is app.stratos.source.HttpError -> e.message ?: "The server couldn't finish that"
    is java.net.UnknownHostException, is java.net.ConnectException -> "You're offline, or the server can't be reached"
    is java.net.SocketTimeoutException -> "That took too long. Try again."
    is java.net.SocketException, is javax.net.ssl.SSLException, is java.io.EOFException, is java.net.ProtocolException -> "The connection dropped. Try again."
    else -> e.message?.takeIf { it.length < 160 } ?: "Something went wrong. Try again."
}

/** For forms that show their own error beside the field instead of a passing message. */
fun CoroutineScope.launchCatching(onError: (Throwable) -> Unit, block: suspend () -> Unit) = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
    }
}
