package app.stratos.play

import app.stratos.data.Track
import java.util.PriorityQueue
import kotlin.random.Random

/** Each entry represents a position, so repeated songs remain distinct. */
internal object QueueOrder {
    fun plan(
        tracks: List<Track>, links: List<List<String>>, shuffle: Boolean,
        balanced: Boolean, previousArtist: String? = null, random: Random = Random.Default, spacing: Int = 1, priority:Set<String> = emptySet(),
    ): List<Int> {
        if (tracks.size < 2 || (!shuffle && links.isEmpty())) return tracks.indices.toList()
        val blocks = ArrayList<List<Int>>()
        val members = mutableMapOf<Int, List<Int>>()
        val used = BooleanArray(tracks.size)
        if (links.isNotEmpty()) {
            val positions = tracks.indices.groupBy { tracks[it].id }
            for (group in links) {
                if (group.size < 2 || group.distinct().size != group.size) continue
                val copies = group.map { positions[it].orEmpty() }
                // Only pair complete occurrences. Never fetch a missing track or drop a duplicate.
                repeat(copies.minOf { it.size }) { n ->
                    val block = copies.map { it[n] }
                    if (block.none { used[it] }) {
                        block.forEach { used[it] = true }
                        members[block.min()] = block
                    }
                }
            }
        }
        for (i in tracks.indices) {
            if (!used[i]) blocks.add(listOf(i)) else members[i]?.let { blocks.add(it) }
        }
        if (!shuffle) return blocks.flatten()
        blocks.shuffle(random)
        fun favored(block:List<Int>)=priority.isNotEmpty() && block.any { tracks[it].id in priority }
        if(priority.isNotEmpty()) blocks.sortByDescending { favored(it) }
        if (!balanced) return blocks.flatten()

        // Prioritize artists with the most blocks left, avoiding the last audible artist when possible.
        fun artist(i: Int) = tracks[i].artist.trim().lowercase()
        class Bucket(val artist: String, val items: ArrayDeque<List<Int>>, var tie: Int)
        val heap = PriorityQueue(compareByDescending<Bucket> { favored(it.items.first()) }.thenByDescending { it.items.size }.thenBy { it.tie })
        blocks.groupBy { artist(it.first()) }.forEach { (key, items) ->
            heap.add(Bucket(key, ArrayDeque(items), random.nextInt()))
        }
        val result = ArrayList<Int>(tracks.size)
        val recent = ArrayDeque<String>()
        val gap = spacing.coerceIn(1, 5)
        previousArtist?.let { recent.add(it.trim().lowercase()) }
        val deferred = mutableListOf<Bucket>()
        while (heap.isNotEmpty()) {
            // If every artist is still in the cooldown, relax the oldest restriction first.
            while (heap.isNotEmpty() && heap.peek()?.artist in recent) deferred.add(heap.remove())
            val next = if (heap.isNotEmpty()) heap.remove() else
                deferred.minBy { recent.lastIndexOf(it.artist) }.also { deferred.remove(it) }
            heap.addAll(deferred)
            deferred.clear()
            val block = next.items.removeFirst()
            result.addAll(block)
            for (index in block) {
                recent.addLast(artist(index))
                if (recent.size > gap) recent.removeFirst()
            }
            if (next.items.isNotEmpty()) {
                next.tie = random.nextInt()
                heap.add(next)
            }
        }
        return result
    }

    /** The current song and its remaining linked partners stay ahead of manual Play next requests. */
    fun afterGroup(tracks: List<Track>, index: Int, links: List<List<String>>): Int {
        val id = tracks.getOrNull(index)?.id ?: return tracks.size
        val group = links.firstOrNull { id in it } ?: return index + 1
        var next = index + 1
        for (partner in group.drop(group.indexOf(id) + 1)) {
            if (tracks.getOrNull(next)?.id != partner) break
            next++
        }
        return next
    }
}
