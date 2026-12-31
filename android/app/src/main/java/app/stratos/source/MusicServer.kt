package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.Artist
import app.stratos.data.Server
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest
import java.util.UUID

/** Any server that speaks the Subsonic API: Navidrome, Funkwhale, Gonic, Airsonic and others. */
class MusicServer(private val server: Server) {
    private fun address(method: String, vararg query: Pair<String, String?>): okhttp3.HttpUrl {
        val salt = UUID.randomUUID().toString().take(8)
        val token = MessageDigest.getInstance("MD5").digest((server.password + salt).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return url(
            server.url.trimEnd('/') + "/rest/$method.view",
            "u" to server.user, "t" to token, "s" to salt, "v" to "1.16.1", "c" to "stratos", "f" to "json", *query,
        )
    }

    private suspend fun call(method: String, vararg query: Pair<String, String?>): JsonElement? {
        val root = Http.json(address(method, *query))["subsonic-response"]
        if (root["status"].text != "ok") error(root["error"]["message"].text ?: "That address isn't a compatible music server")
        return root
    }

    suspend fun check() { call("ping") }

    data class Found(val tracks: List<Track>, val albums: List<Album>, val artists: List<Artist>)

    suspend fun search(q: String): Found {
        val r = call("search3", "query" to q, "songCount" to "25", "albumCount" to "12", "artistCount" to "8")["searchResult3"]
        return Found(r["song"].items.mapNotNull(::track), r["album"].items.mapNotNull(::album), r["artist"].items.mapNotNull(::artist))
    }

    suspend fun newest() = call("getAlbumList2", "type" to "newest", "size" to "12")["albumList2"]["album"].items.mapNotNull(::album)

    suspend fun album(id: String): Pair<Album, List<Track>> {
        val a = call("getAlbum", "id" to id)["album"]
        return (album(a) ?: error("Album not found")) to a["song"].items.mapNotNull(::track)
    }

    suspend fun artist(id: String): Pair<Artist, List<Album>> {
        val a = call("getArtist", "id" to id)["artist"]
        return (artist(a) ?: error("Artist not found")) to a["album"].items.mapNotNull(::album)
    }

    fun streamUrl(id: String) = address("stream", "id" to id).toString()
    fun coverUrl(id: String) = address("getCoverArt", "id" to id, "size" to "600").toString()

    private fun track(s: JsonElement): Track? {
        val genre = s["genre"].text
        return Track(
            id = "server:${s["id"].text}", title = s["title"].text ?: "Untitled", artist = s["artist"].text ?: "Unknown artist",
            artistId = s["artistId"].text?.let { "server:$it" }, album = s["album"].text, albumId = s["albumId"].text?.let { "server:$it" },
            art = cover(s), durationMs = ((s["duration"].number ?: 0.0) * 1000).toLong(), genre = genre, canSave = true,
            page = s["path"].text,
            albumArtist = s["displayAlbumArtist"].text ?: s["albumArtist"].text,
            releaseDate = s["year"].text?.takeIf { it.matches(Regex("""\d{4}(-\d{2}(-\d{2})?)?""")) },
            genres = listOfNotNull(genre),
            tags = s["moods"].items.mapNotNull { it.text }.take(6),
            bpm = s["bpm"].number?.toInt()?.takeIf { it > 0 },
            musicalKey = s["musicalKey"].text,
            explicit = when (s["explicitStatus"].text) {
                "explicit" -> true
                "clean" -> false
                else -> null
            },
            isrc = s["isrc"].text,
            label = s["recordLabel"].text,
            credits = s["contributors"].items.mapNotNull { c ->
                val name = c["artist"]?.get("name").text ?: return@mapNotNull null
                val role = c["role"].text ?: return@mapNotNull null
                "${role.replaceFirstChar { it.uppercase() }}: $name"
            }.distinct().take(12),
            trackNumber = s["track"].number?.toInt()?.takeIf { it > 0 },
            discNumber = s["discNumber"].number?.toInt()?.takeIf { it > 0 },
            metadataSource = "Your server",
        ).takeIf { s["id"].text != null }
    }

    private fun album(a: JsonElement?) = a["id"].text?.let {
        Album("server:$it", a["name"].text ?: "Untitled", a["artist"].text ?: "Unknown artist", a["artistId"].text?.let { id -> "server:$id" }, cover(a), a["year"].text)
    }
    private fun artist(a: JsonElement?) = a["id"].text?.let { Artist("server:$it", a["name"].text ?: "Unknown artist", cover(a)) }

    /** Stored without credentials. [Catalog.art] signs the address when an image is loaded. */
    private fun cover(e: JsonElement?) = e["coverArt"].text?.let { "server-art:$it" }
}
