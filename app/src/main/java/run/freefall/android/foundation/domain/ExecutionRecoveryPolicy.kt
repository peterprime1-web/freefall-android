package run.freefall.android.foundation.domain

/**
 * A deliberately conservative decision engine for recovering a failed action.
 *
 * It does not execute or authorize actions. The caller must re-observe the
 * device, re-run the existing Safety gate, and obtain approval where required.
 */
enum class ExecutionActionRisk {
    READ_ONLY,
    REVERSIBLE,
    NON_IDEMPOTENT,
    DESTRUCTIVE,
}

enum class ExecutionFailureCause {
    TRANSIENT,
    TARGET_CHANGED,
    OBSERVATION_STALE,
    PERMISSION_REQUIRED,
    ACTION_REJECTED,
    UNKNOWN,
}

enum class ExecutionEffectKnowledge {
    NOT_STARTED,
    CONFIRMED_NO_EFFECT,
    MAY_HAVE_OCCURRED,
    VERIFIED_COMPLETED,
}

enum class RecoveryDecision {
    REOBSERVE,
    RETRY_SAME_ACTION,
    TRY_SAFE_ALTERNATIVE,
    REQUEST_APPROVAL,
    VERIFY_OUTCOME,
    HANDOFF_FOR_REVIEW,
    FAIL,
}

data class RecoveryInput(
    val risk: ExecutionActionRisk,
    val cause: ExecutionFailureCause,
    val effect: ExecutionEffectKnowledge,
    val observationFresh: Boolean,
    val sameActionAttempts: Int = 0,
    val alternativeAttempts: Int = 0,
    val safeAlternativeAvailable: Boolean = false,
    val approvalDenied: Boolean = false,
)

data class RecoveryPlan(
    val decision: RecoveryDecision,
    val reason: String,
    val requiresFreshObservation: Boolean = false,
    val requiresSafetyRecheck: Boolean = false,
)

/**
 * Bounded policy: at most two retries of a confirmed-not-started safe action,
 * and one safe alternative. Ambiguous side effects are never blindly replayed.
 */
object ExecutionRecoveryPolicy {
    const val MAX_SAME_ACTION_RETRIES = 2
    const val MAX_SAFE_ALTERNATIVES = 1

    fun decide(input: RecoveryInput): RecoveryPlan {
        if (input.sameActionAttempts < 0 || input.alternativeAttempts < 0) {
            return handoff("Invalid recovery counters; refusing automatic execution.")
        }

        if (input.effect == ExecutionEffectKnowledge.VERIFIED_COMPLETED) {
            return RecoveryPlan(RecoveryDecision.VERIFY_OUTCOME, "Action is already verified complete; do not execute it again.")
        }

        if (input.cause == ExecutionFailureCause.PERMISSION_REQUIRED) {
            return if (input.approvalDenied) {
                RecoveryPlan(RecoveryDecision.FAIL, "Required permission or approval was denied.")
            } else {
                RecoveryPlan(
                    RecoveryDecision.REQUEST_APPROVAL,
                    "The existing approval flow must authorize this operation before it can continue.",
                    requiresSafetyRecheck = true,
                )
            }
        }

        if (input.effect == ExecutionEffectKnowledge.MAY_HAVE_OCCURRED) {
            return if (input.risk == ExecutionActionRisk.NON_IDEMPOTENT ||
                input.risk == ExecutionActionRisk.DESTRUCTIVE
            ) {
                handoff("The action may already have taken effect; replay could duplicate or compound it.")
            } else {
                RecoveryPlan(
                    RecoveryDecision.VERIFY_OUTCOME,
                    "Check the current device state before deciding whether any action is still needed.",
                    requiresFreshObservation = true,
                )
            }
        }

        if (input.cause == ExecutionFailureCause.ACTION_REJECTED) {
            return RecoveryPlan(RecoveryDecision.FAIL, "The platform rejected the action; automatic retries are not appropriate.")
        }

        if (input.cause == ExecutionFailureCause.UNKNOWN) {
            return handoff("The failure is not classified well enough for automatic recovery.")
        }

        if (!input.observationFresh || input.cause == ExecutionFailureCause.OBSERVATION_STALE ||
            input.cause == ExecutionFailureCause.TARGET_CHANGED
        ) {
            return RecoveryPlan(
                RecoveryDecision.REOBSERVE,
                "Refresh the screen and target context before planning another action.",
                requiresFreshObservation = true,
            )
        }

        val safeToRepeat = input.risk == ExecutionActionRisk.READ_ONLY ||
            input.risk == ExecutionActionRisk.REVERSIBLE
        val definitelyNoEffect = input.effect == ExecutionEffectKnowledge.NOT_STARTED ||
            input.effect == ExecutionEffectKnowledge.CONFIRMED_NO_EFFECT

        if (!safeToRepeat || !definitelyNoEffect) {
            return handoff("The action is not proven safe to repeat automatically.")
        }

        if (input.cause == ExecutionFailureCause.TRANSIENT &&
            input.sameActionAttempts < MAX_SAME_ACTION_RETRIES
        ) {
            return RecoveryPlan(
                RecoveryDecision.RETRY_SAME_ACTION,
                "Transient failure with confirmed no effect; retry budget remains.",
                requiresSafetyRecheck = true,
            )
        }

        if (input.safeAlternativeAvailable &&
            input.alternativeAttempts < MAX_SAFE_ALTERNATIVES
        ) {
            return RecoveryPlan(
                RecoveryDecision.TRY_SAFE_ALTERNATIVE,
                "Use one bounded alternative strategy after rechecking the current target and safety policy.",
                requiresFreshObservation = true,
                requiresSafetyRecheck = true,
            )
        }

        return RecoveryPlan(RecoveryDecision.FAIL, "No safe automatic recovery path remains.")
    }

    private fun handoff(reason: String) = RecoveryPlan(
        RecoveryDecision.HANDOFF_FOR_REVIEW,
        reason,
        requiresFreshObservation = true,
    )
}
