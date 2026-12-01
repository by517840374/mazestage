package com.example.mazestage.content

import kotlin.math.sqrt

enum class WalkPace(val metersPerSecond: Float) {
    STANDARD(1.35f),
    COMFORT(0.75f);

    fun toggled(): WalkPace = if (this == STANDARD) COMFORT else STANDARD
}

/** Horizontal stick movement in map coordinates; positive stick Y means forward. */
object MazeLocomotion {
    private const val STICK_DEADZONE = 0.2f

    fun stickDelta(
        stickX: Float,
        stickY: Float,
        forwardX: Float,
        forwardZ: Float,
        deltaSeconds: Float,
        pace: WalkPace,
    ): MazePoint {
        if (!stickX.isFinite() || !stickY.isFinite() ||
            !forwardX.isFinite() || !forwardZ.isFinite() || !deltaSeconds.isFinite()
        ) return MazePoint(0f, 0f)

        val x = stickX.coerceIn(-1f, 1f)
        val y = stickY.coerceIn(-1f, 1f)
        val length = sqrt(x * x + y * y)
        if (length <= STICK_DEADZONE || deltaSeconds <= 0f) return MazePoint(0f, 0f)

        val strength = ((length.coerceAtMost(1f) - STICK_DEADZONE) / (1f - STICK_DEADZONE))
        val distance = strength * pace.metersPerSecond * deltaSeconds
        val sideways = x / length
        val forward = y / length
        return MazePoint(
            (-forwardZ * sideways + forwardX * forward) * distance,
            (forwardX * sideways + forwardZ * forward) * distance,
        )
    }
}
