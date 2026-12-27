package app.stratos.source

import app.stratos.data.Album
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Internet Archive netlabels: complete releases published under open licences. */
object Archive {
    private const val SITE = "https://archive.org"

    suspend fun search(q: String): List<Album> {
        val words = Regex("""[\p{L}\p{N}]+""").findAll(q).map { it.value }.toList()
        if (words.isEmpty()) return emptyList()
        val match = words.joinToString(" AND ") { "(title:$it OR creator:$it OR subject:$it)" }
        return releases(match, 16)
    }

    suspend fun popular() = releases("downloads:[20000 TO *]", 12)

    private suspend fun releases(match: String, rows: Int): List<Album> = Http.json(
        url(
            "$SITE/advancedsearch.php",
            "q" to "mediatype:audio AND collection:netlabels AND licenseurl:*creativecommons* AND ($match)",
            "fl[]" to "identifier,title,creator,licenseurl,year",
            "sort[]" to "downloads desc", "rows" to "$rows", "output" to "json",
        ),
    )["response"]["docs"].items.mapNotNull { d ->
        val id = d["identifier"].text ?: return@mapNotNull null
        Album("ia:$id", d["title"].text ?: id, name(d["creator"]), art = art(id), year = d["year"].text, licence = d["licenseurl"].text)
    }

    private fun name(creator: JsonElement?) = creator.text ?: creator.items.firstOrNull().text ?: "Various artists"
    private fun art(id: String) = "$SITE/services/img/$id"

    suspend fun album(id: String): Pair<Album, List<Track>> = parse(id, Http.json(url("$SITE/metadata/$id")))

    fun parse(id: String, root: JsonElement): Pair<Album, List<Track>> {
        val meta = root["metadata"]
        val licence = meta["licenseurl"].text
        val album = Album("ia:$id", meta["title"].text ?: id, name(meta["creator"]), art = art(id), year = meta["year"].text ?: meta["date"].text?.take(4), licence = licence)
        val rank = listOf("VBR MP3", "320Kbps MP3", "256Kbps MP3", "192Kbps MP3", "128Kbps MP3", "MP3", "Ogg Vorbis")
        val tracks = root["files"].items
            .filter { it["format"].text in rank && it["private"].text != "true" }
            // An item holds several encodings of each recording. Group them by the original and keep one.
            .groupBy { (it["original"].text ?: it["name"].text.orEmpty()).substringBeforeLast('.') }
            .values.map { encodings -> encodings.minBy { rank.indexOf(it["format"].text) } }
            .sortedWith(compareBy({ it["track"].text?.substringBefore('/')?.toIntOrNull() ?: 999 }, { it["name"].text }))
            .mapNotNull { f ->
                val file = f["name"].text ?: return@mapNotNull null
                Track(
                    id = "ia:$id/$file",
                    title = f["title"].text ?: file.substringAfterLast('/').substringBeforeLast('.'),
                    artist = f["creator"].text ?: f["artist"].text ?: album.artist,
                    album = album.title, albumId = album.id, art = album.art,
                    durationMs = length(f["length"].text), licence = licence,
                    canSave = isOpenLicence(licence), page = "$SITE/details/$id",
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
