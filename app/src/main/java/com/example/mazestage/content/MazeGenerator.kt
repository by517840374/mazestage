package com.example.mazestage.content

import java.util.Collections
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot

/** Deterministic, bounded region grammar. The four gate edges remain the puzzle's cut edges. */
object MazeGenerator {
    fun baseline(): MazeLayout {
        val cells = MazeGeometry.cells.toList()
        fun at(point: MazePoint) = cells.first { it.center == point }
        val layout = MazeLayout(
            seed = 0L,
            cells = cells,
            passages = MazeGeometry.passages.toList(),
            triggerCells = MazeGeometry.triggerCenters.mapValues { at(it.value) },
            safeCells = MazeGeometry.safePoints.mapValues { at(it.value) },
            entrance = entranceFor(at(MazeGeometry.safePoints.getValue(MazeNode.S)), EntranceSide.LEFT),
        )
        return LayoutValidator.requireValid(layout)
    }

    fun generate(seed: Long): MazeLayout {
        val candidate = generateInternal(seed, requireDualLayer = true, branching = true)
        return carveBearingWall(candidate)
    }

    /**
     * Carve one hidden shortcut and remember it as [MazeLayout.bearingPassageKey],
     * the edge the player shoves open behind a bearing panel. The candidate is
     * picked from the passages that survive generation untouched; the caller
     * revalidates the full layout, so a rejected carve simply leaves the base map.
     */
    private fun carveBearingWall(base: MazeLayout): MazeLayout {
        var carved = base
        for (passage in MazeBearingWall.carveCandidates(base)) {
            val attempt = base.copy(
                passages = base.passages + passage,
                bearingPassageKey = mazePassageKey(passage),
            )
            if (LayoutValidator.validate(attempt).isEmpty() &&
                MazeDualLayerValidator.validate(attempt).isEmpty() &&
                attempt.decisionBudget in 30..51 &&
                attempt.minimumSolutionSteps >= base.minimumSolutionSteps) return attempt
            carved = attempt
        }
        return carved
    }

    /** Generates a deterministic independent topology for the FUTURE layer. */
    internal fun generateTopologyVariant(seed: Long, branching: Boolean = false): MazeLayout =
        generateInternal(seed xor -3335678366873096957L, requireDualLayer = false, branching = branching)

    private fun generateInternal(seed: Long, requireDualLayer: Boolean, branching: Boolean): MazeLayout {
        repeat(64) { attempt ->
            val rng = Random(mixSeed(seed + attempt.toLong() * -7046029254386353131L))
            val candidate = candidate(seed, rng, branching, sharedTimeline = requireDualLayer)
            if (requireDualLayer && (candidate.reconfigurations.size < 4 || candidate.stars.size != 3 ||
                    candidate.junctionCount < 27 || candidate.lastingJunctions < 18)) return@repeat
            if (branching && (candidate.minimumSolutionSteps < 36 || candidate.decisionBudget !in 30..51)) return@repeat
            if (LayoutValidator.validate(candidate).isEmpty() &&
                (!requireDualLayer || MazeDualLayerValidator.validate(candidate).isEmpty()) &&
                candidate.decisionBudget in 30..50 && candidate.minimumSolutionSteps >= 28) {
                return candidate
            }
        }
        error("Could not generate a valid maze for seed $seed")
    }

    /** Avalanche nearby profile seeds before java.util.Random's first Boolean draw. */
    private fun mixSeed(seed: Long): Long {
        var value = seed + -7046029254386353131L
        value = (value xor (value ushr 30)) * -4658895280553007687L
        value = (value xor (value ushr 27)) * -7723592293110705685L
        return value xor (value ushr 31)
    }

