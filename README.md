# DeskBot — Modular Android AI Companion (Phase 1)

**DeskBot** is a landscape-locked Android AI companion built with Kotlin, Jetpack Compose, CameraX, and MediaPipe Tasks Vision. It is architected to evolve incrementally from an on-device face-tracking robotics HUD into a voice-enabled, gesture-aware, smart-home-connected desktop robot—and ultimately an autonomous mobile robot powered by the phone as its compute brain.

See [ROADMAP.md](ROADMAP.md) for the complete 12-phase engineering plan.

---

## Phase 1 Implemented Features

- **Landscape-Locked Robotics HUD (`sensorLandscape`):** High-contrast dark telemetry interface (`#050708` background, `#B8FF00` lime-green tracking reticle and bounding box) with zero portrait rotation.
- **100% Offline On-Device Face Tracking (`vision`):**
  - CameraX `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`, `RGBA_8888`) paired with MediaPipe `FaceLandmarker` in `RunningMode.LIVE_STREAM`.
  - Bundled `face_landmarker.task` in `app/src/main/assets/` for instant offline execution.
  - Display-rotation listener and front-camera mirroring correction so HUD bounding boxes, center dots, and error vectors stay locked to the preview across both landscape orientations.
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
