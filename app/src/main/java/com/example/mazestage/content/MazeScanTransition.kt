package com.example.mazestage.content

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

private const val RIPPLE_BAND_WIDTH_METERS = 1.4f
private const val RIPPLE_SPEED_METERS_PER_SECOND = 18f
private const val RIPPLE_NEAR_METERS = 4f
private const val RIPPLE_FAR_SPEED = 48f
private const val RIPPLE_WAKE_METERS = 0.58f
private const val RIPPLE_ARC_COUNT = 160

internal class MazeRipplePlan(val origin: MazePoint) {
    fun bandForBounds(center: MazePoint, width: Float, depth: Float): Int {
        val radius = hypot(abs(center.x - origin.x) + width / 2f, abs(center.z - origin.z) + depth / 2f)
        return ceil(radius / RIPPLE_BAND_WIDTH_METERS - 0.5f).toInt().coerceAtLeast(0)
    }

    fun revealedThrough(radius: Float): Int = floor(radius / RIPPLE_BAND_WIDTH_METERS - 0.5f).toInt()

    fun builtRadius(readyThrough: Int): Float = (readyThrough + 1) * RIPPLE_BAND_WIDTH_METERS

    // Preserve the close-up sweep. Distant corridors can reveal faster as they finish building.
    fun advance(radius: Float, seconds: Float, limit: Float): Float {
        val acceleration = ((radius - RIPPLE_NEAR_METERS) / RIPPLE_NEAR_METERS).coerceIn(0f, 1f)
        val speed = RIPPLE_SPEED_METERS_PER_SECOND + (RIPPLE_FAR_SPEED - RIPPLE_SPEED_METERS_PER_SECOND) * acceleration
        return minOf(radius + seconds * speed, limit)
    }
}

/** Waits at the edge of built geometry and leaves solid tiles behind a single outward sweep. */
internal class MazeScanTransition(
    parent: Entity,
    authoredOffsetZ: Float,
    origin: MazePoint,
    private val layer: MazeLayer,
) {
    private val plan = MazeRipplePlan(origin)
    private val bandRoot = Entity().apply {
        setName("ripple_geometry")
        components[TransformComponent::class.java]?.position = Vector3(0f, 0f, authoredOffsetZ)
        parent.addChild(this)
    }
    private val waveRoot = Entity().apply {
        setName("ripple_wave")
        components[TransformComponent::class.java]?.position = Vector3(origin.x, 0.12f, origin.z)
        bandRoot.addChild(this)
    }
    private val bands = mutableMapOf<Int, Entity>()
    private val crest = createRing("ripple_crest", 0.009f,
        if (layer == MazeLayer.NOW) Color4(0.45f, 0.79f, 0.70f, 1f) else Color4(0.67f, 0.61f, 0.91f, 1f))
    private val wake = createRing("ripple_wake", 0.007f,
        if (layer == MazeLayer.NOW) Color4(0.24f, 0.42f, 0.38f, 1f) else Color4(0.37f, 0.33f, 0.53f, 1f))
    private var readyThrough = -1
    private var finishRadius: Float? = null

    val lastSolidBand: Int get() = bands.keys.maxOrNull() ?: 0

    fun bandForBounds(center: MazePoint, width: Float, depth: Float): Int =
        plan.bandForBounds(center, width, depth)

    fun solidParent(band: Int): Entity = bands.getOrPut(band) {
        Entity().apply {
            setName("ripple_solid_band_$band")
            enabled = false
            bandRoot.addChild(this)
        }
    }

    fun markBuilt(band: Int) {
        readyThrough = band
    }

    fun finishBuilding() {
        finishRadius = plan.builtRadius(readyThrough) + RIPPLE_WAKE_METERS
    }

    suspend fun play() {
        var radius = 0f
        var revealedThrough = -1
        var previousFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val seconds = (frame - previousFrame).coerceIn(0L, 72_000_000L) / 1_000_000_000f
            previousFrame = frame
            val end = finishRadius
            val nextRadius = plan.advance(radius, seconds, end ?: plan.builtRadius(readyThrough))
            if (nextRadius == radius) continue
            radius = nextRadius
            placeRing(crest, radius)
            placeRing(wake, radius - RIPPLE_WAKE_METERS)
            val next = plan.revealedThrough(radius).coerceAtMost(readyThrough)
            while (revealedThrough < next) {
                bands[++revealedThrough]?.let {
                    it.enabled = true
                    Log.i("MazeStage", "layer_ripple_revealed layer=$layer band=$revealedThrough radius_m=$radius")
                }
            }
            if (end != null && radius >= end) break
        }
        waveRoot.destroy(true)
    }

    private fun placeRing(entity: Entity, radius: Float) {
        if (radius <= 0.08f) {
            entity.enabled = false
            return
        }
        entity.components[TransformComponent::class.java]?.scaleVector = Vector3(radius, 1f, radius)
        entity.enabled = true
    }

    private fun createRing(name: String, thickness: Float, color: Color4): Entity {
        val degreesPerArc = 360f / RIPPLE_ARC_COUNT
        val arcLength = (2 * PI / RIPPLE_ARC_COUNT * 1.08).toFloat()
        val mesh = MeshResource.createBox(Vector3(arcLength, 0.021f, thickness))
        val material = UnlitMaterial.create(BlendingMode.ADD).apply { setBaseColor(color) }
        return try {
            val arcs = List(RIPPLE_ARC_COUNT) { index ->
                val degrees = degreesPerArc * index
                val angle = degrees * PI / 180
                MeshInstancesResource.Instance(
                    "arc_$index",
                    Transform(
                        Vector3(cos(angle).toFloat(), 0f, sin(angle).toFloat()),
                        EulerAngles(0f, -degrees - 90f, 0f),
                        Vector3(1f, 1f, 1f),
                    ),
                )
            }
            ModelEntity(mesh, material).apply {
                setName(name)
                requireNotNull(components[ModelComponent::class.java]).meshInstances =
                    MeshInstancesResource.create(name, arcs)
                enabled = false
                waveRoot.addChild(this)
            }
        } finally {
            mesh.close()
            material.close()
        }
    }
}
