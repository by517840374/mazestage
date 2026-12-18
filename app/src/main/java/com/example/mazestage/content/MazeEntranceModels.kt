package com.example.mazestage.content

import android.util.Log
import com.example.mazestage.BuildConfig
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GroundShadowComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** A session owns these entities. Layer roots are replaced on every ripple. */
internal class MazeEntranceModels : AutoCloseable {
    private enum class Prop(val layer: MazeLayer, val asset: String, val animated: Boolean = false) {
        RUIN(MazeLayer.NOW, "B05-ruin"),
        ANCIENT(MazeLayer.NOW, "C01-now", true),
        GATE(MazeLayer.FUTURE, "B01-phase-gate"),
        ANDROID(MazeLayer.FUTURE, "C02-future", true),
    }

    private class Loaded(val anchor: Entity) {
        var playback: AnimationPlaybackController? = null
        var loop: AnimationResource? = null
        var clip: AnimationResource? = null
        var frozenTime: Float? = null

        fun animate(model: Entity) {
            val idle = model.getAnimationResources().firstOrNull() ?: error("Missing idle clip")
            clip = idle
            val repeated = idle.repeat(10_000)
            loop = repeated
            playback = model.playAnimation(repeated)
        }

        fun dispose() {
            playback?.close()
            loop?.close()
            clip?.close()
            anchor.destroy(true)
        }
    }

    private data class Mount(
        val layer: MazeLayer, val root: Entity, val entrance: MazeEntrance,
        val height: MazeHeightProfile, val fallback: Entity,
    )

    private val models = mutableMapOf<Prop, Loaded>()
    private var mount: Mount? = null
    private val guardianShadows = mutableMapOf<String, Entity>()
    private var playing = false
    private var closed = false

    suspend fun load(initial: MazeLayer) {
        for (prop in Prop.entries.sortedBy { it.layer != initial }) {
            if (closed) return
            if (prop in models) continue
            try {
                val entity = Entity.loadSuspend("asset://models/${prop.asset}.glb")
                if (closed) {
                    entity.destroy(true)
                    return
                }
                // Keep the GLB's scale, orientation and skeletal root transform intact.
                val anchor = Entity().apply { setName("entrance_${prop.asset}") }
                if (!anchor.addChild(entity)) {
                    entity.destroy(true)
                    anchor.destroy(true)
                    error("Could not parent ${prop.asset}")
                }
                val model = Loaded(anchor)
                models[prop] = model
                bind(prop, model)
                if (prop.animated) {
                    model.animate(entity)
                    updateAnimation(prop, model)
                }
                Log.i("MazeStage", "entrance_loaded asset=${prop.asset} idle=${model.playback != null}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("MazeStage", "entrance_asset_failed asset=${prop.asset}", failure)
            }
            delay(80)
        }
    }

    fun attach(layer: MazeLayer, root: Entity, entrance: MazeEntrance, height: MazeHeightProfile, frame: Entity) {
        if (closed || mount?.root === root) return
        mount = Mount(layer, root, entrance, height, frame)
        for ((prop, model) in models) {
            bind(prop, model)
            updateAnimation(prop, model)
        }
        groundGuardians(layer)
    }

    /** Cheap contact shadows under the two guardians, re-parented with the mount. */
    private fun groundGuardians(layer: MazeLayer) {
        val target = mount ?: return
        val door = target.entrance.doorway
        val side = if (target.entrance.spawn.x > door.x) 1f else -1f
        val offsets = when (layer) {
            MazeLayer.NOW -> listOf(1.86f to 0.42f, 2.77f to 0.36f)
            MazeLayer.FUTURE -> listOf(1.86f to 0.42f)
        }
        for ((index, entry) in offsets.withIndex()) {
            val (offset, radius) = entry
            val shadow = guardianShadows.getOrPut("${layer.name}_$index") {
                val entity = Entity().apply { setName("guardian_shadow_${layer.name.lowercase()}_$index") }
                entity.components.set(GroundShadowComponent(true, true))
                target.root.addChild(entity)
                entity
            }
            shadow.components[TransformComponent::class.java]?.position =
                Vector3(door.x + side * offset, 0.015f, door.z + 0.2f)
            shadow.components[TransformComponent::class.java]?.scaleVector = Vector3(radius, 1f, radius)
        }
    }

    private fun bind(prop: Prop, model: Loaded) {
        val target = mount ?: return
        if (prop.layer != target.layer) return
        val door = target.entrance.doorway
        // The wide return is on the spawn side. Keep the entire two-metre opening clear.
        val side = if (target.entrance.spawn.x > door.x) 1f else -1f
        val transform = model.anchor.components[TransformComponent::class.java] ?: return
        val base = -0.02f
        when (prop) {
            Prop.GATE -> {
                transform.position = Vector3(door.x, base, door.z)
                transform.scaleVector = Vector3(1f, target.height.wallHeight / 4.674f, 1f)
            }
            Prop.RUIN -> {
                transform.position = Vector3(door.x + side * 1.86f, base, door.z + 0.21f)
                transform.scaleVector = Vector3(0.72f, 0.72f, 0.42f)
            }
            Prop.ANCIENT, Prop.ANDROID -> {
                val offset = if (prop == Prop.ANCIENT) 2.77f else 1.86f
                transform.position = Vector3(door.x + side * offset, base, door.z + 0.20f)
            }
        }
        if (!target.root.addChild(model.anchor)) {
            Log.w("MazeStage", "entrance_attach_failed asset=${prop.asset}")
            return
        }
        if (prop == Prop.GATE) target.fallback.enabled = false
    }

    fun setPlaying(enabled: Boolean) {
        playing = enabled
        for ((prop, model) in models) updateAnimation(prop, model)
    }

    private fun updateAnimation(prop: Prop, model: Loaded) {
        val controller = model.playback ?: return
        if (playing && mount?.layer == prop.layer) {
            if (controller.isPaused()) controller.resume()
        } else if (controller.isPlaying()) controller.pause()
        // Freeze the idle clip on the same frame whenever the guardian is
        // hidden. A paused controller can still drift while its entity is
        // detached, which read as a slow slide when the layer is re-attached.
        val mounted = mount?.layer == prop.layer
        if (!mounted && model.frozenTime == null) {
            model.frozenTime = controller.getTime()
            controller.setTime(model.frozenTime!!)
        } else if (mounted) {
            model.frozenTime = null
        }
        if (BuildConfig.DEBUG) {
            Log.i("MazeStage", "idle asset=${prop.asset} playing=${controller.isPlaying()} " +
                "time=${controller.getTime()} mounted=$mounted")
        }
    }

    fun detach() {
        val old = mount ?: return
        mount = null
        for ((prop, model) in models) {
            if (old.layer != prop.layer) continue
            updateAnimation(prop, model)
            old.root.removeChild(model.anchor)
        }
    }

    override fun close() {
        closed = true
        detach()
        for (model in models.values) model.dispose()
        models.clear()
    }
}
