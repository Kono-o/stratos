package app.stratos.cloud

import androidx.room.withTransaction
import app.stratos.BuildConfig
import app.stratos.data.AppJson
import app.stratos.data.Library
import app.stratos.data.PlaylistRow
import app.stratos.data.Prefs
import app.stratos.data.SavedRow
import app.stratos.data.Session
import app.stratos.data.StratosDb
import app.stratos.data.Track
import app.stratos.source.Http
import app.stratos.source.HttpError
import app.stratos.source.get
import app.stratos.source.number
import app.stratos.source.text
import app.stratos.source.url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class SharedList(
    val id: String, val name: String, val description: String = "", val isPublic: Boolean = true, val count: Int = 0,
    val ownerHandle: String = "", val ownerName: String = "", val covers: List<String> = emptyList(), val tracks: List<Track> = emptyList(),
)

@Serializable
data class Person(
    val handle: String, val name: String, val bio: String = "", val followers: Int = 0, val following: Int = 0,
    val isFollowed: Boolean = false, val isMe: Boolean = false, val playlists: List<SharedList> = emptyList(),
)

@Serializable private data class SyncList(
    val id: String, val name: String, val description: String = "", val isPublic: Boolean = false,
    val updatedAt: Long, val deleted: Boolean = false, val tracks: List<Track> = emptyList(),
)
@Serializable private data class SyncSaved(val kind: String, val itemId: String, val data: JsonElement, val at: Long, val removed: Boolean = false)
@Serializable private data class SyncReply(val playlists: List<SyncList>, val saved: List<SyncSaved>)

class Cloud(private val prefs: Prefs, private val library: () -> Library, private val db: StratosDb, private val scope: CoroutineScope) {
    val available = BuildConfig.SITE_URL.isNotEmpty()
    val session get() = prefs.session

    private suspend fun call(method: String, path: String, body: JsonElement? = null, vararg query: Pair<String, String?>): JsonElement {
        if (!available) error("Accounts aren't set up in this build")
        val request = Request.Builder().url(url("${BuildConfig.SITE_URL}/api$path", *query))
            .method(method, body?.toString()?.toRequestBody(JSON) ?: if (method == "GET" || method == "DELETE") null else "{}".toRequestBody(JSON))
        val token = session.value?.token
        token?.let { request.header("Authorization", "Bearer $it") }
        return try {
            Http.json(request.build())
        } catch (e: HttpError) {
            // The session ended somewhere else. Local music stays put until they sign in again.
            if (e.code == 401 && token != null && session.value?.token == token) prefs.setSession(null)
            throw e
        }
    }

    suspend fun signUp(name: String, handle: String, email: String, password: String) =
        start(call("POST", "/auth/sign-up/email", buildJsonObject {
            put("name", name.trim()); put("username", handle.trim().lowercase()); put("email", email.trim()); put("password", password)
        }))

    suspend fun signIn(login: String, password: String) {
        val id = login.trim()
        start(
            if ('@' in id) call("POST", "/auth/sign-in/email", buildJsonObject { put("email", id); put("password", password) })
            else call("POST", "/auth/sign-in/username", buildJsonObject { put("username", id.lowercase()); put("password", password) }),
        )
    }

    private suspend fun start(reply: JsonElement) {
        val token = reply["token"].text ?: error("Couldn't sign in. Try again.")
        prefs.setSession(Session(token, reply["user"]["username"].text.orEmpty(), reply["user"]["name"].text.orEmpty(), reply["user"]["email"].text.orEmpty()))
        requestSync(0)
    }

    suspend fun refreshMe() {
        val token = session.value?.token ?: return
        val me = call("GET", "/me")
        prefs.setSession(
            Session(token, me["handle"].text.orEmpty(), me["name"].text.orEmpty(), me["email"].text.orEmpty(), me["bio"].text.orEmpty(),
                me["followers"].number?.toInt() ?: 0, me["following"].number?.toInt() ?: 0),
        )
    }

    suspend fun saveProfile(name: String, bio: String) {
        call("PATCH", "/me", buildJsonObject { put("name", name); put("bio", bio) })
        refreshMe()
    }

    /** Sends unsaved changes first, so signing out never loses an edit without saying so. */
    suspend fun signOut(force: Boolean = false) {
        if (!force) sync()
        runCatching { call("POST", "/auth/sign-out") }
        prefs.setSession(null)
        library().clearAccountData()
    }

