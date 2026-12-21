package com.deskbot.app.smarthome

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SmartDeviceType {
    LIGHT,
    PLUG,
    FAN,
    SPEAKER
}

enum class DeviceCapability {
    POWER_TOGGLE,
    BRIGHTNESS,
    COLOR_TEMPERATURE
}

data class SmartDevice(
    val id: String,
    val name: String,
    val type: SmartDeviceType,
    val localIp: String,
    val isOnline: Boolean = false,
    val isOn: Boolean = false,
    val capabilities: Set<DeviceCapability> = emptySet()
)

sealed interface SmartHomeCommand {
    data class SetPower(val deviceId: String, val on: Boolean) : SmartHomeCommand
    data class SetBrightness(val deviceId: String, val levelPercent: Int) : SmartHomeCommand
    data class SetColorTempKelvin(val deviceId: String, val kelvin: Int) : SmartHomeCommand
}

/**
 * Contract for Phase 6 local Wi-Fi / hotspot smart device discovery and control.
 */
interface SmartHomeController {
    val devices: StateFlow<List<SmartDevice>>

    suspend fun discoverLocalDevices()
    suspend fun execute(command: SmartHomeCommand): Result<Unit>
}

/**
 * Phase 1 no-op stub preparing for Phase 6 LAN room smart-light integration.
 */
class LocalSmartHomeStub : SmartHomeController {
    private val _devices = MutableStateFlow<List<SmartDevice>>(emptyList())
    override val devices: StateFlow<List<SmartDevice>> = _devices.asStateFlow()

    override suspend fun discoverLocalDevices() {
        // Phase 6: Run mDNS/SSDP discovery on local Wi-Fi or phone hotspot subnet.
    }

    override suspend fun execute(command: SmartHomeCommand): Result<Unit> {
        return Result.failure(UnsupportedOperationException("Smart home control activates in Phase 6"))
    }
}
