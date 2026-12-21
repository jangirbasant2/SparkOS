package com.deskbot.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deskbot.app.ui.DeskBotRoute
import com.deskbot.app.ui.DeskBotViewModel
import com.deskbot.app.ui.hud.MainHudScreen
import com.deskbot.app.ui.settings.SettingsScreen
import com.deskbot.app.ui.theme.DeskBotTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DeskBotViewModel by viewModels {
        DeskBotViewModel.Factory((application as DeskBotApp).container)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions(this)
    }

    private var initialCameraRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        configureImmersiveLandscapeChrome()

        viewModel.refreshPermissions(this)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                if (!initialCameraRequested && !uiState.permissions.cameraGranted) {
                    initialCameraRequested = true
                    requestCameraPermission()
                }
            }

            BackHandler(enabled = uiState.route == DeskBotRoute.SETTINGS) {
                viewModel.navigateTo(DeskBotRoute.HUD)
            }

            DeskBotTheme {
                when (uiState.route) {
                    DeskBotRoute.HUD -> MainHudScreen(
                        uiState = uiState,
                        onBindVision = viewModel::bindVision,
                        onUpdatePreviewSurface = viewModel::updatePreviewSurface,
                        onSwitchCamera = viewModel::toggleCameraLens,
                        onTogglePreview = viewModel::togglePreviewVisibility,
                        onOpenSettings = { viewModel.navigateTo(DeskBotRoute.SETTINGS) },
                        onRequestCameraPermission = ::requestCameraPermission,
                        onOpenAppSettings = ::openAppSystemSettings
                    )

                    DeskBotRoute.SETTINGS -> SettingsScreen(
                        uiState = uiState,
                        onBack = { viewModel.navigateTo(DeskBotRoute.HUD) },
                        onToggleCameraOverlay = viewModel::setShowCameraOverlay,
                        onToggleMotorTelemetry = viewModel::setShowMotorTelemetry,
                        onApiKeyDraftChanged = viewModel::onApiKeyDraftChanged,
                        onSaveApiKey = viewModel::saveGeminiApiKey,
                        onClearApiKey = viewModel::clearGeminiApiKey,
                        onTestApiKey = viewModel::testGeminiApiKey,
                        onRequestCameraPermission = ::requestCameraPermission,
                        onRequestMicPermission = ::requestMicrophonePermission,
                        onOpenAppSettings = ::openAppSystemSettings
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            configureImmersiveLandscapeChrome()
        }
    }

    private fun configureImmersiveLandscapeChrome() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun requestCameraPermission() {
        permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
    }

    private fun requestMicrophonePermission() {
        permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }

    private fun openAppSystemSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}
