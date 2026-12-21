package com.deskbot.app.devicecontrol

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Abstract host-only phone controller enabling pure JVM unit testing alongside real Android execution.
 */
interface HostPhoneControlGateway {
    val actionToasts: SharedFlow<PhoneActionToast>
    val permissionStatus: StateFlow<PhoneControlPermissionStatus>

    fun refreshPermissions(): PhoneControlPermissionStatus
    fun getPhoneStatusJson(): JSONObject
    fun controlVolumeJson(action: String, percent: Int?): JSONObject
    fun controlMediaJson(command: String): JSONObject
    fun toggleFlashlightJson(enabled: Boolean): JSONObject
    fun setScreenBrightnessJson(percent: Int): JSONObject
    fun openInstalledAppJson(appName: String): JSONObject
    fun setTimerOrAlarmJson(type: String, secondsOrHour: Int, minute: Int?, label: String?): JSONObject
    fun phoneNavigateJson(action: String): JSONObject

    // Phase 5.5 Full Local Screen Control Tools
    fun readScreenUiJson(): JSONObject = JSONObject().put("status", "error").put("message", "Not implemented")
    fun seeCurrentScreenJson(onPushJpegFrame: (ByteArray) -> Boolean): JSONObject =
        JSONObject().put("status", "error").put("message", "Not implemented")
    fun clickElementJson(index: Int?, textQuery: String?): JSONObject =
        JSONObject().put("status", "error").put("message", "Not implemented")
    fun tapScreenJson(xNorm: Float, yNorm: Float): JSONObject =
        JSONObject().put("status", "error").put("message", "Not implemented")
    fun swipeScreenJson(direction: String, distanceRatio: Float?): JSONObject =
        JSONObject().put("status", "error").put("message", "Not implemented")
    fun typeTextJson(text: String, submit: Boolean?): JSONObject =
        JSONObject().put("status", "error").put("message", "Not implemented")
    fun requestStopControl() = Unit
}

/**
 * Strictly local Android host controller: controls ONLY the smartphone Spark runs on.
 */
