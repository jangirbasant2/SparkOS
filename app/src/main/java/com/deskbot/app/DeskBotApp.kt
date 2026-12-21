package com.deskbot.app

import android.app.Application
import com.deskbot.app.avatar.AvatarController
import com.deskbot.app.avatar.engine.DeskBotAvatarController
import com.deskbot.app.avatar.sfx.RetroSoundEffectPlayer
import com.deskbot.app.avatar.studio.CustomPixelPackRepository
import com.deskbot.app.avatar.studio.JsonCustomPixelPackRepository
import com.deskbot.app.core.config.ApiKeyVerifier
import com.deskbot.app.core.config.BatteryStatusMonitor
import com.deskbot.app.core.config.EncryptedSettingsRepository
import com.deskbot.app.core.config.GeminiApiKeyVerifier
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.devicecontrol.LocalPhoneController
import com.deskbot.app.hardware.RobotActuatorController
import com.deskbot.app.hardware.SimulatedActuatorStub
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight dependency container wiring Phases 1–4.5 active modules alongside future-phase stubs.
 */
class AppContainer(application: Application) {
    val settingsRepository: SettingsRepository by lazy {
        EncryptedSettingsRepository(application)
    }

    val apiKeyVerifier: ApiKeyVerifier by lazy {
        GeminiApiKeyVerifier()
    }

    val batteryStatusMonitor: BatteryStatusMonitor by lazy {
        BatteryStatusMonitor(application)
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
        LocalPhoneController(application) { fraction ->
            _windowBrightnessOverride.value = fraction
        }
    }

    val visionPipeline: VisionPipeline by lazy {
        CameraXVisionPipeline(
            context = application,
            initialLens = settingsRepository.settings.value.preferredCameraLens,
            initialHandTrackingEnabled = settingsRepository.settings.value.enableHandTracking,
            initialGloveAssistedEnabled = settingsRepository.settings.value.gloveAssistedHandTracking,
            faceRecognitionTracker = faceRecognitionTracker,
            gestureRecognizerEngine = gestureRecognizerEngine,
            voiceGestureBridge = voiceGesturePromptBridge
        )
    }

    val deskBotAvatarController: DeskBotAvatarController by lazy { DeskBotAvatarController() }
    val avatarController: AvatarController get() = deskBotAvatarController
    val retroSfxPlayer: RetroSoundEffectPlayer by lazy { RetroSoundEffectPlayer() }
    val customPixelPackRepository: CustomPixelPackRepository by lazy {
        JsonCustomPixelPackRepository(application)
    }

    val voiceEngine: VoiceAssistantEngine by lazy {
        GeminiLiveVoiceEngine(
            context = application,
            settingsRepository = settingsRepository,
            visionPipeline = visionPipeline,
            customGestureRepository = customGestureRepository,
            gesturePromptBridge = voiceGesturePromptBridge,
            socialCompanionEngine = socialCompanionEngine,
            phoneControlGateway = localPhoneController,
            avatarController = deskBotAvatarController
        )
    }

    // Future-phase subsystem stubs (Phases 6-12)
    val smartHomeController: SmartHomeController by lazy { LocalSmartHomeStub() }
    val actuatorController: RobotActuatorController by lazy { SimulatedActuatorStub() }
}

class DeskBotApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
