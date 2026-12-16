package com.example.mazestage.input

import android.view.KeyEvent

internal enum class MazeCommand { SWITCH_LAYER, RESET, TURN_LEFT, TURN_RIGHT }

internal data class MazeKeyboardStick(val x: Float, val y: Float, val tapped: Boolean)

/** Main-thread keyboard bridge between the launch activity and the active maze session. */
internal object MazeDebugKeyboard {
    private enum class Direction(val x: Int, val y: Int) {
        LEFT(-1, 0), RIGHT(1, 0), UP(0, 1), DOWN(0, -1),
    }

    private class Binding(
        val canMove: () -> Boolean,
        val onCommand: (MazeCommand) -> Unit,
    ) {
        val held = mutableSetOf<Direction>()
        val taps = mutableSetOf<Direction>()
    }

    private var current: Binding? = null

    fun bind(canMove: () -> Boolean = { false }, onCommand: (MazeCommand) -> Unit): () -> Unit {
        val binding = Binding(canMove, onCommand)
        current = binding
        return { if (current === binding) current = null }
    }

    fun clearMovement() {
        current?.held?.clear()
        current?.taps?.clear()
    }

    fun sampleMovement(): MazeKeyboardStick? {
        val binding = current ?: return null
        if (!binding.canMove()) {
            clearMovement()
            return null
        }
        if (binding.held.isEmpty() && binding.taps.isEmpty()) return null
        // A key can go down and up between consecutive tracking frames.
        val directions = binding.held + binding.taps
        val tapped = binding.taps.any { it !in binding.held }
        binding.taps.clear()
        return MazeKeyboardStick(directions.sumOf { it.x }.toFloat(), directions.sumOf { it.y }.toFloat(), tapped)
    }

    fun dispatch(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        val binding = current ?: return false
        val command = when (keyCode) {
            KeyEvent.KEYCODE_F6 -> MazeCommand.SWITCH_LAYER
            KeyEvent.KEYCODE_F7 -> MazeCommand.RESET
            else -> null
        }
        if (command != null) {
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) binding.onCommand(command)
            return true
        }
        val direction = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Direction.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Direction.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Direction.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Direction.DOWN
            else -> return false
        }
        if (!binding.canMove()) {
            clearMovement()
            return false
        }
        when (action) {
            KeyEvent.ACTION_DOWN -> if (repeatCount == 0 && binding.held.add(direction)) binding.taps.add(direction)
            KeyEvent.ACTION_UP -> binding.held.remove(direction)
        }
        return true
    }
}
