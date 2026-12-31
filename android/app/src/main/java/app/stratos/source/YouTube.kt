package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.AppJson
import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * YouTube as a source: search, streaming and saving.
 *
 * YouTube only lets the connection that asked for a stream play it, so everything here runs on the phone.
 * The requests are the same ones yt-dlp makes with the TV, Vision and creator clients, which need no
 * JavaScript player and hand out direct audio addresses. Stream addresses are fetched fresh when needed
 * and kept briefly in memory so replays and seeks don't repeat the lookup.
 */
object YouTube {
    private const val SITE = "https://www.youtube.com"
    private const val WEB_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val WEB_VERSION = "2.20260708.00.00"
    private const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private const val CLIENT_VERSION = "1.02"
    private const val VR_VERSION = "1.65.10"
    private const val VR_AGENT =
        "com.google.android.apps.youtube.vr.oculus/$VR_VERSION (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val PRODUCER_VERSION = "0.147.945"
    private const val PRODUCER_AGENT = "com.google.ios.youtubeproducer/$PRODUCER_VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    // YouTube Music knows albums as collections in their own right; the ordinary site only has playlists.
    private const val MUSIC = "https://music.youtube.com"
    private const val MUSIC_VERSION = "1.20260707.01.00"
    private const val ALBUM_FILTER = "EgWKAQIYAWoMEA4QChADEAQQCRAF"
    private const val RELEASE_KINDS = "album,single,ep,compilation,soundtrack,live"
    private const val MAX_PLAYLIST_PAGES = 5
    private const val MAX_STREAM_CACHE = 24
    private const val STREAM_TTL_SECONDS = 15 * 60L
    private const val FALLBACK_STREAM_TTL_MS = 10 * 60_000L
    private const val VISITOR_PEEK = 512L * 1024
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val YEAR = Regex("""^\d{4}$""")
    private val SURROUND = Regex("""\b(ec-3|ac-3|dts|truehd)\b""", RegexOption.IGNORE_CASE)
    private val AUDIO_IN_MUXED = Regex("""mp4a|opus|vorbis|aac""", RegexOption.IGNORE_CASE)
    private val VISITOR = Regex("\"(?:visitorData|VISITOR_DATA)\":\"(.*?)\"")

    private val client = Http.media.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    @Volatile private var visitor: String? = null

    private data class Browser(
        val number: String,
        val version: String,
        val agent: String,
        val context: JsonObjectBuilder.() -> Unit,
    )

    // The creator client works without a visitor, so it is tried first on a cold start. The vision
    // client offers the highest bitrate with a visitor, and the headset one is a second fallback.
    private val BROWSERS = listOf(
        Browser("101", CLIENT_VERSION, AGENT) {
            put("clientName", "VISIONOS"); put("clientVersion", CLIENT_VERSION)
            put("deviceMake", "Apple"); put("deviceModel", "RealityDevice17,1")
            put("userAgent", AGENT); put("osName", "visionOS"); put("osVersion", "26.5.23O471")
        },
        Browser("28", VR_VERSION, VR_AGENT) {
            put("clientName", "ANDROID_VR"); put("clientVersion", VR_VERSION)
            put("deviceMake", "Oculus"); put("deviceModel", "Quest 3"); put("androidSdkVersion", 32)
            put("userAgent", VR_AGENT); put("osName", "Android"); put("osVersion", "12L")
        },
        Browser("92", PRODUCER_VERSION, PRODUCER_AGENT) {
            put("clientName", "IOS_PRODUCER"); put("clientVersion", PRODUCER_VERSION)
            put("deviceMake", "Apple"); put("deviceModel", "iPhone16,2")
            put("userAgent", PRODUCER_AGENT); put("osName", "iPhone"); put("osVersion", "18.3.2.22D82")
        },
    )

    private data class SavedStream(val url: String, val until: Long)
    private val streams = object : LinkedHashMap<String, SavedStream>(16, .75f, true) {
        override fun removeEldestEntry(e: Map.Entry<String, SavedStream>) = size > MAX_STREAM_CACHE
    }

    private fun savedStream(id: String): String? = synchronized(streams) {
        val hit = streams[id] ?: return null
        if (hit.until > System.currentTimeMillis()) hit.url else { streams.remove(id); null }
    }

