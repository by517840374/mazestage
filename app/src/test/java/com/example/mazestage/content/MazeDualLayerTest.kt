package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeDualLayerTest {
    @Test
    fun futureVariantIsDeterministicAndKeepsCoreContract() {
        val now = MazeGenerator.generate(912345L)
        val futureA = MazeLayerVariant.future(now)
        val futureB = MazeLayerVariant.future(now)

        assertEquals(futureA.fingerprint, futureB.fingerprint)
        assertTrue(futureA.cells.size in 23..64)
        assertTrue(futureA.passages != now.passages)
        assertEquals(now.triggerCells.keys, futureA.triggerCells.keys)
        assertEquals(now.safeCells.keys, futureA.safeCells.keys)
        assertEquals(now.passages.count { it.gate != null }, futureA.passages.count { it.gate != null })
        assertNotEquals(now.fingerprint, futureA.fingerprint)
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
        val now = MazeGenerator.generate(43L)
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
