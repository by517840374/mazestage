package com.example.mazestage.content

/** A deliberately small first cross-layer contract. Effects are additive and
 * cannot open a core gate, so the existing T0-T4 script remains authoritative. */
enum class MazeHintDirection { LEFT, RIGHT, FORWARD }

data class MazeLayerLink(
    val id: String,
    val sourceLayer: MazeLayer,
    val sourceTrigger: MazeTrigger,
    val targetLayer: MazeLayer,
    val targetNode: MazeNode,
    val hintId: String,
    val direction: MazeHintDirection,
    val effectId: String,
    val effectPassageKey: String?,
)

/** Deterministic links derived from the saved NOW layout, never from world Z. */
object MazeCrossLayerPlan {
    fun links(layout: MazeLayout): List<MazeLayerLink> {
        val direction = if ((layout.seed and 1L) == 0L) {
            MazeHintDirection.LEFT
        } else {
            MazeHintDirection.RIGHT
        }
        val firstEffect = layout.reconfigurations.firstOrNull()?.closureKey
        val secondEffect = layout.reconfigurations.drop(1).firstOrNull()?.closureKey
        return listOf(
            MazeLayerLink(
                id = "now_p1_future_h",
                sourceLayer = MazeLayer.NOW,
                sourceTrigger = MazeTrigger.P1,
                targetLayer = MazeLayer.FUTURE,
                targetNode = MazeNode.H,
                hintId = "future_h_direction",
                direction = direction,
                effectId = "now_h_bridge_open",
                effectPassageKey = firstEffect,
            ),
            MazeLayerLink(
                id = "now_k_future_c",
                sourceLayer = MazeLayer.NOW,
                sourceTrigger = MazeTrigger.K,
                targetLayer = MazeLayer.FUTURE,
                targetNode = MazeNode.C,
                hintId = "future_c_exit_alignment",
                direction = if (direction == MazeHintDirection.LEFT) {
                    MazeHintDirection.RIGHT
                } else {
                    MazeHintDirection.LEFT
                },
                effectId = "now_c_bridge_open",
                effectPassageKey = secondEffect,
            ),
        )
    }

    // Both eras share progress. Derive earned links on restore, too, for saves
    // where a trigger in FUTURE advanced the puzzle but missed its link.
    internal fun earnedLinks(links: List<MazeLayerLink>, state: MazeState): Set<String> =
        links.filter { link ->
            when (link.sourceTrigger) {
                MazeTrigger.P1 -> state != MazeState.T0
                MazeTrigger.K -> state >= MazeState.T2
                else -> false
            }
        }.mapTo(mutableSetOf()) { it.id }

    fun knownIds(layout: MazeLayout): Set<String> = links(layout).map { it.id }.toSet()

    fun knownHintIds(layout: MazeLayout): Set<String> = links(layout).map { it.hintId }.toSet()

    internal fun closedPassages(
        layout: MazeLayout,
        layer: MazeLayer,
        dynamicClosures: Set<String>,
        openedEffects: Set<String>,
        effectsEnabled: Boolean,
    ): Set<String> {
        val effectsByPassage = if (effectsEnabled && layer == MazeLayer.NOW) {
            links(layout).mapNotNull { link -> link.effectPassageKey?.let { it to link.effectId } }.toMap()
        } else emptyMap()
        val closedPassages = dynamicClosures.filterTo(mutableSetOf()) { ':' in it }
        layout.timePassages.forEach { (passage, openIn) ->
            if (layer != openIn) closedPassages += passage
        }
        layout.reconfigurations.forEach { change ->
            val effect = effectsByPassage[change.closureKey]
            val closed = if (effect != null) effect !in openedEffects
                else change.id in dynamicClosures || change.closureKey in closedPassages
            if (closed) closedPassages += change.closureKey else closedPassages -= change.closureKey
        }
        return closedPassages
    }
}

/** Product-graph validation for the first causal link slice. */
object MazeDualLayerValidator {
    private data class Node(
        val layer: MazeLayer,
        val state: MazeState,
        val cell: MazeCell,
        val links: Set<String>,
        val effects: Set<String>,
        val closures: Set<String>,
    )

    fun validate(layout: MazeLayout): List<String> {
        if (layout.sharedTimeline) {
            val start = layout.safePoints.getValue(MazeNode.S)
            val plate = layout.triggerCells.getValue(MazeTrigger.P1)
            for (layer in MazeLayer.entries) {
                if (MazeWorldGeometry(layout, layer).canReach(start, plate, emptySet())) {
                    return listOf("First puzzle can be bypassed in $layer")
                }
            }
        }
        val future = MazeLayerVariant.future(layout)
        val links = MazeCrossLayerPlan.links(layout)
        val nowIds = MazeLogicalCells.ids(layout)
        val futureIds = MazeLogicalCells.ids(future)
        val nowByLogical = layout.cells.associateBy { nowIds.getValue(MazeLogicalCells.cellKey(it)) }
        val futureByLogical = future.cells.associateBy { futureIds.getValue(MazeLogicalCells.cellKey(it)) }
        val starts = listOf(
            Node(
                MazeLayer.NOW,
                MazeState.T0,
                layout.safeCells.getValue(MazeNode.S),
                emptySet(),
                emptySet(),
                emptySet(),
            ),
        )
        val queue = ArrayDeque<Node>()
        val visited = mutableSetOf<Node>()
        starts.forEach { queue.addLast(it); visited += it }
        val exitNow = layout.triggerCells.getValue(MazeTrigger.EXIT)
        val exitFuture = future.triggerCells.getValue(MazeTrigger.EXIT)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current.state == MazeState.T4 &&
                ((current.layer == MazeLayer.NOW && current.cell == exitNow) ||
                    (current.layer == MazeLayer.FUTURE && current.cell == exitFuture))) {
                return emptyList()
            }

