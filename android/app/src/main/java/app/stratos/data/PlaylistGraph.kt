package app.stratos.data

/** Depth-first playback order, with each source playlist visited once even in a diamond. */
internal class PlaylistGraph(
    private val children: Map<String, List<String>>,
    private val exclusions: Map<String, Set<String>> = emptyMap(),
) {
    // A shared descendant may still contribute a song through a different, unfiltered path.
    private fun inheritedBlocks(root: String): Map<String, Set<String>> {
        if (exclusions.isEmpty()) return emptyMap()
        val blocked = mutableMapOf(root to emptySet<String>())
        val queue = ArrayDeque<String>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            val incoming = blocked.getValue(id)
            val own = exclusions[id].orEmpty()
            val outgoing = if (own.isEmpty()) incoming else incoming + own
            for (child in children[id].orEmpty()) {
                val prior = blocked[child]
                if (prior != null && (prior.isEmpty() || outgoing.containsAll(prior))) continue
                blocked[child] = prior?.intersect(outgoing) ?: outgoing
                queue.add(child)
            }
        }
        return blocked
    }

    /** Counts and playback use the same precedence. Repeated direct entries in the winning source are intentional. */
    fun <T> visit(
        root: String, direct: Map<String, List<T>>, matches: Map<String, List<T>>,
        trackId: (T) -> String, emit: (String, T, Boolean) -> Unit,
    ) {
        val inherited = inheritedBlocks(root)
        val seen = hashMapOf<String, String>()
        for (source in sources(root)) {
            val blocked = inherited[source].orEmpty()
            for (item in direct[source].orEmpty()) {
                val id = trackId(item)
                if (id !in blocked && seen.getOrPut(id) { source } == source) emit(source, item, false)
            }
            for (item in matches[source].orEmpty()) {
                val id = trackId(item)
                if (id !in blocked && id !in exclusions[source].orEmpty() && seen.putIfAbsent(id, source) == null)
                    emit(source, item, true)
            }
        }
    }

    fun sources(root: String): List<String> {
        val seen = linkedSetOf<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            val next = children[id] ?: continue
            if (seen.add(id)) stack.addAll(next.asReversed())
        }
        return seen.toList()
    }

    fun canLink(parent: String, child: String) =
        parent in children && child in children && child !in children.getValue(parent) && parent !in sources(child)
}

data class PlaylistEntry(val track: Track, val sourceId: String, val sourceName: String, val automatic: Boolean = false,
    val section: Int? = null, val rule: SmartRule? = null) {
    val sectionLabel get() = rule?.name?.takeIf { it.isNotBlank() } ?: section?.let { "Section ${it + 1}" }
}
