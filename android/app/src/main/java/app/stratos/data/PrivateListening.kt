package app.stratos.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Process-local. A private queue must never replace the public resume point, even after exit. */
class PrivateListening {
    data class Session(val active: Boolean, val generation: Long)

    private val state = MutableStateFlow(Session(false, 0))
    val session: StateFlow<Session> = state
    val active get() = state.value.active
    @Volatile private var queueGeneration = 0L

    fun set(active: Boolean) {
        val old = state.value
        if (old.active != active) state.value = Session(active, old.generation + 1)
    }

    fun startedQueue(request: Session) { queueGeneration = request.generation }
    fun canSaveQueue() = canRecord(queueGeneration)
    fun canRecord(generation: Long) = state.value.let { !it.active && it.generation == generation }
}
