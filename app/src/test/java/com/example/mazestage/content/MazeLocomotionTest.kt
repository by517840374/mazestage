package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class MazeLocomotionTest {
    @Test
    fun gentleStickMovementStartsAtZeroAndStaysSlowerThanFullTilt() {
        val idle = MazeLocomotion.stickDelta(0.1f, 0.1f, 0f, -1f, 1f, WalkPace.STANDARD)
        assertEquals(MazePoint(0f, 0f), idle)

        val gentle = MazeLocomotion.stickDelta(0f, 0.3f, 0f, -1f, 1f, WalkPace.STANDARD)
        val full = MazeLocomotion.stickDelta(0f, 1f, 0f, -1f, 1f, WalkPace.STANDARD)
        assertEquals(1.35f, -full.z, 0.0001f)
        assertEquals(0f, full.x, 0.0001f)
        assertTrue(gentle.z < 0f && gentle.z > full.z)
    }

    @Test
    fun comfortPaceAndDiagonalInputRespectSpeedLimit() {
        val standard = MazeLocomotion.stickDelta(1f, 1f, 0f, -1f, 1f, WalkPace.STANDARD)
        val comfort = MazeLocomotion.stickDelta(1f, 1f, 0f, -1f, 1f, WalkPace.COMFORT)
        assertEquals(1.35f, sqrt(standard.x * standard.x + standard.z * standard.z), 0.0001f)
        assertEquals(0.75f, sqrt(comfort.x * comfort.x + comfort.z * comfort.z), 0.0001f)
        assertEquals(WalkPace.COMFORT, WalkPace.STANDARD.toggled())
    }

    @Test
    fun stickDirectionFollowsHeadsetHeading() {
        val forward = MazeLocomotion.stickDelta(0f, 1f, 1f, 0f, 1f, WalkPace.STANDARD)
        val right = MazeLocomotion.stickDelta(1f, 0f, 1f, 0f, 1f, WalkPace.STANDARD)
        assertEquals(MazePoint(1.35f, 0f), forward)
        assertEquals(MazePoint(0f, 1.35f), right)
    }
}
