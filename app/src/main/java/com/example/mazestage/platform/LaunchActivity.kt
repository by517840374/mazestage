package com.example.mazestage.platform

import android.view.KeyEvent
import com.example.mazestage.BuildConfig
import com.example.mazestage.input.MazeDebugKeyboard
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (BuildConfig.DEBUG && !hasFocus) MazeDebugKeyboard.clearMovement()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BuildConfig.DEBUG && MazeDebugKeyboard.dispatch(event.keyCode, event.action, event.repeatCount)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
