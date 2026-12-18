package com.example.mazestage.input

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MazePalmGestureTest {
    private val hands = MazeHandInput()
    private val center = Vector3(0.15f, 1.2f, -0.4f)
    private val head = Vector3(0f, 1.55f, 0f)
    private val open = PalmPose(center, open = true, fist = false)
    private val closed = PalmPose(center, open = false, fist = true)

    private fun pose(tipOffset: Float, side: Float = 1f, missing: Int = 0): HandPose {
        val rotation = Quat(Vector3(0f, 1f, 0f), 0f)
        val tips = listOf(Index.INDEX_TIP, Index.MIDDLE_TIP, Index.RING_TIP, Index.LITTLE_TIP)
        return HandPose(Index.entries.map { joint ->
            val position = when (joint) {
                Index.PALM -> center
                Index.WRIST -> center + Vector3(0f, 0f, 0.045f)
                Index.INDEX_PROXIMAL -> center + Vector3(0.03f * side, 0f, -0.04f)
                Index.LITTLE_PROXIMAL -> center + Vector3(-0.03f * side, 0f, -0.04f)
                in tips.drop(missing) -> center + Vector3(0f, 0f, -tipOffset)
                else -> Vector3.ZERO
            }
            HandJoint(position, rotation, joint)
        })
    }

    private fun frame(time: Long, pose: PalmPose?, left: Float = 0.07f) {
        hands.update(left, 0.07f, 0.07f, time, palmMode = true, palmPose = pose)
    }

    private fun preview() {
        for (time in 0L..200L step 100) frame(time, open)
        assertNull(hands.palm.preview)
        frame(300, open)
        assertEquals(center, hands.palm.preview)
    }

    @Test fun rightPalmGeometryRejectsFacingHeadPinchAndBadTracking() {
        assertEquals(open, pose(0.11f).timePalm(head, false))
        assertEquals(closed, pose(0.035f, missing = 1).timePalm(head, false))
        assertNull(pose(0.035f, missing = 2).timePalm(head, false))
        assertNull(pose(0.11f, side = -1f).timePalm(head, false))
        assertNull(pose(0.11f).timePalm(center + Vector3(0f, 0.6f, 0.25f), false))
        assertNull(pose(0.11f).timePalm(head, true, allowFist = true))
        assertNull(pose(1.5f).timePalm(head, false))
    }

    @Test fun naturalFistMayTouchIndexOnlyAfterPreview() {
        val fist = pose(0.035f)
        assertNull(fist.timePalm(head, true))
        preview()
        assertNull(pose(0.11f).timePalm(head, true, allowFist = true))
        // The thumb can touch the index while the fingers are still curling.
        frame(350, pose(0.062f).timePalm(head, true, allowFist = hands.palm.preview != null))
        assertEquals(center, hands.palm.preview)
        assertFalse(hands.consumeSwitch(350))
        for (time in listOf(400L, 460L, 520L)) {
            frame(time, fist.timePalm(head, true, allowFist = hands.palm.preview != null))
        }
        assertTrue(hands.consumeSwitch(520))
        assertFalse(hands.consumeSwitch(550))
    }

    @Test fun stableOpenThenFistSwitchesExactlyOnceAndRearms() {
        preview()
        frame(400, closed)
        frame(519, closed)
        assertFalse(hands.consumeSwitch(519))
        frame(520, closed)
        assertTrue(hands.consumeSwitch(520))
        assertFalse(hands.consumeSwitch(520))
        for (time in 600L..1300L step 100) frame(time, closed)
        assertFalse(hands.consumeSwitch(1300))
        for (time in 1400L..1700L step 100) frame(time, open)
        frame(1800, closed)
        frame(1920, closed)
        assertTrue(hands.consumeSwitch(1920))
    }

    @Test fun movementPinchesAndClicksAreSuppressedDuringPreview() {
        frame(0, null)
        for (time in 100L..500L step 100) frame(time, null, 0.015f)
        assertTrue(hands.forward(500) > 0f)
        for (time in 600L..900L step 100) frame(time, open, 0.015f)
        assertEquals(0f, hands.forward(900), 0f)
        assertFalse(hands.acceptsClick(900))
        for (time in 1000L..1400L step 100) {
            hands.update(0.015f, 0.07f, 0.015f, time, rightLateral = time / 1000f, palmMode = true, palmPose = closed)
        }
        assertEquals(0f, hands.turnDegrees(1400, false), 0f)
        frame(1450, null, 0.015f)
        assertFalse(hands.consumeSwitch(1450))
        assertFalse(hands.acceptsClick(1500))
        assertTrue(hands.acceptsClick(1750))
        assertEquals(0f, hands.forward(1750), 0f)
    }

    @Test fun stalePreviewReleasesClicksAfterGuardInterval() {
        preview()
        frame(400, closed)
        assertFalse(hands.acceptsClick(560))
        assertNull(hands.palm.preview)
        assertTrue(hands.acceptsClick(651))
        assertFalse(hands.consumeSwitch(651))
    }

    @Test fun timeoutLoweringPauseAndMissingFramesCancel() {
        preview()
        for (time in 400L..3800L step 100) frame(time, open)
        assertNull(hands.palm.preview)
        frame(3900, null)
        for (time in 4000L..4300L step 100) frame(time, open)
        assertEquals(center, hands.palm.preview)
        frame(4400, closed.copy(center = center + Vector3(0f, -0.14f, 0f)))
        assertNull(hands.palm.preview)
        hands.clear()
        preview()
        frame(400, closed)
        hands.clear()
        for (time in 500L..1000L step 100) frame(time, closed)
        assertFalse(hands.consumeSwitch(1000))
        hands.clear()
        preview()
        frame(400, closed)
        frame(520, closed)
        assertFalse(hands.consumeSwitch(671))
    }

    @Test fun movingOpenHandAndMiddlePinchCannotSwitchInPalmMode() {
        for (time in 0L..500L step 100) {
            frame(time, open.copy(center = center + Vector3(time / 1000f, 0f, 0f)))
        }
        assertNull(hands.palm.preview)
        for (time in 600L..1000L step 100) frame(time, closed)
        assertFalse(hands.consumeSwitch(1000))
        frame(1100, null)
        for (time in 1200L..1700L step 100) hands.update(0.07f, 0.015f, 0.07f, time, palmMode = true)
        assertFalse(hands.consumeSwitch(1700))
    }

    @Test fun missingPalmCenterCannotProduceAGestureAtTrackingOrigin() {
        val joints = pose(0.11f).handJoints.map { joint ->
            HandJoint(joint.position - center, joint.rotation, joint.index)
        }
        assertNull(HandPose(joints).timePalm(head - center, false))
    }
}
