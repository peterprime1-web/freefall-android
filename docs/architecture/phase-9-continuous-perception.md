# Phase 9 — Continuous perception and context awareness

## Goal

Turn the existing continuous screen stream and accessibility notifications into a compact, reliable perception signal for the planner. Phase 9 builds on the existing MediaProjection change-gated stream, one-second heartbeat, OCR, accessibility focus reporting, and foreground-app tracking; it does not add a second capture or automation path.

## Implemented

- Added a session-local perception tracker for screen-frame freshness, changed-frame count, app switches, focus-role changes, and time since the last meaningful change.
- Screen capture now reports whether a delivered frame contains changed pixels or is only a heartbeat. Heartbeats refresh capture freshness without falsely resetting screen-stability time.
- Foreground app and focus-role changes update the same tracker. Focused text, OCR text, screenshots, and credentials are never retained by the tracker.
- The Android client includes a compact `perception` object in its existing `client.state` event. A one-second session heartbeat refreshes frame age even when the screen stops changing or capture becomes unavailable. The embedded brain already treats client state as untrusted planner context, so no new command or execution protocol is introduced.
- Planner context includes whether the last frame is fresh, stale, or not yet received, plus bounded counters and relative ages. This helps the planner distinguish a live screen from stale observations and recognise app/context transitions.
- State updates are coalesced by the existing 300 ms client-state throttle. Screen frames continue through the existing privacy blocklist and MediaProjection consent path.
- Added unit tests for heartbeat freshness, stability timing, app/focus transitions, stale-frame detection, and session reset.

## Safety and resource constraints

- No background capture starts independently; perception exists only inside the already user-started foreground session.
- Existing blocked-app rules still prevent screen frames from being forwarded. This phase does not weaken them.
- No screenshots, OCR strings, notification content, focused text, or credentials are added to the perception summary.
- No new permissions, accessibility capabilities, shell commands, or execution routes.
- The summary is session-local and resets when a new session starts. It is advisory and explicitly untrusted; it cannot authorize actions.
- Heartbeat frames update freshness but do not count as meaningful visual changes.

## Validation

CI must pass Android unit tests and debug APK assembly. Physical-device validation remains required for app switching, focus transitions, screen-lock behavior, blocked apps, MediaProjection revocation, and battery/thermal behaviour during long sessions.
