package com.example.mazestage.content

import android.util.Log
import com.example.mazestage.BuildConfig
import com.example.mazestage.input.MazeKeyboardStick
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

private const val TAG = "MazeStage"
private const val GATE_SECONDS = 0.85f
private const val WALL_SECONDS = 0.8f
internal const val COMPLETION_REVEAL_MS = 1_800L
private const val DEBUG_REPLAY_SPEED = 1.6f
private const val DEBUG_REPLAY_FRAME_MS = 50L
private const val DEBUG_KEY_TAP_SECONDS = 0.08f

private enum class MotionPhase {
    OPEN_GATE, OPEN_TARGET, CLOSE_SOURCE,
    ABORT_OPEN_SOURCE, ABORT_WAIT_SAFE, ABORT_CLOSE_TARGET, ABORT_REOPEN_TARGET,
}

data class MazeDebugReplayStatus(
    val enabled: Boolean,
    val running: Boolean,
    val completed: Boolean,
    val steps: Int,
    val state: MazeState,
    val layer: MazeLayer,
    val message: String,
)

/** Runtime evidence for the route decisions a player actually encountered. */
data class MazeDecisionStats(
    val staticJunctionsVisited: Int,
    val dynamicReconfigurations: Int,
    val layerSwitches: Int,
) {
    val weightedDecisionCount: Int
        get() = staticJunctionsVisited + dynamicReconfigurations * 3
}

private data class DebugReplayState(
    var lastMs: Long = 0L,
    var steps: Int = 0,
    var lastTarget: MazeTrigger? = null,
)

