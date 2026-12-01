package com.example.mazestage.content

/**
 * A deterministic spatial variant of a saved maze. FUTURE gets an independent
 * topology and coordinate layout; stable room/ordinal ids provide the fallback
 * mapping when a particular cell does not exist in both variants.
 *
 * This is the Phase-B foundation.  Cross-layer causal mechanisms can build on
 * the stable ids without changing the persistence format of the NOW layout.
 */
object MazeLayerVariant {
    fun future(layout: MazeLayout): MazeLayout =
        MazeGenerator.generateTopologyVariant(layout.seed)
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

/** Maps a player point between the two independent coordinate spaces. */
object MazeLayerMapping {
    fun point(from: MazeWorldGeometry, to: MazeWorldGeometry, point: MazePoint): MazePoint {
        val sourceCell = from.cellAt(point)
        if (sourceCell == null) {
            return to.entrance.spawn
        }
        val logicalId = MazeLogicalCells.id(from.layout, sourceCell)
        val targetCell = MazeLogicalCells.cellForId(to.layout, logicalId)
            ?: to.layout.safeCells[sourceCell.node]
            ?: return to.entrance.spawn
        val offsetX = (point.x - sourceCell.center.x).coerceIn(-0.75f, 0.75f)
        val offsetZ = (point.z - sourceCell.center.z).coerceIn(-0.75f, 0.75f)
        return MazePoint(targetCell.center.x + offsetX, targetCell.center.z + offsetZ)
    }
}
