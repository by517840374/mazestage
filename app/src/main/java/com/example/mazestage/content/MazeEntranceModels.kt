package com.example.mazestage.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The gate and floating ornaments belong to the session, outside the disposable ripple bands. */
internal class MazeEntranceModels(
    private val createGuide: (MazeLayer, MazeEntrance) -> EntranceGuide,
) : AutoCloseable {
    private val guides = mutableMapOf<MazeLayer, EntranceGuide>()
    private data class Mount(
        val layer: MazeLayer, val root: Entity, val entrance: MazeEntrance,
        val height: MazeHeightProfile, val fallback: Entity,
    )

    private val ornaments = mutableMapOf<MazeLayer, Astrolabe>()
    private var gate: Entity? = null
    private var mount: Mount? = null
    private var closed = false
    private var playing = false
    private var time = 0f

    suspend fun load() {
        if (closed || gate != null) return
        try {
            val model = Entity.loadSuspend("asset://models/B01-phase-gate.glb")
            if (closed) {
                model.destroy(true)
                return
            }
            val anchor = Entity().apply { setName("entrance_phase_gate") }
            if (!anchor.addChild(model)) {
                model.destroy(true)
                anchor.destroy(true)
                error("Could not parent phase gate")
            }
            gate = anchor
            mount?.let(::bindGate)
            Log.i("MazeStage", "entrance_loaded asset=B01-phase-gate")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("MazeStage", "entrance_asset_failed asset=B01-phase-gate", failure)
        }
    }

    private fun bindGate(target: Mount) {
        if (target.layer != MazeLayer.FUTURE) return
        val anchor = gate ?: return
        val door = target.entrance.doorway
        anchor.components[TransformComponent::class.java]?.apply {
            position = Vector3(door.x, -0.02f, door.z)
            scaleVector = Vector3(1f, target.height.wallHeight / 4.674f, 1f)
        }
        if (target.root.addChild(anchor)) target.fallback.enabled = false
    }

    fun attach(layer: MazeLayer, root: Entity, entrance: MazeEntrance, height: MazeHeightProfile, frame: Entity) {
        if (closed || mount?.root === root) return
        detach()
        val target = Mount(layer, root, entrance, height, frame)
        mount = target
        bindGate(target)
        val ornament = ornaments.getOrPut(layer) { createAstrolabe(layer) }
        root.addChild(ornament.root)
        val guide = guides.getOrPut(layer) { createGuide(layer, entrance) }
        root.addChild(guide.root)
        guide.update(time)
        place(target, ornament)
    }

    fun setPlaying(enabled: Boolean) {
        playing = enabled
    }

    fun tick(seconds: Float) {
        val target = mount ?: return
        if (!playing) return
        time += seconds
        guides.getValue(target.layer).update(time)
        place(target, ornaments.getValue(target.layer))
    }

    private fun place(target: Mount, ornament: Astrolabe) {
        val door = target.entrance.doorway
        val side = if (target.entrance.spawn.x > door.x) 1f else -1f
        ornament.transform.apply {
            position = Vector3(door.x + side * 2.1f, 2.75f + 0.11f * sin(time * 1.35f), door.z + 0.65f)
            setQuaternion(Quat(Vector3(0f, 1f, 0f), 0.32f * sin(time * 0.74f)))
        }
        ornament.animate(time)
    }

    fun detach() {
        val old = mount ?: return
        mount = null
        guides[old.layer]?.let { old.root.removeChild(it.root) }
        ornaments[old.layer]?.let { old.root.removeChild(it.root) }
        if (old.layer == MazeLayer.FUTURE) gate?.let { old.root.removeChild(it) }
    }

    override fun close() {
        closed = true
        detach()
        gate?.destroy(true)
        ornaments.values.forEach { it.root.destroy(true) }
        ornaments.clear()
        guides.values.forEach { it.root.destroy(true) }
        guides.clear()
    }
}

private class Astrolabe(
    val root: Entity,
    private val ticks: TransformComponent,
    private val rays: TransformComponent,
    private val trail: TransformComponent,
    private val glow: TransformComponent,
    private val dust: List<TransformComponent>,
) {
    val transform = requireNotNull(root.components[TransformComponent::class.java])
    private val axis = Vector3(0f, 0f, 1f)

    fun animate(time: Float) {
        ticks.setQuaternion(Quat(axis, time * 0.24f))
        rays.setQuaternion(Quat(axis, -time * 0.38f))
        trail.setQuaternion(Quat(axis, time * 1.45f))
        val pulse = 1f + 0.18f * sin(time * 2.1f)
        glow.scaleVector = Vector3(pulse, pulse, pulse)
        dust.forEachIndexed { index, cloud ->
            val phase = time * 1.55f + index * 2.094f
            val spread = 1f + 0.07f * sin(phase)
            cloud.scaleVector = Vector3(spread, spread, spread)
            cloud.position = Vector3(0f, 0.075f * sin(phase), 0f)
            cloud.setQuaternion(Quat(axis, time * (0.16f + index * 0.08f)))
        }
    }
}

