package app.stratos

import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.clickable
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.stratos.ui.*
import kotlin.reflect.KClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

class MainActivity : FragmentActivity() {
    private val incoming = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        StratosApp.graph.player.connect()
        // Reopening from Recents replays the last link or share, which was already dealt with.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) incoming.value = intent
        setContent { StratosTheme { App(incoming) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = intent
    }

    override fun onStart() {
        super.onStart()
        StratosApp.graph.player.connect()
        StratosApp.graph.updates.checkOnStart()
        StratosApp.graph.cloud.requestSync(500)
    }

    companion object { const val OPEN_PLAYER = "open_player" }
}

private data class Tab(val label: String, val route: Any, val icon: Int)
private val tabs = listOf(
    Tab("Home", HomeRoute, R.drawable.ic_home),
    Tab("Search", SearchRoute, R.drawable.ic_search),
    Tab("Library", LibraryRoute, R.drawable.ic_library_music),
    Tab("Profile", ProfileRoute, R.drawable.ic_person),
)

@Composable
private fun App(incoming: MutableStateFlow<Intent?>) {
    val graph = StratosApp.graph
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        // Copying can take a while, and shouldn't stop because this screen went away.
        if (files.isNotEmpty()) graph.scope.launchCatching({ graph.say(explain(it)) }) {
            var done = 0
            files.forEach { file -> if (app.stratos.source.attempt { graph.library.importFile(file) } != null) done++ }
            graph.say(if (done == files.size) "Imported ${count(done, "song")}" else "Imported $done of ${files.size}. The rest couldn't be read.")
        }
    }
    val shell = remember { Shell(graph, nav, scope) { picker.launch(arrayOf("audio/*", "application/ogg")) } }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val now = graph.player.now.watch(graph.player.now.value)

