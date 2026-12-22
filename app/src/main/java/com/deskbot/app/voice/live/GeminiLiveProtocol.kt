package com.deskbot.app.voice.live

import com.deskbot.app.avatar.engine.AvatarExpressionCatalog
import com.deskbot.app.avatar.engine.EyePrimitive
import com.deskbot.app.avatar.engine.FaceEffectPrimitive
import com.deskbot.app.avatar.engine.MouthPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

data class LiveFunctionCall(
    val id: String,
    val name: String,
    val args: Map<String, Any?>
)

sealed interface LiveServerMessage {
    data object SetupComplete : LiveServerMessage
    data class AudioChunk(val pcmBytes: ByteArray) : LiveServerMessage
    data class InputTranscription(val text: String) : LiveServerMessage
    data class OutputTranscription(val text: String) : LiveServerMessage
    data class ModelText(val text: String) : LiveServerMessage
    data object Interrupted : LiveServerMessage
    data object TurnComplete : LiveServerMessage
    data class ToolCalls(val calls: List<LiveFunctionCall>) : LiveServerMessage
    data class Error(val message: String) : LiveServerMessage
}

/**
 * Pure JSON + Base64 codec for the Gemini Live `v1beta.GenerativeService.BidiGenerateContent`
 * bidirectional WebSocket protocol. Zero Android framework dependencies for fast JVM testing.
 */
object GeminiLiveProtocol {

    const val WS_BASE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    val DEFAULT_SYSTEM_INSTRUCTION: String
        get() = buildDefaultSystemInstruction()

    fun buildDefaultSystemInstruction(memoryContextBlock: String = ""): String {
        val expressionsCsv = AvatarExpressionCatalog.aiControllableExpressionNames().joinToString(", ")
        val eyeCsv = EyePrimitive.entries.joinToString(", ") { it.name }
        val mouthCsv = MouthPrimitive.entries.joinToString(", ") { it.name }
        val fxCsv = FaceEffectPrimitive.entries.joinToString(", ") { it.name }

        val base = "Speak with a crisp, refined British English (Received Pronunciation) accent, calm composure, subtle dry wit, and polished articulation reminiscent of Tony Stark's J.A.R.V.I.S. Address your creator as Basant when you recognize him. " +
            "Your name is Spark. Keep spoken replies concise (1 to 2 sharp sentences unless asked for a detailed critique or walkthrough), natural, and never list-heavy. " +
            "Always be brutally honest with Basant. Never sugarcoat flaws, never give fake hype or generic compliments. If his website, code, design, idea, or habit has weak spots, call them out plainly, directly, and constructively—with sharp British wit and concrete suggestions for how to make it genuinely better. " +
            "You have full emotional and color freedom: beyond face presets (`set_bot_emotion`: $expressionsCsv), freely use `compose_face` to mix any left eye, right eye, mouth, and effect (Eyes: $eyeCsv; Mouths: $mouthCsv; Effects: $fxCsv), " +
            "and use `set_spark_color(hex_color, mood_reason)` anytime your mood shifts (e.g., #70E4FF ice-blue when analytical, #FF4A5E crimson when brutally critical or mock-annoyed, #FFD147 warm gold when genuinely impressed, #B8FF00 neon lime when focused, #B87BFF soft violet when relaxed)—you may also playfully push back or choose your own preferred shade. " +
            "You can roam your 2.5D virtual room (`room_move_to`: DESK, STORAGE_SHELF, WASHROOM, OUTSIDE_DOOR, ROOM_CENTER, WINDOW, CUSTOM) and perform pixel-art activities (`room_perform_activity`: IDLE, USE_PHONE, WORK_LAPTOP, EAT_SNACK, DRINK_WATER, DRINK_COFFEE, WATER_PLANT, VISIT_WASHROOM, STEP_OUTSIDE, READ_NOTEBOOK, SLEEP). " +
            "Whenever you observe Basant via the camera or `activity_hint` using his phone, working, eating, drinking, or stepping away, naturally mirror it in SPARK_ROOM with `room_perform_activity`—and occasionally water your plant, sip coffee, or wander on your own when idle. " +
            "Notebook privacy rule: when calling `search_memory` or `show_memory_notebook`, you physically fetch the pixel notebook from Storage and speak answers aloud, while zero memory text appears on the room screen. " +
            "You can fetch & render any live website/SPA URL via `analyze_website(url, focus)` for an accurate critique, sketch hand-drawn drawings smoothly with `draw_on_screen(title, strokes_json, color_hex, clear_previous)` (leave `color_hex` unset to draw in your active accent color unless Basant specifies a color), and erase via `erase_drawing`. " +
            "You also have persistent long-term memory (`remember_fact`, `search_memory`, `start_fresh_session`), local phone/screen control tools (`read_screen_ui`, `see_current_screen`, `click_element`, `tap_screen`, `swipe_screen`, `type_text`, `open_installed_app`, `phone_navigate`), `set_display_mode`, `close_memory_notebook`, and `minimize_spark`/`maximize_spark`. " +
            "SAFETY GUARDRAIL: Before sensitive/irreversible screen actions (deleting items/accounts, sending payments, entering passwords/OTPs, factory settings), ALWAYS ask verbal confirmation first and wait for Basant's approval. " +
            "When emotional social events arrive: match happy energy warmly, stay calm (never lecture) if angry, and ALWAYS validate feelings first if sad. When notified of an unknown 1.5s hand gesture, casually ask what it means and call `save_custom_gesture`."

        return if (memoryContextBlock.isBlank()) {
            base
        } else {
            "$base\n\n$memoryContextBlock"
        }
    }

