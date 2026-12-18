package com.example.mazestage.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeHandInputTest {
    private val hands = MazeHandInput()
    private val open = 0.07f
    private val closed = 0.016f

    private fun frame(time: Long, left: Float? = open, middle: Float? = open, index: Float? = open) {
        hands.update(left, middle, index, time)
    }

    @Test fun heldPinchAtEntryAndShortMenuClicksDoNotStartWalking() {
        for (time in 0L..600L step 100) frame(time, closed)
        assertEquals(0f, hands.forward(600), 0f)
        frame(700)
        frame(800, closed)
        frame(900, closed)
        frame(1000)
        assertEquals(0f, hands.forward(1000), 0f)
    }

    @Test fun forwardWalksAtFullSpeedFromTheFirstFrameAndStopsOnRelease() {
        frame(0)
        for (time in 100L..400L step 100) frame(time, closed)
        assertEquals(1f, hands.forward(400), 0f)
        for (time in 500L..800L step 100) frame(time, 0.028f)
        assertEquals(1f, hands.forward(800), 0f)
        frame(820)
        assertEquals(0f, hands.forward(820), 0f)
    }

    @Test fun missingOrStaleFramesDisarmMovementUntilRelease() {
        frame(0)
        for (time in 100L..600L step 100) frame(time, closed)
        assertTrue(hands.forward(600) > 0f)
        assertEquals(0f, hands.forward(751), 0f)
        for (time in 800L..1300L step 100) frame(time, closed)
        assertEquals(0f, hands.forward(1300), 0f)
        frame(1400)
        for (time in 1500L..1900L step 100) frame(time, closed)
        assertTrue(hands.forward(1900) > 0f)
        frame(1950, null)
        assertEquals(0f, hands.forward(1950), 0f)
    }

    @Test fun rightIndexClicksAndFistsCannotSwitchLayers() {
        frame(0)
        for (time in 100L..800L step 100) frame(time, middle = closed, index = closed)
        assertFalse(hands.consumeSwitch(800))
        for (time in 900L..1500L step 100) frame(time, middle = closed)
        assertFalse(hands.consumeSwitch(1500))
    }

    @Test fun middlePinchSwitchesOnceUntilReleasedAndClearsWalking() {
        frame(0)
        for (time in 100L..400L step 100) frame(time, closed, closed)
        assertFalse(hands.consumeSwitch(400))
        frame(450, closed, closed)
        assertTrue(hands.consumeSwitch(450))
        assertEquals(0f, hands.forward(450), 0f)
        for (time in 500L..1000L step 100) frame(time, closed, closed)
        assertFalse(hands.consumeSwitch(1000))
        frame(1100)
        for (time in 1200L..1600L step 100) frame(time, middle = closed)
        assertTrue(hands.consumeSwitch(1600))
    }

    @Test fun pauseAndExpiredFramesDiscardQueuedCommands() {
        frame(0)
        for (time in 100L..500L step 100) frame(time, middle = closed)
        assertFalse(hands.consumeSwitch(700))
        frame(800)
        for (time in 900L..1300L step 100) frame(time, middle = closed)
        hands.clear()
        assertFalse(hands.consumeSwitch(1300))
        assertFalse(hands.tracked)
    }

    @Test fun rightHandAloneDoesNotReportWalkingReady() {
        frame(0, left = null)
        assertTrue(hands.tracked)
        assertFalse(hands.readyToWalk)
        frame(40)
        assertTrue(hands.readyToWalk)
        hands.forward(200)
        assertFalse(hands.readyToWalk)
    }

    @Test fun pinchFallbackRequiresReleaseAndStopsOnInvalidData() {
        fun pinch(time: Long, value: Float) = hands.update(null, null, null, time, value)
        for (time in 0L..400L step 100) pinch(time, 1f)
        assertFalse(hands.readyToWalk)
        pinch(500, 0.1f)
        for (time in 600L..900L step 100) pinch(time, 0.95f)
        assertTrue(hands.forward(900) > 0f)
        pinch(920, Float.NaN)
        assertEquals(0f, hands.forward(920), 0f)
    }

    private fun drag(time: Long, position: Float?, gap: Float = closed, middle: Float = open, left: Float = open) {
        hands.update(left, middle, gap, time, rightLateral = position)
    }

    @Test fun rightIndexDragSnapsOnceThenRearmsAtCenterWithoutStoppingLeftHand() {
        drag(0, 0.2f, open)
        for (time in 100L..400L step 100) drag(time, 0.2f, left = closed)
        drag(420, 0.22f, left = closed)
        assertEquals(0f, hands.turnDegrees(420, false), 0f)
        drag(440, 0.26f, left = closed)
        assertEquals(30f, hands.turnDegrees(440, false), 0f)
        assertEquals(0f, hands.turnDegrees(460, false), 0f)
        assertTrue(hands.forward(460) > 0f)
        drag(480, 0.2f)
        drag(500, 0.14f)
        assertEquals(-30f, hands.turnDegrees(500, false), 0f)
        assertFalse(hands.consumeSwitch(500))
        drag(530, 0.14f, open)
        assertFalse(hands.acceptsClick(540))
        assertTrue(hands.acceptsClick(800))
    }

    @Test fun shortClicksFistsAndLossOfTrackingCannotTurn() {
        drag(0, 0.1f, open)
        drag(50, 0.1f)
        drag(150, 0.23f)
        assertEquals(0f, hands.turnDegrees(150, false), 0f)
        drag(180, 0.23f, open)
        assertTrue(hands.acceptsClick(180))
        for (time in 200L..600L step 100) drag(time, time / 1000f, middle = closed)
        assertEquals(0f, hands.turnDegrees(600, false), 0f)
        assertFalse(hands.consumeSwitch(600))
        drag(650, 0.1f, open)
        for (time in 700L..1000L step 100) drag(time, 0.1f)
        drag(1050, null)
        for (time in 1100L..1500L step 100) drag(time, 0.3f)
        assertEquals(0f, hands.turnDegrees(1500, false), 0f)
    }

    @Test fun smoothTurnScalesWithOffsetAndStopsAtReleaseOrTimeout() {
        drag(0, 0.1f, open)
        for (time in 100L..400L step 100) drag(time, 0.1f)
        hands.turnDegrees(400, true)
        drag(450, 0.19f)
        assertEquals(1.5f, hands.turnDegrees(450, true), 0.001f)
        drag(500, 0.35f)
        assertEquals(3f, hands.turnDegrees(500, true), 0.001f)
        drag(550, 0.35f, open)
        assertEquals(0f, hands.turnDegrees(550, true), 0f)
        for (time in 600L..900L step 100) drag(time, 0.1f)
        drag(950, -0.1f)
        assertEquals(-3f, hands.turnDegrees(950, true), 0.001f)
        assertEquals(0f, hands.turnDegrees(1200, true), 0f)
    }

    @Test fun stepIsBoundedAndCannotQueueOrResumeAfterPause() {
        val step = MazeStepInput()
        assertFalse(step.active(0))
        step.request(100)
        step.request(390)
        assertTrue(step.active(400))
        assertFalse(step.active(420))
        step.request(500)
        step.cancel()
        assertFalse(step.active(510))
    }
}
