package com.example.mazestage.content

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

class MazeProgressLoadException(cause: Throwable) : IllegalStateException(
    "Maze progress could not be read; original saved data has been preserved",
    cause,
)

/** One JSON value per installation makes a profile, completion, and reward update atomic. */
class MazeProgressStore(context: Context) {
    private val preferences = context.getSharedPreferences("maze_profile_store", Context.MODE_PRIVATE)
    private val legacy = context.getSharedPreferences("maze_progress", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Synchronized fun snapshot(): MazeProgressState = load()
    @Synchronized fun trySnapshot(): Result<MazeProgressState> = runCatching { load() }
    @Synchronized fun rawSnapshot(): String? = preferences.all[KEY]?.toString()
    @Synchronized fun profiles(): List<MazeUserProfile> = load().profiles
    @Synchronized fun activeProfile(): MazeUserProfile? = load().profile()
    @Synchronized fun currentLevel(userId: String? = null): MazeSavedLevel? {
        val state = load()
        return state.profile(userId ?: state.activeUserId)?.currentLevel
    }
    @Synchronized fun pendingReceipt(userId: String? = null): MazeCompletionReceipt? {
        val state = load()
        return state.pendingReceipt(userId ?: state.activeUserId)
    }
    @Synchronized fun receipts(userId: String? = null): List<MazeCompletionReceipt> {
        val state = load()
        return state.profile(userId ?: state.activeUserId)?.receipts.orEmpty()
    }
    @Synchronized fun usedLayoutHashes(): Set<String> = load().usedLayoutHashes()

    @Synchronized fun createProfile(displayName: String): MazeUserProfile {
        val before = load()
        val name = displayName.trim().ifEmpty { before.nextProfileName() }
        val profile = MazeUserProfile(UUID.randomUUID().toString(), name, random.nextLong())
        persist(before.addProfile(profile))
        return profile
    }

    @Synchronized fun deleteProfile(userId: String): MazeProgressState {
        val before = load()
        val after = before.deleteProfile(userId)
        try {
            persist(after)
        } catch (failure: Exception) {
            runCatching { persist(before) }.onFailure { failure.addSuppressed(it) }
            throw failure
        }
        return after
    }

    @Synchronized fun selectProfile(userId: String): MazeUserProfile {
        val after = load().selectProfile(userId)
        persist(after)
        return requireNotNull(after.profile())
    }

    @Synchronized fun saveCurrentLevel(level: MazeSavedLevel): MazeSavedLevel =
        saveCurrentLevel(requireNotNull(load().activeUserId) { "Select a maze profile first" }, level)

    @Synchronized fun saveCurrentLevel(userId: String, level: MazeSavedLevel): MazeSavedLevel {
        val before = load()
        persist(before.saveCurrentLevel(userId, level))
        return level
    }

    @Synchronized fun updateCheckpoint(
        checkpoint: MazeCheckpoint,
        safeCellId: String,
        visitedCells: List<String>,
        routeCells: List<String>,
    ): MazeSavedLevel = updateCheckpoint(
        requireNotNull(load().activeUserId) { "Select a maze profile first" },
        checkpoint, safeCellId, visitedCells, routeCells,
    )

    @Synchronized fun updateCheckpoint(
        userId: String,
        checkpoint: MazeCheckpoint,
        safeCellId: String,
        visitedCells: List<String>,
        routeCells: List<String>,
    ): MazeSavedLevel {
        val before = load()
        val after = before.updateCheckpoint(userId, checkpoint, safeCellId, visitedCells, routeCells)
        persist(after)
        return requireNotNull(after.profile(userId)?.currentLevel)
    }

    @Synchronized fun completeCurrent(): MazeCompletionReceipt =
        completeCurrent(requireNotNull(load().activeUserId) { "Select a maze profile first" })

    @Synchronized fun completeCurrent(userId: String): MazeCompletionReceipt {
        val before = load()
        val (after, receipt) = before.completeCurrent(userId)
        if (after !== before) persist(after)
        return receipt
    }

    @Synchronized internal fun completeCurrent(userId: String, progress: MazeRunProgress): MazeCompletionReceipt {
        val before = load()
        val (after, receipt) = before.completeCurrent(userId, progress)
        if (after !== before) persist(after)
        return receipt
    }

    @Synchronized fun markReceiptViewed(receiptId: String): MazeCompletionReceipt =
        markReceiptViewed(requireNotNull(load().activeUserId) { "Select a maze profile first" }, receiptId)

    @Synchronized fun markReceiptViewed(userId: String, receiptId: String): MazeCompletionReceipt {
        val before = load()
        val after = before.markReceiptViewed(userId, receiptId)
        persist(after)
        return after.profile(userId)!!.receipts.first { it.receiptId == receiptId }
    }

    @Synchronized fun updatePace(pace: WalkPace) =
        updatePace(requireNotNull(load().activeUserId) { "Select a maze profile first" }, pace)

    @Synchronized fun updatePace(userId: String, pace: WalkPace) {
        val before = load()
        persist(before.updatePace(userId, pace))
    }

    private fun load(): MazeProgressState {
        val encoded = try {
            preferences.getString(KEY, null)
        } catch (error: Exception) {
            throw MazeProgressLoadException(error)
        }
        if (encoded != null) {
            return try {
                decode(JSONObject(encoded))
            } catch (error: Exception) {
                // Do not migrate or write over a damaged snapshot. The caller can show recovery UI.
                throw MazeProgressLoadException(error)
            }
        }
        val migrated = migrateLegacy()
        if (migrated.profiles.isNotEmpty()) persist(migrated)
        return migrated
    }

    private fun migrateLegacy(): MazeProgressState {
        if (!legacy.contains("state") && !legacy.contains("safe_node") && !legacy.contains("walk_pace")) {
            return MazeProgressState()
        }
        val state = runCatching {
            MazeState.valueOf(legacy.getString("state", MazeState.T0.name) ?: MazeState.T0.name)
        }.getOrDefault(MazeState.T0)
        val node = runCatching {
            MazeNode.valueOf(legacy.getString("safe_node", MazeNode.S.name) ?: MazeNode.S.name)
        }.getOrDefault(MazeNode.S)
        val pace = runCatching {
            WalkPace.valueOf(legacy.getString("walk_pace", WalkPace.STANDARD.name) ?: WalkPace.STANDARD.name)
        }.getOrDefault(WalkPace.STANDARD)
        val oldLevel = MazeSavedLevel(
            levelIndex = 1,
            seed = 0L,
            generatorVersion = 0,
            layoutHash = "legacy-fixed-v2",
            layoutSnapshot = "", // Empty means the existing fixed 23-cell MazeGeometry.
            checkpoint = MazeCheckpoint(state, node),
            safeCellId = node.name,
        )
        return MazeProgressState().addProfile(MazeUserProfile(
            userId = "legacy-default",
            displayName = "原有用户",
            userSeed = random.nextLong(),
            walkPace = pace,
            currentLevel = oldLevel,
        ))
    }

    private fun persist(state: MazeProgressState) {
        check(preferences.edit().putString(KEY, encode(state).toString()).commit()) {
            "Could not persist maze progress"
        }
    }

    private fun encode(state: MazeProgressState): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("activeUserId", state.activeUserId ?: JSONObject.NULL)
        put("profiles", JSONArray().apply { state.profiles.forEach { put(encodeProfile(it)) } })
    }

