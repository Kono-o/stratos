package app.stratos.source

import app.stratos.data.AppJson
import app.stratos.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Some albums have a cover that moves. Apple Music shows it on the album's public page, as a short silent film.
 * A film is only used when both the title and the artist are the same: a wrong one is worse than a still cover.
 */
class MovingCovers(private val folder: File) {
    private val lock = Mutex()
    private val seen = HashMap<String, String?>()

    /** The film for a song's album, or null when it has none. */
    suspend fun of(track: Track): String? = if (track.isEpisode || track.isLocal) null else of(track.album?.takeIf { it.isNotBlank() } ?: track.title, track.albumArtist?.takeIf { it.isNotBlank() } ?: track.artist)

    suspend fun of(album: String, artist: String): String? {
        if (album.isBlank() || artist.isBlank()) return null
        val key = name(album) + "|" + Match.fold(artist)
        // One at a time, so the player and the page behind it don't ask for the same album twice.
        return lock.withLock {
            if (key in seen) return@withLock seen[key]
            withContext(Dispatchers.IO) {
                val file = File(folder, MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) })
                val age = System.currentTimeMillis() - file.lastModified()
                // Films are added to older albums now and then, so "none" is asked again sooner.
                file.takeIf { it.isFile }?.readText()?.takeIf { age < (if (it.isEmpty()) 7 else 30) * 86_400_000L }?.let { return@withContext it.ifEmpty { null } }
                find(album, artist).also { found ->
                    folder.mkdirs()
                    file.writeText(found.orEmpty())
                    folder.listFiles()?.takeIf { it.size > 1000 }?.sortedBy { it.lastModified() }?.take(200)?.forEach { it.delete() }
                }
            }.also { seen[key] = it }
        }
    }

    /** Looked up wrongly or since removed: ask again next time. */
    suspend fun forget(film: String) = lock.withLock { seen.entries.removeAll { it.value == film }; Unit }

    private suspend fun find(album: String, artist: String): String? {
        val query = "${album.replace(EDITION, "")} ${artist.substringBefore(',')}"
        val found = Http.json(url("https://itunes.apple.com/search", "term" to query, "entity" to "album", "limit" to "10"))["results"].items
        val page = found.firstOrNull { matches(album, artist, it["collectionName"].text.orEmpty(), it["artistName"].text.orEmpty()) }?.get("collectionViewUrl").text
            ?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == "music.apple.com" } ?: return null
        val text = Http.client.newCall(Request.Builder().url(page).build()).await().use { if (it.isSuccessful) it.body.string() else throw HttpError(it.code, "No page") }
        return film(text)
    }

    companion object {
        private val EDITION = Regex("""(?i)\s*(?:[(\[][^)\]]*(?:edition|deluxe|version|remaster|expanded|single|ep)[^)\]]*[)\]]|\s-\s(?:single|ep))\s*$""")
        private val DATA = Regex("""<script[^>]*id="serialized-server-data"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        internal fun name(album: String) = Match.fold(album.replace(EDITION, ""))

        internal fun matches(album: String, artist: String, otherAlbum: String, otherArtist: String): Boolean {
            val mine = people(artist); val theirs = people(otherArtist)
            return name(album).isNotEmpty() && name(album) == name(otherAlbum) && mine.isNotEmpty() && theirs.isNotEmpty() && (mine.first() in theirs || theirs.first() in mine)
        }
        private val JOINT = Regex("""(?i)\s*(?:,|&|\band\b|\bfeat\.?|\bft\.?|\bx\b|\bwith\b|•)\s*""")
        private fun people(artist: String) = (listOf(Match.fold(artist)) + artist.split(JOINT).map(Match::fold)).filter { it.isNotEmpty() }.let { all -> if (all.size > 1) all.drop(1) + all.first() else all }

        internal fun film(page: String): String? {
            val data = DATA.find(page)?.groupValues?.get(1) ?: return null
            val root = runCatching { AppJson.parseToJsonElement(data) }.getOrNull() ?: return null
            // Other albums are listed further down the page. The first artwork is this album's own.
            return first(root, "motionDetailSquare")?.get("video").text?.toHttpUrlOrNull()
                ?.takeIf { it.isHttps && (it.host == "mvod.itunes.apple.com" || it.host.endsWith(".apple.com")) && it.encodedPath.endsWith(".m3u8") }?.toString()
        }

        private fun first(element: JsonElement, key: String): JsonElement? = when (element) {
            is JsonObject -> element[key] ?: element.values.firstNotNullOfOrNull { first(it, key) }
            is JsonArray -> element.firstNotNullOfOrNull { first(it, key) }
            else -> null
        }
    }
}
