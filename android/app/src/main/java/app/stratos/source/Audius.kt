package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.Artist
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement

/** Audius is an open catalogue where artists publish their own music for anyone to stream. */
object Audius {
    private const val API = "https://api.audius.co/v1"
    private suspend fun list(path: String, vararg query: Pair<String, String?>) =
        Http.json(url("$API/$path", "app_name" to "stratos", *query))["data"].items

    val genres = listOf(
        "Electronic", "Hip-Hop/Rap", "Lo-Fi", "Ambient", "House", "Techno", "Drum & Bass", "Rock",
        "Alternative", "R&B/Soul", "Jazz", "Pop", "Metal", "Classical", "Soundtrack", "World",
    )

    suspend fun trending(genre: String? = null, limit: Int = 20) =
        list("tracks/trending", "genre" to genre, "time" to "week", "limit" to "$limit").mapNotNull(::track).take(limit)

    suspend fun trendingAlbums() =
        list("playlists/trending", "type" to "album", "time" to "week", "limit" to "12").mapNotNull(::album)

    suspend fun searchTracks(q: String) = list("tracks/search", "query" to q, "limit" to "30").mapNotNull(::track)
    suspend fun searchArtists(q: String) = list("users/search", "query" to q, "limit" to "12")
        .filter { (it["track_count"].number ?: 0.0) > 0 }.mapNotNull(::artist)
    suspend fun searchAlbums(q: String) = list("playlists/search", "query" to q, "limit" to "16")
        .filter { (it["track_count"].number ?: 0.0) > 0 }.mapNotNull(::album)

    suspend fun albumTracks(id: String): List<Track> = list("playlists/$id/tracks", "limit" to "200").mapNotNull(::track)
    suspend fun album(id: String): Album? = list("playlists/$id").firstOrNull()?.let(::album)
    suspend fun artist(id: String): Artist? = artist(Http.json(url("$API/users/$id", "app_name" to "stratos"))["data"])
    suspend fun artistTracks(id: String) = list("users/$id/tracks", "sort" to "plays", "limit" to "30").mapNotNull(::track)
    suspend fun artistAlbums(id: String) = list("users/$id/albums", "limit" to "20").mapNotNull(::album)

    fun streamUrl(id: String) = "$API/tracks/$id/stream?app_name=stratos"

    fun track(t: JsonElement): Track? {
        val id = t["id"].text ?: return null
        if (t["is_delete"].flag || t["is_unlisted"].flag || t["is_stream_gated"].flag || t["is_available"].text == "false") return null
        val licence = t["license"].text
        val genre = t["genre"].text
        val tags = t["tags"].text?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()?.take(10).orEmpty()
        val explicit = when (t["parental_warning_type"].text?.lowercase()) {
            "explicit" -> true
            "clean", "not_explicit" -> false
            else -> null
        }
        val contributors = t["resource_contributors"].items.mapNotNull { c ->
            val name = c.text ?: c["name"].text ?: return@mapNotNull null
            c["role"].text?.let { role -> "${role.replaceFirstChar { ch -> ch.uppercase() }}: $name" } ?: name
        }.distinct().take(12)
        val released = (t["release_date"].text ?: t["created_at"].text)?.substringBefore('T')?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
        return Track(
            id = "audius:$id",
            title = t["title"].text ?: return null,
            artist = t["user"]["name"].text ?: "Unknown artist",
            artistId = t["user"]["id"].text?.let { "audius:$it" },
            album = t["album_backlink"]["playlist_name"].text,
            art = art(t["artwork"]),
            durationMs = ((t["duration"].number ?: 0.0) * 1000).toLong(),
            genre = genre,
            licence = licence,
            canSave = isOpenLicence(licence) || (t["is_downloadable"].flag && !t["is_download_gated"].flag),
            page = t["permalink"].text?.let { "https://audius.co$it" },
            genres = listOfNotNull(genre),
            tags = tags,
            mood = t["mood"].text,
            releaseDate = released,
            isrc = t["isrc"].text,
            bpm = t["bpm"].number?.toInt()?.takeIf { it > 0 },
            musicalKey = t["musical_key"].text,
            explicit = explicit,
            copyright = t["copyright_line"].text ?: t["producer_copyright_line"].text,
            credits = contributors,
            metadataSource = "Audius",
        )
    }

    private fun album(p: JsonElement): Album? {
        if (p["is_delete"].flag || p["is_private"].flag || p["is_stream_gated"].flag) return null
        return Album(
            id = "audius:${p["id"].text ?: return null}",
            title = p["playlist_name"].text ?: return null,
            artist = p["user"]["name"].text ?: "Various artists",
            artistId = p["user"]["id"].text?.let { "audius:$it" },
            art = art(p["artwork"]),
            year = (p["release_date"].text ?: p["created_at"].text)?.take(4),
            isPlaylist = !p["is_album"].flag,
        )
    }

    private fun artist(u: JsonElement?): Artist? = Artist(
        id = "audius:${u["id"].text ?: return null}",
        name = u["name"].text ?: return null,
        art = art(u["profile_picture"]),
        banner = u["cover_photo"]["640x"].text,
        bio = u["bio"].text,
        followers = (u["follower_count"].number ?: 0.0).toInt(),
    )

    /** Audius images live on community servers that come and go. The mirrors travel in the fragment for [Mirrors]. */
    private fun art(set: JsonElement?): String? {
        val main = set["480x480"].text ?: set["1000x1000"].text ?: set["150x150"].text ?: return null
        val hosts = set["mirrors"].items.mapNotNull { it.text?.removePrefix("https://")?.trimEnd('/') }.take(3)
        return if (hosts.isEmpty()) main else "$main#${hosts.joinToString(",")}"
    }
}

/** Creative Commons and public-domain releases may be copied. Anything else needs a specific grant. */
fun isOpenLicence(licence: String?): Boolean {
    val text = licence?.trim()?.lowercase() ?: return false
    // An address counts only if it really is Creative Commons' own.
    if ("://" in text) return Regex("""^https?://(www\.)?creativecommons\.org/(licenses|publicdomain)/.+""").matches(text)
    return "creative commons" in text || "public domain" in text || Regex("""\bcc[ -](by|0)\b|\bcc0\b""").containsMatchIn(text)
}
