package com.deskbot.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.deskbot.app.AppContainer
import com.deskbot.app.avatar.AvatarState
import com.deskbot.app.avatar.engine.AvatarExpressionSpec
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.sfx.RetroSoundEffectPlayer
import com.deskbot.app.avatar.studio.CustomPixelPackRepository
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.core.config.ApiKeyVerifier
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.AssistantVoice
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.BatteryStatusMonitor
import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.core.config.LiveVoiceModel
import com.deskbot.app.core.config.PermissionStatus
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.core.config.SocialProactivityMode
import com.deskbot.app.devicecontrol.HostPhoneControlGateway
import com.deskbot.app.devicecontrol.PhoneActionToast
import com.deskbot.app.hardware.PanTiltCommand
import com.deskbot.app.hardware.RobotActuatorController
import com.deskbot.app.social.SocialCompanionEngine
import com.deskbot.app.social.SocialStateSnapshot
import com.deskbot.app.vision.VisionPipeline
import com.deskbot.app.vision.VisionPipelineState
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.recognition.FaceEnrollmentState
import com.deskbot.app.vision.recognition.FaceProfile
import com.deskbot.app.vision.recognition.FaceProfileRepository
import com.deskbot.app.vision.recognition.FaceRecognitionTracker
import com.deskbot.app.voice.VoiceAssistantEngine
import com.deskbot.app.voice.VoiceEvent
import com.deskbot.app.voice.VoiceGesturePromptBridge
import com.deskbot.app.voice.VoiceLiveSnapshot
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DeskBotRoute {
    HUD,
    SETTINGS,
    STUDIO,
    FACES_GUIDE
}

data class DeskBotUiState(
    val route: DeskBotRoute = DeskBotRoute.HUD,
    val settings: AppSettings = AppSettings(),
    val visionResult: VisionResult = VisionResult(),
    val pipelineState: VisionPipelineState = VisionPipelineState.Idle,
    val permissions: PermissionStatus = PermissionStatus(),
    val apiKeyDraft: String = "",
    val apiKeyStatus: ApiKeyStatus = ApiKeyStatus.Idle,
    val enrolledFaces: List<FaceProfile> = emptyList(),
    val customGestures: List<CustomGesture> = emptyList(),
    val enrollmentState: FaceEnrollmentState = FaceEnrollmentState(),
    val unknownGesturePrompt: GestureEvent.UnknownGestureHeld? = null,
    val voiceState: VoiceState = VoiceState.OFFLINE,
    val voiceLive: VoiceLiveSnapshot = VoiceLiveSnapshot(),
    val showVoiceMissingKeyBanner: Boolean = false,
    val socialState: SocialStateSnapshot = SocialStateSnapshot(),
    val phoneActionToast: PhoneActionToast? = null,
    val avatarState: AvatarState = AvatarState(),
    val avatarResolved: AvatarResolvedState = AvatarResolvedState(),
    val customPixelPack: CustomPixelPack = CustomPixelPack()
)

private data class Phase5AvatarSlice(
    val avatarState: AvatarState = AvatarState(),
    val avatarResolved: AvatarResolvedState = AvatarResolvedState(),
    val customPack: CustomPixelPack = CustomPixelPack()
)

private data class Phase3UiSlice(
    val enrolledFaces: List<FaceProfile> = emptyList(),
    val customGestures: List<CustomGesture> = emptyList(),
    val enrollmentState: FaceEnrollmentState = FaceEnrollmentState(),
    val unknownGesturePrompt: GestureEvent.UnknownGestureHeld? = null
)

private data class Phase4VoiceSlice(
    val voiceState: VoiceState = VoiceState.OFFLINE,
    val voiceLive: VoiceLiveSnapshot = VoiceLiveSnapshot(),
    val showMissingKeyBanner: Boolean = false,
    val socialState: SocialStateSnapshot = SocialStateSnapshot(),
    val phoneActionToast: PhoneActionToast? = null
)

