# DeskBot — 12-Phase Evolution Roadmap

DeskBot is a modular, landscape-only Android AI companion designed to evolve from an on-device vision HUD on a smartphone into a voice-enabled, gesture-aware, smart-home-connected desktop robot—and ultimately an autonomous mobile robot using the phone as its primary compute brain.

---

## Architecture & Module Map

To allow each phase to drop in without refactoring earlier phases, the codebase is structured around decoupled package boundaries and clean interfaces:

| Package | Phase Introduced | Responsibility |
| :--- | :--- | :--- |
| `core/config` | **Phase 1** | App settings, encrypted Gemini API key storage (`EncryptedSharedPreferences`), REST API key verification, permission state. |
| `vision` | **Phase 1+** | CameraX (`Preview` + `ImageAnalysis`) + MediaPipe Tasks Vision pipeline. Phase 1–3 implements `FaceLandmarker` LIVE_STREAM tracking, `HandLandmarker`, identity & custom gestures; Phase 4.5 upgrades FACS 7-state emotion classification (`HAPPY`, `ANGRY`, `SAD`, `SURPRISED`, `FOCUSED`, `DROWSY`, `NEUTRAL`) with L/R blendshape averaging & 1.8s anti-flicker filter. |
| `voice` | **Phase 3–4.5** | Bidirectional Gemini Live WebSocket client (`voice/live`), low-latency 30ms capture / `PERFORMANCE_MODE_LOW_LATENCY` 24 kHz playback (`voice/audio`), tuned `v1beta` VAD + context compression, and tool dispatch (`voice/bridge`). |
| `social` | **Phase 4.5** | Human-like proactive companion etiquette engine (`SocialCompanionEngine`): presence/absence (`PRESENT -> BRIEF_ABSENCE -> ABSENT_CALLED -> AWAY_QUIET -> SUDDEN_APPEARANCE`), empathetic emotion check-ins, and ignore back-off guardrails. |
| `devicecontrol` | **Phase 4.5** | Strictly local Android host phone control (`LocalPhoneController` + opt-in `DeskBotAccessibilityService`) for battery/time/volume telemetry, media keys, torch, brightness, app launch, alarms/timers, and global navigation. |
| `avatar` | **Phase 5** (Completed) | 64×36 integer-scaled pixel-art companion face (`PixelFaceCanvas`, `DeskBotAvatarController`), spring gaze tracking, 5-bucket voice lip-sync, 11 expression states, auto-fading chrome, and interactive 16×16 Pixel Face Studio. |
| `smarthome` | **Phase 6** (stub in Phase 1) | Local Wi-Fi / mobile hotspot LAN device discovery & control (`SmartHomeController`), starting with room smart lighting. |
| `hardware` | **Phase 10–12** (stub in Phase 1) | Physical robot actuator bridge (`RobotActuatorController`) over USB-OTG, Wi-Fi, or Bluetooth to a Raspberry Pi 3B / microcontroller for pan-tilt servos, wheel drive, and Type-C dock alignment. |

---

## Phase Breakdown (Phases 1–12)

### Phase 1 — Landscape Face Tracking, Motor Telemetry & Config *(Completed)*
- **Orientation Lock:** Entire app locked to `sensorLandscape`.
- **On-Device Hybrid Vision:** CameraX `Preview` + `ImageAnalysis` (`1280x720`, `STRATEGY_KEEP_ONLY_LATEST`) feeding MediaPipe `FaceLandmarker` (478 landmarks + blendshapes) with `PoseLandmarker Lite` full-room fallback (`MODE: FACE` / `MODE: FULL-ROOM`), EMA smoothing, and 400ms dropout hold.
- **Coordinate Accuracy:** Rotation-aware coordinate normalization, front-camera horizontal mirroring, and `PreviewView` aspect-ratio projection across edge-to-edge screen bounds.
- **Motor-Offset Telemetry:** Computes normalized error (`offsetX`, `offsetY` in `[-1.0, +1.0]`, `faceScale`, FPS, latency).
- **Robotics HUD & Settings:** High-contrast black + `#B8FF00` HUD, standby mode, encrypted Gemini API key storage + live REST verification, and Camera/Mic permission controls.

