package app.stratos.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

@Serializable data class Session(val token: String, val handle: String, val name: String, val bio: String = "", val followers: Int = 0, val following: Int = 0)
@Serializable data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long,
    val originalPositions: List<Int>? = null,
    val pins: Set<Int> = emptySet(),
    val offlineOnly: Boolean = false,
    val collection: String? = null,
)

@Serializable
data class Settings(
    val shows:Map<String,String> = emptyMap(),
    val autoShows:Set<String> = emptySet(),
    val releaseAlerts:Boolean = false,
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
    val welcomed: Boolean = false,
    val welcomeStep: Int = 0,
    val detailedHistory: Boolean = true,
    val prefetchUpdates: Boolean = false,
    /** Genres picked when setting up. */
    val tastes: List<String> = emptyList(),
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
    val preampDb: Int = 0,
    val balance: Int = 0,
    val mono: Boolean = false,
    val crossfeed: Int = 0,
    val latinLyrics: Boolean = false,
    val artistSpacing: Int = 1,
    val soundProfiles: Map<String, SoundProfile> = emptyMap(),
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
    private val state = MutableStateFlow(read<Settings>("settings") ?: Settings(mode = "light", colour = "violet", visual = -1))
    val settings: StateFlow<Settings> = state
    fun update(change: (Settings) -> Settings) {
        state.update(change)
        store.edit { putString("settings", AppJson.encodeToString(state.value)) }
    }

    private val sessionState = MutableStateFlow(read<Session>("session"))
    val session: StateFlow<Session?> = sessionState
    fun setSession(value: Session?) {
        sessionState.value = value
        store.edit { if (value == null) remove("session") else putString("session", AppJson.encodeToString(value)) }
    }

    var betterLyricsKey: String
        get() = store.getString("betterLyricsKey", null).orEmpty()
        set(value) = store.edit { putString("betterLyricsKey", value.trim()) }

    var queue: SavedQueue?
        get() = read("queue")
        set(value) {
            if (value == null || privacy.canSaveQueue()) store.edit {
                if (value == null) remove("queue") else putString("queue", AppJson.encodeToString(value))
            }
        }

    fun addSearch(query: String) {
        if (privacy.active) return
        val text = query.trim()
        if (text.length > 1) update { s -> s.copy(searches = (listOf(text) + s.searches.filterNot { it.equals(text, true) }).take(8)) }
    }
}

@Serializable
data class SoundProfile(val eq:List<Float>,val enabled:Boolean,val gain:Int,val balance:Int,val mono:Boolean,val crossfeed:Int) {
    fun applyTo(s:Settings)=s.copy(eq=eq,eqOn=enabled,preampDb=gain,balance=balance,mono=mono,crossfeed=crossfeed)
    companion object {
        fun capture(s:Settings)=SoundProfile(s.eq,s.eqOn,s.preampDb,s.balance,s.mono,s.crossfeed)
    }
}
