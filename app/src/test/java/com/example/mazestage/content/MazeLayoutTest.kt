package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class MazeLayoutTest {
    @Test fun trailUsesSharedJunctionsOnlyAndDoesNotCoverPlates() {
        val layout = MazeGenerator.generate(5L)
        val fork = layout.cells.first { layout.isJunction(it) && it !in layout.triggerCells.values }
        val id = MazeLogicalCells.cellKey(fork)
        val plate = MazeLogicalCells.cellKey(layout.triggerCells.getValue(MazeTrigger.P2))
        val star = MazeLogicalCells.cellKey(layout.stars.first())
        val visits = listOf("FUTURE:$id", "NOW:$id", "NOW:$plate", "FUTURE:$star")
        assertEquals(setOf(fork), layout.markedJunctions(visits))
        assertTrue(layout.markedJunctions(emptyList()).isEmpty())
        assertTrue(layout.copy(timePassages = emptyMap()).markedJunctions(visits).isEmpty())
    }

    @Test fun baselineMatchesTheCurrentPlayableMap() {
        val baseline = MazeGenerator.baseline()
        assertEquals(MazeGeometry.cells, baseline.cells)
        assertEquals(MazeGeometry.passages, baseline.passages)
        assertEquals(MazeGeometry.triggerCenters, baseline.triggerCenters)
        assertEquals(MazeGeometry.safePoints, baseline.safePoints)
        assertTrue(LayoutValidator.validate(baseline).isEmpty())
    }

    @Test fun manySeedsRemainSolvableAndProduceDifferentInternalPaths() {
        val layouts = (0L until 256L).map(MazeGenerator::generate)
        assertTrue(layouts.all { LayoutValidator.validate(it).isEmpty() })
        assertTrue(layouts.all { it.cells.size in 50..72 })
        assertTrue(layouts.all { it.junctionCount >= 27 && it.lastingJunctions >= 18 })
        assertTrue(layouts.all { it.stars.size == 3 })
        assertTrue(layouts.all { it.reconfigurations.size >= 4 })
        assertTrue(layouts.all { it.staticDecisionCount >= 12 })
        assertTrue("decision budget outside 30..51: ${layouts.minOf { it.decisionBudget }}..${layouts.maxOf { it.decisionBudget }}",
            layouts.all { it.decisionBudget in 30..51 })
        assertTrue("solution path too short: ${layouts.minOf { it.minimumSolutionSteps }}",
            layouts.all { it.minimumSolutionSteps >= 36 })
        assertTrue(layouts.map { it.mazeFingerprint }.toSet().size > 100)
        assertEquals(setOf(EntranceSide.LEFT, EntranceSide.RIGHT), layouts.map { it.entrance.side }.toSet())
        assertTrue(layouts.any { it.triggerCells.getValue(MazeTrigger.P1).col == 3 })
        assertTrue(layouts.any { it.triggerCells.getValue(MazeTrigger.P1).col == 5 })
        for (layout in layouts) {
            assertTrue(layout.branching)
            val firstFork = layout.cells.single { it.col == 4 && it.row == 1 }
            assertTrue(layout.isJunction(firstFork))
            for (side in listOf(-1, 1)) {
                val branch = layout.cells.single { it.col == 4 + side && it.row == 1 }
                assertTrue(layout.passages.any { it.first == firstFork && it.second == branch })
            }
            assertTrue(layout.reconfigurations.none { change ->
                layout.passages.single { mazePassageKey(it) == change.closureKey }.first.node == MazeNode.S
            })
            val entrance = layout.entrance
            val meters = hypot(entrance.spawn.x - entrance.doorway.x,
                entrance.spawn.z - entrance.doorway.z)
            assertTrue(meters in 4f..6f)
            assertTrue(entrance.approachBounds.contains(entrance.spawn))
        }
    }

    @Test fun originalSnapshotsStillResolveTheLegacyFutureLayer() {
        val old = MazeGenerator.baseline()
        val restored = MazeLayoutCodec.decode(MazeLayoutCodec.encode(old))
        assertFalse(restored.branching)
        assertEquals(MazeGenerator.generateTopologyVariant(old.seed), MazeLayerVariant.future(restored))
        val current = MazeGenerator.generate(85L)
        val newer = MazeLayoutCodec.decode(MazeLayoutCodec.encode(current))
        assertTrue(MazeLayerVariant.future(newer).branching)
        assertEquals(MazeLayerVariant.future(current), MazeLayerVariant.future(newer))
    }

    @Test fun snapshotRoundTripPreservesLayoutAndGatePositions() {
        for (layout in listOf(MazeGenerator.baseline(), MazeGenerator.generate(123456789L),
            MazeGenerator.generate(-19L))) {
            val json = MazeLayoutCodec.encode(layout)
            assertTrue(json.startsWith("{\"v\":1"))
            val restored = MazeLayoutCodec.decode(json)
            assertEquals(layout, restored)
            assertEquals(layout.fingerprint, restored.fingerprint)
            assertEquals(layout.mazeFingerprint, restored.mazeFingerprint)
        }
    }

    @Test fun validatorRejectsABypassAroundW2() {
        val layout = MazeGenerator.generate(431L)
        val broken = layout.copy(passages = layout.passages.map { passage ->
            if (passage.gate == MazeEdge.H_C) passage.copy(gate = null) else passage
        })
        assertFalse(LayoutValidator.validate(broken).isEmpty())
    }

    @Test fun bearingShortcutSurvivesCodecRoundTripsAndCarvesEverySeed() {
        for (seed in 0L until 256L) {
            val base = MazeGenerator.generateTopologyVariant(seed, branching = true)
            val candidates = MazeBearingWall.carveCandidates(base)
            assertTrue("seed=$seed no candidate", candidates.isNotEmpty())
            var carved: MazeLayout? = null
            for (passage in candidates) {
                val attempt = base.copy(
                    passages = base.passages + passage,
                    bearingPassageKey = mazePassageKey(passage),
                )
                if (LayoutValidator.validate(attempt).isEmpty() &&
                    MazeDualLayerValidator.validate(attempt).isEmpty() &&
                    attempt.decisionBudget in 30..51) {
                    carved = attempt
                    break
                }
            }
            val layout = requireNotNull(carved) { "seed=$seed nothing carved" }
            val key = layout.bearingPassageKey
            assertNotNull("seed=$seed", key)
            val bearing = layout.passages.single { mazePassageKey(it) == key }
            assertTrue("seed=$seed same node", bearing.first.node == bearing.second.node)
            assertEquals(null, bearing.gate)
            assertFalse("seed=$seed", key in layout.timePassages)
            assertTrue("seed=$seed anchor", MazeBearingWall.solidNeighbour(layout, bearing) != null)
            assertNotEquals("seed=$seed", base.passages.toSet(), layout.passages.toSet())

            val restored = MazeLayoutCodec.decode(MazeLayoutCodec.encode(layout))
            assertEquals(layout, restored)
            assertEquals(key, restored.bearingPassageKey)
            assertTrue("seed=$seed budget", layout.decisionBudget in 30..50)
            assertTrue("seed=$seed steps", layout.minimumSolutionSteps >= 28)
            val legacy = layout.copy(bearingPassageKey = null)
            val legacyRestored = MazeLayoutCodec.decode(MazeLayoutCodec.encode(legacy))
            assertNull("seed=$seed legacy", legacyRestored.bearingPassageKey)
            assertEquals(legacy.passages.size, legacyRestored.passages.size)
            assertTrue("seed=$seed budget", layout.decisionBudget in 30..51)
        }
    }
}
