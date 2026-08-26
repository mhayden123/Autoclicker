package dev.mhayden.autoclicker.service

import dev.mhayden.autoclicker.core.StopReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RunState {
    data object Idle : RunState

    /** Visible bail-out window before the first gesture goes out. */
    data class Starting(val secondsRemaining: Int) : RunState

    data class Running(val passesCompleted: Int) : RunState
}

/**
 * Shared state between the accessibility service and the UI.
 *
 * A process-wide holder rather than a bound service: the accessibility service
 * is created by the system, both sides live in one process, and binding would
 * add lifecycle for no benefit here.
 */
object ClickerRuntime {

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    private val _runState = MutableStateFlow<RunState>(RunState.Idle)
    val runState: StateFlow<RunState> = _runState.asStateFlow()

    /** Why the last run ended, so the UI can explain a failure instead of just going quiet. */
    private val _lastStopReason = MutableStateFlow<StopReason?>(null)
    val lastStopReason: StateFlow<StopReason?> = _lastStopReason.asStateFlow()

    internal fun setServiceConnected(connected: Boolean) {
        _serviceConnected.value = connected
        if (!connected) _runState.value = RunState.Idle
    }

    internal fun setRunState(state: RunState) {
        _runState.value = state
        if (state !is RunState.Idle) _lastStopReason.value = null
    }

    internal fun setStopped(reason: StopReason) {
        _runState.value = RunState.Idle
        _lastStopReason.value = reason
    }

    fun clearStopReason() {
        _lastStopReason.value = null
    }
}