    // Asked when music first plays, because that's when lock-screen controls start to matter.
    val context = LocalContext.current
    LaunchedEffect(now.playing) {
        if (now.playing && Build.VERSION.SDK_INT >= 33 && !graph.prefs.askedNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            graph.prefs.askedNotifications = true
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val welcomed = graph.prefs.settings.watch(graph.prefs.settings.value).welcomed
    val locked = graph.cloud.session.watch(graph.cloud.session.value) == null && graph.cloud.available
    val ready = welcomed && !locked
    // What changed about the account on other phones: its name, its picture, whether it has a recovery code.
    val token = graph.cloud.session.watch(graph.cloud.session.value)?.token
    LaunchedEffect(token) { if (token != null) app.stratos.source.attempt { graph.cloud.refreshMe() } }
    LaunchedEffect(locked) {
        if (!locked) return@LaunchedEffect
        shell.sheet = null
        shell.playerOpen = false
        // Whoever signs in next starts at Home.
        if (nav.currentDestination != null) nav.popBackStack(HomeRoute, false)
    }

    // Once for each start, and never over a link that was tapped.
    val opened = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (opened.value) return@LaunchedEffect
        opened.value = true
        val at = listOf("home", "search", "library", "profile").indexOf(graph.prefs.settings.value.startTab)
        if (at > 0 && nav.currentDestination != null && incoming.value?.action != Intent.ACTION_VIEW) shell.openTab(tabRoutes[at])
    }

    // A link that arrives first waits until there's an app to open it in.
    val intent = incoming.watch(null)
    LaunchedEffect(intent, ready) {
        val i = intent?.takeIf { ready } ?: return@LaunchedEffect
        incoming.value = null
        when {
            i.action=="app.stratos.RELEASES" -> shell.go(ReleasesRoute)
            i.getBooleanExtra(MainActivity.OPEN_PLAYER, false) -> shell.playerOpen = true
            i.action == Intent.ACTION_SEND -> {
                val link = Regex("""https://\S+""").find(i.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: "")?.value?.trimEnd('.', ',', ')', '>', '"', '\'')
                if (link == null) graph.say("That doesn't contain a link") else if (!shell.visit(link)) shell.sheet = Sheet.Link(link)
            }
            i.action == Intent.ACTION_VIEW -> if (!shell.visit(i.dataString.orEmpty())) graph.say("Stratos can't open that link")
        }
    }

    CompositionLocalProvider(LocalShell provides shell) {
        LaunchedEffect(shell.playerOpen) {
            val to = if (shell.playerOpen) 1f else 0f
            if (shell.deck.targetValue != to || !shell.deck.isRunning) shell.deck.animateTo(to, spring(.88f, 340f))
        }
        Box(Modifier.fillMaxSize().body().onSizeChanged { shell.tall = it.height.coerceAtLeast(1).toFloat() }) {
            val insets = WindowInsets.safeDrawing.asPaddingValues()
            val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            var dock by remember { mutableStateOf(150.dp) }
            val density = LocalDensity.current
            val top = insets.calculateTopPadding()
            // Pages run the full height and pass behind the dock; their padding keeps the last row reachable.
            val bottom = if (typing) insets.calculateBottomPadding() else dock + 12.dp
            // The room steps back as the player comes forward.
            Box(Modifier.fillMaxSize().graphicsLayer { val o = shell.deck.value; val s = 1f - .07f * o; scaleX = s; scaleY = s; alpha = 1f - .6f * o }
                // Covered pages shouldn't be read out.
                .then(if (shell.playerOpen || !ready) Modifier.clearAndSetSemantics { } else Modifier)) {
                Screens(shell, PaddingValues(top = top, bottom = bottom), Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.safeDrawing))
                Fade(Modifier.align(Alignment.TopCenter).height(top + 10.dp), true)
                if (!typing) {
                    Fade(Modifier.align(Alignment.BottomCenter).height(dock * .8f), false)
                    Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { dock = with(density) { it.height.toDp() } }.padding(bottom = insets.calculateBottomPadding().coerceAtLeast(10.dp))) { Controls(shell) }
                }
            }
            val deck by remember { derivedStateOf { shell.deck.value > 0f || shell.playerOpen } }
            if (deck) DeckScreen()
            Sheets()
            val active by nav.currentBackStackEntryAsState()
            if (welcomed && !typing && shell.sheet == null && active?.destination?.hasRoute(ChatRoute::class) != true) UpdateSheet()
            AnimatedVisibility(welcomed && locked, enter = fadeIn(), exit = fadeOut(tween(450)) + scaleOut(tween(450), 1.12f)) { Gate() }
            AnimatedVisibility(!welcomed, enter = fadeIn(), exit = fadeOut(tween(450)) + scaleOut(tween(450), 1.12f)) { Welcome() }
            Messages(Modifier.align(Alignment.BottomCenter).padding(bottom = (if (typing) insets.calculateBottomPadding() else dock) + 8.dp))
        }
    }
}

