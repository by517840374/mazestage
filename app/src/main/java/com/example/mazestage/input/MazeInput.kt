package com.example.mazestage.input

import android.view.KeyEvent

internal enum class MazeCommand { SWITCH_LAYER, RESET }

/** Main-thread keyboard bridge between the launch activity and the active maze session. */
internal object MazeDebugKeyboard {
    private var receiver: ((MazeCommand) -> Unit)? = null

    fun bind(onCommand: (MazeCommand) -> Unit): () -> Unit {
        receiver = onCommand
        return { if (receiver === onCommand) receiver = null }
    }

    fun dispatch(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        val onCommand = receiver ?: return false
        val command = when (keyCode) {
            KeyEvent.KEYCODE_F6 -> MazeCommand.SWITCH_LAYER
            KeyEvent.KEYCODE_F7 -> MazeCommand.RESET
            else -> return false
        }
        if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) onCommand(command)
        return true
    }
}
