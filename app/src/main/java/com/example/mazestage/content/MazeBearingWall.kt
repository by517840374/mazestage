package com.example.mazestage.content

import kotlin.math.abs

/**
 * One hidden shortcut per generated map, remembered in the layout as
 * [MazeLayout.bearingPassageKey] and closed by a panel the player shoves open
 * from the solid neighbour cell:
 *
 *  - [passage] joins two same-node cells the generator carves late. The scene
 *    draws a bearing panel over that wall edge, and [MazeWorldGeometry] counts
 *    the connector as walkable only once the panel is shoved open.
 *  - [anchorCell] is a solid neighbour of one endpoint. Standing on it opens
 *    the panel, so the shortcut never becomes a straight walk-through.
 *
 * Both time layers build their world from this one layout, so the shortcut is
 * a single discovery on either side of the switch.
 */
internal data class MazeBearingWall(
    val a: MazeCell,
    val b: MazeCell,
    val anchorCell: MazeCell,
) {
    val passage: MazePassage get() = MazePassage(a, b)
    val passageKey: String get() = mazePassageKey(passage)

    companion object {
        /**
         * The unconnected same-node interior grid edges the bearing may carve:
         * both cells exist, no gate, no time wall, no hidden reconfiguration
         * closure, and no trigger or safe cell on either end. Sorted by passage
         * key for a stable choice.
         */
        fun carveCandidates(layout: MazeLayout): List<MazePassage> {
            val byGrid = layout.cells.associateBy { it.col to it.row }
            val connected = layout.passages
                .flatMap { listOf(it.first to it.second, it.second to it.first) }.toSet()
            val reserved = layout.timePassages.keys +
                layout.reconfigurations.mapTo(mutableSetOf()) { it.closureKey }
            val triggerCells = layout.triggerCells.values.toSet()
            val protected = layout.safeCells.values.toSet()
            fun blocked(first: MazeCell, second: MazeCell) =
                byGrid[second.col to second.row] != null && (first to second) !in connected
            return buildList {
                for (cell in layout.cells.sortedWith(compareBy({ it.row }, { it.col }))) {
                    if (cell in protected || cell in triggerCells) continue
                    for (other in listOf(
                        MazeCell(cell.col, cell.row + 1, cell.node),
                        MazeCell(cell.col + 1, cell.row, cell.node),
                    )) {
                        if (!blocked(cell, other)) continue
                        val neighbour = byGrid[other.col to other.row] ?: continue
                        if (neighbour.node != cell.node) continue
                        if (neighbour in protected || neighbour in triggerCells) continue
                        val passage = MazePassage(cell, neighbour)
                        if (mazePassageKey(passage) !in reserved) add(passage)
                    }
                }
            }.sortedBy { mazePassageKey(it) }
        }

        /**
         * Any existing cell adjacent to one endpoint that is not an endpoint
         * and does not already join either endpoint: the panel is shoved open
         * from that wall cell, so the shortcut never reads as a straight
         * walk-through. Prefers a cell that touches both endpoints, which puts
         * the player right beside the passage.
         */
        fun solidNeighbour(layout: MazeLayout, passage: MazePassage): MazeCell? {
            val byGrid = layout.cells.associateBy { it.col to it.row }
            val connected = layout.passages.flatMap { listOf(it.first to it.second, it.second to it.first) }.toSet()
            fun around(cell: MazeCell): List<MazeCell> = listOf(
                MazeCell(cell.col, cell.row - 1, cell.node),
                MazeCell(cell.col, cell.row + 1, cell.node),
                MazeCell(cell.col - 1, cell.row, cell.node),
                MazeCell(cell.col + 1, cell.row, cell.node),
            )
            fun eligible(cell: MazeCell, anchor: MazeCell): Boolean =
                cell != passage.first && cell != passage.second &&
                    byGrid[cell.col to cell.row] != null &&
                    (cell to anchor) !in connected
            fun distance(first: MazeCell, second: MazeCell) =
                abs(first.col - second.col) + abs(first.row - second.row)
            var best: MazeCell? = null
            var bestDistance = Int.MAX_VALUE
            for (endpoint in listOf(passage.first, passage.second)) {
                val other = if (endpoint == passage.first) passage.second else passage.first
                for (cell in around(endpoint)) {
                    if (!eligible(cell, endpoint) && !eligible(cell, other)) continue
                    val d = distance(cell, other)
                    if (d < bestDistance) { best = cell; bestDistance = d }
                }
            }
            return best
        }
    }
}
