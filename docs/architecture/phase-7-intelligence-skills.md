# Phase 7 — Intelligence and reusable skills

## Goal

Make Primus better at multi-step work without turning it into an unrestricted macro recorder. Phase 7 adds structured task planning, safe reuse of previously successful workflows, explicit progress/outcome tracking, and bounded recovery.

This phase builds on the existing Android task history/checkpoint store and the portable routine primitives in `freefall.tasks.routines` (`Routine`, `Step`, and `Recording`). Those primitives already constrain reusable actions to semantic accessibility targets and reject sensitive or untrusted values; Phase 7 must wire them into the live planner rather than inventing a second command language.

## Current baseline

- The planner streams command lines, executes them through the safety gate, and observes the next screen before continuing.
- Android persists task status, task events, and privacy-minimised checkpoints in SQLite.
- Interrupted tasks are marked `NEEDS_REVIEW`; they are not replayed automatically.
- The routine module can describe safe semantic steps, but routine capture, persistence, matching, and replay are not yet connected to the Android planner loop.
- Temporary global approval remains a separate, process-local convenience grant. It must never weaken mode checks, protected-app restrictions, Android permissions, or per-action confirmation when inactive.

## Work breakdown

### 7.1 — Reusable skill foundation

1. Add a versioned, bounded local skill store backed by the existing private task database/data directory.
2. Persist only validated routine payloads: user goal pattern, safe target description, and semantic accessibility steps.
3. Never persist screenshots, raw command lines, arbitrary typed text, credentials, phone numbers, message bodies, or file contents.
4. Save only after the task is explicitly reported complete and the recording remains eligible. A user must be able to inspect, disable, or delete a saved skill.
5. Add deterministic tests for validation, redaction, schema versioning, duplicate handling, and corruption recovery.

### 7.2 — Skill retrieval and safe execution

1. Match skills by goal/intent similarity using bounded local metadata; do not send the skill library to a model wholesale.
2. Offer a matching skill as a candidate, not an unconditional macro.
3. Re-resolve every semantic target against the current live accessibility tree immediately before use. If the target is missing, ambiguous, disabled, stale, in a dialog, or sensitive, abandon the shortcut and return to normal planning.
4. Re-run the normal safety gate and approval path for every mutating action. A saved skill never carries approval forward.
5. Verify the observed screen outcome after each meaningful step. Fall back to fresh planning when verification fails.

### 7.3 — Structured task plans and progress

1. Represent complex goals as ordered, bounded steps with a status, expected outcome, and safe retry policy.
2. Persist step transitions and concise progress summaries in the existing task checkpoint timeline.
3. Distinguish command acknowledgement from verified completion. A step is complete only when the expected state is observed or the planner has an explicit reason it cannot be verified.
4. Surface current step, completed steps, blocked reason, and next action in Activity.

### 7.4 — Recovery and learning controls

1. On a failed or changed screen, capture fresh state and re-plan from the last verified checkpoint; never blindly replay an uncertain mutation.
2. Bound retries and total work; stop on repeated failure, user interruption, approval denial, timeout, or safety refusal.
3. Do not automatically resume interrupted tasks after process restart. Offer a review/resume decision with a fresh plan.
4. Keep learning opt-in and transparent. Users can review and remove skills; no background collection of unrelated activity.

## Non-negotiable safety invariants

- Existing Dry-run, Guide, Background, and Drive semantics remain authoritative.
- Every action still passes through the current safety gate and Android capability checks.
- Temporary global approval only answers confirmation requests that are already eligible for confirmation; it does not grant OS permissions or override safety rules.
- No skill may contain or replay secrets, arbitrary shell commands, raw coordinates, unbounded text, or hidden side effects.
- File mutations, messaging, purchases, account changes, and other consequential actions retain their current confirmation requirements.
- User stop/interruption takes priority over a plan or skill.

## Acceptance criteria

- A completed eligible workflow can be saved as a reviewable skill without recording private payloads.
- A matching skill is used only when its semantic targets resolve uniquely in the current screen and all normal safety checks pass.
- A changed UI causes a safe fallback to fresh planning, not blind replay.
- Complex tasks expose durable, ordered progress and verified outcomes.
- A failed step is retried only under a bounded, explicitly safe policy; uncertain mutations are never repeated automatically.
- Unit tests cover skill validation, persistence, retrieval, stale-target fallback, approval preservation, interruption, and recovery.
- CI passes Python tests, Android unit tests, and debug APK assembly. Real-device verification remains a separate required check for accessibility-tree and UI behavior.

## Implementation status

### 7.1 — Implemented in this branch
- Android advertises the existing `routines` protocol only to its embedded brain, alongside accessibility-element support.
- Skill learning is an explicit Settings opt-in (off by default). Without it, Primus does not record workflows.
- A skill candidate is produced only from an eligible user-started task whose final screen-verification probability meets the configured completion threshold.
- The app stores candidates in the private SQLite database (schema v3). Candidates are disabled by default.
- Activity lets the user inspect the original goal, target app and semantic steps; rename, enable, disable and delete skills.
- Only enabled skills are sent to the authenticated embedded session. The server catalog remains session-local and bounded to 32 entries.

### 7.2 — Implemented with explicit invocation
- User invokes a skill by saying `run [skill name]` while its target app is foregrounded.
- Android target package is checked when the skill is selected and again before each replay step.
- Each step must resolve to exactly one current, enabled, non-dialog accessibility element. Truncated, stale, missing or ambiguous targets hand control back to fresh planning.
- Replayed commands still pass through the existing dispatcher, safety gate, mode checks and approval path. The skill stores no approval.
- The replay waits for a fresh frame after each action. An uncertain or refused mutation is never blindly retried.

### 7.3 — Implemented through planner checkpoints
- Complex-task guidance asks the planner to decompose work into ordered steps and emit concise `Step X/Y` notes only after observing the result.
- It distinguishes accepted input from verified outcome and asks the planner to verify before reporting completion.
- Existing task checkpoint persistence and Activity history display the ordered progress notes and action outcomes.

### 7.4 — Implemented through bounded recovery
- When the current screen differs, the planner receives fresh observations and replans.
- Existing dispatcher recovery limits, turn/time limits, kill switch, approval denial and user interruption remain authoritative.
- Routine replay falls back to a fresh plan on target mismatch or stale/ambiguous UI.
- Interrupted tasks remain `NEEDS_REVIEW` after process restart; no saved routine or task auto-resumes.

## Verification still required
- CI must pass Python unit tests, Android unit tests and debug APK assembly.
- Exercise on a real device with at least one safe workflow: candidate creation, review/enable, explicit invocation, target-app switch, stale accessibility target and revocation.
- Confirm local storage migration from schema v2 to v3 on an existing install.
- Skill capture is intentionally limited to supported semantic accessibility actions; coordinate-only and arbitrary text-entry workflows are not saved as reusable skills.
