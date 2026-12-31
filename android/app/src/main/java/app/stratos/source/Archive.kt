package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Internet Archive: netlabel releases published under open licences, and the Live Music Archive's
 * concert recordings (which stream freely; only open-licence items may be saved).
 */
object Archive {
    private const val SITE = "https://archive.org"
    private val DISC_TRACK = Regex("""d(\d+)t(\d+)""", RegexOption.IGNORE_CASE)
    private val TRACK = Regex("""(?<![a-z])t(\d+)""", RegexOption.IGNORE_CASE)

    suspend fun search(q: String): List<Album> {
        val words = Regex("""[\p{L}\p{N}]+""").findAll(q).map { it.value }.toList()
        if (words.isEmpty()) return emptyList()
        val match = words.joinToString(" AND ") { "(title:$it OR creator:$it OR subject:$it)" }
        val releases = releases("mediatype:audio AND collection:netlabels AND licenseurl:*creativecommons* AND ($match)", 16)
        val concerts = releases("mediatype:etree AND collection:etree AND ($match)", 6)
        return (releases + concerts).distinctBy { it.id }
    }

    suspend fun popular() = releases("mediatype:audio AND collection:netlabels AND licenseurl:*creativecommons* AND (downloads:[20000 TO *])", 12)

    private suspend fun releases(match: String, rows: Int): List<Album> = Http.json(
        url(
            "$SITE/advancedsearch.php",
            "q" to match,
            "fl[]" to "identifier,title,creator,licenseurl,year",
            "sort[]" to "downloads desc", "rows" to "$rows", "output" to "json",
        ),
    )["response"]["docs"].items.mapNotNull { d ->
        val id = d["identifier"].text ?: return@mapNotNull null
        Album("ia:$id", d["title"].text ?: id, name(d["creator"]), art = art(id), year = d["year"].text, licence = d["licenseurl"].text)
    }

    private fun name(creator: JsonElement?) = creator.text ?: creator.items.firstOrNull().text ?: "Various artists"
    private fun art(id: String) = "$SITE/services/img/$id"

    /** A recording's place in its release: the track field, or the disc and track in a concert file name. */
    private fun order(file: JsonElement): Int {
        file["track"].text?.substringBefore('/')?.toIntOrNull()?.let { return it }
        val name = file["name"].text.orEmpty()
        DISC_TRACK.find(name)?.let { m ->
            return (m.groupValues[1].toIntOrNull() ?: 1) * 1000 + (m.groupValues[2].toIntOrNull() ?: 0)
        }
        TRACK.find(name)?.let { m -> return 1000 + (m.groupValues[1].toIntOrNull() ?: 0) }
        return Int.MAX_VALUE
    }

    suspend fun album(id: String): Pair<Album, List<Track>> = parse(id, Http.json(url("$SITE/metadata/$id")))

    fun parse(id: String, root: JsonElement): Pair<Album, List<Track>> {
        val meta = root["metadata"]
        val licence = meta["licenseurl"].text
        val album = Album("ia:$id", meta["title"].text ?: id, name(meta["creator"]), art = art(id), year = meta["year"].text ?: meta["date"].text?.take(4), licence = licence)
        val subjects = (listOfNotNull(meta["subject"].text) + meta["subject"].items.mapNotNull { it.text })
            .flatMap { it.split(';', ',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10)
        val date = (meta["date"].text ?: meta["year"].text)?.trim()?.take(24)
        val publisher = meta["label"].text ?: meta["publisher"].text
        val rank = listOf("VBR MP3", "320Kbps MP3", "256Kbps MP3", "192Kbps MP3", "128Kbps MP3", "MP3", "Ogg Vorbis")
        val tracks = root["files"].items
            .filter { it["format"].text in rank && it["private"].text != "true" }
            // An item holds several encodings of each recording. Group them by the original and keep one.
            .groupBy { (it["original"].text ?: it["name"].text.orEmpty()).substringBeforeLast('.') }
            .values.map { encodings -> encodings.minBy { rank.indexOf(it["format"].text) } }
            .sortedWith(compareBy({ order(it) }, { it["name"].text }))
            .mapNotNull { f ->
                val file = f["name"].text ?: return@mapNotNull null
                Track(
                    id = "ia:$id/$file",
                    title = f["title"].text ?: file.substringAfterLast('/').substringBeforeLast('.'),
                    artist = f["creator"].text ?: f["artist"].text ?: album.artist,
                    album = album.title, albumId = album.id, art = album.art,
                    durationMs = length(f["length"].text), licence = licence,
                    canSave = isOpenLicence(licence), page = "$SITE/details/$id",
                    albumArtist = album.artist, releaseDate = f["date"].text ?: date,
                    genres = listOfNotNull(f["genre"].text ?: meta["genre"].text),
                    tags = subjects, label = publisher,
                    trackNumber = f["track"].text?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                    metadataSource = "Internet Archive",
                )
            }
        return album to tracks
    }

    /** Lengths appear as seconds ("214.6") or as clock time ("3:34"). */
    fun length(value: String?): Long {
        val parts = value?.split(':')?.map { it.toDoubleOrNull() ?: return 0 } ?: return 0
        return (parts.fold(0.0) { total, part -> total * 60 + part } * 1000).toLong()
    }

    fun streamUrl(path: String): String = "$SITE/download".toHttpUrl().newBuilder().apply {
        path.split('/').forEach { addPathSegment(it) }
    }.build().toString()
}
