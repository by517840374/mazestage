package com.example.mazestage.content

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeWorldGeometryTest {
    @Test fun headStaysBackFromForecourtWallsPostsAndClosedGates() {
        val world = MazeWorldGeometry(MazeGenerator.baseline())
        val entrance = world.entrance
        val bounds = entrance.approachBounds
        val spawn = entrance.spawn
        val front = world.move(spawn, 0f, -9f, emptySet())
        assertTrue(front.z >= entrance.doorway.z + HEAD_CLEARANCE)
        assertTrue(world.move(spawn, 9f, 0f, emptySet()).x <= bounds.maxX - HEAD_CLEARANCE)
        assertTrue(world.move(spawn, -9f, 0f, emptySet()).x >= bounds.minX + HEAD_CLEARANCE)
        assertTrue(world.move(spawn, 0f, 9f, emptySet()).z <= bounds.maxZ - HEAD_CLEARANCE)
        val threshold = world.move(entrance.doorway, 2f, 0f, emptySet())
        assertTrue(threshold.x <= entrance.doorway.x + ENTRANCE_HALF_WIDTH - HEAD_CLEARANCE)
        val gate = world.gatePassage(MazeEdge.S_H)
        val stopped = world.move(gate.first.center, 0f, -4f, emptySet())
        assertTrue(stopped.z >= world.passageCenter(gate).z + HEAD_CLEARANCE)
    }

    @Test fun openConnectorsMapIntoWalkableCellsRatherThanTheEntrance() {
        val layout = MazeGenerator.generate(73L).copy(timePassages = emptyMap())
        val now = MazeWorldGeometry(layout)
        val future = MazeWorldGeometry(MazeLayerVariant.future(layout), MazeLayer.FUTURE)
        val edges = MazeEdge.entries.toSet()
        now.setBearingOpen(true)
        for (passage in layout.passages) {
            val middle = now.passageCenter(passage)
            val mapped = MazeLayerMapping.point(now, future, middle, edges)
            assertTrue(future.isWalkable(mapped, edges))
            assertTrue(future.cellAt(mapped) != null)
            if (passage.gate != null) assertEquals(null, now.mappingCell(middle, emptySet()))
        }
    }

    @Test fun forecourtReturnsCloseOffTheFrontOutsideTheDoorInBothLayers() {
        for (seed in 1L..4L) {
            val now = MazeGenerator.generate(seed)
            val worlds = listOf(MazeWorldGeometry(now), MazeWorldGeometry(MazeLayerVariant.future(now), MazeLayer.FUTURE))
            for (world in worlds) {
                val entrance = world.entrance
                val door = entrance.doorway
                val outsideDoor = MazePoint(entrance.spawn.x, door.z - 0.35f)
                assertTrue(entrance.approachBounds.contains(outsideDoor))
                assertFalse(world.isWalkable(outsideDoor, emptySet()))
                assertTrue(world.isWalkable(MazePoint(door.x, outsideDoor.z), emptySet()))

                val walls = world.forecourtWalls(thickness = 0.22f)
                val frontReturn = walls.single { it.alongX && it.center.z < door.z }
                val nearEnd = if (entrance.side == EntranceSide.LEFT) {
                    frontReturn.center.x - frontReturn.length / 2f
                } else {
                    frontReturn.center.x + frontReturn.length / 2f
                }
                val direction = if (entrance.side == EntranceSide.LEFT) 1f else -1f
                assertEquals(door.x + direction * ENTRANCE_HALF_WIDTH, nearEnd, 0.001f)
            }
        }
    }

    @Test fun generatedEntrancesJoinTheStartWithoutOpeningOtherWalls() {
        for (seed in 0L until 128L) {
            val world = MazeWorldGeometry(MazeGenerator.generate(seed))
            val entrance = world.entrance
            assertTrue(world.isWalkable(entrance.spawn, emptySet()))
            assertTrue(world.wallRuns.none { wall ->
                wall.alongX && wall.center.z == entrance.doorway.z &&
                    entrance.doorway.x in (wall.center.x - wall.length / 2f)..(wall.center.x + wall.length / 2f)
            })
            val aligned = world.move(entrance.spawn,
                entrance.doorway.x - entrance.spawn.x, 0f, emptySet())
            assertEquals(entrance.doorway.x, aligned.x, 0.03f)
            val start = world.safePoints.getValue(MazeNode.S)
            val inside = world.move(aligned, 0f, start.z - aligned.z, emptySet())
            assertEquals(start.x, inside.x, 0.03f)
            assertEquals(start.z, inside.z, 0.03f)
            assertEquals(MazeNode.S, world.roomAt(inside))
        }
    }

    @Test fun generatedPassagesMatchCollisionAndVisibleGateLocations() {
        for (seed in 0L until 64L) {
            val layout = MazeGenerator.generate(seed)
            val world = MazeWorldGeometry(layout)
            val bearingKey = layout.bearingPassageKey
            for (passage in world.passages) {
                val layer = world.layout.timePassages[mazePassageKey(passage)]
                val traversable = if (layer == MazeLayer.FUTURE) MazeWorldGeometry(world.layout, layer) else world
                val gate = passage.gate
                val open = if (gate == null) emptySet() else setOf(gate)
                val from = passage.first.center
                val to = passage.second.center
                val crossed = traversable.move(from, to.x - from.x, to.z - from.z, open)
                if (layer != null) {
                    val other = MazeWorldGeometry(world.layout, layer.toggled())
                    assertFalse(other.isWalkable(other.passageCenter(passage), open))
                }
                if (mazePassageKey(passage) == bearingKey) {
                    traversable.setBearingOpen(true)
                    val shoveled = traversable.move(from, to.x - from.x, to.z - from.z, open)
                    assertEquals("seed=$seed passage=$passage", to.x, shoveled.x, 0.03f)
                    assertEquals("seed=$seed passage=$passage", to.z, shoveled.z, 0.03f)
                    traversable.setBearingOpen(false)
                } else {
                    assertEquals("seed=$seed passage=$passage", to.x, crossed.x, 0.03f)
                    assertEquals("seed=$seed passage=$passage", to.z, crossed.z, 0.03f)
                }
                if (gate != null) {
                    val blocked = world.move(from, to.x - from.x, to.z - from.z, emptySet())
                    assertFalse("seed=$seed gate=$gate", world.roomAt(blocked) == passage.second.node)
                }
            }
        }
    }
    @Test fun hiddenReconfigurationClosuresBlockOnlyTheirRemoteConnector() {
        for (seed in 0L until 32L) {
            val world = MazeWorldGeometry(MazeGenerator.generate(seed))
            val change = world.layout.reconfigurations.firstOrNull() ?: continue
            val passage = world.passageByKey(change.closureKey)
            world.setDynamicClosures(setOf(change.closureKey))
            val from = passage.first.center
            val to = passage.second.center
            val blocked = world.move(from, to.x - from.x, to.z - from.z, emptySet())
            assertFalse(
                "seed=$seed closure=${change.closureKey}",
                kotlin.math.abs(blocked.x - to.x) < 0.03f && kotlin.math.abs(blocked.z - to.z) < 0.03f,
            )
            world.setDynamicClosures(emptySet())
            val reopened = world.move(from, to.x - from.x, to.z - from.z, emptySet())
            assertEquals(to.x, reopened.x, 0.03f)
            assertEquals(to.z, reopened.z, 0.03f)
        }
    }

    @Test fun runtimeClosureCheckRejectsAChangeThatWouldStrandTheCurrentObjective() {
        val world = MazeWorldGeometry(MazeGenerator.baseline())
        val start = world.safePoints.getValue(MazeNode.S)
        val objective = world.layout.triggerCells.getValue(MazeTrigger.P1)
        val firstSPassage = world.passages.first {
            it.first.col == 4 && it.first.row == 0 && it.second.col == 4 && it.second.row == 1
        }
        val key = mazePassageKey(firstSPassage)
        assertTrue(world.canReach(start, objective, emptySet()))
        assertFalse(world.canReach(start, objective, emptySet(), key))
    }

    @Test fun replayAdvancesThroughDoorwayAndTimeWallsWithoutTurningBack() {
        val base = MazeGenerator.generate(709L)
        for (side in EntranceSide.entries) {
            val layout = base.copy(entrance = entranceFor(base.safeCells.getValue(MazeNode.S), side))
            val worlds = MazeLayer.entries.associateWith { MazeWorldGeometry(layout, it) }
            var world = worlds.getValue(MazeLayer.NOW)
            var player = layout.entrance.spawn
            var frame = 0
            for (state in MazeState.entries) {
                val trigger = MazeGraph.nextObjective(state)
                val target = world.triggerCenters.getValue(trigger)
                val edges = MazeGraph.openEdges(state)
                while (!world.triggerInside(trigger, player)) {
                    assertTrue("Replay stalled at $side $trigger $player", ++frame < 5000)
                    val path = world.routePath(player, target, edges, planAcrossTime = true)
                    val waypoint = requireNotNull(world.debugWaypoint(player, path))
                    if (!world.isWalkable(waypoint, edges)) {
                        val other = worlds.getValue(world.layer.toggled())
                        assertEquals(player, MazeLayerMapping.destination(world, other, player, edges))
                        world = other
                        continue
                    }
                    val dx = waypoint.x - player.x
                    val dz = waypoint.z - player.z
                    val step = if (frame % 2 == 0) 0.08f else 0.027f
                    val scale = minOf(1f, step / kotlin.math.hypot(dx, dz))
                    val next = world.move(player, dx * scale, dz * scale, edges)
                    if (state == MazeState.T0 && player.z > layout.entrance.doorway.z - 1f) {
                        assertTrue("Replay reversed at $player toward $waypoint", next.z <= player.z)
                    }
                    player = next
                }
            }
        }
    }

    @Test fun routePathUsesTheSameCollisionGraphForEveryCoreObjective() {
        for (seed in 0L until 64L) {
            val world = MazeWorldGeometry(MazeGenerator.generate(seed))
            val segments = listOf(
                world.entrance.spawn to MazeTrigger.P1 to MazeState.T0,
                world.triggerCenters.getValue(MazeTrigger.P1) to MazeTrigger.K to MazeState.T1,
                world.triggerCenters.getValue(MazeTrigger.K) to MazeTrigger.P2 to MazeState.T2,
                world.triggerCenters.getValue(MazeTrigger.P2) to MazeTrigger.P3 to MazeState.T3,
                world.triggerCenters.getValue(MazeTrigger.P3) to MazeTrigger.EXIT to MazeState.T4,
            )
            segments.forEach { (pair, state) ->
                val target = world.triggerCenters.getValue(pair.second)
                val route = world.routePath(pair.first, target, MazeGraph.openEdges(state), planAcrossTime = true)
                assertTrue("seed=$seed trigger=${pair.second} route=$route", route.isNotEmpty())
                assertEquals(target, route.last())
            }
        }
    }

    @Test fun propsBackOntoWallsInWorldCoordinates() {
        val world = MazeWorldGeometry(MazeGenerator.generate(2L))
        for (passage in world.passages) {
            for ((from, to) in listOf(passage.first to passage.second, passage.second to passage.first)) {
                val direction = MazeDirection.entries.single {
                    from.center.x + it.dx * 2f == to.center.x && from.center.z + it.dz * 2f == to.center.z
                }
                assertFalse(world.solidEdge(from, direction))
            }
        }
    }

    @Test fun bearingShortcutBlocksCollisionUntilThePanelIsShoved() {
        for (seed in 0L until 256L) {
            val layout = MazeGenerator.generate(seed)
            val key = layout.bearingPassageKey
            if (key == null) continue
            val world = MazeWorldGeometry(layout)
            val passage = world.passageByKey(requireNotNull(key))
            val anchor = requireNotNull(MazeBearingWall.solidNeighbour(layout, passage))
            assertTrue("seed=$seed anchor distinct", passage.first != anchor && passage.second != anchor)
            assertEquals("seed=$seed anchor region", passage.first.node, anchor.node)
            assertEquals("seed=$seed trigger cell", anchor, world.cellAt(anchor.center))
            val centre = world.passageCenter(passage)
            assertEquals(null, world.mappingCell(centre, emptySet()))

            for ((from, to) in listOf(passage.first to passage.second, passage.second to passage.first)) {
                val closed = world.move(from.center,
                    to.center.x - from.center.x,
                    to.center.z - from.center.z, emptySet())
                assertTrue(
                    "seed=$seed slid through the closed bearing",
                    abs(closed.x - to.center.x) > 0.03f || abs(closed.z - to.center.z) > 0.03f,
                )
            }
            val closedRoute = world.routePath(passage.first.center, passage.second.center, emptySet())
            val routeCells = closedRoute.mapNotNull(world::cellAt)
            val steps = routeCells.zipWithNext { a, b ->
                (a == passage.first && b == passage.second) || (a == passage.second && b == passage.first)
            }
            assertFalse("seed=$seed closed route used the bearing edge", steps.any { it })

            world.setBearingOpen(true)
            assertNotNull(world.mappingCell(centre, emptySet()))
            assertTrue("seed=$seed canReach",
                world.canReach(passage.first.center, passage.second, emptySet()))
            for ((from, to) in listOf(passage.first to passage.second, passage.second to passage.first)) {
                val open = world.move(from.center,
                    to.center.x - from.center.x,
                    to.center.z - from.center.z, emptySet())
                assertEquals("seed=$seed", to.center.x, open.x, 0.03f)
                assertEquals("seed=$seed", to.center.z, open.z, 0.03f)
            }
            world.setBearingOpen(false)
            assertFalse(world.isWalkable(centre, emptySet()))
            assertEquals(null, world.mappingCell(centre, emptySet()))
        }
    }
}