/** Pages dissolve into the background at the edges instead of being cut off. */
@Composable
private fun Fade(modifier: Modifier, down: Boolean) = Box(
    modifier.fillMaxWidth().drawBehind {
        val solid = if (down) Ink.skin.top else Ink.skin.bottom
        val stops = listOf(solid, solid.copy(alpha = .86f), solid.copy(alpha = 0f))
        drawRect(Brush.verticalGradient(if (down) stops else stops.reversed()))
    },
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Screens(shell: Shell, padding: PaddingValues, modifier: Modifier) = SharedTransitionLayout(modifier) {
    val shared = this
    fun tab(entry: NavBackStackEntry) = tabRoutes.indexOfFirst { entry.destination.hasRoute(it::class) }
    NavHost(
        shell.nav, HomeRoute, Modifier.fillMaxSize(),
        // Tabs slide the way the key in the dock does. Pages come forward out of the one before.
        enterTransition = { val a = tab(initialState); val b = tab(targetState); if (a >= 0 && b >= 0) fadeIn(tween(200, 40)) + slideInHorizontally(spring(.86f, 420f)) { if (b > a) it / 7 else -it / 7 } else fadeIn(tween(220, 40)) + scaleIn(spring(.86f, 380f), .93f) },
        exitTransition = { fadeOut(tween(130)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(160)) + scaleOut(tween(220), .94f) },
    ) {
        fun <T : Any> page(kind: KClass<T>, content: @Composable (NavBackStackEntry) -> Unit) = composable(kind) { entry ->
            CompositionLocalProvider(LocalStage provides Stage(shared, this)) { content(entry) }
        }
        page(HomeRoute::class) { HomeScreen(padding) }
        page(SearchRoute::class) { SearchScreen(padding) }
        page(LibraryRoute::class) { LibraryScreen(padding) }
        page(ProfileRoute::class) { ProfileScreen(padding) }
        page(SettingsRoute::class) { SettingsScreen(padding) }
        page(LookRoute::class) { LookScreen(padding) }
        page(SoundRoute::class) { SoundScreen(padding) }
        page(SourcesRoute::class) { SourcesScreen(padding) }
        page(StorageRoute::class) { StorageScreen(padding) }
        page(AccountRoute::class) { AccountScreen(padding) }
        page(HistoryRoute::class) { HistoryScreen(padding) }
        page(ShowRoute::class) { ShowScreen(it.toRoute<ShowRoute>(),padding) }
        page(ReleasesRoute::class) { ReleasesScreen(padding) }
        page(RoomsRoute::class) { RoomsScreen(padding, it.toRoute<RoomsRoute>().room) }
        page(LinkRoute::class) { LinkScreen(it.toRoute<LinkRoute>().slug, padding) }
        page(LinksRoute::class) { LinksScreen(padding) }
        page(HomeChoiceRoute::class) { HomeChoice(padding) }
        page(ListeningRoute::class) { ListeningScreen(it.toRoute<ListeningRoute>().discover, padding) }
        page(InboxRoute::class) { InboxScreen(padding) }
        page(ChatRoute::class) { ChatScreen(it.toRoute<ChatRoute>().handle, padding) }
        page(AlbumRoute::class) { AlbumScreen(it.toRoute<AlbumRoute>().id, padding) }
        page(ArtistRoute::class) { ArtistScreen(it.toRoute<ArtistRoute>().id, padding) }
        page(PlaylistRoute::class) { PlaylistScreen(it.toRoute<PlaylistRoute>().id, padding) }
        page(SharedRoute::class) { SharedScreen(it.toRoute<SharedRoute>().id, padding) }
        page(PersonRoute::class) { PersonScreen(it.toRoute<PersonRoute>().handle, padding) }
        page(PeopleRoute::class) { val r = it.toRoute<PeopleRoute>(); PeopleScreen(r.handle, r.kind, padding) }
        page(ChartRoute::class) { ChartScreen(it.toRoute<ChartRoute>().genre, padding) }
    }
}

@Composable
private fun Controls(shell: Shell) {
    val entry by shell.nav.currentBackStackEntryAsState()
    // A page opened from a tab keeps that tab lit, so look for the tab underneath it.
    val current = remember(entry) { tabRoutes.indexOfLast { runCatching { shell.nav.getBackStackEntry(it) }.isSuccess }.coerceAtLeast(0) }
    Dock(current, tabs.map { it.label to it.icon }) { i -> if (i == current) shell.nav.popBackStack(tabs[i].route, false) else shell.openTab(tabs[i].route) }
}

@Composable
internal fun Messages(modifier: Modifier) {
    var message by remember { mutableStateOf<Message?>(null) }
    // Longer messages, and ones with a choice to make, stay up longer.
    LaunchedEffect(Unit) { StratosApp.graph.messages.collectLatest { message = it; delay(maxOf(if (it.action != null) 7000L else 2600L, 1400L + it.text.length * 55L)); message = null } }
    AnimatedVisibility(message != null, modifier.padding(horizontal = 16.dp), enter = fadeIn(tween(120)) + scaleIn(spring(.6f, 500f), .85f), exit = fadeOut(tween(200)) + scaleOut(tween(200), .92f)) {
        // Keeps the text in place while it fades out.
        var shown by remember { mutableStateOf<Message?>(null) }
        message?.let { shown = it }
        val m = shown ?: return@AnimatedVisibility
        androidx.compose.foundation.layout.Row(Modifier.background(Ink.Text, RoundedCornerShape(Corner.Key)).padding(start = 18.dp, end = if (m.action == null) 18.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(m.text, Modifier.weight(1f, false).padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Body, style = Type.Tab)
            if (m.action != null) Text(m.action, Modifier.clickable(message != null) { message = null; m.run?.invoke() }.padding(14.dp), Ink.Body, style = Type.Button, textDecoration = TextDecoration.Underline, maxLines = 1)
        }
    }
}