    private fun saveStream(id: String, root: JsonElement, url: String) {
        val expires = root["streamingData"]?.get("expiresInSeconds").text?.toLongOrNull() ?: 0L
        val ms = when {
            expires > 60 -> minOf(expires - 30, STREAM_TTL_SECONDS) * 1000
            expires > 0 -> expires * 1000
            else -> FALLBACK_STREAM_TTL_MS
        }
        if (ms > 0) synchronized(streams) { streams[id] = SavedStream(url, System.currentTimeMillis() + ms) }
    }

    /** Drops a remembered address after a playback or download failure, so the next try looks it up again. */
    fun forget(id: String) { synchronized(streams) { streams.remove(id) } }

    data class Video(val id: String, val title: String, val channel: String, val seconds: Long)

    /** The eleven-character video id in a YouTube link, if this is one. */
    fun videoId(link: String): String? {
        val url = link.trim().toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" && url.scheme != "http") return null
        val host = url.host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("music.")
        val path = url.pathSegments.filter { it.isNotEmpty() }
        val id = when {
            host == "youtu.be" -> path.firstOrNull()
            host == "youtube.com" || host == "youtube-nocookie.com" -> when (path.firstOrNull()) {
                "watch" -> url.queryParameter("v")
                "shorts", "embed", "live", "v" -> path.getOrNull(1)
                else -> null
            }
            else -> null
        }
        return id?.takeIf(::validId)
    }

    fun validId(id: String) = id.length == 11 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /**
     * The playlist or album id in a YouTube playlist link, if this is one. Links that point at a
     * single video (even with a list attached) are left to [videoId].
     */
    fun playlistId(link: String): String? {
        val url = link.trim().toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" && url.scheme != "http") return null
        val host = url.host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("music.")
        val path = url.pathSegments.filter { it.isNotEmpty() }
        if (host != "youtube.com" || path.firstOrNull() != "playlist") return null
        return url.queryParameter("list")?.takeIf(::validPlaylistId)
    }

    private fun validPlaylistId(id: String) = id.length in 10..80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    private fun validAlbumId(id: String) = id.startsWith("MPREb_") && id.length in 8..80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /**
     * The key an album or playlist link stands for: `MPREb_…` for a YouTube Music album page, or
     * `VL…` for a playlist. Single video links are left to [videoId].
     */
    fun albumKey(link: String): String? {
        val url = link.trim().toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" && url.scheme != "http") return null
        val host = url.host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("music.")
        val path = url.pathSegments.filter { it.isNotEmpty() }
        if (host == "youtube.com" && path.size == 2 && path[0] == "browse") {
            path[1].takeIf(::validAlbumId)?.let { return it }
        }
        return playlistId(link)?.let { "VL$it" }
    }

    fun watchUrl(id: String) = "$SITE/watch?v=$id"

