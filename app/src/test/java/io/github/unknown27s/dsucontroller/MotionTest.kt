package io.github.unknown27s.dsucontroller

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    private fun flatSample(rotation: Int) = MotionMapping.map(
        Triple(0f, 0f, MotionMapping.GRAVITY), Triple(0f, 0f, 0f), rotation,
    )

    @Test fun flatScreenUpReadsSameAtEveryRotation() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val sample = flatSample(rotation)
            assertEquals(0f, sample.accelX, .001f)
            assertEquals(-1f, sample.accelY, .001f)
            assertEquals(0f, sample.accelZ, .001f)
        }
    }

    @Test fun noseUpReadsForward() {
        // Portrait: device +Y points up at the ceiling.
        val portrait = MotionMapping.map(Triple(0f, MotionMapping.GRAVITY, 0f), Triple(0f, 0f, 0f), 0)
        assertEquals(1f, portrait.accelZ, .001f)
        // Landscape (rotation 90): world up is display +Y, which is device -X.
        val landscape = MotionMapping.map(Triple(-MotionMapping.GRAVITY, 0f, 0f), Triple(0f, 0f, 0f), 90)
        assertEquals(1f, landscape.accelZ, .001f)
        assertEquals(0f, landscape.accelX, .001f)
    }

    @Test fun gyroAxesAndUnits() {
        val rad = 1f
        val pitch = MotionMapping.map(Triple(0f, 0f, 0f), Triple(rad, 0f, 0f), 0)
        assertEquals(57.29578f, pitch.gyroPitch, .001f)
        val yaw = MotionMapping.map(Triple(0f, 0f, 0f), Triple(0f, 0f, rad), 0)
        assertEquals(-57.29578f, yaw.gyroYaw, .001f)
        val roll = MotionMapping.map(Triple(0f, 0f, 0f), Triple(0f, rad, 0f), 0)
        assertEquals(57.29578f, roll.gyroRoll, .001f)
    }

    @Test fun gyroBiasAndSensitivityApply() {
        val biased = MotionMapping.map(
            Triple(0f, 0f, 0f), Triple(1f, 0f, 0f), 0,
            gyroBiasDeg = Triple(57.29578f, 0f, 0f), sensitivity = 2f,
        )
        assertEquals(0f, biased.gyroPitch, .001f)
        val scaled = MotionMapping.map(
            Triple(0f, 0f, 0f), Triple(1f, 0f, 0f), 0, sensitivity = 2f,
        )
        assertEquals(114.59156f, scaled.gyroPitch, .001f)
    }

    @Test fun triggerPressureSlidesTopToBottom() {
        assertEquals(0f, triggerPressure(0f, 100f, 200f), .0001f)
        assertEquals(.5f, triggerPressure(100f, 100f, 200f), .0001f)
        assertEquals(1f, triggerPressure(200f, 100f, 200f), .0001f)
        assertEquals(1f, triggerPressure(300f, 100f, 200f), .0001f)
        assertEquals(0f, triggerPressure(-50f, 100f, 200f), .0001f)
    }
}
