package run.freefall.android.foundation.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLifecycleTest {
    @Test
    fun taskCanMoveThroughPlanningApprovalPauseAndRecovery() {
        var state = TaskLifecycleState.QUEUED
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.START)!!
        assertEquals(TaskLifecycleState.PLANNING, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.PLAN_READY)!!
        assertEquals(TaskLifecycleState.RUNNING, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.WAIT_FOR_APPROVAL)!!
        assertEquals(TaskLifecycleState.WAITING_FOR_APPROVAL, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.APPROVAL_GRANTED)!!
        assertEquals(TaskLifecycleState.RUNNING, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.PAUSE)!!
        assertEquals(TaskLifecycleState.PAUSED, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.RESUME)!!
        assertEquals(TaskLifecycleState.RECOVERING, state)
        state = TaskLifecycle.transition(state, TaskLifecycleEvent.RECOVERY_SUCCEEDED)!!
        assertEquals(TaskLifecycleState.RUNNING, state)
    }

    @Test
    fun terminalStatesCannotBeReopened() {
        for (terminal in listOf(
            TaskLifecycleState.SUCCEEDED,
            TaskLifecycleState.FAILED,
            TaskLifecycleState.CANCELLED,
            TaskLifecycleState.NEEDS_REVIEW,
        )) {
            assertTrue(terminal.isTerminal)
            assertNull(TaskLifecycle.transition(terminal, TaskLifecycleEvent.RESUME))
            assertNull(TaskLifecycle.transition(terminal, TaskLifecycleEvent.START))
        }
    }

    @Test
    fun processInterruptionRequiresReviewRatherThanAutoResume() {
        assertEquals(
            TaskLifecycleState.NEEDS_REVIEW,
            TaskLifecycle.transition(TaskLifecycleState.RUNNING, TaskLifecycleEvent.PROCESS_INTERRUPTED),
        )
        assertFalse(TaskLifecycle.canTransition(TaskLifecycleState.NEEDS_REVIEW, TaskLifecycleEvent.RESUME))
    }

    @Test
    fun approvalDenialAndCancellationAreTerminal() {
        assertEquals(
            TaskLifecycleState.FAILED,
            TaskLifecycle.transition(TaskLifecycleState.WAITING_FOR_APPROVAL, TaskLifecycleEvent.APPROVAL_DENIED),
        )
        assertEquals(
            TaskLifecycleState.CANCELLED,
            TaskLifecycle.transition(TaskLifecycleState.RUNNING, TaskLifecycleEvent.CANCEL),
        )
    }

    @Test
    fun queuedTaskCanPauseAndResumeThroughRecovery() {
        assertEquals(
            TaskLifecycleState.PAUSED,
            TaskLifecycle.transition(TaskLifecycleState.QUEUED, TaskLifecycleEvent.PAUSE),
        )
        assertEquals(
            TaskLifecycleState.RECOVERING,
            TaskLifecycle.transition(TaskLifecycleState.PAUSED, TaskLifecycleEvent.RESUME),
        )
    }

    @Test
    fun verifiedCompletionCanArriveWhilePausedOrRecovering() {
        assertEquals(
            TaskLifecycleState.SUCCEEDED,
            TaskLifecycle.transition(TaskLifecycleState.PAUSED, TaskLifecycleEvent.SUCCEED),
        )
        assertEquals(
            TaskLifecycleState.SUCCEEDED,
            TaskLifecycle.transition(TaskLifecycleState.RECOVERING, TaskLifecycleEvent.SUCCEED),
        )
    }

    @Test
    fun illegalTransitionsAreRejected() {
        assertNull(TaskLifecycle.transition(TaskLifecycleState.QUEUED, TaskLifecycleEvent.SUCCEED))
        assertNull(TaskLifecycle.transition(TaskLifecycleState.PAUSED, TaskLifecycleEvent.ACTION_STARTED))
        assertNull(TaskLifecycle.transition(TaskLifecycleState.RUNNING, TaskLifecycleEvent.RESUME))
    }
}
