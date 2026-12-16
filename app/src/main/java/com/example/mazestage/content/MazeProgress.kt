package com.example.mazestage.content

internal data class MazeRouteCell(val layer: MazeLayer, val gridId: String) {
    val key: String get() = "${layer.name}:$gridId"

    fun gridIdIn(layer: MazeLayer): String? = gridId.takeIf { this.layer == layer }

    companion object {
        fun parse(key: String): MazeRouteCell {
            val layer = MazeLayer.entries.firstOrNull { key.startsWith("${it.name}:") }
            return if (layer == null) MazeRouteCell(MazeLayer.NOW, key)
                else MazeRouteCell(layer, key.substringAfter(':'))
        }
    }
}

internal data class MazeRunProgress(
    val checkpoint: MazeCheckpoint,
    val safeCellId: String,
    val visitedCells: List<String>,
    val routeCells: List<String>,
)

internal fun MazeSavedLevel.challengeReceipt(progress: MazeRunProgress): MazeCompletionReceipt {
    require(progress.checkpoint.state == MazeState.T4)
    return MazeCompletionReceipt(
        receiptId = "challenge:$layoutHash", levelIndex = levelIndex,
        layoutHash = layoutHash, layoutSnapshot = layoutSnapshot,
        visitedCells = progress.visitedCells, routeCells = progress.routeCells, fragmentAward = 0,
    )
}

/** The generated layout is stored as an opaque, versioned snapshot owned by the layout module. */
data class MazeSavedLevel(
    val levelIndex: Int,
    val seed: Long,
    val generatorVersion: Int,
    val layoutHash: String,
    val layoutSnapshot: String,
    val checkpoint: MazeCheckpoint,
    val safeCellId: String,
    val visitedCells: List<String> = emptyList(),
    val routeCells: List<String> = emptyList(),
)

data class MazeCompletionReceipt(
    val receiptId: String,
    val levelIndex: Int,
    val layoutHash: String,
    val layoutSnapshot: String,
    val visitedCells: List<String>,
    val routeCells: List<String>,
    val fragmentAward: Int = 1,
    val viewed: Boolean = false,
)

data class MazeUserProfile(
    val userId: String,
    val displayName: String,
    val userSeed: Long,
    val walkPace: WalkPace = WalkPace.STANDARD,
    val currentLevel: MazeSavedLevel? = null,
    val receipts: List<MazeCompletionReceipt> = emptyList(),
    val fragments: Int = 0,
) {
    val completedCount: Int get() = receipts.size
}

