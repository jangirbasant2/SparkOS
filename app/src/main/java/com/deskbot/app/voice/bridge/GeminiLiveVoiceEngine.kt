package com.deskbot.app.voice.bridge

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.deskbot.app.avatar.draw.SparkDrawingEngine
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.ComposedFaceSpec
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.room.SparkRoomController
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.devicecontrol.HostPhoneControlGateway
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.social.SocialCompanionEngine
import com.deskbot.app.vision.TrackingMode
import com.deskbot.app.vision.VisionPipeline
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.FingerGunTarget
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.voice.VoiceAssistantEngine
import com.deskbot.app.voice.VoiceEvent
import com.deskbot.app.voice.VoiceGesturePromptBridge
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import com.deskbot.app.voice.audio.DuplexAudioEngine
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.GeminiLiveWebSocketClient
import com.deskbot.app.voice.live.LiveServerMessage
import com.deskbot.app.web.WebAnalysisResult
import com.deskbot.app.web.WebLinkAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Coordinates the Gemini Live WebSocket client, low-latency duplex audio engine,
 * 0.5 FPS camera JPEG stream, [SocialCompanionEngine], proactive UnknownGestureHeld
 * voice prompt loop, and local phone/vision tool calling off CameraX threads.
 */
class GeminiLiveVoiceEngine(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val visionPipeline: VisionPipeline,
    private val customGestureRepository: CustomGestureRepository,
    val gesturePromptBridge: VoiceGesturePromptBridge,
    private val socialCompanionEngine: SocialCompanionEngine = SocialCompanionEngine(),
    private val phoneControlGateway: HostPhoneControlGateway? = null,
    private val avatarController: DeskBotAvatarController? = null,
    private val memoryManager: SparkMemoryManager? = null,
    private val roomController: SparkRoomController? = null,
    private val drawingEngine: SparkDrawingEngine? = null,
    private val webLinkAnalyzer: WebLinkAnalyzer? = null,
    private val onWebAnalyzeStatus: (String?) -> Unit = {},
    private val onMinimizeRequested: () -> Boolean = { false },
    private val onMaximizeRequested: () -> Boolean = { false },
    private val webSocketClient: GeminiLiveWebSocketClient = GeminiLiveWebSocketClient(),
    private val audioEngine: DuplexAudioEngine = DuplexAudioEngine(context)
) : VoiceAssistantEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val pendingGestureCache = PendingUnknownGestureCache()
    private val toolHandler = VoiceToolHandler(
        customGestureRepository = customGestureRepository,
        pendingGestureCache = pendingGestureCache,
        visionStateProvider = { visionPipeline.results.value },
        onSetPreviewVisible = { visible -> settingsRepository.setShowCameraOverlay(visible) },
        phoneControlGateway = phoneControlGateway,
        isPhoneControlEnabled = { settingsRepository.settings.value.enableLocalPhoneControl },
        avatarStateProvider = { avatarController?.resolvedState?.value ?: com.deskbot.app.avatar.engine.AvatarResolvedState() },
        onSetAiEmotion = { rawExpr, durationSec ->
            if (!settingsRepository.settings.value.allowAiEmotionControl) {
                false
            } else {
                val parsed = AvatarFaceExpression.fromNameOrAlias(rawExpr)
                if (parsed != null) {
                    val ms = ((durationSec ?: 4.5f) * 1000f).toLong()
                    avatarController?.triggerAiEmotion(parsed, durationMs = ms, fromExplicitToolCall = true)
                    true
                } else {
                    false
                }
            }
        },
        onComposeFace = { spec, durationSec ->
            if (!settingsRepository.settings.value.allowAiEmotionControl) {
                false
            } else {
                val ms = ((durationSec ?: 5.0f) * 1000f).toLong()
                avatarController?.triggerComposedFace(spec, durationMs = ms, fromExplicitToolCall = true)
                true
            }
        },
        onSetAvatarExpression = { rawExpr ->
            val parsed = AvatarFaceExpression.fromNameOrAlias(rawExpr)
            if (parsed != null) {
                avatarController?.setVoiceExpressionOverride(parsed)
                true
            } else {
                false
            }
        },
        onSetAvatarPalette = { rawPalette ->
            val parsed = AvatarPalette.fromNameOrAlias(rawPalette)
            if (parsed != null) {
                settingsRepository.setAvatarPalette(parsed)
                true
            } else {
                false
            }
        },
        memoryManager = memoryManager,
        onStartFreshSession = {
            scope.launch {
                delay(320L)
                startSession(freshStart = true)
            }
        },
        onPushLiveScreenFrame = { jpegBytes ->
            webSocketClient.isReady() && webSocketClient.sendVideoFrame(jpegBytes)
        },
        onMinimizeSpark = onMinimizeRequested,
        onMaximizeSpark = onMaximizeRequested,
        onSetDisplayMode = { mode -> settingsRepository.setDisplayMode(mode) },
        onShowMemoryNotebook = { query, section ->
            if (settingsRepository.settings.value.displayMode != DisplayMode.SPARK_ROOM) {
                settingsRepository.setDisplayMode(DisplayMode.SPARK_ROOM)
            }
            roomController?.openMemoryNotebook(query = query, section = section)
            roomController != null
        },
        onCloseMemoryNotebook = {
            roomController?.closeMemoryNotebook()
            roomController != null
        },
        isInSparkRoomProvider = {
            settingsRepository.settings.value.displayMode == DisplayMode.SPARK_ROOM
        },
        currentDisplayModeProvider = { settingsRepository.settings.value.displayMode },
        onRoomMoveTo = { target, xNorm, yNorm ->
            roomController?.moveToLocation(target, xNorm, yNorm)
        },
        onRoomPerformActivity = { act, dur ->
            val ctrl = roomController ?: return@VoiceToolHandler false
            ctrl.performActivity(act, dur)
            true
        },
        isAutonomousColorAllowed = { settingsRepository.settings.value.allowAutonomousColors },
        activeAccentThemeProvider = { currentResolvedTheme() },
        onSetSparkColor = { resolved ->
            settingsRepository.setCustomAccentColor(resolved.hex, resolved.moodReason)
            true
        },
        drawingEngine = drawingEngine,
        webLinkAnalyzer = webLinkAnalyzer,
        onWebAnalyzeStatus = onWebAnalyzeStatus,
        onVoiceEvent = { evt -> _events.tryEmit(evt) }
    )

    private val _state = MutableStateFlow(VoiceState.OFFLINE)
    override val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _liveSnapshot = MutableStateFlow(VoiceLiveSnapshot())
    override val liveSnapshot: StateFlow<VoiceLiveSnapshot> = _liveSnapshot.asStateFlow()

    private val _events = MutableSharedFlow<VoiceEvent>(extraBufferCapacity = 32)
    override val events: Flow<VoiceEvent> = _events.asSharedFlow()

    private var videoStreamJob: Job? = null
    private var contextSyncJob: Job? = null
    private var captionFadeJob: Job? = null
    private var hasVerifiedAudioHardware = false
    private var loggedResponseAudioForTurn = false

    @Volatile
    private var userVoiceRmsActive = false
    @Volatile
    private var micPauseUntilMs = 0L
    @Volatile
    private var pendingVoiceLatencyStartMs = 0L
    @Volatile
    private var isExecutingToolCall = false

    // Vision sync & animation self-awareness dedup state
    private var lastSyncedIdentity = ""
    private var lastSyncedMode = ""
    private var lastSyncedExpression = ""
    private var lastContextPushMs = 0L
    private var prevMicSampleRms = 0f
    private var lastNotifiedFaceAnimSpec = ""
    private var lastFaceAnimNoticeMs = 0L
    private val knownGestureReactTimestamps = HashMap<String, Long>()
    private val turnUserTranscript = StringBuilder()
    private val turnAssistantTranscript = StringBuilder()

    init {
        // Combine WebSocket state + AudioEngine speaking state into a unified VoiceState
        scope.launch {
            combine(
                webSocketClient.connectionState,
                audioEngine.isSpeakingOutput
            ) { wsState, speaking ->
                when (wsState) {
                    VoiceState.CONNECTING -> VoiceState.CONNECTING
                    VoiceState.ERROR -> VoiceState.ERROR
                    VoiceState.OFFLINE -> VoiceState.OFFLINE
                    VoiceState.LISTENING, VoiceState.SPEAKING -> {
                        if (speaking) VoiceState.SPEAKING else VoiceState.LISTENING
                    }
                }
            }.collect { unified ->
                _state.value = unified
                webSocketClient.markSpeakingState(unified == VoiceState.SPEAKING)
            }
        }

        // Reflect live audio RMS level, mic amplitude, transient "Bang!" spikes & mute flag
        scope.launch {
            combine(
                audioEngine.audioLevel,
                audioEngine.micAudioLevel,
                audioEngine.isMuted
            ) { level, micLevel, muted ->
                Triple(level, micLevel, muted)
            }.collect { (level, micLevel, muted) ->
                if (!muted) {
                    val delta = micLevel - prevMicSampleRms
                    if (delta > 0.22f && micLevel >= 0.40f) {
                        visionPipeline.onMicAudioTransient(delta, micLevel)
                    }
                    prevMicSampleRms = micLevel
                } else {
                    prevMicSampleRms = 0f
                }
                _liveSnapshot.update {
                    it.copy(
                        audioLevel = level,
                        micAudioLevel = micLevel,
                        isMuted = muted
                    )
                }
            }
        }

        // Process incoming Gemini Live server messages
        scope.launch {
            webSocketClient.messages.collect { msg ->
                handleServerMessage(msg)
            }
        }

        // Listen to Phase 3 -> Phase 4 UnknownGestureHeld prompts
        scope.launch {
            gesturePromptBridge.unknownGesturePrompts.collect { event ->
                handleUnknownGestureHeld(event)
            }
        }

        // Listen to Phase 5.2 FingerGunShot events -> dramatic live voice reaction!
        scope.launch {
            gesturePromptBridge.fingerGunShots.collect { shot ->
                handleFingerGunShotVoiceReaction(shot)
            }
        }

        // Animation Self-Awareness (Face -> Gemini) for high-impact face state transitions
        avatarController?.let { controller ->
            scope.launch {
                controller.resolvedState.collect { resolved ->
                    val specId = resolved.activeSpecId
                    val isNotable = specId == "GESTURE_HEART" || specId == "LOW_BATTERY" || specId == "CHARGING"
                    if (isNotable &&
                        specId != lastNotifiedFaceAnimSpec &&
                        webSocketClient.isReady() &&
                        _state.value == VoiceState.LISTENING
                    ) {
                        val nowMs = SystemClock.uptimeMillis()
                        if (nowMs - lastFaceAnimNoticeMs >= FACE_ANIM_NOTICE_COOLDOWN_MS) {
                            lastFaceAnimNoticeMs = nowMs
                            lastNotifiedFaceAnimSpec = specId
                            webSocketClient.sendClientText(
                                "[ANIMATION_EVENT] Your pixel face switched to $specId (${resolved.activeReason}). Stay in character.",
                                turnComplete = false
                            )
                        }
                    } else if (!isNotable) {
                        lastNotifiedFaceAnimSpec = ""
                    }
                }
            }
        }

        // Phase 4.5 continuous SocialCompanionEngine ticker (tracks presence/emotion offline too; only speaks when LIVE)
        Log.i(TAG, "SocialCompanion loop started (proactivity=${settingsRepository.settings.value.companionProactivity}, leaveReact=${settingsRepository.settings.value.reactToAbsenceAndSuddenAppearance})")
        scope.launch {
            while (isActive) {
                delay(SOCIAL_EVAL_INTERVAL_MS)
                tickSocialCompanion()
            }
        }
    }

    override fun verifyAudioHardwareReadiness(hasMicPermission: Boolean) {
        if (hasVerifiedAudioHardware && hasMicPermission) return
        scope.launch {
            val res = audioEngine.probeHardwareReadiness(hasMicPermission)
            if (hasMicPermission && res.audioRecordInitOk && res.audioTrackInitOk) {
                hasVerifiedAudioHardware = true
            }
            _liveSnapshot.update {
                it.copy(
                    audioHardwareReady = res.audioTrackInitOk && (!hasMicPermission || res.audioRecordInitOk),
                    audioHardwareSummary = res.summary
                )
            }
        }
    }

    override suspend fun startSession(freshStart: Boolean) {
        val currentSettings = settingsRepository.settings.value
        val apiKey = settingsRepository.getGeminiApiKey().trim()
        if (apiKey.isEmpty()) {
            val msg = "No Gemini API key configured. Open Settings to add and verify your key."
            _liveSnapshot.update { it.copy(errorMessage = msg) }
            _events.tryEmit(VoiceEvent.Error(msg))
            return
        }

        stopSession()
        val memoryContextBlock = memoryManager?.startSession(freshStart = freshStart).orEmpty()
        val sysInstruction = GeminiLiveProtocol.buildDefaultSystemInstruction(memoryContextBlock)

        _liveSnapshot.update {
            it.copy(
                errorMessage = null,
                userCaption = "",
                assistantCaption = "",
                isFreshStartSession = freshStart,
                isWaitingForGestureAnswer = false
            )
        }

        val audioStarted = audioEngine.start(
            onCapturedPcmChunk = { pcmBytes ->
                val nowMs = SystemClock.uptimeMillis()
                if (webSocketClient.isReady() && nowMs >= micPauseUntilMs) {
                    webSocketClient.sendAudioChunk(pcmBytes)
                }
            },
            onAudioError = { errMsg ->
                _liveSnapshot.update { it.copy(errorMessage = errMsg) }
                _events.tryEmit(VoiceEvent.Error(errMsg))
                scope.launch { stopSession() }
            },
            onUserSpeechStateChanged = { speaking ->
                userVoiceRmsActive = speaking
                val nowMs = SystemClock.uptimeMillis()
                if (speaking) {
                    socialCompanionEngine.recordUserSpoke(nowMs)
                } else if (webSocketClient.isReady() && _state.value == VoiceState.LISTENING) {
                    pendingVoiceLatencyStartMs = nowMs
                }
            }
        )
        if (!audioStarted) {
            memoryManager?.endSession()
            return
        }

        visionPipeline.setVoiceSnapshotEnabled(
            currentSettings.cameraSensorEnabled &&
                (currentSettings.streamCameraToVoiceAi || currentSettings.askOutLoudOnUnknownGestures)
        )

        webSocketClient.connect(
            apiKey = apiKey,
            modelId = currentSettings.liveModel.modelId,
            voiceName = currentSettings.assistantVoice.voiceName,
            systemInstruction = sysInstruction,
            onError = { errMsg ->
                _liveSnapshot.update { it.copy(errorMessage = errMsg) }
                _events.tryEmit(VoiceEvent.Error(errMsg))
            }
        )

        startVideoStreamLoop()
        startVisionContextSyncLoop()
    }

    override suspend fun stopSession() {
        flushBufferedMemoryTurns()
        memoryManager?.endSession()
        videoStreamJob?.cancel()
        contextSyncJob?.cancel()
        videoStreamJob = null
        contextSyncJob = null
        visionPipeline.setVoiceSnapshotEnabled(false)
        pendingGestureCache.clear()
        webSocketClient.disconnect()
        audioEngine.stop()
        _liveSnapshot.update {
            it.copy(
                isWaitingForGestureAnswer = false,
                isFreshStartSession = false,
                audioLevel = 0f
            )
        }
        Log.i(TAG, "Gemini Live session stopped")
    }

    override fun setMuted(muted: Boolean) {
        audioEngine.setMuted(muted)
    }

    override fun toggleMute(): Boolean {
        val next = !audioEngine.isMuted.value
        audioEngine.setMuted(next)
        return next
    }

    override fun clearError() {
        webSocketClient.clearErrorState()
        _liveSnapshot.update { it.copy(errorMessage = null) }
    }

    override fun release() {
        visionPipeline.setVoiceSnapshotEnabled(false)
        webSocketClient.disconnect()
        audioEngine.release()
        scope.cancel()
    }

    private fun startVideoStreamLoop() {
        videoStreamJob?.cancel()
        videoStreamJob = scope.launch {
            while (isActive) {
                delay(VIDEO_STREAM_INTERVAL_MS)
                val settings = settingsRepository.settings.value
                visionPipeline.setVoiceSnapshotEnabled(
                    settings.cameraSensorEnabled &&
                        (settings.streamCameraToVoiceAi || settings.askOutLoudOnUnknownGestures)
                )
                if (settings.cameraSensorEnabled && settings.streamCameraToVoiceAi && webSocketClient.isReady()) {
                    val jpeg = visionPipeline.captureLatestJpegSnapshot(maxDimension = 512, quality = 65)
                    if (jpeg != null) {
                        webSocketClient.sendVideoFrame(jpeg)
                    }
                }
            }
        }
    }

    private fun startVisionContextSyncLoop() {
        contextSyncJob?.cancel()
        contextSyncJob = scope.launch {
            while (isActive) {
                delay(CONTEXT_POLL_INTERVAL_MS)
                if (!webSocketClient.isReady()) continue
                val settings = settingsRepository.settings.value
                val vision = visionPipeline.results.value
                val t = vision.telemetry
                val nowMs = SystemClock.uptimeMillis()

                // 1. Auto-react to known gestures only when toggle is ON + 10s cooldown per label
                val activeGesture = t.activeGesture
                if (settings.autoReactToKnownGestures &&
                    activeGesture != null &&
                    _state.value == VoiceState.LISTENING &&
                    !pendingGestureCache.hasActivePending(nowMs)
                ) {
                    val lastReact = knownGestureReactTimestamps[activeGesture.label] ?: 0L
                    if (nowMs - lastReact >= KNOWN_GESTURE_REACT_COOLDOWN_MS) {
                        knownGestureReactTimestamps[activeGesture.label] = nowMs
                        lastContextPushMs = nowMs
                        pendingVoiceLatencyStartMs = nowMs
                        micPauseUntilMs = nowMs + PROACTIVE_MIC_PAUSE_MS
                        webSocketClient.sendAudioStreamEnd()
                        webSocketClient.sendRealtimeText(
                            "[VISION_EVENT] The user is showing gesture '${activeGesture.label}' (${t.recognizedFace.displayLabel}, ${t.faceBehavior.sustainedEmotion.name}). Acknowledge naturally in one short friendly phrase."
                        )
                        continue
                    }
                }

                // 2. Silent context updates on major transitions without spamming spoken output
                val identity = t.recognizedFace.displayLabel
                val personName = if (t.recognizedFace.isOwnerBasant) "Basant" else identity
                val mode = t.trackingMode.hudLabel
                val expr = t.faceBehavior.sustainedEmotion.name
                val activityHint = t.activityHint
                val majorChange = identity != lastSyncedIdentity || mode != lastSyncedMode || (activityHint != "NONE")
                val minorChangeElapsed = (expr != lastSyncedExpression) && (nowMs - lastContextPushMs >= SILENT_CONTEXT_MIN_INTERVAL_MS)
                val periodicRefresh = (nowMs - lastContextPushMs >= SILENT_CONTEXT_REFRESH_MS) && t.trackingMode != TrackingMode.SEARCHING

                if (majorChange || minorChangeElapsed || periodicRefresh) {
                    lastSyncedIdentity = identity
                    lastSyncedMode = mode
                    lastSyncedExpression = expr
                    lastContextPushMs = nowMs
                    val themeHex = currentResolvedTheme().hex
                    val silentSummary = "[VISION_CONTEXT] mode=$mode recognized_person=$personName owner_basant=${t.recognizedFace.isOwnerBasant} emotion=$expr instant=${t.faceBehavior.instantEmotion.name} attn=${t.faceBehavior.attention.hudLabel} gesture=${activeGesture?.label ?: "NONE"} fingers=${t.handSummary.totalRaisedCount} activity_hint=$activityHint mirror_in_room=${settings.mirrorUserActivitiesInRoom} view=${settings.displayMode.name} active_color=$themeHex"
                    webSocketClient.sendClientText(silentSummary, turnComplete = false)
                }
            }
        }
    }

    private fun handleUnknownGestureHeld(event: GestureEvent.UnknownGestureHeld) {
        val settings = settingsRepository.settings.value
        if (!settings.askOutLoudOnUnknownGestures) return
        if (_state.value != VoiceState.LISTENING) return
        if (!webSocketClient.isReady()) return

        val nowMs = SystemClock.uptimeMillis()
        if (pendingGestureCache.hasActivePending(nowMs)) return

        pendingGestureCache.cache(event, nowMs)
        _liveSnapshot.update { it.copy(isWaitingForGestureAnswer = true) }

        scope.launch {
            visionPipeline.requestImmediateVoiceSnapshot()
            delay(120L)
            val freshJpeg = visionPipeline.captureLatestJpegSnapshot(maxDimension = 512, quality = 70)
            if (freshJpeg != null) {
                webSocketClient.sendVideoFrame(freshJpeg)
            }
            val prompt = "[SYSTEM_EVENT] The user has been holding an unrecognized ${event.handCount}-hand gesture steady for 1.5 seconds. Ask them out loud right now in one short friendly sentence what they are doing or what this gesture means. Once they tell you what it is, call the save_custom_gesture tool to remember it."
            val dispatchNowMs = SystemClock.uptimeMillis()
            pendingVoiceLatencyStartMs = dispatchNowMs
            micPauseUntilMs = dispatchNowMs + PROACTIVE_MIC_PAUSE_MS
            webSocketClient.sendAudioStreamEnd()
            webSocketClient.sendRealtimeText(prompt)
            Log.i(TAG, "Triggered proactive voice question for UnknownGestureHeld (${event.handCount}H)")
        }
    }

    private fun handleFingerGunShotVoiceReaction(shot: GestureEvent.FingerGunShot) {
        if (!webSocketClient.isReady() || _state.value != VoiceState.LISTENING) return
        val handLabel = shot.hand.name
        val eyeSide = when (shot.hand) {
            FingerGunTarget.LEFT -> "LEFT"
            FingerGunTarget.RIGHT -> "RIGHT"
            FingerGunTarget.BOTH -> "BOTH"
        }
        val exampleQuote = when (shot.hand) {
            FingerGunTarget.LEFT -> "Ow! Hey, watch the left eye!"
            FingerGunTarget.RIGHT -> "Ow! Hey, watch the right eye!"
            FingerGunTarget.BOTH -> "Whoa—both eyes?! System rebooting!"
        }
        val prompt = "[SYSTEM EVENT: The user just playfully shot you with a finger gun using their $handLabel hand, " +
            "short-circuiting your $eyeSide eye on screen! React out loud right now in 1 short playful dramatic sentence—" +
            "e.g. \"$exampleQuote\"—while your eye sparks.]"
        val nowMs = SystemClock.uptimeMillis()
        pendingVoiceLatencyStartMs = nowMs
        micPauseUntilMs = nowMs + PROACTIVE_MIC_PAUSE_MS
        webSocketClient.sendAudioStreamEnd()
        webSocketClient.sendRealtimeText(prompt)
        Log.i(TAG, "Triggered Gemini Live shot reaction hand=$handLabel -> screenEye=$eyeSide")
    }

    private fun tickSocialCompanion() {
        val nowMs = SystemClock.uptimeMillis()
        val settings = settingsRepository.settings.value
        val vision = visionPipeline.results.value
        val t = vision.telemetry
        val localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        val eval = socialCompanionEngine.evaluate(
            SocialCompanionEngine.EvaluationInput(
                nowMs = nowMs,
                localHourOfDay = localHour,
                isCameraSensorEnabled = settings.cameraSensorEnabled,
                hasActiveTarget = t.hasActiveTarget && t.trackingMode != TrackingMode.SEARCHING,
                faceScale = t.faceScale,
                targetCenter = vision.primaryFace?.center,
                recognizedUserName = t.recognizedFace.displayLabel,
                mouthState = t.faceBehavior.mouthState,
                instantEmotion = t.faceBehavior.instantEmotion,
                sustainedEmotion = t.faceBehavior.sustainedEmotion,
                isVoiceSessionListening = webSocketClient.isReady() && _state.value == VoiceState.LISTENING,
                isAssistantSpeaking = _state.value == VoiceState.SPEAKING,
                isUserVoiceActive = userVoiceRmsActive,
                isToolOrGestureFlowBusy = isExecutingToolCall || pendingGestureCache.hasActivePending(nowMs),
                proactivityMode = settings.companionProactivity,
                reactToAbsenceAndSuddenAppearance = settings.reactToAbsenceAndSuddenAppearance,
                empatheticEmotionCheckIns = settings.empatheticEmotionCheckIns
            )
        )

        val trigger = eval.trigger ?: return
        if (webSocketClient.isReady() && _state.value == VoiceState.LISTENING) {
            micPauseUntilMs = nowMs + PROACTIVE_MIC_PAUSE_MS
            pendingVoiceLatencyStartMs = nowMs
            webSocketClient.sendAudioStreamEnd()
            webSocketClient.sendRealtimeText(trigger.prompt)
            Log.i(TAG, "Dispatched proactive realtimeInput.text trigger=${trigger.eventType}")
        }
    }

    private fun currentResolvedTheme(): ResolvedAccentTheme {
        val s = settingsRepository.settings.value
        val hex = s.customAccentHex
        return if (!hex.isNullOrBlank()) {
            AccentColorUtils.resolveFromHexOrAlias(hex, s.customAccentReason)
                ?: AccentColorUtils.fromPalette(s.avatarPalette)
        } else {
            AccentColorUtils.fromPalette(s.avatarPalette)
        }
    }

    /**
     * Analyzes a user-pasted or shared URL and injects the rendered content into the active
     * Gemini Live session so Spark delivers an honest spoken audit.
     */
    suspend fun analyzeAndShareWebsite(rawUrl: String, focus: String = "full critique"): WebAnalysisResult? {
        val analyzer = webLinkAnalyzer ?: return null
        return try {
            val res = analyzer.analyzeUrl(
                rawUrl = rawUrl,
                focus = focus,
                onStatus = onWebAnalyzeStatus
            )
            if (webSocketClient.isReady()) {
                val payload = res.toPromptJson().toString()
                val prompt = "[USER_SHARED_WEBSITE] Basant just sent link '${res.finalUrl}'. Extracted site content JSON: $payload\n" +
                    "Give Basant your honest, constructive British critique right now based on what you actually see on the site."
                val nowMs = SystemClock.uptimeMillis()
                pendingVoiceLatencyStartMs = nowMs
                micPauseUntilMs = nowMs + PROACTIVE_MIC_PAUSE_MS
                webSocketClient.sendAudioStreamEnd()
                webSocketClient.sendRealtimeText(prompt)
            }
            res
        } finally {
            onWebAnalyzeStatus(null)
        }
    }

    private fun handleServerMessage(msg: LiveServerMessage) {
        when (msg) {
            is LiveServerMessage.SetupComplete -> {
                loggedResponseAudioForTurn = false
                micPauseUntilMs = 0L
                pendingVoiceLatencyStartMs = 0L
                socialCompanionEngine.recordAssistantOrToolActivity(SystemClock.uptimeMillis())
                _liveSnapshot.update { it.copy(errorMessage = null) }
            }
            is LiveServerMessage.AudioChunk -> {
                micPauseUntilMs = 0L
                val startMs = pendingVoiceLatencyStartMs
                if (startMs > 0L) {
                    val lat = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(1L)
                    pendingVoiceLatencyStartMs = 0L
                    _liveSnapshot.update { it.copy(voiceLatencyMs = lat) }
                    Log.i(TAG, "WS_RECV: audio bytes=${msg.pcmBytes.size} (voiceLatencyMs=${lat}ms)")
                } else if (!loggedResponseAudioForTurn) {
                    Log.i(TAG, "WS_RECV: audio bytes=${msg.pcmBytes.size} (turn start)")
                }
                loggedResponseAudioForTurn = true
                audioEngine.enqueuePlaybackAudio(msg.pcmBytes)
            }
            is LiveServerMessage.Interrupted -> {
                loggedResponseAudioForTurn = false
                pendingVoiceLatencyStartMs = 0L
                audioEngine.flushPlayback()
            }
            is LiveServerMessage.InputTranscription -> {
                Log.i(TAG, "User speech: ${msg.text}")
                val nowMs = SystemClock.uptimeMillis()
                synchronized(turnUserTranscript) {
                    if (turnUserTranscript.isNotEmpty()) turnUserTranscript.append(' ')
                    turnUserTranscript.append(msg.text.trim())
                }
                visionPipeline.onVoiceBangTranscript(msg.text)
                socialCompanionEngine.recordUserSpoke(nowMs)
                if (pendingVoiceLatencyStartMs == 0L) {
                    pendingVoiceLatencyStartMs = nowMs
                }
                updateCaption(isUser = true, chunk = msg.text)
                _events.tryEmit(VoiceEvent.TranscriptReceived(msg.text, isFinal = true))
            }
            is LiveServerMessage.OutputTranscription -> {
                Log.i(TAG, "Spark speech: ${msg.text}")
                synchronized(turnAssistantTranscript) {
                    if (turnAssistantTranscript.isNotEmpty()) turnAssistantTranscript.append(' ')
                    turnAssistantTranscript.append(msg.text.trim())
                }
                val controller = avatarController
                if (controller != null && controller.shouldApplyTranscriptSentimentBackup()) {
                    TranscriptSentimentMatcher.match(msg.text)?.let { expr ->
                        controller.triggerAiEmotion(
                            expression = expr,
                            durationMs = 3_800L,
                            fromExplicitToolCall = false
                        )
                    }
                }
                updateCaption(isUser = false, chunk = msg.text)
                _events.tryEmit(VoiceEvent.AssistantResponse(msg.text))
            }
            is LiveServerMessage.ModelText -> {
                if (_liveSnapshot.value.assistantCaption.isBlank()) {
                    updateCaption(isUser = false, chunk = msg.text)
                }
            }
            is LiveServerMessage.ToolCalls -> {
                val nowMs = SystemClock.uptimeMillis()
                scope.launch {
                    isExecutingToolCall = true
                    try {
                        for (call in msg.calls) {
                            val result = toolHandler.executeAsync(call, nowMs)
                            pendingVoiceLatencyStartMs = SystemClock.uptimeMillis()
                            webSocketClient.sendToolResponse(result.toolResponseJson)
                            Log.i(TAG, "Executed Live tool=${call.name} learned=${result.learnedGestureName ?: "-"}")
                            if (call.name == "save_custom_gesture") {
                                _liveSnapshot.update { it.copy(isWaitingForGestureAnswer = false) }
                            }
                        }
                    } finally {
                        isExecutingToolCall = false
                        socialCompanionEngine.recordAssistantOrToolActivity(SystemClock.uptimeMillis())
                    }
                }
            }
            is LiveServerMessage.TurnComplete -> {
                loggedResponseAudioForTurn = false
                flushBufferedMemoryTurns()
                // Keep captions readable briefly, then fade
                scheduleCaptionFade()
            }
            is LiveServerMessage.Error -> {
                _liveSnapshot.update { it.copy(errorMessage = msg.message) }
                _events.tryEmit(VoiceEvent.Error(msg.message))
            }
        }
    }

    private fun flushBufferedMemoryTurns() {
        val mgr = memoryManager ?: return
        val userText = synchronized(turnUserTranscript) {
            turnUserTranscript.toString().trim().also { turnUserTranscript.setLength(0) }
        }
        val assistantText = synchronized(turnAssistantTranscript) {
            turnAssistantTranscript.toString().trim().also { turnAssistantTranscript.setLength(0) }
        }
        if (userText.isNotEmpty()) mgr.recordTurn("user", userText)
        if (assistantText.isNotEmpty()) mgr.recordTurn("assistant", assistantText)
    }

    private fun updateCaption(isUser: Boolean, chunk: String) {
        val clean = chunk.trim()
        if (clean.isEmpty()) return
        _liveSnapshot.update { cur ->
            if (isUser) {
                cur.copy(userCaption = appendTranscript(cur.userCaption, clean), assistantCaption = cur.assistantCaption)
            } else {
                cur.copy(assistantCaption = appendTranscript(cur.assistantCaption, clean))
            }
        }
        scheduleCaptionFade()
    }

    private fun appendTranscript(existing: String, addition: String): String {
        val merged = if (existing.isBlank()) addition else "$existing $addition"
        return if (merged.length > 160) merged.takeLast(160) else merged
    }

    private fun scheduleCaptionFade() {
        captionFadeJob?.cancel()
        captionFadeJob = scope.launch {
            delay(CAPTION_FADE_MS)
            _liveSnapshot.update { it.copy(userCaption = "", assistantCaption = "") }
        }
    }

    companion object {
        private const val TAG = "SparkVoice"
        private const val VIDEO_STREAM_INTERVAL_MS = 2_000L // 0.5 FPS low-data stream
        private const val SOCIAL_EVAL_INTERVAL_MS = 500L
        private const val PROACTIVE_MIC_PAUSE_MS = 350L
        private const val CONTEXT_POLL_INTERVAL_MS = 1_000L
        private const val SILENT_CONTEXT_MIN_INTERVAL_MS = 4_000L
        private const val SILENT_CONTEXT_REFRESH_MS = 8_000L
        private const val KNOWN_GESTURE_REACT_COOLDOWN_MS = 10_000L
        private const val FACE_ANIM_NOTICE_COOLDOWN_MS = 15_000L
        private const val CAPTION_FADE_MS = 6_000L
    }
}
