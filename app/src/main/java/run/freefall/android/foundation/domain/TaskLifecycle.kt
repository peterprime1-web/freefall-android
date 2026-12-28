package run.freefall.android.foundation.domain

/**
 * Task-level lifecycle, deliberately separate from foreground-service/session state.
 *
 * This reducer is pure: callers persist accepted transitions and perform side effects
 * (dispatch cancellation, observation, UI updates) only after a transition is accepted.
 */
enum class TaskLifecycleState {
    QUEUED,
    PLANNING,
    RUNNING,
    WAITING_FOR_APPROVAL,
    PAUSED,
    RECOVERING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    NEEDS_REVIEW;

    val isTerminal: Boolean
        get() = this in setOf(SUCCEEDED, FAILED, CANCELLED, NEEDS_REVIEW)
}

enum class TaskLifecycleEvent {
    START,
    PLAN_READY,
    ACTION_STARTED,
    WAIT_FOR_APPROVAL,
    APPROVAL_GRANTED,
    APPROVAL_DENIED,
    PAUSE,
    RESUME,
    RECOVERY_REQUIRED,
    RECOVERY_SUCCEEDED,
    SUCCEED,
    FAIL,
    CANCEL,
    PROCESS_INTERRUPTED,
}

object TaskLifecycle {
    private val transitions: Map<TaskLifecycleState, Map<TaskLifecycleEvent, TaskLifecycleState>> = mapOf(
        TaskLifecycleState.QUEUED to mapOf(
            TaskLifecycleEvent.START to TaskLifecycleState.PLANNING,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.FAIL to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.PAUSE to TaskLifecycleState.PAUSED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
        TaskLifecycleState.PLANNING to mapOf(
            TaskLifecycleEvent.PLAN_READY to TaskLifecycleState.RUNNING,
            TaskLifecycleEvent.WAIT_FOR_APPROVAL to TaskLifecycleState.WAITING_FOR_APPROVAL,
            TaskLifecycleEvent.PAUSE to TaskLifecycleState.PAUSED,
            TaskLifecycleEvent.FAIL to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
        TaskLifecycleState.RUNNING to mapOf(
            TaskLifecycleEvent.WAIT_FOR_APPROVAL to TaskLifecycleState.WAITING_FOR_APPROVAL,
            TaskLifecycleEvent.PAUSE to TaskLifecycleState.PAUSED,
            TaskLifecycleEvent.RECOVERY_REQUIRED to TaskLifecycleState.RECOVERING,
            TaskLifecycleEvent.SUCCEED to TaskLifecycleState.SUCCEEDED,
            TaskLifecycleEvent.FAIL to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
        TaskLifecycleState.WAITING_FOR_APPROVAL to mapOf(
            TaskLifecycleEvent.APPROVAL_GRANTED to TaskLifecycleState.RUNNING,
            TaskLifecycleEvent.APPROVAL_DENIED to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.PAUSE to TaskLifecycleState.PAUSED,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
        TaskLifecycleState.PAUSED to mapOf(
            TaskLifecycleEvent.RESUME to TaskLifecycleState.RECOVERING,
            TaskLifecycleEvent.FAIL to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.SUCCEED to TaskLifecycleState.SUCCEEDED,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
        TaskLifecycleState.RECOVERING to mapOf(
            TaskLifecycleEvent.RECOVERY_SUCCEEDED to TaskLifecycleState.RUNNING,
            TaskLifecycleEvent.SUCCEED to TaskLifecycleState.SUCCEEDED,
            TaskLifecycleEvent.WAIT_FOR_APPROVAL to TaskLifecycleState.WAITING_FOR_APPROVAL,
            TaskLifecycleEvent.PAUSE to TaskLifecycleState.PAUSED,
            TaskLifecycleEvent.FAIL to TaskLifecycleState.FAILED,
            TaskLifecycleEvent.CANCEL to TaskLifecycleState.CANCELLED,
            TaskLifecycleEvent.PROCESS_INTERRUPTED to TaskLifecycleState.NEEDS_REVIEW,
        ),
    )

    /** Returns null for an illegal transition; terminal states never transition. */
    fun transition(
        current: TaskLifecycleState,
        event: TaskLifecycleEvent,
    ): TaskLifecycleState? = transitions[current]?.get(event)

    fun canTransition(current: TaskLifecycleState, event: TaskLifecycleEvent): Boolean =
        transition(current, event) != null
}
