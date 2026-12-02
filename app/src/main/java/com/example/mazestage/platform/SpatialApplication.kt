package com.example.mazestage.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.example.mazestage.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch { mainApp(this, this@SpatialApplication) }
    }
}
