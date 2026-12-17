package com.example.mazestage.content

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

data class MazePoint(val x: Float, val z: Float)
data class MazeCell(val col: Int, val row: Int, val node: MazeNode) {
    val center: MazePoint get() = MazePoint((col - 4) * 2f, row * -2f)
}
data class MazePassage(val first: MazeCell, val second: MazeCell, val gate: MazeEdge? = null)
data class MazeWallRun(val center: MazePoint, val length: Float, val alongX: Boolean)
data class MazeFloorRun(val center: MazePoint, val width: Float)

/** The four sides of a cell, in maze space. Row grows towards -Z. */
enum class MazeDirection(val alongX: Boolean, val dx: Int, val dz: Int) {
    NORTH(true, 0, -1),
    SOUTH(true, 0, 1),
    WEST(false, -1, 0),
    EAST(false, 1, 0),
    ;
}

/** A hidden, deterministic closure that changes a remote branch after a safe trigger. */
data class MazeReconfiguration(
    val id: String,
    val triggerCellId: String,
    val closureKey: String,
)

fun mazePassageKey(passage: MazePassage): String {
    val first = "${passage.first.col}:${passage.first.row}"
    val second = "${passage.second.col}:${passage.second.row}"
    return "${minOf(first, second)}-${maxOf(first, second)}"
}

private data class WalkRect(val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float) {
    fun contains(point: MazePoint) = point.x in minX..maxX && point.z in minZ..maxZ
    fun inset(amount: Float) = WalkRect(minX + amount, maxX - amount, minZ + amount, maxZ - amount)
}

/** One map owns walkable passages, visual walls, triggers and gates. */
object MazeGeometry {
    const val PLAYER_RADIUS = 0.22f
    private const val CELL_HALF = 1f
    private const val MAX_MOVE_STEP = 0.08f

    val cells: List<MazeCell> = listOf(
        MazeCell(4, 0, MazeNode.S),
        MazeCell(4, 1, MazeNode.S), MazeCell(3, 1, MazeNode.S),
        MazeCell(3, 2, MazeNode.S), MazeCell(5, 1, MazeNode.S),
        MazeCell(3, 3, MazeNode.H), MazeCell(4, 3, MazeNode.H),
        MazeCell(5, 3, MazeNode.H), MazeCell(4, 4, MazeNode.H),
        MazeCell(2, 3, MazeNode.A), MazeCell(2, 4, MazeNode.A),
        MazeCell(1, 4, MazeNode.A), MazeCell(1, 5, MazeNode.A),
        MazeCell(1, 3, MazeNode.A),
        MazeCell(6, 3, MazeNode.C), MazeCell(6, 4, MazeNode.C),
        MazeCell(7, 4, MazeNode.C), MazeCell(7, 5, MazeNode.C),
        MazeCell(7, 3, MazeNode.C),
        MazeCell(7, 6, MazeNode.E), MazeCell(6, 6, MazeNode.E),
        MazeCell(6, 7, MazeNode.E), MazeCell(8, 6, MazeNode.E),
    )
    private val cellsByGrid = cells.associateBy { it.col to it.row }
    private fun cell(col: Int, row: Int) = cellsByGrid.getValue(col to row)
    private fun passage(c1: Int, r1: Int, c2: Int, r2: Int, gate: MazeEdge? = null): MazePassage {
        require(abs(c1 - c2) + abs(r1 - r2) == 1)
        return MazePassage(cell(c1, r1), cell(c2, r2), gate)
    }

    val passages: List<MazePassage> = listOf(
        passage(4, 0, 4, 1), passage(4, 1, 3, 1),
        passage(3, 1, 3, 2), passage(4, 1, 5, 1),
        passage(3, 2, 3, 3, MazeEdge.S_H),
        passage(3, 3, 4, 3), passage(4, 3, 5, 3), passage(4, 3, 4, 4),
        passage(3, 3, 2, 3, MazeEdge.H_A),
        passage(2, 3, 2, 4), passage(2, 4, 1, 4),
        passage(1, 4, 1, 5), passage(2, 3, 1, 3), passage(1, 3, 1, 4),
        passage(5, 3, 6, 3, MazeEdge.H_C),
        passage(6, 3, 6, 4), passage(6, 4, 7, 4),
        passage(7, 4, 7, 5), passage(6, 3, 7, 3), passage(7, 3, 7, 4),
        passage(7, 5, 7, 6, MazeEdge.C_E),
        passage(7, 6, 6, 6), passage(6, 6, 6, 7),
        passage(7, 6, 8, 6),
    )