### Phase 2 — Two-Hand, 10-Finger Landmark Tracking & Face Contours *(Completed)*
- Integrated MediaPipe `HandLandmarker` (`numHands = 2`, 42 landmarks across 10 fingers) off the main thread with mirrored handedness correction (`L` / `R`).
- Added rotation-invariant 5-digit extension state (`thumb`, `index`, `middle`, `ring`, `pinky`) and combined totals (`L:0-5`, `R:0-5`, `TOT:0-10`).
- Upgraded close-range `FaceLandmarker` overlay with full left/right eye outlines, iris centers, inner/outer lip contours, and 500ms rolling-window `MOUTH: IDLE / OPEN / TALKING` detection + `smileScore` / `isBlinking`.
- Added Settings toggles for **Show Face Contours** and **Enable 10-Finger Hand Tracking**.

### Phase 3 — On-Device Face Recognition, Facial Behavior & Custom Gesture Engine *(Completed)*
- **Geometric Face Recognition (`vision/recognition`):** Scale-, translation-, and roll-invariant 24-dim rigid landmark descriptor + front-facing yaw gate (`MAX_YAW_ASYMMETRY = 0.25`), 5-sample (~3s) enrollment, JSON persistence (`deskbot_face_profiles.json`), 500ms temporal majority vote (`NAME` / `GUEST` in `MODE: FACE`, `TRACKING` in `FULL-ROOM`), and HUD bounding-box header badge.
- **Facial Behavior & Attention (`vision/behavior`):** `FacialBehaviorClassifier` consuming all 52 `FaceLandmarker` blendshapes with ~300ms hysteresis for `SMILING`, `SURPRISED`, `FOCUSED`, `DROWSY`, `TALKING`, `NEUTRAL`, plus `LOOKING` / `AWAY` head-pose attention displayed as `EXPR: ... | ATTN: ...`.
- **Built-In + Custom Gesture Engine (`vision/gestures`):** Two-hand built-ins (`HEART`, `CROSS` checked first) + single-hand (`THUMBS_UP`, `THUMBS_DOWN`, `OK`, `PEACE`, `OPEN_PALM`, `FIST`, `POINTING`), wrist-relative palm-scaled L2-normalized `CustomGestureRepository` (`deskbot_custom_gestures.json`), 300ms stability debouncer, and 1.5s steady `UnknownGestureHeld` detector (8s cooldown) wired to `VoiceGesturePromptBridge` and HUD `"UNKNOWN GESTURE — TAP TO TEACH"` prompt.
- **HUD & Settings:** Face bounding-box name header, active `GESTURE:` badge, quick HUD `ENROLL` button + progress banner, and Settings management for enrolled face profiles and custom gestures (rename/delete).

### Phase 4 — Gemini Live Voice Loop & Voice-Guided Gesture Learning *(Completed)*
- **Gemini Live WebSocket Client (`voice/live`):** Bidirectional OkHttp WebSocket client connecting to `v1beta.GenerativeService.BidiGenerateContent` with `models/gemini-live-1` (or `models/gemini-4-live`), `AUDIO` output modality, configurable prebuilt voice (`Kore`, `Puck`, `Charon`, `Fenrir`, `Aoede`), `inputAudioTranscription`, `outputAudioTranscription`, and clean state transitions (`OFFLINE`, `CONNECTING`, `LISTENING`, `SPEAKING`, `ERROR`).
- **Full-Duplex Echo-Canceling Audio (`voice/audio`):** 16 kHz mono 16-bit PCM capture (`VOICE_COMMUNICATION`) with hardware `AcousticEchoCanceler` + `NoiseSuppressor` and `AudioManager.MODE_IN_COMMUNICATION`, paired with 24 kHz mono PCM `AudioTrack` playback supporting instant barge-in queue flush on `serverContent.interrupted`.
- **Vision-to-Voice Bridge & Tool Calling (`voice/bridge`):** Live 0.5 FPS low-data 512px JPEG streaming + immediate snapshot on `UnknownGestureHeld` triggers a verbal question loop ("what gesture are you doing?") and executes `save_custom_gesture`, `get_live_vision_state`, `list_known_gestures`, and `set_camera_preview_visible` via `toolCall`/`toolResponse`.
- **HUD & Settings:** Floating `LIVE VOICE` & `MIC` mute controls, audio-level pulse pill, auto-fading live transcripts, inline missing-API-key Settings banner, and full Settings selectors/toggles.