/** Pure state transitions; the Android store persists each returned state as one snapshot. */
data class MazeProgressState(
    val profiles: List<MazeUserProfile> = emptyList(),
    val activeUserId: String? = null,
) {
    fun profile(userId: String? = activeUserId): MazeUserProfile? =
        profiles.firstOrNull { it.userId == userId }

    fun addProfile(profile: MazeUserProfile): MazeProgressState {
        require(profile.userId.isNotBlank() && profiles.none { it.userId == profile.userId })
        return copy(profiles = profiles + profile, activeUserId = profile.userId)
    }

    fun nextProfileName(): String {
        val names = profiles.mapTo(mutableSetOf()) { it.displayName }
        var number = 1
        while ("用户 $number" in names) number++
        return "用户 $number"
    }

    fun deleteProfile(userId: String): MazeProgressState {
        require(profile(userId) != null) { "找不到要删除的档案" }
        val remaining = profiles.filterNot { it.userId == userId }
        return copy(
            profiles = remaining,
            activeUserId = if (activeUserId == userId) remaining.firstOrNull()?.userId else activeUserId,
        )
    }

    fun selectProfile(userId: String): MazeProgressState {
        require(profile(userId) != null) { "Unknown maze profile: $userId" }
        return copy(activeUserId = userId)
    }

    fun saveCurrentLevel(userId: String, level: MazeSavedLevel): MazeProgressState {
        require(level.levelIndex >= 1 && level.layoutHash.isNotBlank())
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        val previous = current.currentLevel
        if (previous == null) {
            require(level.levelIndex == 1) { "A new maze profile starts at level one" }
            require(level.layoutHash !in usedLayoutHashes()) { "Generated maze repeats an existing layout" }
        } else if (level.levelIndex == previous.levelIndex) {
            require(level.layoutHash == previous.layoutHash) { "Cannot replace an unfinished maze" }
            if (previous.layoutSnapshot.isNotEmpty()) {
                require(level.seed == previous.seed &&
                    level.generatorVersion == previous.generatorVersion &&
                    level.layoutSnapshot == previous.layoutSnapshot) {
                    "Current maze layout is immutable"
                }
            }
            require(current.receipts.none { it.receiptId == completionId(userId, previous) }) {
                "Completed maze cannot be changed"
            }
        } else {
            require(level.levelIndex == previous.levelIndex + 1) { "Levels must advance one at a time" }
            val receiptId = completionId(userId, previous)
            require(current.receipts.any { it.receiptId == receiptId && it.viewed }) {
                "Complete and view the current maze before starting another"
            }
            require(level.layoutHash !in usedLayoutHashes()) { "Generated maze repeats an existing layout" }
        }
        return replaceProfile(current.copy(currentLevel = level))
    }

    fun updateCheckpoint(
        userId: String,
        checkpoint: MazeCheckpoint,
        safeCellId: String,
        visitedCells: List<String>,
        routeCells: List<String>,
    ): MazeProgressState {
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        val level = requireNotNull(current.currentLevel) { "No current maze" }
        require(current.receipts.none { it.receiptId == completionId(userId, level) }) {
            "Completed maze cannot be changed"
        }
        val updated = level.copy(
            checkpoint = checkpoint,
            safeCellId = safeCellId,
            visitedCells = visitedCells.distinct(),
            routeCells = routeCells,
        )
        return replaceProfile(current.copy(currentLevel = updated))
    }

    /** Returns the existing receipt on repeated EXIT events without awarding again. */
    internal fun completeCurrent(userId: String, progress: MazeRunProgress): Pair<MazeProgressState, MazeCompletionReceipt> {
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        val level = requireNotNull(current.currentLevel) { "No current maze" }
        val id = completionId(userId, level)
        current.receipts.firstOrNull { it.receiptId == id }?.let { return this to it }
        return updateCheckpoint(userId, progress.checkpoint, progress.safeCellId, progress.visitedCells, progress.routeCells)
            .completeCurrent(userId)
    }

    fun completeCurrent(userId: String): Pair<MazeProgressState, MazeCompletionReceipt> {
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        val level = requireNotNull(current.currentLevel) { "No current maze" }
        val id = completionId(userId, level)
        current.receipts.firstOrNull { it.receiptId == id }?.let { return this to it }
        require(level.checkpoint.state == MazeState.T4) { "EXIT requires a stable T4 checkpoint" }
        val bonus = if (level.generatorVersion >= 7) {
            val layout = MazeLayoutCodec.decode(level.layoutSnapshot)
            if (layout.collectedStars(level.visitedCells).size == 3) 1 else 0
        } else 0
        val receipt = MazeCompletionReceipt(
            receiptId = id,
            levelIndex = level.levelIndex,
            layoutHash = level.layoutHash,
            layoutSnapshot = level.layoutSnapshot,
            visitedCells = level.visitedCells,
            routeCells = level.routeCells,
            fragmentAward = 1 + bonus,
        )
        return replaceProfile(current.copy(
            receipts = current.receipts + receipt,
            fragments = current.fragments + receipt.fragmentAward,
        )) to receipt
    }

    fun markReceiptViewed(userId: String, receiptId: String): MazeProgressState {
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        require(current.receipts.any { it.receiptId == receiptId }) { "Unknown receipt: $receiptId" }
        return replaceProfile(current.copy(receipts = current.receipts.map {
            if (it.receiptId == receiptId) it.copy(viewed = true) else it
        }))
    }

    fun updatePace(userId: String, pace: WalkPace): MazeProgressState {
        val current = requireNotNull(profile(userId)) { "Unknown maze profile: $userId" }
        return replaceProfile(current.copy(walkPace = pace))
    }

    fun pendingReceipt(userId: String? = activeUserId): MazeCompletionReceipt? =
        profile(userId)?.receipts?.lastOrNull { !it.viewed }

    fun usedLayoutHashes(): Set<String> = buildSet {
        profiles.forEach { profile ->
            profile.currentLevel?.layoutHash?.let(::add)
            profile.receipts.forEach { add(it.layoutHash) }
        }
    }

    private fun replaceProfile(profile: MazeUserProfile): MazeProgressState =
        copy(profiles = profiles.map { if (it.userId == profile.userId) profile else it })

    private fun completionId(userId: String, level: MazeSavedLevel): String =
        "$userId:${level.levelIndex}:${level.layoutHash}"
}