            val layerLayout = if (current.layer == MazeLayer.NOW) layout else future
            val openEdges = MazeGraph.openEdges(current.state)
            val closed = MazeCrossLayerPlan.closedPassages(
                layerLayout, current.layer, current.closures, current.effects, effectsEnabled = true,
            )
            for (passage in layerLayout.passages) {
                if (passage.gate != null && passage.gate !in openEdges) continue
                if (mazePassageKey(passage) in closed) continue
                val next = when (current.cell) {
                    passage.first -> passage.second
                    passage.second -> passage.first
                    else -> continue
                }
                enqueue(current.copy(cell = next), queue, visited)
            }

            val transition = when {
                (layout.sharedTimeline || current.layer == MazeLayer.NOW) && current.state == MazeState.T0 &&
                    current.cell == layout.triggerCells.getValue(MazeTrigger.P1) ->
                    current.copy(state = MazeState.T1, links = current.links + "now_p1_future_h")
                (layout.sharedTimeline || current.layer == MazeLayer.NOW) && current.state == MazeState.T1 &&
                    current.cell == layout.triggerCells.getValue(MazeTrigger.K) ->
                    current.copy(state = MazeState.T2, links = current.links + "now_k_future_c")
                current.state == MazeState.T2 && current.cell == layerLayout.triggerCells.getValue(MazeTrigger.P2) ->
                    current.copy(state = MazeState.T3)
                current.state == MazeState.T3 && current.cell == layerLayout.triggerCells.getValue(MazeTrigger.P2) ->
                    current.copy(state = MazeState.T2)
                current.state == MazeState.T3 && current.cell == layerLayout.triggerCells.getValue(MazeTrigger.P3) ->
                    current.copy(state = MazeState.T4)
                else -> null
            }
            if (transition != null) enqueue(transition, queue, visited)

            val ids = if (current.layer == MazeLayer.NOW) nowIds else futureIds
            val logical = ids.getValue(MazeLogicalCells.cellKey(current.cell))
            val mapped = if (layout.sharedTimeline) current.cell else if (current.layer == MazeLayer.NOW) {
                futureByLogical[logical] ?: future.safeCells[current.cell.node]
            } else {
                nowByLogical[logical] ?: layout.safeCells[current.cell.node]
            }
            if (mapped != null) enqueue(current.copy(
                layer = current.layer.toggled(),
                cell = mapped,
            ), queue, visited)

            if (current.layer == MazeLayer.FUTURE) {
                links.filter { it.id in current.links && it.targetLayer == MazeLayer.FUTURE }
                    .filter { it.targetNode == current.cell.node && future.safeCells[it.targetNode] == current.cell }
                    .forEach { link ->
                        enqueue(current.copy(effects = current.effects + link.effectId), queue, visited)
                    }
            }

            // Reconfigurations are intentionally ordered. This matches the
            // generator's prefix-safety proof and keeps the product graph
            // bounded while still combining every closure with both effects.
            val nextChange = layerLayout.reconfigurations
                .firstOrNull { it.id !in current.closures }
            if (nextChange != null &&
                nextChange.triggerCellId == "${current.cell.col},${current.cell.row}") {
                val nextClosures = current.closures + nextChange.id
                if (canReachObjective(
                        layerLayout,
                        current.layer,
                        current.state,
                        current.cell,
                        current.effects,
                        nextClosures,
                    )
                ) {
                    enqueue(current.copy(closures = nextClosures), queue, visited)
                }
            }
        }
        return listOf("Dual-layer product graph cannot reach EXIT for seed ${layout.seed}")
    }

    private fun enqueue(node: Node, queue: ArrayDeque<Node>, visited: MutableSet<Node>) {
        if (visited.add(node)) queue.addLast(node)
    }

    private fun canReachObjective(
        layout: MazeLayout,
        layer: MazeLayer,
        state: MazeState,
        origin: MazeCell,
        effects: Set<String>,
        closures: Set<String>,
    ): Boolean {
        val target = layout.triggerCells.getValue(MazeGraph.nextObjective(state))
        val open = MazeGraph.openEdges(state)
        val closed = MazeCrossLayerPlan.closedPassages(layout, layer, closures, effects, effectsEnabled = true)
        val reached = mutableSetOf(origin)
        val queue = ArrayDeque<MazeCell>()
        queue.addLast(origin)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current == target) return true
            for (passage in layout.passages) {
                if (passage.gate != null && passage.gate !in open) continue
                if (mazePassageKey(passage) in closed) continue
                val next = when (current) {
                    passage.first -> passage.second
                    passage.second -> passage.first
                    else -> continue
                }
                if (reached.add(next)) queue.addLast(next)
            }
        }
        return false
    }
}
