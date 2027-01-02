package app.stratos.data

import java.util.UUID
import kotlinx.serialization.Serializable

/** Only a complete album response can assign slots. Third-party metadata may count a different edition. */
@Serializable
data class AlbumSlot(val release: String, val position: Int, val size: Int, val edition: String)

@Serializable
data class AlbumMembership(val slot:AlbumSlot,val title:String)

internal fun Track.inAlbum(release:String):Track? {
    if(albumSlot?.release==release) return this
    val member=otherAlbums.firstOrNull { it.slot.release==release } ?: return null
    return copy(albumId=release,album=member.title,albumSlot=member.slot,
        trackNumber=member.slot.position,trackCount=member.slot.size)
}

internal fun memberships(primary:String,old:Track?,fresh:Track):List<AlbumMembership> =
    listOfNotNull(old,fresh).flatMap { t ->
        listOfNotNull(t.albumSlot?.let { AlbumMembership(it,t.album.orEmpty().take(400)) })+t.otherAlbums
    }.filter { it.slot.release!=primary && it.slot.release.startsWith("yt:MPREb_") }
        .distinctBy { it.slot.release }.take(8)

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
        if(t.id.startsWith("yt:")) {
            val releases=(listOfNotNull(t.albumSlot?.release)+t.otherAlbums.map { it.slot.release }).distinct()
            for(id in releases) if(id.startsWith("yt:MPREb_")) groups.getOrPut(id){ mutableListOf() }.add(i)
            continue
        }
        val release = when {
            t.isLocal && !t.album.isNullOrBlank() -> {
                val artist = (t.albumArtist ?: t.artist).trim().lowercase()
                if (artist.isEmpty() || artist == "unknown artist") continue
                "local:${listOf(artist, t.album.trim().lowercase(), t.releaseYear).joinToString("\u0000")}"
            }
            else -> continue
        }
        groups.getOrPut(release) { mutableListOf() }.add(i)
    }
    val matches=groups.mapNotNull { (release, indices) ->
        val size = indices.size
        if (size !in 2..2000) return@mapNotNull null
        val local = release.startsWith("local:")
        val songs=indices.map { if(local) tracks[it] else tracks[it].inAlbum(release) ?: return@mapNotNull null }
        val sorted = if(local) songs.sortedWith(compareBy<Track>{it.discNumber ?: 1}.thenBy { it.trackNumber })
            else songs.sortedBy { it.albumSlot?.position }
        if (sorted.distinctBy { it.id }.size != size) return@mapNotNull null
        if(local) {
            val discs=sorted.groupBy { it.discNumber ?: 1 }
            if(discs.keys.toList()!=(1..discs.size).toList() ||
                sorted.any { (it.discCount ?: 1)!=discs.size }) return@mapNotNull null
            for(disc in discs.values) {
                if(disc.withIndex().any { (i,t) -> t.trackNumber!=i+1 || t.trackCount!=disc.size }) return@mapNotNull null
            }
        } else {
            val version=edition(sorted.map { it.id })
            if(sorted.withIndex().any { (i,t) -> t.albumSlot!=AlbumSlot(release,i+1,size,version) }) return@mapNotNull null
        }
        AlbumLink(release, indices, sorted)
    }
    // One visible card per occurrence. Never hide the same track under two headings.
    val claimed=hashSetOf<Int>()
    return matches.sortedWith(compareByDescending<AlbumLink> { it.contiguous }
        .thenByDescending { it.positions.size }.thenBy { it.release })
        .filter { link -> link.positions.none { it in claimed } && claimed.addAll(link.positions) }
        .sortedBy { it.start }

}

internal fun additions(existing: List<Track>, incoming: List<Track>, repeats: Boolean): List<Track> {
    if (repeats) return incoming
    val seen = existing.mapTo(hashSetOf()) { it.id }
    return incoming.filter { seen.add(it.id) }
}
