package com.deskbot.app.hardware

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Physical link transport between the phone compute brain and robot actuators.
 */
enum class HardwareTransport {
    NONE,
    USB_OTG_SERIAL,
    WIFI_UDP,
    BLUETOOTH_BLE
}

/**
 * Phase 10 2-axis pan-tilt servo target computed from vision tracking errors.
 *
 * @property panError Normalized horizontal error in [-1.0, +1.0] (matches Vision `offsetX`)
 * @property tiltError Normalized vertical error in [-1.0, +1.0] (matches Vision `offsetY`)
 * @property deadband Minimum error threshold before commanding servo motion
 */
data class PanTiltCommand(
    val panError: Float,
    val tiltError: Float,
    val deadband: Float = 0.06f
) {
    val requiresPan: Boolean get() = kotlin.math.abs(panError) >= deadband
    val requiresTilt: Boolean get() = kotlin.math.abs(tiltError) >= deadband
}

/**
 * Phase 11 differential-drive base velocity command.
 */
data class WheelDriveCommand(
    val linearVelocity: Float,
    val angularVelocity: Float
)

/**
 * Phase 12 autonomous Type-C charging dock state machine.
 */
enum class DockingState {
    NOT_DOCKING,
    LOW_BATTERY_TRIGGERED,
    SEEKING_DOCK_MARKER,
    ALIGNING_DUAL_CAMERA,
    DOCKED_CHARGING
}

data class HardwareStatus(
    val transport: HardwareTransport = HardwareTransport.NONE,
    val connected: Boolean = false,
    val lastPanTiltCommand: PanTiltCommand? = null,
    val dockingState: DockingState = DockingState.NOT_DOCKING
)

/**
 * Contract for Phase 10-12 physical robotics actuators (Raspberry Pi 3B / MCU bridge).
 */
interface RobotActuatorController {
    val status: StateFlow<HardwareStatus>

    fun sendPanTilt(command: PanTiltCommand)
    fun sendWheelDrive(command: WheelDriveCommand)
    fun requestAutonomousDock()
    fun emergencyStop()
}

/**
 * Phase 1 simulated actuator bridge that validates and records pan/tilt commands
 * derived from live face-tracking offsets without physical hardware attached.
 */
class SimulatedActuatorStub : RobotActuatorController {
    private val _status = MutableStateFlow(HardwareStatus())
    override val status: StateFlow<HardwareStatus> = _status.asStateFlow()

    override fun sendPanTilt(command: PanTiltCommand) {
        val clamped = command.copy(
            panError = command.panError.coerceIn(-1f, 1f),
            tiltError = command.tiltError.coerceIn(-1f, 1f)
        )
        _status.value = _status.value.copy(lastPanTiltCommand = clamped)
    }

    override fun sendWheelDrive(command: WheelDriveCommand) {
        // Phase 11: Stream differential drive target over USB-OTG / Wi-Fi / BLE.
    }

    override fun requestAutonomousDock() {
        // Phase 12: Trigger dual-camera dock alignment sequence.
    }

    override fun emergencyStop() {
        _status.value = _status.value.copy(lastPanTiltCommand = PanTiltCommand(0f, 0f))
    }
}
