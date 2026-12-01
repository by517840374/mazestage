package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class MazeLayoutTest {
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
        assertTrue(layouts.all { it.cells.size in 37..50 })
        assertTrue(layouts.all { it.reconfigurations.size >= 4 })
        assertTrue(layouts.all { it.staticDecisionCount >= 12 })
        assertTrue("decision budget too shallow: ${layouts.minOf { it.decisionBudget }}",
            layouts.all { it.decisionBudget in 30..50 })
        assertTrue("solution path too short: ${layouts.minOf { it.minimumSolutionSteps }}",
            layouts.all { it.minimumSolutionSteps >= 28 })
        assertTrue(layouts.map { it.mazeFingerprint }.toSet().size > 100)
        assertEquals(setOf(EntranceSide.LEFT, EntranceSide.RIGHT), layouts.map { it.entrance.side }.toSet())
        assertTrue(layouts.any { it.triggerCells.getValue(MazeTrigger.P1).col == 3 })
        assertTrue(layouts.any { it.triggerCells.getValue(MazeTrigger.P1).col == 5 })
        for (layout in layouts) {
            val entrance = layout.entrance
            val meters = hypot(entrance.spawn.x - entrance.doorway.x,
                entrance.spawn.z - entrance.doorway.z)
            assertTrue(meters in 4f..6f)
            assertTrue(entrance.approachBounds.contains(entrance.spawn))
        }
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
}
