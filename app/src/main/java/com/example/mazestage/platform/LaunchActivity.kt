package com.example.mazestage.platform

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.mazestage.BuildConfig
import com.example.mazestage.input.MazeDebugKeyboard
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import com.pico.spatial.ui.platform.stub.SpatialStubActivity

private const val HAND_PERMISSION = "com.picovr.permission.HAND_TRACKING"

internal class MazeControls(private val context: Context) {
    private val preferences = context.getSharedPreferences("maze_controls", Context.MODE_PRIVATE)
    private var selected by mutableStateOf(preferences.getBoolean("hands", false))
    var palmSwitch by mutableStateOf(preferences.getBoolean("palm_switch", false))
        private set

    fun togglePalmSwitch() {
        palmSwitch = !palmSwitch
        preferences.edit().putBoolean("palm_switch", palmSwitch).apply()
    }

    var smoothTurning by mutableStateOf(preferences.getBoolean("smooth_turning", false))
        private set
    var mistEnabled by mutableStateOf(preferences.getBoolean("distance_mist", true))
        private set

    var muted by mutableStateOf(preferences.getBoolean("muted", false))
        private set
    var ambience by mutableStateOf(preferences.getInt("ambience", 1).coerceIn(0, 2))
        private set
    var effects by mutableStateOf(preferences.getInt("effects", 2).coerceIn(0, 2))
        private set

    fun toggleMute() {
        muted = !muted
        preferences.edit().putBoolean("muted", muted).apply()
    }

    fun cycleAmbience() {
        ambience = (ambience + 1) % 3
        preferences.edit().putInt("ambience", ambience).apply()
    }

    fun cycleEffects() {
        effects = (effects + 1) % 3
        preferences.edit().putInt("effects", effects).apply()
    }

    fun toggleMist() {
        mistEnabled = !mistEnabled
        preferences.edit().putBoolean("distance_mist", mistEnabled).apply()
    }

    fun selectSmoothTurning(smooth: Boolean) {
        smoothTurning = smooth
        preferences.edit().putBoolean("smooth_turning", smooth).apply()
    }

    private var granted by mutableStateOf(hasPermission())
    private var denied by mutableStateOf(false)
    private var request: (() -> Unit)? = null
    var requesting by mutableStateOf(false)
        private set
    val handsEnabled get() = selected && granted
    val status get() = when {
        requesting -> "请在系统提示中允许手部追踪"
        handsEnabled -> "手势已开启 · 已授权"
        denied || selected -> "手势未授权 · 可用手柄或按钮"
        else -> "手柄或按钮 · 手势未开启"
    }

    private fun hasPermission() = context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun bind(launcher: () -> Unit) {
        request = launcher
        granted = hasPermission()
        if (granted) denied = false
        Log.i("MazeStage", "controls ready hands=$handsEnabled granted=$granted")
    }

    fun unbind(launcher: () -> Unit) {
        if (request === launcher) request = null
    }

    fun setHands(enabled: Boolean) {
        if (requesting) return
        denied = false
        granted = hasPermission()
        if (enabled && !granted) {
            val launch = request
            if (launch == null) {
                denied = true
                return
            }
            requesting = true
            launch()
            return
        }
        selected = enabled
        preferences.edit().putBoolean("hands", enabled).apply()
    }

    fun permissionResult(allowed: Boolean) {
        requesting = false
        granted = allowed && hasPermission()
        denied = !granted
        if (granted) setHands(true)
        Log.i("MazeStage", "hand_permission granted=$granted")
    }
}

private fun ComponentActivity.bindControls() {
    val controls by lazy { (application as SpatialApplication).controls }
    val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        controls.permissionResult(allowed)
    }
    val launch = {
        runOnUiThread {
            try {
                permission.launch(HAND_PERMISSION)
            } catch (failure: RuntimeException) {
                Log.w("MazeStage", "Cannot request hand permission", failure)
                controls.permissionResult(false)
            }
        }
    }
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) = controls.bind(launch)
        override fun onPause(owner: LifecycleOwner) = controls.unbind(launch)
    })
}

class LaunchActivity : SpatialLaunchActivity() {
    init { bindControls() }
}

class MazePlayActivity : SpatialStubActivity() {
    init { bindControls() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (BuildConfig.DEBUG && !hasFocus) MazeDebugKeyboard.clearMovement()
    }

    // Intercept emulator shortcuts before the spatial window consumes them. This is the
    // public Activity callback, marked restricted on the AndroidX compatibility override.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BuildConfig.DEBUG && MazeDebugKeyboard.dispatch(event.keyCode, event.action, event.repeatCount)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
