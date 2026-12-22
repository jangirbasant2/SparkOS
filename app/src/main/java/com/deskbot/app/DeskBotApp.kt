package com.deskbot.app

import android.app.Application
import android.os.SystemClock
import com.deskbot.app.avatar.AvatarController
import com.deskbot.app.avatar.draw.SparkDrawingEngine
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.room.SparkRoomController
import com.deskbot.app.avatar.sfx.RetroSoundEffectPlayer
import com.deskbot.app.avatar.studio.CustomPixelPackRepository
import com.deskbot.app.avatar.studio.JsonCustomPixelPackRepository
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.ApiKeyVerifier
import com.deskbot.app.core.config.BatteryStatusMonitor
import com.deskbot.app.core.config.EncryptedSettingsRepository
import com.deskbot.app.core.config.GeminiApiKeyVerifier
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.web.WebLinkAnalyzer
import com.deskbot.app.devicecontrol.LocalPhoneController
import com.deskbot.app.hardware.RobotActuatorController
import com.deskbot.app.hardware.SimulatedActuatorStub
import com.deskbot.app.memory.AndroidSparkMemoryStorage
import com.deskbot.app.memory.SparkMemoryManager
import com.deskbot.app.overlay.SparkLiveService
import com.deskbot.app.overlay.SparkOverlayController
import com.deskbot.app.smarthome.LocalSmartHomeStub
import com.deskbot.app.smarthome.SmartHomeController
import com.deskbot.app.social.SocialCompanionEngine
import com.deskbot.app.vision.CameraXVisionPipeline
import com.deskbot.app.vision.VisionPipeline
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureRecognizerEngine
import com.deskbot.app.vision.gestures.JsonCustomGestureRepository
import com.deskbot.app.vision.recognition.FaceProfileRepository
import com.deskbot.app.vision.recognition.FaceRecognitionTracker
import com.deskbot.app.vision.recognition.JsonFaceProfileRepository
import com.deskbot.app.voice.SharedVoiceGesturePromptBridge
import com.deskbot.app.voice.VoiceAssistantEngine
import com.deskbot.app.voice.VoiceGesturePromptBridge
import com.deskbot.app.voice.bridge.GeminiLiveVoiceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Lightweight dependency container wiring Spark's active subsystems alongside future-phase stubs.
 */
class AppContainer(application: Application) {
    private val appContext = application.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settingsRepository: SettingsRepository by lazy {
        EncryptedSettingsRepository(application)
    }

    val apiKeyVerifier: ApiKeyVerifier by lazy {
        GeminiApiKeyVerifier()
    }

    val batteryStatusMonitor: BatteryStatusMonitor by lazy {
        BatteryStatusMonitor(application)
    }

    val memoryManager: SparkMemoryManager by lazy {
        SparkMemoryManager(
            storage = AndroidSparkMemoryStorage(application),
            apiKeyProvider = { settingsRepository.getGeminiApiKey() }
        )
    }

    val faceProfileRepository: FaceProfileRepository by lazy {
        JsonFaceProfileRepository(application)
    }

    val faceRecognitionTracker: FaceRecognitionTracker by lazy {
        FaceRecognitionTracker(faceProfileRepository)
    }

    val customGestureRepository: CustomGestureRepository by lazy {
        JsonCustomGestureRepository(application)
    }

    val gestureRecognizerEngine: GestureRecognizerEngine by lazy {
        GestureRecognizerEngine(customGestureRepository)
    }

    val voiceGesturePromptBridge: VoiceGesturePromptBridge by lazy {
        SharedVoiceGesturePromptBridge()
    }

    val socialCompanionEngine: SocialCompanionEngine by lazy {
        SocialCompanionEngine()
    }

    private val _windowBrightnessOverride = MutableStateFlow<Float?>(null)
    val windowBrightnessOverride: StateFlow<Float?> = _windowBrightnessOverride.asStateFlow()

    val localPhoneController: LocalPhoneController by lazy {
        LocalPhoneController(
            context = application,
            onWindowBrightnessUpdate = { fraction ->
                _windowBrightnessOverride.value = fraction
            }
        )
    }

    val visionPipeline: VisionPipeline by lazy {
        CameraXVisionPipeline(
            context = application,
            initialLens = settingsRepository.settings.value.preferredCameraLens,
            initialHandTrackingEnabled = settingsRepository.settings.value.enableHandTracking,
            initialGloveAssistedEnabled = settingsRepository.settings.value.gloveAssistedHandTracking,
            initialCameraSensorEnabled = settingsRepository.settings.value.cameraSensorEnabled,
            faceRecognitionTracker = faceRecognitionTracker,
            gestureRecognizerEngine = gestureRecognizerEngine,
            voiceGestureBridge = voiceGesturePromptBridge
        )
    }

    val deskBotAvatarController: DeskBotAvatarController by lazy { DeskBotAvatarController() }
    val avatarController: AvatarController get() = deskBotAvatarController
    val roomController: SparkRoomController by lazy { SparkRoomController(memoryManager = memoryManager) }
    val drawingEngine: SparkDrawingEngine by lazy { SparkDrawingEngine() }
    val webLinkAnalyzer: WebLinkAnalyzer by lazy { WebLinkAnalyzer(application) }

    private val _webAnalyzeStatus = MutableStateFlow<String?>(null)
    val webAnalyzeStatus: StateFlow<String?> = _webAnalyzeStatus.asStateFlow()

    val retroSfxPlayer: RetroSoundEffectPlayer by lazy { RetroSoundEffectPlayer() }
    val customPixelPackRepository: CustomPixelPackRepository by lazy {
        JsonCustomPixelPackRepository(application)
    }

