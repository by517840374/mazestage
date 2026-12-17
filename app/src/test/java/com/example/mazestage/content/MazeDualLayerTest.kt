package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeDualLayerTest {
    @Test fun firstVisitUsesTheSameUnscoredRouteAndGuidesBothSidesOfTheWall() {
        val first = firstVisit()
        assertTrue(first.guided && first.challenge && first.profileId == null)
        assertEquals("71437c", first.layout.fingerprint.take(6))
        assertEquals(first.level, firstVisit().level)
        val now = MazeWorldGeometry(first.layout)
        val future = MazeWorldGeometry(first.layout, MazeLayer.FUTURE)
        val start = first.layout.safePoints.getValue(MazeNode.S)
        val forward = MazePoint(0f, -1f)
        val guide = MazeGuide()
        assertTrue(guide.hint(now, MazeState.T0, start, forward).contains("切到未来"))
        assertTrue(guide.hint(future, MazeState.T0, start, forward).contains("前方"))
        val fork = future.move(start, 0f, -2f, emptySet())
        assertTrue(guide.hint(future, MazeState.T0, fork, forward).contains("右转"))
        assertTrue(guide.hint(future, MazeState.T0, fork, MazePoint(1f, 0f)).contains("前方"))
        assertTrue(guide.hint(now, MazeState.T0, fork, forward).contains("右转"))
    }

    @Test fun sharedStateRecoversMissingLinksWhenKeyWasCollectedInFuture() {
        val links = MazeCrossLayerPlan.links(firstVisit().layout)
        val model = MazeModel()
        assertTrue(MazeCrossLayerPlan.earnedLinks(links, model.state).isEmpty())
        model.restore(MazeCheckpoint(MazeState.T1, MazeNode.A, layer = MazeLayer.FUTURE))
        val first = links.single { it.sourceTrigger == MazeTrigger.P1 }
        assertEquals(setOf(first.id), MazeCrossLayerPlan.earnedLinks(links, model.state))
        model.observeTrigger(MazeTrigger.K, true, true, 1L)
        val both = links.map { it.id }.toSet()
        assertEquals(both, MazeCrossLayerPlan.earnedLinks(links, model.state))
        for (state in listOf(MazeState.T2, MazeState.T3, MazeState.T4)) {
            model.restore(MazeCheckpoint(state, MazeNode.H, layer = MazeLayer.FUTURE))
            assertEquals(both, MazeCrossLayerPlan.earnedLinks(links, model.state))
        }
    }

    @Test
    fun futureVariantIsDeterministicAndKeepsCoreContract() {
        val now = MazeGenerator.generate(912345L)
        val futureA = MazeLayerVariant.future(now)
        val futureB = MazeLayerVariant.future(now)

        assertEquals(futureA.fingerprint, futureB.fingerprint)
        assertTrue(futureA.cells.size in 23..72)
        assertEquals(now.passages, futureA.passages)
        assertEquals(now.entrance, futureA.entrance)
        assertTrue(now.timePassages.values.containsAll(MazeLayer.entries))
        assertEquals(now.triggerCells.keys, futureA.triggerCells.keys)
        assertEquals(now.safeCells.keys, futureA.safeCells.keys)
        assertEquals(now.passages.count { it.gate != null }, futureA.passages.count { it.gate != null })
        assertEquals(now.fingerprint, futureA.fingerprint)
        assertNotEquals(now.fingerprint, now.copy(timePassages = emptyMap()).fingerprint)
        assertTrue(futureA.minimumSolutionSteps >= 28)
    }

    @Test
    fun logicalCellIdsMapEveryCellAcrossLayers() {
        val now = MazeGenerator.generate(-7123L)
        val future = MazeLayerVariant.future(now)
        val nowIds = MazeLogicalCells.ids(now).values.toSet()
        val futureIds = MazeLogicalCells.ids(future).values.toSet()

        assertEquals(now.cells.size, MazeLogicalCells.ids(now).size)
        assertTrue(nowIds.intersect(futureIds).isNotEmpty())
        now.cells.forEach { source ->
            val mapped = MazeLayerMapping.point(
                MazeWorldGeometry(now), MazeWorldGeometry(future), source.center,
            )
            val target = MazeWorldGeometry(future).cellAt(mapped)
            assertTrue(target != null)
            assertEquals(source.node, requireNotNull(target).node)
        }
    }

    @Test
    fun futureGeometryUsesIndependentCoordinatesAndLegacyClosureKeysStillWork() {
        val now = MazeGenerator.generate(43L).copy(timePassages = emptyMap())
        val future = MazeLayerVariant.future(now)
        val nowWorld = MazeWorldGeometry(now)
        val futureWorld = MazeWorldGeometry(future)
        assertNotEquals(nowWorld.triggerCenters, futureWorld.triggerCenters)

        val change = now.reconfigurations.first()
        futureWorld.setDynamicClosures(setOf(change.id))
        val futureChange = future.reconfigurations.first { it.id == change.id }
        val blocked = futureWorld.passageCenter(futureWorld.passageByKey(futureChange.closureKey))
        val openEdges = MazeGraph.openEdges(MazeState.T4)
        assertTrue(!futureWorld.isWalkable(blocked, openEdges))

        // A legacy checkpoint stores the local passage key; it remains accepted.
        nowWorld.setDynamicClosures(setOf(change.closureKey))
        val local = nowWorld.passageCenter(nowWorld.passageByKey(change.closureKey))
        assertTrue(!nowWorld.isWalkable(local, openEdges))
    }

    @Test
    fun crossLayerPlanIsDeterministicAndTargetsResolvableLogicalCells() {
        val now = MazeGenerator.generate(88L)
        val future = MazeLayerVariant.future(now)
        val linksA = MazeCrossLayerPlan.links(now)
        val linksB = MazeCrossLayerPlan.links(now)

        assertEquals(linksA, linksB)
        assertEquals(setOf("now_p1_future_h", "now_k_future_c"), linksA.map { it.id }.toSet())
        assertEquals(2, linksA.map { it.hintId }.toSet().size)
        assertTrue(linksA.all { it.effectPassageKey != null })
        linksA.forEach { link ->
            assertTrue(now.safeCells.containsKey(link.targetNode))
            assertTrue(future.safeCells.containsKey(link.targetNode))
            assertTrue(link.sourceLayer == MazeLayer.NOW)
            assertTrue(link.targetLayer == MazeLayer.FUTURE)
        }
        // Links are hints only; the core graph still controls gate opening.
        assertEquals(emptySet<MazeEdge>(), MazeGraph.openEdges(MazeState.T0))
    }

    @Test
    fun dualLayerProductGraphPreservesTheCoreRouteAcrossGeneratedSeeds() {
        (0L until 64L).forEach { seed ->
            val layout = MazeGenerator.generate(seed)
            val errors = MazeDualLayerValidator.validate(layout)
            assertTrue(
                "seed=$seed $errors",
                errors.isEmpty(),
            )
        }
    }

    @Test fun neitherLayerAloneCanSolveTheFirstPuzzleAndBothTogetherWorkAfterClosures() {
        for (seed in 0L until 32L) {
            val layout = MazeLayoutCodec.decode(MazeLayoutCodec.encode(MazeGenerator.generate(seed)))
            val start = layout.safePoints.getValue(MazeNode.S)
            val firstPlate = layout.triggerCells.getValue(MazeTrigger.P1)
            val worlds = MazeLayer.entries.associateWith { MazeWorldGeometry(layout, it) }
            for (world in worlds.values) {
                assertTrue(!world.canReach(start, firstPlate, emptySet()))
                world.setCrossLayerEffects(emptySet())
                world.setDynamicClosures(layout.reconfigurations.map { it.id }.toSet())
            }
            var world = worlds.getValue(MazeLayer.NOW)
            assertEquals(3, layout.stars.size)
            for (star in layout.stars) {
                val state = when (star.node) {
                    MazeNode.S -> MazeState.T0
                    MazeNode.A -> MazeState.T1
                    MazeNode.C -> MazeState.T3
                    else -> error("Unexpected star location: $star")
                }
                val edges = MazeGraph.openEdges(state)
                assertTrue("seed=$seed star=$star", world.canReach(start, star, edges, planAcrossTime = true))
                val next = layout.triggerCells.getValue(MazeGraph.nextObjective(state))
                assertTrue("seed=$seed return=$star", world.canReach(star.center, next, edges, planAcrossTime = true))
            }
            var position = start
            var changes = 0
            for (state in MazeState.entries) {
                val target = layout.triggerCenters.getValue(MazeGraph.nextObjective(state))
                val edges = MazeGraph.openEdges(state)
                val path = world.routePath(position, target, edges, planAcrossTime = true)
                assertTrue("seed=$seed state=$state", path.isNotEmpty())
                for (waypoint in path) {
                    if (!world.isWalkable(waypoint, edges)) {
                        val other = worlds.getValue(world.layer.toggled())
                        assertEquals(position, MazeLayerMapping.destination(world, other, position, edges))
                        world = other
                        changes++
                    }
                    position = world.move(position, waypoint.x - position.x, waypoint.z - position.z, edges)
                    assertEquals(waypoint.x, position.x, 0.001f)
                    assertEquals(waypoint.z, position.z, 0.001f)
                }
                assertTrue(world.triggerInside(MazeGraph.nextObjective(state), position))
            }
            assertTrue("seed=$seed changes=$changes", changes >= 5)
        }
    }

    @Test fun firstWallOpensInFutureWithoutMovingThePlayer() {
        val layout = MazeGenerator.generate(709L)
        val now = MazeWorldGeometry(layout)
        val future = MazeWorldGeometry(layout, MazeLayer.FUTURE)
        val spawn = layout.entrance.spawn
        assertEquals(spawn, MazeLayerMapping.destination(now, future, spawn, emptySet()))
        val start = layout.safePoints.getValue(MazeNode.S)
        val blocked = now.move(start, 0f, -2f, emptySet())
        assertTrue(blocked.z > -1f)
        assertEquals(blocked, MazeLayerMapping.destination(now, future, blocked, emptySet()))
        val crossed = future.move(blocked, 0f, -2f, emptySet())
        assertTrue(crossed.z < -1.5f)
        assertEquals(crossed, MazeLayerMapping.destination(future, now, crossed, emptySet()))
        assertEquals(null, MazeLayerMapping.destination(future, now, MazePoint(0f, -1f), emptySet()))
    }

    @Test fun validatorRejectsSingleTimelineShortcutAndOverlappingWalls() {
        val layout = MazeGenerator.generate(2026L)
        val allFuture = layout.copy(timePassages = layout.timePassages.mapValues { MazeLayer.FUTURE })
        assertTrue(MazeDualLayerValidator.validate(allFuture).isNotEmpty())
        val collision = layout.reconfigurations.first().closureKey to MazeLayer.NOW
        assertTrue(LayoutValidator.validate(layout.copy(timePassages = layout.timePassages + collision)).isNotEmpty())
    }

    @Test fun sharedPassagesAndForecourtRoundTripAtExactCoordinates() {
        val layout = MazeGenerator.generate(648L)
        val now = MazeWorldGeometry(layout)
        val future = MazeWorldGeometry(layout, MazeLayer.FUTURE)
        val edges = MazeEdge.entries.toSet()
        val points = layout.passages.filter {
            mazePassageKey(it) !in layout.timePassages && mazePassageKey(it) != layout.bearingPassageKey
        }.map(now::passageCenter) +
            listOf(layout.entrance.spawn, layout.entrance.doorway, MazePoint(0.237f, -0.34f))
        for (point in points) {
            assertEquals(point, MazeLayerMapping.destination(now, future, point, edges))
            assertEquals(point, MazeLayerMapping.destination(future, now, point, edges))
        }
        val bearing = layout.bearingPassageKey?.let { key ->
            layout.passages.first { mazePassageKey(it) == key }
        }
        if (bearing != null) {
            now.setBearingOpen(true)
            future.setBearingOpen(true)
            for (cell in listOf(bearing.first, bearing.second)) {
                assertEquals(cell.center, MazeLayerMapping.destination(now, future, cell.center, edges))
                assertEquals(cell.center, MazeLayerMapping.destination(future, now, cell.center, edges))
            }
        }
    }

    @Test
    fun futureHintOpensTheCausalNowPassageInCollisionGeometry() {
        val layout = MazeGenerator.generate(991L)
        val link = MazeCrossLayerPlan.links(layout).first { it.effectPassageKey != null }
        val world = MazeWorldGeometry(layout)
        val edge = requireNotNull(link.effectPassageKey)
        val change = layout.reconfigurations.first { it.closureKey == edge }
        val passage = world.passageByKey(edge)
        val center = world.passageCenter(passage)
        world.setCrossLayerEffects(emptySet())
        assertTrue(edge in world.closedPassageKeys)
        assertTrue(!world.isWalkable(center, MazeGraph.openEdges(MazeState.T4)))
        world.setDynamicClosures(setOf(change.id, edge))
        world.setCrossLayerEffects(setOf(link.effectId))
        assertTrue(edge !in world.closedPassageKeys)
        assertTrue(world.isWalkable(center, MazeGraph.openEdges(MazeState.T4)))

        val oldWorld = MazeWorldGeometry(layout)
        assertTrue(edge !in oldWorld.closedPassageKeys)
        oldWorld.setDynamicClosures(setOf(change.id))
        assertTrue(edge in oldWorld.closedPassageKeys)
    }
}
