package app.stratos.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

@Serializable data class Session(val token: String, val handle: String, val name: String, val bio: String = "", val followers: Int = 0, val following: Int = 0,
    /** What draws this person's pattern, once they asked for another one than their name gives. */
    val face: String = "",
    /** Null until the server has said. */
    val hasRecoveryCode: Boolean? = null)
@Serializable data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long,
    val originalPositions: List<Int>? = null,
    val pins: Set<Int> = emptySet(),
    val offlineOnly: Boolean = false,
    val collection: String? = null,
)

@Serializable data class RuleFollow(val playlist:String,val baseline:String)

@Serializable
data class Settings(
    val followedRules:Map<String,RuleFollow> = emptyMap(),
    val shows:Map<String,String> = emptyMap(),
    val autoShows:Set<String> = emptySet(),
    val releasePlaylist:String? = null,
    val releaseAlerts:Boolean = false,
    val mutedReleases:Set<String> = emptySet(),
    val excludedReleases:Set<String> = emptySet(),
    val savedFallback:Boolean = false,
    val frozenAlbums:Set<String> = emptySet(),
    val pinnedAlbums: Set<String> = emptySet(),
    val pinnedLists: Set<String> = emptySet(),
    val downloadLimitGiB: Int = 0,
    val wifiOnly: Boolean = true,
    val offlineMode: Boolean = false,
    val collections: Map<String, CollectionPlayback> = emptyMap(),
    val lyrics: Boolean = true,
    /** Look up genres, release dates, credits and artwork from MusicBrainz and iTunes as songs play. */
    val metadata: Boolean = true,
    val lyricLibraries: List<String> = listOf("LRCLIB"),
    val searches: List<String> = emptyList(),
    /** "dark", "light" or "auto". */
    val mode: String = "dark",
    val colour: String = "crimson",
    /** Surfaces catch the light as the phone moves. */
    val tilt: Boolean = true,
    val haptics: Boolean = true,
    /** Covers that move, where an album has one: "wifi", "always" or "off". */
    val movingCovers: String = "always",
    /** They fill the player, whichever visual is chosen. */
    val filmsFill: Boolean = true,
    /** Smaller covers on mobile data. */
    val smallCovers: Boolean = false,
    /** How the last shared link looked, so the next one starts there. */
    val linkStyle: String = "case",
    val linkPaper: String = "black",
    val linkSigned: Boolean = true,
    /** Parts of Home, in the order chosen, and the ones left out. */
    val homeOrder: List<String> = emptyList(),
    val homeHidden: Set<String> = emptySet(),
    /** The tab the app opens on: "home", "search", "library" or "profile". */
    val startTab: String = "home",
    /** Keeps the screen from sleeping while the player is open and music is on. */
    val stayAwake: Boolean = false,
    val welcomed: Boolean = false,
    val welcomeStep: Int = 0,
    val detailedHistory: Boolean = true,
    val prefetchUpdates: Boolean = false,
    /** Offer new versions when the app opens. Checking by hand always works. */
    val updateNotices: Boolean = true,
    /** Genres picked when setting up. */
    val tastes: List<String> = emptyList(),
    val autoQueue:Boolean=false,
    val shufflePriority:Int=0,
    val hiddenArtists:Set<String> = emptySet(),
    val sessionBreak:Int=30,
    val hiddenPicks: List<String> = emptyList(),
    val linkedPlayback: Boolean = true,
    val songGroups: List<List<String>> = emptyList(),
    val balancedShuffle: Boolean = false,
    val bookmarks: Map<String,List<Long>> = emptyMap(),
    val podcastSpeed: Float = 1f,
    val crossfade: Int = 0,
    val skipSilence: Boolean = false,
    /** Which visual the player's screen shows. */
    val visual: Int = 0,
    val replayGain:Int=0,
    val levelAudio:Boolean=false,
    val preampDb: Int = 0,
    val balance: Int = 0,
    val mono: Boolean = false,
    val crossfeed: Int = 0,
    val readingMode:Int = 0,
    val learnMixes:Boolean = false,
    val mixChoices:Map<String,List<Int>> = emptyMap(),
    val favoriteArtists:Set<String> = emptySet(),
    val latinLyrics: Boolean = false,
    val artistSpacing: Int = 1,
    val soundProfiles: Map<String, SoundProfile> = emptyMap(),
    val tuning: Map<Int, BandTuning> = emptyMap(),
    val eqOn: Boolean = false,
    val eq: List<Float> = List(10) { 0f },
)

/** App-private storage. Backups are off, so sessions and server passwords stay on this device. */
class Prefs(context: Context) {
    val privacy = PrivateListening()
    private val store = context.getSharedPreferences("stratos", Context.MODE_PRIVATE)
    private inline fun <reified T> read(key: String): T? =
        store.getString(key, null)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

