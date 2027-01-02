package app.stratos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/**
 * A playable recording. [id] starts with its source ("audius:", "ia:", "server:", "yt:", "link:", "local:"),
 * so a saved reference can always be resolved again. Stream addresses are never stored because they expire.
 *
 * Everything after [page] is optional detail. Sources fill in what they natively know, and the rest can be
 * enriched on demand from open music databases; older stored tracks without these fields still decode.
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
    val albumArtist: String? = null,
    /** ISO date or year, such as "2013-05-17" or "1997". */
    val releaseDate: String? = null,
    /** Album, Single, EP, Live, Compilation, Soundtrack... */
    val releaseType: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val mood: String? = null,
    val bpm: Int? = null,
    val musicalKey: String? = null,
    val isrc: String? = null,
    val label: String? = null,
    val copyright: String? = null,
    val explicit: Boolean? = null,
    /** Roles and people, such as "Producer: Someone" or "Composer: Someone". */
    val credits: List<String> = emptyList(),
    /** MusicBrainz recording id. */
    val mbid: String? = null,
    /** MusicBrainz release id for the album or single this recording first appeared on. */
    val releaseMbid: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    /** How many tracks the release has, when known. */
    val trackCount: Int? = null,
    /** How many discs the release has, when known. */
    val discCount: Int? = null,
    /** Where the extra details came from, such as "MusicBrainz, iTunes". */
    val metadataSource: String? = null,
    /** When the extra details were last looked up, in epoch milliseconds. Zero means never. */
    val enrichedAt: Long = 0L,
    val albumSlot: AlbumSlot? = null,
    val otherAlbums:List<AlbumMembership> = emptyList(),
    val showId: String? = null,
    val chapters: List<Chapter> = emptyList(),
) {
    val source get() = sourceName(id)
    val isEpisode get() = releaseType == "Podcast episode"
    val isLocal get() = id.startsWith("local:")

    /** The year the song or release came out, read from [releaseDate]. */
    val releaseYear: Int? get() = YEAR.find(releaseDate.orEmpty())?.value?.toIntOrNull()

    /** A loose time period for the song, like "The '90s" or "The 2010s". */
    val era: String? get() = releaseYear?.let { year ->
        when {
            year < 1960 -> "The ${year / 10 * 10}s"
            year < 2000 -> "The '${(year % 100 / 10 * 10).toString().padStart(2, '0')}s"
            else -> "The ${year / 10 * 10}s"
        }
    }

    /** All the genres and descriptive tags together, without repeats. */
    val allGenres: List<String> get() = (genres + listOfNotNull(genre) + tags).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    companion object { private val YEAR = Regex("""\b(1[5-9]\d{2}|20\d{2})\b""") }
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
    "yt" -> "YouTube Music"
    "local" -> "This device"
    "link" -> "Link"
    else -> "Unknown"
}
