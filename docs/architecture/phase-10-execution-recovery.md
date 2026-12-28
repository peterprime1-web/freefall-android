# Phase 10 — Advanced execution recovery

## Goal

Make failed or interrupted multi-step work recover conservatively. Phase 10 adds a deterministic recovery decision policy; it does not add a second command dispatcher or bypass the existing Android Executor, Safety checks, approval UI, task lifecycle, or perception stream.

## Recovery policy

The domain-level `ExecutionRecoveryPolicy` classifies:
- Action risk: read-only, reversible, non-idempotent, destructive.
- Failure cause: transient, target changed, stale observation, permission required, platform rejection, unknown.
- Effect certainty: not started, confirmed no effect, may have occurred, verified complete.

It returns one explicit decision: reobserve, retry the same action, try one safe alternative, request approval, verify outcome, hand off for review, or fail.

## Safety invariants

- A retry is considered only for read-only or reversible actions whose lack of effect is confirmed.
- Same-action retries are capped at two; safe alternatives are capped at one.
- Stale observations and changed targets require a fresh observation. Old coordinates are not replayed against a changed screen.
- A possibly completed non-idempotent or destructive action is handed to the user for review; it is never blindly replayed.
- A possibly completed read-only or reversible action requires outcome verification before any retry.
- Permission failures route back through the existing approval flow. Approval is not granted by this policy.
- Platform rejection and unknown failures do not enter an automatic retry loop.
- Every caller must re-run the existing Safety gate immediately before dispatch. This policy itself cannot authorize or execute anything.

## Integration boundary

This is a pure domain policy, intentionally independent of Android APIs and persistence. The existing task lifecycle, durable checkpoints, Executor, and safety gate remain the owners of state, execution, and authorization. A future runtime integration must supply reliable effect certainty and fresh observation evidence; it must not infer "no effect" merely because a timeout or transport error occurred.

## Validation

Unit tests cover bounded retry budgets, stale observations, target changes, ambiguous side effects, completed actions, approval boundaries, destructive operations, rejected/unknown failures, and invalid counters.

CI validates compilation, unit tests, and debug APK assembly. Real-device validation is still required before Primus Android is considered ready. Phase 11 is intentionally blocked until that testing is complete.
