package app.stratos.data

import java.io.File
import java.util.concurrent.Executor
import kotlinx.serialization.Serializable

/**
 * The queue to resume. Songs are written only when they change; the position is a few bytes in its own file.
 * Writes run in order on [writer], and only the latest pending one is kept.
 */
internal class QueueStore(private val folder: File, private val writer: Executor) {
    /** [queue] ties a position to the exact list it was measured in. */
    @Serializable private data class Stored(val id: Long, val queue: SavedQueue)
    @Serializable private data class Spot(val queue: Long, val index: Int, val positionMs: Long)

    private val list = File(folder, "queue.json")
    private val spot = File(folder, "position.json")
    private val lock = Any()
    private var loaded = false
    private var latest: SavedQueue? = null
    private var pending = false
    // Only touched by the writer, apart from the first load.
    @Volatile private var written: Stored? = null

    fun load(): SavedQueue? = synchronized(lock) {
        if (!loaded) {
            loaded = true
            written = read<Stored>(list)
            val at = read<Spot>(spot)?.takeIf { it.queue == written?.id }
            latest = written?.queue?.let { q -> if (at == null) q else q.copy(index = at.index, positionMs = at.positionMs) }?.usable()
        }
        latest
    }

    fun save(queue: SavedQueue?) {
        synchronized(lock) {
            load()
            latest = queue?.usable()
            if (pending) return
            pending = true
        }
        writer.execute(::write)
    }

    private fun write() {
        val queue = synchronized(lock) { pending = false; latest }
        try {
            if (queue == null) {
                written = null
                list.delete(); spot.delete()
                return
            }
            folder.mkdirs()
            val same = written?.takeIf { it.queue.copy(index = queue.index, positionMs = queue.positionMs) == queue }
            val stored = same ?: Stored((written?.id ?: 0L).coerceAtLeast(System.currentTimeMillis()) + 1, queue)
            if (same == null) { replace(list, AppJson.encodeToString(stored)); written = stored }
            replace(spot, AppJson.encodeToString(Spot(stored.id, queue.index, queue.positionMs)))
        } catch (_: java.io.IOException) {
            // A full disk keeps the previous resume point.
        }
    }

    private fun replace(file: File, text: String) {
        val next = File(folder, file.name + ".new")
        next.writeText(text)
        if (!next.renameTo(file)) throw java.io.IOException("Couldn't replace ${file.name}")
    }

    private inline fun <reified T> read(file: File): T? =
        runCatching { AppJson.decodeFromString<T>(file.readText()) }.getOrNull()
}

private fun SavedQueue.usable(): SavedQueue? = if (tracks.isEmpty()) null else copy(
    index = index.coerceIn(tracks.indices), positionMs = positionMs.coerceAtLeast(0),
    originalPositions = originalPositions?.takeIf { it.size == tracks.size },
    pins = pins.filterTo(hashSetOf()) { it in tracks.indices },
)
