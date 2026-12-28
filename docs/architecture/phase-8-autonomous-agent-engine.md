# Phase 8 — Android autonomous agent engine

## Goal

Turn the existing Android planner/executor into a task-oriented agent that can manage a complete user goal across multiple bounded steps, observe outcomes, recover safely, and report a truthful result. This phase extends the bundled upstream Freefall brain and the existing Kotlin execution service; it must not create a parallel computer-use engine.

## Existing foundations to reuse

- The embedded Python brain already plans and dispatches actions, observes screen frames, verifies task completion, and has bounded retry/turn guards.
- Kotlin already owns command execution, app/package checks, Accessibility/Shizuku, capture, confirmation overlays, safety modes, task cancellation, and a durable SQLite task/checkpoint history.
- Phase 7 adds structured planner progress notes, reusable skill replay, and bounded handoff to fresh planning.
- The foreground service already has session pause/resume controls. Those controls must not be confused with task pause/resume.

## Phase 8 deliverables

### 8.1 Task lifecycle coordinator
- Introduce explicit task lifecycle states and legal transitions: queued, planning, running, waiting-for-approval, paused, recovering, succeeded, failed, cancelled, and needs-review.
- Keep one active mutating task per session. Reject or queue conflicting starts deterministically; never silently replace an active task.
- Persist lifecycle transitions and safe summaries in the existing private task store.
- Keep task identity stable across planner turns and recovery handoffs.

### 8.2 Task controls
- Add task-specific pause, resume, and cancel controls. Pausing a task must stop new dispatch and leave the Primus foreground session available; it must not merely pause screen capture.
- Resume only from a verified fresh observation and a persisted checkpoint. Never replay an action whose outcome is uncertain.
- Keep service/session pause distinct from task pause in UI, notifications, and protocol.
- A cancellation is terminal for that task and must invalidate queued commands for its generation.

### 8.3 Observe, verify, and recover
- After each meaningful action, wait for a fresh observation and record an outcome category without storing typed content, credentials, message bodies, or file contents.
- Distinguish command accepted, action outcome observed, and user goal verified.
- Replan from the current screen when a target becomes stale, an app changes, or the observed result differs from expectation.
- Bound recovery attempts, elapsed time, planner turns, and action count. Repeated failure must stop and request user input rather than loop.
- Never report success solely because the final command was accepted.

### 8.4 Task timeline and reporting
- Show lifecycle state, current step, completed/failed/uncertain actions, recovery attempts, and the final verification result in Activity.
- Provide a concise user-facing explanation when blocked, waiting for approval, or requiring review.
- Keep task audit data privacy-minimal: action category, status, timestamps, and safe summaries only.

## Safety invariants

- All computer actions continue through the existing dispatcher, safety gate, mode restrictions, app blocklist, approval overlay, and time-limited global approval.
- Temporary global approval does not grant Android runtime permissions, SAF grants, MediaProjection, Accessibility, overlay, or Shizuku permissions.
- A task pause, cancellation, kill switch, approval denial, or service shutdown must prevent subsequent queued actions from dispatching.
- Do not automatically resume tasks after process death. Mark interrupted work NEEDS_REVIEW.
- Do not add arbitrary shell access, broad storage access, or a second UI automation path.
- Reusable skills remain opt-in, user-reviewed, disabled by default, and subject to the same runtime safety checks.

## Implementation sequence

1. Audit the current task protocol, SQLite task store, dispatch queue, and existing service pause/resume/cancel paths.
2. Add a tested task lifecycle/state-transition layer and persist it without destructive schema migration.
3. Wire task-specific pause/resume/cancel through the Kotlin client and embedded Python brain, keeping session controls separate.
4. Add fresh-observation checkpoints and bounded recovery handoffs.
5. Update Activity task timeline and notification actions to reflect task state.
6. Run Python tests, Gradle unit tests, debug APK assembly, and review the device checklist.

## Acceptance criteria

- Starting a second mutating task cannot overwrite or interleave with the active task.
- Task pause prevents new commands while screen observation and the foreground session can remain available.
- Resume uses a fresh screen and never repeats an action with an uncertain outcome.
- Cancel prevents queued commands from dispatching and leaves the session alive.
- Stale targets and unexpected outcomes trigger bounded replanning from current state.
- Reaching an action-count, turn, time, or recovery limit ends safely with a truthful status.
- A task interrupted by process death becomes NEEDS_REVIEW and never auto-resumes.
- Success requires final goal verification, not merely successful command dispatch.
- Existing temporary approval, SAF, file tools, reusable skills, and all safety modes continue to behave as before.

## Explicitly out of scope

- Windows–Android pairing and cross-device transport.
- Proactive background actions without a user task.
- New computer interaction engines or arbitrary shell execution.
- Automatic execution of queued tasks after the active task finishes.
- Automatic task recovery after process death.
