package com.example.mazestage.content

import kotlin.math.abs

/** Only replan on a change of cell, objective, era or blocked passages. */
internal class MazeGuide {
    private var lastCell: MazeCell? = null
    private var lastState: MazeState? = null
    private var lastWorld: MazeWorldGeometry? = null
    private var lastClosures: Set<String> = emptySet()
    private var next: MazePoint? = null
    private var needsSwitch = false

    fun hint(world: MazeWorldGeometry, state: MazeState, player: MazePoint, facing: MazePoint): String {
        val cell = world.cellAt(player)
        if (cell == null) {
            return if (world.entrance.approachBounds.contains(player)) {
                "沿地面引导线穿过石门，看到蓝墙先停步"
            } else "穿过门框再转向"
        }
        if (cell != lastCell || state != lastState || world !== lastWorld || lastClosures != world.closedPassageKeys) {
            lastCell = cell
            lastState = state
            lastWorld = world
            lastClosures = world.closedPassageKeys
            val goal = world.triggerCenters.getValue(MazeGraph.nextObjective(state))
            val edges = MazeGraph.openEdges(state)
            val path = world.routePath(cell.center, goal, edges, planAcrossTime = true)
            next = path.getOrNull(1)
            needsSwitch = next?.let { !world.isWalkable(it, edges) } == true
        }
        if (needsSwitch) {
            return if (world.layer == MazeLayer.NOW) "蓝墙挡路 · 停步，切到未来再通过"
            else "橙墙挡路 · 停步，切回现在再通过"
        }
        val destination = next ?: return "走到目标中央，停步等机关响应"
        val dx = destination.x - cell.center.x
        val dz = destination.z - cell.center.z
        val forward = facing.x * dx + facing.z * dz
        val right = facing.x * dz - facing.z * dx
        return when {
            forward < -0.92f -> "转身，沿来路返回"
            abs(right) > 0.38f -> if (right > 0f) "向右转，对准通道" else "向左转，对准通道"
            else -> "沿前方通道走"
        }
    }
}
