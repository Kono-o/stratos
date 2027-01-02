package app.stratos.data

enum class OfflineFilter { ALL, READY, IMPORTED, PENDING, FAILED }

/** Offline browsing never delegates a query to the remote catalogue. */
fun offlineSongs(
    tracks: List<Track>, states: Map<String, DownloadRow>, filter: OfflineFilter, query: String,
): List<Track> {
    val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return tracks.filter { track ->
        val state = states[track.id]?.state
        val included = when (filter) {
            OfflineFilter.ALL -> state != null
            OfflineFilter.READY -> state == "done"
            OfflineFilter.IMPORTED -> track.isLocal && state == "done"
            OfflineFilter.PENDING -> state == "active"
            OfflineFilter.FAILED -> state == "failed"
        }
        if (!included || terms.isEmpty()) return@filter included
        val text = (listOfNotNull(track.title, track.artist, track.albumArtist, track.album,
            track.genre, track.releaseDate) + track.genres).joinToString(" ").lowercase()
        terms.all { it in text }
    }
}

fun DownloadRow.usableFile(): java.io.File? = path?.let { java.io.File(it) }?.takeIf {
    it.isFile && it.canRead() && it.length().let { size -> size > 0L && (bytes <= 0L || bytes == size) }
}

internal fun offlineAlbum(id:String, tracks:List<Track>, states:Map<String,DownloadRow>):List<Track> =
    tracks.filter { states[it.id]?.state=="done" }.mapNotNull { it.inAlbum(id) ?: it.takeIf { t -> t.albumId==id } }
        .sortedBy { it.albumSlot?.position ?: it.trackNumber ?: Int.MAX_VALUE }
