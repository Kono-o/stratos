package app.stratos.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ContextMix(val label: String, val tempo: IntRange, val tags: Set<String>) {
    COMMUTE("Commute", 95..130, setOf("pop", "rock", "indie", "upbeat")),
    FOCUS("Focus", 60..100, setOf("instrumental", "ambient", "classical", "piano", "lo-fi")),
    WORKOUT("Workout", 125..185, setOf("dance", "metal", "energetic", "edm", "techno")),
    EVENING("Evening", 55..95, setOf("acoustic", "jazz", "chill", "soul", "calm")),
}

internal fun suggestedMix(hour:Int)=when(hour) {
    in 7..9, in 17..18 -> ContextMix.COMMUTE
    in 10..16 -> ContextMix.FOCUS
    in 5..6 -> ContextMix.WORKOUT
    else -> ContextMix.EVENING
}

internal fun mixWindow(time:java.time.LocalDateTime):String =
    (if(time.dayOfWeek.value>=6) "weekend" else "weekday") + (time.hour/3)

internal fun Settings.mixChoice(time:java.time.LocalDateTime):ContextMix? {
    if(!learnMixes) return null
    val choices=mixChoices[mixWindow(time)].orEmpty()
    return choices.asReversed().distinct().maxByOrNull { choice -> choices.count { it==choice } }
        ?.let { ContextMix.entries.getOrNull(it) }
}

internal fun Settings.learnChoice(time:java.time.LocalDateTime,mix:ContextMix):Settings {
    if(!learnMixes) return this
    val key=mixWindow(time)
    return copy(mixChoices=mixChoices+(key to (mixChoices[key].orEmpty()+mix.ordinal).takeLast(8)))
}

internal fun Track.mixDuration() = durationMs.takeIf { it > 0 } ?: 210_000L

internal fun makeMix(
    pool: List<RuleSong>, stats: ListeningStats, context: ContextMix, minutes: Int, offline: Boolean,
    hidden: Set<String>, links: List<List<String>>, seed: Int, blocked:Set<String> = emptySet(),
): List<Pick> {
    val random = Random(seed)
    val available = pool.filter { (t, _, saved) ->
        !t.isEpisode && t.artistKey() !in blocked && t.id !in hidden && (t.isLocal || t.id.startsWith("yt:")) && (saved || (!offline && !t.isLocal))
    }.associateBy { it.track.id }
    val groups = mutableMapOf<String, List<String>>()
    for (link in links) {
        if (link.size < 2 || link.distinct().size != link.size || link.any { it in groups }) continue
        for (id in link) groups[id] = link
    }
    data class Block(val picks: List<Pick>, val score: Double)
    val choices = available.values.mapNotNull { (track, _, _) ->
        val ids = groups[track.id] ?: listOf(track.id)
        if (ids.first() != track.id || ids.any { it !in available }) return@mapNotNull null
        var score = 0.0
        val picks = ids.map { id ->
            val (t, liked) = available.getValue(id)
            val tags = (t.genresForTaste() + t.tags + listOfNotNull(t.mood)).take(40)
            val tag = tags.firstOrNull { text -> context.tags.any { text.contains(it, true) } }
            val tempo = t.bpm?.let { it in context.tempo } == true
            val familiar = (stats.totals[id]?.plays ?: 0) > 0
            if (tag != null) score += 3
            if (tempo) score += 2
            if (liked) score += .6
            if (familiar) score += .4
            Pick(t, when {
                tag != null -> tag
                tempo -> "${t.bpm} BPM"
                liked -> "Liked"
                familiar -> "Recently played"
                else -> "From your library"
            })
        }
        Block(picks, score / picks.size + random.nextDouble(1.5))
    }.sortedByDescending { it.score }
    var remaining = minutes * 60_000L
    val selected = mutableListOf<Block>()
    val later = mutableListOf<Block>()
    val seen = mutableSetOf<String>()
    val skipped = mutableListOf<Block>()
    fun Block.length()=picks.sumOf { it.track.mixDuration().coerceAtMost(minutes*60_000L+1) }
    fun fit(block: Block) {
        val length=block.length()
        if(length<=remaining) {
            remaining-=length
            selected+=block
        } else if(skipped.size<1024) skipped+=block
    }
    for (block in choices) {
        if (seen.add(block.picks.first().track.artist.trim().lowercase())) fit(block) else later.add(block)
    }
    for (block in later) fit(block)
    // Keep the strongest picks. Try one bounded repair at the tail without splitting links.
    if(remaining>=30000 && selected.isNotEmpty()) {
        val budget=remaining+selected.last().length()
        val ordered=skipped.map { it to it.length() }.sortedBy { it.second }
        var best=remaining
        var replacement=emptyList<Block>()
        var lo=0
        var hi=ordered.lastIndex
        while(lo<hi && best>0) {
            val left=budget-ordered[lo].second-ordered[hi].second
            if(left in 0 until best) {
                best=left
                replacement=listOf(ordered[lo].first,ordered[hi].first).sortedByDescending { it.score }
            }
            if(left<0) hi-- else lo++
        }
        if(replacement.isNotEmpty()) {
            selected.removeAt(selected.lastIndex)
            selected.addAll(replacement)
        }
    }
    return selected.flatMap { it.picks }
}

