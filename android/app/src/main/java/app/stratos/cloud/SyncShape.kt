package app.stratos.cloud

import app.stratos.data.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The server refuses a whole request over one value it can't store, so everything is brought within its limits first.

/** Without characters a database can't hold, and no longer than [max]. Never leaves half of an emoji behind. */
internal fun String.storable(max: Int = Int.MAX_VALUE): String {
    val clean = if (any { it == '\u0000' || it.isSurrogate() }) buildString(length) {
        var i = 0
        while (i < this@storable.length) {
            val c = this@storable[i++]
            when {
                c == '\u0000' -> {}
                c.isHighSurrogate() && i < this@storable.length && this@storable[i].isLowSurrogate() -> append(c).append(this@storable[i++])
                c.isSurrogate() -> append('\uFFFD')
                else -> append(c)
            }
        }
    } else this
    if (clean.length <= max) return clean
    return clean.take(if (clean[max - 1].isHighSurrogate()) max - 1 else max)
}

internal fun JsonElement.storable(): JsonElement = when (this) {
    is JsonPrimitive -> if (isString) JsonPrimitive(content.storable()) else this
    is JsonArray -> JsonArray(map { it.storable() })
    is JsonObject -> JsonObject(entries.associate { (key, value) -> key.storable() to value.storable() })
}

private fun String?.idOrNull() = this?.takeIf { it.length in 1..600 }?.storable()

/** Artwork saved on this phone means nothing on another one. */
internal fun Track.forSync() = copy(
    title = title.storable(400), artist = artist.storable(400), artistId = artistId.idOrNull(), album = album?.storable(400),
    albumId = albumId.idOrNull(), art = art?.takeUnless { it.startsWith("file:") || it.length > 1000 }?.storable(), durationMs = durationMs.coerceAtLeast(0),
    genre = genre?.storable(100), licence = licence?.storable(300), page = page?.takeIf { it.length <= 1000 }?.storable(),
    albumArtist = albumArtist?.storable(400), releaseDate = releaseDate?.storable(50), releaseType = releaseType?.storable(60), mood = mood?.storable(400),
    genres = genres.take(100).map { it.storable(100) }, tags = tags.take(100).map { it.storable(100) },
)

/** Consecutive groups within both limits. Something too large on its own still gets a group to itself. */
internal fun <T> List<T>.batches(items: Int, size: Int, measure: (T) -> Int): List<List<T>> {
    val result = mutableListOf<MutableList<T>>()
    var used = 0
    for (item in this) {
        val next = measure(item)
        if (result.isEmpty() || result.last().size >= items || used + next > size) { result.add(mutableListOf()); used = 0 }
        result.last().add(item)
        used += next
    }
    return result
}
