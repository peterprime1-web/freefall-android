package run.freefall.android.foundation.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionRecoveryPolicyTest {
    private fun input(
        risk: ExecutionActionRisk = ExecutionActionRisk.REVERSIBLE,
        cause: ExecutionFailureCause = ExecutionFailureCause.TRANSIENT,
        effect: ExecutionEffectKnowledge = ExecutionEffectKnowledge.CONFIRMED_NO_EFFECT,
        fresh: Boolean = true,
        retries: Int = 0,
        alternatives: Int = 0,
        alternativeAvailable: Boolean = false,
        denied: Boolean = false,
    ) = RecoveryInput(risk, cause, effect, fresh, retries, alternatives, alternativeAvailable, denied)

    @Test fun transientFailureRetriesOnlyWhenNoEffectIsConfirmed() {
        val plan = ExecutionRecoveryPolicy.decide(input())
        assertEquals(RecoveryDecision.RETRY_SAME_ACTION, plan.decision)
        assertTrue(plan.requiresSafetyRecheck)
    }

    @Test fun retryBudgetIsBounded() {
        assertEquals(
            RecoveryDecision.RETRY_SAME_ACTION,
            ExecutionRecoveryPolicy.decide(input(retries = 1)).decision,
        )
        assertEquals(
            RecoveryDecision.FAIL,
            ExecutionRecoveryPolicy.decide(input(retries = ExecutionRecoveryPolicy.MAX_SAME_ACTION_RETRIES)).decision,
        )
    }

    @Test fun staleObservationRequiresReobservation() {
        val plan = ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.OBSERVATION_STALE, fresh = false))
        assertEquals(RecoveryDecision.REOBSERVE, plan.decision)
        assertTrue(plan.requiresFreshObservation)
    }

    @Test fun changedTargetNeverReplaysOldCoordinates() {
        assertEquals(
            RecoveryDecision.REOBSERVE,
            ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.TARGET_CHANGED)).decision,
        )
    }

    @Test fun ambiguousNonIdempotentActionIsHandedOff() {
        val plan = ExecutionRecoveryPolicy.decide(
            input(risk = ExecutionActionRisk.NON_IDEMPOTENT, effect = ExecutionEffectKnowledge.MAY_HAVE_OCCURRED),
        )
        assertEquals(RecoveryDecision.HANDOFF_FOR_REVIEW, plan.decision)
    }

    @Test fun ambiguousReversibleActionMustBeVerifiedBeforeRetry() {
        val plan = ExecutionRecoveryPolicy.decide(input(effect = ExecutionEffectKnowledge.MAY_HAVE_OCCURRED))
        assertEquals(RecoveryDecision.VERIFY_OUTCOME, plan.decision)
        assertTrue(plan.requiresFreshObservation)
    }

    @Test fun completedActionIsNeverRepeated() {
        assertEquals(
            RecoveryDecision.VERIFY_OUTCOME,
            ExecutionRecoveryPolicy.decide(input(effect = ExecutionEffectKnowledge.VERIFIED_COMPLETED)).decision,
        )
    }

    @Test fun permissionFailureUsesExistingApprovalBoundary() {
        val plan = ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.PERMISSION_REQUIRED))
        assertEquals(RecoveryDecision.REQUEST_APPROVAL, plan.decision)
        assertTrue(plan.requiresSafetyRecheck)
        assertEquals(
            RecoveryDecision.FAIL,
            ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.PERMISSION_REQUIRED, denied = true)).decision,
        )
    }

    @Test fun oneSafeAlternativeIsAllowedOnlyWithinBudget() {
        assertEquals(
            RecoveryDecision.TRY_SAFE_ALTERNATIVE,
            ExecutionRecoveryPolicy.decide(input(alternativeAvailable = true, retries = 2)).decision,
        )
        assertEquals(
            RecoveryDecision.FAIL,
            ExecutionRecoveryPolicy.decide(input(alternativeAvailable = true, retries = 2, alternatives = 1)).decision,
        )
    }

    @Test fun destructiveActionIsNeverAutomaticallyRetried() {
        assertEquals(
            RecoveryDecision.HANDOFF_FOR_REVIEW,
            ExecutionRecoveryPolicy.decide(input(risk = ExecutionActionRisk.DESTRUCTIVE)).decision,
        )
    }

    @Test fun rejectedAndUnknownActionsDoNotEnterRetryLoop() {
        assertEquals(
            RecoveryDecision.FAIL,
            ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.ACTION_REJECTED)).decision,
        )
        assertEquals(
            RecoveryDecision.HANDOFF_FOR_REVIEW,
            ExecutionRecoveryPolicy.decide(input(cause = ExecutionFailureCause.UNKNOWN)).decision,
        )
    }

    @Test fun invalidCountersFailClosed() {
        assertEquals(
            RecoveryDecision.HANDOFF_FOR_REVIEW,
            ExecutionRecoveryPolicy.decide(input(retries = -1)).decision,
        )
    }
}