    val safePoints = mapOf(
        MazeNode.S to cell(4, 0).center,
        MazeNode.H to cell(4, 3).center,
        MazeNode.A to cell(1, 5).center,
        MazeNode.C to cell(7, 5).center,
        MazeNode.E to cell(6, 7).center,
    )
    val triggerCenters = mapOf(
        MazeTrigger.P1 to cell(3, 2).center,
        MazeTrigger.K to cell(1, 5).center,
        MazeTrigger.P2 to cell(4, 3).center,
        MazeTrigger.P3 to cell(7, 5).center,
        MazeTrigger.EXIT to cell(6, 7).center,
    )

    fun gatePassage(edge: MazeEdge): MazePassage = passages.first { it.gate == edge }
    fun passageCenter(passage: MazePassage) = MazePoint(
        (passage.first.center.x + passage.second.center.x) / 2f,
        (passage.first.center.z + passage.second.center.z) / 2f,
    )
    fun passageAlongX(passage: MazePassage) = passage.first.row != passage.second.row

    private fun cellRect(cell: MazeCell): WalkRect {
        val (x, z) = cell.center
        return WalkRect(x - CELL_HALF, x + CELL_HALF, z - CELL_HALF, z + CELL_HALF)
    }
    private fun connector(passage: MazePassage): WalkRect {
        val (x, z) = passageCenter(passage)
        return if (passageAlongX(passage)) {
            WalkRect(x - CELL_HALF + PLAYER_RADIUS, x + CELL_HALF - PLAYER_RADIUS,
                z - PLAYER_RADIUS, z + PLAYER_RADIUS)
        } else {
            WalkRect(x - PLAYER_RADIUS, x + PLAYER_RADIUS,
                z - CELL_HALF + PLAYER_RADIUS, z + CELL_HALF - PLAYER_RADIUS)
        }
    }

    fun isWalkable(point: MazePoint, openEdges: Set<MazeEdge>): Boolean =
        cells.any { cellRect(it).inset(PLAYER_RADIUS).contains(point) } ||
            passages.any { (it.gate == null || it.gate in openEdges) && connector(it).contains(point) }

    /** Swept small steps prevent a tracking jump from crossing a closed wall. */
    fun move(start: MazePoint, dx: Float, dz: Float, openEdges: Set<MazeEdge>): MazePoint {
        if (!dx.isFinite() || !dz.isFinite()) return start
        val steps = max(1, ceil(max(abs(dx), abs(dz)) / MAX_MOVE_STEP).toInt())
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
    fun roomAt(point: MazePoint): MazeNode? =
        cells.firstOrNull { cellRect(it).inset(PLAYER_RADIUS).contains(point) }?.node

    /** Merge floor tiles in each row to reduce native scene resources. */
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

    /** Every non-passage tile edge becomes a wall; straight neighbors merge. */
    val wallRuns: List<MazeWallRun> by lazy {
        data class UnitWall(val alongX: Boolean, val fixed: Int, val segment: Int)
        val connected = passages.flatMap { listOf(it.first to it.second, it.second to it.first) }.toSet()
        val units = buildSet {
            for (cell in cells) {
                fun blocked(dc: Int, dr: Int): Boolean {
                    val other = cellsByGrid[cell.col + dc to cell.row + dr]
                    return other == null || (cell to other) !in connected
                }
                if (blocked(0, -1)) add(UnitWall(true, cell.row * 2 - 1, cell.col))
                if (blocked(0, 1)) add(UnitWall(true, cell.row * 2 + 1, cell.col))
                if (blocked(-1, 0)) add(UnitWall(false, cell.col * 2 - 1, cell.row))
                if (blocked(1, 0)) add(UnitWall(false, cell.col * 2 + 1, cell.row))
            }
        }
        units.groupBy { it.alongX to it.fixed }.flatMap { (key, walls) ->
            consecutiveRuns(walls.map { it.segment }.sorted()).map { range ->
                val length = range.count() * 2f
                if (key.first) {
                    MazeWallRun(MazePoint(((range.first + range.last) / 2f - 4f) * 2f, -key.second.toFloat()),
                        length, true)
                } else {
                    MazeWallRun(MazePoint(key.second.toFloat() - 8f, -(range.first + range.last).toFloat()),
                        length, false)
                }
            }
        }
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