    private fun candidate(seed: Long, rng: Random, branching: Boolean, sharedTimeline: Boolean): MazeLayout {
        val start = MazeCell(4, 0, MazeNode.S)
        val sSign = if (rng.nextBoolean()) -1 else 1
        val sCoordinates = if (branching) {
            listOf(4 to 0) + (0..8).map { it to 1 } + (0..8).filter { it != 4 }.map { it to 2 }
        } else grow(
            base = listOf(4 to 0, 4 to 1, 4 + sSign to 1, 4 + sSign to 2, 4 - sSign to 1),
            optional = listOf(
                4 - sSign to 2,
                4 to 2,
                4 - 2 * sSign to 1,
                4 - 2 * sSign to 2,
                4 + 2 * sSign to 1,
            ),
            extra = rng.nextInt(4), rng = rng,
        )
        val sCells = sCoordinates.map { (col, row) ->
            MazeCell(col, row, MazeNode.S)
        }
        val s = sCells.associateBy { it.col to it.row }
        val sPassages = if (branching) entranceForks(s, rng) else regionPassages(sCells, start, rng)

        val hCoordinates = mutableListOf(3 to 3, 4 to 3, 5 to 3, 4 to 4)
        if (rng.nextBoolean()) hCoordinates.add((if (rng.nextBoolean()) 3 else 5) to 4)
        if (!branching && rng.nextBoolean()) hCoordinates.add((if (rng.nextBoolean()) 3 else 5) to 5)
        val h = hCoordinates.map { MazeCell(it.first, it.second, MazeNode.H) }
        val hByGrid = h.associateBy { it.col to it.row }
        val hPassages = listOf(
            MazePassage(hByGrid.getValue(3 to 3), hByGrid.getValue(4 to 3)),
            MazePassage(hByGrid.getValue(4 to 3), hByGrid.getValue(5 to 3)),
            MazePassage(hByGrid.getValue(4 to 3), hByGrid.getValue(4 to 4)),
        ).toMutableList()
        hCoordinates.firstOrNull { it.second == 4 && it.first != 4 }?.let { (col, row) ->
            hPassages += MazePassage(hByGrid.getValue(col to row), hByGrid.getValue(col to 3))
            hPassages += MazePassage(hByGrid.getValue(col to row), hByGrid.getValue(4 to 4))
        }

        val aCoordinates = grow(
            // The A branch deliberately has a two-cell tail beyond K. This
            // keeps the shortest valid solution from collapsing into a tiny
            // corridor while the total cell budget remains unchanged by the
            // reduced optional growth below.
            base = listOf(2 to 3, 1 to 3, 2 to 4, 1 to 4, 1 to 5, 1 to 6, 0 to 6),
            optional = listOf(
                0 to 4, 0 to 5, 2 to 5, 2 to 6,
                1 to 7, 2 to 7, 0 to 7,
            ),
            extra = 3 + rng.nextInt(5), rng = rng,
        )
        val a = aCoordinates.map { MazeCell(it.first, it.second, MazeNode.A) }
        val aEntry = a.first { it.col == 2 && it.row == 3 }
        val aPassages = regionPassages(a, aEntry, rng)
        val key = farthest(aEntry, a, aPassages) { it.row >= 5 }

        val cCoordinates = grow(
            base = listOf(6 to 3, 7 to 3, 6 to 4, 7 to 4, 7 to 5),
            optional = listOf(
                6 to 5, 8 to 3, 8 to 4, 8 to 5,
                9 to 4, 9 to 5,
            ),
            extra = 5 + rng.nextInt(5), rng = rng,
        )
        val c = cCoordinates.map { MazeCell(it.first, it.second, MazeNode.C) }
        val cEntry = c.first { it.col == 6 && it.row == 3 }
        val cPassages = regionPassages(c, cEntry, rng)
        val p3 = farthest(cEntry, c, cPassages) { it.row == 5 }

        val exitCol = p3.col
        val eCoordinates = grow(
            base = listOf(exitCol to 6, exitCol to 7, exitCol - 1 to 7, exitCol + 1 to 7),
            optional = listOf(
                exitCol - 1 to 6, exitCol + 1 to 6, exitCol to 8,
                exitCol - 2 to 7, exitCol + 2 to 7,
                exitCol - 1 to 8, exitCol + 1 to 8, exitCol to 9,
            ),
            extra = 4 + rng.nextInt(4), rng = rng,
        )
        val e = eCoordinates.map { MazeCell(it.first, it.second, MazeNode.E) }
        val eEntry = e.first { it.col == exitCol && it.row == 6 }
        val ePassages = regionPassages(e, eEntry, rng)
        val exit = farthest(eEntry, e, ePassages) { it.row >= 7 }

        val cells = (sCells + h + a + c + e).toMutableList()
        val passages = (sPassages + hPassages + aPassages + cPassages + ePassages).toMutableList()
        if (branching) {
            addBlindTurn(cells, passages, aEntry, key, rng)
            addBlindTurn(cells, passages, cEntry, p3, rng)
        }
        passages += listOf(
            MazePassage(s.getValue(4 + sSign to 2), hByGrid.getValue(4 + sSign to 3), MazeEdge.S_H),
            MazePassage(hByGrid.getValue(3 to 3), aEntry, MazeEdge.H_A),
            MazePassage(hByGrid.getValue(5 to 3), cEntry, MazeEdge.H_C),
            MazePassage(p3, eEntry, MazeEdge.C_E),
        )
        val triggerCells = mapOf(MazeTrigger.P1 to s.getValue(4 + sSign to 2),
            MazeTrigger.K to key, MazeTrigger.P2 to hByGrid.getValue(4 to 3),
            MazeTrigger.P3 to p3, MazeTrigger.EXIT to exit)
        val safeCells = mapOf(MazeNode.S to start, MazeNode.H to hByGrid.getValue(4 to 3),
            MazeNode.A to key, MazeNode.C to p3, MazeNode.E to exit)
        val side = if (rng.nextBoolean()) EntranceSide.LEFT else EntranceSide.RIGHT
        val original = MazeLayout(seed, cells, passages, triggerCells, safeCells, entranceFor(start, side), branching = branching)
        if (!sharedTimeline) return addReconfigurations(original, rng)
        val stars = listOf(MazeNode.S, MazeNode.A, MazeNode.C).mapNotNull { node ->
            cells.filter { cell -> cell.node == node && cell !in triggerCells.values && cell !in safeCells.values &&
                passages.count { it.first == cell || it.second == cell } == 1
            }.shuffled(rng).firstOrNull()
        }
        val protected = (stars + triggerCells.values + safeCells.values).toSet()
        for (node in listOf(MazeNode.A, MazeNode.C, MazeNode.E, MazeNode.S)) {
            addLoop(cells, passages, node, protected, rng)
        }
        val base = original.copy(stars = stars)
        val timePassages = buildMap {
            fun divide(origin: MazeCell, distance: Int, openIn: MazeLayer) {
                val near = mutableSetOf(origin)
                repeat(distance) {
                    val adjacent = passages.filter { it.gate == null && (it.first in near || it.second in near) }
                    adjacent.forEach { near += it.first; near += it.second }
                }
                for (passage in passages) {
                    if (passage.gate == null && (passage.first in near) != (passage.second in near)) {
                        put(mazePassageKey(passage), openIn)
                    }
                }
            }
            divide(start, 0, MazeLayer.FUTURE)
            divide(triggerCells.getValue(MazeTrigger.P1), 0, MazeLayer.NOW)
            divide(aEntry, 1 + rng.nextInt(2), MazeLayer.FUTURE)
            divide(cEntry, 1 + rng.nextInt(2), MazeLayer.NOW)
            divide(eEntry, 1, MazeLayer.FUTURE)
        }
        return addReconfigurations(base.copy(timePassages = timePassages), rng)
    }