    /** Searches YouTube for music videos. Only the video search is read; channels and playlists are skipped. */
    suspend fun search(query: String, limit: Int = 15): List<Track> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = buildJsonObject {
            web()
            put("query", q)
        }
        val root = post("search", body, WEB_AGENT, "1", WEB_VERSION)
        return parseSearch(root, limit).map { track(it.id, it.title, it.channel, it.seconds) }
    }

    /** Albums, EPs and singles that YouTube Music has for [query]. */
    suspend fun searchAlbums(query: String, limit: Int = 10): List<Album> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = buildJsonObject {
            music()
            put("query", q)
            put("params", ALBUM_FILTER)
        }
        return parseAlbums(musicPost("search", body), limit)
    }

    fun parseAlbums(root: JsonElement, limit: Int = 10): List<Album> {
        val kinds = RELEASE_KINDS.split(',')
        val found = mutableListOf<Album>()
        for (shelf in all(root, "musicShelfRenderer")) {
            for (row in shelf["contents"].items) {
                val item = row["musicResponsiveListItemRenderer"] ?: continue
                val id = item["navigationEndpoint"]?.get("browseEndpoint")?.get("browseId").text?.takeIf { it.startsWith("MPREb_") } ?: continue
                val columns = item["flexColumns"].items.map { runs(it["musicResponsiveListItemFlexColumnRenderer"]?.get("text")) }
                val title = columns.getOrNull(0).orEmpty()
                if (title.isBlank()) continue
                // The second line reads "Album • Daft Punk • 2013".
                val parts = columns.getOrNull(1).orEmpty().split("•").map { it.trim() }.filter { it.isNotEmpty() }
                val year = parts.firstOrNull { YEAR.matches(it) }
                val artist = parts.filter { it != year && it.lowercase() !in kinds }.joinToString(", ")
                val art = thumb(item["thumbnail"]?.get("musicThumbnailRenderer")?.get("thumbnail")?.get("thumbnails"))
                found += Album("yt:$id", title, artist.ifBlank { "YouTube" }, art = art, year = year)
            }
        }
        return found.distinctBy { it.id }.take(limit)
    }

    /** An album (`MPREb_…`) or a playlist (`VL…`) with its songs, in order. */
    suspend fun album(key: String): Pair<Album, List<Track>> =
        if (key.startsWith("MPREb_")) musicAlbum(key) else playlist(key.removePrefix("VL"))

    private suspend fun musicAlbum(id: String): Pair<Album, List<Track>> {
        val root = musicPost("browse", buildJsonObject { music(); put("browseId", id) })
        val header = all(root, "musicResponsiveHeaderRenderer").firstOrNull()
        if (header == null) {
            val alert = alertMessage(root)
            error(if (alert != null) "YouTube couldn't open this album: $alert" else "This album is no longer available")
        }
        val title = runs(header["title"]).ifBlank { "Untitled album" }
        val artist = runs(header["straplineTextOne"]).ifBlank { "YouTube" }
        val subtitle = runs(header["subtitle"]).split("•").map { it.trim() }.filter { it.isNotEmpty() }
        val year = subtitle.firstOrNull { YEAR.matches(it) }
        val kind = subtitle.firstOrNull { it.lowercase() in RELEASE_TYPES }?.lowercase()?.replaceFirstChar { it.uppercase() }
        val art = thumb(header["thumbnail"]?.get("musicThumbnailRenderer")?.get("thumbnail")?.get("thumbnails"))
        val album = Album("yt:$id", title, artist, art = art, year = year)
        val tracks = parseAlbumTracks(root, album, kind)
        if (tracks.isEmpty()) error("This album has no playable songs")
        return album to tracks
    }

    /** The song rows of an album page. Each row is a title, artist, play count, length and video id. */
    private val RELEASE_TYPES = setOf("album", "single", "ep", "compilation", "live", "soundtrack")

    fun parseAlbumTracks(root: JsonElement, album: Album, releaseType: String? = null): List<Track> =
        all(root, "musicResponsiveListItemRenderer").mapNotNull { row ->
            val columns = row["flexColumns"].items.map { runs(it["musicResponsiveListItemFlexColumnRenderer"]?.get("text")) }
            val title = columns.getOrNull(0).orEmpty()
            val videoId = row["playlistItemData"]?.get("videoId").text?.takeIf(::validId) ?: return@mapNotNull null
            if (title.isBlank()) return@mapNotNull null
            val artist = columns.getOrNull(1).orEmpty().substringBefore("•").trim().ifBlank { album.artist }
            val length = runs(row["fixedColumns"].items.firstOrNull()?.get("musicResponsiveListItemFixedColumnRenderer")?.get("text"))
            Track(
                id = "yt:$videoId", title = title, artist = artist, album = album.title, albumId = album.id, art = album.art,
                durationMs = (seconds(length) ?: 0L) * 1000, canSave = true, page = watchUrl(videoId),
                albumArtist = album.artist.takeIf { it.isNotBlank() && it != "YouTube" },
                releaseDate = album.year, releaseType = releaseType,
                metadataSource = "YouTube" + (if (album.year != null) " Music" else ""),
            )
        }.distinctBy { it.id }

    /** A playlist or album from an ordinary YouTube list link, read a page of songs at a time. */
    suspend fun playlist(id: String): Pair<Album, List<Track>> {
        if (!validPlaylistId(id)) error("That isn't a YouTube playlist link")
        val root = try {
            post("browse", buildJsonObject { web(); put("browseId", "VL$id") }, WEB_AGENT, "1", WEB_VERSION)
        } catch (e: HttpError) {
            if (e.code == 400 || e.code == 404) error("This playlist isn't available. It may be private, deleted or unsupported.")
            throw e
        }
        val videos = videoLockups(root).toMutableList()
        val seen = videos.mapNotNullTo(mutableSetOf()) { it["contentId"].text }
        var token = continuation(root)
        // The first page normally holds every song. A very long list carries on in a continuation;
        // recommended playlists travel in the same shape, so only a page that adds new songs is kept.
        var pages = 0
        while (token != null && pages < MAX_PLAYLIST_PAGES) {
            val next = attempt {
                post("browse", buildJsonObject { web(); put("continuation", token) }, WEB_AGENT, "1", WEB_VERSION)
            } ?: break
            val more = videoLockups(next).filter { it["contentId"].text?.let { videoId -> seen.add(videoId) } == true }
            if (more.isEmpty()) break
            videos += more
            token = continuation(next)
            pages++
        }
        if (videos.isEmpty()) {
            val alert = alertMessage(root)
            error(if (alert != null) "YouTube couldn't open this playlist: $alert" else "This playlist has no playable songs, or it is private or unavailable")
        }
        return parsePlaylist(root, videos, id)
    }

    fun parsePlaylist(root: JsonElement, videos: List<JsonElement>, id: String): Pair<Album, List<Track>> {
        val micro = root["microformat"]?.get("microformatDataRenderer")
        val header = all(root, "playlistHeaderRenderer").firstOrNull()
        val title = micro?.get("title").text
            ?: header?.get("title")?.let { it["simpleText"].text ?: runs(it) }
            ?: all(root, "playlistMetadataRenderer").firstOrNull()?.get("title").text
            ?: "YouTube playlist"
        val owner = header?.get("subtitle")?.let { it["simpleText"].text ?: runs(it) }?.substringBefore("•")?.trim()?.takeIf { it.isNotEmpty() }
            ?: all(root, "videoOwnerRenderer").firstOrNull()?.let { runs(it["title"]) }?.takeIf { it.isNotBlank() }
            ?: "YouTube"
        var album = Album("yt:VL$id", title, owner.removeSuffix(" - Topic").trim(), art = thumb(micro?.get("thumbnail")?.get("thumbnails")), isPlaylist = !id.startsWith("OLAK5uy_"))
        val tracks = videos.mapNotNull { lock ->
            val videoId = lock["contentId"].text?.takeIf(::validId) ?: return@mapNotNull null
            val meta = lock["metadata"]?.get("lockupMetadataViewModel") ?: return@mapNotNull null
            val name = meta["title"]?.get("content").text ?: return@mapNotNull null
            val channel = meta["metadata"]?.get("contentMetadataViewModel")?.get("metadataRows").items.firstOrNull()
                ?.get("metadataParts").items.firstOrNull()?.get("text")?.get("content").text.orEmpty()
            val length = all(lock, "thumbnailBadgeViewModel").firstNotNullOfOrNull { seconds(it["text"].text) } ?: 0L
            track(videoId, name, channel, length).copy(album = album.title, albumId = album.id, durationMs = length * 1000)
        }.distinctBy { it.id }.let { list -> list.map { if (album.art != null) it.copy(art = album.art) else it } }
        if (album.art == null) album = album.copy(art = tracks.firstOrNull()?.art)
        return album to tracks
    }

    private fun videoLockups(root: JsonElement): List<JsonElement> = all(root, "lockupViewModel").filter {
        it["contentType"].text == "LOCKUP_CONTENT_TYPE_VIDEO" && it["contentId"].text?.let(::validId) == true
    }

    private fun continuation(root: JsonElement): String? {
        for (command in all(root, "continuationCommand")) {
            command["token"].text?.let { return it }
            command["innertubeCommand"]?.get("continuationCommand")?.get("token").text?.let { return it }
        }
        return null
    }

    private fun alertMessage(root: JsonElement): String? =
        all(root, "alertRenderer").firstNotNullOfOrNull { alert ->
            runs(alert["text"]).ifBlank { alert["text"]?.get("simpleText").text.orEmpty() }.takeIf { it.isNotBlank() }
        }

    private fun thumb(thumbnails: JsonElement?): String? =
        thumbnails.items.maxByOrNull { it["width"].number ?: 0.0 }?.get("url").text

    private fun JsonObjectBuilder.web() {
        putJsonObject("context") {
            putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", WEB_VERSION); put("hl", "en"); put("gl", "US") }
        }
    }

    private fun JsonObjectBuilder.music() {
        putJsonObject("context") {
            putJsonObject("client") { put("clientName", "WEB_REMIX"); put("clientVersion", MUSIC_VERSION); put("hl", "en"); put("gl", "US") }
        }
    }

    private suspend fun musicPost(path: String, body: JsonObject): JsonElement = post(
        path, body, WEB_AGENT,
        mapOf("X-YouTube-Client-Name" to "67", "X-YouTube-Client-Version" to MUSIC_VERSION),
        host = MUSIC,
    )

    fun parseSearch(root: JsonElement, limit: Int = 15): List<Video> {
        val found = mutableListOf<Video>()
        // Results come as classic video rows and, in music shelves and newer layouts, as lockups in
        // the order they appear. Playlists, mixes and live items have no length and are skipped.
        fun visit(element: JsonElement?) {
            when (element) {
                is JsonObject -> {
                    element["videoRenderer"]?.let(::searchVideo)?.let { found += it }
                    element["lockupViewModel"]?.let(::searchLockup)?.let { found += it }
                    element.forEach { (name, value) ->
                        if (name != "videoRenderer" && name != "lockupViewModel") visit(value)
                    }
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        return found.distinctBy { it.id }.take(limit)
    }

    private fun searchVideo(v: JsonElement): Video? {
        val id = v["videoId"].text?.takeIf(::validId) ?: return null
        // Live broadcasts have no length and can't be fetched as a single stream.
        val seconds = seconds(v["lengthText"]?.get("simpleText").text) ?: return null
        val title = runs(v["title"]).ifEmpty { v["title"]?.get("simpleText").text.orEmpty() }
        if (title.isBlank()) return null
        val channel = runs(v["ownerText"]).ifEmpty { runs(v["longBylineText"]) }.ifEmpty { runs(v["shortBylineText"]) }
        return Video(id, title, channel, seconds)
    }

    private fun searchLockup(lock: JsonElement): Video? {
        if (lock["contentType"].text != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = lock["contentId"].text?.takeIf(::validId) ?: return null
        val meta = lock["metadata"]?.get("lockupMetadataViewModel") ?: return null
        val title = meta["title"]?.get("content").text ?: return null
        val channel = meta["metadata"]?.get("contentMetadataViewModel")?.get("metadataRows").items.firstOrNull()
            ?.get("metadataParts").items.firstOrNull()?.get("text")?.get("content").text.orEmpty()
        val seconds = all(lock, "thumbnailBadgeViewModel").firstNotNullOfOrNull { seconds(it["text"].text) } ?: return null
        return Video(id, title, channel, seconds)
    }

    /** Metadata and a playable address for one video, both from the same lookup. */
    suspend fun resolve(id: String): Pair<Track, String> {
        if (!validId(id)) error("That isn't a YouTube video link")
        val root = player(id)
        val details = root["videoDetails"]
        val title = details?.get("title").text ?: "Untitled"
        val channel = details?.get("author").text ?: "YouTube"
        val length = details?.get("lengthSeconds").text?.toLongOrNull() ?: 0L
        val url = stream(root)
        saveStream(id, root, url)
        return track(id, title, channel, length) to url
    }

    suspend fun streamUrl(id: String): String {
        if (!validId(id)) error("That isn't a YouTube video link")
        savedStream(id)?.let { return it }
        val root = player(id)
        val url = stream(root)
        saveStream(id, root, url)
        return url
    }

    /**
     * Finds a playable response. The creator client hands out direct AAC audio even without a
     * visitor, so a cold start skips the watch page; if it is refused, the vision client is tried
     * with the remembered or a freshly read visitor, then the headset client. YouTube gates one
     * client or visitor without warning; another one usually works.
     */
    private suspend fun player(id: String): JsonElement {
        var lastRoot: JsonElement? = null
        var lastError: Exception? = null
        suspend fun tryBrowser(browser: Browser, token: String?): JsonElement? = try {
            val root = request(id, browser, token)
            lastRoot = root
            if (root["playabilityStatus"]?.get("status").text == "OK" && parseStream(root) != null) root else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
            null
        }

        val (vision, headset, creator) = BROWSERS
        var root = tryBrowser(creator, null)
        if (root == null) visitor?.let { token -> root = tryBrowser(vision, token) }
        if (root == null) {
            val before = visitor
            val fresh = freshVisitor(id)
            if (fresh != null && fresh != before) root = tryBrowser(vision, fresh)
            if (root == null) {
                val token = fresh ?: visitor
                if (token != null) {
                    root = tryBrowser(creator, token)
                    if (root == null) root = tryBrowser(headset, token)
                }
            }
        }
        if (root != null) return root
        val why = lastRoot?.get("playabilityStatus")?.get("reason").text
        when {
            why?.contains("bot", ignoreCase = true) == true ->
                throw IOException("YouTube asked to check this connection. Try again in a moment.")
            why?.contains("age", ignoreCase = true) == true ->
                throw IOException("YouTube needs an age check for this video, so it can't be played here.")
            lastRoot?.get("videoDetails")?.get("isLiveContent").flag == true ->
                throw IllegalStateException("Live streams can't be played as a song")
            lastRoot?.get("streamingData") != null ->
                throw IllegalStateException("This video has no audio the app can play")
            !why.isNullOrBlank() -> throw IllegalStateException(why)
            lastError is HttpError -> throw lastError as HttpError
            else -> throw IOException("Couldn't reach YouTube. Check your connection and try again.", lastError)
        }
    }

    private suspend fun request(id: String, browser: Browser, visitorData: String?): JsonElement {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    browser.context(this)
                    put("hl", "en"); put("gl", "US")
                    if (visitorData != null) put("visitorData", visitorData)
                }
            }
            put("videoId", id)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val headers = mutableMapOf("X-YouTube-Client-Name" to browser.number, "X-YouTube-Client-Version" to browser.version)
        if (visitorData != null) headers["X-Goog-Visitor-Id"] = visitorData
        return post("player", body, browser.agent, headers)
    }

    /** The watch page carries a visitor id YouTube expects to see again when a stream is requested. */
    private suspend fun freshVisitor(id: String): String? {
        val request = Request.Builder().url(watchUrl(id)).header("User-Agent", AGENT).header("Accept-Language", "en-US,en;q=0.9").build()
        val found = try {
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) return@use null
                // The id sits in the first part of the page, so avoid keeping the whole megabyte in memory.
                val prefix = response.peekBody(VISITOR_PEEK).string()
                visitorFromPage(prefix) ?: visitorFromPage(response.body.string())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (found != null) visitor = found
        return found
    }

    fun visitorFromPage(page: String): String? = VISITOR.find(page)?.groupValues?.get(1)
        ?.replace("\\u003d", "=")?.replace("\\u003D", "=")
        ?.replace("\\u0026", "&")?.replace("\\/", "/")

    private suspend fun post(path: String, body: JsonObject, agent: String, clientName: String, clientVersion: String, visitorData: String? = null): JsonElement {
        val headers = mutableMapOf("X-YouTube-Client-Name" to clientName, "X-YouTube-Client-Version" to clientVersion)
        if (visitorData != null) headers["X-Goog-Visitor-Id"] = visitorData
        return post(path, body, agent, headers)
    }

    private suspend fun post(path: String, body: JsonObject, agent: String, headers: Map<String, String>, host: String = SITE): JsonElement {
        var failure: Exception? = null
        for (attempt in 0..1) {
            try {
                val builder = Request.Builder().url("$host/youtubei/v1/$path?prettyPrint=false")
                    .header("User-Agent", agent).header("Origin", host).header("Referer", "$host/")
                    .post(body.toString().toRequestBody(JSON))
                headers.forEach { (key, value) -> builder.header(key, value) }
                // Uses this source's own client, which keeps lookup and playback on the same address family.
                client.newCall(builder.build()).await().use { response ->
                    val text = response.body.string()
                    if (!response.isSuccessful) throw HttpError(response.code, httpMessage(response.code))
                    val root = AppJson.parseToJsonElement(text.ifBlank { "null" })
                    // Search, music and player answers all carry a visitor YouTube accepts for playback.
                    root["responseContext"]?.get("visitorData").text?.let { visitor = it }
                    return root
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val transient = e is IOException && (e !is HttpError || e.code == 408 || e.code == 429 || e.code >= 500)
                if (!transient || attempt == 1) throw e
                failure = e
                delay(if (e is HttpError && e.code == 429) 1_000L else 300L)
            }
        }
        throw failure ?: IOException("YouTube didn't answer")
    }

    fun httpMessage(code: Int): String = when (code) {
        429 -> "YouTube is getting too many requests. Try again in a moment."
        408, 500, 502, 503, 504 -> "YouTube is having trouble right now. Try again in a moment."
        404 -> "YouTube couldn't find that."
        else -> "YouTube refused the request ($code)"
    }

    /**
     * The best audio-only stream the response offers. Formats without an address are skipped: those
     * need a player script the app doesn't run. Surround codecs are skipped too because most phones
     * can't decode them. If only video with sound is offered, the smallest one is taken.
     */
    fun parseStream(root: JsonElement): String? {
        val data = root["streamingData"] ?: return null
        fun direct(format: JsonElement) = format["url"].text?.startsWith("https://") == true
        fun audioOnly(format: JsonElement): Boolean {
            val mime = format["mimeType"].text ?: return false
            return mime.startsWith("audio/") && !SURROUND.containsMatchIn(mime) && direct(format)
        }
        val audio = data["adaptiveFormats"].items.filter(::audioOnly).maxByOrNull { it["bitrate"].number ?: 0.0 }
        if (audio != null) return audio["url"].text
        // Progressive formats carry sound and picture together, so only the sound is used.
        fun carriesAudio(format: JsonElement): Boolean {
            if (!direct(format)) return false
            val mime = format["mimeType"].text.orEmpty()
            return format["audioQuality"].text != null || format["audioChannels"].number != null || AUDIO_IN_MUXED.containsMatchIn(mime)
        }
        return data["formats"].items.filter(::carriesAudio).minByOrNull { it["bitrate"].number ?: Double.MAX_VALUE }?.get("url").text
    }

    private fun stream(root: JsonElement): String =
        parseStream(root) ?: error("This video has no audio the app can play")

    fun track(id: String, title: String, channel: String, seconds: Long) = Track(
        id = "yt:$id",
        title = cleanTitle(title, channel),
        artist = artistName(channel),
        art = "https://i.ytimg.com/vi/$id/mqdefault.jpg",
        durationMs = seconds * 1000,
        canSave = true,
        page = watchUrl(id),
    )

    fun artistName(channel: String) = channel.trim().removeSuffix(" - Topic").trim().ifEmpty { "YouTube" }

    /** Drops upload clutter like "(Official Video)" and a leading "Artist - " so the song's name is left. */
    fun cleanTitle(title: String, channel: String): String {
        var clean = LyricsSource.cleanTitle(title)
        val artist = artistName(channel)
        if (artist != "YouTube") {
            val prefix = Regex("^" + Regex.escape(artist) + "\\s*[-–—:]\\s*", RegexOption.IGNORE_CASE)
            clean = clean.replace(prefix, "")
        }
        return clean.ifBlank { title }
    }

    /** "5:40" or "1:03:24" as seconds. */
    fun seconds(text: String?): Long? {
        val parts = text?.trim()?.split(':') ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        var total = 0L
        for (part in parts) {
            val n = part.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            total = total * 60 + n
        }
        return total
    }

    // Runs are pieces of one sentence, so they are joined untrimmed; trimming each would glue words together.
    private fun runs(element: JsonElement?): String =
        (element?.get("runs") as? JsonArray).orEmpty().joinToString("") { run ->
            ((run as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty()
        }.trim()

    private fun all(element: JsonElement?, key: String): List<JsonElement> = mutableListOf<JsonElement>().also { collect(element, key, it) }

    private fun collect(element: JsonElement?, key: String, out: MutableList<JsonElement>) {
        when (element) {
            is JsonObject -> element.forEach { (name, value) -> if (name == key) out.add(value) else collect(value, key, out) }
            is JsonArray -> element.forEach { collect(it, key, out) }
            else -> Unit
        }
    }
}