    private val _isMinimized = MutableStateFlow(false)
    val isMinimized: StateFlow<Boolean> = _isMinimized.asStateFlow()

    private val _windowMinimizeRequests = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    val windowMinimizeRequests: SharedFlow<Boolean> = _windowMinimizeRequests.asSharedFlow()

    val overlayController: SparkOverlayController by lazy {
        SparkOverlayController(
            context = application,
            onToggleMute = { voiceEngine.toggleMute() },
            onStopControl = { localPhoneController.requestStopControl() },
            onRequestFullScreen = { requestMaximize() },
            onDisconnectVoice = {
                appScope.launch {
                    voiceEngine.stopSession()
                    _isMinimized.value = false
                    overlayController.hideFloatingBubble()
                    SparkLiveService.stop(appContext)
                }
            }
        )
    }

    val liveVoiceEngine: GeminiLiveVoiceEngine by lazy {
        GeminiLiveVoiceEngine(
            context = application,
            settingsRepository = settingsRepository,
            visionPipeline = visionPipeline,
            customGestureRepository = customGestureRepository,
            gesturePromptBridge = voiceGesturePromptBridge,
            socialCompanionEngine = socialCompanionEngine,
            phoneControlGateway = localPhoneController,
            avatarController = deskBotAvatarController,
            memoryManager = memoryManager,
            roomController = roomController,
            drawingEngine = drawingEngine,
            webLinkAnalyzer = webLinkAnalyzer,
            onWebAnalyzeStatus = { status -> _webAnalyzeStatus.value = status },
            onMinimizeRequested = { requestMinimize() },
            onMaximizeRequested = { requestMaximize() }
        )
    }

    val voiceEngine: VoiceAssistantEngine get() = liveVoiceEngine

    // Future-phase subsystem stubs (Phases 6-12)
    val smartHomeController: SmartHomeController by lazy { LocalSmartHomeStub() }
    val actuatorController: RobotActuatorController by lazy { SimulatedActuatorStub() }

    init {
        localPhoneController.onOverlayActionFeedback = { fb ->
            overlayController.showActionFeedback(fb)
        }

        // Keep floating mini-Spark visuals updated even when MainActivity is minimized in background
        appScope.launch {
            memoryManager.uiSnapshot.collect { snap ->
                roomController.updateMemorySnapshot(snap)
            }
        }

        appScope.launch {
            combine(
                socialCompanionEngine.state,
                voiceEngine.state,
                voiceEngine.liveSnapshot
            ) { social, vState, vLive ->
                Triple(social, vState, vLive)
            }.collect { (social, vState, vLive) ->
                roomController.updateEnvironment(social, vState, vLive)
            }
        }

        // Keep floating mini-Spark visuals updated even when MainActivity is minimized in background
        appScope.launch {
            combine(
                deskBotAvatarController.resolvedState,
                settingsRepository.settings,
                voiceEngine.state,
                voiceEngine.liveSnapshot
            ) { resolved, settings, vState, vLive ->
                OverlayVisualSnapshot(
                    resolved = resolved,
                    palette = settings.avatarPalette,
                    customHex = settings.customAccentHex,
                    customReason = settings.customAccentReason,
                    voiceState = vState,
                    isMuted = vLive.isMuted
                )
            }.collect { snap ->
                val theme = snap.customHex?.let {
                    AccentColorUtils.resolveFromHexOrAlias(it, snap.customReason)
                } ?: AccentColorUtils.fromPalette(snap.palette)
                overlayController.updateLiveVisuals(
                    resolved = snap.resolved,
                    palette = snap.palette,
                    voiceState = snap.voiceState,
                    isMuted = snap.isMuted,
                    accentTheme = theme
                )
            }
        }

        // Pulse avatar frame ticker cleanly when minimized so mini-bubble stays responsive
        appScope.launch {
            while (isActive) {
                delay(120L)
                if (_isMinimized.value) {
                    deskBotAvatarController.stepAnimationFrame(SystemClock.uptimeMillis())
                }
            }
        }

        // Automatically keep SparkLiveService alive whenever Live Voice is active
        appScope.launch {
            voiceEngine.state.collect { vState ->
                if (vState.isConnected || vState == com.deskbot.app.voice.VoiceState.CONNECTING) {
                    SparkLiveService.start(appContext)
                } else if (!_isMinimized.value) {
                    SparkLiveService.stop(appContext)
                }
            }
        }
    }

    fun requestMinimize(): Boolean {
        if (!overlayController.canDrawOverlays()) {
            return false
        }
        _isMinimized.value = true
        visionPipeline.setPausedForMinimize(true)
        SparkLiveService.start(appContext)
        overlayController.showFloatingBubble()
        _windowMinimizeRequests.tryEmit(true)
        return true
    }

    fun requestMaximize(): Boolean {
        _isMinimized.value = false
        overlayController.hideFloatingBubble()
        visionPipeline.setPausedForMinimize(false)
        if (!voiceEngine.state.value.isConnected) {
            SparkLiveService.stop(appContext)
        }
        _windowMinimizeRequests.tryEmit(false)
        return true
    }

    private data class OverlayVisualSnapshot(
        val resolved: com.deskbot.app.avatar.engine.AvatarResolvedState,
        val palette: com.deskbot.app.core.config.AvatarPalette,
        val customHex: String?,
        val customReason: String,
        val voiceState: com.deskbot.app.voice.VoiceState,
        val isMuted: Boolean
    )
}

class DeskBotApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
