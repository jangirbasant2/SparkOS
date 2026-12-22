package com.deskbot.app.voice.bridge

import com.deskbot.app.avatar.draw.EraseDrawingMode
import com.deskbot.app.avatar.draw.SparkDrawingEngine
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.ComposedFaceSpec
import com.deskbot.app.avatar.room.NotebookSection
import com.deskbot.app.avatar.room.RoomActivityKind
import com.deskbot.app.avatar.room.RoomLocationTarget
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.devicecontrol.HostPhoneControlGateway
import com.deskbot.app.web.WebLinkAnalyzer
import kotlinx.coroutines.runBlocking
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.gestures.BuiltInGesture
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.voice.VoiceEvent
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import org.json.JSONArray
import org.json.JSONObject

/**
 * Thread-safe cache holding the latest [GestureEvent.UnknownGestureHeld] pose so
 * Gemini Live can call `save_custom_gesture` after asking the user what it means.
 */
class PendingUnknownGestureCache(
    private val expiryMs: Long = DEFAULT_EXPIRY_MS
) {
    data class CachedPose(
        val signature: GestureFeatureVector,
        val handCount: Int,
        val capturedAtMs: Long
    )

    private val lock = Any()
    private var cached: CachedPose? = null

    fun cache(event: GestureEvent.UnknownGestureHeld, nowMs: Long) {
        synchronized(lock) {
            cached = CachedPose(
                signature = event.signature,
                handCount = event.handCount,
                capturedAtMs = nowMs
            )
        }
    }

    fun hasActivePending(nowMs: Long): Boolean {
        synchronized(lock) {
            val current = cached ?: return false
            if (nowMs - current.capturedAtMs > expiryMs) {
                cached = null
                return false
            }
            return true
        }
    }

    fun consume(nowMs: Long): CachedPose? {
        synchronized(lock) {
            val current = cached ?: return null
            cached = null
            return if (nowMs - current.capturedAtMs <= expiryMs) current else null
        }
    }

    fun clear() {
        synchronized(lock) {
            cached = null
        }
    }

    companion object {
        const val DEFAULT_EXPIRY_MS = 60_000L
    }
}

/**
 * Pure Kotlin executor mapping Gemini Live `toolCall` invocations to local Spark capabilities
 * (composable pixel face, long-term memory, vision state, host phone/screen control, overlay minimize/maximize)
 * and generating exact `toolResponse` JSON payloads.
 */
