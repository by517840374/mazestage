package com.example.mazestage.content

object MazeLayerVariant {
    fun future(layout: MazeLayout): MazeLayout = if (layout.sharedTimeline) layout
        else MazeGenerator.generateTopologyVariant(layout.seed, layout.branching)
}

/** Stable ids are derived from logical room and ordinal, not from coordinates. */
object MazeLogicalCells {
    fun ids(layout: MazeLayout): Map<String, String> {
        val ordinalByCell = mutableMapOf<String, Int>()
        layout.cells.groupBy { it.node }.forEach { (node, cells) ->
            cells.sortedWith(compareBy<MazeCell> { it.row }.thenBy { it.col })
                .forEachIndexed { index, cell -> ordinalByCell[cellKey(cell)] = index }
        }
        return layout.cells.associate { cell ->
            "${cell.col},${cell.row}" to "${cell.node.name}:${ordinalByCell.getValue(cellKey(cell))}"
        }
    }

    fun id(layout: MazeLayout, cell: MazeCell): String = ids(layout).getValue("${cell.col},${cell.row}")

    fun cellForId(layout: MazeLayout, logicalId: String): MazeCell? =
        ids(layout).entries.firstOrNull { it.value == logicalId }?.key?.split(',')?.let { fields ->
            layout.cells.firstOrNull { it.col == fields[0].toInt() && it.row == fields[1].toInt() }
        }

    fun cellKey(cell: MazeCell): String = "${cell.col},${cell.row}"
}

object MazeLayerMapping {
    fun destination(from: MazeWorldGeometry, to: MazeWorldGeometry, point: MazePoint,
                    openEdges: Set<MazeEdge>): MazePoint? {
        if (!from.isWalkable(point, openEdges)) return null
        return point(from, to, point, openEdges).takeIf { to.isWalkable(it, openEdges) }
    }

    fun point(from: MazeWorldGeometry, to: MazeWorldGeometry, point: MazePoint,
              openEdges: Set<MazeEdge> = emptySet()): MazePoint {
        if (from.layout.sharedTimeline) return point
        val sourceCell = from.mappingCell(point, openEdges)
        if (sourceCell == null) {
            return to.entrance.spawn
        }
        val logicalId = MazeLogicalCells.id(from.layout, sourceCell)
        val targetCell = MazeLogicalCells.cellForId(to.layout, logicalId)
            ?: to.layout.safeCells[sourceCell.node]
            ?: return to.entrance.spawn
        val margin = 1f - HEAD_CLEARANCE - 0.02f
        val offsetX = (point.x - sourceCell.center.x).coerceIn(-margin, margin)
        val offsetZ = (point.z - sourceCell.center.z).coerceIn(-margin, margin)
        return MazePoint(targetCell.center.x + offsetX, targetCell.center.z + offsetZ)
    }
}
