package com.example.mazestage.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeInputTest {
    @Test fun arrowsHoldAndReleaseAndAQuickTapSurvivesUntilSampled() {
        val unbind = MazeDebugKeyboard.bind(canMove = { true }) { }
        try {
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_DOWN, 0))
            assertEquals(MazeKeyboardStick(0f, 1f, false), MazeDebugKeyboard.sampleMovement())
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 0)
            assertEquals(MazeKeyboardStick(1f, 1f, false), MazeDebugKeyboard.sampleMovement())
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.ACTION_UP, 0)
            assertEquals(MazeKeyboardStick(1f, 0f, false), MazeDebugKeyboard.sampleMovement())
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP, 0)
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 0)
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN, 1)
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP, 0)
            assertEquals(MazeKeyboardStick(0f, -1f, true), MazeDebugKeyboard.sampleMovement())
            assertNull(MazeDebugKeyboard.sampleMovement())
        } finally {
            unbind()
        }
    }

    @Test fun movementDoesNotSurvivePauseOrFocusLoss() {
        var allowed = true
        val unbind = MazeDebugKeyboard.bind(canMove = { allowed }) { }
        try {
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, 0)
            allowed = false
            assertNull(MazeDebugKeyboard.sampleMovement())
            assertFalse(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, 0))
            allowed = true
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, 1)
            assertNull(MazeDebugKeyboard.sampleMovement())
            MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, 0)
            MazeDebugKeyboard.clearMovement()
            assertNull(MazeDebugKeyboard.sampleMovement())
        } finally {
            unbind()
        }
    }

    @Test fun debugKeysDispatchOncePerPressAndLeaveUnrelatedKeysAlone() {
        val commands = mutableListOf<MazeCommand>()
        val unbind = MazeDebugKeyboard.bind { commands += it }
        try {
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F6, KeyEvent.ACTION_DOWN, 0))
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F6, KeyEvent.ACTION_DOWN, 1))
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F6, KeyEvent.ACTION_UP, 0))
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F7, KeyEvent.ACTION_DOWN, 0))
            assertFalse(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_W, KeyEvent.ACTION_DOWN, 0))
            assertEquals(listOf(MazeCommand.SWITCH_LAYER, MazeCommand.RESET), commands)
        } finally {
            unbind()
        }
        assertFalse(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F6, KeyEvent.ACTION_DOWN, 0))
    }

    @Test fun disposingTheOldSessionLeavesTheNewBindingActive() {
        val disposeOld = MazeDebugKeyboard.bind { error("Old session received input") }
        val commands = mutableListOf<MazeCommand>()
        val disposeNew = MazeDebugKeyboard.bind { commands += it }
        try {
            disposeOld()
            assertTrue(MazeDebugKeyboard.dispatch(KeyEvent.KEYCODE_F7, KeyEvent.ACTION_DOWN, 0))
            assertEquals(listOf(MazeCommand.RESET), commands)
        } finally {
            disposeNew()
        }
    }
}
