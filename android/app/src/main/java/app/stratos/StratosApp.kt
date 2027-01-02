package app.stratos

import app.stratos.play.CastQueue
import android.app.Application
import androidx.room.Room
import app.stratos.cloud.Cloud
import app.stratos.data.Downloads
import app.stratos.data.Library
import app.stratos.data.Prefs
import app.stratos.data.StratosDb
import app.stratos.data.Track
import app.stratos.data.Updates
import app.stratos.play.PlayerController
import app.stratos.play.NetworkOutput
import app.stratos.source.Catalog
import app.stratos.source.Http
import app.stratos.source.LyricsSource
import app.stratos.source.MetadataSource
import app.stratos.source.Mirrors
import app.stratos.source.CoverArt
import app.stratos.source.MovingCovers
import app.stratos.source.SharpCovers
import coil3.ImageLoader
import coil3.SingletonImageLoader
import app.stratos.play.filmCache as openFilms
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Something to tell the person, with an optional way to take it back. */
class Message(val text: String, val action: String? = null, val run: (() -> Unit)? = null)

/** The app's long-lived objects, created once and shared by the screens and the playback service. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val messages = MutableSharedFlow<Message>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    fun say(message: String, action: String? = null, run: (() -> Unit)? = null) { messages.tryEmit(Message(message, action, run)) }

    val prefs = Prefs(app).also { Http.networkPaused(it.settings.value.offlineMode) }
    private val db = Room.databaseBuilder(app, StratosDb::class.java, "stratos.db").addMigrations(*StratosDb.MIGRATIONS).build()
    val library: Library = Library(app, db, scope, { it !in prefs.settings.value.frozenAlbums }) { cloud.requestSync() }
    val cloud: Cloud = Cloud(prefs, { library }, db, scope, { player.halt() }) { say(it) }
    /** Stratos is used signed in. Builds without a server have no accounts to ask for. */
    val needsAccount get() = cloud.available && prefs.session.value == null
    val catalog = Catalog(library, prefs.privacy)
    val lyrics = LyricsSource(library.dao, prefs.privacy) { prefs.betterLyricsKey }
    val metadata = MetadataSource()
    val films = MovingCovers(java.io.File(app.cacheDir, "films-known"))
    internal val filmCache by lazy { openFilms(app) }
    val downloads = Downloads(app, library, prefs)
    internal val castQueue by lazy { CastQueue(this) }
    internal val output = NetworkOutput(app,library,prefs,scope)
    val updates = Updates(app, scope)
    val player = PlayerController(app, scope, library, prefs) { say(it) }
    private val autoTried = ConcurrentHashMap.newKeySet<String>()

    init {
        scope.launch {
            prefs.settings.map { Triple(it.songGroups,it.collections,it.bookmarks) }
                .distinctUntilChanged().drop(1).collect {
                    if(prefs.autoPlayback.value && !prefs.privacy.active) cloud.requestSync()
                }
        }
        // YouTube songs arrive with only an upload title and channel name. Once one starts playing,
        // look up its details quietly so the player and the library show the proper artist and cover.
        scope.launch {
            var last: String? = null
            player.now.collect { state ->
                val track = state.track ?: return@collect
                if (prefs.settings.value.offlineMode || prefs.privacy.active || !state.playing || track.id == last || !prefs.settings.value.metadata) return@collect
                last = track.id
                if (!track.isEpisode && track.enrichedAt == 0L && track.id.startsWith("yt:")) autoEnrich(track)
            }
        }
    }

    fun setOffline(enabled: Boolean) {
        if (enabled) player.stopStreaming()
        Http.networkPaused(enabled)
        prefs.update { it.copy(offlineMode = enabled) }
        if (!enabled) cloud.requestSync(0)
    }

    private suspend fun autoEnrich(track: Track) {
        if (!autoTried.add(track.id)) return
        try {
            val generation = prefs.privacy.session.value.generation
            val enriched = metadata.enrich(track)
            if (!prefs.privacy.canRecord(generation)) return
            if (enriched != track) {
                library.updateTrack(enriched)
                player.updateTrack(enriched)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Background lookup: offline or busy databases stay quiet; Song info can try again.
        }
    }
}

class StratosApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
    }

    private val images by lazy {
        Http.client.newBuilder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).addInterceptor(Mirrors()).build()
    }

    override fun newImageLoader(context: coil3.PlatformContext) = ImageLoader.Builder(context)
        .components {
            add(SharpCovers {
                val saving = graph.prefs.settings.value.smallCovers && getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true
                if (saving) CoverArt.SIZES.first() else CoverArt.SIZES.last()
            })
            add(OkHttpNetworkFetcherFactory(callFactory = { images }))
        }
        .crossfade(180)
        .build()

    companion object { lateinit var graph: Graph private set }
}
