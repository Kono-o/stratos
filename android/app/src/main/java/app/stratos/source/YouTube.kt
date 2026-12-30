package app.stratos.source

import app.stratos.data.AppJson
import app.stratos.data.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * YouTube as a source: search, streaming and saving.
 *
 * YouTube only lets the connection that asked for a stream play it, so everything here runs on the phone.
 * The requests are the same ones yt-dlp makes with a TV-style client that needs no JavaScript challenge.
 * Stream addresses are handed out fresh on every play and never stored.
 */
object YouTube {
    private const val SITE = "https://www.youtube.com"
    private const val WEB_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val WEB_VERSION = "2.20260708.00.00"
    private const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private const val CLIENT = "VISIONOS"
    private const val CLIENT_ID = "101"
    private const val CLIENT_VERSION = "1.02"
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client = Http.media.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    @Volatile private var visitor: String? = null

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

    fun watchUrl(id: String) = "$SITE/watch?v=$id"

    /** Searches YouTube for music videos. Only the video search is read; channels and playlists are skipped. */
    suspend fun search(query: String, limit: Int = 15): List<Track> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", WEB_VERSION); put("hl", "en"); put("gl", "US") } }
            put("query", q)
        }
        val root = post("search", body, WEB_AGENT, "1", WEB_VERSION)
        root["responseContext"]?.get("visitorData").text?.let { visitor = it }
        return parseSearch(root, limit).map { track(it.id, it.title, it.channel, it.seconds) }
    }

    fun parseSearch(root: JsonElement, limit: Int = 15): List<Video> {
        val found = mutableListOf<JsonElement>()
        collect(root, "videoRenderer", found)
        return found.mapNotNull { v ->
            val id = v["videoId"].text?.takeIf(::validId) ?: return@mapNotNull null
            // Live broadcasts have no length and can't be fetched as a single stream.
            val seconds = seconds(v["lengthText"]?.get("simpleText").text) ?: return@mapNotNull null
            val title = runs(v["title"]).ifEmpty { v["title"]?.get("simpleText").text.orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            val channel = runs(v["ownerText"]).ifEmpty { runs(v["longBylineText"]) }.ifEmpty { runs(v["shortBylineText"]) }
            Video(id, title, channel, seconds)
        }.distinctBy { it.id }.take(limit)
    }

    /** Metadata and a playable address for one video, both from the same lookup. */
    suspend fun resolve(id: String): Pair<Track, String> {
        if (!validId(id)) error("That isn't a YouTube video link")
        val root = player(id)
        val details = root["videoDetails"]
        val title = details?.get("title").text ?: "Untitled"
        val channel = details?.get("author").text ?: "YouTube"
        val length = details?.get("lengthSeconds").text?.toLongOrNull() ?: 0L
        return track(id, title, channel, length) to stream(root)
    }

    suspend fun streamUrl(id: String): String = stream(player(id))

    private suspend fun player(id: String): JsonElement {
        var stale = visitor
        var root = request(id, stale)
        if (root["playabilityStatus"]?.get("status").text != "OK") {
            // A visitor id that has gone stale is the usual reason a video suddenly won't load.
            stale = freshVisitor(id)
            root = request(id, stale)
        }
        if (root["playabilityStatus"]?.get("status").text != "OK") {
            val why = root["playabilityStatus"]?.get("reason").text.orEmpty()
            error(
                when {
                    why.contains("bot", ignoreCase = true) -> "YouTube asked to check this connection. Try again in a moment."
                    why.isNotBlank() -> why
                    else -> "This video can't be played"
                },
            )
        }
        return root
    }

    private suspend fun request(id: String, visitorData: String?): JsonElement {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", CLIENT); put("clientVersion", CLIENT_VERSION)
                    put("deviceMake", "Apple"); put("deviceModel", "RealityDevice17,1")
                    put("userAgent", AGENT); put("osName", "visionOS"); put("osVersion", "26.5.23O471")
                    put("hl", "en"); put("gl", "US")
                    if (visitorData != null) put("visitorData", visitorData)
                }
            }
            put("videoId", id)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val headers = mutableMapOf("X-YouTube-Client-Name" to CLIENT_ID, "X-YouTube-Client-Version" to CLIENT_VERSION)
        if (visitorData != null) headers["X-Goog-Visitor-Id"] = visitorData
        return post("player", body, AGENT, headers)
    }

    /** The watch page carries a visitor id YouTube expects to see again when a stream is requested. */
    private suspend fun freshVisitor(id: String): String? {
        val request = Request.Builder().url(watchUrl(id)).header("User-Agent", AGENT).header("Accept-Language", "en-US,en;q=0.9").build()
        val html = runCatching { client.newCall(request).await().use { if (it.isSuccessful) it.body.string() else "" } }.getOrDefault("")
        val found = Regex("\"(?:visitorData|VISITOR_DATA)\":\"(.*?)\"").find(html)?.groupValues?.get(1)
            ?.replace("\\u003d", "=")?.replace("\\u0026", "&")?.replace("\\/", "/")
        visitor = found
        return found
    }

    private suspend fun post(path: String, body: JsonObject, agent: String, clientName: String, clientVersion: String, visitorData: String? = null): JsonElement {
        val headers = mutableMapOf("X-YouTube-Client-Name" to clientName, "X-YouTube-Client-Version" to clientVersion)
        if (visitorData != null) headers["X-Goog-Visitor-Id"] = visitorData
        return post(path, body, agent, headers)
    }

    private suspend fun post(path: String, body: JsonObject, agent: String, headers: Map<String, String>): JsonElement {
        val builder = Request.Builder().url("$SITE/youtubei/v1/$path?prettyPrint=false")
            .header("User-Agent", agent).header("Origin", SITE).header("Referer", "$SITE/")
            .post(body.toString().toRequestBody(JSON))
        headers.forEach { (key, value) -> builder.header(key, value) }
        // Uses this source's own client, which keeps lookup and playback on the same address family.
        client.newCall(builder.build()).await().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) throw HttpError(response.code, text.take(200).ifBlank { "YouTube refused the request (${response.code})" })
            return AppJson.parseToJsonElement(text.ifBlank { "null" })
        }
    }

    /**
     * The best audio-only stream the response offers. Formats without an address are skipped: those
     * need a player script the app doesn't run.
     */
    fun parseStream(root: JsonElement): String? {
        val data = root["streamingData"] ?: return null
        fun playable(format: JsonElement) = format["url"].text?.startsWith("https://") == true
        val audio = data["adaptiveFormats"].items
            .filter { playable(it) && it["mimeType"].text?.startsWith("audio/") == true }
            .maxByOrNull { it["bitrate"].number ?: 0.0 }
        if (audio != null) return audio["url"].text
        // Progressive formats carry sound and picture together.
        return data["formats"].items.filter(::playable).maxByOrNull { it["bitrate"].number ?: 0.0 }?.get("url").text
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

    private fun collect(element: JsonElement?, key: String, out: MutableList<JsonElement>) {
        when (element) {
            is JsonObject -> element.forEach { (name, value) -> if (name == key) out.add(value) else collect(value, key, out) }
            is JsonArray -> element.forEach { collect(it, key, out) }
            else -> Unit
        }
    }
}
