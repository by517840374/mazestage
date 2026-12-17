package com.example.mazestage.content

/** The five stable puzzle states. Moving walls and gates are represented by [MazeModel.pendingTransition]. */
enum class MazeState { T0, T1, T2, T3, T4 }

/** Logical time layer. NOW is the compatible default for legacy saves. */
enum class MazeLayer {
    NOW, FUTURE;

    fun toggled(): MazeLayer = if (this == NOW) FUTURE else NOW
}

enum class MazeNode { S, H, A, C, E }

enum class MazeTrigger { P1, K, P2, P3, EXIT }

enum class MazeEdge(val first: MazeNode, val second: MazeNode) {
    S_H(MazeNode.S, MazeNode.H),
    H_A(MazeNode.H, MazeNode.A),
    H_C(MazeNode.H, MazeNode.C),
    C_E(MazeNode.C, MazeNode.E);

    fun touches(node: MazeNode) = first == node || second == node
    fun other(node: MazeNode) = if (first == node) second else first
}

data class MazeTransition(val trigger: MazeTrigger, val from: MazeState, val to: MazeState)

data class MazeCheckpoint(
    val state: MazeState,
    val safeNode: MazeNode,
    val dynamicClosures: List<String> = emptyList(),
    val layer: MazeLayer = MazeLayer.NOW,
    val layerRevision: Int = 0,
    val linkStates: List<String> = emptyList(),
    val discoveredHints: List<String> = emptyList(),
    val openedLayerEffects: List<String> = emptyList(),
    val bearingOpen: Boolean = false,
)

sealed class MazeEvent {
    data class Requested(val transition: MazeTransition) : MazeEvent()
    data class Committed(val transition: MazeTransition) : MazeEvent()
    data object Completed : MazeEvent()
}

/** A graph shared by puzzle validation, path hints, and collision-door decisions. */
object MazeGraph {
    fun openEdges(state: MazeState): Set<MazeEdge> = when (state) {
        MazeState.T0 -> emptySet()
        MazeState.T1, MazeState.T2 -> setOf(MazeEdge.S_H, MazeEdge.H_A)
        MazeState.T3 -> setOf(MazeEdge.S_H, MazeEdge.H_C)
        MazeState.T4 -> setOf(MazeEdge.S_H, MazeEdge.H_C, MazeEdge.C_E)
    }

    fun nextObjective(state: MazeState): MazeTrigger = when (state) {
        MazeState.T0 -> MazeTrigger.P1
        MazeState.T1 -> MazeTrigger.K
        MazeState.T2 -> MazeTrigger.P2
        MazeState.T3 -> MazeTrigger.P3
        MazeState.T4 -> MazeTrigger.EXIT
    }

    fun canReach(state: MazeState, from: MazeNode, goal: MazeNode): Boolean {
        if (from == goal) return true
        val visited = mutableSetOf(from)
        val queue = ArrayDeque<MazeNode>()
        queue.add(from)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            for (edge in openEdges(state)) {
                if (!edge.touches(node)) continue
                val neighbour = edge.other(node)
                if (neighbour == goal) return true
                if (visited.add(neighbour)) queue.add(neighbour)
            }
        }
        return false
    }

    /** Searches movement and legal trigger transitions, including the optional P2 reversal. */
    fun hasSolutionFrom(state: MazeState, room: MazeNode): Boolean {
        val visited = mutableSetOf(state to room)
        val queue = ArrayDeque<Pair<MazeState, MazeNode>>()
        queue.add(state to room)
        while (queue.isNotEmpty()) {
            val (currentState, currentRoom) = queue.removeFirst()
            if (currentState == MazeState.T4 && currentRoom == MazeNode.E) return true
            val moves = openEdges(currentState).filter { it.touches(currentRoom) }
                .map { currentState to it.other(currentRoom) }
            val transitions = when {
                currentState == MazeState.T0 && currentRoom == MazeNode.S -> listOf(MazeState.T1 to currentRoom)
                currentState == MazeState.T1 && currentRoom == MazeNode.A -> listOf(MazeState.T2 to currentRoom)
                currentState == MazeState.T2 && currentRoom == MazeNode.H -> listOf(MazeState.T3 to currentRoom)
                currentState == MazeState.T3 && currentRoom == MazeNode.H -> listOf(MazeState.T2 to currentRoom)
                currentState == MazeState.T3 && currentRoom == MazeNode.C -> listOf(MazeState.T4 to currentRoom)
                else -> emptyList()
            }
            for (next in moves + transitions) {
                if (visited.add(next)) queue.add(next)
            }
        }
        return false
    }
}