class LocalPhoneController(
    context: Context,
    private val onWindowBrightnessUpdate: (Float) -> Unit = {},
    var onOverlayActionFeedback: (OverlayActionFeedback) -> Unit = {}
) : HostPhoneControlGateway {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private val _actionToasts = MutableSharedFlow<PhoneActionToast>(extraBufferCapacity = 8)
    override val actionToasts: SharedFlow<PhoneActionToast> = _actionToasts.asSharedFlow()

    private val _permissionStatus = MutableStateFlow(readPermissionsSnapshot())
    override val permissionStatus: StateFlow<PhoneControlPermissionStatus> = _permissionStatus.asStateFlow()

    override fun refreshPermissions(): PhoneControlPermissionStatus {
        val snap = readPermissionsSnapshot()
        _permissionStatus.value = snap
        Log.i(
            TAG,
            "LocalPhoneController ready (accessibility=${snap.accessibilityEnabled}, writeSettings=${snap.writeSettingsGranted}, overlay=${snap.overlayGranted})"
        )
        return snap
    }

    override fun getPhoneStatusJson(): JSONObject {
        val batteryPct = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val statusInt = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = statusInt == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusInt == BatteryManager.BATTERY_STATUS_FULL

        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volPct = ((curVol * 100f) / maxVol.toFloat()).toInt().coerceIn(0, 100)

        val sysBright = runCatching {
            Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128)
        val brightPct = ((sysBright * 100f) / 255f).toInt().coerceIn(0, 100)
        val localTime = SimpleDateFormat("h:mm a", Locale.US).format(Date())

        return JSONObject()
            .put("status", "ok")
            .put("battery_percent", batteryPct)
            .put("is_charging", isCharging)
            .put("media_volume_percent", volPct)
            .put("brightness_percent", brightPct)
            .put("local_time", localTime)
    }

    override fun controlVolumeJson(action: String, percent: Int?): JSONObject {
        val normalized = action.trim().uppercase()
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        when (normalized) {
            "UP" -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            "DOWN" -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            "MUTE" -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            "UNMUTE" -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            "SET" -> {
                val p = (percent ?: 50).coerceIn(0, 100)
                val targetIdx = ((p / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIdx, 0)
            }
            else -> return errorResult("Unsupported volume action: $action")
        }
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val finalPct = ((cur * 100f) / maxVol.toFloat()).toInt().coerceIn(0, 100)
        emitAction("ACTION: VOLUME $finalPct%")
        return JSONObject()
            .put("status", "ok")
            .put("action", normalized)
            .put("volume_percent", finalPct)
    }

    override fun controlMediaJson(command: String): JSONObject {
        val normalized = command.trim().uppercase()
        val keyCode = when (normalized) {
            "PLAY_PAUSE", "PLAY", "PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "NEXT", "SKIP" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "PREVIOUS", "PREV" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "STOP" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorResult("Unsupported media command: $command")
        }
        val downTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(downTime, downTime + 15L, KeyEvent.ACTION_UP, keyCode, 0))
        emitAction("ACTION: MEDIA $normalized")
        return JSONObject()
            .put("status", "ok")
            .put("command", normalized)
    }

    override fun toggleFlashlightJson(enabled: Boolean): JSONObject {
        val backFlashId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                facing == CameraCharacteristics.LENS_FACING_BACK && hasFlash
            }
        }.getOrNull() ?: return errorResult("No rear flashlight hardware available.")

        return try {
            cameraManager.setTorchMode(backFlashId, enabled)
            emitAction("ACTION: TORCH ${if (enabled) "ON" else "OFF"}")
            JSONObject()
                .put("status", "ok")
                .put("flashlight_on", enabled)
        } catch (t: Throwable) {
            val msg = "Flashlight locked while rear camera is open (${t.message ?: t.javaClass.simpleName})."
            emitAction("TORCH LOCKED", isError = true)
            errorResult(msg)
        }
    }

    override fun setScreenBrightnessJson(percent: Int): JSONObject {
        val clamped = percent.coerceIn(5, 100)
        val fraction = (clamped / 100f).coerceIn(0.05f, 1.0f)
        onWindowBrightnessUpdate(fraction)

        val sysUpdated = if (Settings.System.canWrite(appContext)) {
            runCatching {
                Settings.System.putInt(
                    appContext.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(
                    appContext.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    (fraction * 255f).roundToInt().coerceIn(0, 255)
                )
                true
            }.getOrDefault(false)
        } else {
            false
        }

        emitAction("ACTION: BRIGHTNESS $clamped%")
        return JSONObject()
            .put("status", "ok")
            .put("brightness_percent", clamped)
            .put("system_brightness_written", sysUpdated)
    }

    override fun openInstalledAppJson(appName: String): JSONObject {
        val query = appName.trim().lowercase(Locale.US)
        if (query.isEmpty()) return errorResult("App name cannot be empty.")

        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val launchables = pm.queryIntentActivities(mainIntent, 0)

        data class AppCandidate(val label: String, val packageName: String, val score: Int)

        val scored = launchables.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) return@mapNotNull null
            val lower = label.lowercase(Locale.US)
            val score = when {
                lower == query -> 100
                lower.startsWith(query) -> 85
                lower.contains(query) -> 70
                query.contains(lower) && lower.length >= 3 -> 55
                else -> 0
            }
            AppCandidate(label, pkg, score)
        }.filter { it.score > 0 }.sortedByDescending { it.score }

        val best = scored.firstOrNull()
        if (best == null) {
            val sampleClose = launchables.mapNotNull { it.loadLabel(pm)?.toString() }.distinct().take(6)
            return JSONObject()
                .put("status", "not_found")
                .put("requested", appName)
                .put("available_examples", JSONArray(sampleClose))
        }

        val launchIntent = pm.getLaunchIntentForPackage(best.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return errorResult("Unable to build launch intent for ${best.label}.")

        return try {
            appContext.startActivity(launchIntent)
            emitAction("ACTION: OPENED ${best.label.uppercase(Locale.US)}")
            JSONObject()
                .put("status", "opened")
                .put("app_name", best.label)
                .put("package", best.packageName)
        } catch (t: Throwable) {
            errorResult("Failed to launch ${best.label}: ${t.message}")
        }
    }

    override fun setTimerOrAlarmJson(type: String, secondsOrHour: Int, minute: Int?, label: String?): JSONObject {
        val kind = type.trim().uppercase()
        val intent = when (kind) {
            "TIMER" -> Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, secondsOrHour.coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            "ALARM" -> Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, secondsOrHour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, (minute ?: 0).coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            else -> return errorResult("Unsupported type '$type'. Use TIMER or ALARM.")
        }

        return try {
            appContext.startActivity(intent)
            val toastText = if (kind == "TIMER") {
                "ACTION: TIMER ${secondsOrHour}s"
            } else {
                String.format(Locale.US, "ACTION: ALARM %02d:%02d", secondsOrHour.coerceIn(0, 23), (minute ?: 0).coerceIn(0, 59))
            }
            emitAction(toastText)
            JSONObject()
                .put("status", "ok")
                .put("type", kind)
        } catch (t: Throwable) {
            errorResult("No clock/alarm app handled request: ${t.message}")
        }
    }

    override fun phoneNavigateJson(action: String): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        val (ok, detail) = service.performNavigationAction(action)
        if (ok) {
            emitAction("ACTION: NAV ${action.trim().uppercase()}")
            return JSONObject()
                .put("status", "ok")
                .put("action", action.trim().uppercase())
                .put("detail", detail)
        }
        return errorResult(detail)
    }

    override fun readScreenUiJson(): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        return service.readScreenUi()
    }

    override fun seeCurrentScreenJson(onPushJpegFrame: (ByteArray) -> Boolean): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        val res = service.seeCurrentScreen(onPushJpegFrame)
        if (res.optString("status") == "ok") {
            emitAction("SPARK: SAW SCREEN")
        }
        return res
    }

    override fun clickElementJson(index: Int?, textQuery: String?): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        val res = service.clickElement(index, textQuery) { fb ->
            onOverlayActionFeedback(fb)
            emitAction(fb.label)
        }
        return res
    }

    override fun tapScreenJson(xNorm: Float, yNorm: Float): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        return service.tapScreen(xNorm, yNorm) { fb ->
            onOverlayActionFeedback(fb)
            emitAction(fb.label)
        }
    }

    override fun swipeScreenJson(direction: String, distanceRatio: Float?): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        return service.swipeScreen(direction, distanceRatio) { fb ->
            onOverlayActionFeedback(fb)
            emitAction(fb.label)
        }
    }

    override fun typeTextJson(text: String, submit: Boolean?): JSONObject {
        val service = requireAccessibility() ?: return accessibilityMissingJson()
        return service.typeText(text, submit) { fb ->
            onOverlayActionFeedback(fb)
            emitAction(fb.label)
        }
    }

    override fun requestStopControl() {
        SparkAccessibilityService.instance?.requestStopControl()
        emitAction("SPARK: CONTROL STOPPED", isError = true)
    }

    private fun requireAccessibility(): SparkAccessibilityService? {
        return SparkAccessibilityService.instance
    }

    private fun accessibilityMissingJson(): JSONObject {
        emitAction("ENABLE ACCESSIBILITY FOR SCREEN CONTROL", isError = true)
        return JSONObject()
            .put("status", "accessibility_not_enabled")
            .put(
                "message",
                "Spark Accessibility Service is turned off. Ask the user to enable it under Settings -> Phone Control Permissions."
            )
    }

    private fun readPermissionsSnapshot(): PhoneControlPermissionStatus {
        val serviceComponent = ComponentName(appContext, SparkAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val accessibilityOn = SparkAccessibilityService.instance != null ||
            enabledServices.contains(serviceComponent, ignoreCase = true)
        val writeSettingsOn = Settings.System.canWrite(appContext)
        val overlayOn = Settings.canDrawOverlays(appContext)
        return PhoneControlPermissionStatus(
            accessibilityEnabled = accessibilityOn,
            writeSettingsGranted = writeSettingsOn,
            overlayGranted = overlayOn
        )
    }

    private fun emitAction(text: String, isError: Boolean = false) {
        Log.i(TAG, text)
        _actionToasts.tryEmit(PhoneActionToast(message = text, isError = isError))
    }

    private fun errorResult(message: String): JSONObject {
        Log.w(TAG, message)
        return JSONObject()
            .put("status", "error")
            .put("message", message)
    }

    companion object {
        private const val TAG = "SparkControl"
    }
}
