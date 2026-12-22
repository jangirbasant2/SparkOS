package com.deskbot.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import com.deskbot.app.core.config.DisplayMode
import com.deskbot.app.ui.DeskBotRoute
import com.deskbot.app.ui.DeskBotViewModel
import com.deskbot.app.ui.guide.FacesAndTriggersScreen
import com.deskbot.app.ui.hud.MainHudScreen
import com.deskbot.app.ui.settings.SettingsScreen
import com.deskbot.app.ui.studio.PixelStudioScreen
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
        handleShortcutExtras(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val windowBrightness by viewModel.windowBrightnessOverride.collectAsStateWithLifecycle()

            LaunchedEffect(windowBrightness) {
                if (windowBrightness != null) {
                    val lp = window.attributes
                    lp.screenBrightness = windowBrightness!!.coerceIn(0.05f, 1f)
                    window.attributes = lp
                }
            }

            LaunchedEffect(Unit) {
                viewModel.windowMinimizeRequests.collect { shouldMinimize ->
                    if (shouldMinimize) {
                        moveTaskToBack(true)
                    } else {
                        val bringFront = Intent(this@MainActivity, MainActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                        }
                        startActivity(bringFront)
                    }
                }
            }

            LaunchedEffect(Unit) {
                if (!initialCameraRequested &&
                    uiState.settings.cameraSensorEnabled &&
                    !uiState.permissions.cameraGranted
                ) {
                    initialCameraRequested = true
                    requestCameraPermission()
                }
            }

            BackHandler(enabled = uiState.route != DeskBotRoute.HUD) {
                when (uiState.route) {
                    DeskBotRoute.STUDIO, DeskBotRoute.FACES_GUIDE -> viewModel.navigateTo(DeskBotRoute.SETTINGS)
                    DeskBotRoute.SETTINGS -> viewModel.navigateTo(DeskBotRoute.HUD)
                    DeskBotRoute.HUD -> Unit
                }
            }

            DeskBotTheme {
                when (uiState.route) {
                    DeskBotRoute.HUD -> MainHudScreen(
                        uiState = uiState,
                        onBindVision = viewModel::bindVision,
                        onUpdatePreviewSurface = viewModel::updatePreviewSurface,
                        onSwitchCamera = viewModel::toggleCameraLens,
                        onTogglePreview = viewModel::cycleDisplayMode,
                        onStepAvatarFrame = viewModel::stepAvatarAnimationFrame,
                        onStepRoomFrame = viewModel::stepRoomFrame,
                        onRoomStorageShelfTapped = viewModel::onRoomStorageShelfTapped,
                        onRoomScreenTapped = viewModel::onRoomScreenTapped,
                        onSelectNotebookSection = viewModel::selectNotebookSection,
                        onTurnNotebookPage = viewModel::turnNotebookPage,
                        onPutNotebookAway = viewModel::putNotebookAway,
                        onStepDrawingFrame = viewModel::stepDrawingFrame,
                        onClearDrawing = viewModel::clearDrawing,
                        onSubmitWebsiteLink = viewModel::submitWebsiteLink,
                        onDismissWebSummary = viewModel::dismissWebSummaryMessage,
                        onOpenPixelStudio = { viewModel.navigateTo(DeskBotRoute.STUDIO, openFreeMix = false) },
                        onMinimize = viewModel::toggleMinimize,
                        onToggleLiveVoice = { viewModel.onToggleLiveVoice(::requestMicrophonePermission) },
                        onFreshStartSession = { viewModel.startFreshSessionOnly(::requestMicrophonePermission) },
                        onToggleVoiceMute = viewModel::toggleVoiceMute,
                        onDismissVoiceBanner = viewModel::dismissVoiceBanner,
                        onOpenOverlaySettings = ::openOverlaySettingsScreen,
                        onDismissOverlayBanner = viewModel::dismissOverlayBanner,
                        onOpenSettings = { viewModel.navigateTo(DeskBotRoute.SETTINGS) },
                        onStartFaceEnrollment = viewModel::startFaceEnrollment,
                        onCancelFaceEnrollment = viewModel::cancelFaceEnrollment,
                        onSaveCustomGesture = viewModel::saveCustomGesture,
                        onDismissUnknownGesturePrompt = viewModel::dismissUnknownGesturePrompt,
                        onRequestCameraPermission = ::requestCameraPermission,
                        onOpenAppSettings = ::openAppSystemSettings
                    )

                    DeskBotRoute.SETTINGS -> SettingsScreen(
                        uiState = uiState,
                        onBack = { viewModel.navigateTo(DeskBotRoute.HUD) },
                        onSelectDisplayMode = viewModel::setDisplayMode,
                        onSelectAutoEnterRoomIdle = viewModel::setAutoEnterRoomIdle,
                        onTestMemoryNotebook = viewModel::testMemoryNotebookAnimation,
                        onToggleAllowAutonomousColors = viewModel::setAllowAutonomousColors,
                        onResetCustomAccentColor = viewModel::resetCustomAccentColor,
                        onToggleMirrorUserActivities = viewModel::setMirrorUserActivitiesInRoom,
                        onSubmitWebsiteLink = viewModel::submitWebsiteLink,
                        onSelectAvatarPalette = viewModel::setAvatarPalette,
                        onToggleRetroPixelGrid = viewModel::setRetroPixelGridEffect,
                        onToggleFollowFaceOnScreen = viewModel::setFollowFaceOnScreen,
                        onToggleAllowAiEmotionControl = viewModel::setAllowAiEmotionControl,
                        onTogglePlayRetroSfx = viewModel::setPlayRetroReactionSfx,
                        onOpenPixelStudio = { viewModel.navigateTo(DeskBotRoute.STUDIO, openFreeMix = false) },
                        onOpenFreeMixStudio = { viewModel.navigateTo(DeskBotRoute.STUDIO, openFreeMix = true) },
                        onOpenFacesGuide = { viewModel.navigateTo(DeskBotRoute.FACES_GUIDE) },
                        onToggleCameraSensor = viewModel::setCameraSensorEnabled,
                        onToggleCameraOverlay = viewModel::setShowCameraOverlay,
                        onToggleMotorTelemetry = viewModel::setShowMotorTelemetry,
                        onToggleFaceContours = viewModel::setShowFaceContours,
                        onToggleHandTracking = viewModel::setEnableHandTracking,
                        onToggleGloveAssist = viewModel::setGloveAssistedHandTracking,
                        onSelectLiveModel = viewModel::setLiveModel,
                        onSelectAssistantVoice = viewModel::setAssistantVoice,
                        onToggleStreamCameraToVoice = viewModel::setStreamCameraToVoiceAi,
                        onToggleAskUnknownGestures = viewModel::setAskOutLoudOnUnknownGestures,
                        onToggleAutoReactKnownGestures = viewModel::setAutoReactToKnownGestures,
                        onToggleLiveCaptions = viewModel::setShowLiveVoiceCaptions,
                        onSelectCompanionProactivity = viewModel::setCompanionProactivity,
                        onToggleReactAbsenceAppearance = viewModel::setReactToAbsenceAndSuddenAppearance,
                        onToggleEmpatheticCheckIns = viewModel::setEmpatheticEmotionCheckIns,
                        onToggleLocalPhoneControl = viewModel::setEnableLocalPhoneControl,
                        onCompressMemoryNow = viewModel::compressMemoryNow,
                        onStartFreshSession = { viewModel.startFreshSessionOnly(::requestMicrophonePermission) },
                        onDeleteMemoryFact = viewModel::deleteMemoryFact,
                        onOpenAccessibilitySettings = ::openAccessibilitySettings,
                        onOpenOverlaySettings = ::openOverlaySettingsScreen,
                        onOpenWriteSettingsPermission = ::openWriteSettingsScreen,
                        onStartFaceEnrollment = viewModel::startFaceEnrollment,
                        onDeleteFaceProfile = viewModel::deleteFaceProfile,
                        onRenameCustomGesture = viewModel::renameCustomGesture,
                        onDeleteCustomGesture = viewModel::deleteCustomGesture,
                        onApiKeyDraftChanged = viewModel::onApiKeyDraftChanged,
                        onSaveApiKey = viewModel::saveGeminiApiKey,
                        onClearApiKey = viewModel::clearGeminiApiKey,
                        onTestApiKey = viewModel::testGeminiApiKey,
                        onRequestCameraPermission = ::requestCameraPermission,
                        onRequestMicPermission = ::requestMicrophonePermission,
                        onOpenAppSettings = ::openAppSystemSettings,
                        onRefreshPermissions = { viewModel.refreshPermissions(this) }
                    )

                    DeskBotRoute.STUDIO -> PixelStudioScreen(
                        savedPack = uiState.customPixelPack,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        initialFreeMixTab = uiState.studioOpenInFreeMix,
                        onFrameTick = viewModel::stepAvatarAnimationFrame,
                        onSavePack = viewModel::saveCustomPixelPack,
                        onResetPack = viewModel::resetCustomPixelPack,
                        onTestComposedFace = viewModel::testComposedFaceOnHud,
                        onOpenFacesGuide = { viewModel.navigateTo(DeskBotRoute.FACES_GUIDE) },
                        onBack = { viewModel.navigateTo(DeskBotRoute.SETTINGS) }
                    )

                    DeskBotRoute.FACES_GUIDE -> FacesAndTriggersScreen(
                        resolvedState = uiState.avatarResolved,
                        blinkProgress = uiState.avatarState.blinkProgress,
                        palette = uiState.settings.avatarPalette,
                        retroPixelGridEffect = uiState.settings.retroPixelGridEffect,
                        customPack = uiState.customPixelPack,
                        onFrameTick = viewModel::stepAvatarAnimationFrame,
                        onPreviewExpression = viewModel::previewExpressionForGuide,
                        onOpenFreeMixStudio = { viewModel.navigateTo(DeskBotRoute.STUDIO, openFreeMix = true) },
                        onBack = { viewModel.navigateTo(DeskBotRoute.SETTINGS) }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutExtras(intent)
    }

    private fun handleShortcutExtras(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            intent.removeExtra(Intent.EXTRA_TEXT)
            val urlToken = Regex("""https?://\S+|[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(?:/\S*)?""")
                .find(sharedText)
                ?.value
                ?: sharedText.trim()
            if (urlToken.isNotBlank()) {
                viewModel.submitWebsiteLink(urlToken)
            }
        }
        val rawMode = intent.getStringExtra("spark_display_mode")
        if (!rawMode.isNullOrBlank()) {
            intent.removeExtra("spark_display_mode")
            DisplayMode.fromNameOrAlias(rawMode)?.let { mode ->
                viewModel.setDisplayMode(mode)
            }
        }
        if (intent.getBooleanExtra("spark_open_notebook", false)) {
            intent.removeExtra("spark_open_notebook")
            viewModel.testMemoryNotebookAnimation()
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onActivityReturnedToForeground()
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
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
        permissionLauncher.launch(perms)
    }

    private fun openAppSystemSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun openOverlaySettingsScreen() {
        val pkgIntent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(pkgIntent) }
            .recoverCatching {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { openAppSystemSettings() }
    }

    private fun openWriteSettingsScreen() {
        val pkgIntent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:$packageName")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(pkgIntent) }
            .recoverCatching {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { openAppSystemSettings() }
    }
}
