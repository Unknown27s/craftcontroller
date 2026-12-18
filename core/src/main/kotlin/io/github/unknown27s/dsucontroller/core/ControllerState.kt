package io.github.unknown27s.dsucontroller.core

/** Protocol button positions, not Android key codes. */
enum class PadButton(val bank: Int, val mask: Int, val analogOffset: Int? = null) {
    LEFT(0, 128, 24), DOWN(0, 64, 25), RIGHT(0, 32, 26), UP(0, 16, 27),
    OPTIONS(0, 8), R3(0, 4), L3(0, 2), SHARE(0, 1),
    Y(1, 16, 31), B(1, 32, 30), A(1, 64, 29), X(1, 128, 28),
    R1(1, 8, 32), L1(1, 4, 33), R2(1, 2, 34), L2(1, 1, 35), HOME(2, 1),
}

/**
 * DSU motion values in wire units: accelerometer in g, gyroscope in deg/s
 * as pitch/yaw/roll. All zero means a stationary controller.
 */
data class MotionSample(
    val accelX: Float = 0f,
    val accelY: Float = 0f,
    val accelZ: Float = 0f,
    val gyroPitch: Float = 0f,
    val gyroYaw: Float = 0f,
    val gyroRoll: Float = 0f,
)

/** Immutable snapshot. Triggers are 0f..1f analog pressure. */
data class ControllerState(
    val buttons: Set<PadButton> = emptySet(),
    val leftX: Int = 128,
    val leftY: Int = 128,
    val rightX: Int = 128,
    val rightY: Int = 128,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
    val motion: MotionSample = MotionSample(),
) {
    /** Copy with motion replaced; touch/buttons/triggers are preserved. */
    fun withMotion(sample: MotionSample): ControllerState = copy(motion = sample)
}
