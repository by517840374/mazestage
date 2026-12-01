package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MazeGeometryTest {
    @Test fun startRequiresTurnsAndClosedG1BlocksTheHub() {
        val start = MazeGeometry.safePoints.getValue(MazeNode.S)
        val blockedStraight = MazeGeometry.move(start, 0f, -5f, emptySet())
        assertTrue(blockedStraight.z > -3f)

        val plate = follow(start, emptySet(), 4 to 1, 3 to 1, 3 to 2)
        assertTrue(MazeGeometry.triggerInside(MazeTrigger.P1, plate))
        val closed = MazeGeometry.move(plate, 0f, -2f, emptySet())
        assertTrue(closed.z > -5f)
        val open = follow(plate, setOf(MazeEdge.S_H), 3 to 3)
        assertEquals(MazeNode.H, MazeGeometry.roomAt(open))
    }

    @Test fun leftAndRightLoopsAreRealButW2StillSelectsOneBranch() {
        val hub = MazeGeometry.safePoints.getValue(MazeNode.H)
        val left = MazeGraph.openEdges(MazeState.T2)
        val right = MazeGraph.openEdges(MazeState.T3)
        val a = follow(hub, left, 3 to 3, 2 to 3, 1 to 3, 1 to 4, 1 to 5)
        assertTrue(MazeGeometry.triggerInside(MazeTrigger.K, a))
        val aAlternate = follow(MazePoint(-4f, -6f), left, 2 to 4, 1 to 4)
        assertEquals(-6f, aAlternate.x, 0.03f)
        assertEquals(-8f, aAlternate.z, 0.03f)

        val blockedRight = MazeGeometry.move(MazePoint(2f, -6f), 2f, 0f, left)
        assertTrue(blockedRight.x < 3f)
        val c = follow(hub, right, 5 to 3, 6 to 3, 7 to 3, 7 to 4, 7 to 5)
        assertTrue(MazeGeometry.triggerInside(MazeTrigger.P3, c))
        val blockedLeft = MazeGeometry.move(MazePoint(-2f, -6f), -2f, 0f, right)
        assertTrue(blockedLeft.x > -3f)
    }

    @Test fun exitRequiresG3AndSideDeadEndsCannotCrossWalls() {
        val plate = MazeGeometry.safePoints.getValue(MazeNode.C)
        val beforeP3 = MazeGeometry.move(plate, 0f, -2f, MazeGraph.openEdges(MazeState.T3))
        assertTrue(beforeP3.z > -11f)
        val exit = follow(plate, MazeGraph.openEdges(MazeState.T4),
            7 to 6, 6 to 6, 6 to 7)
        assertTrue(MazeGeometry.triggerInside(MazeTrigger.EXIT, exit))
        assertEquals(MazeNode.E, MazeGeometry.roomAt(exit))

        val deadEnd = MazePoint(8f, -12f)
        assertFalse(MazeGeometry.isWalkable(MazePoint(10f, -12f), MazeGraph.openEdges(MazeState.T4)))
        assertTrue(MazeGeometry.move(deadEnd, 2f, 0f, MazeGraph.openEdges(MazeState.T4)).x < 9f)
    }

    @Test fun visualWallsAndGateCentersComeFromTheSamePassageMap() {
        assertEquals(23, MazeGeometry.cells.size)
        assertEquals(4, MazeGeometry.passages.count { it.gate != null })
        for (edge in MazeEdge.entries) {
            val gate = MazeGeometry.gatePassage(edge)
            val center = MazeGeometry.passageCenter(gate)
            assertTrue(abs(gate.first.center.x - gate.second.center.x) == 2f ||
                abs(gate.first.center.z - gate.second.center.z) == 2f)
            assertFalse(MazeGeometry.wallRuns.any { run ->
                run.alongX == MazeGeometry.passageAlongX(gate) &&
                    if (run.alongX) abs(run.center.z - center.z) < 0.01f &&
                        abs(run.center.x - center.x) < run.length / 2f
                    else abs(run.center.x - center.x) < 0.01f &&
                        abs(run.center.z - center.z) < run.length / 2f
            })
        }
    }

    private fun follow(start: MazePoint, open: Set<MazeEdge>, vararg cells: Pair<Int, Int>): MazePoint {
        var point = start
        for ((col, row) in cells) {
            val target = MazePoint((col - 4) * 2f, row * -2f)
            point = MazeGeometry.move(point, target.x - point.x, target.z - point.z, open)
            assertEquals("Cannot reach cell ($col,$row)", target.x, point.x, 0.03f)
            assertEquals("Cannot reach cell ($col,$row)", target.z, point.z, 0.03f)
        }
        return point
    }
}
