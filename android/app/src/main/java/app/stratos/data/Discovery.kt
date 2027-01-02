package app.stratos.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Track.artistKey()=artistId?.takeIf { it.isNotBlank() } ?: artist.trim().lowercase()

data class Pick(val track: Track, val reason: String)
enum class DiscoveryMode { CLOSE, EXPLORE, RETURN }

internal fun recommendations(
    stats: ListeningStats, library: List<RuleSong>, related: List<Track>, seed: Track?,
    mode: DiscoveryMode, offline: Boolean, hidden: Set<String>, tastes: List<String>, blockedArtists:Set<String> = emptySet(), preferred:Set<String> = emptySet(),
): List<Pick> {
    val ready = library.asSequence().filter { it.offline }.map { it.track.id }.toHashSet()
    fun allowed(t: Track) = !t.isEpisode && t.artistKey() !in blockedArtists && t.id !in hidden && when {
        t.isLocal || offline -> t.id in ready
        else -> t.id.startsWith("yt:")
    }
    if (mode == DiscoveryMode.RETURN) return stats.forgotten.filter { allowed(it.track) }.take(25).map {
        Pick(it.track, "Last played ${(stats.period.now - it.total.lastAt) / Library.DAY} days ago")
    }

    fun weights(rows: List<TasteShare>) = rows.associate { row ->
        val recent = if (stats.time > 0) row.ms.toDouble() / stats.time else 0.0
        val lifetime = row.lifetime.toDouble() / stats.lifetime.coerceAtLeast(1)
        row.label.lowercase() to (.7 * recent + .3 * lifetime)
    }
    val artists = weights(stats.taste.artists)
    val genres = weights(stats.taste.genres)
    val decades = weights(stats.taste.decades)
    val chosen = tastes.map { it.trim().lowercase() }.toSet()
    val relatedIds = related.map { it.id }.toSet()
    val liked = library.filter { it.liked }.map { it.track.id }.toSet()
    data class Match(val pick: Pick, val artist: String, val score: Double)
    val ranked = (library.asSequence().map { it.track } + related.asSequence())
        .filter { allowed(it) && it.id !in stats.totals && it.id != seed?.id }
        .distinctBy { it.id }.map { t ->
            val artist = t.artist.trim().lowercase()
            val artistScore = artists[artist] ?: 0.0
            val tag = t.genresForTaste().maxByOrNull { genres[it.lowercase()] ?: if (it.lowercase() in chosen) .1 else 0.0 }
            val genreScore = genres[tag?.lowercase()] ?: if (tag?.lowercase() in chosen) .1 else 0.0
            val decade = t.releaseYear?.let { "${it / 10 * 10}s" }
            val eraScore = decades[decade] ?: 0.0
            val fromRadio = t.id in relatedIds && seed != null
            val boosted=mode==DiscoveryMode.CLOSE && t.artistKey() in preferred
            val reason = when {
                boosted -> "You asked for more from this artist"
                mode == DiscoveryMode.CLOSE && artistScore > 0 -> "You listen to ${t.artist}"
                genreScore > 0 -> "Matches your ${tag} taste"
                fromRadio -> "Related to ${seed.title}"
                eraScore > 0 -> "From the $decade, an era you play"
                t.id in liked -> "Liked but no recorded play"
                else -> "Unplayed in your library"
            }
            val affinity = if (mode == DiscoveryMode.EXPLORE) {
                if (artistScore == 0.0) 2.0 else -artistScore
            } else artistScore * 2.0
            Match(Pick(t, reason), artist, affinity + (if(boosted) 1.5 else 0.0) + genreScore + .4 * eraScore +
                (if (fromRadio) .25 else 0.0) + (if (t.id in liked) .1 else 0.0))
        }.sortedByDescending { it.score }
    // First offer one track per artist, then fill remaining space without dropping smaller libraries.
    val result = mutableListOf<Pick>()
    val rest = mutableListOf<Pick>()
    val seen = mutableSetOf<String>()
    for (match in ranked) {
        if (seen.add(match.artist)) result += match.pick else if (rest.size < 25) rest += match.pick
        if (result.size == 25) break
    }
    return (result + rest).take(25)
}

suspend fun Library.discover(
    stats: ListeningStats, related: List<Track>, seed: Track?, mode: DiscoveryMode,
    offline: Boolean, hidden: Set<String>, tastes: List<String>, blockedArtists:Set<String> = emptySet(), preferred:Set<String> = emptySet(),
): List<Pick> = withContext(Dispatchers.Default) {
    recommendations(stats, discoveryPool(), related, seed, mode, offline, hidden, tastes,blockedArtists,preferred)
}