### Phase 4.5 — Social Companion Intelligence, Low-Latency Voice & Host Phone Control Foundation *(Completed)*
- **Low-Latency Gemini Live Audio & VAD (`voice/audio`, `voice/live`):** Reduced PCM mic capture chunks to `960B` (30ms), enabled `AudioTrack.PERFORMANCE_MODE_LOW_LATENCY`, configured `v1beta`-safe `realtimeInputConfig.automaticActivityDetection` (`START_SENSITIVITY_HIGH` / `END_SENSITIVITY_HIGH`, `prefixPaddingMs: 150`, `silenceDurationMs: 550`), enabled `contextWindowCompression.slidingWindow`, and added live `VOICE LAT` telemetry.
- **FACS 7-State Emotion Classifier (`vision/behavior`):** Left/right ARKit blendshape pair averaging (mirror-safe `HAPPY`, `ANGRY`, `SAD`, `SURPRISED`, `FOCUSED`, `DROWSY`, `NEUTRAL`) with separate `instantEmotion` and 1.8s anti-flicker `sustainedEmotion`.
- **Social Companion Engine (`social`):** `PRESENT -> BRIEF_ABSENCE (0..4.5s) -> ABSENT_CALLED -> AWAY_QUIET -> RETURN_EVENT / SUDDEN_APPEARANCE` (weighted `CompanionMood`), empathetic emotion check-ins (`ANGRY`/`SAD`/`HAPPY` with validation-first prompt rules & 3-min per-emotion cooldown), unprompted check-ins with 15s ignore back-off, global 75s / presence 20s cooldowns, and `OFF`/`CHILL`/`FRIEND`/`LIVELY` proactivity modes.
- **Host-Only Local Phone Control (`devicecontrol`):** Registered 8 local Gemini Live function tools (`get_phone_status`, `control_volume`, `control_media`, `toggle_flashlight`, `set_screen_brightness`, `open_installed_app`, `set_timer_or_alarm`, `phone_navigate` via opt-in `DeskBotAccessibilityService`) with 2.5s transparent lime-green action toasts.

### Phase 5 — Animated Pixel-Art Companion Face & Pixel Art Studio *(Completed)*
- **Always-Live Background Vision:** Default display mode switched to `AVATAR` (pure OLED `#000000` pixel-art face) with the single `CameraPreviewHost` cleanly preserved behind the avatar so `ImageAnalysis`, face tracking (`offsetX`/`offsetY`), gestures, and `SocialCompanionEngine` keep running smoothly at full frame rate without preview flashes or teardowns.
- **64×36 Integer-Scaled Pixel Engine (`avatar/engine`):** Sharp integer-cell Compose `Canvas` renderer (`NEON_LIME`, `CYBER_CYAN`, `PURE_WHITE`, `RETRO_AMBER`, `ARCADE_PINK` palettes + retro LED pixel-grid glow toggle) supporting spring-smoothed gaze eye/pupil tracking, randomized blinking with double-blinks, breathing bob, side-to-side searching glance -> floating `Zzz` sleep after 20s away, 400ms sudden-pop-in startle jump, 11 distinct expression/gesture states (`HEART`, `SPARKLE`, `CROSS`, `HAPPY`, `EMPATHETIC`, `PLAYFUL`, `SURPRISED`, `FOCUSED`, `LISTENING`, `SLEEPY`, `IDLE`), mic-synced bottom equalizer bars, and 5-level 24 kHz TTS lip-sync.
- **3 Display Modes & Auto-Fading Chrome:** Switch seamlessly between `AVATAR` (Default), `AVATAR_PIP` (draggable corner mini camera with tracking overlay), and `CAMERA_DEBUG` (classic full camera HUD); controls auto-fade after 5 seconds of inactivity in avatar modes and reveal on tap.
- **Gemini Live Avatar Tools (`voice/bridge`):** Added `set_avatar_expression` and `set_avatar_palette` alongside `set_camera_preview_visible`.
- **Built-In Pixel Face Studio (`ui/studio`, `avatar/studio`):** Interactive 16×16 tap/drag pixel editor (Left Eye, Right Eye, Mouth, L/R Symmetry toggle, multi-color brush, JSON custom pack persistence, external `pixel_packs/` PNG loader readiness, and live 64×36 Expression Tester) plus `PIXEL_ART_GUIDE.md`.

### Phase 6 — Local Wi-Fi / Hotspot Smart Device Control *(Up Next)*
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