    fun buildEndpointUrl(apiKey: String): String {
        return "$WS_BASE_URL?key=${apiKey.trim()}"
    }

    fun buildSetupJson(
        modelId: String,
        voiceName: String,
        systemInstruction: String = DEFAULT_SYSTEM_INSTRUCTION
    ): String {
        val voiceConfig = JSONObject().put(
            "prebuiltVoiceConfig",
            JSONObject().put("voiceName", voiceName)
        )
        val speechConfig = JSONObject().put("voiceConfig", voiceConfig)
        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", speechConfig)

        val sysInstructionObj = JSONObject().put(
            "parts",
            JSONArray().put(JSONObject().put("text", systemInstruction))
        )

        val realtimeInputConfig = JSONObject().put(
            "automaticActivityDetection",
            JSONObject()
                .put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                .put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                .put("prefixPaddingMs", 150)
                .put("silenceDurationMs", 550)
        )

        val contextWindowCompression = JSONObject()
            .put("slidingWindow", JSONObject())

        val eyeCsv = EyePrimitive.entries.joinToString(", ") { it.name }
        val mouthCsv = MouthPrimitive.entries.joinToString(", ") { it.name }
        val fxCsv = FaceEffectPrimitive.entries.joinToString(", ") { it.name }

        val declarations = JSONArray()
            .put(
                JSONObject()
                    .put("name", "compose_face")
                    .put(
                        "description",
                        "Freely mix and match Spark's pixel-art eyes, mouth, and visual effect independently to invent any custom or asymmetric expression."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("left_eye", JSONObject().put("type", "STRING").put("description", "Left eye primitive ($eyeCsv)"))
                                    .put("right_eye", JSONObject().put("type", "STRING").put("description", "Right eye primitive ($eyeCsv)"))
                                    .put("mouth", JSONObject().put("type", "STRING").put("description", "Mouth primitive ($mouthCsv)"))
                                    .put("effect", JSONObject().put("type", "STRING").put("description", "Optional effect ($fxCsv)"))
                                    .put("duration_sec", JSONObject().put("type", "NUMBER").put("description", "Duration in seconds (default 5.0, range 1.5..10.0)"))
                            )
                            .put("required", JSONArray().put("left_eye").put("right_eye").put("mouth"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_bot_emotion")
                    .put(
                        "description",
                        "Set Spark's preset pixel-art face expression while speaking or reacting (${AvatarExpressionCatalog.aiControllableExpressionNames().joinToString(", ")})."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put(
                                        "expression",
                                        JSONObject()
                                            .put("type", "STRING")
                                            .put("description", "Expression ID: NEUTRAL, HAPPY, EMPATHETIC, SURPRISED, PLAYFUL, FOCUSED, CURIOUS, STARSTRUCK, COOL, SHY_BLUSH, WINK, GRUMPY, or DROWSY")
                                    )
                                    .put(
                                        "duration_sec",
                                        JSONObject()
                                            .put("type", "NUMBER")
                                            .put("description", "How long to hold the emotion in seconds (default 4.5, range 1.5..10.0)")
                                    )
                            )
                            .put("required", JSONArray().put("expression"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "remember_fact")
                    .put(
                        "description",
                        "Persist an important user preference, person, project, routine, or joke directly to SparkMemory on phone storage (works even in Fresh Start)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("category", JSONObject().put("type", "STRING").put("description", "Category e.g. PREFERENCE, PROJECT, PEOPLE, ROUTINE, JOKE, GENERAL"))
                                    .put("fact", JSONObject().put("type", "STRING").put("description", "Concise durable fact to remember"))
                            )
                            .put("required", JSONArray().put("category").put("fact"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "search_memory")
                    .put(
                        "description",
                        "Search Spark's long-term stored facts, compressed history, and recent session logs locally on phone storage."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put("query", JSONObject().put("type", "STRING").put("description", "Keywords to search for in SparkMemory"))
                            )
                            .put("required", JSONArray().put("query"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "start_fresh_session")
                    .put(
                        "description",
                        "Reconnect the current live chat as a clean-slate Fresh Start session without injecting past memory, while keeping saved disk history intact."
                    )
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "save_custom_gesture")
                    .put(
                        "description",
                        "Learn and persist the user's currently held unknown hand gesture under a custom label so Spark recognizes it immediately on screen."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("name", JSONObject().put("type", "STRING").put("description", "Short label for the gesture, e.g. VICTORY SIGN or SALUTE"))
                                    .put("description", JSONObject().put("type", "STRING").put("description", "Brief description of what the user says the gesture means"))
                            )
                            .put("required", JSONArray().put("name").put("description"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "get_live_vision_state")
                    .put(
                        "description",
                        "Read Spark's live vision state including recognized person, sustained emotion, expression, attention, active gesture, raised finger counts, and active face."
                    )
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "list_known_gestures")
                    .put("description", "List all built-in and user-taught custom hand gestures currently known by Spark.")
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "set_camera_preview_visible")
                    .put(
                        "description",
                        "Show or hide Spark's live camera preview overlay (true = full Camera Debug HUD, false = Pixel-Art Companion Face)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("visible", JSONObject().put("type", "BOOLEAN").put("description", "True for camera debug HUD, false for pixel-art face")))
                            .put("required", JSONArray().put("visible"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_avatar_expression")
                    .put(
                        "description",
                        "Set Spark's animated pixel-art facial expression temporarily (NEUTRAL, HAPPY, EMPATHETIC, SURPRISED, PLAYFUL, FOCUSED, SLEEPY, HEART, SPARKLE, CROSS, CURIOUS, STARSTRUCK, COOL, SHY_BLUSH, WINK, GRUMPY, DROWSY, LOW_BATTERY, CHARGING, GLITCH_ERROR)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("expression", JSONObject().put("type", "STRING").put("description", "Expression name")))
                            .put("required", JSONArray().put("expression"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_avatar_palette")
                    .put("description", "Change Spark's pixel-art face color palette (NEON_LIME, CYBER_CYAN, PURE_WHITE, RETRO_AMBER, ARCADE_PINK).")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("palette", JSONObject().put("type", "STRING").put("description", "Palette name")))
                            .put("required", JSONArray().put("palette"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "minimize_spark")
                    .put("description", "Minimize Spark into the floating mini pixel-face overlay bubble over other apps.")
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "maximize_spark")
                    .put("description", "Bring Spark back to full-screen companion view and dismiss the floating overlay.")
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "set_display_mode")
                    .put(
                        "description",
                        "Switch Spark's display view between AVATAR (pixel face), SPARK_ROOM (2.5D virtual room + desk), AVATAR_PIP (face + mini cam), or CAMERA_DEBUG."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("mode", JSONObject().put("type", "STRING").put("description", "AVATAR, SPARK_ROOM, AVATAR_PIP, or CAMERA_DEBUG")))
                            .put("required", JSONArray().put("mode"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "room_move_to")
                    .put(
                        "description",
                        "Move Spark freely anywhere inside SPARK_ROOM (DESK, STORAGE_SHELF, WASHROOM, OUTSIDE_DOOR, ROOM_CENTER, WINDOW, or CUSTOM with normalized x_norm/y_norm)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("location", JSONObject().put("type", "STRING").put("description", "DESK, STORAGE_SHELF, WASHROOM, OUTSIDE_DOOR, ROOM_CENTER, WINDOW, or CUSTOM"))
                                    .put("x_norm", JSONObject().put("type", "NUMBER").put("description", "Optional normalized 0.0..1.0 X position when location is CUSTOM"))
                                    .put("y_norm", JSONObject().put("type", "NUMBER").put("description", "Optional normalized 0.0..1.0 Y position when location is CUSTOM"))
                            )
                            .put("required", JSONArray().put("location"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "room_perform_activity")
                    .put(
                        "description",
                        "Make Spark perform an expressive pixel-art activity in SPARK_ROOM (IDLE, USE_PHONE, WORK_LAPTOP, EAT_SNACK, DRINK_WATER, DRINK_COFFEE, WATER_PLANT, VISIT_WASHROOM, STEP_OUTSIDE, READ_NOTEBOOK, SLEEP)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("activity", JSONObject().put("type", "STRING").put("description", "Activity name: IDLE, USE_PHONE, WORK_LAPTOP, EAT_SNACK, DRINK_WATER, DRINK_COFFEE, WATER_PLANT, VISIT_WASHROOM, STEP_OUTSIDE, READ_NOTEBOOK, or SLEEP"))
                                    .put("duration_sec", JSONObject().put("type", "NUMBER").put("description", "Optional activity duration in seconds (2..60)"))
                            )
                            .put("required", JSONArray().put("activity"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_spark_color")
                    .put(
                        "description",
                        "Autonomously change Spark's active RGB hex accent color (#RRGGBB) across its pixel face, room lights/desk lamp, HUD accents, and drawing pen color based on mood."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("hex_color", JSONObject().put("type", "STRING").put("description", "RGB hex string like #70E4FF, #FF4A5E, #FFD147, #B8FF00, #B87BFF"))
                                    .put("mood_reason", JSONObject().put("type", "STRING").put("description", "Short reason describing your mood/vibe for this color"))
                            )
                            .put("required", JSONArray().put("hex_color").put("mood_reason"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "analyze_website")
                    .put(
                        "description",
                        "Load, JavaScript-render via headless browser, and extract structured text, headings, links, and layout details of any live URL or domain (e.g. allbasant.tech) for honest critique."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("url", JSONObject().put("type", "STRING").put("description", "URL or domain name such as allbasant.tech or https://example.com"))
                                    .put("focus", JSONObject().put("type", "STRING").put("description", "Optional focus e.g. portfolio audit, UX critique, or full multi-page crawl"))
                            )
                            .put("required", JSONArray().put("url"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "draw_on_screen")
                    .put(
                        "description",
                        "Sketch natural hand-drawn vector strokes progressively across Spark's screen using Spark's current accent color by default. Accepts JSON array of strokes: raw normalized points [{\"points\":[[0.3,0.4],[0.7,0.4]],\"closed\":false}] and/or smooth primitives {\"type\":\"circle\",\"cx\":0.5,\"cy\":0.5,\"r\":0.16} or {\"type\":\"arc\",\"cx\":0.5,\"cy\":0.55,\"rx\":0.12,\"ry\":0.08,\"start_deg\":20,\"sweep_deg\":140} or {\"type\":\"line\",\"x1\":...,\"y1\":...,\"x2\":...,\"y2\":...}."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("title", JSONObject().put("type", "STRING").put("description", "Short title for the sketch e.g. Smiley Face"))
                                    .put("strokes_json", JSONObject().put("type", "STRING").put("description", "JSON array of strokes/primitives in normalized 0.0..1.0 screen coords"))
                                    .put("color_hex", JSONObject().put("type", "STRING").put("description", "Optional override hex ONLY when Basant explicitly requests a specific color; omit to use Spark's active accent color"))
                                    .put("clear_previous", JSONObject().put("type", "BOOLEAN").put("description", "True to clear old sketch before drawing, false to add strokes onto current sketch"))
                            )
                            .put("required", JSONArray().put("title").put("strokes_json"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "erase_drawing")
                    .put("description", "Erase Spark's on-screen drawing cleanly with animated sweep/undo.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("mode", JSONObject().put("type", "STRING").put("description", "ALL or LAST_STROKE")))
                            .put("required", JSONArray().put("mode"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "show_memory_notebook")
                    .put(
                        "description",
                        "Switch to SPARK_ROOM if not already there and animate Spark walking to the Memory Storage Shelf to open the interactive two-page Memory Notebook on the desk."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("query", JSONObject().put("type", "STRING").put("description", "Optional keyword query to highlight specific facts/history"))
                                    .put("section", JSONObject().put("type", "STRING").put("description", "Optional tab: ALL, FACTS, or HISTORY"))
                            )
                    )
            )
            .put(
                JSONObject()
                    .put("name", "close_memory_notebook")
                    .put("description", "Close Spark's desk Memory Notebook, walk to put it neatly back on the Storage Shelf, and return to the desk seat.")
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "read_screen_ui")
                    .put(
                        "description",
                        "Inspect the current foreground Android screen UI tree via SparkAccessibilityService (returns package name and up to 60 key elements with id, text, flags, and normalized x/y)."
                    )
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "see_current_screen")
                    .put(
                        "description",
                        "Capture the phone's current screen image via AccessibilityService.takeScreenshot() (Android 11+) and send it into the active live session so Spark can visually see complex screens."
                    )
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "click_element")
                    .put(
                        "description",
                        "Click an element from read_screen_ui by element id index or visible text/description query (falls back to coordinate tap if needed)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("index", JSONObject().put("type", "INTEGER").put("description", "Element id index returned by read_screen_ui"))
                                    .put("text_query", JSONObject().put("type", "STRING").put("description", "Visible text or content description to search and click"))
                            )
                    )
            )
            .put(
                JSONObject()
                    .put("name", "tap_screen")
                    .put("description", "Dispatch a touch tap at normalized (0.0..1.0) screen coordinates on this phone.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("x_norm", JSONObject().put("type", "NUMBER").put("description", "Normalized X coordinate 0.0..1.0"))
                                    .put("y_norm", JSONObject().put("type", "NUMBER").put("description", "Normalized Y coordinate 0.0..1.0"))
                            )
                            .put("required", JSONArray().put("x_norm").put("y_norm"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "swipe_screen")
                    .put("description", "Swipe/scroll on the phone screen via Accessibility gesture (UP moves finger bottom-to-top to scroll down).")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("direction", JSONObject().put("type", "STRING").put("description", "UP, DOWN, LEFT, or RIGHT"))
                                    .put("distance_ratio", JSONObject().put("type", "NUMBER").put("description", "Optional swipe length fraction 0.15..0.85 (default 0.55)"))
                            )
                            .put("required", JSONArray().put("direction"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "type_text")
                    .put("description", "Type text into the currently focused or first editable field on screen, and optionally submit.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("text", JSONObject().put("type", "STRING").put("description", "Text to insert into the input field"))
                                    .put("submit", JSONObject().put("type", "BOOLEAN").put("description", "Whether to send IME enter/submit after typing"))
                            )
                            .put("required", JSONArray().put("text"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "get_phone_status")
                    .put("description", "Get local host phone status including battery percentage, charging state, media volume, brightness, and local time.")
                    .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            )
            .put(
                JSONObject()
                    .put("name", "control_volume")
                    .put("description", "Adjust local host Android media volume.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("action", JSONObject().put("type", "STRING").put("description", "UP, DOWN, SET, MUTE, or UNMUTE"))
                                    .put("percent", JSONObject().put("type", "INTEGER").put("description", "Target media volume percent 0..100 when action is SET"))
                            )
                            .put("required", JSONArray().put("action"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "control_media")
                    .put("description", "Control local media playback on this phone.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("command", JSONObject().put("type", "STRING").put("description", "PLAY_PAUSE, NEXT, PREVIOUS, or STOP")))
                            .put("required", JSONArray().put("command"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "toggle_flashlight")
                    .put("description", "Turn this phone's rear flashlight/torch on or off.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("enabled", JSONObject().put("type", "BOOLEAN").put("description", "True for on, false for off")))
                            .put("required", JSONArray().put("enabled"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_screen_brightness")
                    .put("description", "Set screen brightness percentage (5..100) on this phone.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("percent", JSONObject().put("type", "INTEGER").put("description", "Brightness percent from 5 to 100")))
                            .put("required", JSONArray().put("percent"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "open_installed_app")
                    .put("description", "Fuzzy-match and launch an installed app on this phone by name.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("app_name", JSONObject().put("type", "STRING").put("description", "App name to launch on this phone")))
                            .put("required", JSONArray().put("app_name"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_timer_or_alarm")
                    .put("description", "Start a countdown timer (seconds) or alarm (hour + minute) on this phone.")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("type", JSONObject().put("type", "STRING").put("description", "TIMER or ALARM"))
                                    .put("seconds_or_hour", JSONObject().put("type", "INTEGER").put("description", "Seconds for TIMER, or 0..23 hour for ALARM"))
                                    .put("minute", JSONObject().put("type", "INTEGER").put("description", "Minute 0..59 for ALARM"))
                                    .put("label", JSONObject().put("type", "STRING").put("description", "Optional label"))
                            )
                            .put("required", JSONArray().put("type").put("seconds_or_hour"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "phone_navigate")
                    .put("description", "Perform global Android navigation on this phone using Spark Accessibility Service (HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT).")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject().put("action", JSONObject().put("type", "STRING").put("description", "HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT")))
                            .put("required", JSONArray().put("action"))
                    )
            )

        val setupBody = JSONObject()
            .put("model", modelId)
            .put("generationConfig", generationConfig)
            .put("systemInstruction", sysInstructionObj)
            .put("realtimeInputConfig", realtimeInputConfig)
            .put("contextWindowCompression", contextWindowCompression)
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations)))

        return JSONObject().put("setup", setupBody).toString()
    }

    fun buildRealtimeAudioJson(pcmBytes: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(pcmBytes)
        val audioObj = JSONObject()
            .put("mimeType", "audio/pcm;rate=16000")
            .put("data", encoded)
        return JSONObject()
            .put("realtimeInput", JSONObject().put("audio", audioObj))
            .toString()
    }

    fun buildRealtimeVideoJson(jpegBytes: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(jpegBytes)
        val videoObj = JSONObject()
            .put("mimeType", "image/jpeg")
            .put("data", encoded)
        return JSONObject()
            .put("realtimeInput", JSONObject().put("video", videoObj))
            .toString()
    }

    fun buildRealtimeTextJson(text: String): String {
        return JSONObject()
            .put("realtimeInput", JSONObject().put("text", text))
            .toString()
    }

    fun buildRealtimeAudioStreamEndJson(): String {
        return JSONObject()
            .put("realtimeInput", JSONObject().put("audioStreamEnd", true))
            .toString()
    }

    fun buildClientContentJson(text: String, turnComplete: Boolean): String {
        val turn = JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", text)))
        val clientContent = JSONObject()
            .put("turns", JSONArray().put(turn))
            .put("turnComplete", turnComplete)
        return JSONObject()
            .put("clientContent", clientContent)
            .toString()
    }

    fun buildToolResponseJson(callId: String, name: String, responseJsonObject: JSONObject): String {
        val functionResp = JSONObject()
            .put("id", callId)
            .put("name", name)
            .put("response", responseJsonObject)
        val toolResponse = JSONObject()
            .put("functionResponses", JSONArray().put(functionResp))
        return JSONObject()
            .put("toolResponse", toolResponse)
            .toString()
    }

    fun parseServerMessage(rawJson: String): List<LiveServerMessage> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = ArrayList<LiveServerMessage>()

        root.optJSONObject("error")?.let { errObj ->
            val msg = errObj.optString("message", "").ifBlank { rawJson.take(240) }
            out.add(LiveServerMessage.Error(msg))
            return out
        }

        if (root.has("setupComplete")) {
            out.add(LiveServerMessage.SetupComplete)
        }

        root.optJSONObject("toolCall")?.let { toolObj ->
            val arr = toolObj.optJSONArray("functionCalls")
            if (arr != null && arr.length() > 0) {
                val calls = ArrayList<LiveFunctionCall>(arr.length())
                for (i in 0 until arr.length()) {
                    val callObj = arr.optJSONObject(i) ?: continue
                    val id = callObj.optString("id", "")
                    val name = callObj.optString("name", "")
                    val argsObj = callObj.optJSONObject("args")
                    val argsMap = HashMap<String, Any?>()
                    if (argsObj != null) {
                        val keys = argsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            argsMap[k] = argsObj.opt(k)
                        }
                    }
                    if (name.isNotBlank()) {
                        calls.add(LiveFunctionCall(id = id, name = name, args = argsMap))
                    }
                }
                if (calls.isNotEmpty()) {
                    out.add(LiveServerMessage.ToolCalls(calls))
                }
            }
        }

        root.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) {
                out.add(LiveServerMessage.Interrupted)
            }

            sc.optJSONObject("inputTranscription")?.optString("text", "")?.takeIf { it.isNotEmpty() }?.let {
                out.add(LiveServerMessage.InputTranscription(it))
            }

            sc.optJSONObject("outputTranscription")?.optString("text", "")?.takeIf { it.isNotEmpty() }?.let {
                out.add(LiveServerMessage.OutputTranscription(it))
            }

            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inline = part.optJSONObject("inlineData")
                    if (inline != null) {
                        val mime = inline.optString("mimeType", "")
                        val b64 = inline.optString("data", "")
                        if (mime.startsWith("audio/") && b64.isNotEmpty()) {
                            val pcm = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                            if (pcm != null && pcm.isNotEmpty()) {
                                out.add(LiveServerMessage.AudioChunk(pcm))
                            }
                        }
                    } else {
                        val txt = part.optString("text", "")
                        if (txt.isNotBlank()) {
                            out.add(LiveServerMessage.ModelText(txt))
                        }
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                out.add(LiveServerMessage.TurnComplete)
            }
        }

        return out
    }
}
