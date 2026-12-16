package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MazeProgressTest {
    @Test fun challengeAvoidsSavedAndRecentMazesWithoutChangingTheCampaign() {
        val (level, original) = generateLevel(MazeProgressState(), 42L, 1)
        val campaign = MazeProgressState().addProfile(MazeUserProfile("player", "Player", 1L))
            .saveCurrentLevel("player", level)
        val (run, challenge) = generateLevel(campaign, 42L, 1)
        assertNotEquals(original.mazeFingerprint, challenge.mazeFingerprint)
        assertEquals(original.mazeFingerprint, original.copy(stars = emptyList()).mazeFingerprint)
        assertNotEquals(original.fingerprint, original.copy(stars = emptyList()).fingerprint)
        val next = generateLevel(campaign, 42L, 1, listOf(challenge.mazeFingerprint)).second
        assertNotEquals(original.mazeFingerprint, next.mazeFingerprint)
        assertNotEquals(challenge.mazeFingerprint, next.mazeFingerprint)
        val stars = challenge.stars.map(MazeLogicalCells::cellKey)
        val exit = MazeRunProgress(MazeCheckpoint(MazeState.T4, MazeNode.E), "exit", stars, stars)
        assertEquals(0, run.challengeReceipt(exit).fragmentAward)
        assertEquals(level, campaign.profile()?.currentLevel)
        assertEquals(0, campaign.profile()?.fragments)
        assertNull(campaign.pendingReceipt())
    }

    @Test fun starsPersistAcrossLayersAndOnlyAwardTheBonusOnce() {
        val (level, layout) = generateLevel(MazeProgressState(), 71L, 1)
        val campaign = MazeProgressState().addProfile(MazeUserProfile("player", "Player", 1L))
            .saveCurrentLevel("player", level)
        val stars = layout.stars.map(MazeLogicalCells::cellKey)
        val first = listOf("NOW:${stars[0]}", "FUTURE:${stars[0]}", "FUTURE:${stars[1]}")
        val saved = campaign.updateCheckpoint("player", level.checkpoint, level.safeCellId, first, first)
        val resumed = requireNotNull(saved.profile()?.currentLevel)
        val restored = MazeLayoutCodec.decode(resumed.layoutSnapshot)
        assertEquals(2, restored.collectedStars(resumed.visitedCells).size)
        val partial = MazeRunProgress(MazeCheckpoint(MazeState.T4, MazeNode.E), "exit", first, first)
        assertEquals(1, saved.completeCurrent("player", partial).second.fragmentAward)
        val all = resumed.visitedCells + "NOW:${stars[2]}"
        val exit = partial.copy(visitedCells = all, routeCells = all)
        val (finished, earned) = saved.completeCurrent("player", exit)
        assertEquals(2, earned.fragmentAward)
        assertEquals(2, finished.profile()?.fragments)
        assertEquals(finished to earned, finished.completeCurrent("player", exit))
    }

    @Test fun deleteOnlyRemovesTheChosenIdAndItsRewards() {
        val before = MazeProgressState()
            .addProfile(MazeUserProfile("first", "同名", 1L))
            .saveCurrentLevel("first", level(1, "finished", MazeState.T4))
            .completeCurrent("first").first
            .addProfile(MazeUserProfile("second", "同名", 2L, WalkPace.COMFORT))
            .saveCurrentLevel("second", level(1, "other"))
        val after = before.deleteProfile("first")
        assertEquals("second", after.activeUserId)
        assertEquals(before.profile("second"), after.profile())
        assertEquals(setOf("other"), after.usedLayoutHashes())
        assertNull(after.pendingReceipt("first"))
        assertNull(after.profile("first"))
        assertThrows(IllegalArgumentException::class.java) { after.deleteProfile("first") }
    }

    @Test fun deletingActiveProfileSelectsRemainingProfileAndLastDeletionClearsSelection() {
        val remaining = MazeUserProfile("second", "用户 2", 2L)
        val before = MazeProgressState().addProfile(remaining)
            .addProfile(MazeUserProfile("first", "用户 1", 1L))
        val after = before.deleteProfile("first")
        assertEquals(remaining, after.profile())
        assertEquals("用户 1", after.nextProfileName())
        val empty = after.deleteProfile("second")
        assertEquals(MazeProgressState(), empty)
        assertEquals("用户 1", empty.nextProfileName())
        assertNull(empty.pendingReceipt())
    }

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
