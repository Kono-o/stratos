package app.stratos.cloud

import app.stratos.BuildConfig
import app.stratos.data.Album
import app.stratos.data.Artist
import app.stratos.data.Track
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** How a shared link's picture looks. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CardLook(@EncodeDefault val style: String = "case", @EncodeDefault val colour: String = "#e62b3e", @EncodeDefault val paper: String = "black")

@Serializable
data class LinkSong(val id: String, val title: String, val artist: String, val art: String? = null, val durationMs: Long = 0) {
    fun track() = Track(id, title, artist, art = art, durationMs = durationMs, canSave = id.startsWith("yt:"))
}

/** Something to share, and the choices made about it. The server reads playlists, people and parties from what it knows itself. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LinkDraft(
    val kind: String, val target: String, val title: String = "", val subtitle: String = "", val art: String? = null, val tracks: List<LinkSong> = emptyList(),
    val look: CardLook = CardLook(), val note: String = "", val start: Int = 0, @EncodeDefault val signed: Boolean = true, val slug: String? = null, val hours: Int? = null,
)

/** One of the links somebody made, with how often it was used. */
@Serializable
data class MadeLink(
    val slug: String, val url: String, val kind: String, val target: String, val title: String, val subtitle: String = "", val art: String? = null, val note: String = "", val start: Int = 0,
    val signed: Boolean = true, val look: CardLook = CardLook(), val expiresAt: Long? = null, val at: Long = 0, val views: Int = 0, val plays: Int = 0,
)

/** What's behind a link somebody else sent. */
@Serializable
data class OpenedLink(
    val kind: String, val target: String, val title: String, val subtitle: String = "", val art: String? = null, val tracks: List<LinkSong> = emptyList(), val count: Int = 0,
    val note: String = "", val start: Int = 0, val by: Sender? = null,
) { @Serializable data class Sender(val handle: String, val name: String) }

@Serializable data class Privacy(val messages: String = "everyone", val invites: String = "everyone", val listed: Boolean = true)

/** Addresses that open in the app, and what each of them means. */
sealed interface Address {
    data class Link(val slug: String) : Address
    data class Song(val id: String) : Address
    data class Playlist(val id: String) : Address
    data class Person(val handle: String) : Address

    companion object {
        private val SLUG = Regex("[a-z0-9][a-z0-9-]{1,38}[a-z0-9]")
        private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        private val UUID = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        private val HANDLE = Regex("[a-z0-9_]{3,24}")

        /** Reads https links to this build's own site, "stratos://open/…" from its pages, and the "stratos://playlist/…" of earlier versions. */
        fun of(text: String, site: String = BuildConfig.SITE_URL): Address? {
            val address = text.trim()
            if (address.startsWith("stratos://playlist/")) return address.substringAfterLast('/').takeIf(UUID::matches)?.let(::Playlist)
            val path = when {
                address.startsWith("stratos://open/") -> address.removePrefix("stratos://open/")
                site.isNotEmpty() && address.startsWith("$site/", true) -> address.substring(site.length + 1)
                else -> return null
            }
            val query = path.substringAfter('?', "").substringBefore('#')
            val parts = path.substringBefore('?').substringBefore('#').trimEnd('/').split('/')
            val first = parts[0]; val second = parts.getOrNull(1)
            return when {
                parts.size > 2 -> null
                first.startsWith("@") && second == null -> first.drop(1).lowercase().takeIf(HANDLE::matches)?.let(::Person)
                first == "s" -> second?.lowercase()?.takeIf(SLUG::matches)?.let(::Link)
                first == "song" -> second?.takeIf(VIDEO::matches)?.let { Song("yt:$it") }
                first == "playlist" -> (second ?: query.split('&').firstOrNull { it.startsWith("id=") }?.drop(3))?.takeIf(UUID::matches)?.let(::Playlist)
                else -> null
            }
        }
    }
}

/** What can be put behind a link. Songs from this phone's own files stay out of it. */
object Shareable {
    private fun songs(tracks: List<Track>) = tracks.filter { it.id.startsWith("yt:") }.take(300).map { LinkSong(it.id, it.title, it.artist, it.art?.web(), it.durationMs.coerceAtLeast(0)) }
    private fun String.web() = takeIf { it.startsWith("https://") }
    fun track(t: Track) = LinkDraft(if (t.isEpisode) "episode" else "song", t.id, t.title, t.artist, t.art?.web(), songs(listOf(t)))
    fun album(a: Album, tracks: List<Track>) = LinkDraft(if (a.isPlaylist) "playlist" else "album", a.id, a.title, a.artist, a.art?.web(), songs(tracks))
    fun artist(a: Artist, tracks: List<Track>) = LinkDraft("artist", a.id, a.name, "Artist", (a.art ?: a.banner)?.web(), songs(tracks))
    fun playlist(id: String, name: String, tracks: List<Track>) = LinkDraft("playlist", id, name, "", tracks.firstNotNullOfOrNull { it.art?.web() }, songs(tracks))
    fun person(handle: String, name: String) = LinkDraft("profile", handle, name, "@$handle")
    fun room(id: String, name: String) = LinkDraft("party", id, name)
    fun show(id: String, name: String, tracks: List<Track>) = LinkDraft("show", id, name, "Podcast", tracks.firstNotNullOfOrNull { it.art?.web() }, songs(tracks))
}
