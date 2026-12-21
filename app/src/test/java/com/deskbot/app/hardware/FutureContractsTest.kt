package com.deskbot.app.hardware

import com.deskbot.app.avatar.StandbyAvatarStub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FutureContractsTest {

    @Test
    fun `standby avatar stub clamps gaze target to unit range`() {
        val avatar = StandbyAvatarStub()
        avatar.updateGazeTarget(1.8f, -2.5f)
        assertEquals(1.0f, avatar.avatarState.value.gazeX, 1e-4f)
        assertEquals(-1.0f, avatar.avatarState.value.gazeY, 1e-4f)
    }

    @Test
    fun `simulated actuator stub clamps pan-tilt commands and checks deadband`() {
        val actuator = SimulatedActuatorStub()
        actuator.sendPanTilt(PanTiltCommand(panError = -1.4f, tiltError = 0.02f, deadband = 0.06f))
        val last = actuator.status.value.lastPanTiltCommand!!
        assertEquals(-1.0f, last.panError, 1e-4f)
        assertEquals(0.02f, last.tiltError, 1e-4f)
        assertTrue(last.requiresPan)
        assertFalse(last.requiresTilt)
    }
}