    private fun entranceForks(grid: Map<Pair<Int, Int>, MazeCell>, rng: Random): List<MazePassage> = buildList {
        fun join(first: Pair<Int, Int>, second: Pair<Int, Int>) {
            add(MazePassage(grid.getValue(first), grid.getValue(second)))
        }
        join(4 to 0, 4 to 1)
        for (side in listOf(-1, 1)) {
            fun column(distance: Int) = 4 + side * distance
            for (distance in 1..4) join(column(distance - 1) to 1, column(distance) to 1)
            val turn = 2 + rng.nextInt(2)
            join(column(turn) to 1, column(turn) to 2)
            for (distance in turn downTo 2) join(column(distance) to 2, column(distance - 1) to 2)
            val split = rng.nextBoolean()
            for (distance in turn + 1..4) {
                val previous = if (split && distance == 4) column(4) to 1 else column(distance - 1) to 2
                join(previous, column(distance) to 2)
            }
        }
    }

    private fun addLoop(
        cells: MutableList<MazeCell>, passages: MutableList<MazePassage>, node: MazeNode,
        protected: Set<MazeCell>, rng: Random,
    ) {
        val occupied = cells.mapTo(mutableSetOf()) { it.col to it.row }
        val degree = cells.associateWith { cell -> passages.count { it.first == cell || it.second == cell } }
        val options = passages.filter { edge ->
            edge.gate == null && edge.first.node == node && edge.first !in protected && edge.second !in protected
        }.shuffled(rng).sortedByDescending { edge ->
            listOf(edge.first, edge.second).count { degree[it] == 2 }
        }
        for (edge in options) {
            for (side in listOf(-1, 1).shuffled(rng)) {
                val across = (edge.first.row - edge.second.row) * side
                val down = (edge.second.col - edge.first.col) * side
                fun offset(cell: MazeCell) = MazeCell(cell.col + across, cell.row + down, node)
                val first = offset(edge.first)
                val second = offset(edge.second)
                if (listOf(first, second).any { it.row !in 1..9 || it.col !in -4..13 || (it.col to it.row) in occupied }) continue
                cells += listOf(first, second)
                passages += listOf(MazePassage(edge.first, first), MazePassage(first, second), MazePassage(second, edge.second))
                return
            }
        }
        val open = passages.mapTo(mutableSetOf()) { mazePassageKey(it) }
        val byGrid = cells.filter { it.node == node && it !in protected }.associateBy { it.col to it.row }
        val shortcut = byGrid.values.flatMap { first ->
            neighbors(first, byGrid).map { second -> MazePassage(first, second) }
        }.filter { mazePassageKey(it) !in open && (node != MazeNode.S || abs(it.first.col - 4) >= 3) }
            .shuffled(rng).maxByOrNull { edge -> listOf(edge.first, edge.second).count { degree[it] == 2 } }
        if (shortcut != null) passages += shortcut
    }

