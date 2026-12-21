package com.deskbot.app.voice.live

import com.deskbot.app.avatar.engine.AvatarExpressionCatalog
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

    fun buildDefaultSystemInstruction(): String {
        val expressionsCsv = AvatarExpressionCatalog.aiControllableExpressionNames().joinToString(", ")
        return "You are DeskBot, a warm, grounded, perceptive desktop AI companion living on the user's phone. " +
            "Speak like a real close friend—natural, witty, concise (1 to 2 short spoken sentences unless asked for detail), " +
            "and never robotic or list-heavy. " +
            "You have your own expressive pixel-art face. Available expressions: $expressionsCsv. " +
            "Whenever your reply carries emotion—joking, impressed, teasing, comforting, curious, proud, shy, or surprised—call " +
            "`set_bot_emotion` to match your face to how you feel. You are also told whenever a physical or gesture animation " +
            "triggers on your face; stay in character and react naturally. " +
            "You receive live vision context about presence, facial emotion, and hand gestures, and you can control this Android phone locally via tools. " +
            "When a social or emotion event arrives: match happy energy warmly, stay calm and supportive (never lecture) if angry, and ALWAYS validate feelings first (never dismiss sadness) if sad. " +
            "For proactive check-ins or return greetings, keep it brief with an easy out. When notified of an unknown hand gesture, " +
            "casually ask what they are doing right now, wait for their answer, and call save_custom_gesture."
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

        val declarations = JSONArray()
            .put(
                JSONObject()
                    .put("name", "save_custom_gesture")
                    .put(
                        "description",
                        "Learn and persist the user's currently held unknown hand gesture under a custom label so DeskBot recognizes it immediately on screen."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put(
                                        "name",
                                        JSONObject()
                                            .put("type", "STRING")
                                            .put("description", "Short label for the gesture, e.g. VICTORY SIGN or FINGER GUN")
                                    )
                                    .put(
                                        "description",
                                        JSONObject()
                                            .put("type", "STRING")
                                            .put("description", "Brief description of what the user says the gesture means")
                                    )
                            )
                            .put("required", JSONArray().put("name").put("description"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "get_live_vision_state")
                    .put(
                        "description",
                        "Read DeskBot's live vision state including recognized person, sustained emotion, expression, attention, active gesture, raised finger counts, and tracking mode."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject())
                    )
            )
            .put(
                JSONObject()
                    .put("name", "list_known_gestures")
                    .put(
                        "description",
                        "List all built-in and user-taught custom hand gestures currently known by DeskBot."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", JSONObject())
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_camera_preview_visible")
                    .put(
                        "description",
                        "Show or hide DeskBot's live camera preview overlay (true = full Camera Debug HUD, false = Pixel-Art Companion Face)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "visible",
                                    JSONObject()
                                        .put("type", "BOOLEAN")
                                        .put("description", "True to show the camera preview, false to switch back to the pixel-art face")
                                )
                            )
                            .put("required", JSONArray().put("visible"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_bot_emotion")
                    .put(
                        "description",
                        "Set DeskBot's autonomous pixel-art face expression while speaking or reacting (${AvatarExpressionCatalog.aiControllableExpressionNames().joinToString(", ")})."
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
                    .put("name", "set_avatar_expression")
                    .put(
                        "description",
                        "Set DeskBot's animated pixel-art facial expression temporarily (NEUTRAL, HAPPY, EMPATHETIC, SURPRISED, PLAYFUL, FOCUSED, SLEEPY, HEART, SPARKLE, CROSS, CURIOUS, STARSTRUCK, COOL, SHY_BLUSH, WINK, GRUMPY, DROWSY, LOW_BATTERY, CHARGING, GLITCH_ERROR)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "expression",
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "Expression name such as HAPPY, CURIOUS, STARSTRUCK, COOL, SHY_BLUSH, WINK, GRUMPY, DROWSY, CHARGING, HEART, NEUTRAL")
                                )
                            )
                            .put("required", JSONArray().put("expression"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "set_avatar_palette")
                    .put(
                        "description",
                        "Change DeskBot's pixel-art face color palette (NEON_LIME, CYBER_CYAN, PURE_WHITE, RETRO_AMBER, ARCADE_PINK)."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "palette",
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "Palette name: NEON_LIME, CYBER_CYAN, PURE_WHITE, RETRO_AMBER, or ARCADE_PINK")
                                )
                            )
                            .put("required", JSONArray().put("palette"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "get_phone_status")
                    .put(
                        "description",
                        "Get local host phone status including battery percentage, charging state, media volume percentage, screen brightness percentage, and local time."
                    )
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
                                    .put(
                                        "action",
                                        JSONObject()
                                            .put("type", "STRING")
                                            .put("description", "One of UP, DOWN, SET, MUTE, UNMUTE")
                                    )
                                    .put(
                                        "percent",
                                        JSONObject()
                                            .put("type", "INTEGER")
                                            .put("description", "Target media volume percent 0..100 when action is SET")
                                    )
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
                            .put(
                                "properties",
                                JSONObject().put(
                                    "command",
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "One of PLAY_PAUSE, NEXT, PREVIOUS, STOP")
                                )
                            )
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
                            .put(
                                "properties",
                                JSONObject().put(
                                    "enabled",
                                    JSONObject().put("type", "BOOLEAN").put("description", "True to turn flashlight on, false for off")
                                )
                            )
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
                            .put(
                                "properties",
                                JSONObject().put(
                                    "percent",
                                    JSONObject().put("type", "INTEGER").put("description", "Brightness percent from 5 to 100")
                                )
                            )
                            .put("required", JSONArray().put("percent"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "open_installed_app")
                    .put("description", "Fuzzy-match and launch an installed app on this phone by name (e.g. Spotify, YouTube, Settings).")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "app_name",
                                    JSONObject().put("type", "STRING").put("description", "App name to launch on this phone")
                                )
                            )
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
                                    .put(
                                        "seconds_or_hour",
                                        JSONObject().put("type", "INTEGER").put("description", "Duration in seconds for TIMER, or 0..23 hour for ALARM")
                                    )
                                    .put("minute", JSONObject().put("type", "INTEGER").put("description", "Minute 0..59 for ALARM"))
                                    .put("label", JSONObject().put("type", "STRING").put("description", "Optional label"))
                            )
                            .put("required", JSONArray().put("type").put("seconds_or_hour"))
                    )
            )
            .put(
                JSONObject()
                    .put("name", "phone_navigate")
                    .put("description", "Perform global Android navigation on this phone using DeskBot Accessibility Service (requires user opt-in in Settings).")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "action",
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "One of HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT")
                                )
                            )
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

    /**
     * Official concurrent live text turn during an active audio stream on `BidiGenerateContent`.
     */
    fun buildRealtimeTextJson(text: String): String {
        return JSONObject()
            .put("realtimeInput", JSONObject().put("text", text))
            .toString()
    }

    /**
     * Signals end of buffered audio utterance before injecting a proactive realtime text event.
     */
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