    private fun encodeProfile(profile: MazeUserProfile): JSONObject = JSONObject().apply {
        put("userId", profile.userId)
        put("displayName", profile.displayName)
        put("userSeed", profile.userSeed)
        put("walkPace", profile.walkPace.name)
        put("currentLevel", profile.currentLevel?.let(::encodeLevel) ?: JSONObject.NULL)
        put("receipts", JSONArray().apply { profile.receipts.forEach { put(encodeReceipt(it)) } })
        put("fragments", profile.fragments)
    }

    private fun encodeLevel(level: MazeSavedLevel): JSONObject = JSONObject().apply {
        put("levelIndex", level.levelIndex)
        put("seed", level.seed)
        put("generatorVersion", level.generatorVersion)
        put("layoutHash", level.layoutHash)
        put("layoutSnapshot", level.layoutSnapshot)
        put("state", level.checkpoint.state.name)
        put("safeNode", level.checkpoint.safeNode.name)
        put("dynamicClosures", encodeStrings(level.checkpoint.dynamicClosures))
        put("layer", level.checkpoint.layer.name)
        put("layerRevision", level.checkpoint.layerRevision)
        put("linkStates", encodeStrings(level.checkpoint.linkStates))
        put("discoveredHints", encodeStrings(level.checkpoint.discoveredHints))
        put("openedLayerEffects", encodeStrings(level.checkpoint.openedLayerEffects))
        put("bearingOpen", level.checkpoint.bearingOpen)
        put("safeCellId", level.safeCellId)
        put("visitedCells", encodeStrings(level.visitedCells))
        put("routeCells", encodeStrings(level.routeCells))
    }