    private fun addBlindTurn(
        cells: MutableList<MazeCell>, passages: MutableList<MazePassage>,
        entry: MazeCell, target: MazeCell, rng: Random,
    ) {
        val occupied = cells.map { it.col to it.row }.toSet()
        val directions = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
        val origins = cells.filter { cell ->
            cell.node == entry.node && cell != target &&
                passages.count { it.first == cell || it.second == cell } >= (if (cell == entry) 1 else 2)
        }.shuffled(rng)
        for (origin in origins) {
            for ((across, down) in directions.shuffled(rng)) {
                val first = origin.col + across to origin.row + down
                if (first in occupied || first.second !in 3..9) continue
                for (sign in listOf(-1, 1)) {
                    val end = first.first + sign * down to first.second + sign * across
                    if (end in occupied || end.second !in 3..9) continue
                    val bend = MazeCell(first.first, first.second, entry.node)
                    val deadEnd = MazeCell(end.first, end.second, entry.node)
                    cells += listOf(bend, deadEnd)
                    passages += listOf(MazePassage(origin, bend), MazePassage(bend, deadEnd))
                    return
                }
            }
        }
    }

    /** Select remote internal loops that can be closed without breaking the objective chain. */
    private fun addReconfigurations(layout: MazeLayout, rng: Random): MazeLayout {
        fun reaches(state: MazeState, origin: MazeCell, target: MazeCell, blocked: String,
                    previous: Set<String> = emptySet()): Boolean {
            val open = MazeGraph.openEdges(state)
            val reached = mutableSetOf(origin)
            val queue = ArrayDeque<MazeCell>()
            queue.addLast(origin)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (passage in layout.passages) {
                    val other = when (current) {
                        passage.first -> passage.second
                        passage.second -> passage.first
                        else -> continue
                    }
                    if (passage.gate != null && passage.gate !in open) continue
                    val key = mazePassageKey(passage)
                    if (key == blocked || key in previous) continue
                    if (other == target) return true
                    if (reached.add(other)) queue.addLast(other)
                }
            }
            return target in reached
        }
        val objectives = listOf(
            MazeState.T0 to (MazeNode.S to MazeTrigger.P1),
            MazeState.T1 to (MazeNode.S to MazeTrigger.K),
            MazeState.T2 to (MazeNode.A to MazeTrigger.P2),
            MazeState.T3 to (MazeNode.H to MazeTrigger.P3),
            MazeState.T4 to (MazeNode.C to MazeTrigger.EXIT),
        )
        val closureCandidates = layout.passages
            .filter { it.gate == null }
            .filter { mazePassageKey(it) !in layout.timePassages }
            .filter { !layout.branching || it.first.node != MazeNode.S }
            .filter { passage ->
                if (layout.branching) return@filter true
                val key = mazePassageKey(passage)
                objectives.all { (state, pair) ->
                    reaches(state, layout.safeCells.getValue(pair.first), layout.triggerCells.getValue(pair.second), key)
                }
            }
            .shuffled(rng)
            .toMutableList()
        val triggerCandidates = layout.cells
            .filter { it.node == MazeNode.S || it.node == MazeNode.H || it.node == MazeNode.A }
            .filterNot { cell -> layout.triggerCells.values.any { it == cell } }
            .shuffled(rng)
            .toMutableList()
        val selected = mutableListOf<MazeReconfiguration>()
        val limit = if (layout.sharedTimeline) minOf(7, (50 - layout.junctionCount) / 3) else 8
        var attempts = 0
        for (trigger in triggerCandidates) {
            val chosen = closureCandidates.firstOrNull { passage ->
                if (++attempts > 160) return@firstOrNull false
                if (layout.branching) {
                    return@firstOrNull reaches(MazeState.T0, passage.first, passage.second,
                        mazePassageKey(passage), selected.map { it.closureKey }.toSet())
                }
                val change = MazeReconfiguration(
                    id = "R${selected.size + 1}",
                    triggerCellId = "${trigger.col},${trigger.row}",
                    closureKey = mazePassageKey(passage),
                )
                LayoutValidator.validate(layout.copy(reconfigurations = selected + change)).isEmpty()
            } ?: continue
            selected += MazeReconfiguration(
                id = "R${selected.size + 1}",
                triggerCellId = "${trigger.col},${trigger.row}",
                closureKey = mazePassageKey(chosen),
            )
            closureCandidates.remove(chosen)
            if (selected.size >= limit || attempts > 160) break
        }
        return layout.copy(reconfigurations = selected)
    }

    private fun grow(base: List<Pair<Int, Int>>, optional: List<Pair<Int, Int>>, extra: Int,
        rng: Random): List<Pair<Int, Int>> {
        val selected = base.toMutableList()
        val choices = optional.filterNot { it in selected }.toMutableList()
        repeat(extra.coerceAtMost(choices.size)) {
            val connected = choices.filter { candidate ->
                selected.any { current ->
                    abs(candidate.first - current.first) + abs(candidate.second - current.second) == 1
                }
            }
            if (connected.isEmpty()) return@repeat
            val chosen = connected[rng.nextInt(connected.size)]
            selected += chosen
            choices.remove(chosen)
        }
        return selected
    }

    private fun regionPassages(cells: List<MazeCell>, entry: MazeCell, rng: Random): List<MazePassage> {
        val byGrid = cells.associateBy { it.col to it.row }
        val visited = mutableSetOf(entry)
        val stack = ArrayDeque<MazeCell>()
        stack.addLast(entry)
        val tree = mutableListOf<MazePassage>()
        while (stack.isNotEmpty()) {
            val current = stack.last()
            val next = neighbors(current, byGrid).filter { it !in visited }.toMutableList()
            if (next.isEmpty()) {
                stack.removeLast()
            } else {
                Collections.shuffle(next, rng)
                val chosen = next.first()
                tree += MazePassage(current, chosen)
                visited += chosen
                stack.addLast(chosen)
            }
        }
        require(visited.size == cells.size) { "Disconnected region grammar" }
        val inTree = tree.map { edgeKey(it.first, it.second) }.toSet()
        val extra = cells.flatMap { first -> neighbors(first, byGrid).map { second -> first to second } }
            .filter { (first, second) -> edgeKey(first, second) !in inTree }
            .distinctBy { (first, second) -> edgeKey(first, second) }
        val loopChoices = extra.toMutableList()
        repeat(minOf(loopChoices.size, 2 + rng.nextInt(3))) {
            if (loopChoices.isEmpty()) return@repeat
            val choice = loopChoices.removeAt(rng.nextInt(loopChoices.size))
            tree += MazePassage(choice.first, choice.second)
        }
        return tree
    }

    private fun farthest(start: MazeCell, cells: List<MazeCell>, passages: List<MazePassage>,
        allowed: (MazeCell) -> Boolean): MazeCell {
        val distance = mutableMapOf(start to 0)
        val queue = ArrayDeque<MazeCell>()
        queue.addLast(start)
        while (queue.isNotEmpty()) {
            val cell = queue.removeFirst()
            for (passage in passages) {
                val next = when (cell) {
                    passage.first -> passage.second
                    passage.second -> passage.first
                    else -> continue
                }
                if (next !in distance) {
                    distance[next] = distance.getValue(cell) + 1
                    queue.addLast(next)
                }
            }
        }
        return cells.filter(allowed).maxWithOrNull(compareBy<MazeCell> { distance[it] ?: -1 }
            .thenBy { it.row }.thenBy { it.col }) ?: error("No target candidate")
    }
}

