# Phase 8 — Android autonomous agent engine

## Goal

Give Android tasks an explicit, durable lifecycle and safe task-level controls while reusing the existing embedded brain, accessibility, dispatcher, and safety pipeline. This is not a second UI automation engine.

## Implemented

### Task lifecycle and persistence
- Explicit states: queued, planning, running, waiting-for-approval, paused, recovering, succeeded, failed, cancelled, and needs-review.
- A pure transition reducer rejects illegal transitions and prevents terminal tasks from reopening.
- SQLite schema v4 stores current lifecycle state and an append-only transition history. The v3-to-v4 upgrade adds tables without deleting existing tasks, conversations, memories, checkpoints, or skills.
- Existing brain task updates drive lifecycle transitions. Process-interrupted active tasks are marked NEEDS_REVIEW and are never auto-resumed.

### Task controls
- Activity exposes task-level Pause, Resume, and Cancel independently of foreground-session controls.
- Pause stops further queued command dispatch; an already executing command is allowed to finish. Screen capture and the foreground session continue.
- Resume requires a screen frame newer than the pause checkpoint. Pending pre-pause commands are discarded and reported as rejected so the planner must reconsider rather than blindly replay them.
- Cancel drops queued commands, sends the existing task-stop signal, and leaves the foreground session running.
- A bounded queue rejects excess commands rather than allowing unbounded growth.
- If a second task becomes active while another is still active, the new task is rejected and recorded as failed; the existing task is stopped rather than silently interleaved.

### Observation, recovery, and reporting
- The existing brain remains responsible for fresh observations between actions, final goal verification, bounded planner turns/time, and recovery/handoff when semantic targets are stale or uncertain.
- Task resume is gated on a fresh Android screen frame. It does not automatically replay commands queued before pause.
- Activity shows task status, lifecycle state, action/progress checkpoints, status history, and lifecycle transitions.
- Audit entries contain action categories, safe labels, state changes and timestamps—not typed message contents, credentials, or file contents.

## Safety invariants

- All actions still pass through the existing dispatcher, safety gate, mode restrictions, app blocklist, confirmation overlay, and time-limited global approval.
- Temporary global approval does not grant Android runtime permissions, SAF grants, MediaProjection, Accessibility, overlay, or Shizuku permissions.
- Task pause/cancel and service shutdown prevent later queued actions from dispatching. The currently executing action is not forcefully interrupted; its outcome is handled before the queue stops.
- Interrupted work becomes NEEDS_REVIEW. There is no automatic task resume after process death.
- No arbitrary shell access, broad storage access, or parallel UI automation path was added.
- Reusable skills remain opt-in, user-reviewed, disabled by default, and subject to the same runtime safety checks.

## Validation checklist

CI must pass Python syntax/tests, Android unit tests, and debug APK assembly. Physical-device testing is still required for:
1. Upgrade an existing v3 install and confirm all previous data remains.
2. Pause during an action and during queued commands; confirm the in-flight action may finish but no later queued action dispatches.
3. Resume only after a new screen frame; verify stale queued commands are rejected and planner recovery is safe.
4. Cancel during execution and confirm the foreground session remains connected.
5. Trigger a second task while one is active and confirm it is rejected without interleaving.
6. Test approval, global temporary approval, SAF operations, reusable skills, safety modes, app switching, and process-death NEEDS_REVIEW behavior.
7. Verify final goal success is based on the brain's final verification, not merely a successful command result.

## Out of scope

- Windows–Android pairing and cross-device transport.
- Proactive background actions without a user task.
- Automatic execution of queued tasks after the active task finishes.
- Automatic task recovery after process death.
