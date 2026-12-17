package com.example.mazestage.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.PI

/**
 * The Tripo-generated props that mark a cell: the memory key, the star
 * fragment, the cross-layer stele and the exit device.
 *
 * Like [MazeEntranceModels] these entities are owned by the scene rather than
 * by a layer, because switching layers destroys the whole visual tree and the
 * props have to be re-parented into whichever layer is live. Each prop lives in
 * its own anchor so a cell can host one anchor while visibility stays on the
 * anchor, and the procedural box the scene builds in the same spot is hidden
 * once that prop is attached. If a GLB is missing or fails to load the box
 * keeps carrying the signal.
 */
internal class MazeTriggerProps : AutoCloseable {
    private enum class Prop(
        val asset: String,
        /** Hover height for the floating props, 0 for the ones that stand on the floor. */
        val hover: Float,
        /** Footprint half-width used to park the prop against a wall. */
        val halfWidth: Float,
    ) {
        KEY("A03", 1.2f, 0.12f),
        STAR("A04", 1.12f, 0.16f),
        STELE("A05", 0.02f, 0.32f),
        EXIT("A06", 0.42f, 0.85f),
    }

    /** A cell the prop is parked in. [id] names the slot, [fallback] the procedural marker. */
    private class Slot(
        val id: String,
        val fallback: Entity,
        val position: Vector3,
        val facing: MazeDirection,
        /** Cross-layer link a stele slot belongs to, null for the other props. */
        val linkId: String?,
    ) {
        fun apply(shown: Boolean) {
            fallback.enabled = !shown
        }
    }

    private class Loaded(val prop: Prop, val anchor: Entity) {
        val slots = mutableMapOf<String, Slot>()
        var mounted = false

        fun dispose() {
            anchor.destroy(true)
        }
    }

    /** One live layer shell: where props go and which procedural marker they replace. */
    private class Mount(
        val layer: MazeLayer,
        val root: Entity,
        val geometry: MazeWorldGeometry,
        val steleTargets: Map<String, MazeNode>,
        val key: Entity?,
        val exit: Entity?,
        val stars: Map<String, Entity>,
        val steles: Map<String, Entity>,
    )

    private val models = mutableMapOf<Prop, Loaded>()
    private var mount: Mount? = null
    private var state = MazeState.T0
    private var stars: Set<String> = emptySet()
    private var hints: Set<String> = emptySet()
    private var closed = false