data class MemorySong(val trackId: String, val at: Long)

internal enum class Memory(val label: String) {
    FIRST("First listens"), MONTH("This month in past years"), TODAY("On this day"), STREAK("Longest streak"), QUARTER("This quarter in past years")
}

internal class MemoryDates(private val today: LocalDate, private val zone: ZoneId) {
    val quarter = mutableMapOf<String, Long>()
    val month = mutableMapOf<String, Long>()
    val anniversaries = mutableMapOf<String, Long>()
    fun add(row: PlayTime) {
        val date = Instant.ofEpochMilli(row.at).atZone(zone).toLocalDate()
        if(date.year>=today.year) return
        if((date.monthValue-1)/3==(today.monthValue-1)/3) quarter.merge(row.trackId,row.at,::maxOf)
        if(date.month!=today.month) return
        month.merge(row.trackId, row.at, ::maxOf)
        if (date.dayOfMonth == today.dayOfMonth) anniversaries.merge(row.trackId, row.at, ::maxOf)
    }
}

internal suspend fun Library.memories(stats: ListeningStats, memory: Memory, offline: Boolean, hidden: Set<String>): List<Pick> =
    withContext(Dispatchers.Default) {
        val zone = ZoneId.systemDefault()
        val dates = when (memory) {
            Memory.FIRST -> stats.totals.mapValues { it.value.firstAt }
            Memory.QUARTER -> stats.hours.memories.quarter
            Memory.MONTH -> stats.hours.memories.month
            Memory.TODAY -> stats.hours.memories.anniversaries
            Memory.STREAK -> {
                val range = stats.hours.bestRun() ?: return@withContext emptyList()
                dao.streakSongs(range.first, range.second).associate { it.trackId to it.at }
            }
        }
        val saved = dao.savedAudioIds().toHashSet()
        val eligible = dates.keys.filter { id ->
            id !in hidden && (id.startsWith("yt:") || id.startsWith("local:")) &&
                (id in saved || (!offline && id.startsWith("yt:")))
        }
        val ids = if (memory == Memory.FIRST || memory == Memory.STREAK) eligible.sortedBy { dates[it] }
            else eligible.sortedByDescending { dates[it] }
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val songs = dao.trackRows(ids.take(100)).associateBy { it.id }
        ids.take(100).mapNotNull { id ->
            val t = songs[id]?.let { decodeTrack(it.json) } ?: return@mapNotNull null
            Pick(t, formatter.format(Instant.ofEpochMilli(dates.getValue(id)).atZone(zone)))
        }
    }