/** A small celestial compass, with two graduated hoops, eight rays and an inset jewel. */
private fun createAstrolabe(layer: MazeLayer): Astrolabe {
    val root = Entity().apply { setName("entrance_astrolabe_$layer") }
    val ancient = layer == MazeLayer.NOW
    val rim = if (ancient) Color4(1f, 0.71f, 0.32f, 1f) else Color4(1f, 0.76f, 0.36f, 1f)
    val jewel = if (ancient) Color4(0.23f, 0.98f, 0.76f, 1f) else Color4(0.42f, 0.19f, 0.77f, 1f)
    val mesh = MeshResource.createBox(Vector3(1f, 1f, 1f))
    fun part(
        name: String, tint: Color4, pieces: List<MeshInstancesResource.Instance>, parent: Entity = root,
    ): TransformComponent {
        val material = UnlitMaterial.create().apply { setBaseColor(tint) }
        try {
            val model = ModelEntity(mesh, material).apply { setName(name) }
            requireNotNull(model.components[ModelComponent::class.java]).meshInstances =
                MeshInstancesResource.create(name, pieces)
            parent.addChild(model)
            return requireNotNull(model.components[TransformComponent::class.java])
        } finally {
            material.close()
        }
    }
    fun circle(count: Int, radius: Float, size: (Int) -> Vector3) = List(count) { index ->
        val angle = index * 2 * PI / count
        val point = Vector3(radius * cos(angle).toFloat(), radius * sin(angle).toFloat(), 0f)
        val rotation = EulerAngles(0f, 0f, index * 360f / count)
        MeshInstancesResource.Instance("segment_$index", Transform(point, rotation, size(index)))
    }
    fun diamond(width: Float, depth: Float) = listOf(
        MeshInstancesResource.Instance("jewel", Transform(
            Vector3.ZERO, EulerAngles(0f, 0f, 45f), Vector3(width, width, depth),
        )),
    )
    try {
        part("brass_dial", rim, circle(64, 0.306f) { Vector3(0.015f, 0.032f, 0.014f) })
        val ticks = part("dial_ticks", rim, circle(32, 0.277f) {
            Vector3(if (it % 4 == 0) 0.055f else 0.021f, 0.009f, 0.012f)
        })
        val rays = part("compass_rays", rim, circle(8, 0.156f) {
            Vector3(if (it % 2 == 0) 0.168f else 0.069f, 0.018f, 0.022f)
        })
        part("inset", jewel, diamond(0.151f, 0.052f))
        part("crystal", Color4.WHITE, diamond(0.078f, 0.088f))

        val orbit = Entity().apply { setName("astrolabe_orbit") }
        root.addChild(orbit)
        orbit.components[TransformComponent::class.java]?.setQuaternion(Quat(Vector3(1f, 0f, 0f), 0.97f))
        val radius = 0.39f
        part("ecliptic", jewel, circle(64, radius) { Vector3(0.012f, 0.041f, 0.012f) }, orbit)
        // Both comets share one rotating set of instances in the ring's local plane.
        val sparks = List(16) { index ->
            val step = index % 8
            val angle = (index / 8) * PI - step * 0.14
            val point = Vector3(radius * cos(angle).toFloat(), radius * sin(angle).toFloat(), 0f)
            val size = 0.042f - step * 0.0045f
            val rotation = EulerAngles(0f, 0f, 45f + Math.toDegrees(angle).toFloat())
            MeshInstancesResource.Instance("spark_$index", Transform(point, rotation, Vector3(size, size, size)))
        }
        val trail = part("twin_comets", Color4.WHITE, sparks, orbit)
        val halo = Entity().apply { setName("astrolabe_halo") }
        root.addChild(halo)
        val light = if (ancient) jewel else Color4(0.68f, 0.38f, 1f, 1f)
        addLightSphere(halo, "inner_glow", 0.13f, light, 0.32f)
        addLightSphere(halo, "outer_glow", 0.21f, light, 0.12f)
        // Drift in three phases so each group can share one instanced mesh.
        val dust = List(3) { group ->
            val motes = List(9) { index ->
                val seed = index * 3 + group
                val angle = 2.4f * seed
                val reach = 0.43f + (seed * 7 % 13) * 0.018f
                val point = Vector3(reach * cos(angle), reach * sin(angle), 0.16f * sin(seed * 1.7f))
                val width = 0.009f + (seed % 5) * 0.003f
                val size = Vector3(width, width, width * 0.6f)
                MeshInstancesResource.Instance("mote_$seed", Transform(point, EulerAngles(0f, 0f, 45f), size))
            }
            val tint = when (group) {
                0 -> jewel
                1 -> Color4.WHITE
                else -> rim
            }
            part("orbit_dust_$group", tint, motes)
        }
        val glow = requireNotNull(halo.components[TransformComponent::class.java])
        return Astrolabe(root, ticks, rays, trail, glow, dust)
    } finally {
        mesh.close()
    }
}