    private fun encodeReceipt(receipt: MazeCompletionReceipt): JSONObject = JSONObject().apply {
        put("receiptId", receipt.receiptId)
        put("levelIndex", receipt.levelIndex)
        put("layoutHash", receipt.layoutHash)
        put("layoutSnapshot", receipt.layoutSnapshot)
        put("visitedCells", encodeStrings(receipt.visitedCells))
        put("routeCells", encodeStrings(receipt.routeCells))
        put("fragmentAward", receipt.fragmentAward)
        put("viewed", receipt.viewed)
    }

    private fun encodeStrings(values: List<String>) = JSONArray().apply { values.forEach { put(it) } }

    private fun decode(json: JSONObject): MazeProgressState {
        require(json.getInt("schemaVersion") == SCHEMA_VERSION) { "Unsupported maze save schema" }
        val profiles = json.getJSONArray("profiles").objects().map(::decodeProfile)
        val active = if (json.isNull("activeUserId")) null else json.getString("activeUserId")
        require(profiles.map { it.userId }.distinct().size == profiles.size) { "Duplicate maze users" }
        require(active == null || profiles.any { it.userId == active }) { "Active maze user is missing" }
        return MazeProgressState(profiles, active)
    }

    private fun decodeProfile(json: JSONObject): MazeUserProfile {
        val receipts = json.getJSONArray("receipts").objects().map(::decodeReceipt)
        val fragments = json.getInt("fragments")
        require(receipts.map { it.receiptId }.distinct().size == receipts.size) { "Duplicate maze receipts" }
        require(fragments == receipts.sumOf { it.fragmentAward }) { "Maze rewards do not match receipts" }
        return MazeUserProfile(
            userId = json.getString("userId"),
            displayName = json.getString("displayName"),
            userSeed = json.getLong("userSeed"),
            walkPace = WalkPace.valueOf(json.getString("walkPace")),
            currentLevel = if (json.isNull("currentLevel")) null else decodeLevel(json.getJSONObject("currentLevel")),
            receipts = receipts,
            fragments = fragments,
        )
    }

    private fun decodeLevel(json: JSONObject): MazeSavedLevel = MazeSavedLevel(
        levelIndex = json.getInt("levelIndex"),
        seed = json.getLong("seed"),
        generatorVersion = json.getInt("generatorVersion"),
        layoutHash = json.getString("layoutHash"),
        layoutSnapshot = json.getString("layoutSnapshot"),
        checkpoint = MazeCheckpoint(
            MazeState.valueOf(json.getString("state")),
            MazeNode.valueOf(json.getString("safeNode")),
            json.optJSONArray("dynamicClosures")?.strings().orEmpty(),
            runCatching { MazeLayer.valueOf(json.optString("layer", MazeLayer.NOW.name)) }
                .getOrDefault(MazeLayer.NOW),
            json.optInt("layerRevision", 0).coerceAtLeast(0),
            json.optJSONArray("linkStates")?.strings().orEmpty(),
            json.optJSONArray("discoveredHints")?.strings().orEmpty(),
            json.optJSONArray("openedLayerEffects")?.strings().orEmpty(),
            bearingOpen = json.optBoolean("bearingOpen", false),
        ),
        safeCellId = json.getString("safeCellId"),
        visitedCells = json.getJSONArray("visitedCells").strings(),
        routeCells = json.getJSONArray("routeCells").strings(),
    )

    private fun decodeReceipt(json: JSONObject): MazeCompletionReceipt = MazeCompletionReceipt(
        receiptId = json.getString("receiptId"),
        levelIndex = json.getInt("levelIndex"),
        layoutHash = json.getString("layoutHash"),
        layoutSnapshot = json.getString("layoutSnapshot"),
        visitedCells = json.getJSONArray("visitedCells").strings(),
        routeCells = json.getJSONArray("routeCells").strings(),
        fragmentAward = json.getInt("fragmentAward"),
        viewed = json.getBoolean("viewed"),
    )

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
    private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)

    private companion object {
        const val KEY = "snapshot"
        const val SCHEMA_VERSION = 1
    }
}
