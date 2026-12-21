# DeskBot — Modular Android AI Companion (Phases 1–4.5)

**DeskBot** is a landscape-locked Android AI companion built with Kotlin, Jetpack Compose, CameraX, and MediaPipe Tasks Vision. It combines low-latency Gemini Live bidirectional voice & vision interaction, a human-like proactive social companion brain (`SocialCompanionEngine`), FACS-accurate emotion sensing, strict host-only local phone control, on-device face recognition, custom gesture learning, and full-room pose tracking.

See [ROADMAP.md](ROADMAP.md) for the complete 12-phase engineering plan.

---

## Implemented Features (Phases 1–4.5)

- **Landscape-Locked Robotics HUD (`sensorLandscape`):** High-contrast dark telemetry interface (`#050708` background, `#B8FF00` lime-green tracking reticle and bounding box) with zero portrait rotation.
- **Zero-Queue Offline Hybrid Vision (`vision`):**
  - CameraX `Preview` + `ImageAnalysis` (`1280x720` 16:9, `STRATEGY_KEEP_ONLY_LATEST`, `RGBA_8888`) with `AtomicBoolean` drop-if-busy executors and One Euro Filter velocity-adaptive smoothing.
  - MediaPipe `FaceLandmarker` (478 landmarks + 52 blendshapes) with `PoseLandmarker Lite` (`FULL-ROOM`) fallback and 400ms dropout hold.
  - Full inner face contours (eye outlines, iris centers, inner/outer lips, nose tip) + 500ms rolling-window `MOUTH: IDLE / OPEN / TALKING` detection.
  - Dual-hand `HandLandmarker` (21 landmarks per hand, mirrored `L`/`R` handedness correction, 10-finger extension states `L:0-5 R:0-5 TOT:0-10`, plus Pose wrist/ROI fallback for gloves).
- **Phase 3 Face Recognition & Behavior (`vision/recognition`, `vision/behavior`):**
  - Scale-, translation-, and roll-invariant 24-dim geometric face descriptor + 5-sample (~3s) enrollment + 500ms majority-vote identity matching (`NAME` / `GUEST` in `MODE: FACE`, `TRACKING` in `FULL-ROOM`).
  - Live expression classifier (`SMILING`, `SURPRISED`, `FOCUSED`, `DROWSY`, `TALKING`, `NEUTRAL`) and head attention (`LOOKING` / `AWAY`) with ~300ms hysteresis (`EXPR: ... | ATTN: ...`).
- **Phase 3 Built-In & Teachable Custom Gestures (`vision/gestures`, `voice` bridge):**
  - Two-hand (`HEART`, `CROSS`) + single-hand (`THUMBS UP`, `THUMBS DOWN`, `OK`, `PEACE`, `OPEN PALM`, `FIST`, `POINTING`) recognition with 300ms stability debouncing.
  - Wrist-relative palm-scaled custom gesture persistence + 1.5s steady hold trigger (`UnknownGestureHeld`, 8s cooldown) wired to `"UNKNOWN GESTURE — TAP TO TEACH"` (offline fallback) and Phase 4 Gemini Live voice prompts.
- **Phase 4.5 Social Companion, Low-Latency Voice & Local Phone Control (`social`, `devicecontrol`, `voice`, `vision`):**
  - Low-latency 30ms mic PCM capture (`960B`) + `PERFORMANCE_MODE_LOW_LATENCY` 24 kHz playback + `v1beta`-safe tuned VAD (`silenceDurationMs: 550`) + `contextWindowCompression` + `VOICE LAT` telemetry.
  - FACS 7-state mirror-safe emotion classifier (`HAPPY`, `ANGRY`, `SAD`, `SURPRISED`, `FOCUSED`, `DROWSY`, `NEUTRAL`) with 1.8s anti-flicker `sustainedEmotion`.
  - Proactive `SocialCompanionEngine` tracking presence/absence (`PRESENT`, `BRIEF_ABSENCE`, `ABSENT_CALLED`, `AWAY_QUIET`, `SUDDEN_APPEARANCE`), empathetic reactions, `OFF`/`CHILL`/`FRIEND`/`LIVELY` modes, and 15s ignore back-off guardrails.
  - Host-only `LocalPhoneController` + opt-in `DeskBotAccessibilityService` exposing local volume, media keys, torch, brightness, app launch, timers/alarms, status, and global Android navigation via Live tools + 2.5s HUD action pills.
- **Motor-Offset Telemetry:**
  - `offsetX` ∈ `[-1.0, +1.0]` (horizontal pan error from frame center)
  - `offsetY` ∈ `[-1.0, +1.0]` (vertical tilt error from frame center)
  - `faceScale` ∈ `[0.0, 1.0]` (face bounding-box area ratio as rough distance proxy)
  - Live FPS, inference latency (`ms`), and detected face count.
- **Floating HUD Controls & Standby Mode:**
  - **Settings** screen access
  - **Switch Camera** (Front / Back)
  - **Preview Visibility** quick toggle (hides camera feed to show a clean dark **Tracking Active** standby view with live telemetry coordinates—prepping for Phase 5's pixel-art face)
- **Settings Console (`core/config`):**
  - Toggles for Camera Feed & Debug Overlay and Motor Offset Telemetry
  - Encrypted Gemini API key storage (`EncryptedSharedPreferences` AES256-GCM)
  - **Test Key** button performing a lightweight Gemini REST API check (`Connected` / `Invalid Key`)
  - Camera & Microphone permission status indicators and quick-grant controls

---

## Modular Package Architecture

```
com.deskbot.app
├── core/config       # EncryptedSettingsRepository, GeminiApiKeyVerifier, PermissionStatus
├── vision            # CameraXVisionPipeline, MediaPipeFaceTracker, CoordinateMapper + Phase 2/3 contracts
├── voice             # VoiceAssistantEngine interface + GeminiLiveVoiceStub (Phase 3-4)
├── avatar            # AvatarController interface + StandbyAvatarStub (Phase 5)
├── smarthome         # SmartHomeController interface + LocalSmartHomeStub (Phase 6)
├── hardware          # RobotActuatorController interface + SimulatedActuatorStub (Phase 10-12)
└── ui                # Theme, MainHudScreen, TrackingOverlay, StandbyTrackingScreen, SettingsScreen
```

---

## One-Click Release Build & Install

### Option A — Download directly from GitHub Releases
1. Open the **Releases** page on GitHub (`https://github.com/jangirbasant2/SparkOS/releases`).
2. Tap **`DeskBot-Phase1-Release.apk`** on your Android phone to download and install.

### Option B — One-Click Windows Release Builder
Double-click **`build-release.bat`** (or run `./build-release.bat -NoPause` in terminal). It automatically:
1. Locates your local JDK and Android SDK (`local.properties`).
2. Generates a gitignored local signing keystore (`release-keystore.jks` + `keystore.properties`) if one does not exist yet.
3. Runs `./gradlew testDebugUnitTest assembleRelease` (R8 minified & resource-shrunk).
4. Verifies the APK signature with `apksigner` and copies the install-ready APK to `dist/DeskBot-Phase1-Release.apk`.
5. Installs onto an authorized USB-connected device via `adb install -r` if detected.

---

## Manual CLI Build & Install

```bash
# Build signed release APK (or debug APK with assembleDebug)
./gradlew assembleRelease

# Run JVM unit tests
./gradlew testDebugUnitTest

# Install on USB-connected Android device
adb install -r dist/DeskBot-Phase1-Release.apk
```
