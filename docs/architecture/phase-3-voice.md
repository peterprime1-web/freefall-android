# Phase 3 — Voice and hands-free interaction

## Goal

Make Primus Android voice interaction consistent with the English-first Android interface while reusing the existing foreground service, microphone recorder, VAD, wake-word engine, WebSocket audio protocol and system text-to-speech.

## Implemented in this phase

- **Push-to-talk:** hold the Chat screen's voice control while speaking. Audio is sent as 24 kHz mono PCM16 chunks; releasing ends the utterance.
- **Continuous conversation:** the service keeps the microphone active, segments speech locally with `SpeechGate`, sends a completed utterance, and resumes listening after the assistant turn.
- **Wake-word activation:** the offline Vosk recognizer now uses the small English US model (`vosk-model-small-en-us-0.15`) and listens for **“Hey Primus”** (also “Hello Primus”). Wake-word audio is processed on-device; after detection, Primus captures one utterance and returns to wake-word standby.
- **Spoken replies:** Android TextToSpeech now prefers an available English (US/UK) voice, then the device locale. Replies and errors are spoken in their original English text instead of being translated into Chinese.
- **Barge-in:** the existing voice activity gate can interrupt TTS when the user starts speaking during a spoken reply.
- **Lifecycle and power:** voice modes remain owned by the foreground service, with the existing wake lock, pause/stop handling and explicit on/off controls.
- **Chat guidance:** the Chat screen now explains the three voice modes and the wake phrase.

## Privacy and controls

- Push-to-talk records only while the user holds the control.
- Continuous mode keeps the microphone active until switched off.
- Wake-word detection is local; the wake phrase is not sent to the model. Only the utterance captured after the wake phrase is sent through the configured speech-to-text path.
- Continuous and wake-word modes can be stopped from the Chat screen or by pausing/stopping Primus.
- Microphone permission is required. Android may restrict background microphone startup depending on OS version and device vendor.

## Existing infrastructure intentionally reused

No duplicate recorder, speech gate, wake-word runtime, TTS engine, service or audio protocol was introduced. The work updates the existing `WakeWordEngine` model/phrases and the existing `FreefallService` speech locale/handling.

## Deferred verification

Per the project plan, no Gradle tests, build, APK installation or physical-device checks were run in this phase. Verify later on-device:

1. Push-to-talk capture and transcription.
2. Continuous mode start, utterance segmentation, response playback and automatic re-listening.
3. “Hey Primus” and “Hello Primus” detection after the English model's first download.
4. TTS voice availability and English pronunciation on the target device.
5. Barge-in, pause/resume, stop and background behaviour.
6. Microphone permission denial and service restart behaviour.

## Known constraints

- The English wake-word model is downloaded on first use and requires network access; it is stored in app-private files.
- Wake-word accuracy depends on the Vosk model, microphone and ambient noise. It is not a hardware low-power wake-word DSP.
- Continuous listening consumes more battery than push-to-talk.
- Speech-to-text still depends on the configured STT provider and its credentials/network availability.
- Android manufacturer and OS background-execution rules can affect microphone service restoration after reboot.
