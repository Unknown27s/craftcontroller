package io.github.unknown27s.dsucontroller

import io.github.unknown27s.dsucontroller.core.MotionSample
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Android-sensor to DSU-wire motion conversion.
 *
 * Android sensors report in the device frame (X right, Y toward the top edge,
 * Z out of the screen in natural portrait orientation), accelerometer in
 * m/s^2 and gyroscope in rad/s. Vectors are first rotated into the display
 * frame for the current display rotation, then mapped to the DSU (DS4)
 * fields. Sign conventions were verified against Dolphin's DSU client
 * labels (Accel Up = -Y, Accel Right = -X, Accel Forward = +Z; Gyro Pitch
 * Up = +pitch, Yaw Right = +yaw, Roll Right = +roll) and Cemu's packet
 * layout. A phone lying flat, screen up, reads accel (0, -1, 0) in DSU
 * units at every display rotation. All sign fixes belong in [map] only.
 */
internal object MotionMapping {
    const val GRAVITY = 9.80665f

    /** Rotate a device-frame vector into the display frame for [rotationDegrees] (0/90/180/270). */
    fun toDisplay(x: Float, y: Float, z: Float, rotationDegrees: Int): Triple<Float, Float, Float> {
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        // Exact for quarter turns despite float trig noise.
        val c = when (cos) {
            in 0.999f..1.001f -> 1f
            in -0.001f..0.001f -> 0f
            in -1.001f..-0.999f -> -1f
            else -> cos
        }
        val s = when (sin) {
            in 0.999f..1.001f -> 1f
            in -0.001f..0.001f -> 0f
            in -1.001f..-0.999f -> -1f
            else -> sin
        }
        return Triple(c * x + s * y, -s * x + c * y, z)
    }

    /** Display-frame gyroscope in deg/s, for calibration capture/comparison. */
    fun displayGyroDeg(gyroRadPerSec: Triple<Float, Float, Float>, rotationDegrees: Int): Triple<Float, Float, Float> {
        val (x, y, z) = toDisplay(gyroRadPerSec.first, gyroRadPerSec.second, gyroRadPerSec.third, rotationDegrees)
        val toDeg = 180f / Math.PI.toFloat()
        return Triple(x * toDeg, y * toDeg, z * toDeg)
    }

    /**
     * @param accel device frame, m/s^2
     * @param gyro device frame, rad/s
     * @param gyroBiasDeg stationary bias in display-frame deg/s (calibration)
     * @param sensitivity gyro multiplier
     */
    fun map(
        accel: Triple<Float, Float, Float>,
        gyro: Triple<Float, Float, Float>,
        rotationDegrees: Int,
        gyroBiasDeg: Triple<Float, Float, Float> = Triple(0f, 0f, 0f),
        sensitivity: Float = 1f,
    ): MotionSample {
        val (ax, ay, az) = toDisplay(accel.first, accel.second, accel.third, rotationDegrees)
        val (gx, gy, gz) = displayGyroDeg(gyro, rotationDegrees)
        val pitch = (gx - gyroBiasDeg.first) * sensitivity
        val yaw = -(gz - gyroBiasDeg.third) * sensitivity
        val roll = (gy - gyroBiasDeg.second) * sensitivity
        return MotionSample(
            accelX = -ax / GRAVITY,
            accelY = -az / GRAVITY,
            accelZ = ay / GRAVITY,
            gyroPitch = pitch,
            gyroYaw = yaw,
            gyroRoll = roll,
        )
    }
}