/**
 * Pure puzzle logic. The scene owns trigger volumes, player collision, wall animation, and saving.
 * Call [observeTrigger] once per trigger per tracking sample. Commit a requested transition only
 * after its visible wall/gate and collision shape have reached their target positions.
 */
class MazeModel(private val p2CooldownMs: Long = 350L) {
    var state: MazeState = MazeState.T0
        private set
    var pendingTransition: MazeTransition? = null
        private set
    var completed: Boolean = false
        private set

    private val occupiedTriggers = mutableSetOf<MazeTrigger>()
    private val suppressedTriggers = mutableSetOf<MazeTrigger>()
    private var nextP2AllowedAtMs = Long.MIN_VALUE

    val hasKey: Boolean get() = state == MazeState.T2 || state == MazeState.T3 || state == MazeState.T4

    /** The bearing shortcut is shoved open once the player finds it. */
    var bearingOpen: Boolean = false
        private set

    /** Open the bearing shortcut, collapsing the panel into the far wall. */
    fun openBearing() {
        bearingOpen = true
    }

    fun observeTrigger(
        trigger: MazeTrigger,
        inside: Boolean,
        trackingValid: Boolean,
        nowMs: Long,
    ): MazeEvent? {
        if (!trackingValid) {
            if (inside) {
                occupiedTriggers.add(trigger)
                suppressedTriggers.add(trigger)
            }
            return null
        }
        if (!inside) {
            occupiedTriggers.remove(trigger)
            suppressedTriggers.remove(trigger)
            return null
        }
        if (!occupiedTriggers.add(trigger) || trigger in suppressedTriggers) return null
        if (pendingTransition != null || completed) return null

        val transition = when (trigger) {
            MazeTrigger.P1 -> if (state == MazeState.T0) MazeTransition(trigger, state, MazeState.T1) else null
            MazeTrigger.K -> if (state == MazeState.T1) MazeTransition(trigger, state, MazeState.T2) else null
            MazeTrigger.P2 -> if (state == MazeState.T2 || state == MazeState.T3) {
                if (nowMs < nextP2AllowedAtMs) null else {
                    nextP2AllowedAtMs = nowMs + p2CooldownMs
                    MazeTransition(trigger, state, if (state == MazeState.T2) MazeState.T3 else MazeState.T2)
                }
            } else null
            MazeTrigger.P3 -> if (state == MazeState.T3 && hasKey) MazeTransition(trigger, state, MazeState.T4) else null
            MazeTrigger.EXIT -> {
                if (state == MazeState.T4) {
                    completed = true
                    return MazeEvent.Completed
                }
                null
            }
        } ?: return null

        if (trigger == MazeTrigger.K) {
            state = transition.to
            return MazeEvent.Committed(transition)
        }
        pendingTransition = transition
        return MazeEvent.Requested(transition)
    }

    /** A P2 switch can finish only while the player remains clear in H and tracking is valid. */
    fun commitPending(
        playerInHSafeZone: Boolean = true,
        sweepClear: Boolean = true,
        trackingValid: Boolean = true,
    ): MazeEvent.Committed? {
        val transition = pendingTransition ?: return null
        if (!trackingValid) return null
        if (transition.trigger == MazeTrigger.P2 && (!playerInHSafeZone || !sweepClear)) return null
        state = transition.to
        pendingTransition = null
        return MazeEvent.Committed(transition)
    }

    /** The scene must first retract moving walls safely before cancelling an in-flight switch. */
    fun cancelPending() {
        pendingTransition = null
    }

    fun checkpoint(safeNode: MazeNode): MazeCheckpoint {
        require(pendingTransition == null) { "Cannot checkpoint a moving gate or wall" }
        require(MazeGraph.canReach(state, fallbackNode(state), safeNode)) { "Safe node is unreachable in $state" }
        return MazeCheckpoint(state, safeNode, bearingOpen = bearingOpen)
    }

    /** Restores a stable state and chooses its fallback when a saved node is no longer reachable. */
    fun restore(checkpoint: MazeCheckpoint): MazeNode {
        state = checkpoint.state
        pendingTransition = null
        completed = false
        occupiedTriggers.clear()
        suppressedTriggers.clear()
        nextP2AllowedAtMs = Long.MIN_VALUE
        bearingOpen = checkpoint.bearingOpen
        val fallback = fallbackNode(state)
        return if (MazeGraph.canReach(state, fallback, checkpoint.safeNode)) checkpoint.safeNode else fallback
    }

    fun reset() {
        restore(MazeCheckpoint(MazeState.T0, MazeNode.S))
    }

    private fun fallbackNode(state: MazeState): MazeNode = when (state) {
        MazeState.T0 -> MazeNode.S
        MazeState.T1, MazeState.T2, MazeState.T3 -> MazeNode.H
        MazeState.T4 -> MazeNode.C
    }
}