    suspend fun deleteAccount(password: String) {
        call("POST", "/me/delete", buildJsonObject { put("password", password) })
        prefs.setSession(null)
        library().clearAccountData()
    }

    private inline fun <reified T> JsonElement.read(): T = AppJson.decodeFromJsonElement(this)
    suspend fun person(handle: String): Person = call("GET", "/people/$handle").read()
    suspend fun people(query: String): List<Person> = call("GET", "/people", null, "q" to query).read()
    suspend fun connections(handle: String, kind: String): List<Person> = call("GET", "/people/$handle/$kind").read()
    suspend fun follow(handle: String, on: Boolean) { call(if (on) "PUT" else "DELETE", "/people/$handle/follow"); runCatching { refreshMe() } }
    suspend fun block(handle: String, on: Boolean) { call(if (on) "PUT" else "DELETE", "/people/$handle/block") }
    suspend fun report(handle: String, reason: String) { call("POST", "/people/$handle/report", buildJsonObject { put("reason", reason) }) }
    suspend fun blocked(): List<Person> = call("GET", "/blocks").read()
    suspend fun feed(): List<SharedList> = call("GET", "/feed").read()
    suspend fun sharedList(id: String): SharedList = call("GET", "/playlists/$id").read()

    private val syncLock = Mutex()
    private var pending: Job? = null
    private val syncingState = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = syncingState

    fun requestSync(delayMs: Long = 2500) {
        if (!available || session.value == null) return
        pending?.cancel()
        // Changes stay marked as unsent, so a failed attempt is picked up by the next one.
        pending = scope.launch { delay(delayMs); runCatching { sync() } }
    }

    suspend fun sync() = syncLock.withLock {
        val token = session.value?.token ?: return@withLock
        syncingState.value = true
        try {
            val dao = db.dao()
            val lists = dao.allPlaylists().filter { it.dirty }
            val saved = dao.dirtySaved()
            val body = buildJsonObject {
                put("playlists", AppJson.encodeToJsonElement(lists.map { p ->
                    // Artwork saved on this phone means nothing on another one.
                    val tracks = library().playlistTracksNow(p.id).map { if (it.art?.startsWith("file:") == true) it.copy(art = null) else it }
                    SyncList(p.id, p.name, p.description, p.isPublic, p.updatedAt, p.deleted, tracks)
                }))
                put("saved", AppJson.encodeToJsonElement(saved.map {
                    SyncSaved(it.kind, it.itemId, AppJson.parseToJsonElement(it.json), it.at, it.removed)
                }))
            }
            val reply: SyncReply = call("POST", "/sync", body).read()
            if (session.value?.token != token) return@withLock
            db.withTransaction {
                val sentLists = lists.associate { it.id to it.updatedAt }
                val localLists = dao.allPlaylists().associateBy { it.id }
                reply.playlists.forEach { p ->
                    val local = localLists[p.id]
                    // Edited while the request was in flight: keep it and send it next time.
                    if (local != null && local.dirty && local.updatedAt != sentLists[p.id]) return@forEach
                    if (p.deleted) { dao.dropPlaylist(p.id); dao.clearItems(p.id); return@forEach }
                    library().remember(p.tracks.filter { !it.isLocal || dao.track(it.id) == null })
                    dao.putPlaylist(PlaylistRow(p.id, p.name, p.description, p.isPublic, p.updatedAt, dirty = false))
                    dao.replaceItems(p.id, p.tracks.map { it.id })
                }
                val sentSaved = saved.associate { (it.kind to it.itemId) to it.at }
                val localSaved = dao.allSaved().associateBy { it.kind to it.itemId }
                val keep = reply.saved.filter { s ->
                    val local = localSaved[s.kind to s.itemId]
                    local == null || !local.dirty || local.at == sentSaved[s.kind to s.itemId]
                }
                keep.filter { it.removed }.forEach { dao.dropSaved(it.kind, it.itemId) }
                dao.putSaved(keep.filter { !it.removed }.map { SavedRow(it.kind, it.itemId, it.data.toString(), it.at, dirty = false) })
                library().remember(keep.filter { it.kind == "track" && !it.removed }.mapNotNull { runCatching { it.data.read<Track>() }.getOrNull() }.filter { !it.isLocal })
            }
        } finally {
            syncingState.value = false
        }
    }


    private companion object { val JSON = "application/json".toMediaType() }
}
