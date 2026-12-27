# Phase 4 — Persistent memory and task management

## Scope

This phase adds device-local persistence to the existing Kotlin Android client. It reuses the current Gemini/provider, BrainClient, FreefallService, AgentBus and domain model boundaries. It does not add a second chat engine or a new model client.

## Storage

`PrimusStore` uses Android's built-in SQLiteOpenHelper and stores data in the app-private `primus.db` database. No database dependency or network sync is introduced.

Tables:
- `conversations`: stable IDs, titles, creation/update times and archive state.
- `messages`: role, text, timestamp and status; deleting a conversation cascades to its messages.
- `tasks`: latest goal/status/result snapshot.
- `task_events`: append-only status/outcome timeline for each task.
- `memories`: user-authored memory entries with timestamps.

Repository adapters implement the Phase 1 conversation, message and task contracts while keeping SQLite out of the domain models.

## User-facing behaviour

- Typed user messages and assistant `say` replies are saved to the active conversation.
- The Chat tab displays the saved transcript and supports new conversations.
- History can be searched by conversation title or message content. Conversations can be opened, renamed and deleted.
- Task updates from the existing brain protocol are persisted with status, result summary and an event timeline. The Activity tab exposes recent tasks and their timelines.
- Saved memories are opt-in: the user explicitly adds, edits or deletes each entry. No automatic extraction from private conversations is performed.
- Relevant approved memories are selected by simple keyword overlap and appended as context to typed requests sent to the configured assistant provider. Only the best eight matches are included; do not save secrets.

## Recovery and safety

Tasks found in queued/running/approval states when the app process starts are marked `NEEDS_REVIEW`. They are not automatically replayed: a restarted task could repeat an irreversible action. The user can inspect its last recorded status and result before deciding what to do.

Conversations, tasks and memories remain on this Android installation in the app-private database. They are not synced to Windows or uploaded by this phase. The database is protected by Android's application sandbox but its contents are not separately encrypted at rest. Do not save passwords, API keys or other secrets as memories.

## Known limitations

- Only typed user messages have their text persisted. The current audio protocol sends microphone audio to the brain but does not return a transcript event to Android, so voice-originated user text is not yet stored as a message. Assistant replies received through `say` are stored.
- Approved-memory retrieval currently augments typed requests. Voice requests do not yet receive that memory context; this needs a protocol-level context extension.
- Retrieval is a lightweight keyword-overlap matcher, not semantic/vector search.
- Task execution is not automatically resumed after process death. Interrupted tasks are marked for review.
- Cross-device synchronisation, conflict resolution and secure pairing belong to Phase 5.

## Deferred verification

Per user request, no Gradle tests, build, APK generation or device testing was run during implementation. Run these when device testing is available:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Device checks:
1. Send several typed messages, close/reopen Primus, and confirm the transcript remains.
2. Create, search, open, rename and delete conversations; confirm deleting a conversation also deletes its messages.
3. Add, edit and delete approved memories; confirm relevant typed prompts receive the memory context and unrelated prompts do not.
4. Start a task, observe status changes and result events, then inspect its timeline.
5. Simulate process termination during an active task and confirm it becomes `NEEDS_REVIEW` rather than replaying automatically.
6. Verify that API keys remain in the existing Keystore-backed credential path and are not copied into the database.
