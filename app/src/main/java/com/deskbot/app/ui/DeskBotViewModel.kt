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
import com.deskbot.app.avatar.AvatarController
import com.deskbot.app.core.config.ApiKeyStatus
import com.deskbot.app.core.config.ApiKeyVerifier
import com.deskbot.app.core.config.AppSettings
import com.deskbot.app.core.config.CameraLens
import com.deskbot.app.core.config.PermissionStatus
import com.deskbot.app.core.config.SettingsRepository
import com.deskbot.app.hardware.PanTiltCommand
import com.deskbot.app.hardware.RobotActuatorController
import com.deskbot.app.vision.VisionPipeline
import com.deskbot.app.vision.VisionPipelineState
import com.deskbot.app.vision.VisionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DeskBotRoute {
    HUD,
    SETTINGS
}

data class DeskBotUiState(
    val route: DeskBotRoute = DeskBotRoute.HUD,
    val settings: AppSettings = AppSettings(),
    val visionResult: VisionResult = VisionResult(),
    val pipelineState: VisionPipelineState = VisionPipelineState.Idle,
    val permissions: PermissionStatus = PermissionStatus(),
    val apiKeyDraft: String = "",
    val apiKeyStatus: ApiKeyStatus = ApiKeyStatus.Idle
)

class DeskBotViewModel(
    private val settingsRepository: SettingsRepository,
    private val apiKeyVerifier: ApiKeyVerifier,
    private val visionPipeline: VisionPipeline,
    private val avatarController: AvatarController,
    private val actuatorController: RobotActuatorController
) : ViewModel() {

    private val _route = MutableStateFlow(DeskBotRoute.HUD)
    private val _permissions = MutableStateFlow(PermissionStatus())
    private val _apiKeyDraft = MutableStateFlow(settingsRepository.getGeminiApiKey())
    private val _apiKeyStatus = MutableStateFlow<ApiKeyStatus>(ApiKeyStatus.Idle)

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

    val uiState: StateFlow<DeskBotUiState> = combine(
        coreFlow,
        _apiKeyDraft,
        _apiKeyStatus
    ) { base, draft, keyStatus ->
        base.copy(
            apiKeyDraft = draft,
            apiKeyStatus = keyStatus
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DeskBotUiState(
            settings = settingsRepository.settings.value,
            apiKeyDraft = settingsRepository.getGeminiApiKey()
        )
    )

    init {
        // Forward Phase 1 normalized tracking error into the future-phase Avatar & Hardware stubs
        // so downstream consumers stay continuously exercised without physical motors attached.
        viewModelScope.launch {
            visionPipeline.results.collect { result ->
                val telemetry = result.telemetry
                if (telemetry.hasActiveTarget) {
                    avatarController.updateGazeTarget(telemetry.offsetX, telemetry.offsetY)
                    actuatorController.sendPanTilt(
                        PanTiltCommand(
                            panError = telemetry.offsetX,
                            tiltError = telemetry.offsetY
                        )
                    )
                } else {
                    avatarController.updateGazeTarget(0f, 0f)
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
        _permissions.value = PermissionStatus(cameraGranted = cam, microphoneGranted = mic)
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

    fun togglePreviewVisibility() {
        val next = !settingsRepository.settings.value.showCameraOverlay
        settingsRepository.setShowCameraOverlay(next)
    }

    fun setShowCameraOverlay(enabled: Boolean) {
        settingsRepository.setShowCameraOverlay(enabled)
    }

    fun setShowMotorTelemetry(enabled: Boolean) {
        settingsRepository.setShowMotorTelemetry(enabled)
    }

    fun onApiKeyDraftChanged(newDraft: String) {
        _apiKeyDraft.value = newDraft
        if (_apiKeyStatus.value !is ApiKeyStatus.Idle) {
            _apiKeyStatus.value = ApiKeyStatus.Idle
        }
    }

    fun saveGeminiApiKey() {
        settingsRepository.setGeminiApiKey(_apiKeyDraft.value)
    }

    fun clearGeminiApiKey() {
        _apiKeyDraft.value = ""
        settingsRepository.clearGeminiApiKey()
        _apiKeyStatus.value = ApiKeyStatus.Idle
    }

    fun testGeminiApiKey() {
        val keyToTest = _apiKeyDraft.value.trim()
        settingsRepository.setGeminiApiKey(keyToTest)
        _apiKeyStatus.value = ApiKeyStatus.Testing
        viewModelScope.launch {
            _apiKeyStatus.value = apiKeyVerifier.verify(keyToTest)
        }
    }

    override fun onCleared() {
        super.onCleared()
        visionPipeline.release()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DeskBotViewModel(
                settingsRepository = container.settingsRepository,
                apiKeyVerifier = container.apiKeyVerifier,
                visionPipeline = container.visionPipeline,
                avatarController = container.avatarController,
                actuatorController = container.actuatorController
            ) as T
        }
    }
}