/** Main-thread app runtime. The headset and joystick both feed one virtual player position. */
internal class MazeSession(
    val scene: MazeScene,
    val model: MazeModel,
    var geometry: MazeWorldGeometry,
    startNode: MazeNode,
    startPoint: MazePoint = geometry.entrance.spawn,
    initialVisitedCells: List<String> = emptyList(),
    initialRouteCells: List<String> = emptyList(),
    initialDynamicClosures: List<String> = emptyList(),
    initialLayer: MazeLayer = MazeLayer.NOW,
    initialLayerRevision: Int = 0,
    initialLinkStates: List<String> = emptyList(),
    initialDiscoveredHints: List<String> = emptyList(),
    initialOpenedLayerEffects: List<String> = emptyList(),
    private val saveProgress: (MazeRunProgress) -> Unit,
    private val onCompleted: (MazeRunProgress) -> Unit,
    initialPace: WalkPace = WalkPace.STANDARD,
    private val savePace: (WalkPace) -> Unit = {},
    futureGeometry: MazeWorldGeometry? = null,
    enableCrossLayerEffects: Boolean = true,
    private val audio: MazeAudioController? = null,
) {
    private val crossLayerEffectsEnabled = enableCrossLayerEffects
    private val layerGeometries: Map<MazeLayer, MazeWorldGeometry> = mapOf(
        MazeLayer.NOW to geometry,
        MazeLayer.FUTURE to (futureGeometry ?: geometry),
    )
    var player: MazePoint = startPoint
        private set
    var facing = MazePoint(0f, -1f)
        private set
    private var lastLoggedPlayer = player
    private val visitedCells = initialVisitedCells.mapTo(mutableSetOf()) { MazeRouteCell.parse(it).key }
    private val starIds = geometry.layout.stars.mapTo(mutableSetOf(), MazeLogicalCells::cellKey)
    private val collectedStars = geometry.layout.collectedStars(visitedCells).toMutableSet()
    val collectedStarCount get() = collectedStars.size

    /**
     * The bearing shortcut, or null on a legacy map without one. Both layers share
     * the layout, so the bearing resolves once and applies to either layer.
     */
    val bearing: MazeBearingWall? by lazy {
        val key = geometry.layout.bearingPassageKey ?: return@lazy null
        val passage = geometry.passageByKey(key)
        val anchor = MazeBearingWall.solidNeighbour(geometry.layout, passage) ?: return@lazy null
        MazeBearingWall(passage.first, passage.second, anchor)
    }
    private val routeCells = initialRouteCells.mapTo(mutableListOf()) { MazeRouteCell.parse(it).key }
    private var lastCell: MazeRouteCell? = routeCells.lastOrNull()?.let(MazeRouteCell::parse)
    var pace: WalkPace = initialPace
        private set
    var activeLayer: MazeLayer = initialLayer
        private set

    val activeLinkCount get() = activeLinkStates.size
    val discoveredHintCount get() = discoveredHints.size
    val openedEffectCount get() = openedLayerEffects.size
    fun nearbyInscription(): MazeNode? {
        if (activeLayer != MazeLayer.NOW || !geometry.layout.sharedTimeline || activeLinkStates.isEmpty()) return null
        val cell = geometry.cellAt(player) ?: return null
        return crossLayerLinks.firstOrNull { link ->
            link.id in activeLinkStates && link.hintId !in discoveredHints &&
                geometry.layout.safeCells[link.targetNode] == cell
        }?.targetNode
    }

    val decisionStats: MazeDecisionStats
        get() = MazeDecisionStats(
            staticJunctionsVisited = visitedJunctions.size,
            dynamicReconfigurations = observedReconfigurationCount,
            layerSwitches = layerSwitchCount,
        )

    private var lastRoom: MazeNode = startNode
    private var physical: MazePoint? = null
    private var latestHeadsetRotation: Quat? = null
    private var latestHeadsetPosition: Vector3? = null
    private var lastMs = 0L
    private var transition: MazeTransition? = null
    private var phase: MotionPhase? = null
    private var debugReplay: DebugReplayState? = null
    private val visitedJunctions = mutableSetOf<String>()
    private var observedReconfigurationCount = initialDynamicClosures.size
    private var layerSwitchCount = 0
    private var layerSwitchInProgress = false
    private var layerRevision: Int = initialLayerRevision.coerceAtLeast(0)
    private val crossLayerLinks = MazeCrossLayerPlan.links(geometry.layout)
    private val activeLinkStates = initialLinkStates
        .takeIf { crossLayerEffectsEnabled }
        .orEmpty()
        .filter { state -> crossLayerLinks.any { it.id == state } }
        .toMutableSet()
    private val discoveredHints = initialDiscoveredHints
        .takeIf { crossLayerEffectsEnabled }
        .orEmpty()
        .filter { hint -> crossLayerLinks.any { it.hintId == hint } }
        .toMutableSet()
    private val openedLayerEffects = initialOpenedLayerEffects
        .takeIf { crossLayerEffectsEnabled }
        .orEmpty()
        .filter { effect -> crossLayerLinks.any { it.effectId == effect } }
        .toMutableSet()
    private val activeDynamicClosures = initialDynamicClosures
        .mapNotNull { closure ->
            geometry.layout.reconfigurations.firstOrNull { it.id == closure || it.closureKey == closure }?.id
        }
        .toMutableSet()
    private val readyReconfigurations = mutableSetOf<String>()
    private var g1Open = if (model.state == MazeState.T0) 0f else 1f
    private var leftOpen = if (model.state == MazeState.T1 || model.state == MazeState.T2) 1f else if (model.state == MazeState.T0) 1f else 0f
    private var rightOpen = if (model.state == MazeState.T3 || model.state == MazeState.T4) 1f else 0f
    private var g3Open = if (model.state == MazeState.T4) 1f else 0f

    init {
        geometry = requireNotNull(layerGeometries[activeLayer])
        if (crossLayerEffectsEnabled && geometry.layout.sharedTimeline) {
            activeLinkStates.addAll(MazeCrossLayerPlan.earnedLinks(crossLayerLinks, model.state))
        }
        scene.setActiveLayer(activeLayer)
        scene.setCollectedStars(collectedStars)
        scene.setTrail(geometry.layout.markedJunctions(visitedCells))
        syncPassageWalls()
        scene.setGates(g1Open, leftOpen, rightOpen, g3Open)
        scene.applyState(model.state)
        scene.setCrossLayerState(activeLinkStates, discoveredHints)
        syncBearing()
        // A checkpoint can place the player directly on P2. Treat that as an
        // occupied trigger until they leave, so restore does not reverse W2.
        for (trigger in MazeTrigger.entries) {
            model.observeTrigger(trigger, geometry.triggerInside(trigger, player), false, 0L)
        }
    }

    private fun syncBearing() {
        layerGeometries.values.forEach { it.setBearingOpen(model.bearingOpen) }
        scene.setBearingOpen(model.bearingOpen)
    }

    private fun updateBearing() {
        if (model.bearingOpen) return
        val shortcut = bearing ?: return
        if (geometry.cellAt(player) != shortcut.anchorCell) return
        model.openBearing()
        syncBearing()
        audio?.play(MazeCue.WALL)
        persist()
        Log.i(TAG, "bearing_opened anchor=${shortcut.anchorCell.col},${shortcut.anchorCell.row}")
    }

    var switchBlockedByWall = false
        private set

    internal fun restoreAfterShot(heading: Quat) {
        scene.setActiveLayer(activeLayer)
        scene.setGates(g1Open, leftOpen, rightOpen, g3Open)
        scene.applyState(model.state)
        scene.setCrossLayerState(activeLinkStates, discoveredHints)
        scene.setHeading(heading)
        physical = null
        latestHeadsetPosition = null
    }

    suspend fun toggleLayer(): Boolean = switchLayer(replay = false)

    private fun switchAvailable(replay: Boolean) = !model.completed && transition == null &&
        physical != null && !layerSwitchInProgress && (replay || debugReplay == null)

    fun palmHead(nowMs: Long): Vector3? = latestHeadsetPosition?.takeIf {
        switchAvailable(replay = false) && nowMs - lastMs in 0L..150L
    }

    private fun switchDestination(target: MazeWorldGeometry) =
        MazeLayerMapping.destination(geometry, target, player, openEdgesNow())

    fun hasSwitchDestination() = switchDestination(layerGeometries.getValue(activeLayer.toggled())) != null

    private suspend fun switchLayer(replay: Boolean): Boolean {
        switchBlockedByWall = false
        if (!switchAvailable(replay)) return false
        val nextLayer = activeLayer.toggled()
        val nextGeometry = requireNotNull(layerGeometries[nextLayer])
        val mappedPoint = switchDestination(nextGeometry)
        if (mappedPoint == null) {
            switchBlockedByWall = true
            audio?.play(MazeCue.BLOCKED)
            Log.i(TAG, "layer_switch_blocked target=$nextLayer reason=wall")
            return false
        }
        layerSwitchInProgress = true
        return try {
            audio?.changeLayer(nextLayer)
            scene.setActiveLayerBatched(nextLayer, mappedPoint, physical, latestHeadsetRotation)
            activeLayer = nextLayer
            geometry = nextGeometry
            player = mappedPoint
            layerRevision += 1
            layerSwitchCount += 1
            latestHeadsetRotation?.let(scene::alignToHeadset)
            physical?.let { scene.placeForPlayer(it.x, it.z, player) }
            recordPlayerCell()
            discoverCrossLayerHints(saveImmediately = false)
            persist()
            Log.i(TAG, "layer_switched layer=$activeLayer revision=$layerRevision player=${player.x},${player.z} switches=$layerSwitchCount")
            true
        } catch (failure: Exception) {
            audio?.changeLayer(activeLayer, withCue = false)
            throw failure
        } finally {
            layerSwitchInProgress = false
        }
    }

    fun turn(right: Boolean): Boolean {
        if (model.completed || layerSwitchInProgress || debugReplay != null) return false
        return scene.turn(if (right) 30f else -30f, physical ?: return false, player)
    }

    fun handLateral(position: Vector3): Float? {
        val head = physical ?: return null
        val forward = latestHeadsetRotation?.rotateVector(Vector3(0f, 0f, -1f)) ?: return null
        val length = sqrt(forward.x * forward.x + forward.z * forward.z)
        if (length < 0.1f) return null
        return ((position.z - head.z) * forward.x - (position.x - head.x) * forward.z) / length
    }

    fun onTracking(
        headsetPosition: Vector3,
        headsetRotation: Quat,
        stickX: Float,
        stickY: Float,
        paceTogglePressed: Boolean,
        nowMs: Long,
        allowMovement: Boolean = true,
        turnDegrees: Float = 0f,
        keyboardStick: MazeKeyboardStick? = null,
    ) {
        val valid = headsetPosition.x.isFinite() && headsetPosition.z.isFinite() && headsetRotation.isFinite()
        if (!valid) {
            latestHeadsetPosition = null
            Log.w(TAG, "hmd_tracking_invalid transition=${transition?.trigger}")
            return
        }
        if (model.completed) return
        val currentPhysical = MazePoint(headsetPosition.x, headsetPosition.z)
        latestHeadsetRotation = headsetRotation
        latestHeadsetPosition = headsetPosition
        if (layerSwitchInProgress) {
            physical = currentPhysical
            lastMs = nowMs
            scene.followDuringSwitch(currentPhysical)
            return
        }
        scene.alignToHeadset(headsetRotation)
        val deltaSeconds = ((nowMs - lastMs).coerceIn(0L, 50L)) / 1000f
        scene.tickGlow(deltaSeconds)
        if (!allowMovement) {
            physical = currentPhysical
            lastMs = nowMs
            scene.placeForPlayer(currentPhysical.x, currentPhysical.z, player)
            return
        }
        // A debug replay owns virtual movement for its duration. Keep the
        // headset anchored for rendering, but do not mix real tracking deltas
        // into the synthetic route.
        if (debugReplay != null) {
            physical = currentPhysical
            lastMs = nowMs
            scene.placeForPlayer(currentPhysical.x, currentPhysical.z, player)
            return
        }
        if (paceTogglePressed) {
            pace = pace.toggled()
            savePace(pace)
            Log.i(TAG, "walk_pace_changed pace=$pace speed=${pace.metersPerSecond}")
        }
        val previous = physical
        if (previous == null) {
            physical = currentPhysical
            lastMs = nowMs
            scene.placeForPlayer(currentPhysical.x, currentPhysical.z, player)
            Log.i(TAG, "hmd_tracking_ready physical=${headsetPosition.x},${headsetPosition.y},${headsetPosition.z} player=${player.x},${player.z} state=${model.state}")
            return
        }
        lastMs = nowMs
        val measuredDx = currentPhysical.x - previous.x
        val measuredDz = currentPhysical.z - previous.z
        // Recenter or tracking jumps should not teleport the player through a wall.
        val physicalDx = if (abs(measuredDx) <= 0.4f && abs(measuredDz) <= 0.4f) measuredDx else 0f
        val physicalDz = if (abs(measuredDx) <= 0.4f && abs(measuredDz) <= 0.4f) measuredDz else 0f
        physical = currentPhysical

        if (turnDegrees != 0f && turnDegrees.isFinite()) scene.turn(turnDegrees, currentPhysical, player)
        val forward3 = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        val magnitude = sqrt(forward3.x * forward3.x + forward3.z * forward3.z)
        val worldForwardX = if (magnitude > 0.001f) forward3.x / magnitude else 0f
        val worldForwardZ = if (magnitude > 0.001f) forward3.z / magnitude else -1f
        val localForward = scene.worldVectorToMaze(worldForwardX, worldForwardZ)
        facing = localForward
        val physicalLocal = scene.worldVectorToMaze(physicalDx, physicalDz)
        val debugStick = if (BuildConfig.DEBUG) keyboardStick else null
        val stickDelta = MazeLocomotion.stickDelta(
            debugStick?.x ?: stickX,
            debugStick?.y ?: stickY,
            localForward.x, localForward.z,
            if (debugStick?.tapped == true) maxOf(deltaSeconds, DEBUG_KEY_TAP_SECONDS) else deltaSeconds,
            pace,
        )
        val dx = physicalLocal.x + stickDelta.x
        val dz = physicalLocal.z + stickDelta.z
        val previousPoint = player
        player = geometry.move(player, dx, dz, openEdgesNow())
        // Only count virtual motion that survived sliding/collision on each axis.
        if (stickDelta.x != 0f || stickDelta.z != 0f) {
            val movedX = (player.x - previousPoint.x).coerceIn(minOf(0f, stickDelta.x), maxOf(0f, stickDelta.x))
            val movedZ = (player.z - previousPoint.z).coerceIn(minOf(0f, stickDelta.z), maxOf(0f, stickDelta.z))
            audio?.walk(sqrt(movedX * movedX + movedZ * movedZ))
        }
        processPlayerSample(currentPhysical, headsetRotation, nowMs, deltaSeconds)
    }

    /**
     * Start a deterministic simulator-only route replay. It is guarded at
     * runtime as well as at the UI call site, and never replaces the real
     * ControllerTrackingProvider path used by release builds.
     */
    fun startDebugReplay(nowMs: Long): Boolean {
        if (!BuildConfig.DEBUG || model.completed || transition != null || layerSwitchInProgress) return false
        debugReplay = DebugReplayState(lastMs = nowMs)
        Log.i(TAG, "debug_replay_started route=P1-K-P2-P3-EXIT state=${model.state} layer=$activeLayer")
        return true
    }

    /** Advance one replay frame. The caller should invoke this once per UI frame. */
    suspend fun debugReplayStep(nowMs: Long): MazeDebugReplayStatus {
        val replay = debugReplay
        if (!BuildConfig.DEBUG) return debugReplayStatus("disabled")
        if (replay == null) return debugReplayStatus("idle")
        if (model.completed) {
            debugReplay = null
            Log.i(TAG, "debug_replay_completed steps=${replay.steps} state=${model.state} layer=$activeLayer")
            return debugReplayStatus("completed", completed = true, steps = replay.steps)
        }
        val elapsed = (nowMs - replay.lastMs).coerceIn(1L, DEBUG_REPLAY_FRAME_MS)
        replay.lastMs = nowMs
        val targetTrigger = MazeGraph.nextObjective(model.state)
        val target = geometry.triggerCenters.getValue(targetTrigger)
        val path = geometry.routePath(player, target, openEdgesNow(), planAcrossTime = true)
        val waypoint = geometry.debugWaypoint(player, path)
        if (waypoint == null) {
            Log.w(TAG, "debug_replay_path_empty target=$targetTrigger state=${model.state} player=${player.x},${player.z}")
            stopDebugReplay()
            return debugReplayStatus("回放暂停，当前路线不可达")
        }
        if (transition == null && geometry.layout.sharedTimeline && !geometry.isWalkable(waypoint, openEdgesNow())) {
            if (switchLayer(replay = true)) return debugReplayStatus("切换时间层")
        }
        if (replay.steps % 60 == 0) {
            Log.i(TAG, "debug_replay_progress target=$targetTrigger path=${path.size} waypoint=${waypoint.x},${waypoint.z} player=${player.x},${player.z}")
        }
        val dx = waypoint.x - player.x
        val dz = waypoint.z - player.z
        val distance = kotlin.math.sqrt(dx * dx + dz * dz)
        val maxStep = DEBUG_REPLAY_SPEED * (elapsed / 1000f)
        val scale = if (distance > maxStep && distance > 0.001f) maxStep / distance else 1f
        if (replay.lastTarget != targetTrigger) {
            replay.lastTarget = targetTrigger
            Log.i(TAG, "debug_replay_target target=$targetTrigger state=${model.state} layer=$activeLayer")
        }
        debugInjectMovement(dx * scale, dz * scale, nowMs)
        replay.steps += 1
        return debugReplayStatus("running", steps = replay.steps)
    }

    fun stopDebugReplay() {
        if (debugReplay != null) Log.i(TAG, "debug_replay_stopped steps=${debugReplay?.steps}")
        debugReplay = null
    }

    private fun debugReplayStatus(
        message: String,
        completed: Boolean = false,
        steps: Int = debugReplay?.steps ?: 0,
    ) = MazeDebugReplayStatus(
        enabled = BuildConfig.DEBUG,
        running = debugReplay != null,
        completed = completed,
        steps = steps,
        state = model.state,
        layer = activeLayer,
        message = message,
    )

    /** Feed synthetic movement through the same collision and trigger code. */
    private fun debugInjectMovement(dx: Float, dz: Float, nowMs: Long) {
        if (model.completed) return
        val previousPoint = player
        player = geometry.move(player, dx, dz, openEdgesNow())
        audio?.walk(sqrt(distanceSquared(previousPoint, player)))
        val rotation = latestHeadsetRotation ?: Quat(Vector3(0f, 1f, 0f), 0f)
        processPlayerSample(physical ?: MazePoint(0f, 0f), rotation, nowMs, DEBUG_REPLAY_FRAME_MS / 1000f)
    }

    private fun processPlayerSample(
        currentPhysical: MazePoint,
        headsetRotation: Quat,
        nowMs: Long,
        deltaSeconds: Float,
    ) {
        if (abs(player.x - lastLoggedPlayer.x) + abs(player.z - lastLoggedPlayer.z) >= 0.5f) {
            lastLoggedPlayer = player
            Log.d(TAG, "player_moved x=${player.x} z=${player.z} state=${model.state}")
        }
        scene.placeForPlayer(currentPhysical.x, currentPhysical.z, player)
        val cellChanged = recordPlayerCell()
        updateReconfigurationTriggers()
        updateBearing()
        discoverCrossLayerHints()
        applyHiddenReconfigurations(headsetRotation)
        geometry.roomAt(player)?.let { room ->
            if (room != lastRoom) {
                lastRoom = room
                Log.i(TAG, "room_entered room=$room state=${model.state} player=${player.x},${player.z}")
            }
        }

        advanceTransition(deltaSeconds)
        for (trigger in MazeTrigger.entries) {
            val event = model.observeTrigger(trigger, geometry.triggerInside(trigger, player), true, nowMs)
            when (event) {
                is MazeEvent.Requested -> startTransition(event.transition)
                is MazeEvent.Committed -> {
                    audio?.play(MazeCue.KEY)
                    scene.applyState(model.state)
                    activateCrossLayerLinks(event.transition.trigger)
                    persist()
                    Log.i(TAG, "transition_committed trigger=${event.transition.trigger} from=${event.transition.from} to=${event.transition.to} player=${player.x},${player.z}")
                }
                MazeEvent.Completed -> {
                    audio?.play(MazeCue.COMPLETE)
                    onCompleted(progressSnapshot())
                    scene.showCompletedRoute(routeCells)
                    Log.i(TAG, "exit_reached player=${player.x},${player.z} state=${model.state}")
                    Log.i(TAG, "decision_summary static=${decisionStats.staticJunctionsVisited} dynamic=${decisionStats.dynamicReconfigurations} weighted=${decisionStats.weightedDecisionCount} layer_switches=${decisionStats.layerSwitches}")
                }
                null -> Unit
            }
        }
        if (cellChanged && !model.completed) persist()
    }

    private fun recordPlayerCell(): Boolean {
        val cell = geometry.cellAt(player) ?: return false
        val entry = MazeRouteCell(activeLayer, "${cell.col},${cell.row}")
        if (entry == lastCell) return false
        lastCell = entry
        visitedCells += entry.key
        if (entry.gridId in starIds && collectedStars.add(entry.gridId)) {
            scene.setCollectedStars(collectedStars)
            audio?.play(if (collectedStarCount == 3) MazeCue.ALL_STARS else MazeCue.STAR)
            Log.i(TAG, "star_collected layer=$activeLayer count=$collectedStarCount")
        }
        routeCells += entry.key
        if (geometry.layout.isJunction(cell)) {
            if (geometry.layout.sharedTimeline && cell !in geometry.layout.triggerCells.values) {
                scene.markJunction(cell)
            }
            visitedJunctions += entry.key
            Log.d(TAG, "junction_encountered layer=$activeLayer cell=${entry.gridId} total=${visitedJunctions.size}")
        }
        return true
    }

    private fun distanceSquared(a: MazePoint, b: MazePoint): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return dx * dx + dz * dz
    }

    suspend fun reset(): Boolean {
        if (model.completed || layerSwitchInProgress || debugReplay != null) return false
        val needsNewLayer = activeLayer != MazeLayer.NOW
        layerSwitchInProgress = needsNewLayer
        return try {
            audio?.stopEffects()
            audio?.changeLayer(MazeLayer.NOW, withCue = false)
            model.reset()
            syncBearing()
            transition = null
            phase = null
            activeLayer = MazeLayer.NOW
            geometry = requireNotNull(layerGeometries[activeLayer])
            player = geometry.entrance.spawn
            lastLoggedPlayer = player
            lastRoom = MazeNode.S
            visitedCells.clear()
            collectedStars.clear()
            scene.setCollectedStars(collectedStars)
            scene.setTrail(emptySet())
            routeCells.clear()
            lastCell = null
            visitedJunctions.clear()
            observedReconfigurationCount = 0
            layerSwitchCount = 0
            activeDynamicClosures.clear()
            readyReconfigurations.clear()
            activeLinkStates.clear()
            discoveredHints.clear()
            openedLayerEffects.clear()
            layerRevision = 0
            g1Open = 0f
            leftOpen = 1f
            rightOpen = 0f
            g3Open = 0f
            syncPassageWalls()
            scene.setGates(g1Open, leftOpen, rightOpen, g3Open)
            scene.applyState(model.state)
            scene.setCrossLayerState(activeLinkStates, discoveredHints)
            if (needsNewLayer) scene.setActiveLayerBatched(activeLayer, player, physical, latestHeadsetRotation)
            latestHeadsetRotation?.let(scene::alignToHeadset)
            physical?.let { scene.placeForPlayer(it.x, it.z, player) }
            persist()
            Log.i(TAG, "maze_reset player=${player.x},${player.z}")
            true
        } finally {
            layerSwitchInProgress = false
        }
    }

    private fun startTransition(request: MazeTransition) {
        transition = request
        audio?.play(MazeCue.PRESS)
        audio?.play(if (request.trigger == MazeTrigger.P2) MazeCue.WALL else MazeCue.GATE)
        phase = if (request.trigger == MazeTrigger.P2) MotionPhase.OPEN_TARGET else MotionPhase.OPEN_GATE
        Log.i(TAG, "transition_requested trigger=${request.trigger} from=${request.from} to=${request.to} player=${player.x},${player.z}")
    }

    private fun advanceTransition(dt: Float) {
        val current = transition ?: return
        when (phase) {
            MotionPhase.OPEN_GATE -> {
                if (current.trigger == MazeTrigger.P1) g1Open = min(1f, g1Open + dt / GATE_SECONDS)
                if (current.trigger == MazeTrigger.P3) g3Open = min(1f, g3Open + dt / GATE_SECONDS)
                if (g1Open >= 1f && current.trigger == MazeTrigger.P1 || g3Open >= 1f && current.trigger == MazeTrigger.P3) commit()
            }
            MotionPhase.OPEN_TARGET -> {
                if (!geometry.isHSafe(player)) {
                    phase = MotionPhase.ABORT_WAIT_SAFE
                } else {
                    setTargetOpen(current, min(1f, targetOpen(current) + dt / WALL_SECONDS))
                    if (targetOpen(current) >= 1f) {
                        phase = MotionPhase.CLOSE_SOURCE
                        audio?.play(MazeCue.WALL)
                    }
                }
            }
            MotionPhase.CLOSE_SOURCE -> {
                if (!geometry.isHSafe(player) || geometry.intersectsW2Sweep(player)) {
                    phase = MotionPhase.ABORT_OPEN_SOURCE
                    Log.i(TAG, "transition_wait_retreat trigger=P2 player=${player.x},${player.z}")
                } else {
                    setSourceOpen(current, (sourceOpen(current) - dt / WALL_SECONDS).coerceAtLeast(0f))
                    if (sourceOpen(current) <= 0f) commit()
                }
            }
            MotionPhase.ABORT_OPEN_SOURCE -> {
                setSourceOpen(current, min(1f, sourceOpen(current) + dt / WALL_SECONDS))
                if (sourceOpen(current) >= 1f) phase = MotionPhase.ABORT_WAIT_SAFE
            }
            MotionPhase.ABORT_WAIT_SAFE -> {
                // Keep both passages available until the player has returned to the safe hub.
                setTargetOpen(current, min(1f, targetOpen(current) + dt / WALL_SECONDS))
                if (geometry.isHSafe(player) && targetOpen(current) >= 1f) phase = MotionPhase.ABORT_CLOSE_TARGET
            }
            MotionPhase.ABORT_CLOSE_TARGET -> {
                if (!geometry.isHSafe(player)) {
                    phase = MotionPhase.ABORT_REOPEN_TARGET
                } else {
                    setTargetOpen(current, (targetOpen(current) - dt / WALL_SECONDS).coerceAtLeast(0f))
                    if (targetOpen(current) <= 0f) {
                        model.cancelPending()
                        audio?.play(MazeCue.BLOCKED)
                        transition = null
                        phase = null
                        Log.i(TAG, "transition_cancelled trigger=P2 state=${model.state} player=${player.x},${player.z}")
                    }
                }
            }
            MotionPhase.ABORT_REOPEN_TARGET -> {
                setTargetOpen(current, min(1f, targetOpen(current) + dt / WALL_SECONDS))
                if (targetOpen(current) >= 1f) phase = MotionPhase.ABORT_WAIT_SAFE
            }
            null -> Unit
        }
        scene.setGates(g1Open, leftOpen, rightOpen, g3Open)
    }

    private fun commit() {
        val committed = model.commitPending(
            playerInHSafeZone = geometry.isHSafe(player),
            sweepClear = !geometry.intersectsW2Sweep(player),
            trackingValid = true,
        ) ?: return
        transition = null
        phase = null
        scene.applyState(model.state)
        audio?.play(if (committed.transition.trigger == MazeTrigger.P3) MazeCue.EXIT else MazeCue.LOCK)
        activateCrossLayerLinks(committed.transition.trigger)
        persist()
        Log.i(TAG, "transition_committed trigger=${committed.transition.trigger} from=${committed.transition.from} to=${committed.transition.to} player=${player.x},${player.z}")
    }

    private fun sourceOpen(transition: MazeTransition) = if (transition.from == MazeState.T2) leftOpen else rightOpen
    private fun targetOpen(transition: MazeTransition) = if (transition.to == MazeState.T3) rightOpen else leftOpen
    private fun setSourceOpen(transition: MazeTransition, value: Float) {
        if (transition.from == MazeState.T2) leftOpen = value else rightOpen = value
    }
    private fun setTargetOpen(transition: MazeTransition, value: Float) {
        if (transition.to == MazeState.T3) rightOpen = value else leftOpen = value
    }

    private fun openEdgesNow(): Set<MazeEdge> = buildSet {
        if (g1Open >= 1f) add(MazeEdge.S_H)
        if (leftOpen >= 1f) add(MazeEdge.H_A)
        if (rightOpen >= 1f) add(MazeEdge.H_C)
        if (g3Open >= 1f) add(MazeEdge.C_E)
    }

    private fun persist() {
        if (model.pendingTransition == null) saveProgress(progressSnapshot())
    }

    private fun progressSnapshot(): MazeRunProgress {
        val savedCell = if (geometry.layout.sharedTimeline) geometry.mappingCell(player, openEdgesNow())
            else geometry.cellAt(player)
        val safeNode = savedCell?.node ?: when (model.state) {
            MazeState.T0 -> MazeNode.S
            MazeState.T1, MazeState.T2, MazeState.T3 -> MazeNode.H
            MazeState.T4 -> MazeNode.C
        }
        val safeCellId = savedCell?.let { cell ->
            if (activeLayer == MazeLayer.NOW || geometry.layout.sharedTimeline) "${cell.col},${cell.row}"
            else "logical:${MazeLogicalCells.id(geometry.layout, cell)}"
        } ?: lastCell?.gridIdIn(MazeLayer.NOW)?.takeIf {
            !geometry.layout.sharedTimeline && activeLayer == MazeLayer.NOW
        } ?: "entrance"
        return MazeRunProgress(
            checkpoint = model.checkpoint(safeNode).copy(
                dynamicClosures = activeDynamicClosures.toList(),
                layer = activeLayer,
                layerRevision = layerRevision,
                linkStates = activeLinkStates.toList(),
                discoveredHints = discoveredHints.toList(),
                openedLayerEffects = openedLayerEffects.toList(),
            ),
            safeCellId = safeCellId,
            visitedCells = visitedCells.toList(),
            routeCells = routeCells.toList(),
        )
    }

    private fun syncPassageWalls() {
        layerGeometries.values.forEach { world ->
            world.setDynamicClosures(activeDynamicClosures)
            if (crossLayerEffectsEnabled) world.setCrossLayerEffects(openedLayerEffects)
        }
        scene.syncPassageWalls()
    }

    private fun activateCrossLayerLinks(trigger: MazeTrigger) {
        if (!crossLayerEffectsEnabled) return
        val earned = if (geometry.layout.sharedTimeline) {
            MazeCrossLayerPlan.earnedLinks(crossLayerLinks, model.state)
        } else {
            crossLayerLinks.filter { it.sourceLayer == activeLayer && it.sourceTrigger == trigger }.map { it.id }
        }
        val changed = activeLinkStates.addAll(earned)
        if (changed) {
            scene.setCrossLayerState(activeLinkStates, discoveredHints)
            Log.i(TAG, "cross_layer_links_activated links=$activeLinkStates")
        }
    }

    private fun discoverCrossLayerHints(saveImmediately: Boolean = true) {
        if (!crossLayerEffectsEnabled) return
        val cell = geometry.cellAt(player) ?: return
        val changed = crossLayerLinks
            .filter { it.targetLayer == activeLayer && it.id in activeLinkStates }
            .filter { it.targetNode == cell.node && geometry.layout.safeCells[it.targetNode] == cell }
            .map { it.hintId }
            .filter { discoveredHints.add(it) }
            .isNotEmpty()
        if (changed) {
            crossLayerLinks
                .filter { it.hintId in discoveredHints && it.effectPassageKey != null }
                .forEach { openedLayerEffects += it.effectId }
            syncPassageWalls()
            scene.setCrossLayerState(activeLinkStates, discoveredHints)
            audio?.play(MazeCue.HINT)
            if (saveImmediately) persist()
            Log.i(TAG, "cross_layer_hints_discovered hints=$discoveredHints")
        }
    }

    private fun updateReconfigurationTriggers() {
        val cellId = geometry.cellAt(player)?.let { "${it.col},${it.row}" } ?: return
        val next = geometry.layout.reconfigurations
            .firstOrNull { it.id !in activeDynamicClosures }
        if (next?.triggerCellId == cellId) readyReconfigurations += next.id
    }

    /** Apply only remote closures, never a wall change in front of the player. */
    private fun applyHiddenReconfigurations(headsetRotation: Quat) {
        if (readyReconfigurations.isEmpty()) return
        val forward = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        val localForward = scene.worldVectorToMaze(forward.x, forward.z)
        val forwardLength = sqrt(localForward.x * localForward.x + localForward.z * localForward.z)
        for (change in geometry.layout.reconfigurations.filter { it.id in readyReconfigurations }) {
            val passage = geometry.passageByKey(change.closureKey)
            val center = geometry.passageCenter(passage)
            val toChangeX = center.x - player.x
            val toChangeZ = center.z - player.z
            val distance = sqrt(toChangeX * toChangeX + toChangeZ * toChangeZ)
            val dot = if (distance > 0.001f && forwardLength > 0.001f) {
                (toChangeX * localForward.x + toChangeZ * localForward.z) / (distance * forwardLength)
            } else 1f
            if (distance < 3f || dot > 0.2f) continue
            if (abs(player.x - center.x) < 1.2f && abs(player.z - center.z) < 1.2f) continue
            val objectiveCell = geometry.layout.triggerCells.getValue(MazeGraph.nextObjective(model.state))
            val nextClosedPassages = MazeCrossLayerPlan.closedPassages(
                geometry.layout, activeLayer, activeDynamicClosures + change.id,
                openedLayerEffects, crossLayerEffectsEnabled,
            )
            val closesPassage = change.closureKey in nextClosedPassages &&
                change.closureKey !in geometry.closedPassageKeys
            if (closesPassage && !geometry.canReach(player, objectiveCell, openEdgesNow(), change.closureKey,
                    planAcrossTime = geometry.layout.sharedTimeline)) {
                // A remote wall may still be the only return edge from the
                // player's current branch. Keep it pending until the player
                // has crossed back to a component with a valid objective path.
                Log.i(TAG, "hidden_reconfiguration_deferred id=${change.id} reason=would_strand_player")
                continue
            }
            activeDynamicClosures += change.id
            readyReconfigurations.remove(change.id)
            observedReconfigurationCount += 1
            if (closesPassage && forwardLength > 0.001f) {
                val right = (localForward.x * toChangeZ - localForward.z * toChangeX) / (distance * forwardLength)
                audio?.play(MazeCue.WALL, volume = 0.48f, pan = right.coerceIn(-0.7f, 0.7f))
            }
            syncPassageWalls()
            persist()
            Log.i(TAG, "hidden_reconfiguration_committed id=${change.id} closure=${change.closureKey} observed=$observedReconfigurationCount weighted=${decisionStats.weightedDecisionCount}")
        }
    }
}
