package app.stratos

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.stratos.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private val incoming = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        StratosApp.graph.player.connect()
        if (savedInstanceState == null) incoming.value = intent
        setContent { StratosTheme { App(incoming) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = intent
    }

    override fun onStart() {
        super.onStart()
        StratosApp.graph.cloud.requestSync(500)
    }

    companion object { const val OPEN_PLAYER = "open_player" }
}

private data class Tab(val label: String, val route: Any, val icon: Int, val filled: Int)
private val tabs = listOf(
    Tab("Home", HomeRoute, R.drawable.ic_home, R.drawable.ic_home_fill),
    Tab("Search", SearchRoute, R.drawable.ic_search, R.drawable.ic_search),
    Tab("Library", LibraryRoute, R.drawable.ic_library_music, R.drawable.ic_library_music_fill),
    Tab("Profile", ProfileRoute, R.drawable.ic_person, R.drawable.ic_person_fill),
)

@Composable
private fun App(incoming: MutableStateFlow<Intent?>) {
    val graph = StratosApp.graph
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) scope.launchCatching({ graph.say(explain(it)) }) {
            var done = 0
            files.forEach { file -> if (runCatching { graph.library.importFile(file) }.isSuccess) done++ }
            graph.say(if (done == files.size) "Imported ${count(done, "song")}" else "Imported $done of ${files.size}. The rest couldn't be read.")
        }
    }
    val shell = remember { Shell(graph, nav, scope) { picker.launch(arrayOf("audio/*", "application/ogg")) } }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val now = graph.player.now.watch(graph.player.now.value)

    // Asked when music first plays, because that's when lock-screen controls start to matter.
    LaunchedEffect(now.playing) { if (now.playing && Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }

    val intent = incoming.watch(null)
    LaunchedEffect(intent) {
        val i = intent ?: return@LaunchedEffect
        incoming.value = null
        when {
            i.getBooleanExtra(MainActivity.OPEN_PLAYER, false) -> shell.playerOpen = true
            i.action == Intent.ACTION_SEND -> Regex("""https://\S+""").find(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty())?.let { shell.sheet = Sheet.Link(it.value) }
            i.action == Intent.ACTION_VIEW -> i.data?.lastPathSegment?.let { shell.go(SharedRoute(it)) }
        }
    }

    CompositionLocalProvider(LocalShell provides shell) {
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            val insets = WindowInsets.safeDrawing.asPaddingValues()
            val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Column(Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.safeDrawing)) {
                Screens(shell, PaddingValues(top = insets.calculateTopPadding()), Modifier.weight(1f))
                // Typing needs the room, so the strip and tabs step aside for the keyboard.
                if (typing) Box(Modifier.padding(bottom = insets.calculateBottomPadding()))
                else Column(Modifier.padding(bottom = insets.calculateBottomPadding())) { MiniPlayer(); NavBar(shell) }
            }
            AnimatedVisibility(shell.playerOpen, enter = slideInVertically(tween(260)) { it }, exit = slideOutVertically(tween(220)) { it }) { PlayerScreen() }
            Sheets()
            Messages(Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Screens(shell: Shell, padding: PaddingValues, modifier: Modifier) = NavHost(
    shell.nav, HomeRoute, modifier, enterTransition = { fadeIn(tween(160)) }, exitTransition = { fadeOut(tween(100)) },
) {
    composable<HomeRoute> { HomeScreen(padding) }
    composable<SearchRoute> { SearchScreen(padding) }
    composable<LibraryRoute> { LibraryScreen(padding) }
    composable<ProfileRoute> { ProfileScreen(padding) }
    composable<SettingsRoute> { SettingsScreen(padding) }
    composable<HistoryRoute> { HistoryScreen(padding) }
    composable<AuthRoute> { AuthScreen(it.toRoute<AuthRoute>().create, padding) }
    composable<AlbumRoute> { AlbumScreen(it.toRoute<AlbumRoute>().id, padding) }
    composable<ArtistRoute> { ArtistScreen(it.toRoute<ArtistRoute>().id, padding) }
    composable<PlaylistRoute> { PlaylistScreen(it.toRoute<PlaylistRoute>().id, padding) }
    composable<SharedRoute> { SharedScreen(it.toRoute<SharedRoute>().id, padding) }
    composable<PersonRoute> { PersonScreen(it.toRoute<PersonRoute>().handle, padding) }
    composable<PeopleRoute> { val r = it.toRoute<PeopleRoute>(); PeopleScreen(r.handle, r.kind, padding) }
    composable<ChartRoute> { ChartScreen(it.toRoute<ChartRoute>().genre, padding) }
}

@Composable
private fun NavBar(shell: Shell) {
    val entry by shell.nav.currentBackStackEntryAsState()
    // A page opened from a tab keeps that tab lit.
    var current by remember { mutableStateOf(0) }
    tabs.indexOfFirst { tab -> entry?.destination?.hasRoute(tab.route::class) == true }.let { if (it >= 0) current = it }
    Row(Modifier.fillMaxWidth().background(Ink.Black)) {
        tabs.forEachIndexed { i, tab ->
            val on = i == current
            Column(
                Modifier.weight(1f).selectable(on, role = Role.Tab) {
                    shell.nav.navigate(tab.route) {
                        popUpTo(HomeRoute) { saveState = !on }
                        launchSingleTop = true
                        restoreState = !on
                    }
                }.heightIn(min = 60.dp).padding(top = 9.dp, bottom = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Glyph(if (on) tab.filled else tab.icon, tint = if (on) Ink.White else Ink.Soft, size = 25.dp)
                Text(tab.label, Modifier.padding(top = 3.dp), if (on) Ink.White else Ink.Soft, style = Type.Nav)
            }
        }
    }
}

@Composable
private fun Messages(modifier: Modifier) {
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { StratosApp.graph.messages.collectLatest { message = it; delay(3200); message = null } }
    AnimatedVisibility(message != null, modifier.navigationBarsPadding().padding(bottom = 134.dp, start = Gutter, end = Gutter), enter = fadeIn(), exit = fadeOut()) {
        // Keeps the text in place while it fades out.
        var shown by remember { mutableStateOf("") }
        message?.let { shown = it }
        Text(shown, Modifier.fillMaxWidth().background(Ink.White).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Ink.Black, style = Type.Row)
    }
}
