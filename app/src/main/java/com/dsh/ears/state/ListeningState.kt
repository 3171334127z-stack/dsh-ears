package com.dsh.ears.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Strict lifecycle state machine for DSH Ears system audio listening.
 *
 * Legal transitions:
 * IDLE -> REQUESTING_CONSENT | ERROR
 * REQUESTING_CONSENT -> LISTENING | IDLE | ERROR
 * LISTENING -> PAUSED | STOPPING | ERROR
 * PAUSED -> LISTENING | STOPPING | ERROR
 * STOPPING -> IDLE | ERROR
 * ERROR -> IDLE | REQUESTING_CONSENT
 */
enum class ListeningState {
    IDLE,
    REQUESTING_CONSENT,
    LISTENING,
    PAUSED,
    STOPPING,
    ERROR;

    /** Maps to Module C Context Store wire status enum. */
    fun toContextStatus(): String = when (this) {
        IDLE, REQUESTING_CONSENT, STOPPING -> "IDLE"
        LISTENING -> "LISTENING"
        PAUSED -> "PAUSED"
        ERROR -> "ERROR"
    }

    fun labelZh(): String = when (this) {
        IDLE -> "待机"
        REQUESTING_CONSENT -> "等待授权"
        LISTENING -> "监听中"
        PAUSED -> "已暂停"
        STOPPING -> "停止中"
        ERROR -> "异常"
    }
}

data class ListeningStatusSnapshot(
    val state: ListeningState = ListeningState.IDLE,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

class InvalidStateTransitionException(
    val from: ListeningState,
    val to: ListeningState,
) : IllegalStateException("Illegal listening state transition: $from -> $to")

class ListeningStateMachine(
    initialState: ListeningState = ListeningState.IDLE,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val _status = MutableStateFlow(
        ListeningStatusSnapshot(state = initialState, updatedAtMs = clock())
    )
    val status: StateFlow<ListeningStatusSnapshot> = _status.asStateFlow()

    val current: ListeningState
        get() = _status.value.state

    /**
     * Checks whether [from] -> [to] is permitted without skipping states.
     */
    fun canTransition(from: ListeningState, to: ListeningState): Boolean {
        if (from == to) return true
        return when (from) {
            ListeningState.IDLE ->
                to == ListeningState.REQUESTING_CONSENT || to == ListeningState.ERROR
            ListeningState.REQUESTING_CONSENT ->
                to == ListeningState.LISTENING || to == ListeningState.IDLE || to == ListeningState.ERROR
            ListeningState.LISTENING ->
                to == ListeningState.PAUSED || to == ListeningState.STOPPING || to == ListeningState.ERROR
            ListeningState.PAUSED ->
                to == ListeningState.LISTENING || to == ListeningState.STOPPING || to == ListeningState.ERROR
            ListeningState.STOPPING ->
                to == ListeningState.IDLE || to == ListeningState.ERROR
            ListeningState.ERROR ->
                to == ListeningState.IDLE || to == ListeningState.REQUESTING_CONSENT
        }
    }

    /**
     * Transitions strictly to [target]. Throws [InvalidStateTransitionException] on illegal jumps.
     */
    fun transitionTo(target: ListeningState, errorMessage: String? = null): ListeningStatusSnapshot {
        synchronized(lock) {
            val from = _status.value.state
            if (!canTransition(from, target)) {
                throw InvalidStateTransitionException(from, target)
            }
            val next = ListeningStatusSnapshot(
                state = target,
                errorMessage = if (target == ListeningState.ERROR) errorMessage ?: "未知错误" else null,
                updatedAtMs = clock(),
            )
            _status.value = next
            return next
        }
    }

    /**
     * Attempts a transition and returns true if allowed, false otherwise.
     */
    fun tryTransitionTo(target: ListeningState, errorMessage: String? = null): Boolean {
        synchronized(lock) {
            val from = _status.value.state
            if (!canTransition(from, target)) return false
            _status.value = ListeningStatusSnapshot(
                state = target,
                errorMessage = if (target == ListeningState.ERROR) errorMessage ?: "未知错误" else null,
                updatedAtMs = clock(),
            )
            return true
        }
    }

    /**
     * Forces a safe ERROR state from any current state.
     */
    fun fail(reason: String): ListeningStatusSnapshot = transitionTo(ListeningState.ERROR, reason)
}
