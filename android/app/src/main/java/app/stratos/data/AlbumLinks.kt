package app.stratos.data

import java.util.UUID
import kotlinx.serialization.Serializable

/** Only a complete album response can assign slots. Third-party metadata may count a different edition. */
@Serializable
data class AlbumSlot(val release: String, val position: Int, val size: Int, val edition: String)

private fun edition(ids: List<String>) = UUID.nameUUIDFromBytes(ids.joinToString("\n").toByteArray()).toString()

internal fun List<Track>.withAlbumSlots(release: String): List<Track> {
    if (!release.startsWith("yt:MPREb_") || size !in 2..2000 ||
        any { it.albumId != release || !it.id.startsWith("yt:") } || distinctBy { it.id }.size != size) return this
    val version = edition(map { it.id })
    return mapIndexed { i, track -> track.copy(trackNumber = i + 1, trackCount = size,
        albumSlot = AlbumSlot(release, i + 1, size, version)) }
}

internal data class AlbumLink(val release: String, val positions: List<Int>, val songs: List<Track>) {
    val start = positions.first()
    val contiguous = positions.last() - start + 1 == positions.size
    val title = songs.first().album.orEmpty().ifBlank { "Album" }
    val ordered = songs.map { it.id }
    fun gather(tracks: List<Track>): List<Track> {
        val indices = positions.toHashSet()
        return tracks.filterIndexed { i, _ -> i !in indices }.toMutableList().apply { addAll(start, songs) }
    }

    // A new album listing may grow, but must never silently delete or replace a user's recordings.
    fun follow(tracks: List<Track>, fresh: List<Track>): List<Track> {
        if (fresh.size <= songs.size || fresh.size + tracks.size - songs.size > 2000 ||
            fresh.any { it.albumSlot?.release != release }) return tracks
        val ids = ordered.toSet()
        if (fresh.filter { it.id in ids }.map { it.id } != ordered) return tracks
        val existing = tracks.mapTo(hashSetOf()) { it.id }
        val added = fresh.filterNot { it.id in existing }
        if (added.size != fresh.size - songs.size) return tracks
        return tracks.toMutableList().apply {
            if (contiguous && positions.map { tracks[it].id } == ordered) {
                subList(start, start + songs.size).clear()
                addAll(start, fresh)
            } else addAll(positions.last() + 1, added)
        }
    }
}

internal fun albumLinks(tracks: List<Track>): List<AlbumLink> {
    val groups = mutableMapOf<String, MutableList<Int>>()
    for ((i, t) in tracks.withIndex()) {
        val release = when {
            t.isLocal && !t.album.isNullOrBlank() && (t.discNumber ?: 1) == 1 && (t.discCount ?: 1) == 1 -> {
                val artist = (t.albumArtist ?: t.artist).trim().lowercase()
                if (artist.isEmpty() || artist == "unknown artist") continue
                "local:${listOf(artist, t.album.trim().lowercase(), t.releaseYear).joinToString("\u0000")}"
            }
            t.id.startsWith("yt:") -> t.albumSlot?.release?.takeIf { it.startsWith("yt:MPREb_") } ?: continue
            else -> continue
        }
        groups.getOrPut(release) { mutableListOf() }.add(i)
    }
    return groups.mapNotNull { (release, indices) ->
        val size = indices.size
        if (size !in 2..2000) return@mapNotNull null
        val local = release.startsWith("local:")
        val sorted = indices.map { tracks[it] }.sortedBy { if (local) it.trackNumber else it.albumSlot?.position }
        if (sorted.distinctBy { it.id }.size != size) return@mapNotNull null
        val version = if (local) "" else edition(sorted.map { it.id })
        for ((i, t) in sorted.withIndex()) {
            if (local) {
                if (t.trackNumber != i + 1 || t.trackCount != size) return@mapNotNull null
            } else if (t.albumSlot != AlbumSlot(release, i + 1, size, version)) return@mapNotNull null
        }
        AlbumLink(release, indices, sorted)
    }
}

internal fun additions(existing: List<Track>, incoming: List<Track>, repeats: Boolean): List<Track> {
    if (repeats) return incoming
    val seen = existing.mapTo(hashSetOf()) { it.id }
    return incoming.filter { seen.add(it.id) }
}