class DeskBotViewModel(
    private val settingsRepository: SettingsRepository,
    private val apiKeyVerifier: ApiKeyVerifier,
    private val visionPipeline: VisionPipeline,
    private val voiceEngine: VoiceAssistantEngine,
    private val socialCompanionEngine: SocialCompanionEngine,
    private val phoneControlGateway: HostPhoneControlGateway,
    val windowBrightnessOverride: StateFlow<Float?>,
    private val avatarController: DeskBotAvatarController,
    private val customPixelPackRepository: CustomPixelPackRepository,
    private val actuatorController: RobotActuatorController,
    private val faceProfileRepository: FaceProfileRepository,
    private val faceRecognitionTracker: FaceRecognitionTracker,
    private val customGestureRepository: CustomGestureRepository,
    private val voiceGestureBridge: VoiceGesturePromptBridge,
    private val batteryStatusMonitor: BatteryStatusMonitor,
    private val retroSfxPlayer: RetroSoundEffectPlayer
) : ViewModel() {

    private val _route = MutableStateFlow(DeskBotRoute.HUD)
    private val _permissions = MutableStateFlow(PermissionStatus())
    private val _apiKeyDraft = MutableStateFlow(settingsRepository.getGeminiApiKey())
    private val _apiKeyStatus = MutableStateFlow<ApiKeyStatus>(ApiKeyStatus.Idle)
    private val _unknownGesturePrompt = MutableStateFlow<GestureEvent.UnknownGestureHeld?>(null)
    private val _showVoiceMissingKeyBanner = MutableStateFlow(false)
    private val _phoneActionToast = MutableStateFlow<PhoneActionToast?>(null)

    private var unknownPromptDismissJob: Job? = null
    private var enrollmentAckJob: Job? = null
    private var phoneToastDismissJob: Job? = null
    private var pendingVoiceStartAfterMicGrant = false

    private val coreFlow = combine(
        _route,
        settingsRepository.settings,
        visionPipeline.results,
        visionPipeline.pipelineState,
        _permissions
    ) { route, settings, vision, pipelineState, permissions ->
        DeskBotUiState(
            route = route,
            settings = settings,
            visionResult = vision,
            pipelineState = pipelineState,
            permissions = permissions
        )
    }

    private val phase3Flow = combine(
        faceProfileRepository.profiles,
        customGestureRepository.gestures,
        faceRecognitionTracker.enrollmentState,
        _unknownGesturePrompt
    ) { faces, gestures, enrollment, unknownPrompt ->
        Phase3UiSlice(
            enrolledFaces = faces,
            customGestures = gestures,
            enrollmentState = enrollment,
            unknownGesturePrompt = unknownPrompt
        )
    }

    private val phase4VoiceFlow = combine(
        voiceEngine.state,
        voiceEngine.liveSnapshot,
        _showVoiceMissingKeyBanner,
        socialCompanionEngine.state,
        _phoneActionToast
    ) { vState, vLive, missingKey, social, actionToast ->
        Phase4VoiceSlice(
            voiceState = vState,
            voiceLive = vLive,
            showMissingKeyBanner = missingKey,
            socialState = social,
            phoneActionToast = actionToast
        )
    }

    private val phase5AvatarFlow = combine(
        avatarController.avatarState,
        avatarController.resolvedState,
        customPixelPackRepository.pack
    ) { avState, resolved, pack ->
        Phase5AvatarSlice(avState, resolved, pack)
    }

    val uiState: StateFlow<DeskBotUiState> = combine(
        combine(
            coreFlow,
            _apiKeyDraft,
            _apiKeyStatus,
            phase3Flow,
            phase4VoiceFlow
        ) { base, draft, keyStatus, phase3, voice ->
            base.copy(
                apiKeyDraft = draft,
                apiKeyStatus = keyStatus,
                enrolledFaces = phase3.enrolledFaces,
                customGestures = phase3.customGestures,
                enrollmentState = phase3.enrollmentState,
                unknownGesturePrompt = phase3.unknownGesturePrompt,
                voiceState = voice.voiceState,
                voiceLive = voice.voiceLive,
                showVoiceMissingKeyBanner = voice.showMissingKeyBanner,
                socialState = voice.socialState,
                phoneActionToast = voice.phoneActionToast
            )
        },
        phase5AvatarFlow
    ) { partial, avatarSlice ->
        partial.copy(
            avatarState = avatarSlice.avatarState,
            avatarResolved = avatarSlice.avatarResolved,
            customPixelPack = avatarSlice.customPack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DeskBotUiState(
            settings = settingsRepository.settings.value,
            apiKeyDraft = settingsRepository.getGeminiApiKey(),
            enrolledFaces = faceProfileRepository.profiles.value,
            customGestures = customGestureRepository.gestures.value,
            customPixelPack = customPixelPackRepository.pack.value
        )
    )

    init {
        // Forward normalized tracking error into Hardware actuator & update live Phase 5.2 center-locked avatar
        viewModelScope.launch {
            combine(
                visionPipeline.results,
                socialCompanionEngine.state,
                voiceEngine.state,
                voiceEngine.liveSnapshot,
                settingsRepository.settings.map { it.followFaceOnScreen to it.allowAiEmotionControl }.distinctUntilChanged()
            ) { result, social, vState, vLive, avatarFlags ->
                Quint(result, social, vState, vLive, avatarFlags)
            }.collect { (result, social, vState, vLive, avatarFlags) ->
                val (followFace, allowAiEmotions) = avatarFlags
                val telemetry = result.telemetry
                if (telemetry.hasActiveTarget) {
                    avatarController.updateGazeTarget(
                        if (followFace) telemetry.offsetX else 0f,
                        if (followFace) telemetry.offsetY else 0f
                    )
                    actuatorController.sendPanTilt(
                        PanTiltCommand(
                            panError = telemetry.offsetX,
                            tiltError = telemetry.offsetY
                        )
                    )
                } else {
                    avatarController.updateGazeTarget(0f, 0f)
                }
                avatarController.updateSensorSnapshot(
                    visionResult = result,
                    socialState = social,
                    voiceState = vState,
                    voiceLive = vLive,
                    followFace = followFace,
                    allowAiEmotions = allowAiEmotions
                )
            }
        }

        // Trigger directional Finger-Gun "Bang!" animation + optional ducked 8-bit zap SFX
        viewModelScope.launch {
            voiceGestureBridge.fingerGunShots.collect { shot ->
                avatarController.triggerFingerGunShot(shot.hand)
                if (settingsRepository.settings.value.playRetroReactionSfx) {
                    retroSfxPlayer.playZapShortCircuit(
                        isAssistantSpeaking = voiceEngine.state.value == VoiceState.SPEAKING
                    )
                }
            }
        }

        // Track battery percentage & Type-C plug-in celebration events
        viewModelScope.launch {
            batteryStatusMonitor.status.collect { batt ->
                avatarController.updateBatteryStatus(batt.levelPercent, batt.isCharging)
            }
        }
        viewModelScope.launch {
            batteryStatusMonitor.chargingConnectedEvents.collect {
                avatarController.triggerChargingCelebration()
            }
        }

        // Observe UnknownGestureHeld prompts via the Phase 3 -> Phase 4 Voice bridge
        viewModelScope.launch {
            voiceGestureBridge.unknownGesturePrompts.collect { event ->
                avatarController.triggerUnknownGesturePrompt()
                _unknownGesturePrompt.value = event
                unknownPromptDismissJob?.cancel()
                unknownPromptDismissJob = launch {
                    delay(7_500L)
                    if (_unknownGesturePrompt.value == event) {
                        _unknownGesturePrompt.value = null
                    }
                }
            }
        }

        // Auto-clear completed face enrollment banner after brief visual confirmation
        viewModelScope.launch {
            faceRecognitionTracker.enrollmentState.collect { enroll ->
                enrollmentAckJob?.cancel()
                if (!enroll.isActive && enroll.capturedSamples >= enroll.requiredSamples && enroll.targetName.isNotEmpty()) {
                    enrollmentAckJob = launch {
                        delay(2_200L)
                        faceRecognitionTracker.cancelEnrollment()
                    }
                }
            }
        }

        // Transparent 2.5s HUD feedback toast for local host-phone control actions -> trigger COOL 3s avatar reaction
        viewModelScope.launch {
            phoneControlGateway.actionToasts.collect { toast ->
                avatarController.triggerCoolFeedback()
                _phoneActionToast.value = toast
                phoneToastDismissJob?.cancel()
                phoneToastDismissJob = launch {
                    delay(2_500L)
                    if (_phoneActionToast.value == toast) {
                        _phoneActionToast.value = null
                    }
                }
            }
        }

        // Voice events: custom gesture learned -> COOL (3s), error -> GLITCH_ERROR (2.5s)
        viewModelScope.launch {
            voiceEngine.events.collect { evt ->
                when (evt) {
                    is VoiceEvent.GestureLabelLearned -> avatarController.triggerCoolFeedback()
                    is VoiceEvent.Error -> avatarController.triggerGlitchError()
                    else -> Unit
                }
            }
        }
    }

    fun navigateTo(route: DeskBotRoute) {
        _route.value = route
    }

    fun refreshPermissions(context: Context) {
        val cam = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val controlPerms = phoneControlGateway.refreshPermissions()
        _permissions.value = PermissionStatus(
            cameraGranted = cam,
            microphoneGranted = mic,
            accessibilityEnabled = controlPerms.accessibilityEnabled,
            writeSettingsGranted = controlPerms.writeSettingsGranted
        )
        voiceEngine.verifyAudioHardwareReadiness(mic)

        if (mic && pendingVoiceStartAfterMicGrant) {
            pendingVoiceStartAfterMicGrant = false
            viewModelScope.launch {
                voiceEngine.startSession()
            }
        }
    }

    fun bindVision(lifecycleOwner: LifecycleOwner) {
        val lens = settingsRepository.settings.value.preferredCameraLens
        visionPipeline.bind(lifecycleOwner, lens)
    }

    fun updatePreviewSurface(previewView: PreviewView?) {
        visionPipeline.updatePreviewSurface(previewView)
    }

    fun toggleCameraLens() {
        val nextLens: CameraLens = visionPipeline.switchCamera()
        settingsRepository.setPreferredCameraLens(nextLens)
    }

    fun cycleDisplayMode() {
        val next = settingsRepository.settings.value.displayMode.next()
        settingsRepository.setDisplayMode(next)
    }

    fun setDisplayMode(mode: DisplayMode) {
        settingsRepository.setDisplayMode(mode)
    }

    fun setAvatarPalette(palette: AvatarPalette) {
        settingsRepository.setAvatarPalette(palette)
    }

    fun setRetroPixelGridEffect(enabled: Boolean) {
        settingsRepository.setRetroPixelGridEffect(enabled)
    }

    fun setFollowFaceOnScreen(enabled: Boolean) {
        settingsRepository.setFollowFaceOnScreen(enabled)
    }

    fun setAllowAiEmotionControl(enabled: Boolean) {
        settingsRepository.setAllowAiEmotionControl(enabled)
    }

    fun setPlayRetroReactionSfx(enabled: Boolean) {
        settingsRepository.setPlayRetroReactionSfx(enabled)
    }

    fun previewExpressionForGuide(spec: AvatarExpressionSpec) {
        avatarController.triggerGuidePreview(spec, durationMs = 3_000L)
    }

    fun togglePreviewVisibility() {
        cycleDisplayMode()
    }

    fun setShowCameraOverlay(enabled: Boolean) {
        settingsRepository.setShowCameraOverlay(enabled)
    }

    fun stepAvatarAnimationFrame(nowMs: Long) {
        avatarController.stepAnimationFrame(nowMs)
    }

    fun saveCustomPixelPack(pack: CustomPixelPack) {
        customPixelPackRepository.savePack(pack)
    }

    fun resetCustomPixelPack() {
        customPixelPackRepository.resetToDefault()
    }

    fun setStudioPreviewExpression(expression: AvatarFaceExpression?) {
        avatarController.setStudioPreviewExpression(expression)
    }

    fun setShowMotorTelemetry(enabled: Boolean) {
        settingsRepository.setShowMotorTelemetry(enabled)
    }

    fun setShowFaceContours(enabled: Boolean) {
        settingsRepository.setShowFaceContours(enabled)
    }

    fun setEnableHandTracking(enabled: Boolean) {
        settingsRepository.setEnableHandTracking(enabled)
        visionPipeline.setHandTrackingEnabled(enabled)
    }

    fun setGloveAssistedHandTracking(enabled: Boolean) {
        settingsRepository.setGloveAssistedHandTracking(enabled)
        visionPipeline.setGloveAssistedHandTracking(enabled)
    }

    fun onToggleLiveVoice(requestMicPermission: () -> Unit) {
        val currentState = voiceEngine.state.value
        if (currentState != VoiceState.OFFLINE && currentState != VoiceState.ERROR) {
            pendingVoiceStartAfterMicGrant = false
            viewModelScope.launch {
                voiceEngine.stopSession()
            }
            return
        }

        _showVoiceMissingKeyBanner.value = false
        voiceEngine.clearError()

        if (!settingsRepository.settings.value.hasGeminiApiKey) {
            _showVoiceMissingKeyBanner.value = true
            return
        }

        if (!_permissions.value.microphoneGranted) {
            pendingVoiceStartAfterMicGrant = true
            requestMicPermission()
            return
        }

        viewModelScope.launch {
            voiceEngine.startSession()
        }
    }

    fun toggleVoiceMute() {
        voiceEngine.toggleMute()
    }

    fun dismissVoiceBanner() {
        _showVoiceMissingKeyBanner.value = false
        voiceEngine.clearError()
    }

    fun setLiveModel(model: LiveVoiceModel) {
        settingsRepository.setLiveModel(model)
    }

    fun setAssistantVoice(voice: AssistantVoice) {
        settingsRepository.setAssistantVoice(voice)
    }

    fun setStreamCameraToVoiceAi(enabled: Boolean) {
        settingsRepository.setStreamCameraToVoiceAi(enabled)
    }

    fun setAskOutLoudOnUnknownGestures(enabled: Boolean) {
        settingsRepository.setAskOutLoudOnUnknownGestures(enabled)
    }

    fun setAutoReactToKnownGestures(enabled: Boolean) {
        settingsRepository.setAutoReactToKnownGestures(enabled)
    }

    fun setShowLiveVoiceCaptions(enabled: Boolean) {
        settingsRepository.setShowLiveVoiceCaptions(enabled)
    }

    fun setCompanionProactivity(mode: SocialProactivityMode) {
        settingsRepository.setCompanionProactivity(mode)
    }

    fun setReactToAbsenceAndSuddenAppearance(enabled: Boolean) {
        settingsRepository.setReactToAbsenceAndSuddenAppearance(enabled)
    }

    fun setEmpatheticEmotionCheckIns(enabled: Boolean) {
        settingsRepository.setEmpatheticEmotionCheckIns(enabled)
    }

    fun setEnableLocalPhoneControl(enabled: Boolean) {
        settingsRepository.setEnableLocalPhoneControl(enabled)
    }

    fun startFaceEnrollment(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        faceRecognitionTracker.startEnrollment(trimmed)
        _route.value = DeskBotRoute.HUD
    }

    fun cancelFaceEnrollment() {
        enrollmentAckJob?.cancel()
        faceRecognitionTracker.cancelEnrollment()
    }

    fun deleteFaceProfile(id: String) {
        faceProfileRepository.deleteProfile(id)
    }

    fun saveCustomGesture(name: String, signature: GestureFeatureVector) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        customGestureRepository.saveGesture(trimmed, signature)
        dismissUnknownGesturePrompt()
    }

    fun renameCustomGesture(id: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        customGestureRepository.renameGesture(id, trimmed)
    }

    fun deleteCustomGesture(id: String) {
        customGestureRepository.deleteGesture(id)
    }

    fun dismissUnknownGesturePrompt() {
        unknownPromptDismissJob?.cancel()
        _unknownGesturePrompt.value = null
    }

    fun onApiKeyDraftChanged(newDraft: String) {
        _apiKeyDraft.value = newDraft
        if (_apiKeyStatus.value !is ApiKeyStatus.Idle) {
            _apiKeyStatus.value = ApiKeyStatus.Idle
        }
    }

    fun saveGeminiApiKey() {
        settingsRepository.setGeminiApiKey(_apiKeyDraft.value)
        if (_apiKeyDraft.value.trim().isNotEmpty()) {
            _showVoiceMissingKeyBanner.value = false
        }
    }

    fun clearGeminiApiKey() {
        _apiKeyDraft.value = ""
        settingsRepository.clearGeminiApiKey()
        _apiKeyStatus.value = ApiKeyStatus.Idle
    }

    fun testGeminiApiKey() {
        val keyToTest = _apiKeyDraft.value.trim()
        settingsRepository.setGeminiApiKey(keyToTest)
        if (keyToTest.isNotEmpty()) {
            _showVoiceMissingKeyBanner.value = false
        }
        _apiKeyStatus.value = ApiKeyStatus.Testing
        viewModelScope.launch {
            _apiKeyStatus.value = apiKeyVerifier.verify(keyToTest)
        }
    }

    override fun onCleared() {
        super.onCleared()
        retroSfxPlayer.release()
        voiceEngine.release()
        visionPipeline.release()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DeskBotViewModel(
                settingsRepository = container.settingsRepository,
                apiKeyVerifier = container.apiKeyVerifier,
                visionPipeline = container.visionPipeline,
                voiceEngine = container.voiceEngine,
                socialCompanionEngine = container.socialCompanionEngine,
                phoneControlGateway = container.localPhoneController,
                windowBrightnessOverride = container.windowBrightnessOverride,
                avatarController = container.deskBotAvatarController,
                customPixelPackRepository = container.customPixelPackRepository,
                actuatorController = container.actuatorController,
                faceProfileRepository = container.faceProfileRepository,
                faceRecognitionTracker = container.faceRecognitionTracker,
                customGestureRepository = container.customGestureRepository,
                voiceGestureBridge = container.voiceGesturePromptBridge,
                batteryStatusMonitor = container.batteryStatusMonitor,
                retroSfxPlayer = container.retroSfxPlayer
            ) as T
        }
    }

    private data class Quint<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )
}
