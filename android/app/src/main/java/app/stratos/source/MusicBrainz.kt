package app.stratos.source

import app.stratos.data.Track

/** Fills in album details and artwork for imported files. */
object MusicBrainz {
    suspend fun complete(track: Track): Track? {
        fun quoted(s: String) = "\"" + s.replace(Regex("""["\\]"""), " ") + "\""
        val query = "recording:${quoted(track.title)}" +
            if (track.artist == "Unknown artist") "" else " AND artist:${quoted(track.artist)}"
        val hit = Http.json(url("https://musicbrainz.org/ws/2/recording", "query" to query, "fmt" to "json", "limit" to "5"))["recordings"].items
            .firstOrNull { (it["score"].number ?: 0.0) >= 90 } ?: return null
        val release = hit["releases"].items.let { all -> all.firstOrNull { it["status"].text == "Official" } ?: all.firstOrNull() }
        return track.copy(
            title = hit["title"].text ?: track.title,
            artist = hit["artist-credit"].items.joinToString("") { (it["name"].text ?: "") + (it["joinphrase"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() }.ifBlank { track.artist },
            album = track.album ?: release["title"].text,
            art = track.art ?: release["id"].text?.let { "https://coverartarchive.org/release/$it/front-500" },
        )
    }
}
