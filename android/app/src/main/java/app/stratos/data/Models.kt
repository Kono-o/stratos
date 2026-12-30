package app.stratos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/**
 * A playable recording. [id] starts with its source ("audius:", "ia:", "server:", "yt:", "link:", "local:"),
 * so a saved reference can always be resolved again. Stream addresses are never stored because they expire.
 */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val art: String? = null,
    val durationMs: Long = 0,
    val genre: String? = null,
    val licence: String? = null,
    /** True when the source or its licence permits keeping a copy. */
    val canSave: Boolean = false,
    val page: String? = null,
) {
    val source get() = sourceName(id)
    val isLocal get() = id.startsWith("local:")
}

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val art: String? = null,
    val year: String? = null,
    val licence: String? = null,
    /** Curated playlists from a source share this shape. */
    val isPlaylist: Boolean = false,
)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val art: String? = null,
    val banner: String? = null,
    val bio: String? = null,
    val followers: Int = 0,
)

fun sourceName(id: String) = when (id.substringBefore(':')) {
    "audius" -> "Audius"
    "ia" -> "Internet Archive"
    "server" -> "Your server"
    "yt" -> "YouTube"
    "local" -> "This device"
    "link" -> "Link"
    else -> "Unknown"
}
