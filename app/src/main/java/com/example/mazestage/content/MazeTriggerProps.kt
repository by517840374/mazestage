package com.example.mazestage.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GroundShadowComponent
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
        /** Contact-shadow radius so each prop reads as placed on the floor. */
        val shadowRadius: Float = 0f,
    ) {
        KEY("A03", 1.2f, 0.12f, 0.3f),
        STAR("A04", 1.12f, 0.16f, 0.34f),
        STELE("A05", 0.02f, 0.32f),
        EXIT("A06", 0.42f, 0.85f, 0.9f),
    }

    private class Loaded(val anchor: Entity) {
        var mounted = false
        var shadow: Entity? = null
    }

    private val models = mutableMapOf<Prop, Loaded>()
    private var root: Entity? = null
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
                models[prop] = Loaded(anchor)
                Log.i(TAG, "trigger_prop_loaded asset=${prop.asset} hover=${prop.hover}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "trigger_prop_failed asset=${prop.asset}", failure)
            }
            delay(80)
        }
    }

    /** One model per type. Other visible cells keep their procedural markers. */
    fun attach(
        parent: Entity,
        geometry: MazeWorldGeometry,
        key: Entity?,
        exit: Entity?,
        star: Pair<MazeCell, Entity>?,
        stele: Pair<MazeCell, Entity>?,
    ) {
        root = parent
        val triggers = geometry.layout.triggerCells
        fun place(prop: Prop, cell: MazeCell?, marker: Entity?) {
            val loaded = models[prop] ?: return
            val anchor = loaded.anchor
            if (cell == null || marker == null) {
                anchor.enabled = false
                return
            }
            val transform = anchor.components[TransformComponent::class.java] ?: return
            if (!loaded.mounted) {
                if (!parent.addChild(anchor)) {
                    Log.w(TAG, "trigger_prop_attach_failed asset=${prop.asset}")
                    return
                }
                loaded.mounted = true
                if (prop.shadowRadius > 0f) {
                    val shadow = Entity().apply { setName("prop_shadow_${prop.asset}") }
                    parent.addChild(shadow)
                    shadow.components.set(GroundShadowComponent(true, true))
                    loaded.shadow = shadow
                }
            }
            val wall = wallDirection(geometry, cell, prop)
            val placed = position(cell, prop, wall)
            transform.position = placed
            transform.setQuaternion(Quat(Vector3(0f, 1f, 0f), facingYaw(wall) * PI.toFloat() / 180f))
            anchor.enabled = true
            loaded.shadow?.components[TransformComponent::class.java]?.apply {
                this.position = Vector3(placed.x, 0.02f, placed.z)
                scaleVector = Vector3(prop.shadowRadius, 1f, prop.shadowRadius)
            }
            marker.enabled = false
        }
        place(Prop.KEY, triggers[MazeTrigger.K], key)
        place(Prop.EXIT, triggers[MazeTrigger.EXIT], exit)
        place(Prop.STAR, star?.first, star?.second)
        place(Prop.STELE, stele?.first, stele?.second)
    }

    fun detach() {
        val parent = root ?: return
        root = null
        for (loaded in models.values) {
            if (loaded.mounted) {
                parent.removeChild(loaded.anchor)
                loaded.mounted = false
            }
        }
    }

    /** Face the prop into the cell from the chosen wall. */
    private fun facingYaw(direction: MazeDirection): Float = when (direction) {
        MazeDirection.NORTH -> 0f
        MazeDirection.SOUTH -> 180f
        MazeDirection.WEST -> 90f
        MazeDirection.EAST -> -90f
    }

    override fun close() {
        closed = true
        detach()
        models.values.forEach { it.anchor.destroy(true) }
        models.clear()
    }

    companion object {
        private const val TAG = "MazeStage"

        fun starPosition(geometry: MazeWorldGeometry, cell: MazeCell): Vector3 =
            position(cell, Prop.STAR, wallDirection(geometry, cell, Prop.STAR))

        private fun wallDirection(geometry: MazeWorldGeometry, cell: MazeCell, prop: Prop): MazeDirection {
            val walls = MazeDirection.entries.filter { geometry.solidEdge(cell, it) }
            if (prop != Prop.STELE) {
                // Prefer the wall straight ahead on entry. Rows increase towards negative Z.
                val arrival = geometry.passages.firstOrNull { it.first == cell || it.second == cell }
                if (arrival != null) {
                    val from = if (arrival.first == cell) arrival.second else arrival.first
                    walls.firstOrNull { it.dx == cell.col - from.col && it.dz == from.row - cell.row }
                        ?.let { return it }
                }
            }
            return walls.firstOrNull() ?: MazeDirection.NORTH
        }

        private fun position(cell: MazeCell, prop: Prop, wall: MazeDirection): Vector3 {
            val reach = 0.94f - prop.halfWidth
            return Vector3(cell.center.x + wall.dx * reach, prop.hover, cell.center.z + wall.dz * reach)
        }
    }
}


