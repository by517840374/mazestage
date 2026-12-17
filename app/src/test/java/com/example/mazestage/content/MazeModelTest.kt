package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MazeModelTest {
    @Test
    fun completeRouteOpensOnlyTheRequiredEdges() {
        val maze = MazeModel()
        assertEquals(emptySet<MazeEdge>(), MazeGraph.openEdges(maze.state))
        assertFalse(MazeGraph.canReach(maze.state, MazeNode.S, MazeNode.H))

        assertRequested(maze.observeTrigger(MazeTrigger.P1, true, true, 0), MazeState.T0, MazeState.T1)
        assertEquals(MazeState.T0, maze.state) // G1 is still moving.
        maze.commitPending()
        assertEquals(setOf(MazeEdge.S_H, MazeEdge.H_A), MazeGraph.openEdges(maze.state))

        assertCommitted(maze.observeTrigger(MazeTrigger.K, true, true, 1000), MazeState.T1, MazeState.T2)
        assertTrue(maze.hasKey)
        assertFalse(MazeGraph.canReach(maze.state, MazeNode.H, MazeNode.C))

        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 2000), MazeState.T2, MazeState.T3)
        assertNull(maze.commitPending(playerInHSafeZone = false))
        assertEquals(MazeState.T2, maze.state)
        maze.commitPending(playerInHSafeZone = true, sweepClear = true)
        assertEquals(setOf(MazeEdge.S_H, MazeEdge.H_C), MazeGraph.openEdges(maze.state))

        assertRequested(maze.observeTrigger(MazeTrigger.P3, true, true, 3000), MazeState.T3, MazeState.T4)
        assertFalse(MazeGraph.canReach(maze.state, MazeNode.C, MazeNode.E))
        maze.commitPending()
        assertTrue(MazeGraph.canReach(maze.state, MazeNode.C, MazeNode.E))
        assertEquals(MazeEvent.Completed, maze.observeTrigger(MazeTrigger.EXIT, true, true, 4000))
        assertTrue(maze.completed)
    }

    @Test
    fun p2RequiresExitAndReentryAndCannotReverseAfterP3() {
        val maze = atT2()
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 1000), MazeState.T2, MazeState.T3)
        maze.commitPending()
        assertNull(maze.observeTrigger(MazeTrigger.P2, true, true, 2000))
        maze.observeTrigger(MazeTrigger.P2, false, true, 2100)
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 2200), MazeState.T3, MazeState.T2)
        maze.commitPending()
        assertTrue(maze.hasKey)
        maze.observeTrigger(MazeTrigger.P2, false, true, 2300)
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 2600), MazeState.T2, MazeState.T3)
        maze.commitPending()
        assertRequested(maze.observeTrigger(MazeTrigger.P3, true, true, 3000), MazeState.T3, MazeState.T4)
        maze.commitPending()
        maze.observeTrigger(MazeTrigger.P2, false, true, 3100)
        assertNull(maze.observeTrigger(MazeTrigger.P2, true, true, 3200))
        assertEquals(MazeState.T4, maze.state)
    }

    @Test
    fun unsafeOrInterruptedSwitchDoesNotCommit() {
        val maze = atT2()
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 1000), MazeState.T2, MazeState.T3)
        assertNull(maze.commitPending(sweepClear = false))
        assertNull(maze.commitPending(trackingValid = false))
        assertNotNull(maze.pendingTransition)
        maze.cancelPending() // The scene retracts both walls before calling this.
        assertEquals(MazeState.T2, maze.state)
        assertNull(maze.pendingTransition)
        assertNull(maze.observeTrigger(MazeTrigger.P2, true, true, 2000))
        maze.observeTrigger(MazeTrigger.P2, false, true, 2100)
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 2200), MazeState.T2, MazeState.T3)
    }

    @Test
    fun trackingLossRequiresFreshValidOutsideSample() {
        val maze = MazeModel()
        assertNull(maze.observeTrigger(MazeTrigger.P1, true, false, 0))
        assertNull(maze.observeTrigger(MazeTrigger.P1, true, true, 1))
        maze.observeTrigger(MazeTrigger.P1, false, true, 2)
        assertRequested(maze.observeTrigger(MazeTrigger.P1, true, true, 3), MazeState.T0, MazeState.T1)
    }

    @Test
    fun restoredHubCheckpointDoesNotRetriggerP2UntilPlayerLeaves() {
        val maze = atT2()
        maze.restore(MazeCheckpoint(MazeState.T2, MazeNode.H))
        // MazeSession primes a trigger occupied at the restored spawn point.
        assertNull(maze.observeTrigger(MazeTrigger.P2, true, false, 0))
        assertNull(maze.observeTrigger(MazeTrigger.P2, true, true, 1000))
        assertEquals(MazeState.T2, maze.state)
        maze.observeTrigger(MazeTrigger.P2, false, true, 1100)
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 1200), MazeState.T2, MazeState.T3)
    }

    @Test
    fun everyStableReachableRoomCanEventuallyReachExit() {
        val anchors = mapOf(
            MazeState.T0 to MazeNode.S,
            MazeState.T1 to MazeNode.H,
            MazeState.T2 to MazeNode.H,
            MazeState.T3 to MazeNode.H,
            MazeState.T4 to MazeNode.C,
        )
        val objectives = mapOf(
            MazeState.T0 to MazeNode.S,
            MazeState.T1 to MazeNode.A,
            MazeState.T2 to MazeNode.H,
            MazeState.T3 to MazeNode.C,
            MazeState.T4 to MazeNode.E,
        )
        for ((state, anchor) in anchors) {
            assertTrue("No next objective in $state", MazeGraph.canReach(state, anchor, objectives.getValue(state)))
            for (room in MazeNode.entries) {
                if (MazeGraph.canReach(state, anchor, room)) {
                    assertTrue("Soft lock at $state/$room", MazeGraph.hasSolutionFrom(state, room))
                }
            }
        }
    }

    @Test
    fun checkpointOnlySavesStableReachableNodesAndRestoresSafely() {
        val maze = atT2()
        assertEquals(MazeCheckpoint(MazeState.T2, MazeNode.A), maze.checkpoint(MazeNode.A))
        assertRequested(maze.observeTrigger(MazeTrigger.P2, true, true, 1000), MazeState.T2, MazeState.T3)
        try {
            maze.checkpoint(MazeNode.H)
            throw AssertionError("A moving wall must not be saved")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        maze.commitPending()
        assertEquals(MazeNode.H, maze.restore(MazeCheckpoint(MazeState.T3, MazeNode.A)))
        assertEquals(MazeState.T3, maze.state)
        maze.reset()
        assertEquals(MazeState.T0, maze.state)
        assertFalse(maze.hasKey)
    }

    @Test
    fun bearingSurvivesCheckpointAndClosesOnReset() {
        val maze = MazeModel()
        maze.openBearing()
        val restored = MazeModel()
        restored.restore(maze.checkpoint(MazeNode.S))
        assertTrue(restored.bearingOpen)
        restored.reset()
        assertFalse(restored.bearingOpen)
        assertFalse(restored.checkpoint(MazeNode.S).bearingOpen)
    }

    @Test
    fun layerCheckpointDefaultsToNowAndTogglesDeterministically() {
        val checkpoint = MazeCheckpoint(MazeState.T1, MazeNode.H)
        assertEquals(MazeLayer.NOW, checkpoint.layer)
        assertEquals(0, checkpoint.layerRevision)
        assertEquals(MazeLayer.FUTURE, checkpoint.layer.toggled())
        assertEquals(MazeLayer.NOW, checkpoint.layer.toggled().toggled())
    }

    private fun atT2(): MazeModel = MazeModel().apply {
        observeTrigger(MazeTrigger.P1, true, true, 0)
        commitPending()
        observeTrigger(MazeTrigger.K, true, true, 100)
        assertEquals(MazeState.T2, state)
    }

    private fun assertRequested(event: MazeEvent?, from: MazeState, to: MazeState) {
        assertTrue(event is MazeEvent.Requested)
        val transition = (event as MazeEvent.Requested).transition
        assertEquals(from, transition.from)
        assertEquals(to, transition.to)
    }

    private fun assertCommitted(event: MazeEvent?, from: MazeState, to: MazeState) {
        assertTrue(event is MazeEvent.Committed)
        val transition = (event as MazeEvent.Committed).transition
        assertEquals(from, transition.from)
        assertEquals(to, transition.to)
    }
}