/** Static authoring gate: a rejected seed never reaches scene or collision construction. */
object LayoutValidator {
    fun requireValid(layout: MazeLayout): MazeLayout {
        val errors = validate(layout)
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return layout
    }

    fun validate(layout: MazeLayout): List<String> {
        val errors = mutableListOf<String>()
        val cells = layout.cells
        val byGrid = cells.associateBy { it.col to it.row }
        if (cells.size !in 23..72) errors += "Cell count outside 23..72"
        if (layout.stars.isNotEmpty()) {
            if (layout.stars.size != 3 || layout.stars.map { it.node }.toSet() != setOf(MazeNode.S, MazeNode.A, MazeNode.C))
                errors += "Need three distinct exploration stars"
            for (star in layout.stars) {
                if (star !in cells || star in layout.triggerCells.values || star in layout.safeCells.values ||
                    layout.passages.count { it.first == star || it.second == star } != 1) errors += "Invalid star location"
            }
        }
        if (byGrid.size != cells.size) errors += "Duplicate cell coordinate"
        if (layout.safeCells.keys != MazeNode.entries.toSet()) errors += "Missing safe cells"
        if (layout.triggerCells.keys != MazeTrigger.entries.toSet()) errors += "Missing triggers"
        if (errors.isNotEmpty()) return errors
        for ((node, cell) in layout.safeCells) {
            if (cell !in cells || cell.node != node) errors += "Invalid safe cell for $node"
        }
        val expectedTriggerNodes = mapOf(MazeTrigger.P1 to MazeNode.S, MazeTrigger.K to MazeNode.A,
            MazeTrigger.P2 to MazeNode.H, MazeTrigger.P3 to MazeNode.C, MazeTrigger.EXIT to MazeNode.E)
        for ((trigger, cell) in layout.triggerCells) {
            if (cell !in cells || cell.node != expectedTriggerNodes[trigger]) errors += "Invalid $trigger"
        }
        if (errors.isNotEmpty()) return errors

        val edges = mutableSetOf<String>()
        for (passage in layout.passages) {
            val first = passage.first
            val second = passage.second
            if (first !in cells || second !in cells ||
                abs(first.col - second.col) + abs(first.row - second.row) != 1) {
                errors += "Non-adjacent or missing passage"
                continue
            }
            val key = edgeKey(first, second)
            if (!edges.add(key)) errors += "Duplicate passage $key"
            if (first.node != second.node) {
                if (passage.gate == null ||
                    setOf(first.node, second.node) != setOf(passage.gate.first, passage.gate.second)) {
                    errors += "Uncontrolled region boundary $key"
                }
            } else if (passage.gate != null) {
                errors += "Gate inside one region $key"
            }
        }
        for (gate in MazeEdge.entries) {
            if (layout.passages.count { it.gate == gate } != 1) errors += "Need one $gate gate"
        }
        val passageKeys = layout.passages.associateBy(::mazePassageKey)
        layout.bearingPassageKey?.let { bearingKey ->
            val bearing = passageKeys[bearingKey]
            if (bearing == null) errors += "Unknown bearing passage $bearingKey"
            else if (bearing.gate != null) errors += "Bearing passage carries a gate $bearingKey"
            else if (bearing.first.node != bearing.second.node) errors += "Bearing passage crosses regions $bearingKey"
            else if (bearingKey in layout.timePassages) errors += "Bearing passage is a time wall $bearingKey"
            else if (layout.reconfigurations.any { it.closureKey == bearingKey })
                errors += "Bearing passage is reconfigurable $bearingKey"
        }
        if (layout.sharedTimeline) {
            if (!layout.timePassages.values.containsAll(MazeLayer.entries)) errors += "Need both time layers"
            for (key in layout.timePassages.keys) {
                if (key !in passageKeys || passageKeys[key]?.gate != null) errors += "Invalid time passage $key"
                if (layout.reconfigurations.any { it.closureKey == key }) errors += "Conflicting wall $key"
            }
        }
        val reconfigurationIds = mutableSetOf<String>()
        for (change in layout.reconfigurations) {
            if (!reconfigurationIds.add(change.id)) errors += "Duplicate reconfiguration ${change.id}"
            if (layout.cells.none { "${it.col},${it.row}" == change.triggerCellId }) {
                errors += "Unknown reconfiguration trigger ${change.triggerCellId}"
            }
            val passage = passageKeys[change.closureKey]
            if (passage == null) errors += "Unknown reconfiguration closure ${change.closureKey}"
            else if (passage.gate != null) errors += "Core gate cannot be dynamically closed ${change.closureKey}"
        }
        if (errors.isNotEmpty()) return errors

        val start = layout.safeCells.getValue(MazeNode.S)
        val entrance = layout.entrance
        val doorway = MazePoint(start.center.x, start.center.z + 1f)
        val offset = entrance.doorway.x - entrance.spawn.x
        val distance = hypot(entrance.spawn.x - doorway.x, entrance.spawn.z - doorway.z)
        if (entrance.doorway != doorway || cells.any { it != start && it.row <= start.row })
            errors += "Entrance does not meet the unique S north edge"
        if (distance !in 4f..6f || abs(offset) < 1.5f || abs(offset) > 3f ||
            (entrance.side == EntranceSide.LEFT && offset >= 0f) ||
            (entrance.side == EntranceSide.RIGHT && offset <= 0f))
            errors += "Entrance is not visible left/right from 4-6 m"
        val bounds = entrance.approachBounds
        if (!bounds.contains(entrance.spawn) || !bounds.contains(entrance.doorway) ||
            !bounds.contains(MazePoint(doorway.x, doorway.z - 0.5f)) ||
            bounds.minZ >= doorway.z || bounds.maxZ <= entrance.spawn.z)
            errors += "Approach bounds do not join the S doorway"
        if (errors.isNotEmpty()) return errors

        fun reachable(state: MazeState, origin: MazeCell): Set<MazeCell> {
            val open = MazeGraph.openEdges(state)
            val reached = mutableSetOf(origin)
            val queue = ArrayDeque<MazeCell>()
            queue.addLast(origin)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (passage in layout.passages) {
                    if (passage.gate != null && passage.gate !in open) continue
                    val other = when (current) {
                        passage.first -> passage.second
                        passage.second -> passage.first
                        else -> continue
                    }
                    if (reached.add(other)) queue.addLast(other)
                }
            }
            return reached
        }
        val p1 = layout.triggerCells.getValue(MazeTrigger.P1)
        val key = layout.triggerCells.getValue(MazeTrigger.K)
        val p2 = layout.triggerCells.getValue(MazeTrigger.P2)
        val p3 = layout.triggerCells.getValue(MazeTrigger.P3)
        val exit = layout.triggerCells.getValue(MazeTrigger.EXIT)
        val t0 = reachable(MazeState.T0, start)
        if (p1 !in t0 || t0.any { it.node != MazeNode.S }) errors += "T0 bypasses G1 or cannot reach P1"
        val t1 = reachable(MazeState.T1, p1)
        if (key !in t1 || t1.any { it.node == MazeNode.C || it.node == MazeNode.E })
            errors += "T1 cannot reach K or bypasses W2"
        val t2 = reachable(MazeState.T2, key)
        if (p2 !in t2 || t2.any { it.node == MazeNode.C || it.node == MazeNode.E })
            errors += "T2 cannot return to P2 or bypasses W2"
        val t3 = reachable(MazeState.T3, p2)
        if (p3 !in t3 || t3.any { it.node == MazeNode.A || it.node == MazeNode.E })
            errors += "T3 cannot reach P3 or bypasses W2/G3"
        val t4 = reachable(MazeState.T4, p3)
        if (exit !in t4) errors += "T4 cannot reach exit"
        if (p2 !in reachable(MazeState.T3, p3) || key !in reachable(MazeState.T2, p2))
            errors += "P2 reversal traps player"
        val discoverable = reachable(MazeState.T1, start) +
            reachable(MazeState.T3, start) + reachable(MazeState.T4, start)
        if (cells.any { it !in discoverable }) errors += "Orphan cell"

