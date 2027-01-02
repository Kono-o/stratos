package app.stratos.cloud

import androidx.room.withTransaction
import app.stratos.BuildConfig
import app.stratos.data.AppJson
import app.stratos.data.Library
import app.stratos.data.HistoryCursor
import app.stratos.data.PlaylistRow
import app.stratos.data.playlistIds
import app.stratos.data.SmartRule
import app.stratos.data.smartSections
import app.stratos.data.encodeSections
import app.stratos.data.legacyCompatible
import app.stratos.data.Prefs
import app.stratos.data.SavedRow
import app.stratos.data.Session
import app.stratos.data.StratosDb
import app.stratos.data.Track
import app.stratos.source.Http
import app.stratos.source.HttpError
import app.stratos.source.get
import app.stratos.source.await
import app.stratos.source.flag
import app.stratos.source.number
import app.stratos.source.text
import app.stratos.source.url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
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
    val face: String = "", val isFollowed: Boolean = false, val isMe: Boolean = false, val playlists: List<SharedList> = emptyList(),
)

@Serializable data class MusicRef(val kind: String, val id: String, val title: String, val artist: String? = null)
@Serializable data class DeviceSession(val id:String,val current:Boolean,val agent:String,val started:Long)
@Serializable data class Conversation(val handle: String, val name: String, val body: String, val attached: Boolean, val unread: Int)
@Serializable data class DirectMessage(
    val id: String, val mine: Boolean, val body: String, val at: Long, val seen: Boolean,
    val attached: Boolean, val attachment: MusicRef? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable private data class SyncList(
    val id: String, val name: String, val description: String = "", val isPublic: Boolean = false,
    val updatedAt: Long, val deleted: Boolean = false,
    // Defaults are normally left out, and the server turns down a playlist without this.
    @EncodeDefault val tracks: List<Track> = emptyList(),
    val children: List<String>? = null,
    val rules: List<SmartRule>? = null,
    val excluded: List<String>? = null,
    val sections: List<SmartRule>? = null,
    val draft:RoomDraft?=null,
)
@Serializable private data class SyncSaved(val kind: String, val itemId: String, val data: JsonElement, val at: Long, val removed: Boolean = false)
@Serializable private data class SharedSections(val id:String,val sections:List<SmartRule>)
@Serializable private data class SyncReply(val playlists: List<SyncList>, val saved: List<SyncSaved>,val shared:List<SharedSections>?=null, val more: Boolean = false)

/** One unsent change, ready to go. */
private class Outgoing(val json: JsonElement, val list: PlaylistRow? = null, val saved: SavedRow? = null) { val size = json.toString().length }

class Cloud(private val prefs: Prefs, private val library: () -> Library, private val db: StratosDb, private val scope: CoroutineScope, private val onLeave: () -> Unit = {}, private val notice: (String) -> Unit = {}) {
    val available = BuildConfig.SITE_URL.isNotEmpty()
    val session get() = prefs.session

    private suspend fun call(method: String, path: String, body: JsonElement? = null, vararg query: Pair<String, String?>): JsonElement {
        if (!available) error("Accounts aren't set up in this build")
        val request = Request.Builder().url(url("${BuildConfig.SITE_URL}/api$path", *query))
            .method(method, body?.toString()?.toRequestBody(JSON) ?: if (method == "GET" || method == "DELETE") null else "{}".toRequestBody(JSON))
        val token = session.value?.token?.takeUnless { path.startsWith("/auth/") && path != "/auth/sign-out" }
        token?.let { request.header("Authorization", "Bearer $it") }
        return try {
            Http.json(request.build())
        } catch (e: HttpError) {
            // Expired requests may arrive after a different user signs in.
            if (e.code == 401 && token != null && !swapping && session.value?.token == token) {
                // The sign-in ran out or was ended elsewhere. That's no reason to lose anything, least of all unsent changes.
                clearSession(token, keep = true)
                notice("You've been signed out. Your library is still on this phone.")
            }
            throw e
        }
    }

    suspend fun availableName(username: String) = call("GET", "/auth/available/$username")["available"].flag

    private val authLock = Mutex()
    /** A new password ends every sign-in, this one too, a moment before its replacement arrives. */
    @Volatile private var swapping = false
    private suspend fun clearSession(token: String, keep: Boolean = false) = authLock.withLock {
        if (session.value?.token == token) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            if (keep) prefs.endSession() else { library().clearAccountData(); prefs.setSession(null) }
        }
    }

    /** The account whose library is still here, when signing in as [username] would mix the two. */
    fun otherLibrary(username: String) = prefs.keptOwner?.takeIf { !it.equals(username, true) }

    /** [merge] decides what happens to another account's library on this phone: joined to this one, or removed. */
    suspend fun authenticate(username: String, password: String, create: Boolean, merge: Boolean? = null) = authLock.withLock {
        check(session.value == null) { "Already signed in" }
        check(merge != null || otherLibrary(username) == null) { "Choose what happens to the library on this phone" }
        val action = if (create) "sign-up" else "sign-in"
        val reply = call("POST", "/auth/$action/username", buildJsonObject {
            put("username", username); put("password", password)
        })
        val token = reply["token"].text ?: error("Couldn't sign in. Try again.")
        val handle = reply["user"]["username"].text ?: error("Account missing")
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            if (otherLibrary(handle) != null) {
                if (merge == true) {
                    val ids = library().adoptLibrary()
                    prefs.update { s -> s.copy(pinnedLists = s.pinnedLists.mapTo(linkedSetOf()) { ids[it] ?: it },
                        collections = s.collections.mapKeys { (key, _) -> key.substringAfter(':').let { id -> ids[id]?.let { key.replace(id, it) } ?: key } }) }
                } else library().clearAccountData()
                prefs.setSession(null)
            }
            prefs.keptOwner = null
            prefs.setSession(Session(token, handle, reply["user"]["name"].text ?: handle))
        }
        requestSync(0)
    }

    suspend fun refreshMe() {
        val token = session.value?.token ?: return
        val me = call("GET", "/me")
        authLock.withLock {
            val before = session.value?.takeIf { it.token == token } ?: return
            val handle = me["handle"].text ?: return
            // Renamed here or on another device. History goes on under the new name.
            if (handle != before.handle) db.dao().historyPosition()?.takeIf { it.owner == before.handle }?.let { db.dao().moveHistory(it.copy(owner = handle)) }
            prefs.setSession(
                Session(token, handle, me["name"].text.orEmpty(), me["bio"].text.orEmpty(),
                    me["followers"].number?.toInt() ?: 0, me["following"].number?.toInt() ?: 0, me["face"].text.orEmpty(), me["hasRecoveryCode"].flag),
            )
        }
    }

    /** Sets a new password with a recovery code, which is used up by it. */
    suspend fun recover(username: String, code: String, password: String) {
        call("POST", "/auth/recover", buildJsonObject { put("username", username); put("code", code); put("password", password) })
    }

    /** Makes a code that only this answer holds. An earlier one stops working. */
    suspend fun newRecoveryCode(): String {
        val code = call("POST", "/me/recovery-code")["code"].text ?: error("Couldn't make a code. Try again.")
        session.value?.let { prefs.setSession(it.copy(hasRecoveryCode = true)) }
        return code
    }

    suspend fun changePassword(current: String, next: String) = syncLock.withLock {
        val before = session.value ?: error("Sign in first")
        swapping = true
        try {
            val token = call("POST", "/me/password", buildJsonObject { put("current", current); put("next", next) })["token"].text ?: error("Couldn't change the password. Try again.")
            authLock.withLock { if (session.value?.token == before.token) prefs.setSession(session.value!!.copy(token = token)) }
        } finally { swapping = false }
    }

    suspend fun rename(username: String) {
        call("POST", "/me/username", buildJsonObject { put("username", username) })
        refreshMe()
    }

    suspend fun saveFace(face: String) {
        call("PUT", "/me/face", buildJsonObject { put("face", face) })
        session.value?.let { prefs.setSession(it.copy(face = face)) }
    }

    suspend fun privacy(): Privacy = call("GET", "/me/privacy").read()
    suspend fun savePrivacy(choice: Privacy) {
        call("PUT", "/me/privacy", buildJsonObject { put("messages", choice.messages); put("invites", choice.invites); put("listed", choice.listed) })
    }
    suspend fun endOtherDevices() = call("DELETE", "/devices/others")["ended"].number?.toInt() ?: 0

    private fun signed(path: String, body: JsonElement? = null, vararg query: Pair<String, String?>): Request {
        val token = session.value?.token ?: error("Sign in first")
        return Request.Builder().url(url("${BuildConfig.SITE_URL}/api$path", *query)).header("Authorization", "Bearer $token")
            .apply { if (body != null) post(body.toString().toRequestBody(JSON)) }.build()
    }

    /** Writes everything the account holds to [out]. */
    suspend fun export(out: java.io.OutputStream) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        Http.client.newCall(signed("/me/export")).await().use {
            if (!it.isSuccessful) throw HttpError(it.code, "Couldn't get your data. Try again later.")
            it.body.byteStream().copyTo(out)
        }
        Unit
    }

    /** The picture a link would have, as PNG. */
    suspend fun linkPicture(draft: LinkDraft, shape: String): ByteArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // An ending that isn't finished yet says nothing about the picture.
        Http.client.newCall(signed("/links/preview", AppJson.encodeToJsonElement(draft.copy(slug = draft.slug?.takeIf { it.length >= 3 && !it.endsWith("-") })), "shape" to shape)).await().use {
            if (!it.isSuccessful) throw HttpError(it.code, "Couldn't draw the preview")
            it.body.bytes()
        }
    }
    suspend fun makeLink(draft: LinkDraft): MadeLink {
        // The server shows the playlist it has, so it has to have this one.
        if (draft.kind == "playlist" && !draft.target.startsWith("yt:")) sync()
        return call("POST", "/links", AppJson.encodeToJsonElement(draft)).read()
    }
    suspend fun links(): List<MadeLink> = call("GET", "/links").read()
    suspend fun changeLink(link: MadeLink, draft: LinkDraft, hours: Int?, keepEnd: Boolean): MadeLink = call("PATCH", "/links/${link.slug}", buildJsonObject {
        draft.slug?.takeIf { it != link.slug }?.let { put("slug", it) }
        put("look", AppJson.encodeToJsonElement(draft.look)); put("note", draft.note); put("start", draft.start); put("signed", draft.signed)
        if (!keepEnd) put("hours", hours?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
    }).read()
    suspend fun deleteLink(slug: String) { call("DELETE", "/links/$slug") }
    suspend fun openLink(slug: String): OpenedLink = call("GET", "/links/$slug").read()
    suspend fun linkPlayed(slug: String) { call("POST", "/links/$slug/played") }
    /** Joins the room behind an invitation, and answers with its id. */
    suspend fun joinByLink(slug: String): String = call("POST", "/links/$slug/join")["room"].text ?: error("This invitation has ended")

    suspend fun saveProfile(name: String, bio: String) {
        call("PATCH", "/me", buildJsonObject { put("name", name); put("bio", bio) })
        refreshMe()
    }

    /**
     * Sends unsaved changes first, so signing out never loses an edit without saying so. With [keep] the library stays on
     * this phone, unsent changes included, so a failed sync is no reason to stop.
     */
    suspend fun signOut(keep: Boolean = false, force: Boolean = false) {
        val token = session.value?.token ?: return
        if (!force) try { sync() } catch (e: java.io.IOException) { if (!keep) throw e }
        if (session.value?.token != token) return
        try { call("POST", "/auth/sign-out") }
        catch (e: java.io.IOException) { if (!force && session.value?.token == token) throw e }
        clearSession(token, keep)
        onLeave()
    }

    suspend fun deleteAccount(password: String) {
        val token = session.value?.token ?: return
        call("POST", "/me/delete", buildJsonObject { put("password", password) })
        clearSession(token)
        onLeave()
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

    suspend fun changeHistory(action:String)=syncLock.withLock {
        val dao=db.dao()
        val user=session.value ?: error("Sign in first")
        val generation=prefs.privacy.session.value.generation
        fun valid()=check(session.value?.token==user.token && prefs.privacy.canRecord(generation)) { "Session changed" }
        if(action=="Enable") {
            valid()
            val id=call("POST","/history/start")["generation"].text ?: error("Account history unavailable")
            db.withTransaction {
                valid()
                dao.resendHistory()
                dao.moveHistory(HistoryCursor(owner=user.handle,generation=id))
            }
            requestSync(0)
        } else {
            require(action=="Disable" || action=="Delete")
            if(action=="Delete") {
                valid()
                call("DELETE","/history")
            }
            db.withTransaction {
                check(session.value?.token==user.token)
                dao.stopHistory()
                dao.dropRemotePlays()
            }
        }
    }

    private suspend fun syncHistory(token:String) {
        val dao=db.dao()
        val generation=prefs.privacy.session.value.generation
        fun valid()=session.value?.token==token && prefs.privacy.canRecord(generation) && !prefs.settings.value.offlineMode
        repeat(5) {
            val state=dao.historyPosition() ?: return
            if(!valid() || state.owner!=session.value?.handle) return
            val pending=dao.pendingPlays()
            val tracks=dao.trackRows(pending.map { it.trackId }.distinct()).associate { it.id to app.stratos.data.decodeTrack(it.json) }
            val body=buildJsonObject {
                put("generation",state.generation)
                put("cursor",state.revision)
                put("events",AppJson.encodeToJsonElement(pending.mapNotNull { it.upload(tracks[it.trackId]) }))
            }
            if(!valid()) return
            val page=try { call("POST","/history",body).read<HistoryPage>() }
            catch(e:HttpError) {
                if(e.code!=409) throw e
                db.withTransaction {
                    if(valid() && dao.historyPosition()==state) {
                        dao.stopHistory()
                        dao.dropRemotePlays()
                    }
                }
                return
            }
            db.withTransaction {
                check(valid() && dao.historyPosition()==state)
                val known=dao.playsByEvent(page.events.map { it.event }).associateBy { it.eventId }
                val new=page.events.filter { it.event !in known }
                val existing=dao.trackRows(new.map { it.trackId }.distinct()).mapTo(hashSetOf()){ it.id }
                library().remember(new.distinctBy { it.trackId }.filterNot { it.trackId in existing }.map { it.track() })
                new.forEach { dao.addPlay(it.row()) }
                for(event in page.events) if(known[event.event]?.remote==true)
                    dao.updateRemotePlay(event.event,event.listenedMs)
                for(row in pending) dao.acknowledgePlay(row.key,row.listenedMs)
                check(valid())
                dao.moveHistory(state.copy(revision=page.cursor))
            }
            if(!page.more && pending.size<100) return
        }
        if(valid()) requestSync(5000)
    }

    suspend fun playbackBackup(action:String) = syncLock.withLock { playbackLocked(action) }

    private suspend fun playbackLocked(action:String) {
        if(action=="Disable") { prefs.playbackBase=null; return }
        val token=session.value?.token ?: error("Sign in first")
        val epoch=library().historyEpoch
        val dao=db.dao()
        val local=prefs.settings.value
        val generation=prefs.privacy.session.value.generation
        fun valid()=check(session.value?.token==token && prefs.privacy.canRecord(generation) && library().historyEpoch==epoch) { "Session or listening history changed" }
        valid()
        val path="/playback-backup"
        val automatic=action=="Enable" || action=="Auto"
        if(action=="Auto" && !prefs.autoPlayback.value) return
        suspend fun snapshot():PlaybackBackup {
                val progress=dao.episodeBackup()
                val tracks=progress.map { it.trackId }.chunked(200).flatMap { dao.trackRows(it) }.associateBy { it.id }
                val episodes=progress.mapNotNull { row ->
                    val t=tracks[row.trackId]?.let { app.stratos.data.decodeTrack(it.json) } ?: return@mapNotNull null
                    EpisodeBackup(t.id,row.positionMs,row.durationMs,row.updatedAt,row.finished,t.title.take(400),t.artist.take(400),local.bookmarks[t.id].orEmpty())
                }
                return PlaybackBackup(1,local.songGroups.filter { group -> group.all { it.startsWith("yt:") } },
                    local.collections.filterKeys { !it.contains("local:") },episodes)
        }
        when(action) {
            "Save" -> {
                val backup=snapshot()
                valid()
                call("PUT",path,AppJson.encodeToJsonElement(backup))
                valid()
                if(prefs.autoPlayback.value) prefs.playbackBase=backup
            }
            "Enable","Auto","Restore" -> {
                val response=try { call("GET",path) } catch(e:HttpError) {
                    if(e.code!=404 || !automatic) throw e
                    if(action=="Auto") {
                        valid()
                        prefs.playbackBase=null
                        return
                    }
                    null
                }
                val remote=response?.read<PlaybackBackup>()
                require(remote==null || remote.version==1)
                val backup=if(automatic) {
                    val here=snapshot()
                    val merged=if(remote==null) here else reconcilePlayback(prefs.playbackBase,here,remote)
                    valid()
                    if(merged!=remote) {
                        val expected=if(response==null) "create" else response["revision"].text ?: "legacy"
                        call("POST",path,buildJsonObject {
                            put("expected",expected)
                            put("data",AppJson.encodeToJsonElement(merged))
                        })
                    }
                    merged
                } else requireNotNull(remote)
                require(backup.version==1)
                db.withTransaction {
                    valid()
                    for(entry in backup.episodes) {
                        if((dao.episode(entry.trackId)?.updatedAt ?: -1L)>=entry.updatedAt) continue
                        if(dao.track(entry.trackId)==null) library().remember(listOf(Track(entry.trackId,entry.title,entry.artist,
                            durationMs=entry.durationMs,canSave=true,releaseType="Podcast episode")))
                        dao.saveEpisode(entry.progress())
                    }
                    valid()
                }
                valid()
                if(automatic) {
                    prefs.update { current ->
                        val localOnly=current.songGroups.filter { g -> g.any { !it.startsWith("yt:") } }
                        val marks=backup.episodes.filter { current.bookmarks[it.trackId]==local.bookmarks[it.trackId] }
                            .associate { it.trackId to it.marks }
                        current.copy(
                            songGroups=if(current.songGroups!=local.songGroups) current.songGroups else mergeGroups(localOnly,backup.groups),
                            collections=if(current.collections!=local.collections) current.collections else
                                current.collections.filterKeys { it.contains("local:") }+backup.collections,
                            bookmarks=(current.bookmarks+marks).filterValues { it.isNotEmpty() })
                    }
                    valid()
                    prefs.playbackBase=backup
                    return
                }
                prefs.update { current -> current.copy(songGroups=mergeGroups(current.songGroups,backup.groups),
                    collections=backup.collections+current.collections,
                    bookmarks=current.bookmarks+backup.episodes.associate { e -> e.trackId to
                        (current.bookmarks[e.trackId].orEmpty()+e.marks).distinct().take(30).sorted() }) }
            }
            "Delete" -> {
                call("DELETE",path)
                valid()
                prefs.playbackBase=null
            }
            else -> error("Unknown backup action")
        }
    }

    suspend fun sendQueue(queue:TransferQueue) {
        check(prefs.privacy.canSaveQueue() && !prefs.settings.value.offlineMode)
        call("PUT","/handoff",AppJson.encodeToJsonElement(queue))
    }
    suspend fun waitingQueue():Handoff {
        check(!prefs.privacy.active && !prefs.settings.value.offlineMode)
        return call("GET","/handoff").read()
    }
    suspend fun claimQueue(transfer:Handoff) {
        check(!prefs.privacy.active && !prefs.settings.value.offlineMode)
        call("DELETE","/handoff/${java.util.UUID.fromString(transfer.revision)}")
    }

    suspend fun devices():List<DeviceSession> = call("GET","/devices").read()
    suspend fun revokeDevice(device:DeviceSession) {
        require(!device.current && device.id.matches(Regex("[A-Za-z0-9_-]+")))
        call("DELETE","/devices/${device.id}")
    }

    suspend fun rooms(): List<Room> = call("GET","/rooms").read()
    suspend fun room(id:String): Room = call("GET","/rooms/$id").read()
    suspend fun openRoom(name:String, kind:String, guest:String): Room = call("POST","/rooms",buildJsonObject {
        put("name",name); put("kind",kind); put("guest",guest)
    }).read()
    suspend fun editRoom(room:Room, action:String, id:String?=null, songs:List<SharedSong>?=null, position:Long=0, member:String?=null,sections:List<SmartRule>?=null,profile:List<ProfileShare>?=null):Room? {
        val result = call("POST","/rooms/${room.id}",buildJsonObject {
            put("revision",room.revision); put("action",action)
            if (id != null) put("id",id)
            if (member != null) put("member",member)
            if (profile!=null) put("profile",AppJson.encodeToJsonElement(profile))
            if (sections!=null) put("sections",AppJson.encodeToJsonElement(sections))
            if (songs != null) put("tracks", AppJson.encodeToJsonElement(songs))
            put("position",position.coerceIn(0,604800000))
        })
        return if (action=="close") null else result.read<Room>()
    }

    suspend fun inbox(): List<Conversation> = call("GET", "/messages").read()
    suspend fun messages(handle: String, before: String? = null): List<DirectMessage> =
        call("GET", "/messages/$handle", null, "before" to before).read()
    suspend fun seen(handle: String, through: String) {
        call("POST", "/messages/$handle/seen", buildJsonObject { put("through", through) })
    }
    suspend fun send(handle: String, body: String, attachment: MusicRef?, id: String) {
        require(handle.matches(Regex("[a-z0-9_]{3,24}")))
        val token = session.value?.token ?: error("Sign in to send a message")
        if (attachment?.kind == "playlist") sync()
        check(session.value?.token == token) { "Account changed" }
        call("POST", "/messages/$handle", buildJsonObject {
            put("body", body.trim())
            put("clientId", id)
            if (attachment != null) put("attachment", AppJson.encodeToJsonElement(attachment))
        })
    }

    private val syncLock = Mutex()
    private var podcastJob:Job?=null

    @Synchronized internal fun requestPodcastSync() {
        val token=session.value?.token ?: return
        val generation=prefs.privacy.session.value.generation
        fun active()=prefs.autoPlayback.value && session.value?.token==token &&
            prefs.privacy.canRecord(generation) && !prefs.settings.value.offlineMode
        if(!active()) return
        podcastJob?.cancel()
        podcastJob=scope.launch(start=kotlinx.coroutines.CoroutineStart.LAZY) {
            delay(2000)
            synchronized(this@Cloud) {
                if(podcastJob!==coroutineContext[Job]) return@launch
                podcastJob=null
            }
            try {
                syncLock.withLock {
                    if(active()) try { playbackLocked("Auto") }
                    catch(e:HttpError) { if(e.code==409 && active()) playbackLocked("Auto") }
                }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { /* The next checkpoint or regular sync retries the local progress. */ }
        }
        podcastJob?.start()
    }
    private var pending: Job? = null
    private val syncingState = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = syncingState

    @Synchronized fun requestSync(delayMs: Long = 2500) {
        if (!available || session.value == null || prefs.settings.value.offlineMode) return
        pending?.cancel()
        // Changes stay marked as unsent, so a failed attempt is picked up by the next one.
        pending = scope.launch(start=kotlinx.coroutines.CoroutineStart.LAZY) {
            delay(delayMs)
            // Debounce only the scheduled delay. Do not cancel an in-flight database merge.
            synchronized(this@Cloud) {
                if(pending!==coroutineContext[Job]) return@launch
                pending=null
            }
            runCatching { sync() }
        }
        pending?.start()
    }

    suspend fun sync() = syncLock.withLock {
        if (prefs.settings.value.offlineMode) return@withLock
        val token = session.value?.token ?: return@withLock
        syncingState.value = true
        try {
            val dao = db.dao()
            val follows=prefs.settings.value.followedRules
            val generation=prefs.privacy.session.value.generation
            val queue = ArrayDeque(unsent().batches(500, 1_500_000) { it.size })
            val receivedDrafts=mutableMapOf<String,RoomDraft>()
            var shared:List<SharedSections>?=null
            var refused: HttpError? = null
            var complete = false
            while (queue.isNotEmpty() || !complete) {
                val batch = queue.removeFirstOrNull().orEmpty()
                val reply = try {
                    exchange(batch, follows.keys.take(20).takeIf { shared==null && it.isNotEmpty() && prefs.privacy.canRecord(generation) })
                } catch (e: HttpError) {
                    // One item the server refuses must not hold back everything else.
                    if (e.code != 400 || batch.isEmpty()) throw e
                    if (batch.size == 1) refused = refused ?: e else batch.forEach { queue.add(listOf(it)) }
                    continue
                }
                if (session.value?.token != token) return@withLock
                if (reply.shared != null) shared = reply.shared
                val applied = receive(reply, batch, token, receivedDrafts)
                // Anything skipped here was edited meanwhile, and that edit has already asked for another sync.
                complete = !reply.more || applied == 0
            }
            for((id,draft) in receivedDrafts) prefs.saveDraft(id,draft.room,draft.base,token)
            if(shared!=null) for((room,watch) in follows) {
                fun current()=session.value?.token==token && prefs.privacy.canRecord(generation) &&
                    prefs.settings.value.followedRules[room]==watch
                if(!current()) continue
                val next=shared.find { it.id==room }?.sections?.encodeSections()
                // Only update an unchanged private copy. Direct edits take it out of follow mode.
                var attached=false
                var changed=false
                db.withTransaction {
                    val row=dao.playlist(watch.playlist).first() ?: return@withTransaction
                    if(!current() || next==null || row.isPublic || row.deleted) return@withTransaction
                    if(row.rule!=watch.baseline && row.rule!=next) return@withTransaction
                    if(row.rule!=next) {
                        dao.putPlaylist(row.copy(rule=next,updatedAt=maxOf(System.currentTimeMillis(),row.updatedAt+1),dirty=true))
                        changed=true
                    }
                    attached=true
                }
                if(current() && (!attached || watch.baseline!=next)) prefs.update { settings ->
                    if(settings.followedRules[room]!=watch) settings else settings.copy(followedRules=
                        if(attached && next!=null) settings.followedRules+(room to watch.copy(baseline=next))
                        else settings.followedRules-room)
                }
                if(changed) requestSync()
            }
            if(session.value?.token==token && !prefs.privacy.active) syncHistory(token)
            if(session.value?.token==token && prefs.autoPlayback.value && !prefs.privacy.active) {
                try { playbackLocked("Auto") }
                catch(e:HttpError) {
                    if(e.code!=409 || session.value?.token!=token || prefs.privacy.active) throw e
                    playbackLocked("Auto")
                }
            }
            refused?.let { throw it }
        } finally {
            syncingState.value = false
        }
    }

    private suspend fun unsent(): List<Outgoing> {
        val dao = db.dao()
        val lists = dao.allPlaylists().filter { it.dirty }.map { p ->
            val tracks = if (p.deleted) emptyList() else library().playlistTracksNow(p.id).filterNot { it.isLocal }.map { it.forSync() }
            val sections = p.rule.smartSections()
            Outgoing(AppJson.encodeToJsonElement(SyncList(p.id, p.name.storable().trim().storable(100).ifBlank { "Untitled playlist" }, p.description.storable(500),
                p.isPublic, p.updatedAt, p.deleted, tracks, p.children.playlistIds(), sections.takeIf { it.legacyCompatible() },
                p.excluded.playlistIds().filterNot { it.startsWith("local:") }, sections,
                if(p.isPublic || p.deleted) null else prefs.draft(p.id))), list = p)
        }
        val saved = dao.dirtySaved().filterNot { it.itemId.startsWith("local:") }.mapNotNull { row ->
            val data = runCatching { AppJson.parseToJsonElement(row.json) }.getOrNull() as? JsonObject ?: return@mapNotNull null
            Outgoing(AppJson.encodeToJsonElement(SyncSaved(row.kind, row.itemId, data.storable(), row.at, row.removed)), saved = row)
        }
        return lists + saved
    }

    /** Sends a few changes along with what this phone already holds, so only differences come back. */
    private suspend fun exchange(batch: List<Outgoing>, rooms: List<String>?): SyncReply {
        val dao = db.dao()
        val lists = dao.allPlaylists()
        val saved = dao.savedStamps()
        return call("POST", "/sync", buildJsonObject {
            put("supportsConditions",true)
            if(rooms!=null) put("watchedRooms",AppJson.encodeToJsonElement(rooms))
            put("playlists", JsonArray(batch.filter { it.list != null }.map { it.json }))
            put("saved", JsonArray(batch.filter { it.saved != null }.map { it.json }))
            put("known", buildJsonObject {
                put("playlists", buildJsonObject { lists.forEach { put(it.id, it.updatedAt) } })
                put("saved", buildJsonObject { saved.forEach { put("${it.kind}:${it.itemId}", it.at) } })
            })
        }).read()
    }

    /** Merges what the server sent and returns how many items that changed. Newer edits on this phone stay. */
    private suspend fun receive(reply: SyncReply, batch: List<Outgoing>, token: String, drafts: MutableMap<String, RoomDraft>): Int = db.withTransaction {
        val dao = db.dao()
        var applied = 0
        if (session.value?.token != token) return@withTransaction 0
        val sentLists = batch.mapNotNull { it.list }.associate { it.id to it.updatedAt }
        val localLists = dao.allPlaylists().associateBy { it.id }
        for (p in reply.playlists) {
            val local = localLists[p.id]
            // Edited while the request was in flight: keep it and send it next time.
            if (local != null && local.dirty && local.updatedAt != sentLists[p.id]) continue
            // Rewriting what hasn't changed would redraw every list and cover on screen.
            if (local != null && !local.dirty && !p.deleted && local.updatedAt == p.updatedAt) continue
            if (p.deleted && local == null) continue
            applied++
            if (p.deleted) { dao.dropPlaylist(p.id); dao.clearItems(p.id); continue }
            if(!p.isPublic && p.draft!=null && prefs.draft(p.id)!=p.draft) drafts[p.id]=p.draft
            library().remember(p.tracks.filterNot { it.isLocal })
            val children = if (p.isPublic) emptyList() else p.children ?: local?.children?.playlistIds().orEmpty()
            val previous = local?.excluded?.playlistIds().orEmpty()
            val excluded = when {
                p.isPublic -> emptyList()
                p.excluded == null -> previous
                else -> p.excluded.filterNot { it.startsWith("local:") } + previous.filter { it.startsWith("local:") }
            }
            val preserve = p.sections == null && !local?.rule.smartSections().legacyCompatible()
            val rule = when {
                p.isPublic -> null
                p.sections != null -> p.sections.encodeSections()
                preserve || p.rules == null -> local?.rule
                else -> p.rules.encodeSections()
            }
            dao.putPlaylist(PlaylistRow(p.id, p.name, p.description, p.isPublic, p.updatedAt,
                dirty = preserve || (p.children == null && children.isNotEmpty()) || (p.rules == null && rule != null) ||
                    (p.excluded == null && excluded.any { !it.startsWith("local:") }),
                excluded = AppJson.encodeToString(excluded.distinct()),
                children = AppJson.encodeToString(children), rule = rule))
            val before = library().playlistTracksNow(p.id)
            val ids = p.tracks.filterNot { it.isLocal }.map { it.id }.toMutableList()
            val remoteIds = ids.toSet()
            before.forEachIndexed { index, t ->
                if (t.isLocal && t.id !in remoteIds) ids.add(index.coerceAtMost(ids.size), t.id)
            }
            if (ids != before.map { it.id }) dao.replaceItems(p.id, ids)
        }
        val sentSaved = batch.mapNotNull { it.saved }.associate { (it.kind to it.itemId) to it.at }
        val localSaved = dao.savedStamps().associateBy { it.kind to it.itemId }
        val keep = reply.saved.filter { s ->
            val local = localSaved[s.kind to s.itemId]
            when {
                s.itemId.startsWith("local:") -> false
                local == null -> !s.removed
                local.dirty -> local.at == sentSaved[s.kind to s.itemId]
                else -> s.removed || local.at != s.at
            }
        }
        keep.filter { it.removed }.forEach { dao.dropSaved(it.kind, it.itemId) }
        dao.putSaved(keep.filter { !it.removed }.map { SavedRow(it.kind, it.itemId, it.data.toString(), it.at, dirty = false) })
        library().remember(keep.filter { it.kind == "track" && !it.removed }.mapNotNull { runCatching { it.data.read<Track>() }.getOrNull() }.filter { !it.isLocal })
        applied + keep.size
    }


    private companion object { val JSON = "application/json".toMediaType() }
}
