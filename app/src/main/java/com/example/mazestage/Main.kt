package com.example.mazestage

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.mazestage.content.ExpeditionLog
import com.example.mazestage.content.HomeStage
import com.example.mazestage.content.MazeHomeState
import com.example.mazestage.platform.MazePlayActivity
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage

internal const val MAZE_MENU_WINDOW = "MazeMenu"
internal const val MAZE_LOG_WINDOW = "MazeLog"
internal const val MAZE_PLAY_STAGE = "MazePlay"

fun mainApp(scope: SpatialAppScope, context: Context) =
    with(scope) {
        val home by lazy { MazeHomeState(context.applicationContext) }
        DefaultWindowContainer {
            PicoTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFE3EAE4))) {
                    HomeStage(home, immersive = false)
                }
            }
        }
        WindowContainer(
            id = MAZE_LOG_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(640.dp, 560.dp),
        ) {
            PicoTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFE3EAE4))) {
                    ExpeditionLog(home)
                }
            }
        }
        Stage(id = MAZE_PLAY_STAGE, targetActivity = MazePlayActivity::class.java) {
            PicoTheme {
                HomeStage(home, immersive = true)
            }
        }
    }

