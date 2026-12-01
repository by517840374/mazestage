package com.example.mazestage.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeInputTest {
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
