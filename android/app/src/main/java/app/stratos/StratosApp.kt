package app.stratos

import android.app.Application
import androidx.room.Room
import app.stratos.cloud.Cloud
import app.stratos.data.Downloads
import app.stratos.data.Library
import app.stratos.data.Prefs
import app.stratos.data.StratosDb
import app.stratos.data.Updates
import app.stratos.play.PlayerController
import app.stratos.source.Catalog
import app.stratos.source.Http
import app.stratos.source.LyricsSource
import app.stratos.source.MetadataSource
import app.stratos.source.Mirrors
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.TimeUnit

/** The app's long-lived objects, created once and shared by the screens and the playback service. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    fun say(message: String) { messages.tryEmit(message) }

    val prefs = Prefs(app)
    private val db = Room.databaseBuilder(app, StratosDb::class.java, "stratos.db").addMigrations(*StratosDb.MIGRATIONS).build()
    val library: Library = Library(app, db, scope) { cloud.requestSync() }
    val cloud: Cloud = Cloud(prefs, { library }, db, scope)
    val catalog = Catalog(library, prefs)
    val lyrics = LyricsSource(library.dao)
    val metadata = MetadataSource()
    val downloads = Downloads(app, library, prefs)
    val updates = Updates(app, scope)
    val player = PlayerController(app, scope, library, prefs, ::say)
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
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { images })) }
        .crossfade(180)
        .build()

    companion object { lateinit var graph: Graph private set }
}