    // Keep the serialized defaults above for earlier installs that omitted unchanged fields.
    private val state = MutableStateFlow(read<Settings>("settings")?.let { if (it.eq.size == 10) it else it.copy(eq = List(10) { 0f }) } ?: Settings(mode = "light", colour = "violet", visual = -1))
    val settings: StateFlow<Settings> = state
    fun update(change: (Settings) -> Settings) {
        state.update(change)
        store.edit { putString("settings", AppJson.encodeToString(state.value)) }
    }

    private val autoState = MutableStateFlow(store.contains("playbackBase"))
    val autoPlayback: StateFlow<Boolean> = autoState
    internal var playbackBase: app.stratos.cloud.PlaybackBackup?
        get() = read("playbackBase")
        set(value) {
            store.edit { if(value==null) remove("playbackBase") else putString("playbackBase",AppJson.encodeToString(value)) }
            autoState.value=value!=null
        }

    internal var interruptedRoom:String?
        get()=store.getString("interruptedRoom",null)
        set(value) { store.edit { putString("interruptedRoom",value) } }

    internal fun draft(id:String):app.stratos.cloud.RoomDraft?=read("draft.$id")

    @Synchronized internal fun saveDraft(id:String,room:String,songs:List<String>,token:String) {
        if(session.value?.token!=token) return
        val key="draft.$id"
        val order=store.getString("draftOrder","").orEmpty().split(',').filter { it.isNotBlank() && it!=key } + key
        store.edit {
            order.dropLast(40).forEach { remove(it) }
            putString("draftOrder",order.takeLast(40).joinToString(","))
            putString(key,AppJson.encodeToString(app.stratos.cloud.RoomDraft(room,songs)))
        }
    }

    private val sessionState = MutableStateFlow(read<Session>("session"))
    val session: StateFlow<Session?> = sessionState
    @Synchronized fun setSession(value: Session?) {
        if(value==null) store.edit {
            remove("interruptedRoom")
            store.getString("draftOrder",null)?.split(',')?.forEach { remove(it) }
            remove("draftOrder")
        }
        if(value==null) { keptOwner=null; playbackBase=null; update { it.copy(releasePlaylist=null,followedRules=emptyMap(),mutedReleases=emptySet(),excludedReleases=emptySet()) } }
        sessionState.value = value
        store.edit { if (value == null) remove("session") else putString("session", AppJson.encodeToString(value)) }
    }

    /** Whose library stayed on this phone after signing out. It goes on as before, and joins up again when they sign back in. */
    var keptOwner: String?
        get() = store.getString("keptOwner", null)
        set(value) = store.edit { if (value == null) remove("keptOwner") else putString("keptOwner", value) }

    /** Ends the sign-in and nothing else. */
    @Synchronized fun endSession() {
        keptOwner = sessionState.value?.handle ?: return
        store.edit { remove("session"); remove("interruptedRoom") }
        sessionState.value = null
    }

    /** Asked once. After that it's up to the person, in the phone's settings. */
    var askedNotifications: Boolean
        get() = store.getBoolean("askedNotifications", false)
        set(value) = store.edit { putBoolean("askedNotifications", value) }

    var betterLyricsKey: String
        get() = store.getString("betterLyricsKey", null).orEmpty()
        set(value) = store.edit { putString("betterLyricsKey", value.trim()) }

    private val writer = Dispatchers.IO.limitedParallelism(1).asExecutor()
    private val queues = QueueStore(java.io.File(context.filesDir, "queue"), writer)
    init {
        // Earlier versions kept the queue beside the settings, so every checkpoint rewrote both.
        if (store.contains("queue")) {
            if (queues.load() == null) queues.save(read("queue"))
            writer.execute { store.edit { remove("queue") } }
        }
    }
    var queue: SavedQueue?
        get() = queues.load()
        set(value) { if (value == null || privacy.canSaveQueue()) queues.save(value) }

    fun addSearch(query: String) {
        if (privacy.active) return
        val text = query.trim()
        if (text.length > 1) update { s -> s.copy(searches = (listOf(text) + s.searches.filterNot { it.equals(text, true) }).take(8)) }
    }
}

@Serializable
data class BandTuning(val hz: Int, val q: Float)

@Serializable
data class SoundProfile(val eq:List<Float>,val enabled:Boolean,val gain:Int,val balance:Int,val mono:Boolean,val crossfeed:Int,val tuning:Map<Int,BandTuning> = emptyMap(), val levelAudio:Boolean=false,val replayGain:Int=0) {
    fun applyTo(s:Settings)=s.copy(replayGain=replayGain,levelAudio=levelAudio,tuning=tuning,eq=eq,eqOn=enabled,preampDb=gain,balance=balance,mono=mono,crossfeed=crossfeed)
    companion object {
        fun capture(s:Settings)=SoundProfile(s.eq,s.eqOn,s.preampDb,s.balance,s.mono,s.crossfeed,s.tuning,s.levelAudio,s.replayGain)
    }
}