    suspend fun load() {
        for (prop in Prop.entries) {
            if (closed) return
            if (prop in models) continue
            try {
                val entity = Entity.loadSuspend("asset://models/${prop.asset}.glb")
                if (closed) {
                    entity.destroy(true)
                    return
                }
                // Keep the GLB's own scale and orientation and lift it to the
                // height the scene wants.
                val anchor = Entity().apply { setName("trigger_${prop.asset}") }
                if (!anchor.addChild(entity)) {
                    entity.destroy(true)
                    anchor.destroy(true)
                    error("Could not parent ${prop.asset}")
                }
                anchor.components[TransformComponent::class.java]?.position = Vector3(0f, prop.hover, 0f)
                models[prop] = Loaded(prop, anchor)
                Log.i(TAG, "trigger_prop_loaded asset=${prop.asset} hover=${prop.hover}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "trigger_prop_failed asset=${prop.asset}", failure)
            }
            delay(80)
        }
    }

    fun attach(
        layer: MazeLayer,
        root: Entity,
        geometry: MazeWorldGeometry,
        steleTargets: Map<String, MazeNode>,
        key: Entity?,
        exit: Entity?,
        stars: Map<String, Entity>,
        steles: Map<String, Entity>,
    ) {
        mount = Mount(layer, root, geometry, steleTargets, key, exit, stars, steles)
        for ((prop, loaded) in models) loaded.slots.clear()
        refresh()
    }

    fun detach() {
        val current = mount ?: return
        mount = null
        for ((prop, loaded) in models) {
            for (slot in loaded.slots.values) slot.apply(shownFallback(prop, slot))
            if (loaded.mounted) {
                loaded.mounted = false
                current.root.removeChild(loaded.anchor)
            }
        }
    }

    fun setState(next: MazeState) {
        if (state == next) return
        state = next
        refresh()
    }

    fun setCollectedStars(next: Set<String>) {
        if (stars == next) return
        stars = next.toSet()
        refresh()
    }

    fun setDiscoveredHints(next: Set<String>) {
        if (hints == next) return
        hints = next.toSet()
        refresh()
    }

    /** Re-read the cell map for the live layer and re-apply every visibility rule. */
    private fun refresh() {
        val current = mount ?: return
        for ((prop, loaded) in models) {
            val slots = loaded.slots
            slots.clear()
            collect(prop, current, slots)
            if (slots.isEmpty()) continue
            if (!loaded.mounted) {
                if (!current.root.addChild(loaded.anchor)) {
                    Log.w(TAG, "trigger_prop_attach_failed asset=${prop.asset}")
                    slots.values.forEach { it.apply(shownFallback(prop, it)) }
                    continue
                }
                loaded.mounted = true
            }
            val shown = wanted(prop, current)
            var first = true
            for ((_, slot) in slots) {
                // A shared anchor can only sit in one cell. The star prop parks in
                // the first uncollected fragment; the key and the exit are unique.
                val active = shown && first
                first = false
                slot.apply(active)
                val transform = loaded.anchor.components[TransformComponent::class.java] ?: continue
                if (!active) continue
                val parked = parked(slot.position, slot.facing, prop.halfWidth)
                transform.position = Vector3(parked.x, prop.hover, parked.z)
                transform.setQuaternion(Quat(Vector3(0f, 1f, 0f), facingYaw(slot.facing) * PI.toFloat() / 180f))
            }
        }
    }

    /** Fill [into] with the cells this prop marks in the live layer. */
    private fun collect(prop: Prop, current: Mount, into: MutableMap<String, Slot>) {
        val layout = current.geometry.layout
        when (prop) {
            Prop.KEY -> current.key?.let { fallback ->
                val cell = layout.triggerCells[MazeTrigger.K] ?: return
                val facing = facing(Prop.KEY, cell, current) ?: MazeDirection.NORTH
                into[MazeLogicalCells.cellKey(cell)] = Slot(
                    id = "key_${current.layer.name.lowercase()}",
                    fallback = fallback,
                    position = cell.center.toVector(),
                    facing = facing,
                    linkId = null,
                )
            }
            Prop.STAR -> layout.stars.forEach { cell ->
                val cellId = MazeLogicalCells.cellKey(cell)
                val fallback = current.stars[cellId] ?: return@forEach
                into[cellId] = Slot(
                    id = "star_$cellId",
                    fallback = fallback,
                    position = cell.center.toVector(),
                    facing = facing(Prop.STAR, cell, current) ?: MazeDirection.NORTH,
                    linkId = null,
                )
            }
            Prop.STELE -> current.steles.forEach { (linkId, fallback) ->
                val node = current.steleTargets[linkId] ?: return@forEach
                val cell = layout.safeCells[node] ?: return@forEach
                into[linkId] = Slot(
                    id = "stele_${current.layer.name.lowercase()}_$linkId",
                    fallback = fallback,
                    position = cell.center.toVector(),
                    facing = facing(Prop.STELE, cell, current) ?: MazeDirection.NORTH,
                    linkId = linkId,
                )
            }
            Prop.EXIT -> current.exit?.let { fallback ->
                val cell = layout.triggerCells[MazeTrigger.EXIT] ?: return
                val facing = facing(Prop.EXIT, cell, current) ?: MazeDirection.NORTH
                into[MazeLogicalCells.cellKey(cell)] = Slot(
                    id = "exit_${current.layer.name.lowercase()}",
                    fallback = fallback,
                    position = cell.center.toVector(),
                    facing = facing,
                    linkId = null,
                )
            }
        }
    }

    /** Whether the prop is showing in the live layer at all. */
    private fun wanted(prop: Prop, current: Mount): Boolean = when (prop) {
        Prop.KEY -> state == MazeState.T1
        Prop.STAR -> true
        Prop.STELE -> current.steles.isNotEmpty()
        Prop.EXIT -> state == MazeState.T4
    }

    /** What the procedural marker underneath shows while the prop is absent. */
    private fun shownFallback(prop: Prop, slot: Slot): Boolean {
        val current = mount
        return when (prop) {
            Prop.KEY -> state == MazeState.T1
            Prop.STAR -> slot.id !in stars
            Prop.STELE -> current != null && slot.linkId in hints
            Prop.EXIT -> state == MazeState.T4
        }
    }

    /**
     * Which way the prop faces. The stele is shallow and reads from either side,
     * so it faces the first open edge. Everything else backs onto a solid wall,
     * preferring the edge the player walks in from.
     */
    private fun facing(prop: Prop, cell: MazeCell, current: Mount): MazeDirection? {
        val open = MazeDirection.entries.filter { direction ->
            current.geometry.solidEdge(cell, direction)
        }
        if (prop == Prop.STELE) return open.firstOrNull()
        val arrival = current.geometry.passages
            .firstOrNull { it.first == cell || it.second == cell }
            ?.let { passage ->
                val other = if (passage.first == cell) passage.second else passage.first
                directionTo(cell, other)
            }
        // Back onto the wall the player faces when walking in, otherwise onto any
        // solid edge. The open edge then stays clear for the approach.
        return MazeDirection.entries.firstOrNull { direction ->
            direction in open && arrival != null && direction == opposite(arrival)
        } ?: MazeDirection.entries.firstOrNull { it in open }
    }

    /** The direction from [from] towards the adjacent [to]. */
    private fun directionTo(from: MazeCell, to: MazeCell): MazeDirection = when {
        to.row < from.row -> MazeDirection.NORTH
        to.row > from.row -> MazeDirection.SOUTH
        to.col < from.col -> MazeDirection.WEST
        else -> MazeDirection.EAST
    }

    private fun opposite(direction: MazeDirection): MazeDirection = when (direction) {
        MazeDirection.NORTH -> MazeDirection.SOUTH
        MazeDirection.SOUTH -> MazeDirection.NORTH
        MazeDirection.WEST -> MazeDirection.EAST
        MazeDirection.EAST -> MazeDirection.WEST
    }

    /** Yaw that turns the prop's front towards [direction]. */
    private fun facingYaw(direction: MazeDirection): Float = when (direction) {
        MazeDirection.NORTH -> 0f
        MazeDirection.SOUTH -> 180f
        MazeDirection.WEST -> 90f
        MazeDirection.EAST -> -90f
    }

    /** Pull a prop towards the wall it faces so its footprint stays inside the cell. */
    private fun parked(position: Vector3, facing: MazeDirection, halfWidth: Float): Vector3 {
        val reach = (0.94f - halfWidth).coerceAtLeast(0f)
        val offset = facing
        return Vector3(position.x + offset.dx * reach, position.y, position.z + offset.dz * reach)
    }
    private fun MazePoint.toVector(): Vector3 = Vector3(this.x, 0f, this.z)

    override fun close() {
        closed = true
        detach()
        models.values.forEach { it.dispose() }
        models.clear()
    }

    private companion object {
        const val TAG = "MazeStage"
    }
}


