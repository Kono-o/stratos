package app.stratos.play

import app.stratos.data.Track
import kotlin.random.Random

/** Positions belong to occurrences, not IDs. A repeated song can be pinned independently. */
internal data class QueueEdit(
    val tracks: List<Track>,
    val current: Int,
    val ranks: List<Int>? = null,
    val pins: Set<Int> = emptySet(),
) {
    fun pin(index: Int): QueueEdit {
        if (index <= current || index !in tracks.indices) return this
        return copy(pins = if (index in pins) pins - index else pins + index)
    }

    fun insert(at: Int, additions: List<Track>, next: Boolean): QueueEdit {
        if (at !in (current + 1)..tracks.size || additions.isEmpty()) return this
        val order = ranks?.let {
            val base = if (next) (it.minOrNull() ?: 0) - additions.size else (it.maxOrNull() ?: -1) + 1
            it.toMutableList().apply { addAll(at, additions.indices.map { n -> base + n }) }
        }
        val shifted = pins.mapTo(mutableSetOf()) { if (it >= at) it + additions.size else it }
        shifted.addAll(at until at + additions.size)
        return copy(tracks = tracks.toMutableList().apply { addAll(at, additions) }, ranks = order, pins = shifted)
    }

    fun move(from: Int, to: Int): QueueEdit {
        if (from !in tracks.indices || to !in tracks.indices || from == to) return this
        val indices = tracks.indices.toMutableList().apply { add(to, removeAt(from)) }
        return select(indices).let { if (to > it.current) it.copy(pins = it.pins + to) else it }
    }

    fun remove(index: Int): QueueEdit =
        if (index == current || index !in tracks.indices) this else select(tracks.indices.filter { it != index })

    /** Replace unpinned singles in place. Never split a link to make room for a suggestion. */
    fun extend(picks:List<Track>,links:List<List<String>>):QueueEdit {
        val used=tracks.mapTo(hashSetOf()) { it.id }
        for(group in links) used.addAll(group)
        val more=picks.asSequence().filter { !it.isEpisode && used.add(it.id) }.take(8).toList()
        return insert(tracks.size,more,false).copy(pins=pins)
    }

    fun refresh(picks:List<Track>, links:List<List<String>>):QueueEdit {
        if(current !in tracks.indices) return this
        val linked=links.flatten().toHashSet()
        val seen=tracks.mapTo(hashSetOf()) { it.id }
        val fresh=picks.filter { !it.isEpisode && it.id !in linked && seen.add(it.id) }.iterator()
        val next=tracks.toMutableList()
        for(i in current+1 until tracks.size) {
            if(!fresh.hasNext()) break
            if(i !in pins && tracks[i].id !in linked && !tracks[i].isEpisode) next[i]=fresh.next()
        }
        return copy(tracks=next)
    }

    fun clearUpcoming(): QueueEdit = select((0..current).toList())

    private fun select(indices: List<Int>) = QueueEdit(
        indices.map(tracks::get), indices.indexOf(current), ranks?.let { indices.map(it::get) },
        indices.indices.filterTo(mutableSetOf()) { indices[it] in pins },
    )

    /** Keep the prefix and each pinned block fixed. Only reorder spans between those anchors. */
    fun reorder(links: List<List<String>>, balanced: Boolean, restore: Boolean, random: Random = Random.Default, spacing: Int = 1): QueueEdit {
        if (current !in tracks.indices) return this
        val fixed = BooleanArray(tracks.size)
        val start = QueueOrder.afterGroup(tracks, current, links)
        for (pin in pins) {
            if (pin !in start until tracks.size) continue
            fixed[pin] = true
            val group = links.firstOrNull { tracks[pin].id in it } ?: continue
            val first = pin - group.indexOf(tracks[pin].id)
            if (first >= start && group.indices.all { tracks.getOrNull(first + it)?.id == group[it] }) {
                for (i in group.indices) fixed[first + i] = true
            }
        }
        val order = tracks.indices.toMutableList()
        var at = start
        while (at < tracks.size) {
            if (fixed[at]) { at++; continue }
            val from = at
            while (at < tracks.size && !fixed[at]) at++
            if (at - from < 2) continue
            val base = (from until at).toMutableList()
            if (restore && ranks != null) base.sortBy { ranks[it] }
            val planned = QueueOrder.plan(base.map(tracks::get), links, !restore, balanced, tracks[from - 1].artist, random, spacing)
            planned.forEachIndexed { i, source -> order[from + i] = base[source] }
        }
        return copy(tracks = order.map(tracks::get), ranks = if (restore) null else order.map { ranks?.get(it) ?: it })
    }
}

/** Bound retained references even when the queue is a whole library. */
internal class QueueUndo {
    private val entries = ArrayDeque<QueueEdit>()
    val available get() = entries.isNotEmpty()
    fun push(before: QueueEdit) {
        entries.addLast(before)
        while (entries.size > 1 && (entries.size > 8 || entries.sumOf { it.tracks.size } > 12000)) entries.removeFirst()
    }
    fun pop() = entries.removeLastOrNull()
    fun clear() = entries.clear()
}
