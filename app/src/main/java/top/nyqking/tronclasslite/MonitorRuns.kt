package top.nyqking.tronclasslite

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main thread only. A cancelled STARTING request still owes Android a foreground promotion. */
internal class MonitorRuns<W : Any>(seed: Long = 0) {
    enum class Phase { STARTING, RUNNING }
    data class Run<W>(val generation: Long, val watch: W, val phase: Phase)

    private var sequence = seed
    private val state = MutableStateFlow<Run<W>?>(null)
    val active = state.asStateFlow()
    private var stopRunning: (() -> Unit)? = null

    fun begin(watch: W): Long {
        check(state.value == null)
        val generation = ++sequence
        state.value = Run(generation, watch, Phase.STARTING)
        return generation
    }

    fun delivered(
        generation: Long,
        promote: () -> Unit,
        valid: (W) -> Boolean,
        stop: () -> Unit,
    ): W? {
        // This must precede even the lookup. Logout, rejection or a newer start may have removed the run.
        promote()
        val run = state.value
        if (run == null || run.generation != generation || !valid(run.watch)) {
            destroyed(generation)
            stop()
            return null
        }
        stopRunning = stop
        state.value = run.copy(phase = Phase.RUNNING)
        return run.watch
    }

    fun stop(generation: Long) {
        val run = state.value?.takeIf { it.generation == generation } ?: return
        val stop = stopRunning
        destroyed(generation)
        // While STARTING, absence of this generation is the cancellation marker.
        if (run.phase == Phase.RUNNING) stop?.invoke()
    }

    fun destroyed(generation: Long) {
        if (state.value?.generation != generation) return
        stopRunning = null
        state.value = null
    }
}
