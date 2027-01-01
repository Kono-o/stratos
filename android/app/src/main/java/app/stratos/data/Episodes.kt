package app.stratos.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "episodes")
data class EpisodeProgress(
    @PrimaryKey val trackId: String, val positionMs: Long, val durationMs: Long,
    val updatedAt: Long, val finished: Boolean,
) {
    // Keep a little context when returning to a conversation.
    val resumeMs get() = if (finished) 0L else (positionMs - 3000).coerceAtLeast(0)
    companion object {
        fun capture(id: String, position: Long, duration: Long, outcome: String?, now: Long): EpisodeProgress {
            val length = duration.coerceAtLeast(0)
            val at = position.coerceIn(0, length.takeIf { it > 0 } ?: Long.MAX_VALUE)
            val done = outcome in listOf("auto", "ended", "repeat") ||
                (length > 0 && length - at <= minOf(15000L, length / 50))
            return EpisodeProgress(id, at, length, now, done)
        }
    }
}

data class EpisodeEntry(val json: String, val positionMs: Long)
