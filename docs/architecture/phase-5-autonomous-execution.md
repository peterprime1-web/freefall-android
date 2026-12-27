# Phase 5 — Autonomous execution and computer-use reliability

## What this slice adds

This implementation builds on the existing Android screen-capture, OCR, accessibility-element, Shizuku and native-command paths. It does not replace those engines.

### Durable task progress

- Planner notes from `task.updated` are saved as de-duplicated task checkpoints.
- Android command results are recorded against the active task as executed or failed checkpoints.
- The audit stores the command verb and a minimal result category only. It deliberately does not store command arguments, typed text, phone numbers or message contents.
- The Activity task detail now shows progress/action checkpoints alongside the existing task status history.
- Checkpoints live in the app-private SQLite database. Database version 2 adds the table through a non-destructive migration from version 1.

### Screen-inspection disclosure

- Before starting any screen-capture path (MediaProjection, AccessibilityService screenshot or Shizuku), Primus explains that frames are captured during the session and sent to the configured brain/model.
- The disclosure explicitly says that screen inspection does not grant app-control permission. Computer interaction remains governed by the selected Safety mode and separate Drive consent.
- The user can cancel before capture starts. The disclosure appears on each new session start.

### Explicit task cancellation

- Activity includes a **Stop current task** control.
- The client sends a dedicated `task.stop` event to the embedded brain.
- The service rejects queued follow-up commands while cancellation is in progress, drops pending commands and keeps the foreground service/session available.
- Cancellation is not the same as stopping the whole Primus service.
- A task interrupted by process death is still marked `NEEDS_REVIEW`; it is never automatically replayed.

### Voice and memory continuity

- The brain emits the recognized voice transcript to the Android client.
- Voice-originated user messages are saved in the active local conversation and appear in the chat transcript.
- The client sends user-authored, explicitly saved memories with the audio-end event. The brain ranks them against the recognized transcript and includes only the best eight overlapping entries as private planner context.
- Typed requests retain their existing relevance-based memory selection.
- Memory content is context, not an instruction: the planner is told to use it only when relevant. Do not store secrets.

## Existing execution and safety model retained

- Screen inspection and computer control remain separate permissions/modes. A screen-capture grant does not grant control.
- Dry-run plans without acting; Guide does not act; Background uses accessibility actions without pointer gestures; Drive uses gestures only with the user's Drive consent.
- Sensitive-app blocklist checks, password-field omission, safety confirmations, command validation, user interruption and stuck-loop guards remain in the existing engine.
- Android continues to use AccessibilityService, OCR/Set-of-Marks, element references, Shizuku and native Android intents rather than introducing a second interaction engine.
- The brain remains responsible for planning and its existing post-action completion judgement. A successful Android command acknowledgement means the command was accepted/executed, not that the user's desired end state is independently proven. Task details make this distinction explicit.

## Boundaries and deferred work

- This slice does not add a structured pre-approved plan editor, automatic task resume, cross-device pairing, or advanced document/file management. File management remains Phase 6.
- The planner's progress notes are displayed as checkpoints; they are not a guaranteed exhaustive list of every internal reasoning step.
- Voice transcript persistence requires a successful configured speech-to-text path.
- Approved voice memories are sent to the configured brain with the audio-end event, then filtered for lexical relevance before planning.
- Android background execution and vendor battery restrictions still apply. A stopped or killed service may require the user to start Primus again.

## Verification deferred

Per the user's instruction, no Gradle tests, build, APK generation or device testing was run during this implementation.

When testing is available, run:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Device checks:
1. Start a session through each capture path and confirm the screen-inspection disclosure appears before capture; Cancel must leave capture stopped.\n2. Start a multi-step task and confirm planner notes appear in Activity.
3. Confirm action checkpoints show verbs and outcomes but never typed content or command arguments.
4. Stop a running task and verify queued actions stop while the Primus service remains running.
5. Restart the app during a task and verify it becomes `NEEDS_REVIEW`, not replayed.
6. Speak a request and verify the recognized user transcript is saved in the active conversation.
7. Add an explicit memory, speak a related request, and confirm the relevant memory is included; unrelated memories should not be included.
8. Verify Dry-run, Guide, Background, Drive consent, confirmations and sensitive-app blocking still behave as before.
