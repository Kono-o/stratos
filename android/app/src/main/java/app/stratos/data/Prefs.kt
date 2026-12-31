package app.stratos.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

@Serializable data class Server(val url: String, val user: String, val password: String)
@Serializable data class Session(val token: String, val handle: String, val name: String, val email: String, val bio: String = "", val followers: Int = 0, val following: Int = 0)
@Serializable data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long)

@Serializable
data class Settings(
    val wifiOnly: Boolean = true,
    val lyrics: Boolean = true,
    /** Look up genres, release dates, credits and artwork from MusicBrainz and iTunes. */
    val metadata: Boolean = true,
    val audius: Boolean = true,
    val archive: Boolean = true,
    val youtube: Boolean = true,
    val server: Server? = null,
    val searches: List<String> = emptyList(),
    /** "dark", "light" or "auto". */
    val mode: String = "dark",
    val colour: String = "crimson",
    /** Surfaces catch the light as the phone moves. */
    val tilt: Boolean = true,
    val haptics: Boolean = true,
    val welcomed: Boolean = false,
    /** Genres picked when setting up. */
    val tastes: List<String> = emptyList(),
    val skipSilence: Boolean = false,
    /** Which visual the player's screen shows. */
    val visual: Int = 0,
    val eqOn: Boolean = false,
    val eq: List<Float> = List(10) { 0f },
)

/** App-private storage. Backups are off, so sessions and server passwords stay on this device. */
class Prefs(context: Context) {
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

    var queue: SavedQueue?
        get() = read("queue")
        set(value) = store.edit { if (value == null) remove("queue") else putString("queue", AppJson.encodeToString(value)) }

    fun addSearch(query: String) {
        val text = query.trim()
        if (text.length > 1) update { s -> s.copy(searches = (listOf(text) + s.searches.filterNot { it.equals(text, true) }).take(8)) }
    }
}
