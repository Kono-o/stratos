package app.stratos.play

/** Elapsed time is independent of wall-clock corrections and jumps in media position. */
internal class ListenClock {
    private var last: Long? = null
    private var playing = false
    private var waiting = false
    var ms = 0L
        private set
    var stalls = 0
        private set
    var stalledMs = 0L
        private set
    var forward = 0L
        private set
    var backward = 0L
        private set
    var seeks = 0
        private set
    val buckets = LongArray(12)

    fun tick(now: Long, active: Boolean, buffering: Boolean, position: Long, duration: Long) {
        val elapsed = (now - (last ?: now)).coerceAtLeast(0)
        if (playing) {
            ms += elapsed
            if (duration > 0) buckets[(position * buckets.size / duration).coerceIn(0, 11).toInt()] += elapsed
        }
        if (waiting) stalledMs += elapsed
        if (buffering && !waiting) stalls++
        last = now
        playing = active
        waiting = buffering
    }

    fun seek(delta: Long) {
        if (delta == 0L) return
        seeks++
        if (delta > 0) forward += delta else backward -= delta
    }
}