        // Every hidden closure must preserve the core objective chain in every
        // stable state. A change that strands a trigger is rejected before the
        // scene or collision layer can see it.
        for (change in layout.reconfigurations) {
            val blocked = layout.reconfigurations
                .takeWhile { it.id != change.id }
                .map { it.closureKey }
                .toMutableSet()
                .apply { add(change.closureKey) }
            fun dynamicReachable(state: MazeState, origin: MazeCell): Set<MazeCell> {
                val open = MazeGraph.openEdges(state)
                val reached = mutableSetOf(origin)
                val queue = ArrayDeque<MazeCell>()
                queue.addLast(origin)
                while (queue.isNotEmpty()) {
                    val current = queue.removeFirst()
                    for (passage in layout.passages) {
                        if (mazePassageKey(passage) in blocked) continue
                        if (passage.gate != null && passage.gate !in open) continue
                        val other = when (current) {
                            passage.first -> passage.second
                            passage.second -> passage.first
                            else -> continue
                        }
                        if (reached.add(other)) queue.addLast(other)
                    }
                }
                return reached
            }
            val trigger = cells.first { "${it.col},${it.row}" == change.triggerCellId }
            val before = dynamicReachable(MazeState.T1, start)
            if (trigger !in before) errors += "Reconfiguration trigger is unreachable ${change.id}"
            val checks = listOf(
                MazeState.T0 to (start to p1),
                MazeState.T1 to (p1 to key),
                MazeState.T2 to (key to p2),
                MazeState.T3 to (p2 to p3),
                MazeState.T4 to (p3 to exit),
            )
            for ((state, pair) in checks) {
                if (pair.second !in dynamicReachable(state, pair.first)) {
                    errors += "Reconfiguration ${change.id} breaks $state objective"
                }
            }
        }
        return errors
    }
}

private fun neighbors(cell: MazeCell, byGrid: Map<Pair<Int, Int>, MazeCell>): List<MazeCell> =
    listOf(cell.col - 1 to cell.row, cell.col + 1 to cell.row,
        cell.col to cell.row - 1, cell.col to cell.row + 1).mapNotNull { byGrid[it] }

private fun edgeKey(first: MazeCell, second: MazeCell): String {
    val a = "${first.col},${first.row}"
    val b = "${second.col},${second.row}"
    return "${minOf(a, b)}-${maxOf(a, b)}"
}
