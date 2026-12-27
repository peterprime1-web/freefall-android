# Primus Android — Phase 2: Gemini and conversation

## What already existed

The repository already contains a working conversational path:
- The Run tab accepts typed messages and sends them through `FreefallService.sendText`.
- `BrainClient` transports text requests and receives streamed brain events.
- The embedded Python brain already has a Gemini provider implementation in
  `freefall/providers/gemini.py`, including server-sent text streaming and
  image input for screen understanding.
- The Android UI already renders spoken replies and task/status events.

Phase 2 therefore integrates the existing Gemini implementation into the
first-class Android setup flow. It does not add a second chat screen or a
parallel model client.

## Changes in this phase

- Add `geminiKey` to Android preferences using the existing encrypted
  `SecureStore` path. Legacy plaintext migration behavior is inherited from
  the shared secret accessor.
- Add a dedicated password-style `GEMINI_API_KEY` field to Settings.
- Pass the saved key to the embedded Python process as `GEMINI_API_KEY`.
- Make Gemini Flash the default provider for new installations:
  `gemini:gemini-2.5-flash`.
- Set the default decider to `local`, which is an offline conservative
  decision implementation and does not require a second provider credential.
- Keep MiMo, DeepSeek, OpenAI, OpenRouter and custom environment configuration
  available as alternatives.
- Document that speech-to-text is configured independently through `stt`.

Existing installations with a saved provider selection keep that selection.
The new defaults apply when no provider/decider preference has been saved.

## Conversation path

```
Run tab (typed input / microphone)
        |
        v
FreefallService
        |
        v
BrainClient WebSocket
        |
        v
Embedded Python brain
        |
        v
GeminiProvider (SSE text + image input)
        |
        v
Brain events -> AgentBus -> existing UI / TTS
```

The existing brain owns conversation context and task orchestration. This
phase does not create a competing local chat-history database; durable
conversation repository adapters remain a separate follow-up.

## Credential handling

The Gemini key is stored through the same Android Keystore AES-GCM-backed
secret accessor as the other provider keys. It is not written into the
provider/model text fields. At runtime it is injected into the embedded
process environment and consumed by the existing Gemini provider. The app
does not log the key.

Use a Gemini API key created in Google AI Studio. Keep it private and do not
paste it into source code, README files, or the custom environment text box.

## Verification deferred

The author cannot run the Android development environment at this stage.
When available, perform:

1. `./gradlew testDebugUnitTest`
2. `./gradlew assembleDebug`
3. Install the APK and open Settings; confirm the Gemini key field is masked.
4. Enter a valid key, choose `gemini:gemini-2.5-flash`, and leave decider as
   `local`.
5. Start in dry-run mode and send a normal typed question. Confirm a streamed
   assistant response appears.
6. Ask a screen-understanding question and confirm a frame is sent only when
   the relevant screen-capture permission/mode is active.
7. Stop and restart the service; confirm the key remains available without
   re-entering it.
8. Confirm a missing/invalid key produces a readable provider error and does
   not crash the Android process.

No build, test, or device result is claimed by this change.
