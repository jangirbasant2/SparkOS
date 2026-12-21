package com.deskbot.app.core.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class BatteryStatusSnapshot(
    val levelPercent: Int = 100,
    val isCharging: Boolean = false
)

/**
 * Application-scoped monitor emitting battery level changes and USB/Type-C plug-in events.
 */
class BatteryStatusMonitor(context: Context) {
    private val appContext = context.applicationContext

    private val _status = MutableStateFlow(BatteryStatusSnapshot())
    val status: StateFlow<BatteryStatusSnapshot> = _status.asStateFlow()

    private val _chargingConnectedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val chargingConnectedEvents: SharedFlow<Unit> = _chargingConnectedEvents.asSharedFlow()

    private var prevCharging: Boolean? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent != null) {
                parseBatteryIntent(intent)
            }
        }
    }

    init {
        val sticky = appContext.registerReceiver(
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        if (sticky != null) {
            parseBatteryIntent(sticky)
        }
    }

    private fun parseBatteryIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100

        val statusInt = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = statusInt == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusInt == BatteryManager.BATTERY_STATUS_FULL

        val prev = prevCharging
        if (prev != null && !prev && charging) {
            _chargingConnectedEvents.tryEmit(Unit)
        }
        prevCharging = charging
        _status.value = BatteryStatusSnapshot(levelPercent = pct, isCharging = charging)
    }
}
