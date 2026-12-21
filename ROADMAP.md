# DeskBot — 12-Phase Evolution Roadmap

DeskBot is a modular, landscape-only Android AI companion designed to evolve from an on-device vision HUD on a smartphone into a voice-enabled, gesture-aware, smart-home-connected desktop robot—and ultimately an autonomous mobile robot using the phone as its primary compute brain.

---

## Architecture & Module Map

To allow each phase to drop in without refactoring earlier phases, the codebase is structured around decoupled package boundaries and clean interfaces:

| Package | Phase Introduced | Responsibility |
| :--- | :--- | :--- |
| `core/config` | **Phase 1** | App settings, encrypted Gemini API key storage (`EncryptedSharedPreferences`), REST API key verification, permission state. |
| `vision` | **Phase 1+** | CameraX (`Preview` + `ImageAnalysis`) + MediaPipe Tasks Vision pipeline. Phase 1 implements `FaceLandmarker` LIVE_STREAM tracking & motor-offset math; Phases 2–3 plug in `HandLandmarker`, expression blendshapes, and identity recognition. |
| `voice` | **Phase 3–4** (stub in Phase 1) | Audio capture/playback and Gemini Live API bidirectional streaming loop (`VoiceAssistantEngine`), including interactive gesture clarification prompts. |
| `avatar` | **Phase 5** (stub in Phase 1) | Custom pixel-art animated companion face (`AvatarRenderer`) driven by real-time face tracking gaze (`offsetX`/`offsetY`), emotion state, and speech cadence. |
| `smarthome` | **Phase 6** (stub in Phase 1) | Local Wi-Fi / mobile hotspot LAN device discovery & control (`SmartHomeController`), starting with room smart lighting. |
| `hardware` | **Phase 10–12** (stub in Phase 1) | Physical robot actuator bridge (`RobotActuatorController`) over USB-OTG, Wi-Fi, or Bluetooth to a Raspberry Pi 3B / microcontroller for pan-tilt servos, wheel drive, and Type-C dock alignment. |

---

## Phase Breakdown (Phases 1–12)

### Phase 1 — Landscape Face Tracking, Motor Telemetry & Config *(Current Implementation)*
- **Orientation Lock:** Entire app locked to `sensorLandscape`.
- **On-Device Vision:** CameraX `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`) feeding MediaPipe `FaceLandmarker` (`RunningMode.LIVE_STREAM`) with bundled `face_landmarker.task` in `assets/` for 100% offline inference.
- **Coordinate Accuracy:** Rotation-aware coordinate normalization and front-camera horizontal mirroring so HUD bounding boxes, center dots, and landmark reticles align tightly with the live camera preview.
- **Motor-Offset Telemetry:** Computes normalized error relative to frame center:
  - `offsetX` ∈ `[-1.0, +1.0]` (pan error: negative = left, positive = right)
  - `offsetY` ∈ `[-1.0, +1.0]` (tilt error: negative = up, positive = down)
  - `faceScale` ∈ `[0.0, 1.0]` (bounding box area ratio as distance proxy)
  - Live FPS counter, inference latency (ms), and detected face count.
- **Robotics HUD UI:** High-contrast black background, `#B8FF00` lime-green reticle/bounding box, floating controls for Settings, Front/Back Camera Switch, and Preview Visibility toggle (switches to clean dark standby tracking mode).
- **Settings:** Toggles for camera feed/debug overlay and motor telemetry, encrypted Gemini API key input + live REST API verification (`Connected` / `Invalid Key`), and Camera/Microphone permission status controls.

### Phase 2 — Two-Hand, 10-Finger Landmark Tracking
- Integrate MediaPipe `HandLandmarker` (`numHands = 2`) into the `vision` pipeline alongside face tracking.
- Expose 21 3D landmarks per hand (42 total landmarks across 10 fingers) via `VisionResult.hands`.
- Add finger-extension states, pinch/distance heuristics, and optional HUD skeleton overlay.

### Phase 3–4 — Face Recognition, Expressions, Custom Gestures & Gemini Live Voice Loop
- **Face Recognition & Expressions:** Enable MediaPipe `outputFaceBlendshapes` (smile, blink, brow raise, jaw open, gaze) and add on-device face embeddings (`FaceIdentityRecognizer`) to distinguish known household users.
- **Custom Gesture Recognition:** Classify geometric + temporal hand poses (`HEART`, `THUMBS_UP`, `OK`, `CROSS`) and store user-defined gesture mappings.
- **Gemini Live Voice Loop (`voice`):** Full-duplex low-latency audio streaming over Gemini Live API (`RECORD_AUDIO` permission already prepped in Phase 1 Settings). When an unrecognized gesture is held, DeskBot verbally asks the user via voice ("I don't recognize that gesture yet—what should it mean?") and records the label.

### Phase 5 — Custom Pixel-Art Animated Assistant Face
- Implement `avatar` with a crisp, frame-synchronized pixel-art face renderer on Compose `Canvas`.
- Eyes track the user's real-time `offsetX`/`offsetY`; expressions mirror `AvatarEmotion` and `voice` speaking amplitude.
- Default the main screen to the pixel-art face instead of the live camera feed, while retaining the Settings toggle to inspect the debug camera HUD anytime.

### Phase 6 — Local Wi-Fi / Hotspot Smart Device Control
- Implement `smarthome` for zero-cloud LAN/hotspot control (mDNS/SSDP discovery + HTTP/UDP/MQTT local drivers).
- Start with room smart light control (power toggle, brightness, color temperature) triggered by voice commands or recognized hand gestures (e.g., `OK` / `CROSS`).

### Phase 7 — On-Device Behavioral Learning & Memory
- Add encrypted local memory (Room / SQLite + lightweight embeddings) to learn user routines, preferred lighting states, greeting habits, and personalized gesture shortcuts—kept strictly on-device.

### Phase 8–9 — Optimization, Stability & Thermal/Battery Hardening
- Profile CameraX + MediaPipe multi-task scheduling, GPU/NNAPI delegate selection, adaptive frame throttling when idle, memory leak sweeps, and 24/7 desk-stand thermal management.

### Phase 10 — Physical Body (2-Axis Pan-Tilt Robot Head)
- Phone remains the primary compute brain mounted on a 2-axis pan-tilt cradle.
- Implement `hardware` transport (USB-OTG Serial / local Wi-Fi UDP / BLE) streaming PID-smoothed `PanTiltCommand` targets derived directly from Phase 1's `offsetX` / `offsetY` to a **Raspberry Pi 3B** or **ESP32/RP2040** microcontroller driving pan-tilt servos.

### Phase 11 — Mobile Base (Wheeled / Tracked Room Navigation)
- Extend `hardware` with `WheelDriveCommand` differential-drive kinematics, obstacle-avoidance heuristics using visual depth/scale cues and optional base ultrasonic/ToF sensors, and safe indoor patrol/follow behaviors.

### Phase 12 — Autonomous Low-Battery Return to USB-C Charging Dock
- Monitor Android battery level and charging state; below threshold, enter dock-seeking state.
- Use **front + rear cameras** (`vision` dual-lens / sequential switching) to locate dock fiducial/AprilTag markers, align the chassis, and guide the robot smoothly onto its physical Type-C charging dock until charging is confirmed.
