package com.example.mazestage.content

import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

enum class EntranceSide { LEFT, RIGHT }

data class MazeBounds(val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float) {
    init {
        require(minX < maxX && minZ < maxZ)
    }

    fun contains(point: MazePoint): Boolean = point.x in minX..maxX && point.z in minZ..maxZ
}

/** The forecourt is open space in front of S; the single doorway is on S's north tile edge. */
data class MazeEntrance(
    val side: EntranceSide,
    val spawn: MazePoint,
    val doorway: MazePoint,
    val approachBounds: MazeBounds,
)

/** Immutable description shared by scene generation, collision, progress and the result map. */
data class MazeLayout(
    val seed: Long,
    val cells: List<MazeCell>,
    val passages: List<MazePassage>,
    val triggerCells: Map<MazeTrigger, MazeCell>,
    val safeCells: Map<MazeNode, MazeCell>,
    val entrance: MazeEntrance,
    val reconfigurations: List<MazeReconfiguration> = emptyList(),
    val branching: Boolean = false,
    val timePassages: Map<String, MazeLayer> = emptyMap(),
    val stars: List<MazeCell> = emptyList(),
    /** The one interior shortcut the generator carves, closed behind a bearing panel. */
    val bearingPassageKey: String? = null,
) {
    val sharedTimeline get() = timePassages.isNotEmpty()
    val triggerCenters: Map<MazeTrigger, MazePoint> get() = triggerCells.mapValues { it.value.center }
    val safePoints: Map<MazeNode, MazePoint> get() = safeCells.mapValues { it.value.center }

    /** Static branch metrics used by generation review and the future reconfiguration plan. */
    val junctionCount: Int
        get() = cells.count(::isJunction)

    /** True when a cell has at least three graph connections. */
    fun isJunction(cell: MazeCell): Boolean =
        passages.count { it.first == cell || it.second == cell } >= 3

    /** Number of non-linear choices before hidden reconfiguration is added. */
    val staticDecisionCount: Int
        get() = junctionCount + passages.count { it.gate == null && it.first.node == it.second.node }

    /** Number of route judgements the player can be asked to make in one run.
     *
     * A static junction is one judgement. A remote reconfiguration is weighted
     * as three judgements: notice the changed landmark, choose the alternate
     * branch, and validate the return route. This keeps the metric tied to the
     * actual authored mechanic instead of pretending every corridor cell is a
     * choice.
     */
    val visibleJunctions: Int get() = junctionCount
    val lastingJunctions: Int get() {
        val movable = reconfigurations.mapTo(mutableSetOf()) { it.closureKey }
        val fixed = passages.filter { it.gate == null && mazePassageKey(it) !in movable }
        return cells.count { cell -> fixed.count { it.first == cell || it.second == cell } >= 3 }
    }

    fun collectedStars(visits: Collection<String>): Set<String> {
        val visited = visits.mapTo(mutableSetOf()) { MazeRouteCell.parse(it).gridId }
        return stars.mapTo(mutableSetOf(), MazeLogicalCells::cellKey).apply { retainAll(visited) }
    }

    internal fun markedJunctions(visits: Collection<String>): Set<MazeCell> {
        if (!sharedTimeline) return emptySet()
        val visited = visits.mapTo(mutableSetOf()) { MazeRouteCell.parse(it).gridId }
        return cells.filterTo(mutableSetOf()) { cell ->
            MazeLogicalCells.cellKey(cell) in visited && cell !in triggerCells.values && isJunction(cell)
        }
    }

    val reconfigurationEvents: Int get() = reconfigurations.size
    val decisionBudget: Int get() = visibleJunctions + reconfigurationEvents * 3

    /** Shortest cell-to-cell solution through the fixed objective sequence. */
    val minimumSolutionSteps: Int get() {
        fun distance(from: MazeCell, to: MazeCell, state: MazeState): Int {
            val open = MazeGraph.openEdges(state)
            val queue = ArrayDeque<MazeCell>()
            val distances = mutableMapOf(from to 0)
            queue.addLast(from)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (current == to) return distances.getValue(current)
                for (passage in passages) {
                    if (passage.gate != null && passage.gate !in open) continue
                    val next = when (current) {
                        passage.first -> passage.second
                        passage.second -> passage.first
                        else -> continue
                    }
                    if (next !in distances) {
                        distances[next] = distances.getValue(current) + 1
                        queue.addLast(next)
                    }
                }
            }
            return Int.MAX_VALUE
        }
        val p1 = triggerCells.getValue(MazeTrigger.P1)
        val key = triggerCells.getValue(MazeTrigger.K)
        val p2 = triggerCells.getValue(MazeTrigger.P2)
        val p3 = triggerCells.getValue(MazeTrigger.P3)
        val exit = triggerCells.getValue(MazeTrigger.EXIT)
        val segments = listOf(
            safeCells.getValue(MazeNode.S) to p1 to MazeState.T0,
            p1 to key to MazeState.T1,
            key to p2 to MazeState.T2,
            p2 to p3 to MazeState.T3,
            p3 to exit to MazeState.T4,
        )
        return segments.sumOf { (pair, state) -> distance(pair.first, pair.second, state) }
    }

    /** Geometry and objectives only: use this to reject repeated mazes, not just repeated seeds. */
    val mazeFingerprint: String get() = digest(canonical(includeEntrance = false))

    /** Includes the left/right approach so saved layouts and result cards have a stable identity. */
    val fingerprint: String get() = digest(canonical(includeEntrance = true))

    private fun canonical(includeEntrance: Boolean): String = buildString {
        if (includeEntrance && stars.isNotEmpty()) append(stars.joinToString(";", postfix = "|") { MazeLogicalCells.cellKey(it) })
        if (includeEntrance && sharedTimeline) append(timePassages.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" } + "|")
        append(cells.map { "${it.col},${it.row},${it.node.name}" }.sorted().joinToString(";"))
        append('|')
        append(passages.map { passage ->
            val a = "${passage.first.col},${passage.first.row}"
            val b = "${passage.second.col},${passage.second.row}"
            "${minOf(a, b)}-${maxOf(a, b)}:${passage.gate?.name ?: "_"}"
        }.sorted().joinToString(";"))
        append('|')
        append(MazeTrigger.entries.joinToString(";") { trigger ->
            val cell = triggerCells.getValue(trigger)
            "${trigger.name}:${cell.col},${cell.row}"
        })
        append('|')
        append(MazeNode.entries.joinToString(";") { node ->
            val cell = safeCells.getValue(node)
            "${node.name}:${cell.col},${cell.row}"
        })
        if (includeEntrance) {
            append('|')
            append(entrance.side.name)
            append(":${entrance.spawn.x},${entrance.spawn.z}")
            append(":${entrance.doorway.x},${entrance.doorway.z}")
            val bounds = entrance.approachBounds
            append(":${bounds.minX},${bounds.maxX},${bounds.minZ},${bounds.maxZ}")
            append('|')
            append(reconfigurations.joinToString(";") {
                "${it.id}~${it.triggerCellId}~${it.closureKey}"
            })
            append('|')
            append(bearingPassageKey.orEmpty())
        }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

/** Compact, versioned JSON without Android's org.json stub in local JVM tests. */
object MazeLayoutCodec {
    fun encode(layout: MazeLayout): String {
        LayoutValidator.requireValid(layout)
        fun array(items: Iterable<String>) = items.joinToString(",", "[", "]") { "\"$it\"" }
        val cells = array(layout.cells.map { "${it.col},${it.row},${it.node.name}" })
        val passages = array(layout.passages.map {
            "${it.first.col},${it.first.row},${it.second.col},${it.second.row},${it.gate?.name ?: "_"}"
        })
        val triggers = array(MazeTrigger.entries.map { trigger ->
            val cell = layout.triggerCells.getValue(trigger)
            "${trigger.name},${cell.col},${cell.row}"
        })
        val safe = array(MazeNode.entries.map { node ->
            val cell = layout.safeCells.getValue(node)
            "${node.name},${cell.col},${cell.row}"
        })
        val e = layout.entrance
        val b = e.approachBounds
        val entrance = array(listOf(e.side.name, e.spawn.x.toString(), e.spawn.z.toString(),
            e.doorway.x.toString(), e.doorway.z.toString(), b.minX.toString(), b.maxX.toString(),
            b.minZ.toString(), b.maxZ.toString()))
        val reconfigurations = array(layout.reconfigurations.map {
            "${it.id}~${it.triggerCellId}~${it.closureKey}"
        })
        val timeline = if (layout.sharedTimeline) {
            val passagesByTime = array(layout.timePassages.map { "${it.key}~${it.value}" })
            "\"timePassages\":$passagesByTime,"
        } else ""
        val stars = if (layout.stars.isEmpty()) "" else
            "\"stars\":${array(layout.stars.map(MazeLogicalCells::cellKey))},"
        val bearing = layout.bearingPassageKey?.let { "\"bearing\":[\"$it\"]," } ?: ""
        val variant = stars + timeline + bearing + if (layout.branching) "\"branching\":1," else ""
        return "{\"v\":1,${variant}\"seed\":${layout.seed},\"cells\":$cells,\"passages\":$passages," +
            "\"triggers\":$triggers,\"safe\":$safe,\"entrance\":$entrance," +
            "\"reconfigurations\":$reconfigurations}"
    }

    fun decode(json: String): MazeLayout {
        require(json.length <= 100_000) { "Layout snapshot is too large" }
        fun number(key: String): Long = Regex("\\\"$key\\\"\\s*:\\s*(-?\\d+)")
            .find(json)?.groupValues?.get(1)?.toLongOrNull() ?: error("Missing $key")
        fun strings(key: String): List<String> {
            val body = Regex("\\\"$key\\\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
                .find(json)?.groupValues?.get(1) ?: error("Missing $key")
            require(body.all { it.isLetterOrDigit() || it in "_.,\"-+ E\n\r\t" ||
                it == '[' || it == ':' || (key == "timePassages" && it in ":~") }) { "Bad $key: [$body]" }
            return Regex("\"([^\"]*)\"").findAll(body).map { it.groupValues[1] }.toList()
        }
        require(number("v") == 1L) { "Unsupported layout snapshot version" }
        val cells = strings("cells").map { item ->
            val fields = item.split(',')
            require(fields.size == 3)
            MazeCell(fields[0].toInt(), fields[1].toInt(), MazeNode.valueOf(fields[2]))
        }
        val byGrid = cells.associateBy { it.col to it.row }
        require(byGrid.size == cells.size) { "Duplicate cells" }
        val passages = strings("passages").map { item ->
            val fields = item.split(',')
            require(fields.size == 5)
            MazePassage(
                byGrid.getValue(fields[0].toInt() to fields[1].toInt()),
                byGrid.getValue(fields[2].toInt() to fields[3].toInt()),
                if (fields[4] == "_") null else MazeEdge.valueOf(fields[4]),
            )
        }
        val triggerEntries = strings("triggers")
        val triggers = triggerEntries.associate { item ->
            val fields = item.split(',')
            require(fields.size == 3)
            MazeTrigger.valueOf(fields[0]) to byGrid.getValue(fields[1].toInt() to fields[2].toInt())
        }
        require(triggers.size == triggerEntries.size) { "Duplicate triggers" }
        val safeEntries = strings("safe")
        val safe = safeEntries.associate { item ->
            val fields = item.split(',')
            require(fields.size == 3)
            MazeNode.valueOf(fields[0]) to byGrid.getValue(fields[1].toInt() to fields[2].toInt())
        }
        require(safe.size == safeEntries.size) { "Duplicate safe cells" }
        val e = strings("entrance")
        require(e.size == 9)
        val entrance = MazeEntrance(
            EntranceSide.valueOf(e[0]), MazePoint(e[1].toFloat(), e[2].toFloat()),
            MazePoint(e[3].toFloat(), e[4].toFloat()),
            MazeBounds(e[5].toFloat(), e[6].toFloat(), e[7].toFloat(), e[8].toFloat()),
        )
        val reconfigurations = Regex("\\\"reconfigurations\\\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
            .find(json)?.groupValues?.get(1)?.let { body ->
                Regex("\"([^\"]*)\"").findAll(body).map { item ->
                    val fields = item.groupValues[1].split('~')
                    require(fields.size == 3) { "Bad reconfiguration" }
                    MazeReconfiguration(fields[0], fields[1], fields[2])
                }.toList()
            }.orEmpty()
        val timePassages = if ("\"timePassages\"" in json) {
            strings("timePassages").associate { it.substringBefore('~') to MazeLayer.valueOf(it.substringAfter('~')) }
        } else emptyMap()
        val stars = if ("\"stars\"" in json) strings("stars").map { id ->
            byGrid.getValue(id.substringBefore(',').toInt() to id.substringAfter(',').toInt())
        } else emptyList()
        val bearingPassageKey = if (Regex("\"bearing\"\\s*:").containsMatchIn(json)) {
            strings("bearing").singleOrNull()?.takeIf { it.isNotEmpty() }
        } else null
        return LayoutValidator.requireValid(
            MazeLayout(number("seed"), cells, passages, triggers, safe, entrance, reconfigurations,
                branching = "\"branching\"" in json && number("branching") == 1L, timePassages = timePassages,
                stars = stars, bearingPassageKey = bearingPassageKey),
        )
    }
}

internal const val ENTRANCE_HALF_WIDTH = 1f

internal fun entranceFor(start: MazeCell, side: EntranceSide): MazeEntrance {
    val doorway = MazePoint(start.center.x, start.center.z + 1f)
    val xOffset = if (side == EntranceSide.LEFT) 2.5f else -2.5f
    val spawn = MazePoint(doorway.x + xOffset, doorway.z + 4.5f)
    val bounds = MazeBounds(
        min(spawn.x, doorway.x) - 0.85f,
        max(spawn.x, doorway.x) + 0.85f,
        doorway.z - 0.6f,
        spawn.z + 0.85f,
    )
    return MazeEntrance(side, spawn, doorway, bounds)
}
