package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MazeProgressTest {
    @Test fun exitSavesTheLatestRouteAndAwardsOnlyOnce() {
        val user = MazeUserProfile("player", "Player", 21L)
        val before = MazeProgressState().addProfile(user).saveCurrentLevel(user.userId, level(1, "first"))
        val exit = MazeRunProgress(
            checkpoint = MazeCheckpoint(MazeState.T4, MazeNode.E, layer = MazeLayer.FUTURE),
            safeCellId = "logical:E:0",
            visitedCells = listOf("NOW:4,0", "FUTURE:4,0", "FUTURE:8,7"),
            routeCells = listOf("NOW:4,0", "FUTURE:4,0", "FUTURE:8,7"),
        )
        val (after, receipt) = before.completeCurrent(user.userId, exit)
        assertEquals(exit.routeCells, receipt.routeCells)
        assertEquals(exit.checkpoint, after.profile(user.userId)?.currentLevel?.checkpoint)
        assertEquals(receipt, after.pendingReceipt(user.userId))
        val (repeated, secondReceipt) = after.completeCurrent(user.userId, exit)
        assertEquals(receipt, secondReceipt)
        assertEquals(after, repeated)
        assertEquals(1, repeated.profile(user.userId)?.fragments)
    }

    @Test fun routeCellsDistinguishLayersAndReadOldUnqualifiedCoordinates() {
        val legacy = MazeRouteCell.parse("4,0")
        val now = MazeRouteCell.parse("NOW:4,0")
        val future = MazeRouteCell.parse("FUTURE:4,0")
        assertEquals(now, legacy)
        assertEquals("NOW:4,0", legacy.key)
        assertEquals("FUTURE:4,0", future.key)
        assertEquals("4,0", future.gridIdIn(MazeLayer.FUTURE))
        assertEquals(null, future.gridIdIn(MazeLayer.NOW))
    }

    private fun level(index: Int, hash: String, state: MazeState = MazeState.T0) = MazeSavedLevel(
        levelIndex = index,
        seed = index.toLong(),
        generatorVersion = 1,
        layoutHash = hash,
        layoutSnapshot = "layout-$hash",
        checkpoint = MazeCheckpoint(state, if (state == MazeState.T4) MazeNode.E else MazeNode.S),
        safeCellId = "4,0",
    )

    @Test fun usersKeepIndependentMapsAndActiveSelection() {
        val a = MazeUserProfile("a", "A", 11L)
        val b = MazeUserProfile("b", "B", 22L)
        val state = MazeProgressState().addProfile(a)
            .saveCurrentLevel("a", level(1, "map-a"))
            .addProfile(b)
            .saveCurrentLevel("b", level(1, "map-b"))
        assertEquals("b", state.activeUserId)
        assertEquals("map-a", state.selectProfile("a").profile()?.currentLevel?.layoutHash)
        assertEquals("map-b", state.profile("b")?.currentLevel?.layoutHash)
        assertNotEquals(state.profile("a")?.currentLevel?.layoutHash, state.profile("b")?.currentLevel?.layoutHash)
        assertThrows(IllegalArgumentException::class.java) {
            state.addProfile(MazeUserProfile("c", "C", 33L)).saveCurrentLevel("c", level(1, "map-a"))
        }
    }

    @Test fun completionIsIdempotentAndNextLevelWaitsForViewedReceipt() {
        val initial = MazeProgressState()
            .addProfile(MazeUserProfile("a", "A", 11L))
            .saveCurrentLevel("a", level(1, "map-a", MazeState.T4))
        val (completed, receipt) = initial.completeCurrent("a")
        assertEquals(1, completed.profile("a")?.fragments)
        assertEquals(1, completed.profile("a")?.completedCount)
        assertEquals(receipt, completed.pendingReceipt("a"))

        val (repeated, sameReceipt) = completed.completeCurrent("a")
        assertEquals(completed, repeated)
        assertEquals(receipt, sameReceipt)
        assertEquals(1, repeated.profile("a")?.fragments)
        assertThrows(IllegalArgumentException::class.java) {
            completed.updateCheckpoint("a", MazeCheckpoint(MazeState.T4, MazeNode.E),
                "7,6", listOf("7,6"), listOf("7,6"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            completed.saveCurrentLevel("a", level(2, "map-b"))
        }

        val viewed = completed.markReceiptViewed("a", receipt.receiptId)
        assertNull(viewed.pendingReceipt("a"))
        val next = viewed.saveCurrentLevel("a", level(2, "map-b"))
        assertEquals(2, next.profile("a")?.currentLevel?.levelIndex)
        assertEquals(1, next.profile("a")?.fragments)
    }

    @Test fun checkpointAndRouteStayWithCurrentUser() {
        val state = MazeProgressState()
            .addProfile(MazeUserProfile("a", "A", 11L))
            .saveCurrentLevel("a", level(1, "map-a"))
            .addProfile(MazeUserProfile("b", "B", 22L))
            .saveCurrentLevel("b", level(1, "map-b"))
        val updated = state.updateCheckpoint(
            "a", MazeCheckpoint(MazeState.T2, MazeNode.H), "4,3",
            listOf("4,0", "4,1", "4,1", "4,3"), listOf("4,0", "4,1", "4,3"),
        )
        assertEquals(MazeState.T2, updated.profile("a")?.currentLevel?.checkpoint?.state)
        assertEquals(listOf("4,0", "4,1", "4,3"), updated.profile("a")?.currentLevel?.visitedCells)
        assertEquals(MazeState.T0, updated.profile("b")?.currentLevel?.checkpoint?.state)
        assertThrows(IllegalArgumentException::class.java) {
            updated.saveCurrentLevel("a", level(1, "different-map"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            updated.saveCurrentLevel("a", level(1, "map-a").copy(layoutSnapshot = "changed"))
        }
    }

    @Test fun completingOneUserDoesNotChangeAnotherUser() {
        val state = MazeProgressState()
            .addProfile(MazeUserProfile("a", "A", 11L))
            .saveCurrentLevel("a", level(1, "map-a", MazeState.T4))
            .addProfile(MazeUserProfile("b", "B", 22L))
            .saveCurrentLevel("b", level(1, "map-b"))
        val (after, _) = state.completeCurrent("a")
        assertEquals("b", after.activeUserId)
        assertEquals(1, after.profile("a")?.fragments)
        assertEquals(0, after.profile("b")?.fragments)
        assertEquals("map-b", after.profile("b")?.currentLevel?.layoutHash)
        assertNull(after.pendingReceipt("b"))
    }

    @Test fun checkpointUpdatePreservesTheActiveLayerAndRevision() {
        val state = MazeProgressState()
            .addProfile(MazeUserProfile("a", "A", 11L))
            .saveCurrentLevel("a", level(1, "map-a"))
        val updated = state.updateCheckpoint(
            "a", MazeCheckpoint(MazeState.T1, MazeNode.H, layer = MazeLayer.FUTURE, layerRevision = 2),
            "4,3", listOf("4,0", "4,3"), listOf("4,0", "4,3"),
        )
        val checkpoint = updated.profile("a")!!.currentLevel!!.checkpoint
        assertEquals(MazeLayer.FUTURE, checkpoint.layer)
        assertEquals(2, checkpoint.layerRevision)
    }
}
