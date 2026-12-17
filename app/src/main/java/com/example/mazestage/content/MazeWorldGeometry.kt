package com.example.mazestage.content

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

internal const val HEAD_CLEARANCE = 0.42f

/** Geometry for one saved or generated level. The legacy MazeGeometry object remains the baseline. */
class MazeWorldGeometry(
    val layout: MazeLayout,
    val layer: MazeLayer = MazeLayer.NOW,
) {
    val cells: List<MazeCell> = layout.cells
    val passages: List<MazePassage> = layout.passages
    val safePoints: Map<MazeNode, MazePoint> = layout.safePoints
    val triggerCenters: Map<MazeTrigger, MazePoint> = layout.triggerCenters
    val entrance: MazeEntrance = layout.entrance

    private val cellsByGrid = cells.associateBy { it.col to it.row }
    private val walkableBounds = cells.associateWith { cellRect(it).inset(HEAD_CLEARANCE) }
    private val connectors = passages.map { it to connector(it) }
    private val passageKeys = passages.associateWith(::mazePassageKey)
    private val connected = passages.flatMap { listOf(it.first to it.second, it.second to it.first) }.toSet()
    private var dynamicClosures: Set<String> = emptySet()
    private var openedCrossLayerEffects: Set<String> = emptySet()
    private var crossLayerEffectsConfigured: Boolean = false
    private var bearingOpen = false
    internal var closedPassageKeys: Set<String> = layout.timePassages.filterValues { it != layer }.keys
        private set
    private val timeWalls = closedPassageKeys.map { key -> passageCenter(passageByKey(key)) }

    internal fun nearTimeWall(point: MazePoint): Boolean = timeWalls.any { distanceSquared(point, it) < 2.25f }

    /**
     * The wall behind each cell when that edge is solid. A prop parked in a dead
     * end uses it to sit against the wall instead of in the middle of the cell,
     * which keeps the walkable centre of the cell clear.
     */
    val wallRunByCell: Map<MazeCell, MazeWallRun> by lazy {
        wallRuns.flatMap { run ->
            val segments = run.length.toInt() / 2
            val firstCol = (run.center.x / 2f) + 4f
            val firstRow = -(run.center.z / 2f)
            (0 until segments).map { step ->
                val cell = if (run.alongX) {
                    MazeCell((firstCol + step).toInt(), firstRow.toInt(), MazeNode.S)
                } else {
                    MazeCell(firstCol.toInt(), (firstRow + step).toInt(), MazeNode.S)
                }
                cell to run
            }
        }.toMap()
    }

    /** True when the cell edge towards [direction] is a wall rather than a passage. */
    fun solidEdge(cell: MazeCell, direction: MazeDirection): Boolean {
        return cellsByGrid[(cell.col + direction.dx) to (cell.row + direction.dz)]
            ?.let { other -> (cell to other) in connected } != true
    }

    private data class Rect(val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float) {
        fun contains(point: MazePoint) = point.x in minX..maxX && point.z in minZ..maxZ
        fun inset(amount: Float) = Rect(minX + amount, maxX - amount, minZ + amount, maxZ - amount)
    }

    private fun cellRect(cell: MazeCell): Rect = Rect(
        cell.center.x - 1f, cell.center.x + 1f,
        cell.center.z - 1f, cell.center.z + 1f,
    )

    fun gatePassage(edge: MazeEdge): MazePassage = passages.first { it.gate == edge }
    fun passageCenter(passage: MazePassage) = MazePoint(
        (passage.first.center.x + passage.second.center.x) / 2f,
        (passage.first.center.z + passage.second.center.z) / 2f,
    )
    fun passageAlongX(passage: MazePassage) = passage.first.row != passage.second.row

    fun passageByKey(key: String): MazePassage = passages.first { mazePassageKey(it) == key }

    fun setDynamicClosures(closures: Set<String>) {
        dynamicClosures = closures.toSet()
        updateClosedPassages()
    }

    fun setCrossLayerEffects(effects: Set<String>) {
        crossLayerEffectsConfigured = true
        openedCrossLayerEffects = effects.toSet()
        updateClosedPassages()
    }

    /** The bearing shortcut edge counts as traversable only after its panel is shoved open. */
    fun setBearingOpen(open: Boolean) {
        bearingOpen = open
    }

    /** The carved shortcut key; the layout records it, so both layers agree. */
    private val bearingKey: String? get() = layout.bearingPassageKey

    /** True when [passage] is the closed bearing shortcut the player has not shoved open. */
    private fun bearingBlocked(passage: MazePassage): Boolean =
        !bearingOpen && bearingKey != null && mazePassageKey(passage) == bearingKey

    private fun updateClosedPassages() {
        closedPassageKeys = MazeCrossLayerPlan.closedPassages(
            layout, layer, dynamicClosures, openedCrossLayerEffects, crossLayerEffectsConfigured,
        )
    }

    private fun connector(passage: MazePassage): Rect {
        val (x, z) = passageCenter(passage)
        val radius = HEAD_CLEARANCE
        return if (passageAlongX(passage)) {
            Rect(x - 1f + radius, x + 1f - radius, z - radius, z + radius)
        } else {
            Rect(x - radius, x + radius, z - 1f + radius, z + 1f - radius)
        }
    }

    private fun insideForecourt(point: MazePoint): Boolean {
        val bounds = entrance.approachBounds
        val door = entrance.doorway
        val throughDoor = abs(point.x - door.x) <= ENTRANCE_HALF_WIDTH - HEAD_CLEARANCE
        if (throughDoor && point.z in bounds.minZ..(door.z + HEAD_CLEARANCE)) return true
        return point.x in (bounds.minX + HEAD_CLEARANCE)..(bounds.maxX - HEAD_CLEARANCE) &&
            point.z in (door.z + HEAD_CLEARANCE)..(bounds.maxZ - HEAD_CLEARANCE)
    }

    fun isWalkable(point: MazePoint, openEdges: Set<MazeEdge>): Boolean =
        insideForecourt(point) || cellAt(point) != null ||
            connectors.any { (passage, bounds) ->
                bounds.contains(point) && passageAllowed(passage, openEdges, null) &&
                    !bearingBlocked(passage)
            }

    internal fun mappingCell(point: MazePoint, openEdges: Set<MazeEdge>): MazeCell? {
        cellAt(point)?.let { return it }
        val passage = connectors.firstOrNull { (candidate, bounds) ->
            bounds.contains(point) && passageAllowed(candidate, openEdges, null)
        }?.first ?: return null
        return if (distanceSquared(point, passage.first.center) <= distanceSquared(point, passage.second.center))
            passage.first else passage.second
    }

    /** Inner faces of the low walls follow the approach bounds; the front returns meet the doorposts. */
    internal fun forecourtWalls(thickness: Float): List<MazeWallRun> {
        val bounds = entrance.approachBounds
        val door = entrance.doorway
        val halfThickness = thickness / 2f
        val front = door.z - thickness
        val depth = bounds.maxZ - front
        val sideZ = (front + bounds.maxZ) / 2f
        val minX = bounds.minX - thickness
        val maxX = bounds.maxX + thickness
        return buildList {
            add(MazeWallRun(MazePoint(minX + halfThickness, sideZ), depth, false))
            add(MazeWallRun(MazePoint(maxX - halfThickness, sideZ), depth, false))
            add(MazeWallRun(
                MazePoint((minX + maxX) / 2f, bounds.maxZ + halfThickness), maxX - minX, true,
            ))
            val leftPost = door.x - ENTRANCE_HALF_WIDTH
            val rightPost = door.x + ENTRANCE_HALF_WIDTH
            val frontZ = door.z - halfThickness
            if (bounds.minX < leftPost) {
                add(MazeWallRun(MazePoint((bounds.minX + leftPost) / 2f, frontZ), leftPost - bounds.minX, true))
            }
            if (rightPost < bounds.maxX) {
                add(MazeWallRun(MazePoint((rightPost + bounds.maxX) / 2f, frontZ), bounds.maxX - rightPost, true))
            }
        }
    }

    fun move(start: MazePoint, dx: Float, dz: Float, openEdges: Set<MazeEdge>): MazePoint {
        if (!dx.isFinite() || !dz.isFinite()) return start
        val steps = max(1, ceil(max(abs(dx), abs(dz)) / 0.08f).toInt())
        val stepX = dx / steps
        val stepZ = dz / steps
        var point = start
        repeat(steps) {
            val xCandidate = MazePoint(point.x + stepX, point.z)
            if (isWalkable(xCandidate, openEdges)) point = xCandidate
            val zCandidate = MazePoint(point.x, point.z + stepZ)
            if (isWalkable(zCandidate, openEdges)) point = zCandidate
        }
        return point
    }

    fun triggerInside(trigger: MazeTrigger, point: MazePoint): Boolean {
        val center = triggerCenters.getValue(trigger)
        val halfWidth = if (trigger == MazeTrigger.P1) 0.45f else 0.5f
        return abs(point.x - center.x) <= halfWidth && abs(point.z - center.z) <= halfWidth
    }

    fun isHSafe(point: MazePoint): Boolean {
        val center = triggerCenters.getValue(MazeTrigger.P2)
        return abs(point.x - center.x) <= 0.85f && abs(point.z - center.z) <= 0.55f
    }

    fun intersectsW2Sweep(point: MazePoint): Boolean =
        listOf(MazeEdge.H_A, MazeEdge.H_C).any { edge ->
            val center = passageCenter(gatePassage(edge))
            abs(point.z - center.z) <= 0.92f && abs(point.x - center.x) <= 0.45f
        }

    fun cellAt(point: MazePoint): MazeCell? {
        if (!point.x.isFinite() || !point.z.isFinite()) return null
        val grid = (point.x / 2f + 4f).roundToInt() to (-point.z / 2f).roundToInt()
        return cellsByGrid[grid]?.takeIf { walkableBounds.getValue(it).contains(point) }
    }

    fun roomAt(point: MazePoint): MazeNode? = cellAt(point)?.node

    private fun cellsAt(point: MazePoint, openEdges: Set<MazeEdge>, blockedKey: String?) = buildSet {
        cellAt(point)?.let(::add)
        for ((passage, bounds) in connectors) {
            if (bounds.contains(point) && passageAllowed(passage, openEdges, blockedKey) &&
                !bearingBlocked(passage)) {
                add(passage.first)
                add(passage.second)
            }
        }
    }

    /** Runtime safety check for a remote wall change. A player can stand in a
     * cell or in the connector between two cells, so both are valid BFS starts.
     * [blockedKey] is evaluated in addition to the already active closures. */
    fun canReach(
        point: MazePoint,
        target: MazeCell,
        openEdges: Set<MazeEdge>,
        blockedKey: String? = null,
        planAcrossTime: Boolean = false,
    ): Boolean {
        val starts = cellsAt(point, openEdges, blockedKey)
        if (starts.isEmpty()) return false
        val reached = starts.toMutableSet()
        val queue = ArrayDeque<MazeCell>()
        starts.forEach(queue::addLast)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current == target) return true
            for (passage in passages) {
                if (bearingBlocked(passage)) continue
                if (!passageAllowed(passage, openEdges, blockedKey) &&
                    !(planAcrossTime && mazePassageKey(passage) in layout.timePassages)) continue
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

    internal fun debugWaypoint(start: MazePoint, path: List<MazePoint>): MazePoint? {
        val first = path.firstOrNull() ?: return null
        val reachedFirst = if (first == entrance.doorway) {
            start.z <= entrance.doorway.z
        } else {
            cellAt(start)?.center == first
        }
        return if (reachedFirst && path.size > 1) path[1] else first
    }

    /**
     * Returns a cell-centre route for first-run guidance and debug replay. Both use
     * the same gate, dynamic-closure and cross-layer effect predicate as
     * collision, so a replay cannot walk through a wall that the player could
     * not walk through.
     */
    fun routePath(start: MazePoint, target: MazePoint, openEdges: Set<MazeEdge>,
                  planAcrossTime: Boolean = false): List<MazePoint> {
        val targetCell = cellAt(target) ?: return emptyList()
        val startCells = cellsAt(start, openEdges, null)
        if (startCells.isEmpty()) {
            if (entrance.approachBounds.contains(start)) {
                val doorwayCell = cells.minByOrNull { distanceSquared(it.center, entrance.doorway) }
                if (doorwayCell != null) {
                    val remaining = routePath(doorwayCell.center, target, openEdges, planAcrossTime)
                    return if (remaining.isEmpty()) emptyList() else listOf(entrance.doorway) + remaining
                }
            }
            return emptyList()
        }
        val previous = mutableMapOf<MazeCell, MazeCell?>()
        val queue = ArrayDeque<MazeCell>()
        startCells.forEach {
            previous[it] = null
            queue.addLast(it)
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current == targetCell) break
            for (passage in passages) {
                if (bearingBlocked(passage)) continue
                if (!passageAllowed(passage, openEdges, null) &&
                    !(planAcrossTime && mazePassageKey(passage) in layout.timePassages)) continue
                val next = when (current) {
                    passage.first -> passage.second
                    passage.second -> passage.first
                    else -> continue
                }
                if (next !in previous) {
                    previous[next] = current
                    queue.addLast(next)
                }
            }
        }
        if (targetCell !in previous) return emptyList()
        val cellsOnPath = buildList {
            var current: MazeCell? = targetCell
            while (current != null) {
                add(current)
                current = previous[current]
            }
        }.asReversed()
        if (cellsOnPath.size < 2) return cellsOnPath.map { it.center }
        return buildList {
            add(cellsOnPath.first().center)
            cellsOnPath.zipWithNext().forEach { (from, to) ->
                val passage = passages.firstOrNull { candidate ->
                    (candidate.first == from && candidate.second == to) ||
                        (candidate.first == to && candidate.second == from)
                }
                if (passage != null) add(passageCenter(passage))
                add(to.center)
            }
        }
    }

    private fun distanceSquared(a: MazePoint, b: MazePoint): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return dx * dx + dz * dz
    }

    private fun passageAllowed(
        passage: MazePassage,
        openEdges: Set<MazeEdge>,
        blockedKey: String?,
    ): Boolean {
        val key = passageKeys.getValue(passage)
        return key != blockedKey && (passage.gate == null || passage.gate in openEdges) &&
            key !in closedPassageKeys
    }

    /** Merge adjacent floor cells to keep the Stage entity count bounded. */
    val floorRuns: List<MazeFloorRun> by lazy {
        cells.groupBy { it.row }.flatMap { (row, rowCells) ->
            consecutiveRuns(rowCells.map { it.col }.sorted()).map { range ->
                MazeFloorRun(
                    MazePoint(((range.first + range.last) / 2f - 4f) * 2f, row * -2f),
                    range.count() * 2f,
                )
            }
        }
    }

    /** Every blocked cell edge is a wall, except the one visible entrance from the forecourt. */
    val wallRuns: List<MazeWallRun> by lazy {
        val units = wallUnitsOf(cells, connected)
        units.groupBy { it.alongX to it.fixed }.flatMap { (key, walls) ->
            consecutiveRuns(walls.map { it.segment }.sorted()).map { range ->
                val length = range.count() * 2f
                if (key.first) {
                    MazeWallRun(
                        MazePoint(((range.first + range.last) / 2f - 4f) * 2f, -key.second.toFloat()),
                        length, true,
                    )
                } else {
                    MazeWallRun(
                        MazePoint(key.second.toFloat() - 8f, -(range.first + range.last).toFloat()),
                        length, false,
                    )
                }
            }
        }
    }

    /** One blocked cell edge. [fixed] is the wall plane in metres, [segment] the cell column or row. */
    private data class UnitWall(val alongX: Boolean, val fixed: Int, val segment: Int)

    /** Every blocked cell edge is a wall, except the one visible entrance from the forecourt. */
    private fun wallUnitsOf(
        cells: List<MazeCell>,
        connected: Set<Pair<MazeCell, MazeCell>>,
    ): List<UnitWall> {
        val startCell = layout.safeCells.getValue(MazeNode.S)
        val doorway = entrance.doorway
        val units = buildSet {
            for (cell in cells) {
                fun blocked(dc: Int, dr: Int): Boolean {
                    val other = cellsByGrid[cell.col + dc to cell.row + dr]
                    return other == null || (cell to other) !in connected
                }
                val isEntranceNorth = cell == startCell &&
                    abs(cell.center.x - doorway.x) < 0.01f &&
                    abs(cell.center.z + 1f - doorway.z) < 0.01f
                if (blocked(0, -1) && !isEntranceNorth) add(UnitWall(true, cell.row * 2 - 1, cell.col))
                if (blocked(0, 1)) add(UnitWall(true, cell.row * 2 + 1, cell.col))
                if (blocked(-1, 0)) add(UnitWall(false, cell.col * 2 - 1, cell.row))
                if (blocked(1, 0)) add(UnitWall(false, cell.col * 2 + 1, cell.row))
            }
        }
        return units.toList()
    }

    private fun consecutiveRuns(values: List<Int>): List<IntRange> {
        if (values.isEmpty()) return emptyList()
        val result = mutableListOf<IntRange>()
        var first = values.first()
        var last = first
        for (value in values.drop(1)) {
            if (value == last + 1) last = value else {
                result.add(first..last)
                first = value
                last = value
            }
        }
        result.add(first..last)
        return result
    }
}
