package com.deskbot.app

import android.app.Application
import com.deskbot.app.avatar.AvatarController
import com.deskbot.app.avatar.StandbyAvatarStub
import com.deskbot.app.core.config.ApiKeyVerifier
import com.deskbot.app.core.config.EncryptedSettingsRepository
import com.deskbot.app.core.config.GeminiApiKeyVerifier
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.hardware.RobotActuatorController
import com.deskbot.app.hardware.SimulatedActuatorStub
import com.deskbot.app.smarthome.LocalSmartHomeStub
import com.deskbot.app.smarthome.SmartHomeController
import com.deskbot.app.vision.CameraXVisionPipeline
import com.deskbot.app.vision.VisionPipeline
import com.deskbot.app.voice.GeminiLiveVoiceStub
import com.deskbot.app.voice.VoiceAssistantEngine

/**
 * Lightweight dependency container wiring Phase 1 active modules alongside future-phase stubs.
 */
class AppContainer(application: Application) {
    val settingsRepository: SettingsRepository by lazy {
        EncryptedSettingsRepository(application)
    }

    val apiKeyVerifier: ApiKeyVerifier by lazy {
        GeminiApiKeyVerifier()
    }

    val visionPipeline: VisionPipeline by lazy {
        CameraXVisionPipeline(
            context = application,
            initialLens = settingsRepository.settings.value.preferredCameraLens
        )
    }

    // Future-phase subsystem stubs (Phases 3-12)
    val voiceEngine: VoiceAssistantEngine by lazy { GeminiLiveVoiceStub() }
    val avatarController: AvatarController by lazy { StandbyAvatarStub() }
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