class VoiceToolHandler(
    private val customGestureRepository: CustomGestureRepository,
    private val pendingGestureCache: PendingUnknownGestureCache,
    private val visionStateProvider: () -> VisionResult,
    private val onSetPreviewVisible: (Boolean) -> Unit,
    private val phoneControlGateway: HostPhoneControlGateway? = null,
    private val isPhoneControlEnabled: () -> Boolean = { true },
    private val avatarStateProvider: () -> AvatarResolvedState = { AvatarResolvedState() },
    private val onSetAiEmotion: (String, Float?) -> Boolean = { _, _ -> false },
    private val onComposeFace: (ComposedFaceSpec, Float?) -> Boolean = { _, _ -> false },
    private val onSetAvatarExpression: (String) -> Boolean = { false },
    private val onSetAvatarPalette: (String) -> Boolean = { false },
    private val memoryManager: SparkMemoryManager? = null,
    private val onStartFreshSession: () -> Unit = {},
    private val onPushLiveScreenFrame: (ByteArray) -> Boolean = { false },
    private val onMinimizeSpark: () -> Boolean = { false },
    private val onMaximizeSpark: () -> Boolean = { false },
    private val onSetDisplayMode: (DisplayMode) -> Unit = { mode -> onSetPreviewVisible(mode == DisplayMode.CAMERA_DEBUG) },
    private val onShowMemoryNotebook: (String, NotebookSection) -> Boolean = { _, _ -> false },
    private val onCloseMemoryNotebook: () -> Boolean = { false },
    private val isInSparkRoomProvider: () -> Boolean = { false },
    private val currentDisplayModeProvider: () -> DisplayMode = { DisplayMode.AVATAR },
    private val onRoomMoveTo: (RoomLocationTarget, Float?, Float?) -> Pair<Float, Float>? = { _, _, _ -> null },
    private val onRoomPerformActivity: (RoomActivityKind, Float?) -> Boolean = { _, _ -> false },
    private val isAutonomousColorAllowed: () -> Boolean = { true },
    private val activeAccentThemeProvider: () -> ResolvedAccentTheme = { ResolvedAccentTheme() },
    private val onSetSparkColor: (ResolvedAccentTheme) -> Boolean = { false },
    private val drawingEngine: SparkDrawingEngine? = null,
    private val webLinkAnalyzer: WebLinkAnalyzer? = null,
    private val onWebAnalyzeStatus: (String?) -> Unit = {},
    private val onVoiceEvent: (VoiceEvent) -> Unit = {}
) {
    data class ToolExecutionResult(
        val toolResponseJson: String,
        val learnedGestureName: String? = null
    )

    fun execute(call: LiveFunctionCall, nowMs: Long): ToolExecutionResult {
        if (call.name == "analyze_website") {
            return runBlocking { executeAsync(call, nowMs) }
        }
        return executeSync(call, nowMs)
    }

    suspend fun executeAsync(call: LiveFunctionCall, nowMs: Long): ToolExecutionResult {
        if (call.name == "analyze_website") {
            val responseObj = handleAnalyzeWebsite(call)
            return ToolExecutionResult(
                toolResponseJson = GeminiLiveProtocol.buildToolResponseJson(
                    callId = call.id,
                    name = call.name,
                    responseJsonObject = responseObj
                )
            )
        }
        return executeSync(call, nowMs)
    }

    private fun executeSync(call: LiveFunctionCall, nowMs: Long): ToolExecutionResult {
        val responseObj = when (call.name) {
            "compose_face" -> handleComposeFace(call)
            "save_custom_gesture" -> handleSaveCustomGesture(call, nowMs)
            "get_live_vision_state" -> handleGetLiveVisionState()
            "list_known_gestures" -> handleListKnownGestures()
            "set_camera_preview_visible" -> handleSetPreviewVisible(call)
            "set_display_mode" -> handleSetDisplayMode(call)
            "room_move_to" -> handleRoomMoveTo(call)
            "room_perform_activity" -> handleRoomPerformActivity(call)
            "set_spark_color" -> handleSetSparkColor(call)
            "draw_on_screen" -> handleDrawOnScreen(call, nowMs)
            "erase_drawing" -> handleEraseDrawing(call, nowMs)
            "show_memory_notebook" -> handleShowMemoryNotebook(call)
            "close_memory_notebook" -> handleCloseMemoryNotebook()
            "set_bot_emotion" -> handleSetBotEmotion(call)
            "set_avatar_expression" -> handleSetAvatarExpression(call)
            "set_avatar_palette" -> handleSetAvatarPalette(call)
            "remember_fact" -> handleRememberFact(call)
            "search_memory" -> handleSearchMemory(call)
            "start_fresh_session" -> handleStartFreshSession()
            "minimize_spark" -> handleMinimizeSpark()
            "maximize_spark" -> handleMaximizeSpark()
            "get_phone_status",
            "control_volume",
            "control_media",
            "toggle_flashlight",
            "set_screen_brightness",
            "open_installed_app",
            "set_timer_or_alarm",
            "phone_navigate",
            "read_screen_ui",
            "see_current_screen",
            "click_element",
            "tap_screen",
            "swipe_screen",
            "type_text" -> executeHostPhoneTool(call)
            else -> JSONObject()
                .put("status", "error")
                .put("message", "Unknown tool: ${call.name}")
        }

        val learnedName = if (call.name == "save_custom_gesture" && responseObj.optString("status") == "saved") {
            responseObj.optString("gesture_name", "").takeIf { it.isNotBlank() }
        } else {
            null
        }

        return ToolExecutionResult(
            toolResponseJson = GeminiLiveProtocol.buildToolResponseJson(
                callId = call.id,
                name = call.name,
                responseJsonObject = responseObj
            ),
            learnedGestureName = learnedName
        )
    }

    private fun handleComposeFace(call: LiveFunctionCall): JSONObject {
        val left = argString(call, "left_eye")
        val right = argString(call, "right_eye")
        val mouth = argString(call, "mouth")
        val effect = argString(call, "effect")
        val durationSec = argFloat(call, "duration_sec")?.coerceIn(1.5f, 10.0f)

        val spec = ComposedFaceSpec.parse(left, right, mouth, effect.takeIf { it.isNotEmpty() })
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Invalid face primitives: left='$left', right='$right', mouth='$mouth', effect='$effect'")

        val applied = onComposeFace(spec, durationSec)
        return if (applied) {
            JSONObject()
                .put("status", "ok")
                .put("left_eye", spec.leftEye.name)
                .put("right_eye", spec.rightEye.name)
                .put("mouth", spec.mouth.name)
                .put("effect", spec.effect.name)
                .put("duration_sec", (durationSec ?: 5.0f).toDouble())
        } else {
            JSONObject()
                .put("status", "error")
                .put("message", "AI emotion control is disabled in Settings.")
        }
    }

    private fun handleRememberFact(call: LiveFunctionCall): JSONObject {
        val mgr = memoryManager
            ?: return JSONObject().put("status", "error").put("message", "SparkMemoryManager unavailable.")
        val category = argString(call, "category").ifBlank { "GENERAL" }
        val fact = argString(call, "fact")
        if (fact.isEmpty()) {
            return JSONObject().put("status", "error").put("message", "Fact text cannot be empty.")
        }
        val saved = mgr.rememberFact(category, fact)
            ?: return JSONObject().put("status", "error").put("message", "Failed saving fact.")
        return JSONObject()
            .put("status", "saved")
            .put("id", saved.id)
            .put("category", saved.category)
            .put("fact", saved.fact)
    }

    private fun handleSearchMemory(call: LiveFunctionCall): JSONObject {
        val mgr = memoryManager
            ?: return JSONObject().put("status", "error").put("message", "SparkMemoryManager unavailable.")
        val query = argString(call, "query")
        val res = mgr.searchMemory(query)
        if (isInSparkRoomProvider()) {
            onShowMemoryNotebook(query, NotebookSection.ALL)
        }
        val factsArr = JSONArray()
        for (f in res.matchingFacts) {
            factsArr.put(JSONObject().put("category", f.category).put("fact", f.fact))
        }
        return JSONObject()
            .put("status", "ok")
            .put("query", res.query)
            .put("facts", factsArr)
            .put("history_excerpts", JSONArray(res.historyExcerpts))
            .put("session_excerpts", JSONArray(res.sessionExcerpts))
    }

    private fun handleStartFreshSession(): JSONObject {
        onStartFreshSession()
        return JSONObject()
            .put("status", "ok")
            .put("mode", "fresh_start")
            .put("message", "Single-session Fresh Start initiated; permanent memory on disk remains untouched.")
    }

    private fun handleMinimizeSpark(): JSONObject {
        val ok = onMinimizeSpark()
        return if (ok) {
            JSONObject().put("status", "ok").put("minimized", true)
        } else {
            JSONObject()
                .put("status", "overlay_permission_required")
                .put("message", "Display Over Other Apps permission is needed to float over other apps. Enable it in Spark Settings -> Phone Control Permissions.")
        }
    }

    private fun handleMaximizeSpark(): JSONObject {
        val ok = onMaximizeSpark()
        return JSONObject().put("status", "ok").put("maximized", ok)
    }

    private fun handleSetDisplayMode(call: LiveFunctionCall): JSONObject {
        val raw = argString(call, "mode")
        val parsed = DisplayMode.fromNameOrAlias(raw)
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Unknown display mode '$raw'. Supported: AVATAR, SPARK_ROOM, AVATAR_PIP, CAMERA_DEBUG.")
        onSetDisplayMode(parsed)
        return JSONObject()
            .put("status", "ok")
            .put("display_mode", parsed.name)
            .put("label", parsed.displayLabel)
    }

    private fun handleShowMemoryNotebook(call: LiveFunctionCall): JSONObject {
        val query = argString(call, "query")
        val section = NotebookSection.fromNameOrAlias(argString(call, "section").takeIf { it.isNotEmpty() })
        val started = onShowMemoryNotebook(query, section)
        val snapshot = memoryManager?.uiSnapshot?.value
        return JSONObject()
            .put("status", if (started) "ok" else "error")
            .put("display_mode", DisplayMode.SPARK_ROOM.name)
            .put("section", section.name)
            .put("query", query)
            .put("fresh_start_blank", snapshot?.isFreshStartActive == true)
            .put("facts_count", snapshot?.facts?.size ?: 0)
    }

    private fun handleRoomMoveTo(call: LiveFunctionCall): JSONObject {
        val rawLoc = argString(call, "location")
        val target = RoomLocationTarget.fromNameOrAlias(rawLoc)
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Unknown room location '$rawLoc'. Supported: DESK, STORAGE_SHELF, WASHROOM, OUTSIDE_DOOR, ROOM_CENTER, WINDOW, CUSTOM.")
        val xNorm = argFloat(call, "x_norm")
        val yNorm = argFloat(call, "y_norm")
        val moved = onRoomMoveTo(target, xNorm, yNorm)
        return if (moved != null) {
            JSONObject()
                .put("status", "ok")
                .put("location", target.name)
                .put("grid_x", moved.first.toDouble())
                .put("grid_y", moved.second.toDouble())
                .put("display_mode", currentDisplayModeProvider().name)
        } else {
            JSONObject().put("status", "error").put("message", "SparkRoomController unavailable.")
        }
    }

    private fun handleRoomPerformActivity(call: LiveFunctionCall): JSONObject {
        val rawAct = argString(call, "activity")
        val kind = RoomActivityKind.fromNameOrAlias(rawAct)
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Unknown room activity '$rawAct'.")
        val dur = argFloat(call, "duration_sec")
        val ok = onRoomPerformActivity(kind, dur)
        return if (ok) {
            JSONObject()
                .put("status", "ok")
                .put("activity", kind.name)
                .put("display_mode", currentDisplayModeProvider().name)
        } else {
            JSONObject().put("status", "error").put("message", "SparkRoomController unavailable.")
        }
    }

    private fun handleSetSparkColor(call: LiveFunctionCall): JSONObject {
        if (!isAutonomousColorAllowed()) {
            return JSONObject()
                .put("status", "disabled")
                .put("message", "Autonomous color changes are disabled in Spark Settings.")
        }
        val rawHex = argString(call, "hex_color")
        val reason = argString(call, "mood_reason").ifBlank { "Mood shift" }
        val resolved = AccentColorUtils.resolveFromHexOrAlias(rawHex, reason)
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Invalid hex color '$rawHex'. Pass a #RRGGBB hex string like #70E4FF.")
        val ok = onSetSparkColor(resolved)
        return JSONObject()
            .put("status", if (ok) "ok" else "error")
            .put("hex_color", resolved.hex)
            .put("mood_reason", resolved.moodReason)
    }

    private suspend fun handleAnalyzeWebsite(call: LiveFunctionCall): JSONObject {
        val url = argString(call, "url")
        val focus = argString(call, "focus")
        if (url.isBlank()) {
            return JSONObject().put("status", "error").put("message", "URL cannot be empty.")
        }
        val analyzer = webLinkAnalyzer
            ?: return JSONObject().put("status", "error").put("message", "WebLinkAnalyzer unavailable.")
        return try {
            val result = analyzer.analyzeUrl(
                rawUrl = url,
                focus = focus,
                onStatus = { status -> onWebAnalyzeStatus(status) }
            )
            result.toPromptJson()
        } finally {
            onWebAnalyzeStatus(null)
        }
    }

    private fun handleDrawOnScreen(call: LiveFunctionCall, nowMs: Long): JSONObject {
        val engine = drawingEngine
            ?: return JSONObject().put("status", "error").put("message", "SparkDrawingEngine unavailable.")
        val title = argString(call, "title").ifBlank { "Spark Sketch" }
        val strokesJson = argString(call, "strokes_json")
        val colorHex = argString(call, "color_hex").takeIf { it.isNotBlank() }
        val clearPrev = argBoolean(call, "clear_previous", defaultValue = true)
        val defaultColor = activeAccentThemeProvider().primaryArgb

        val res = engine.drawFromJson(
            title = title,
            strokesJson = strokesJson,
            colorHex = colorHex,
            defaultAccentArgb = defaultColor,
            clearPrevious = clearPrev,
            nowMs = nowMs
        )
        return res.fold(
            onSuccess = { count ->
                JSONObject()
                    .put("status", "ok")
                    .put("title", title)
                    .put("stroke_count", count)
                    .put("used_accent_color", colorHex ?: activeAccentThemeProvider().hex)
            },
            onFailure = { ex ->
                JSONObject()
                    .put("status", "error")
                    .put("message", ex.message ?: "Failed to parse strokes_json.")
            }
        )
    }

    private fun handleEraseDrawing(call: LiveFunctionCall, nowMs: Long): JSONObject {
        val engine = drawingEngine
            ?: return JSONObject().put("status", "error").put("message", "SparkDrawingEngine unavailable.")
        val mode = EraseDrawingMode.fromNameOrAlias(argString(call, "mode"))
        val remaining = engine.erase(mode, nowMs)
        return JSONObject()
            .put("status", "ok")
            .put("mode", mode.name)
            .put("remaining_strokes", remaining)
    }

    private fun handleCloseMemoryNotebook(): JSONObject {
        val ok = onCloseMemoryNotebook()
        return JSONObject()
            .put("status", if (ok) "ok" else "ignored")
            .put("closed", ok)
    }

    private fun handleSaveCustomGesture(call: LiveFunctionCall, nowMs: Long): JSONObject {
        val rawName = argString(call, "name")
        val description = argString(call, "description")
        if (rawName.isEmpty()) {
            return JSONObject()
                .put("status", "error")
                .put("message", "Gesture name must not be blank.")
        }

        val pending = pendingGestureCache.consume(nowMs)
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "No recently captured unrecognized hand gesture is pending.")

        val saved = customGestureRepository.saveGesture(rawName, pending.signature)
        onVoiceEvent(
            VoiceEvent.GestureLabelLearned(
                gestureId = saved.id,
                meaning = description.ifBlank { saved.name }
            )
        )
        return JSONObject()
            .put("status", "saved")
            .put("gesture_name", saved.name)
            .put("description", description)
            .put("hand_count", pending.handCount)
    }

    private fun handleGetLiveVisionState(): JSONObject {
        val vision = visionStateProvider()
        val t = vision.telemetry
        val avatar = avatarStateProvider()
        val theme = activeAccentThemeProvider()
        val personName = if (t.recognizedFace.isOwnerBasant) "Basant" else t.recognizedFace.displayLabel
        val json = JSONObject()
            .put("tracking_mode", t.trackingMode.hudLabel)
            .put("recognized_user", t.recognizedFace.displayLabel)
            .put("recognized_person", personName)
            .put("owner_is_basant", t.recognizedFace.isOwnerBasant)
            .put("is_known_user", t.recognizedFace.isKnown)
            .put("activity_hint", t.activityHint)
            .put("current_display_mode", currentDisplayModeProvider().name)
            .put("active_spark_color", theme.hex)
            .put("sustained_emotion", t.faceBehavior.sustainedEmotion.name)
            .put("instant_emotion", t.faceBehavior.instantEmotion.name)
            .put("expression", t.faceBehavior.expression.name)
            .put("attention", t.faceBehavior.attention.hudLabel)
            .put("mouth_state", t.faceBehavior.mouthState.name)
            .put("active_gesture", t.activeGesture?.label ?: "NONE")
            .put("finger_gun_aiming", t.fingerGunAimActive)
            .put("hand_count", t.handSummary.handCount)
            .put("left_fingers_raised", t.handSummary.leftRaisedCount)
            .put("right_fingers_raised", t.handSummary.rightRaisedCount)
            .put("total_fingers_raised", t.handSummary.totalRaisedCount)
            .put("fps", t.fps.toDouble())
            .put("current_avatar_expression", avatar.activeSpecId)
            .put("avatar_trigger_reason", avatar.activeReason)
        avatar.composedFace?.let { composed ->
            json.put("composed_face", composed.summaryLabel())
        }
        return json
    }

    private fun handleListKnownGestures(): JSONObject {
        val builtInArr = JSONArray()
        for (g in BuiltInGesture.entries) {
            builtInArr.put(g.displayLabel)
        }
        val customArr = JSONArray()
        for (c in customGestureRepository.gestures.value) {
            customArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("hand_count", c.handCount)
            )
        }
        return JSONObject()
            .put("built_in_gestures", builtInArr)
            .put("custom_gestures", customArr)
    }

    private fun handleSetPreviewVisible(call: LiveFunctionCall): JSONObject {
        val rawVisible = call.args["visible"]
        val visible = when (rawVisible) {
            is Boolean -> rawVisible
            is String -> rawVisible.equals("true", ignoreCase = true)
            else -> true
        }
        onSetPreviewVisible(visible)
        return JSONObject()
            .put("status", "ok")
            .put("camera_preview_visible", visible)
            .put("display_mode", if (visible) "CAMERA_DEBUG" else "AVATAR")
    }

    private fun handleSetBotEmotion(call: LiveFunctionCall): JSONObject {
        val expr = argString(call, "expression")
        val durationSec = argFloat(call, "duration_sec")
        val clamped = (durationSec ?: 4.5f).coerceIn(1.5f, 10.0f)
        val applied = expr.isNotBlank() && onSetAiEmotion(expr, clamped)
        return if (applied) {
            JSONObject()
                .put("status", "ok")
                .put("expression", expr.uppercase())
                .put("duration_sec", clamped.toDouble())
        } else {
            JSONObject()
                .put("status", "error")
                .put("message", "Unknown emotion or AI emotion control is disabled: $expr")
        }
    }

    private fun handleSetAvatarExpression(call: LiveFunctionCall): JSONObject {
        val expr = argString(call, "expression")
        val durationSec = argFloat(call, "duration_sec")
        val applied = expr.isNotBlank() && (onSetAiEmotion(expr, durationSec) || onSetAvatarExpression(expr))
        return if (applied) {
            JSONObject()
                .put("status", "ok")
                .put("expression", expr.uppercase())
        } else {
            JSONObject()
                .put("status", "error")
                .put("message", "Unknown avatar expression: $expr")
        }
    }

    private fun handleSetAvatarPalette(call: LiveFunctionCall): JSONObject {
        val pal = argString(call, "palette")
        val applied = pal.isNotBlank() && onSetAvatarPalette(pal)
        return if (applied) {
            JSONObject()
                .put("status", "ok")
                .put("palette", pal.uppercase())
        } else {
            JSONObject()
                .put("status", "error")
                .put("message", "Unknown avatar palette: $pal")
        }
    }

    private fun executeHostPhoneTool(call: LiveFunctionCall): JSONObject {
        val gateway = phoneControlGateway
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "Host phone control gateway is unavailable.")

        if (!isPhoneControlEnabled()) {
            return JSONObject()
                .put("status", "disabled")
                .put("message", "Local phone control is turned off in Spark Settings.")
        }

        return when (call.name) {
            "get_phone_status" -> gateway.getPhoneStatusJson()
            "control_volume" -> gateway.controlVolumeJson(
                action = argString(call, "action"),
                percent = argInt(call, "percent")
            )
            "control_media" -> gateway.controlMediaJson(
                command = argString(call, "command")
            )
            "toggle_flashlight" -> gateway.toggleFlashlightJson(
                enabled = argBoolean(call, "enabled", defaultValue = true)
            )
            "set_screen_brightness" -> gateway.setScreenBrightnessJson(
                percent = argInt(call, "percent") ?: 50
            )
            "open_installed_app" -> gateway.openInstalledAppJson(
                appName = argString(call, "app_name")
            )
            "set_timer_or_alarm" -> gateway.setTimerOrAlarmJson(
                type = argString(call, "type"),
                secondsOrHour = argInt(call, "seconds_or_hour") ?: 60,
                minute = argInt(call, "minute"),
                label = argString(call, "label").takeIf { it.isNotBlank() }
            )
            "phone_navigate" -> gateway.phoneNavigateJson(
                action = argString(call, "action")
            )
            "read_screen_ui" -> gateway.readScreenUiJson()
            "see_current_screen" -> gateway.seeCurrentScreenJson(onPushLiveScreenFrame)
            "click_element" -> gateway.clickElementJson(
                index = argInt(call, "index"),
                textQuery = argString(call, "text_query").takeIf { it.isNotBlank() }
            )
            "tap_screen" -> gateway.tapScreenJson(
                xNorm = argFloat(call, "x_norm") ?: 0.5f,
                yNorm = argFloat(call, "y_norm") ?: 0.5f
            )
            "swipe_screen" -> gateway.swipeScreenJson(
                direction = argString(call, "direction"),
                distanceRatio = argFloat(call, "distance_ratio")
            )
            "type_text" -> gateway.typeTextJson(
                text = argString(call, "text"),
                submit = call.args["submit"]?.let { argBoolean(call, "submit", defaultValue = false) }
            )
            else -> JSONObject().put("status", "error").put("message", "Unsupported phone tool")
        }
    }

    private fun argString(call: LiveFunctionCall, key: String): String {
        return (call.args[key] as? String)?.trim().orEmpty()
    }

    private fun argInt(call: LiveFunctionCall, key: String): Int? {
        return when (val v = call.args[key]) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        }
    }

    private fun argFloat(call: LiveFunctionCall, key: String): Float? {
        return when (val v = call.args[key]) {
            is Number -> v.toFloat()
            is String -> v.toFloatOrNull()
            else -> null
        }
    }

    private fun argBoolean(call: LiveFunctionCall, key: String, defaultValue: Boolean): Boolean {
        return when (val v = call.args[key]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            is Number -> v.toInt() != 0
            else -> defaultValue
        }
    }
}
