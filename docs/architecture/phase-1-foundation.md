# Primus Android — Phase 1 Foundation

## Scope

This phase establishes a safe foundation for the Primus Android application
without replacing the existing Freefall-derived runtime. The current runtime
already provides screen capture, accessibility execution, voice capture,
wake-word handling, an embedded Python brain, safety gates, and a working
four-tab native Android interface. Rebuilding those systems in parallel would
create regressions rather than progress.

## Existing implementation retained

- Android application namespace and ID: `run.freefall.android`
- Kotlin runtime services and UI under `app/src/main/java/run/freefall/android`
- Existing WebSocket protocol client under `core/BrainClient.kt`
- Existing encrypted credential storage in `SecureStore.kt`
- Existing Python brain and Android-specific patches under `app/src/main/python`
- Existing native Activity UI and permission/safety workflows

The Android application ID is intentionally not changed in this phase. This
preserves upgrade compatibility for existing installations and app-private data.

## New domain boundary

New platform-independent types and contracts live under
`foundation/domain`:

- Conversations, messages, task records, and provider configuration.
- Repository interfaces for conversations, messages, and tasks.
- An assistant-provider interface that isolates model/API implementation.
- Provider configuration contains a secure credential alias, never an API key.

These are contracts, not yet wired into the existing screens or runtime. Later
phases should add concrete storage/provider adapters and connect them through
the existing service boundary rather than bypassing safety controls.

## Architectural direction

The intended dependency direction is:

```
UI / Android services
        |
        v
Application orchestration
        |
        v
Domain models + repository/provider contracts
        ^
        |
Data adapters (Room, secure storage, network providers)
```

Android framework classes, database entities, HTTP clients, and provider SDK
types should not leak into domain models.

## Explicitly deferred

- Jetpack Compose migration: the existing Activity UI is functional; migrate
  incrementally only when a screen is being redesigned.
- Room implementation and migration strategy: define entities only after the
  current conversation/task persistence requirements are reconciled with the
  embedded brain's context model.
- Gemini network implementation: retain the current provider/runtime behavior
  until the provider adapter is integrated and tested.
- Voice, screen observation, autonomous execution, and Windows pairing: these
  already exist in some form or belong to later integration phases; do not
  duplicate them in this foundation change.

## Verification

The new domain models have focused JVM unit tests. Run:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

A successful GitHub write is not evidence that Gradle compilation or device
behavior has been verified. Record build and device results separately.
