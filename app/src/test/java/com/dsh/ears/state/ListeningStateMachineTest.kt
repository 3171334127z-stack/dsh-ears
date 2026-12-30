package com.dsh.ears.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningStateMachineTest {

    @Test
    fun happyPathTransitionsSucceedInExactOrder() {
        var now = 1000L
        val sm = ListeningStateMachine(clock = { now })
        assertEquals(ListeningState.IDLE, sm.current)

        now = 2000L
        sm.transitionTo(ListeningState.REQUESTING_CONSENT)
        assertEquals(ListeningState.REQUESTING_CONSENT, sm.current)
        assertEquals("IDLE", sm.current.toContextStatus())

        now = 3000L
        sm.transitionTo(ListeningState.LISTENING)
        assertEquals(ListeningState.LISTENING, sm.current)
        assertEquals("LISTENING", sm.current.toContextStatus())

        now = 4000L
        sm.transitionTo(ListeningState.PAUSED)
        assertEquals(ListeningState.PAUSED, sm.current)
        assertEquals("PAUSED", sm.current.toContextStatus())

        now = 5000L
        sm.transitionTo(ListeningState.LISTENING)
        assertEquals(ListeningState.LISTENING, sm.current)

        now = 6000L
        sm.transitionTo(ListeningState.STOPPING)
        assertEquals(ListeningState.STOPPING, sm.current)

        now = 7000L
        sm.transitionTo(ListeningState.IDLE)
        assertEquals(ListeningState.IDLE, sm.current)
        assertNull(sm.status.value.errorMessage)
    }

    @Test(expected = InvalidStateTransitionException::class)
    fun idleCannotJumpDirectlyToListening() {
        val sm = ListeningStateMachine()
        sm.transitionTo(ListeningState.LISTENING)
    }

    @Test(expected = InvalidStateTransitionException::class)
    fun idleCannotJumpDirectlyToPaused() {
        val sm = ListeningStateMachine()
        sm.transitionTo(ListeningState.PAUSED)
    }

    @Test
    fun illegalJumpsReturnFalseInTryTransition() {
        val sm = ListeningStateMachine()
        assertFalse(sm.tryTransitionTo(ListeningState.LISTENING))
        assertFalse(sm.tryTransitionTo(ListeningState.PAUSED))
        assertFalse(sm.tryTransitionTo(ListeningState.STOPPING))

        sm.transitionTo(ListeningState.REQUESTING_CONSENT)
        assertFalse(sm.tryTransitionTo(ListeningState.PAUSED))
        assertFalse(sm.tryTransitionTo(ListeningState.STOPPING))

        assertTrue(sm.tryTransitionTo(ListeningState.LISTENING))
        assertFalse(sm.tryTransitionTo(ListeningState.REQUESTING_CONSENT))
    }

    @Test
    fun errorCanBeEnteredFromAnyStateAndRecoveredToIdleOrConsent() {
        val sm = ListeningStateMachine()
        sm.fail("模型缺失")
        assertEquals(ListeningState.ERROR, sm.current)
        assertEquals("模型缺失", sm.status.value.errorMessage)
        assertEquals("ERROR", sm.current.toContextStatus())

        assertFalse(sm.tryTransitionTo(ListeningState.LISTENING))
        assertTrue(sm.tryTransitionTo(ListeningState.IDLE))
        assertNull(sm.status.value.errorMessage)

        sm.transitionTo(ListeningState.REQUESTING_CONSENT)
        sm.fail("用户权限被撤销")
        assertEquals(ListeningState.ERROR, sm.current)
        assertTrue(sm.tryTransitionTo(ListeningState.REQUESTING_CONSENT))
    }
}
