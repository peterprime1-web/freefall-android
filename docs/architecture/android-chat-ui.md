# Primus Android chat-first UI

## Reference

The Android home screen follows the interaction hierarchy of the Primus Windows client in the sibling `peterprime1-web/freefall` repository:

- Conversation/request first, rather than a dashboard of setup cards.
- A clear message composer and direct voice input.
- A compact service state and start/stop controls.
- Secondary navigation for Settings, Safety and Activity.
- Warm neutral surfaces, restrained terracotta accent, thin borders and rounded controls.

The Android implementation remains native Android Views. It does not embed the Windows WebView UI or introduce a web runtime.

## Layout

- **Chat:** welcome copy, service state, start/pause/resume and stop, typed request composer, push-to-talk, continuous conversation, wake-word controls, and a compact permission readiness card.
- **Settings:** existing brain endpoint, embedded brain, provider/model selection, encrypted API-key fields and runtime options.
- **Safety:** existing execution modes, consent and confirmation controls, Android permission checklist, protected-app list and optional Root/Shizuku status.
- **Activity:** existing live event log and export action.

Bottom navigation is used instead of the Windows desktop sidebar because the Android app is phone-first. The four destinations preserve the existing feature boundaries.

## Visual language

The home screen uses a warm off-white background, white surfaces, neutral borders and a muted terracotta accent inspired by the Windows chat client. System bars use the same background. All user-facing strings in `MainActivity.kt` are English.

## Integration constraints

This is a presentation-layer redesign. It reuses the current `FreefallService`, `AgentBus`, provider configuration, secure key storage, safety modes and permission flows. It does not create a second provider, service, chat database, or execution path.

## Deferred verification

The user requested that testing and debugging be performed later. The following have not yet been run for this branch:

- `./gradlew testDebugUnitTest`
- `./gradlew assembleDebug`
- Install and inspect on a physical Android device.
- Verify chat composer, push-to-talk, continuous listening and wake-word controls against the running service.
- Check small-screen layout, keyboard/IME behavior, accessibility labels and light-theme contrast.
