package com.deskbot.app.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Opt-in local-only Android [AccessibilityService] (Tier 2 phone control).
 * Disabled by default until enabled by the user in Android Accessibility Settings.
 * Performs only safe global system navigation actions on this host phone.
 */
class DeskBotAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "DeskBotAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen content reading is intentionally disabled (`canRetrieveWindowContent="false"`).
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        Log.i(TAG, "DeskBotAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun performNavigationAction(action: String): Pair<Boolean, String> {
        val normalized = action.trim().uppercase()
        val globalAction = when (normalized) {
            "HOME" -> GLOBAL_ACTION_HOME
            "BACK" -> GLOBAL_ACTION_BACK
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            "SCREENSHOT" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT
                } else {
                    return false to "Screenshot global action requires Android 9+."
                }
            }
            else -> return false to "Unsupported navigation action: $action"
        }

        val ok = performGlobalAction(globalAction)
        Log.i(TAG, "Accessibility global action $normalized -> ok=$ok")
        return if (ok) {
            true to "Executed $normalized"
        } else {
            false to "System rejected action $normalized"
        }
    }

    companion object {
        private const val TAG = "DeskBotControl"

        @Volatile
        var instance: DeskBotAccessibilityService? = null
            private set
    }
}
