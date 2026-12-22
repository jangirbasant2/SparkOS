# Spark (formerly DeskBot) — 12-Phase Evolution Roadmap

**Spark** is a modular, landscape-only Android AI companion designed to evolve from an on-device vision HUD on a smartphone into a voice-enabled, gesture-aware, smart-home-connected desktop robot—and ultimately an autonomous mobile robot using the phone as its primary compute brain.

---

## Architecture & Module Map

To allow each phase to drop in without refactoring earlier phases, the codebase is structured around decoupled package boundaries and clean interfaces:

| Package | Phase Introduced | Responsibility |
| :--- | :--- | :--- |
| `core/config` | **Phase 1+** | App settings, encrypted Gemini API key storage (`EncryptedSharedPreferences`), REST API key verification, permission status (`CAMERA`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `SYSTEM_ALERT_WINDOW`, `WRITE_SETTINGS`, Accessibility), and Settings-only `cameraSensorEnabled` control. |
| `vision` | **Phase 1+** | CameraX (`Preview` + `ImageAnalysis`) + MediaPipe Tasks Vision pipeline with true hardware unbind on Camera Sensor OFF (`CameraOff` state). Includes `FaceLandmarker`, `HandLandmarker`, `PoseLandmarker Lite`, identity & custom gestures, finger-gun recoil, and FACS 7-state emotion classifier. |
| `voice` | **Phase 3–5.7** | Bidirectional Gemini Live WebSocket client (`voice/live`) with J.A.R.V.I.S.-style British articulation (`Charon` default) & brutal honesty, low-latency 30ms capture / `PERFORMANCE_MODE_LOW_LATENCY` 24 kHz playback (`voice/audio`), async tool dispatch (`voice/bridge`: `room_move_to`, `room_perform_activity`, `set_spark_color`, `analyze_website`, `draw_on_screen`, `erase_drawing`, memory, phone control, `compose_face`). |
| `web` | **Phase 5.7** (Completed) | Hybrid live URL & SPA/3D portfolio extractor (`WebLinkAnalyzer`, `WebAnalysisResult`): domain normalization, sandboxed off-screen Android `WebView` JS hydration extraction + OkHttp HTML fallback, multi-page internal crawl, HUD **Send Link**, and Android `ACTION_SEND` Chrome share target. |
| `memory` | **Phase 5.5** (Completed) | Persistent phone-storage long-term memory in `Documents/SparkMemory/` (MediaStore + external mirror): `core_facts.json`, `compressed_history.md`, incremental `sessions/*.jsonl`, async Gemini `gemini-3.5-flash-lite` -> `gemini-3.8-flash` compression with offline extractive fallback, Normal session history injection, and single-session `Fresh Start` isolation. |
| `social` | **Phase 4.5+** | Human-like proactive companion etiquette engine (`SocialCompanionEngine`): presence/absence state machine, empathetic check-ins, ignore back-off guardrails, and automatic pause when Camera Sensor is OFF. |
| `devicecontrol` | **Phase 4.5–5.5** | Strictly local Android host control (`LocalPhoneController`, `UiTreeSerializer`, and upgraded `SparkAccessibilityService`) supporting `read_screen_ui`, `see_current_screen` (`takeScreenshot`), `click_element`, `tap_screen`, `swipe_screen`, `type_text`, global nav, and device status/media/apps. |
| `overlay` | **Phase 5.5** (Completed) | `SparkLiveService` microphone foreground service + draggable `WindowManager` floating mini pixel-face bubble (`Mute Mic`, `Stop Control`, `Full Screen`, `Disconnect`) + brief neon-lime tap/swipe visual overlay feedback. |
| `avatar` | **Phase 5–5.7** (Completed) | 64×36 integer-scaled pixel-art face (`PixelFaceCanvas`, `DeskBotAvatarController`), `compose_face`, `avatar/room` (free roaming, 11 pixel-art room/desk activities, private memory notebook animation), and **`avatar/draw`** (animated quadratic Bézier vector drawing & erasing synchronized to Spark's dynamic RGB hex accent color). |
| `smarthome` | **Phase 6** *(Up Next)* | Local Wi-Fi / mobile hotspot LAN device discovery & control (`SmartHomeController`), starting with room smart lighting. |
| `hardware` | **Phase 10–12** (stub) | Physical robot actuator bridge (`RobotActuatorController`) over USB-OTG, Wi-Fi, or Bluetooth to a Raspberry Pi 3B / microcontroller for pan-tilt servos, wheel drive, and Type-C dock alignment. |

---

## Phase Breakdown (Phases 1–12)

### Phase 1 — Landscape Face Tracking, Motor Telemetry & Config *(Completed)*
- Sensor-locked `sensorLandscape` orientation, MediaPipe `FaceLandmarker` + `PoseLandmarker Lite` full-room fallback, 16:9 HD `1280x720` `ImageAnalysis`, normalized pan/tilt offsets (`offsetX`, `offsetY`), and encrypted Gemini API key verification.

### Phase 2 — Two-Hand, 10-Finger Landmark Tracking & Face Contours *(Completed)*
- Zero-queue dual-hand `HandLandmarker` (42 landmarks, glove/arm wrist fallback, One Euro Filter smoothing), 10-finger state extraction, full face contours, and rolling `MOUTH: IDLE / OPEN / TALKING` detection.

### Phase 3 — On-Device Face Recognition, Facial Behavior & Custom Gesture Engine *(Completed)*
- Scale/translation/roll-invariant 24-dim geometric face recognition (`deskbot_face_profiles.json`), blendshape expression + attention classification, built-in 1H/2H gestures (`HEART`, `CROSS`, `THUMBS_UP`, `THUMBS_DOWN`, `OK`, `PEACE`), taught custom gestures, and 1.5s `UnknownGestureHeld` bridge.

### Phase 4 — Gemini Live Voice Loop & Voice-Guided Gesture Learning *(Completed)*
- Bidirectional `v1beta.GenerativeService.BidiGenerateContent` WebSocket audio loop (16 kHz echo-canceling capture, 24 kHz playback + instant barge-in), 0.5 FPS desktop vision stream, and `save_custom_gesture` verbal teaching flow.

### Phase 4.5 — Social Companion Intelligence, Low-Latency Voice & Host Phone Control Foundation *(Completed)*
- Low-latency 30ms capture / `PERFORMANCE_MODE_LOW_LATENCY` playback, `v1beta` tuned VAD, FACS 7-state emotion classifier (with 1.8s anti-flicker hold), `SocialCompanionEngine` presence/empathy loops, and local phone tools.

### Phase 5 — Animated Pixel-Art Companion Face, Two-Way AI Emotion Link & Finger-Gun ("Bang!") *(Completed)*
- Center-locked (`followFaceOnScreen = false` default) 64×36 integer-scaled OLED face (`AVATAR` default mode), 26 cataloged presets, `set_bot_emotion` AI emotion link, `TranscriptSentimentMatcher`, sideways/Z-foreshortened finger-gun recoil + `"bang!"` audio booster, perspective eye-short sequences (`SHOT_LEFT_EYE` / `SHOT_RIGHT_EYE` / `SHOT_BOTH_EYES`), and procedural 8-bit zap SFX.

### Phase 5.5 — Rebrand to "Spark", Combinatorial Emotional Freedom, Persistent Memory, Settings-Only Camera Toggle & Minimizable Full Screen Control *(Completed)*
- **Spark Rebrand:** Visible app label, persona (`"Your name is Spark"`), HUD/Settings titles, foreground notification, and `Spark*` subsystem logs updated while preserving `applicationId = "com.deskbot.app"` for seamless upgrades.
- **Combinatorial Emotional Freedom (`avatar` + `voice`):** `ComposedFaceSpec` lets Spark independently combine `16` left-eye × `16` right-eye × `14` mouth × `10` effect primitives (`compose_face` Gemini Live tool + in-app **Free-Mix Composer** tab inside Studio) with independent open-eye blinking and dynamic 24 kHz lip-sync during speech.
- **Persistent Phone-Storage Memory (`memory`):** Dual-written to browsable **`Documents/SparkMemory/`** (MediaStore) and app-private external mirror (`core_facts.json`, `compressed_history.md`, `sessions/*.jsonl`) with background Gemini `gemini-3.5-flash-lite` -> `gemini-3.8-flash` compression (>6,000 chars or session end + offline extractive fallback). Normal sessions automatically restore full history; **`Fresh Start`** (`start_fresh_session` / Settings & HUD trigger) isolates ONLY the current session cleanly with zero history injected and never deletes permanent disk history.
- **Settings-Only Camera OFF Toggle (`vision` + `social`):** Toggling Camera Sensor OFF strictly inside Settings completely unbinds CameraX (`CameraOff`), removes Android's green privacy dot, stops video streaming, and pauses presence triggers without affecting centered pixel-face, voice, memory, or screen control.
- **Minimizable Floating Spark & Full Screen Control (`overlay` + `devicecontrol`):** `SparkLiveService` foreground service + draggable mini pixel-face bubble (`Mute Mic`, `Stop Control`, `Full Screen`, `Disconnect`) paired with upgraded `SparkAccessibilityService` (`read_screen_ui`, `see_current_screen` API 30+ `takeScreenshot`, `click_element`, `tap_screen`, `swipe_screen`, `type_text`, and neon-lime touch-ring/swipe visual feedback).

### Phase 5.6 — "Spark's Room" Interactive Pixel-Art Virtual Room & Memory Notebook *(Completed)*
- **Standalone `SPARK_ROOM` Mode (`core/config` + `avatar/room`):** 4th `DisplayMode` (`AVATAR -> SPARK_ROOM -> AVATAR_PIP -> CAMERA_DEBUG`) keeping existing full-screen pixel-face (`AVATAR`) completely unchanged, with optional idle auto-enter timer (`OFF`, `1m`, `3m`, `5m`) and Settings **"Test Memory Notebook Animation"** trigger.
- **2.5D Spatial Room (`SparkRoomCanvas`):** 160×90 integer-scaled 60 FPS Compose `Canvas` in Spark's dark theme synced to active `AvatarPalette`, featuring: Foreground-Center Desk & Chair (desk lamp, coffee mug, potted plant, central tabletop workspace), Back-Left Washroom Door (frosted slit, badge, indicator LED, sliding door open/close), Center-Back Memory Storage Shelves (color-coded binders/archive boxes + glowing recall accent strip & tap hotspot), and Back-Right Main Outside Door (welcome mat + 4-pane window tint shifting Morning/Afternoon/Evening/Starry Night).
- **Autonomous Sprite & Snap-To-Attention (`RoomAgentStateMachine`):** Mini 18×12 OLED live screen-head inside Spark's sprite mirrors `ComposedFaceSpec` expressions, blinks, 24 kHz TTS lip-sync, and Finger-Gun sparks. Cycles smooth `IDLE_WANDER` excursions (35s+ quiet) to doors & shelves, `SLEEPING_AT_DESK` with `Zzz` when `AWAY_QUIET`/late night, and snaps instantaneously back to `DESK_SEAT` on user tap, speech, or `USER_RETURNED`.
- **Signature Memory Retrieval & Open Desk Notebook (`avatar/room/memory` + `voice`):** Calling `search_memory` / `show_memory_notebook` in `SPARK_ROOM` (or tapping the Storage Shelf) animates Spark walking to Storage -> picking notebook -> returning to Desk -> opening the tabletop pixel notebook.

### Phase 5.7 — Owner Activity Mirroring, Free Room Roaming & Desk Actions, Private Memory Notebook, J.A.R.V.I.S. Persona + Brutal Honesty, Autonomous Colors, Live URL Analyzer & Natural Screen Drawing *(Completed)*
- **Owner "Basant" & Real-Time Activity Mirroring (`vision` + `avatar/room`):** Dedicated `"Enroll Basant (Owner Shortcut)"`, `recognized_person` / `owner_is_basant` / lightweight local `activity_hint` (`POSSIBLY_USING_PHONE`, `POSSIBLY_WORKING`, `POSSIBLY_EATING_OR_DRINKING`, exit cues), and Gemini Live `room_move_to` + `room_perform_activity` driving 11 room animations (`IDLE`, `USE_PHONE`, `WORK_LAPTOP`, `EAT_SNACK`, `DRINK_WATER`, `DRINK_COFFEE`, `WATER_PLANT`, `VISIT_WASHROOM`, `STEP_OUTSIDE`, `READ_NOTEBOOK`, `SLEEP`) clamped strictly to the virtual room sandbox.
- **Private Memory Notebook (`avatar/room` + `ui/hud`):** Removed all readable memory text overlays from `SPARK_ROOM` so the desk notebook renders purely as a charming animated pixel-art book with non-readable scribble pages and turning leaves while keeping **Settings → Spark Memory** fully inspectable.
- **J.A.R.V.I.S. Persona, Brutal Honesty & Autonomous Color Freedom (`core/config` + `voice`):** Articulated British male voice default (`Charon`, `Orus` selectable) paired with J.A.R.V.I.S. candor rules and `set_spark_color(hex_color, mood_reason)` with OLED luminance clamping driving face, room, desk lamp, bubble, and default drawing pen colors (`Allow Spark Autonomous Color Changes`).
- **Live Web Link & Portfolio Analyzer (`web` + Chrome `ACTION_SEND`):** Off-screen JS-hydrating `WebView` + OkHttp fallback (`analyze_website`), optional same-host internal route crawling, HUD/Settings **"Send Link to Spark"** dialog, and Android `ACTION_SEND` share receiver.
- **Natural Animated Screen Drawing (`avatar/draw`):** `SparkDrawingEngine` + `SparkDrawingLayer` rendering organic-jittered Bézier vector strokes (`draw_on_screen`) stroke-by-stroke with a glowing pen tip across `AVATAR`/`SPARK_ROOM` defaulting strictly to Spark's active accent color, plus `erase_drawing` (`ALL` / `LAST_STROKE`) and HUD **"SKETCH"** clear button.

### Phase 6 — Local Wi-Fi / Hotspot Smart Light Control *(Up Next)*
- Implement `smarthome` for zero-cloud LAN/hotspot discovery and smart light control (power toggle, brightness, color temperature) via Spark voice commands or hand gestures while preserving existing phone screen control and memory systems.

### Phase 7 — On-Device Behavioral Learning & Routine Intelligence
- Expand `memory` + behavioral signals to proactively learn preferred lighting states, recurring schedules, greeting habits, and multi-step routines locally.

### Phase 8–9 — Optimization, Stability & Thermal/Battery Hardening
- Profile CameraX + MediaPipe multi-task scheduling, delegate tuning, adaptive throttling, memory leak sweeps, and 24/7 desk-stand thermal management.

### Phase 10 — Physical Body (2-Axis Pan-Tilt Robot Head)
- Stream PID-smoothed `PanTiltCommand` targets from normalized tracking offsets over USB-OTG/Wi-Fi/BLE to a Raspberry Pi 3B or microcontroller.

### Phase 11 — Mobile Base (Wheeled / Tracked Room Navigation)
- Differential-drive kinematics, obstacle-avoidance heuristics, and indoor patrol/follow behaviors.

### Phase 12 — Autonomous Low-Battery Return to USB-C Charging Dock
- Dual front + rear camera dock alignment and autonomous return-to-charge behavior when battery drops below threshold.
