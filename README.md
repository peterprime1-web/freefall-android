# Primus for Android

English · [中文](README.zh-CN.md)

Primus is the Android application in the unified Primus assistant ecosystem. It builds on the upstream [Freefall voice and screen agent](https://github.com/walidboulanouar/freefall). One APK bundles **both sides**:

- **client (Kotlin)**: screen capture, push-to-talk / continuous conversation / offline wake word, English-preferred Android TTS, `computer.commands` execution through AccessibilityService or Shizuku, a five-tab UI and an optional overlay;
- **brain (Python 3.13 / Chaquopy)**: upstream `freefall serve` (v0.3.0 plus upstream main fixes through `6557f21`, MIT) with Android patches, running in-app on `127.0.0.1:8765`. No computer is required.

```
┌──────────────────────────────── one APK ────────────────────────────────┐
│ FreefallService (Kotlin)                EmbeddedBrain (Python 3.13)      │
│ MediaProjection / Shizuku capture → JPEG┐  freefall.server (upstream)     │
│ 24 kHz PCM16 mic / Vosk wake word ──────┼─ WebSocket ─▶ planner/gate/TTS  │
│ AccessibilityService + Shizuku UserSvc ─┘ ws://127.0.0.1:8765/v1/session │
│ Overlay (optional chip/bubble/confirm/draw) ◀── say/label/commands       │
└──────────────────────────────────────────────────────────────────────────┘
```

## Build

Requirements: JDK 17+, Android SDK 34 + NDK (`local.properties` points at `/usr/local/share/android-commandlinetools`), Python 3.13 (`/usr/local/bin/python3.13`), and network access on first build (Chaquopy runtime/wheels, Gradle resolves Shizuku/Vosk).

```bash
cd freefall-android
JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home \
  ./gradlew testDebugUnitTest assembleDebug
```

- Output: `app/build/outputs/apk/debug/app-debug.apk` (package `run.freefall.android`, minSdk 29, targetSdk 34, ABIs arm64-v8a + x86_64, about 67 MB including ~20 MB Vosk native libs).
- Kotlin deps: OkHttp 4.12, `dev.rikka.shizuku:api/provider:13.1.5`, `com.alphacephei:vosk-android:0.3.75`; `buildFeatures.aidl = true`; `gradle.properties` sets `android.useAndroidX=true` solely for Shizuku's `androidx.annotation` transitive.
- Python deps: `websockets==15.0.1`, `httpx==0.29.0`, `pillow==11.0.0` (no `mcp`/`pydantic`/`cryptography`/`onnxruntime`).
- Signed release: create a git-ignored `keystore.properties` in the repo root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and run `./gradlew assembleRelease`; output `app/build/outputs/apk/release/app-release.apk`. Without it the release APK is unsigned.

## Bundled brain and Android patches

Source in `app/src/main/python/freefall/` (LICENSE included), synced to upstream main `6557f21` (including the 3-refused-turn stuck guard #1226) with these Android patches:

- accepts `platform: "android"`; Android planner prompt and `GLOBAL_COMBOS["android"]`;
- Android native commands emitted by the planner and executed by Kotlin via intents/system APIs (no UI tapping):
  - `alarm HH:MM ["label"] [tomorrow|daily|weekdays|weekends|mon,tue,...]`
  - `timer SECONDS ["label"]`
  - `sms NUMBER "text"` · `call NUMBER` (dialer) · `url URL` · `navigate "place"` · `share "text"`
  - `volume 0-100|up|down|mute` · `brightness 0-100|up|down` · `flashlight on|off`
  - `open "App"` (launcher / `CATEGORY_APP_MESSAGING` aliases, e.g. `open "短信"` → 信息);
- Voice and assistant-style chat: `say`/`done`/`label` and user-facing summaries are spoken in English using Android system TTS; chat/questions are answered with `say` without touching the screen;
- conversation memory: Android keeps the last 12 turns / 1 hour (including the assistant's `say` replies);
- loop guards: exact-repeat guard plus Android 5-turn no-screen-change → `stuck` (warning after 3 turns).

## Phase 5 — autonomous execution

The Android client now records durable planner progress and safe action-outcome checkpoints in the local task timeline, offers a dedicated **Stop current task** action without stopping the foreground service, saves recognized voice transcripts into the active conversation, and supplies only lexically relevant user-approved memories to voice tasks. Command audit entries store action verbs and outcomes, never command arguments or typed content. The existing AccessibilityService/OCR/Shizuku engine, separate screen/control permissions and safety modes remain the execution foundation.

See [Phase 5 architecture notes](docs/architecture/phase-5-autonomous-execution.md) for behaviour, boundaries and deferred device checks. File/document management remains Phase 6. Tests, build, APK generation and device verification are deferred until the user can test.

## Phase 6 — file management and productivity

Primus now includes a folder workspace based on Android's Storage Access Framework (SAF). The user explicitly selects one folder; Primus retains only that grant, supports switching/revocation, and does not request broad storage access.

The Files tab supports nested browsing, name filtering, text/document preview, opening files in installed apps, file/folder creation, rename and confirmed deletion.

The embedded Android planner has scoped file tools for list, recursive name search, read, create, mkdir, rename, move, copy, delete, duplicate detection, file-type organisation and one-step undo. Assistant paths are relative to the approved folder. The Android client verifies the SAF permission before each operation. Mutations require an explicit overlay confirmation and are blocked in Dry-run; if confirmation is unavailable or declined, no change is made.

Document support includes bounded DOCX/XLSX/PPTX text extraction and local ML Kit OCR for PDF pages and images. Primus can generate basic PDF, DOCX, XLSX and PPTX documents as well as text/Markdown/CSV/JSON/XML. Office generation is intentionally simple text/table-based rather than full-fidelity formatting. Duplicate scans and organisation are bounded; provider support for copy/move varies. The private file journal records operation names and relative paths and supports best-effort undo for recent reversible changes. Deletion itself is not undoable and may be permanent because Android providers do not share a universal recycle bin.

See [Phase 6 architecture, limitations and device checklist](docs/architecture/phase-6-file-management.md). GitHub Actions checks Python syntax/parser tests, Gradle unit tests and a debug APK build. Real-device SAF/OCR/provider testing remains necessary.

## Run

Five bottom tabs: **Chat** (conversation, voice and typed input), **Files** (user-approved folder workspace), **Settings** (brain, models, keys and environment), **Safety** (safety mode, Drive consent, confirmations, permissions and keep-alive), and **Activity** (task history, saved memories and logs).

1. Install the APK. Grant in **权限**: microphone, Primus accessibility (can stay enabled together with GKD; on Android 13+ sideloaded installs first allow restricted settings in 系统设置 → 应用 → Primus → ⋮), notifications (optional), overlay (only needed for bubbles/confirmations/drawings); SMS and WRITE_SETTINGS only for `sms`/`brightness`.
2. Fill models in **设置**: new installs default to Gemini `provider=gemini:gemini-2.5-flash`, `GEMINI_API_KEY=…`, and `decider=local`. The bundled Gemini provider streams text and accepts screen images for multimodal understanding. The Gemini key has its own Android Keystore-encrypted field. You can still select MiMo (`provider=mimo:mimo-v2.6-flash`, `MIMO_API_KEY=…`) or DeepSeek (`provider=deepseek:deepseek-flash`, `DEEPSEEK_API_KEY=…`). Speech-to-text is configured separately in the `stt` field. Keep the brain URL `ws://127.0.0.1:8765/v1/session`.
3. On **运行** tap **开始**:
   - with the accessibility service connected the app captures screens through `AccessibilityService.takeScreenshot` (Android 11+, borrowed from MuseDive) and skips the MediaProjection prompt;
   - otherwise with Shizuku authorized it uses Shizuku UiAutomation screenshots;
   - otherwise accept the MediaProjection prompt; the foreground service and embedded brain start.
   - Wake word is enabled by default and can be switched off from the Chat screen. On first use it downloads the Vosk small English US model `vosk-model-small-en-us-0.15` into app files. Once ready, say **“Hey Primus”** (also “Hello Primus”). Primus listens to one utterance, sends it to the brain, speaks the reply, then returns to wake-word standby. No clicks or hold-to-talk needed; you can also turn wake word off and use PTT, continuous conversation or typed input.
4. Replies, task outcomes and user-facing errors are spoken in English by Android system TTS when voice replies are enabled. Continuous mode pauses capture while TTS speaks and resumes after; multi-turn context is kept.
5. Notification actions are separate: **暂停** stops continuous voice/wake word/PTT/TTS and drops pending commands while keeping the service and brain session; the notification switches to **继续 / 停止**; **继续** restores the previous voice mode; **停止** exits the service and disables saved wake word. Volume Down twice = pause (requires Primus accessibility; keep it enabled alongside GKD).
6. The desktop floating capsule is **hidden by default** — no on-screen status/mic/stop button after starting. Enable **显示桌面悬浮胶囊** in 权限 to show it live; bubbles/confirmations/drawings still use overlay permission (revoking overlay disables those, and risky confirmations are denied).
7. Screen understanding: JPEG frames (long edge 1280, quality 70; MediaProjection change-gated up to ~10 fps with 1 s heartbeat, or Shizuku UiAutomation ~450 ms/frame) go to the multimodal planner, which can `inspect X Y W H` a region, show `answer` cards and speak `say`. Ask “what is on screen / read this” (requires a vision model + network; `FLAG_SECURE` windows capture blank).
7.5. Model/log improvements (borrowed from xiafanb/freefall-android): API keys are now **encrypted with Android Keystore AES-GCM** (auto-migrating legacy plaintext keys); **设置** has a **max turns per task** field (0 = upstream default Drive 10, higher for complex tasks like camera → WeChat photo, exported as `FREEFALL_MAX_TURNS`); the 日志 tab has **导出日志** (system file picker, saves txt).
7.75. Local OCR + Set-of-Marks: when an app hides its accessibility nodes (WeChat) or exposes only layout containers, ML Kit Chinese OCR runs on-device on the screenshot, creates a numbered `#N` text table, and draws numbered red boxes/labels onto the frame sent to the model so it can `press #N`/`type #N` the search box, contact and Send button.
7.8. Element #N commands (borrowed pattern): the embedded brain accepts `ax.elements` in Android full-screen sessions; the client attaches the active app's accessibility element table to each frame (controls first, up to 150, password fields skipped) so the planner can issue `press #N` / `click #N` / `type #N "text"` / `focus #N` instead of coordinates; stale targets return `stale_target` / `element_disabled`.
7.9. Voice barge-in: while TTS is speaking in continuous/one-shot listening, a separate high-threshold VAD keeps listening; speaking loudly stops TTS immediately, interrupts the current turn (escape nack when busy) and records the new command. Works during wake acknowledgement「在」and spoken replies.
8. Typing/sending: `type` searches all interactive windows for editable nodes (`ACTION_FOCUS`/`ACTION_SET_TEXT`, Unicode); falls back to the accessibility IME connection `inputMethod.currentInputConnection.commitText` (Android 13+, Unicode/emoji, borrowed from MuseDive), then paste, on-screen keyboard key nodes, Shizuku UserService (UiAutomation `ACTION_SET_TEXT`/`KeyEvent`, Unicode-capable) or Root `input text` (ASCII/digits). `imeEnter` can also send Enter through the input connection. Taps landing inside the IME window click the underlying app control (e.g. WeChat's 发送) via accessibility/Shizuku or hide the IME first, avoiding Baidu IME's voice key.
8.5. MuseDive-inspired interaction touches: single state-machine primary button (Start → Pause → Resume, plus Stop service); when a task finishes/stops while the app is in background a result notification is posted and a short tone plays if voice playback is off; a **Quick Settings tile** ("Primus 语音") pauses/resumes wake or continuous voice from the notification shade; a **sensitive-app blocklist** in 权限 stops sending screen frames and rejects any command while a blocked app is in front (logged as 隐私黑名单).
9. Background keep-alive (GKD-style): sticky foreground notification, `stopWithTask=false`, `onTaskRemoved`, `PARTIAL_WAKE_LOCK` while continuous/wake word is armed; 权限 has **后台保活（忽略电池优化）** and **自启动 / 后台活动** (Honor/Huawei startup manager); wake toggle is remembered and resumes on next start; `WakeBootReceiver` tries to restore wake standby after boot/unlock/update using Shizuku capture (Android 14+ may block background microphone FGS start — check the log).
10. Optional remote brain: uncheck **在手机内运行 brain**, use `ws://<pc-ip>:8765/v1/session` (or `adb reverse tcp:8765 tcp:8765`) and run `freefall serve --host 0.0.0.0 --port 8765 …` on the computer. Remote brains get `platform: "linux"` and no Android native commands.

## Root / Shizuku

- **Root**: detected via `su -c id`; uses `input tap/swipe`, `input text` (ASCII/digits only), and `uiautomator dump` to find and tap EditText.
- **Shizuku**: install/start Shizuku, then tap **Root / Shizuku（可选）→ 检测/授权** in 权限. Based on [colonelpanic8/freefall](https://github.com/colonelpanic8/freefall): `bindUserService` + AIDL `IDeviceControl` user service (shell UID 2000) reflectively creates `UiAutomation` and exposes only fixed primitives (`tap`, `swipe`, `key`, `inputText`, `hasFocusedText`, `clickAt`, `clickText`, `screenshot`) — never arbitrary shell commands. When available it also provides screenshot fallback, input/click fallback when accessibility misses nodes, and gesture fallback.
- AccessibilityService still supplies the screen tree, AX queries and most actions.

## Safety modes

| Mode | Behaviour on Android |
| --- | --- |
| `dry-run` | Plans only; ack carries `observed.via="dry-run"` and `planned`. |
| `background` | Accessibility only: node clicks, `ACTION_SET_TEXT`, scroll, global actions, `open`; pointer input refused (`background_focus`). |
| `drive` | Accessibility gestures (tap/long press/swipe) + AX actions, with Shizuku/root fallback; requires Drive consent. |
| `guide` | Never acts; explains/speaks/draws only. |

Confirmations (`confirm.request`) appear as a countdown overlay pill; timeout or no overlay permission = deny. `say` is shown as a bubble (if overlay is on) and optionally spoken by system TTS.

## Protocol mapping

- `session.create`: embedded brain gets `platform: "android"` (remote brain gets `"linux"`); `capabilities` includes `ax.query`, plus `draw`/`draw.visible` when overlay permission is granted; `confirmations` only when overlay is attached.
- Screen: MediaProjection or Shizuku `UiAutomation.takeScreenshot` → JPEG (long edge 1280, quality 70); binary media kind 1 with 13-byte `>BdI` header, then `media.frame.meta`.
- Voice: 24 kHz mono PCM16, 40 ms chunks (kind 2); `input.audio.end` on release or at the end of a continuous utterance. Local RMS VAD: 5 pre-roll chunks, 3 loud chunks to start, 20 quiet chunks (~0.8 s) to end, 30 s cap.
- Wake word: Vosk small English US model on 16 kHz PCM, matches “Hey Primus” / “Hello Primus”; wake audio stays on-device.
- `computer.commands`: parsed by `core/Commands.kt` (ported from `clients/core/src/lines.rs`); `observed.via` uses protocol values; `ax.query → ax.result` returns the foreground app's accessibility tree (password fields and children omitted); draw lines render on the planned frame mapping; element drawings are refused (no `ax.elements`).
- Frame mapping ring keeps the last 512 frames; overlay chip becomes touch-through during agent gestures.

## Verification status

- `./gradlew testDebugUnitTest`: 20 JVM tests pass — command grammar (all Android native commands), draw grammar, mapping/safety, embedded brain URL parsing, `SpeechGate` (pre-roll, click rejection, silence end, 30 s cap), and full `BrainClient` protocol round-trip against an in-test RFC 6455 WebSocket server.
- Historical v0.3.0 Honor BSN-AN00 (Android 17, arm64) device checks, before the Phase 3 English voice changes:
  - native commands verified: `alarm`, `timer`, `volume`, `brightness`, `flashlight`, `call`, `url`, `navigate`, `share`, `sms` (fails cleanly before permission, submits after; no real SMS sent);
  - continuous conversation: Chinese audio from speakers → 3.8 s utterance auto-sent, transcribed, answered, back to Listening; second turn auto-captured without clicks;
  - offline wake word: saying 「小爱同学」 → `语音唤醒：听到「小爱同学」` → TTS 「在」 → auto-listen one utterance → brain reply spoken → back to `语音唤醒已就绪`;
  - Chinese TTS: `com.hihonor.voiceengine`, language `zho`; Chinese localized errors/results (e.g. 「尝试了10轮仍未完成，已停止」);
  - Shizuku UserService: `Shizuku 已授权（UserService 已连接）`; in WeChat with no accessibility editable node, text input succeeded via `SHIZUKU UserService(UiAutomation)`;
  - Not yet verified on device: Shizuku screenshot mode (no MediaProjection) and boot/unlock auto-restore on Android 17 (background microphone FGS start may be rejected — see log).
- Signed release APK `v0.3.0` is published on GitHub Releases (wake word, Shizuku UserService, Chinese TTS and background keep-alive included).

## Known limitations

- API keys are encrypted with Android Keystore (AES-GCM) in private storage; existing plaintext keys migrate automatically (falls back to private plaintext only if Keystore is unavailable).
- Screen understanding relies on a cloud multimodal model (vision + network); `FLAG_SECURE` screens capture blank; no offline OCR.
- STT needs a hosted key (`openai:…`, `deepseek:asr`, …); local `parakeet`/`whisper-local` would need unbundled `onnxruntime`.
- Wake word uses the small Vosk English US model (downloaded on first use), accuracy depends on noise, no low-power DSP, continuous arming costs battery; re-arm after a service restart (auto-restore depends on Android background rules); commands after waking still use brain STT.
- System TTS prefers an installed English voice where available; it is not a cloud neural voice.
- Keep-alive: Honor/Huawei need manual auto-start/background permissions and ignored battery optimizations; after reboot/process kill MediaProjection consent is lost and the agent must be started again; Android 14+ background microphone FGS restrictions may block boot auto-restore.
- Continuous mode has no echo cancellation; noisy rooms can trigger empty utterances; a ~0.8 s pause splits a sentence in two.
- If another app such as GKD takes over accessibility and disables Primus's service, Volume Down shortcuts and AX actions stop working; keep both enabled. Notification pause/stop works without accessibility.
- Root `input text` is ASCII/digits only; Unicode needs Shizuku UiAutomation or accessibility/paste.
- No `freefall mcp` command or self-updater; remote brain lacks Android native commands.
- Updating `app/src/main/python/freefall` from `freefall-src/src/freefall` requires re-applying Android patches to `brain/loop.py`, `brain/prompt.py`, `commands.py`, `platforms.py`, `safety/gate.py`, `server/session.py`.
- `sms` has no delivery receipt (1000-char limit); `brightness` writes value before manual mode; `timer`/`alarm` UI depends on the clock app; `open` aliases cover common system apps only.
- Fixed issues worth knowing: 512-frame mapping ring avoids `no_frame_mapping`; planner told to use `open "App"` instead of launcher clicks; 5 no-change turns stop as `stuck`; IME-covered taps click the underlying control; desktop chip hidden by default with a 权限 toggle.

## Primus persistence (Phase 4)

The Android client now stores conversations, messages, task snapshots/events and explicitly approved memories in an app-private SQLite database (`primus.db`).

- Chat supports new conversations, saved transcripts, searchable history, rename and delete.
- Task updates are recorded as a timeline; tasks left queued/running when the process restarts are marked **Needs review** and are never automatically replayed.
- Memories are added, edited and deleted by the user. Relevant entries are attached to typed requests using lightweight keyword matching.
- Data remains local to this Android installation; Windows sync is reserved for Phase 5.
- Voice-originated user transcripts are not persisted yet because the current audio protocol does not send a transcript event back to Android. Assistant `say` replies are saved.
- Memory context is currently applied to typed requests only. Database content is protected by Android's app sandbox, not separately encrypted. Do not store secrets as memories.

Architecture and verification checklist: [Phase 4 — Persistent memory and task management](docs/architecture/phase-4-memory-tasks.md).

## Layout

```
app/src/main/aidl/run/freefall/android/IDeviceControl.aidl  Shizuku user-service primitives
app/src/main/java/run/freefall/android/
  core/BrainClient.kt      WebSocket protocol client (OkHttp)
  core/Commands.kt         command grammar (port of lines.rs)
  core/Draw.kt             draw-line grammar
  core/Mapping.kt          frame px ↔ screen px + 512-frame ring
  core/Media.kt            binary media header
  core/Safety.kt           mode gate
  core/Endpoint.kt         brain URL parsing
  core/SpeechGate.kt       on-device VAD for continuous conversation
  Executor.kt              command execution per mode
  EmbeddedBrain.kt         starts/stops bundled Python brain (Chaquopy)
  FreefallService.kt       foreground service: session, queue, capture, voice, TTS, pause/resume/stop
  FreefallAccessibilityService.kt  AX tree, gestures, input, IME overlay guard, `open`
  DeviceControlService.kt  Shizuku user service (shell UID 2000, UiAutomation input/screenshot)
  ShizukuUserService.kt    Shizuku AIDL binding/helpers
  PrivilegedShell.kt       Root/Shizuku facade and status
  WakeWordEngine.kt        offline Vosk wake word (download/unzip/listen)
  WakeBootReceiver.kt      boot/unlock/update wake restore attempt
  OverlayController.kt     optional chip / bubble / confirm pill / drawing layer
  ScreenCapture.kt         MediaProjection → JPEG frames
  VoiceRecorder.kt         24 kHz PCM16 recorder
  MainActivity.kt          chat, files, settings, safety and activity tabs
app/src/main/python/freefall/  upstream package + Android patches
app/src/main/python/freefall_android.py  Kotlin↔Python bridge
```
