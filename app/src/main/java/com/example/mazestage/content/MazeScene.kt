package com.example.mazestage.content

import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GroundShadowComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.ParticleComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.particle.ParticleBlendingMode
import com.pico.spatial.core.ecs.particle.ParticleColorMode
import com.pico.spatial.core.ecs.particle.ParticleColorVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleEmissionLocation
import com.pico.spatial.core.ecs.particle.ParticleEmitterShape
import com.pico.spatial.core.ecs.particle.ParticleEmitterShapeType
import com.pico.spatial.core.ecs.particle.ParticleFloatVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleMaterialType
import com.pico.spatial.core.ecs.particle.ParticleSimulation
import com.pico.spatial.core.ecs.particle.ParticleSpace
import com.pico.spatial.core.ecs.particle.ParticleVaryingPropertyType
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SCENE_TAG = "MazeStage"
/** Brightness of the warm key light for the PBR layers and props. */
private const val KEY_LIGHT_INTENSITY = 2.2f

private const val FORECOURT_WALL_HEIGHT = 2.4f
private const val FORECOURT_WALL_THICKNESS = 0.22f
private const val FLOOR_TILE_CENTER_Y = -0.06f
private const val FLOOR_TILE_THICKNESS = 0.08f

internal enum class MazeLayerTheme(
    val label: String,
    val wallAsset: String,
    val floorAsset: String,
    val plateAsset: String,
    val skyAsset: String,
    val ground: Color4,
    val ceiling: Color4,
    val entranceFrame: Color4,
    val wallAccentAsset: String? = null,
    val entranceGuide: Color4,
    val entranceGuideEdge: Color4,
    /** Albedo lift for wall tiles on the PBR path. */
    val surfaceLift: Float = 1.0f,
    /** Albedo lift for floor tiles on the PBR path. */
    val floorLift: Float = 1.0f,
    /** Roughness for textured tiles; low values give pearl panels sheen. */
    val surfaceRoughness: Float = 0.9f,
    /** False renders textured tiles unlit: direct texture output. */
    val litTiles: Boolean = true,
) {
    NOW(
        "青藤青石",
        "textures/now_ancient_wall.png",
        "textures/now_stone_floor.png",
        "textures/now_plate.png",
        "textures/celadon_memory_sky.png",
        Color4(0.31f, 0.36f, 0.34f, 1f),
        Color4(0.35f, 0.41f, 0.39f, 1f),
        Color4(0.46f, 0.68f, 0.60f, 1f),
        "textures/now_ivy_wall.png",
        entranceGuide = Color4(0.12f, 0.49f, 0.43f, 1f),
        entranceGuideEdge = Color4(0.68f, 0.46f, 0.21f, 1f),
        surfaceLift = 1.85f,
        surfaceRoughness = 0.85f,
    ),
    FUTURE(
        "珍珠白金",
        "textures/future_inlaid_wall.png",
        "textures/future_inlaid_floor.png",
        "textures/future_plate.png",
        "textures/future_violet_sky.png",
        Color4(0.44f, 0.46f, 0.56f, 1f),
        Color4(0.51f, 0.52f, 0.61f, 1f),
        Color4(0.65f, 0.57f, 0.79f, 1f),
        entranceGuide = Color4(0.40f, 0.32f, 0.64f, 1f),
        entranceGuideEdge = Color4(0.89f, 0.64f, 0.27f, 1f),
        floorLift = 1.18f,
        surfaceRoughness = 0.55f,
        litTiles = false,
    );

    companion object {
        fun forLayer(layer: MazeLayer): MazeLayerTheme = when (layer) {
            MazeLayer.NOW -> NOW
            MazeLayer.FUTURE -> FUTURE
        }
    }
}

/**
 * Visual scale presets for the same logical maze. The grid, collision and
 * trigger positions stay unchanged; only the vertical presentation changes.
 * This makes height experiments safe to compare without changing solvability.
 */
enum class MazeHeightProfile(
    val label: String,
    val wallHeight: Float,
) {
    BASELINE("标准墙 3.2 m", 3.2f),
    MONUMENTAL("宏伟墙 4.6 m", 4.6f),
    PERIMETER("高墙实验 6.0 m", 6.0f),
    ;

    val wallCenterY: Float get() = wallHeight / 2f
    val gateOpenCenterY: Float get() = wallHeight + 1.3f
    val ceilingHeight: Float get() = wallHeight + 0.08f

    companion object {
        /** First visual pass: test a clearly monumental but still readable maze. */
        val DEFAULT: MazeHeightProfile = MONUMENTAL
    }
}

/** Scene-lifetime immutable resources shared by NOW/FUTURE visual rebuilds. */
private class MazeSceneResources {
    private val textures = mutableMapOf<String, TextureResource>()

    private val boxes = mutableMapOf<Vector3, MeshResource>()
    private val finishes = mutableMapOf<Pair<Color4, TextureResource?>, UnlitMaterial>()
    private val surfaces = mutableMapOf<MazeLayerTheme, MazeSurfaceResources>()

    fun surfaces(theme: MazeLayerTheme) = surfaces.getOrPut(theme) { MazeSurfaceResources(theme) }

    fun addBox(
        parent: Entity, name: String, size: Vector3, position: Vector3, color: Color4,
        texture: TextureResource? = null,
    ): Entity {
        val mesh = boxes.getOrPut(size) { MeshResource.createBox(size).also { it.toGlobal() } }
        val material = finishes.getOrPut(color to texture) {
            UnlitMaterial.create().apply {
                setBaseColor(color)
                texture?.let { setBaseColorTexture(it) }
                toGlobal()
            }
        }
        return attachBox(parent, name, position, mesh, material)
    }

    fun get(asset: String): TextureResource {
        textures[asset]?.let { return it }
        val started = SystemClock.elapsedRealtime()
        // Materials may release local resources when a layer is destroyed.
        val texture = TextureResource.load(asset).also { it.toGlobal() }
        textures[asset] = texture
        Log.i(SCENE_TAG, "texture_cache_miss asset=$asset load_ms=${SystemClock.elapsedRealtime() - started}")
        return texture
    }

    suspend fun prewarm(assets: Collection<String>) {
        assets.distinct().forEach { asset ->
            get(asset)
            delay(16L)
        }
    }

    fun close() {
        surfaces.values.forEach { it.close() }
        surfaces.clear()
        finishes.values.forEach { it.close() }
        finishes.clear()
        boxes.values.forEach { it.close() }
        boxes.clear()
        textures.values.forEach { it.close() }
        textures.clear()
    }
}

/** A pair of chasing lights shares one distance coordinate across both legs of the inlay. */
internal class EntranceGuide(entrance: MazeEntrance, theme: MazeLayerTheme,
    box: (Entity, String, Vector3, Vector3, Color4, TextureResource?) -> Entity,
) {
    val root = Entity().apply { setName("entrance_guide") }
    private val spawn = entrance.spawn
    private val door = entrance.doorway
    private val bend = abs(door.x - spawn.x)
    private val length = bend + abs(door.z - spawn.z)
    private val paving = FLOOR_TILE_CENTER_Y + FLOOR_TILE_THICKNESS / 2f
    private val streaks = mutableListOf<Streak>()

    private class Streak(
        val entity: Entity, val transform: TransformComponent, val horizontal: Boolean, val offset: Float,
        val span: Float, val width: Float,
    )

    init {
        val future = theme == MazeLayerTheme.FUTURE
        val bright = if (future) Color4(0.86f, 0.74f, 1f, 1f) else Color4(0.39f, 1f, 0.83f, 1f)
        val fade = if (future) Color4(0.64f, 0.49f, 0.94f, 1f) else Color4(0.19f, 0.77f, 0.65f, 1f)
        for (horizontal in listOf(true, false)) {
            val run = if (horizontal) bend else length - bend
            if (run < 0.001f) continue
            val centerX = if (horizontal) (spawn.x + door.x) / 2f else door.x
            val centerZ = if (horizontal) spawn.z else (spawn.z + door.z) / 2f
            val name = if (horizontal) "guide_cross" else "guide_forward"
            fun rail(label: String, width: Float, height: Float, color: Color4) {
                // Cover the outside of the bend with the cross rail. Start the other rail
                // at its inner edge so the two top faces never overlap.
                val join = if (bend > 0.06f && length - bend > 0.06f) width / 2f else 0f
                val size = if (horizontal) Vector3(run + join, height, width) else Vector3(width, height, run - join)
                val x = if (horizontal) centerX + kotlin.math.sign(door.x - spawn.x) * join / 2f else centerX
                val z = if (horizontal) centerZ else centerZ + kotlin.math.sign(door.z - spawn.z) * join / 2f
                box(root, name + label, size, Vector3(x, paving, z), color, null)
            }
            rail("_rim", 0.115f, 0.008f, theme.entranceGuideEdge)
            rail("_channel", 0.088f, 0.014f, theme.entranceGuide)
            fun streak(offset: Float, span: Float, width: Float, color: Color4) {
                val model = box(root, name + streaks.size, Vector3(1f, 0.004f, 1f), Vector3.ZERO, color, null)
                val transform = requireNotNull(model.components[TransformComponent::class.java])
                streaks.add(Streak(model, transform, horizontal, offset, span, width))
            }
            repeat(2) { index ->
                val start = index * (length + 1f) / 2f
                streak(start, 0.18f, 0.084f, Color4.WHITE)
                streak(start + 0.18f, 0.34f, 0.057f, bright)
                streak(start + 0.52f, 0.48f, 0.031f, fade)
            }
        }
    }

    fun update(seconds: Float) {
        val cycle = length + 1f
        val distance = cycle * (1f + (seconds % 4f) / 4f)
        for (part in streaks) {
            val head = (distance - part.offset) % cycle
            val start = if (part.horizontal) 0f else bend
            val end = if (part.horizontal) bend else length
            val from = maxOf(start, head - part.span)
            val to = minOf(end, head)
            if (to <= from) {
                if (part.entity.enabled) part.entity.enabled = false
                continue
            }
            if (!part.entity.enabled) part.entity.enabled = true
            val middle = (from + to) * 0.5f
            val y = paving + 0.011f
            if (part.horizontal) {
                part.transform.position = Vector3(spawn.x + (door.x - spawn.x) * middle / bend, y, spawn.z)
                part.transform.scaleVector = Vector3(to - from, 1f, part.width)
            } else {
                val z = spawn.z + (door.z - spawn.z) * (middle - bend) / (length - bend)
                part.transform.position = Vector3(door.x, y, z)
                part.transform.scaleVector = Vector3(part.width, 1f, to - from)
            }
        }
    }
}

/** Draws the same cell passages and wall runs used by MazeGeometry collision. */
private class MazeLayerScene private constructor(
    val root: Entity,
    /** The authored content root beneath the layer's Z-offset wrapper. */
    private val contentRoot: Entity,
    val geometry: MazeWorldGeometry,
    private val layer: MazeLayer,
    private val heightProfile: MazeHeightProfile,
    private val authoredOffsetZ: Float,
    private val frame: Entity,
    private val g1: Entity,
    private val w2Left: Entity,
    private val w2Right: Entity,
    private val g3: Entity,
    private val key: Entity,
    private val leftHint: Entity,
    private val rightHint: Entity,
    private val exitMarker: Entity,
    private val routeMarkers: MutableMap<String, Entity>,
    private val dynamicWalls: MutableMap<String, Entity>,
    private val crossLayerHintMarkers: MutableMap<String, CrossLayerHintMarker>,
    private val deferredWalls: Boolean,
    private var deferredWallsReady: Boolean,
    private val assets: MazeSceneResources,
) {
    private val theme = MazeLayerTheme.forLayer(layer)
    private val starMarkers = mutableMapOf<String, Entity>()
    private val starGlows = mutableMapOf<String, Entity>()
    private val starDusts = mutableMapOf<String, Entity>()
    private val trailMarkers = mutableMapOf<MazeCell, Entity>()
    private var bearingPanel: Entity? = null
    private var glowClock = 0f

    fun showTrail(visited: Set<MazeCell>) {
        if (visited.isEmpty()) {
            trailMarkers.values.forEach { it.enabled = false }
            return
        }
        for (cell in visited) {
            val marker = trailMarkers.getOrPut(cell) {
                val tile = assets.addBox(contentRoot, "trail_${cell.col}_${cell.row}", Vector3(0.22f, 0.008f, 0.22f),
                    Vector3(cell.center.x, -0.008f, cell.center.z), Color4(0.51f, 0.93f, 0.82f, 1f))
                tile.components[TransformComponent::class.java]?.setQuaternion(
                    Quat(Vector3(0f, 1f, 0f), (Math.PI / 4).toFloat()),
                )
                tile
            }
            marker.enabled = true
        }
    }

    fun setCollectedStars(collected: Set<String>) {
        for (cell in geometry.layout.stars) {
            val id = MazeLogicalCells.cellKey(cell)
            if (id in collected && id !in starMarkers) continue
            val marker = starMarkers.getOrPut(id) {
                val anchor = Entity().apply { setName("star_$id") }
                contentRoot.addChild(anchor)
                val origin = Vector3(0f, 0f, 0f)
                val violet = Color4(0.58f, 0.14f, 1f, 1f)
                val glint = Color4(0.96f, 0.78f, 1f, 1f)
                val crystal = assets.addBox(anchor, "crystal", Vector3(0.22f, 0.22f, 0.22f), origin, violet)
                crystal.components[TransformComponent::class.java]?.setQuaternion(
                    Quat(Vector3(0f, 0f, 1f), (Math.PI / 4).toFloat()),
                )
                assets.addBox(anchor, "star_vertical", Vector3(0.045f, 0.51f, 0.045f), origin, glint)
                assets.addBox(anchor, "star_horizontal", Vector3(0.43f, 0.045f, 0.045f), origin, glint)
                assets.addBox(anchor, "star_depth", Vector3(0.045f, 0.045f, 0.43f), origin, glint)
                val position = MazeTriggerProps.starPosition(geometry, cell)
                starGlows[id] = addStarGlow(contentRoot, id, position)
                addStarDust(contentRoot, id, position)?.let { starDusts[id] = it }
                anchor.components[TransformComponent::class.java]?.position = position
                anchor
            }
            val shown = id !in collected
            marker.enabled = shown
            starGlows[id]?.enabled = shown
            starDusts[id]?.enabled = shown
        }
    }

    /** Animate the star glow and spin, called once per tracking sample. */
    fun animateGlow(deltaSeconds: Float) {
        glowClock += deltaSeconds
        if (starGlows.isEmpty()) return
        val pulse = 0.82f + 0.28f * sin(glowClock * 2.2f).toFloat()
        val spin = glowClock * 0.6f
        for (glow in starGlows.values) {
            if (!glow.enabled) continue
            glow.components[TransformComponent::class.java]?.apply {
                setQuaternion(Quat(Vector3(0f, 1f, 0f), spin))
                scaleVector = Vector3(pulse, pulse, pulse)
            }
        }
    }

    fun setBearingOpen(open: Boolean) {
        val key = geometry.layout.bearingPassageKey ?: return
        if (!open && bearingPanel == null) {
            val passage = geometry.passageByKey(key)
            val centre = geometry.passageCenter(passage)
            val panel = assets.addBox(contentRoot, "bearing_panel_$key", Vector3(2f, heightProfile.wallHeight, 0.16f),
                Vector3(centre.x, heightProfile.wallCenterY, centre.z), Color4(0.42f, 0.44f, 0.42f, 1f))
            if (!geometry.passageAlongX(passage)) {
                panel.components[TransformComponent::class.java]?.setQuaternion(SIDE_WALL_ROTATION)
            }
            val hub = assets.addBox(panel, "bearing_hub", Vector3(0.34f, 0.34f, 0.22f),
                Vector3(0f, 1.25f - heightProfile.wallCenterY, 0f), Color4(0.86f, 0.7f, 0.32f, 1f))
            for (side in listOf(-1, 1)) {
                assets.addBox(hub, "bearing_handle_$side", Vector3(0.5f, 0.08f, 0.1f), Vector3(0f, 0f, side * 0.16f),
                    Color4(0.95f, 0.8f, 0.4f, 1f))
            }
            bearingPanel = panel
        }
        bearingPanel?.enabled = !open
    }

    var worldYaw: Quat? = null
        private set

    fun showEntrance(models: MazeEntranceModels) {
        models.attach(layer, contentRoot, geometry.entrance, heightProfile, frame)
    }

    /** Restore marker visibility before replacing the first visible marker of each type. */
    fun showTriggerProps(
        props: MazeTriggerProps,
        state: MazeState,
        collected: Set<String>,
        links: Set<String>,
        hints: Set<String>,
    ) {
        applyState(state)
        setCollectedStars(collected)
        setCrossLayerState(links, hints)
        val star = geometry.layout.stars.firstOrNull { MazeLogicalCells.cellKey(it) !in collected }
        val stele = crossLayerHintMarkers.values.firstOrNull { it.shown(links, hints, layer) }
        props.attach(
            parent = contentRoot,
            geometry = geometry,
            key = key.takeIf { state == MazeState.T1 },
            exit = exitMarker.takeIf { state == MazeState.T4 },
            star = star?.let { it to starMarkers.getValue(MazeLogicalCells.cellKey(it)) },
            stele = stele?.let { it.cell to it.marker },
        )
    }

    /** Keep the user's current gaze fixed while turning the maze's local -Z toward it. */
    fun alignToHeadset(headsetRotation: Quat) {
        if (worldYaw != null) return
        val forward = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        if (hypot(forward.x, forward.z) < 0.1f) return
        val yaw = atan2(-forward.x, -forward.z)
        setHeading(Quat(Vector3(0f, 1f, 0f), yaw))
    }

    fun setHeading(rotation: Quat) {
        root.components[TransformComponent::class.java]?.setQuaternion(rotation)
        worldYaw = rotation
    }

    fun worldVectorToMaze(dx: Float, dz: Float): MazePoint {
        val local = worldYaw?.conjugate()?.rotateVector(Vector3(dx, 0f, dz))
            ?: Vector3(dx, 0f, dz)
        return MazePoint(local.x, local.z)
    }

    fun placeForPlayer(physicalX: Float, physicalZ: Float, virtual: MazePoint) {
        val rotated = worldYaw?.rotateVector(Vector3(virtual.x, 0f, virtual.z))
            ?: Vector3(virtual.x, 0f, virtual.z)
        val authoredOffset = worldYaw?.rotateVector(Vector3(0f, 0f, authoredOffsetZ))
            ?: Vector3(0f, 0f, authoredOffsetZ)
        root.components[TransformComponent::class.java]?.position =
            Vector3(physicalX - rotated.x - authoredOffset.x, 0f,
                physicalZ - rotated.z - authoredOffset.z)
    }

    fun setGates(g1Open: Float, leftOpen: Float, rightOpen: Float, g3Open: Float) {
        moveGate(g1, MazeEdge.S_H, g1Open)
        moveGate(w2Left, MazeEdge.H_A, leftOpen)
        moveGate(w2Right, MazeEdge.H_C, rightOpen)
        moveGate(g3, MazeEdge.C_E, g3Open)
    }

    /** A soft light above the exit device so the finale reads as a destination. */
    private var exitLight: Entity? = null

    private fun syncExitLight(visible: Boolean) {
        if (visible && exitLight == null) {
            val exitCenter = geometry.triggerCenters.getValue(MazeTrigger.EXIT)
            val anchor = Entity().apply { setName("exit_light") }
            anchor.components[TransformComponent::class.java]?.position =
                Vector3(exitCenter.x, 1.5f, exitCenter.z)
            val mesh = MeshResource.createSphere(0.05f)
            val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(0.4f, 0.95f, 0.8f, 1f))
                setOpacity(0.7f)
                setDepthWrite(false)
            }
            val core = try {
                attachBox(anchor, "exit_light_core", Vector3(0f, 0f, 0f), mesh, material)
            } finally {
                mesh.close()
                material.close()
            }
            core.components.set(PointLightComponent(
                Color4(0.42f, 1f, 0.82f, 1f), 2.4f, 6.5f,
            ))
            contentRoot.addChild(anchor)
            exitLight = anchor
            Log.i(SCENE_TAG, "exit_light_placed")
        }
        exitLight?.enabled = visible
    }

    fun applyState(state: MazeState) {
        syncExitLight(state == MazeState.T4)
        key.enabled = state == MazeState.T1
        leftHint.enabled = state == MazeState.T1 || state == MazeState.T2
        rightHint.enabled = state == MazeState.T3 || state == MazeState.T4
        exitMarker.enabled = state == MazeState.T4
    }

    /** Reveal the route the player actually walked after reaching the exit. */
    fun showCompletedRoute(route: List<String>) {
        if (route.isEmpty()) return
        showTrail(emptySet())
        ensureRouteMarkers()
        val visible = route.mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
        routeMarkers.forEach { (cellId, marker) -> marker.enabled = cellId in visible }
    }

    fun syncPassageWalls() {
        val closed = geometry.closedPassageKeys
        closed.filterNot(dynamicWalls::containsKey).forEach { passageKey ->
            val wallTexture = assets.get(theme.wallAsset)
            val passage = geometry.passageByKey(passageKey)
            val center = geometry.passageCenter(passage)
            val size = if (geometry.passageAlongX(passage)) {
                Vector3(2f, heightProfile.wallHeight, 0.14f)
            } else {
                Vector3(0.14f, heightProfile.wallHeight, 2f)
            }
            val name = "closure_wall_${passageKey.replace(':', '_').replace('-', '_')}"
            val position = Vector3(center.x, heightProfile.wallCenterY, center.z)
            val openIn = geometry.layout.timePassages[passageKey]
            dynamicWalls[passageKey] = if (openIn == null) {
                addTexturedWall(assets, contentRoot, name, size, position, wallTexture, theme)
            } else {
                addTimeWall(assets, contentRoot, name, size, position, openIn, heightProfile, wallTexture, theme)
            }
        }
        dynamicWalls.forEach { (key, wall) -> wall.enabled = key in closed }
    }

    fun setCrossLayerState(
        linkStates: Set<String>,
        discoveredHints: Set<String>,
    ) {
        if (layer == MazeLayer.FUTURE &&
            (linkStates.isNotEmpty() || discoveredHints.isNotEmpty())
        ) {
            ensureCrossLayerHintMarkers()
        }
        crossLayerHintMarkers.values.forEach { marker ->
            marker.marker.enabled = marker.shown(linkStates, discoveredHints, layer)
        }
    }

    private fun ensureRouteMarkers() {
        if (routeMarkers.isNotEmpty()) return
        geometry.cells.forEach { cell ->
            val cellId = "${cell.col},${cell.row}"
            routeMarkers[cellId] = assets.addBox(
                contentRoot,
                "route_mark_${cell.col}_${cell.row}",
                Vector3(0.42f, 0.018f, 0.42f),
                Vector3(cell.center.x, 0.012f, cell.center.z),
                Color4(0.18f, 0.7f, 0.75f, 1f),
            ).apply { enabled = false }
        }
    }

    private fun ensureCrossLayerHintMarkers() {
        if (crossLayerHintMarkers.isNotEmpty()) return
        MazeCrossLayerPlan.links(geometry.layout).forEach { link ->
            val cell = geometry.layout.safeCells[link.targetNode]
            val center = cell?.center ?: return@forEach
            val marker = assets.addBox(
                contentRoot,
                "cross_layer_hint_${link.id}",
                Vector3(0.58f, 0.035f, 0.58f),
                Vector3(center.x, 0.045f, center.z),
                Color4(0.58f, 0.42f, 1f, 1f),
            ).apply { enabled = false }
            crossLayerHintMarkers[link.id] = CrossLayerHintMarker(
                marker = marker,
                linkId = link.id,
                cell = cell,
                hintId = link.hintId,
            )
        }
    }

    /** Build deferred surfaces and wall runs synchronously for restore/startup fallbacks. */
    fun populateDeferredWallsBlocking() {
        if (!deferredWalls || deferredWallsReady) return
        addLayerSurfaces(contentRoot, geometry, heightProfile, theme, assets)
        deferredWallsReady = true
    }

    fun startScan(origin: MazePoint): MazeScanTransition {
        contentRoot.enabled = false
        val scan = MazeScanTransition(root, authoredOffsetZ, origin, layer)
        for (child in contentRoot.getChildren()) {
            if (child.getName() == "environment_ground") continue
            val transform = child.components[TransformComponent::class.java] ?: continue
            val position = transform.position
            if (contentRoot.removeChild(child)) {
                scan.solidParent(scan.bandForBounds(MazePoint(position.x, position.z), 0f, 0f)).addChild(child)
                transform.position = position
            }
        }
        return scan
    }

    fun revealCoreEntities() {
        contentRoot.enabled = true
    }

    /** Build the actual surface tiles in the same near-to-far order as the ripple. */
    suspend fun populateDeferredWallsBatched(scan: MazeScanTransition) {
        if (!deferredWalls || deferredWallsReady) return
        val buildStarted = SystemClock.elapsedRealtime()
        val tiles = mutableMapOf<Int, MutableList<MazeSurfaceTile>>()
        forLayerSurface(geometry, heightProfile, theme, assets) { tile ->
            val band = scan.bandForBounds(MazePoint(tile.position.x, tile.position.z), tile.size.x, tile.size.z)
            tiles.getOrPut(band) { mutableListOf() }.add(tile)
        }
        val lastBand = maxOf(scan.lastSolidBand, tiles.keys.maxOrNull() ?: 0)
        assets.surfaces(theme).let { resources ->
            for (band in 0..lastBand) {
                val batch = tiles[band]
                if (!batch.isNullOrEmpty()) {
                    val parent = scan.solidParent(band)
                    val groups = resources.groupTiles(batch)
                    groups.forEachIndexed { index, group ->
                        resources.attachGroup(parent, group)
                        if ((index + 1) % 4 == 0 && index + 1 < groups.size) delay(1L)
                    }
                    val trimModels = resources.attachWallTrim(parent, batch)
                    Log.i(SCENE_TAG, "layer_visual_batch layer=$layer ripple_band=$band tiles=${batch.size} " +
                        "models=${groups.size + trimModels} elapsed_ms=${SystemClock.elapsedRealtime() - buildStarted}")
                }
                scan.markBuilt(band)
                delay(1L)
            }
            deferredWallsReady = true
        }
    }

    private fun moveGate(entity: Entity, edge: MazeEdge, open: Float) {
        val center = geometry.passageCenter(geometry.gatePassage(edge))
        entity.components[TransformComponent::class.java]?.position =
            Vector3(center.x,
                heightProfile.wallCenterY +
                    (heightProfile.gateOpenCenterY - heightProfile.wallCenterY) * open.coerceIn(0f, 1f),
                center.z)
        entity.enabled = open < 1f
    }

    companion object {
        fun create(
            geometry: MazeWorldGeometry,
            layer: MazeLayer,
            heightProfile: MazeHeightProfile,
            deferWalls: Boolean = false,
            assets: MazeSceneResources,
        ): MazeLayerScene {
            val root = Entity().apply { setName("maze_root") }
            val theme = MazeLayerTheme.forLayer(layer)
            // Keep a readable ground plane under the generated cells and the
            // forecourt. The per-cell floor tiles remain on top of it; this
            // fallback prevents unoccupied gaps from reading as a black void
            // when a texture or camera angle leaves the tile grid.
            assets.addBox(
                root,
                "environment_ground",
                Vector3(40f, 0.04f, 40f),
                Vector3(0f, -0.12f, 0f),
                theme.ground,
            )
            val gold = Color4(0.95f, 0.67f, 0.13f, 1f)
            val green = Color4(0.18f, 0.85f, 0.68f, 1f)
            val cyan = Color4(0.18f, 0.7f, 0.75f, 1f)

            val wallTexture = assets.get(theme.wallAsset)
            if (!deferWalls) {
                addLayerSurfaces(root, geometry, heightProfile, theme, assets)
            }
            val doorway = geometry.entrance.doorway
            val frame = Entity().apply {
                setName("entrance_frame")
                components[TransformComponent::class.java]?.position = Vector3(doorway.x, 0f, doorway.z)
            }
            root.addChild(frame)
            addEntranceFrame(assets, frame, heightProfile, theme)

            fun gate(edge: MazeEdge, name: String, color: Color4, textured: Boolean = false): Entity {
                val passage = geometry.gatePassage(edge)
                val center = geometry.passageCenter(passage)
                val size = if (geometry.passageAlongX(passage)) Vector3(2f, heightProfile.wallHeight, 0.14f)
                           else Vector3(0.14f, heightProfile.wallHeight, 2f)
                val position = Vector3(center.x, heightProfile.wallCenterY, center.z)
                return if (textured) addTexturedWall(assets, root, name, size, position, wallTexture, theme)
                    else assets.addBox(root, name, size, position, color)
            }

            val g1 = gate(MazeEdge.S_H, "gate_g1", gold)
            val left = gate(MazeEdge.H_A, "wall_w2_left", Color4.WHITE, true)
            val right = gate(MazeEdge.H_C, "wall_w2_right", Color4.WHITE, true)
            val g3 = gate(MazeEdge.C_E, "gate_g3", gold)

            fun marker(name: String, trigger: MazeTrigger, size: Vector3, y: Float, color: Color4): Entity {
                val center = geometry.triggerCenters.getValue(trigger)
                return assets.addBox(root, name, size, Vector3(center.x, y, center.z), color)
            }
            val plateTexture = assets.get(theme.plateAsset)
            for (trigger in listOf(MazeTrigger.P1, MazeTrigger.P2, MazeTrigger.P3)) {
                val center = geometry.triggerCenters.getValue(trigger)
                assets.addBox(root, "plate_${trigger.name.lowercase()}", Vector3(0.9f, 0.025f, 0.7f),
                    Vector3(center.x, 0.005f, center.z), Color4.WHITE, plateTexture)
            }
            val key = marker("memory_key", MazeTrigger.K, Vector3(0.28f, 0.28f, 0.28f), 1.2f, cyan)
            val exitMarker = marker("exit_marker", MazeTrigger.EXIT, Vector3(0.9f, 0.025f, 0.55f), 0.005f, green)
            /**
             * Move a marker onto the wall behind its cell. The wall plane sits
             * 0.94 m from the cell centre, so the marker is pulled half its own
             * width back towards the centre and the middle stays walkable.
             */
            fun wallFacing(entity: Entity, trigger: MazeTrigger, y: Float) {
                val cell = geometry.layout.triggerCells.getValue(trigger)
                val direction = MazeDirection.entries
                    .firstOrNull { geometry.solidEdge(cell, it) } ?: return
                val reach = 0.94f - if (trigger == MazeTrigger.K) 0.14f else 0.28f
                val offset = direction
                entity.components[TransformComponent::class.java]?.position = Vector3(
                    cell.center.x + offset.dx * reach, y, cell.center.z + offset.dz * reach,
                )
            }
            // Park both markers against the wall the player walks in from so
            // the middle of the dead-end cell stays clear for the prop.
            wallFacing(key, MazeTrigger.K, 1.2f)
            wallFacing(exitMarker, MazeTrigger.EXIT, 0.005f)
            val routeMarkers = mutableMapOf<String, Entity>()

            val leftCenter = geometry.passageCenter(geometry.gatePassage(MazeEdge.H_A))
            val rightCenter = geometry.passageCenter(geometry.gatePassage(MazeEdge.H_C))
            val leftHint = assets.addBox(root, "hint_left", Vector3(0.8f, 0.018f, 0.08f),
                Vector3(leftCenter.x, 0.008f, leftCenter.z), gold)
            val rightHint = assets.addBox(root, "hint_right", Vector3(0.8f, 0.018f, 0.08f),
                Vector3(rightCenter.x, 0.008f, rightCenter.z), gold)

            val dynamicWalls = mutableMapOf<String, Entity>()
            val crossLayerHintMarkers = mutableMapOf<String, CrossLayerHintMarker>()

            val authoredOffsetZ = if (layer == MazeLayer.NOW) 0f else -900f
            val layerRoot = Entity().apply { setName("maze_layer_${layer.name.lowercase()}") }
            root.components[TransformComponent::class.java]?.position =
                Vector3(0f, 0f, authoredOffsetZ)
            layerRoot.addChild(root)
            return MazeLayerScene(
                layerRoot, root, geometry, layer, heightProfile, authoredOffsetZ, frame, g1, left, right, g3, key,
                leftHint, rightHint, exitMarker, routeMarkers, dynamicWalls,
                crossLayerHintMarkers, deferWalls, !deferWalls, assets,
            )
        }
    }
}

/** Owns the authoring-separated NOW/FUTURE chunks and activates one near the player. */
class MazeScene private constructor(
    val root: Entity,
    private val layers: MutableMap<MazeLayer, MazeLayerScene>,
    private val layerFactories: Map<MazeLayer, () -> MazeLayerScene>,
    private val assets: MazeSceneResources,
    private val skies: MutableMap<MazeLayer, Entity>,
    private var active: MazeLayer,
) {
    private var gates = floatArrayOf(0f, 1f, 0f, 0f)
    private var state = MazeState.T0
    private var linkStates: Set<String> = emptySet()
    private var discoveredHints: Set<String> = emptySet()
    private val entranceModels = MazeEntranceModels { layer, entrance ->
        EntranceGuide(entrance, MazeLayerTheme.forLayer(layer), assets::addBox)
    }
    private val triggerProps = MazeTriggerProps()
    private var disposed = false
    private var collectedStars: Set<String> = emptySet()
    private var trail: Set<MazeCell> = emptySet()
    private var bearingOpen = false
    private var keyLight: Entity? = null

    private fun refreshProps() {
        activeScene().showTriggerProps(triggerProps, state, collectedStars, linkStates, discoveredHints)
    }

    /**
     * One warm key light so the PBR surfaces have a direction and cast soft
     * shadows. The beam aims from above and the entrance side down into the
     * maze, so vertical wall faces catch light instead of falling into black.
     */
    private fun ensureKeyLight() {
        if (disposed || keyLight != null) return
        val from = Vector3(2f, 7f, 5.5f)
        val target = Vector3(-0.5f, 1.2f, -1.5f)
        val beam = target - from
        val entity = Entity().apply { setName("maze_key_light") }
        entity.components[TransformComponent::class.java]?.apply {
            position = from
            // Rotate local -Z onto the full beam, including its downward component.
            val axis = Vector3(beam.y, -beam.x, 0f).normalize()
            setQuaternion(Quat(axis, atan2(hypot(beam.x, beam.y), -beam.z)))
        }
        entity.components.set(DirectionalLightComponent(
            Color4(1f, 0.96f, 0.88f, 1f), KEY_LIGHT_INTENSITY, true,
        ))
        root.addChild(entity)
        keyLight = entity
        Log.i(SCENE_TAG, "key_light_placed")
    }

    fun setTrail(next: Set<MazeCell>) {
        trail = next
        activeScene().showTrail(trail)
    }

    fun markJunction(cell: MazeCell) {
        if (cell in trail) return
        trail = trail + cell
        activeScene().showTrail(setOf(cell))
    }

    private var mist: Entity? = null
    private var mistTransform: TransformComponent? = null
    private var palmMarker: PalmMarker? = null
    private var palmTarget: MazeLayer? = null

    /** Hand joints are in tracking space, outside the moving layer roots. */
    internal fun showPalm(center: Vector3?, target: MazeLayer? = null, scale: Float = 1f) {
        if (disposed) return
        if (center == null) {
            palmMarker?.root?.enabled = false
            return
        }
        if (palmMarker == null || palmTarget != target) {
            palmMarker?.root?.destroy(true)
            palmMarker = createPalmMarker(root, target)
            palmTarget = target
        }
        requireNotNull(palmMarker).show(center, scale, SystemClock.elapsedRealtime())
    }

    fun setCollectedStars(next: Set<String>) {
        collectedStars = next.toSet()
        refreshProps()
    }

    fun setMist(enabled: Boolean) {
        if (disposed) return
        ensureKeyLight()
        if (enabled && mist == null) {
            val anchor = Entity().apply { setName("distance_mist") }
            try {
                val material = UnlitMaterial.create(BlendingMode.TRANSPARENT)
                try {
                    material.setBaseColor(Color4(0.64f, 0.78f, 0.85f, 1f))
                    material.setOpacity(0.045f)
                    material.setCullingMode(MaterialCullingMode.FRONT)
                    material.setDepthTest(true)
                    material.setDepthWrite(false)
                    for (radius in floatArrayOf(4.5f, 8f)) {
                        val mesh = MeshResource.createSphere(radius)
                        try {
                            attachBox(anchor, "mist_$radius", Vector3(0f, 1.45f, 0f), mesh, material)
                        } finally {
                            mesh.close()
                        }
                    }
                } finally {
                    material.close()
                }
                root.addChild(anchor)
                mist = anchor
            } catch (failure: RuntimeException) {
                anchor.destroy(true)
                Log.w(SCENE_TAG, "distance_mist_unavailable", failure)
            }
        }
        mist?.enabled = enabled
        mistTransform = if (enabled) mist?.components?.get(TransformComponent::class.java) else null
    }

    /** Load the inactive layer's shared visual resources after the first frame.
     * TextureResource.load is synchronous on the SDK side, so each asset is
     * loaded separately with a coroutine yield between assets. This keeps
     * prewarming away from scene composition and makes it idempotent through
     * the scene-lifetime cache.
     */
    suspend fun prewarmInactiveTextures() {
        val target = active.toggled()
        val theme = MazeLayerTheme.forLayer(target)
        val started = SystemClock.elapsedRealtime()
        assets.prewarm(listOfNotNull(theme.skyAsset, theme.wallAsset, theme.floorAsset,
            theme.plateAsset, theme.wallAccentAsset))
        Log.i(SCENE_TAG, "texture_prewarm layer=$target elapsed_ms=${SystemClock.elapsedRealtime() - started}")
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        entranceModels.close()
        triggerProps.close()
        root.destroy(true)
        assets.close()
    }

    fun activeLayer(): MazeLayer = active

    fun setActiveLayer(layer: MazeLayer) {
        // Disabled ECS entities still retain their meshes, materials and
        // textures. Keep only one visual layer resident: the MazeSession owns
        // the logical NOW/FUTURE geometry and checkpoint state separately, so
        // rebuilding the inactive visual tree does not lose gameplay state.
        if (active != layer) {
            entranceModels.detach()
            triggerProps.detach()
            layers.remove(active)?.root?.destroy(true)
        }
        val buildStarted = SystemClock.elapsedRealtime()
        if (!layers.containsKey(layer)) {
            val created = requireNotNull(layerFactories[layer]?.invoke()) {
                "Maze layer $layer was not prepared"
            }
            created.populateDeferredWallsBlocking()
            layers[layer] = created
            root.addChild(created.root)
        }
        if (active != layer) showLayerSky(layer)
        active = layer
        layers.forEach { (candidate, scene) ->
            scene.root.enabled = candidate == layer
        }
        val scene = requireNotNull(layers[layer])
        scene.showEntrance(entranceModels)
        scene.setGates(gates[0], gates[1], gates[2], gates[3])
        scene.syncPassageWalls()
        scene.showTrail(trail)
        scene.setBearingOpen(bearingOpen)
        refreshProps()
        Log.i(SCENE_TAG, "layer_visual_ready layer=$layer build_ms=${SystemClock.elapsedRealtime() - buildStarted} resident_layers=${layers.size}")
    }

    /**
     * Activate a new layer while yielding between wall batches. The old layer
     * is still destroyed before the target shell is attached, so only one
     * visual tree remains resident throughout the transition.
     */
    suspend fun setActiveLayerBatched(
        layer: MazeLayer,
        player: MazePoint,
        headPosition: MazePoint?,
        headRotation: Quat?,
    ) {
        if (active == layer) return
        val buildStarted = SystemClock.elapsedRealtime()
        val heading = activeScene().worldYaw
        entranceModels.detach()
        triggerProps.detach()
        showLayerSky(layer)
        layers.remove(active)?.root?.destroy(true)
        val created = requireNotNull(layerFactories[layer]?.invoke()) {
            "Maze layer $layer was not prepared"
        }
        created.root.enabled = false
        layers[layer] = created
        active = layer
        if (heading != null) created.setHeading(heading) else headRotation?.let(created::alignToHeadset)
        headPosition?.let { created.placeForPlayer(it.x, it.z, player) }
        Log.i(SCENE_TAG, "layer_visual_shell_ready layer=$layer resident_layers=${layers.size}")
        created.setGates(gates[0], gates[1], gates[2], gates[3])
        created.applyState(state)
        created.syncPassageWalls()
        created.setCollectedStars(collectedStars)
        created.showTrail(trail)
        created.setCrossLayerState(linkStates, discoveredHints)
        created.setBearingOpen(bearingOpen)
        val scan = created.startScan(player)
        // Finish reparenting while detached so the renderer only receives the final hierarchy.
        root.addChild(created.root)
        switchAnchor = player
        created.root.enabled = true
        val scanStarted = SystemClock.elapsedRealtime()
        Log.i(SCENE_TAG, "layer_scan_started layer=$layer mode=ripple")
        try {
            coroutineScope {
                val wave = launch { scan.play() }
                created.populateDeferredWallsBatched(scan)
                Log.i(SCENE_TAG, "layer_scan_geometry_ready layer=$layer elapsed_ms=${SystemClock.elapsedRealtime() - buildStarted}")
                scan.finishBuilding()
                wave.join()
            }
        } finally {
            switchAnchor = null
        }
        created.revealCoreEntities()
        created.showEntrance(entranceModels)
        refreshProps()
        Log.i(SCENE_TAG, "layer_scan_finished layer=$layer elapsed_ms=${SystemClock.elapsedRealtime() - scanStarted}")
        Log.i(SCENE_TAG, "layer_visual_ready layer=$layer build_ms=${SystemClock.elapsedRealtime() - buildStarted} resident_layers=${layers.size}")
    }

    private var switchAnchor: MazePoint? = null

    internal fun followDuringSwitch(physical: MazePoint) {
        switchAnchor?.let { placeForPlayer(physical.x, physical.z, it) }
    }

    internal fun turn(degrees: Float, physical: MazePoint, player: MazePoint): Boolean {
        val scene = activeScene()
        val heading = scene.worldYaw ?: return false
        scene.setHeading(turnedHeading(heading, degrees))
        scene.placeForPlayer(physical.x, physical.z, player)
        return true
    }

    fun alignToHeadset(headsetRotation: Quat) = activeScene().alignToHeadset(headsetRotation)

    fun worldVectorToMaze(dx: Float, dz: Float): MazePoint = activeScene().worldVectorToMaze(dx, dz)

    fun placeForPlayer(physicalX: Float, physicalZ: Float, virtual: MazePoint) {
        activeScene().placeForPlayer(physicalX, physicalZ, virtual)
        mistTransform?.position = Vector3(physicalX, 0f, physicalZ)
    }

    internal fun heading(): Quat? = activeScene().worldYaw

    /** Rotate the active layer around the world origin, used by the shooting rig. */
    fun setHeading(rotation: Quat) {
        activeScene().setHeading(rotation)
    }

    private var glowClock = 0f

    /** Advance the star glow pulse once per frame. */
    fun tickGlow(deltaSeconds: Float) {
        glowClock += deltaSeconds
        if (glowClock < 0.05f) return
        entranceModels.tick(glowClock)
        activeScene().animateGlow(glowClock)
        glowClock = 0f
    }

    /** Collapse the bearing panel in every layer once the shortcut is shoved open. */
    fun setBearingOpen(open: Boolean) {
        bearingOpen = open
        activeScene().setBearingOpen(open)
    }

    fun setGates(g1Open: Float, leftOpen: Float, rightOpen: Float, g3Open: Float) {
        gates = floatArrayOf(g1Open, leftOpen, rightOpen, g3Open)
        layers.values.forEach { it.setGates(g1Open, leftOpen, rightOpen, g3Open) }
    }

    fun applyState(next: MazeState) {
        state = next
        refreshProps()
    }

    fun showCompletedRoute(route: List<String>) = activeScene().showCompletedRoute(route)

    fun syncPassageWalls() = layers.values.forEach { it.syncPassageWalls() }

    fun setCrossLayerState(
        nextLinks: Set<String>,
        nextHints: Set<String>,
    ) {
        linkStates = nextLinks.toSet()
        discoveredHints = nextHints.toSet()
        refreshProps()
    }

    suspend fun loadEntranceModels() = entranceModels.load()

    /** Props load after the entrance models so the first frame is not doubled. */
    suspend fun loadTriggerProps() {
        triggerProps.load()
        refreshProps()
    }

    fun animateEntrance(playing: Boolean) = entranceModels.setPlaying(playing)

    private fun activeScene(): MazeLayerScene = requireNotNull(layers[active])

    private fun showLayerSky(layer: MazeLayer) {
        val next = skies.getOrPut(layer) { addSkySphere(root, assets, MazeLayerTheme.forLayer(layer)) }
        skies.getValue(active).enabled = false
        next.enabled = true
    }

    companion object {
        fun create(
            geometry: MazeWorldGeometry,
            heightProfile: MazeHeightProfile = MazeHeightProfile.DEFAULT,
        ): MazeScene = create(geometry, geometry, heightProfile)

        fun create(
            nowGeometry: MazeWorldGeometry,
            futureGeometry: MazeWorldGeometry,
            heightProfile: MazeHeightProfile = MazeHeightProfile.DEFAULT,
            initialLayer: MazeLayer = MazeLayer.NOW,
        ): MazeScene {
            val root = Entity().apply { setName("maze_root") }
            val assets = MazeSceneResources()
            val sky = addSkySphere(root, assets, MazeLayerTheme.forLayer(initialLayer))
            val initialGeometry = if (initialLayer == MazeLayer.NOW) nowGeometry else futureGeometry
            val initialScene = MazeLayerScene.create(initialGeometry, initialLayer, heightProfile, assets = assets)
            root.addChild(initialScene.root)
            return MazeScene(
                root = root,
                layers = mutableMapOf(initialLayer to initialScene),
                layerFactories = mapOf(
                    MazeLayer.NOW to {
                        MazeLayerScene.create(nowGeometry, MazeLayer.NOW, heightProfile, deferWalls = true, assets = assets)
                    },
                    MazeLayer.FUTURE to {
                        MazeLayerScene.create(futureGeometry, MazeLayer.FUTURE, heightProfile, deferWalls = true, assets = assets)
                    },
                ),
                assets = assets,
                skies = mutableMapOf(initialLayer to sky),
                active = initialLayer,
            )
        }
    }
}

/**
 * The marker and its replacement stele share the same cell and visibility rule.
 */
private class CrossLayerHintMarker(
    val marker: Entity,
    val linkId: String,
    val cell: MazeCell,
    val hintId: String,
) {
    fun shown(linkStates: Set<String>, discoveredHints: Set<String>, layer: MazeLayer): Boolean =
        layer == MazeLayer.FUTURE && (linkId in linkStates || hintId in discoveredHints)
}

/** Project the sky onto a disc so the zenith and the last meridian share continuous UVs. */
private fun skyDomeMesh(theme: MazeLayerTheme): MeshResource {
    val radius = 30f
    val vDirection = if (theme == MazeLayerTheme.FUTURE) -1f else 1f
    val sides = 64
    val rows = 24
    val positions = mutableListOf(Vector3(0f, radius, 0f))
    val uv = mutableListOf(Vector2(0.5f, 0.5f))
    val triangles = mutableListOf<Int>()
    for (row in 1..rows) {
        val pitch = Math.PI * row / rows
        val ring = radius * sin(pitch).toFloat()
        val y = radius * cos(pitch).toFloat()
        val extent = 0.48f * minOf(1f, 2f * row / rows)
        val start = positions.size
        for (i in 0 until sides) {
            val angle = 2.0 * Math.PI * i / sides
            val x = cos(angle).toFloat()
            val z = sin(angle).toFloat()
            positions.add(Vector3(ring * x, y, ring * z))
            uv.add(Vector2(0.5f + extent * x, 0.5f + vDirection * extent * z))
            val a = start + i
            val b = start + (i + 1) % sides
            if (row == 1) triangles.addAll(listOf(0, a, b))
            else triangles.addAll(listOf(a - sides, a, b, a - sides, b, b - sides))
        }
    }
    return MeshResource.createWithMeshModel(
        name = "celestial_dome_${theme.name}",
        model = MeshModel(positions = positions, triangleIndices = triangles, uv0 = uv),
        bounds = BoundingBox(Vector3.ZERO, Vector3(radius, radius, radius)),
    )
}

/** A virtual sky that keeps the Full Stage readable while the safety system is idle. */
private fun addSkySphere(root: Entity, assets: MazeSceneResources, theme: MazeLayerTheme): Entity {
    val skyTexture = assets.get(theme.skyAsset)
    val mesh = skyDomeMesh(theme)
    val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        val skyTint = if (theme == MazeLayerTheme.FUTURE) Color4(1.24f, 1.12f, 1.45f, 1f)
            else Color4(1.65f, 1.74f, 1.58f, 1f)
        setBaseColor(skyTint)
        setBaseColorTexture(skyTexture)
        // Render both faces so the dome remains visible from inside across
        // emulator and headset renderer variants.
        setCullingMode(MaterialCullingMode.NONE)
    }
    return try {
        val dome = attachBox(root, "maze_sky_${theme.name.lowercase()}", Vector3(0f, 1.3f, 0f), mesh, material)
        if (theme == MazeLayerTheme.FUTURE) addRingedMoon(dome)
        dome
    } finally {
        material.close()
        mesh.close()
    }
}

/** The moon and its two rings share the sky's frame, outside the playable maze. */
private fun addRingedMoon(dome: Entity) {
    val moon = Entity().apply { setName("pearl_moon") }
    moon.components[TransformComponent::class.java]?.position = Vector3(-6.4f, 12.9f, -20f)
    dome.addChild(moon)
    val sphere = MeshResource.createSphere(1.65f)
    val pearl = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(Color4(2.6f, 2.05f, 3.1f, 1f))
        setRoughness(0.76f)
    }
    try {
        attachBox(moon, "lunar_disc", Vector3.ZERO, sphere, pearl)
    } finally {
        sphere.close()
        pearl.close()
    }
    val moonlight = Color4(0.94f, 0.72f, 1f, 1f)
    addLightSphere(moon, "lunar_light", 1.66f, moonlight, 0.38f)
    addLightSphere(moon, "lunar_haze", 1.82f, moonlight, 0.10f)
    val arcs = mutableListOf<MeshInstancesResource.Instance>()
    for (ring in 0..1) {
        val radius = 2.87f + ring * 0.32f
        val width = if (ring == 0) 0.095f else 0.035f
        for (i in 0 until 96) {
            val angle = 2.0 * Math.PI * i / 96
            val center = Vector3(radius * cos(angle).toFloat(), 0f, radius * sin(angle).toFloat())
            val rotation = EulerAngles(0f, -i * 3.75f - 90f, 0f)
            val size = Vector3(radius * 0.067f, width, width)
            arcs.add(MeshInstancesResource.Instance("arc_${ring}_$i", Transform(center, rotation, size)))
        }
    }
    val mesh = MeshResource.createBox(Vector3(1f, 1f, 1f))
    val gold = UnlitMaterial.create().apply { setBaseColor(Color4(1f, 0.91f, 0.68f, 1f)) }
    try {
        val tilt = Quat(Vector3(0f, 0f, 1f), 0.38f)
        val rings = attachBox(moon, "moon_rings", Vector3.ZERO, mesh, gold, tilt)
        requireNotNull(rings.components[ModelComponent::class.java]).meshInstances =
            MeshInstancesResource.create("lunar_arcs", arcs)
    } finally {
        mesh.close()
        gold.close()
    }
}

/** A small, stationary map assembled from the saved layout and ordered player route. */
class MazeResultScene private constructor(
    val root: Entity,
    private val routeMarkers: Map<String, Entity>,
    private val cursor: Entity,
    private val route: List<String?>,
    private val cellPositions: Map<String, Vector3>,
) {
    private var anchored = false

    fun anchorAt(headsetPosition: Vector3, headsetRotation: Quat) {
        if (anchored) return
        val forward = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        if (hypot(forward.x, forward.z) < 0.1f) return
        val yaw = Quat(Vector3(0f, 1f, 0f), atan2(-forward.x, -forward.z))
        val offset = yaw.rotateVector(Vector3(0f, 0f, -2.6f))
        root.components[TransformComponent::class.java]?.apply {
            setQuaternion(yaw)
            position = Vector3(headsetPosition.x + offset.x,
                headsetPosition.y - 0.1f, headsetPosition.z + offset.z)
        }
        anchored = true
    }

    fun showRouteStep(step: Int) {
        val index = step.coerceIn(0, route.lastIndex.coerceAtLeast(0))
        val visible = route.take(index + 1).toSet()
        routeMarkers.forEach { (cell, marker) -> marker.enabled = cell in visible }
        val current = route.getOrNull(index)?.let(cellPositions::get)
        cursor.enabled = current != null
        if (current != null) cursor.components[TransformComponent::class.java]?.position =
            Vector3(current.x, current.y, 0.08f)
    }

    companion object {
        fun create(layout: MazeLayout, receipt: MazeCompletionReceipt, layer: MazeLayer): MazeResultScene {
            val root = Entity().apply { setName("completion_map") }
            val minCol = layout.cells.minOf { it.col }
            val maxCol = layout.cells.maxOf { it.col }
            val minRow = layout.cells.minOf { it.row }
            val maxRow = layout.cells.maxOf { it.row }
            val midCol = (minCol + maxCol) / 2f
            val midRow = (minRow + maxRow) / 2f
            fun position(cell: MazeCell) = Vector3((cell.col - midCol) * 0.18f,
                (midRow - cell.row) * 0.18f, 0f)
            val positions = layout.cells.associate { "${it.col},${it.row}" to position(it) }
            val wall = Color4(0.16f, 0.26f, 0.31f, 1f)
            // The miniature map floats in front of the player; its soft shadow
            // grounds it the same way the guardians are grounded in the maze.
            addGroundShadow(root, "result_shadow", Vector3(0f, -0.05f, 0f), 2.2f)
            val visited = Color4(0.28f, 0.48f, 0.49f, 1f)
            val line = Color4(0.26f, 0.37f, 0.38f, 1f)
            val glow = Color4(0.14f, 0.95f, 0.71f, 1f)
            val gold = Color4(0.98f, 0.72f, 0.16f, 1f)
            val explored = receipt.visitedCells.mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
            for (passage in layout.passages) {
                val openIn = layout.timePassages[mazePassageKey(passage)]
                if (openIn != null && openIn != layer) continue
                val a = position(passage.first)
                val b = position(passage.second)
                addBox(root, "map_passage", Vector3(
                    if (a.x != b.x) 0.19f else 0.045f,
                    if (a.y != b.y) 0.19f else 0.045f,
                    0.018f,
                ), Vector3((a.x + b.x) / 2f, (a.y + b.y) / 2f, -0.015f), line)
            }
            val markers = mutableMapOf<String, Entity>()
            for (cell in layout.cells) {
                val id = "${cell.col},${cell.row}"
                val p = positions.getValue(id)
                val special = layout.triggerCells.values.contains(cell)
                addBox(root, "map_cell_$id", Vector3(0.15f, 0.15f, 0.025f), p,
                    if (special) gold else if (id in explored) visited else wall)
                markers[id] = addBox(root, "route_$id", Vector3(0.075f, 0.075f, 0.025f),
                    Vector3(p.x, p.y, 0.045f), glow).apply { enabled = false }
            }
            val cursor = addBox(root, "route_cursor", Vector3(0.095f, 0.095f, 0.035f),
                Vector3(0f, 0f, 0.08f), gold).apply { enabled = false }
            val route = receipt.routeCells.map { MazeRouteCell.parse(it).gridIdIn(layer) }
            return MazeResultScene(root, markers, cursor, route, positions)
        }
    }
}

/** Six persistent fragments visibly assemble around a central memory core. */
class MazeHubScene private constructor(val root: Entity, private val fragments: List<Entity>) {
    private var anchored = false

    fun anchorAt(headsetPosition: Vector3, headsetRotation: Quat) {
        if (anchored) return
        val forward = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        if (hypot(forward.x, forward.z) < 0.1f) return
        val yaw = Quat(Vector3(0f, 1f, 0f), atan2(-forward.x, -forward.z))
        val offset = yaw.rotateVector(Vector3(0f, 0f, -2.5f))
        root.components[TransformComponent::class.java]?.apply {
            setQuaternion(yaw)
            position = Vector3(headsetPosition.x + offset.x,
                headsetPosition.y - 0.05f, headsetPosition.z + offset.z)
        }
        anchored = true
    }

    fun showProgress(completedCount: Int) {
        fragments.forEachIndexed { index, entity -> entity.enabled = index < completedCount }
    }

    companion object {
        fun create(): MazeHubScene {
            val root = Entity().apply { setName("memory_hub") }
            val base = Color4(0.12f, 0.28f, 0.32f, 1f)
            val light = Color4(0.17f, 0.92f, 0.72f, 1f)
            val gold = Color4(0.96f, 0.71f, 0.18f, 1f)
            addBox(root, "hub_backplate", Vector3(1.4f, 1.4f, 0.055f),
                Vector3(0f, 0f, -0.06f), base)
            addBox(root, "hub_core", Vector3(0.27f, 0.27f, 0.16f),
                Vector3(0f, 0f, 0.05f), gold)
            val fragments = (0 until 6).map { index ->
                val angle = (index * Math.PI / 3.0 - Math.PI / 2.0).toFloat()
                addBox(root, "memory_fragment_$index", Vector3(0.16f, 0.25f, 0.11f),
                    Vector3(cos(angle) * 0.46f, sin(angle) * 0.46f, 0.04f), light)
                        .apply { enabled = false }
            }
            return MazeHubScene(root, fragments)
        }
    }
}

private inline fun forWallTile(
    name: String, size: Vector3, position: Vector3,
    emit: (String, Vector3, Vector3, Float) -> Unit,
) {
    val alongX = size.x > size.z
    val runLength = if (alongX) size.x else size.z
    val columns = maxOf(1, (runLength / 2.8f).roundToInt())
    val segmentLength = runLength / columns
    for (column in 0 until columns) {
        val offset = (column + 0.5f - columns / 2f) * segmentLength
        val segmentSize = if (alongX) Vector3(segmentLength, size.y, size.z)
                          else Vector3(size.x, size.y, segmentLength)
        val segmentPosition = Vector3(
            position.x + if (alongX) offset else 0f,
            position.y,
            position.z + if (alongX) 0f else offset,
        )
        // SIDE_WALL_ROTATION maps local +X to world -Z.
        val textureOffset = if (alongX) offset else -offset
        emit("${name}_$column", segmentSize, segmentPosition, textureOffset)
    }
}

private val SIDE_WALL_ROTATION = Quat(Vector3(0f, 1f, 0f), (Math.PI / 2).toFloat())
private val REPEATING_WALL_SAMPLER = MaterialTextureSampler().apply {
    sWrapMode = SamplerWrapMode.REPEAT
    tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
}

private data class MazeSurfaceTile(
    val name: String,
    val size: Vector3,
    val position: Vector3,
    val color: Color4,
    val texture: TextureResource?,
    val alongZ: Boolean = false,
    val wallCrop: WallTextureCrop? = null,
) {
    // Build the long face as an XY face, then turn side walls in world space.
    // The SDK's box maps UVs differently on its short faces.
    val meshSize get() = if (alongZ) Vector3(size.z, size.y, size.x) else size
    val rotation get() = if (alongZ) SIDE_WALL_ROTATION else null
}

internal fun turnedHeading(heading: Quat, degrees: Float): Quat {
    val forward = heading.rotateVector(Vector3(0f, 0f, -1f))
    val yaw = atan2(-forward.x, -forward.z) + Math.toRadians(degrees.toDouble()).toFloat()
    return Quat(Vector3(0f, 1f, 0f), yaw)
}

private class MazeSurfaceResources(private val theme: MazeLayerTheme) : AutoCloseable {
    private data class MeshKey(val width: Float, val height: Float, val depth: Float, val wallCrop: WallTextureCrop?)

    private val meshes = mutableMapOf<MeshKey, MeshResource>()
    private val materials = mutableMapOf<Triple<Color4, TextureResource?, Boolean>, Material>()

    // Only merge static tiles within a single reveal band. UV offsets are part of the mesh.
    private data class SurfaceKey(val mesh: MeshKey, val texture: TextureResource?, val color: Color4)

    private fun MazeSurfaceTile.meshKey(): MeshKey {
        val size = meshSize
        return MeshKey(size.x, size.y, size.z, wallCrop)
    }

    fun groupTiles(tiles: List<MazeSurfaceTile>): Collection<List<MazeSurfaceTile>> =
        tiles.groupBy { SurfaceKey(it.meshKey(), it.texture, it.color) }.values

    // Two instanced models per reveal band cover both faces of every static wall.
    fun attachWallTrim(parent: Entity, tiles: List<MazeSurfaceTile>): Int {
        if (theme != MazeLayerTheme.FUTURE) return 0
        val gold = mutableListOf<MeshInstancesResource.Instance>()
        val highlights = mutableListOf<MeshInstancesResource.Instance>()
        for (tile in tiles) {
            if (tile.wallCrop == null) continue
            val size = tile.meshSize
            val yaw = if (tile.alongZ) 90f else 0f
            fun strip(
                batch: MutableList<MeshInstancesResource.Instance>, y: Float, width: Float,
                height: Float, relief: Float, angle: Float = 0f,
            ) {
                val position = Vector3(tile.position.x, y, tile.position.z)
                val dimensions = Vector3(width, height, size.z + 2f * relief)
                val transform = Transform(position, EulerAngles(0f, yaw, angle), dimensions)
                batch.add(MeshInstancesResource.Instance("inlay_${batch.size}", transform))
            }
            // The two depths keep the highlights clear of the brass on both sides.
            for (y in listOf(0.13f, size.y - 0.08f)) {
                strip(gold, y, size.x, 0.051f, 0.007f)
                strip(highlights, y + 0.009f, size.x, 0.013f, 0.009f)
            }
            val belt = if (size.y <= FORECOURT_WALL_HEIGHT) 1.2f else size.y * 0.375f
            strip(gold, belt, size.x, 0.025f, 0.006f)
            strip(highlights, belt + 0.004f, size.x, 0.008f, 0.008f)
            if (size.x >= 1.5f) {
                strip(gold, belt, 0.139f, 0.139f, 0.012f, 45f)
                strip(highlights, belt, 0.100f, 0.100f, 0.015f, 45f)
                strip(gold, belt, 0.058f, 0.058f, 0.018f, 45f)
            }
        }
        if (gold.isEmpty()) return 0
        fun mount(name: String, color: Color4, instances: List<MeshInstancesResource.Instance>) {
            val trim = MazeSurfaceTile(name, Vector3(1f, 1f, 1f), Vector3.ZERO, color, null)
            val model = attach(parent, trim)
            requireNotNull(model.components[ModelComponent::class.java]).meshInstances =
                MeshInstancesResource.create(name, instances)
        }
        mount("brass_${tiles.first().name}", Color4(0.76f, 0.53f, 0.25f, 1f), gold)
        mount("glint_${tiles.first().name}", Color4(1f, 0.91f, 0.65f, 1f), highlights)
        return 2
    }

    fun attachGroup(parent: Entity, tiles: List<MazeSurfaceTile>) {
        val first = tiles.first()
        if (tiles.size == 1) {
            attach(parent, first)
            return
        }
        val instances = tiles.map { tile ->
            MeshInstancesResource.Instance(
                tile.name,
                Transform(tile.position, EulerAngles(0f, if (tile.alongZ) 90f else 0f, 0f), Vector3(1f, 1f, 1f)),
            )
        }
        // Instance transforms already include the wall rotation and translation.
        val model = attach(parent, first.copy(size = first.meshSize, position = Vector3.ZERO, alongZ = false))
        requireNotNull(model.components[ModelComponent::class.java]).meshInstances =
            MeshInstancesResource.create(first.name, instances)
    }

    fun attach(parent: Entity, tile: MazeSurfaceTile): Entity {
        val size = tile.meshSize
        val mesh = meshes.getOrPut(tile.meshKey()) {
            (tile.wallCrop?.createMesh(size) ?: MeshResource.createBox(size)).also { it.toGlobal() }
        }
        val isWall = tile.wallCrop != null
        val key = Triple(tile.color, tile.texture, isWall)
        val material = materials.getOrPut(key) {
            // Use the same albedo on first entry and every subsequent ripple rebuild.
            if (tile.texture != null && theme.litTiles) {
                val c = tile.color
                val boost = if (isWall) theme.surfaceLift else theme.floorLift
                val tint = Color4(c.red * boost, c.green * boost, c.blue * boost, c.alpha)
                PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                    setBaseColor(tint)
                    setRoughness(theme.surfaceRoughness)
                    if (isWall) setCullingMode(MaterialCullingMode.NONE)
                    toGlobal()
                    setBaseColorTextureParameter(MaterialTextureParameter(tile.texture, REPEATING_WALL_SAMPLER, 0))
                }
            } else {
                UnlitMaterial.create().apply {
                    val pearlWall = isWall && theme == MazeLayerTheme.FUTURE
                    setBaseColor(if (pearlWall) Color4(1.13f, 1.10f, 1.04f, 1f) else tile.color)
                    tile.texture?.let { tex ->
                        setBaseColorTextureParameter(MaterialTextureParameter(tex, REPEATING_WALL_SAMPLER, 0))
                    }
                    if (isWall) setCullingMode(MaterialCullingMode.NONE)
                    toGlobal()
                }
            }
        }
        return attachBox(parent, tile.name, tile.position, mesh, material, tile.rotation)
    }

    override fun close() {
        materials.values.forEach { it.close() }
        meshes.values.forEach { it.close() }
    }
}

private fun addLayerSurfaces(
    root: Entity,
    geometry: MazeWorldGeometry,
    heightProfile: MazeHeightProfile,
    theme: MazeLayerTheme,
    assets: MazeSceneResources,
) {
    assets.surfaces(theme).let { resources ->
        val tiles = mutableListOf<MazeSurfaceTile>()
        forLayerSurface(geometry, heightProfile, theme, assets) { tiles.add(it) }
        for (group in resources.groupTiles(tiles)) resources.attachGroup(root, group)
        resources.attachWallTrim(root, tiles)
    }
}

/** The same tiles feed initial build, synchronous restore and the radial reveal. */
private inline fun forLayerSurface(
    geometry: MazeWorldGeometry,
    heightProfile: MazeHeightProfile,
    theme: MazeLayerTheme,
    assets: MazeSceneResources,
    emit: (MazeSurfaceTile) -> Unit,
) {
    val floor = assets.get(theme.floorAsset)
    val wall = assets.get(theme.wallAsset)
    val ivy = theme.wallAccentAsset?.let(assets::get) ?: wall
    val skylights = geometry.triggerCenters.values.toSet() + geometry.layout.safeCells.getValue(MazeNode.S).center
    val frameColor = if (theme == MazeLayerTheme.FUTURE) Color4(1f, 0.84f, 0.51f, 1f) else theme.entranceFrame
    geometry.floorRuns.forEachIndexed { index, run ->
        forFloorTile("floor_$index", run.width, run.center) { name, size, position ->
            emit(MazeSurfaceTile(name, size, position, Color4.WHITE, floor))
            val y = heightProfile.ceilingHeight
            if (skylights.any { it.x == position.x && it.z == position.z }) {
                // Frame a 1.76 m opening inside this two-metre tile, leaving adjacent cells intact.
                for (side in listOf(-1, 1)) {
                    emit(MazeSurfaceTile("skylight_${name}_x$side", Vector3(2f, size.y, 0.12f),
                        Vector3(position.x, y, position.z + side * 0.94f), frameColor, null))
                    emit(MazeSurfaceTile("skylight_${name}_z$side", Vector3(0.12f, size.y, 1.76f),
                        Vector3(position.x + side * 0.94f, y, position.z), frameColor, null))
                }
            } else {
                emit(MazeSurfaceTile("ceiling_$name", size, Vector3(position.x, y, position.z), theme.ceiling, null))
            }
        }
    }

    val approach = geometry.entrance.approachBounds
    val doorway = geometry.entrance.doorway
    val width = approach.maxX - approach.minX
    // The entrance bounds overlap S for collision. End the paving at the threshold
    // so the two visually adjacent surfaces do not overlap.
    val depth = approach.maxZ - doorway.z
    val rows = ceil(depth / 2f).toInt()
    val tileDepth = depth / rows
    for (row in 0 until rows) {
        val center = MazePoint((approach.minX + approach.maxX) / 2f, doorway.z + (row + 0.5f) * tileDepth)
        forFloorTile("forecourt_floor_$row", width, center) { name, size, position ->
            emit(MazeSurfaceTile(name, Vector3(size.x, size.y, tileDepth), position, Color4.WHITE, floor))
        }
    }

    geometry.wallRuns.forEachIndexed { index, run ->
        val size = if (run.alongX) Vector3(run.length, heightProfile.wallHeight, 0.12f)
            else Vector3(0.12f, heightProfile.wallHeight, run.length)
        val besideEntrance = !run.alongX &&
            abs(abs(run.center.x - doorway.x) - ENTRANCE_HALF_WIDTH) < 0.01f
        val crop = WallTextureCrop.forHeight(size.y)
        forWallTile("wall_$index", size, Vector3(run.center.x, heightProfile.wallCenterY, run.center.z)) { name, tileSize, position, offset ->
            val texture = if (besideEntrance && position.z in (doorway.z - 1.6f)..doorway.z) ivy else wall
            emit(MazeSurfaceTile(name, tileSize, position, Color4.WHITE, texture,
                alongZ = !run.alongX, wallCrop = crop.copy(segmentOffset = offset)))
        }
    }

    geometry.forecourtWalls(FORECOURT_WALL_THICKNESS).forEachIndexed { index, run ->
        val size = if (run.alongX) Vector3(run.length, FORECOURT_WALL_HEIGHT, FORECOURT_WALL_THICKNESS)
            else Vector3(FORECOURT_WALL_THICKNESS, FORECOURT_WALL_HEIGHT, run.length)
        val texture = if (run.center.z < doorway.z) ivy else wall
        val position = Vector3(run.center.x, FORECOURT_WALL_HEIGHT / 2f, run.center.z)
        val crop = WallTextureCrop.forHeight(size.y)
        forWallTile("forecourt_wall_$index", size, position) { name, tileSize, position, offset ->
            emit(MazeSurfaceTile(name, tileSize, position, Color4.WHITE, texture,
                alongZ = !run.alongX, wallCrop = crop.copy(segmentOffset = offset)))
        }
    }
}

private fun addTexturedWall(
    assets: MazeSceneResources,
    root: Entity, name: String, size: Vector3, position: Vector3, texture: TextureResource,
    theme: MazeLayerTheme,
): Entity {
    val crop = WallTextureCrop.forHeight(size.y)
    val tile = MazeSurfaceTile(name, size, position, Color4.WHITE, texture, alongZ = size.z > size.x, wallCrop = crop)
    return assets.surfaces(theme).attach(root, tile)
}

/** Nested translucent spheres add a soft volume around each crystal. */
private fun addStarGlow(parent: Entity, id: String, position: Vector3): Entity {
    val glow = Entity().apply { setName("star_glow_$id") }
    parent.addChild(glow)
    glow.components[TransformComponent::class.java]?.position = position
    addLightSphere(glow, "halo_outer", 0.28f, Color4(0.65f, 0.24f, 1f, 1f), 0.06f)
    addLightSphere(glow, "halo_inner", 0.18f, Color4(0.83f, 0.58f, 1f, 1f), 0.10f)
    return glow
}

/** Additive dust rising from the star so the glow reads as volume, not boards. */
private fun addStarDust(parent: Entity, id: String, position: Vector3): Entity? {
    val dust = Entity().apply { setName("star_dust_$id") }
    parent.addChild(dust)
    dust.components[TransformComponent::class.java]?.position = position
    val particle = ParticleComponent()
    try {
        particle.birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 26f, 26f)
        val main = particle.mainSimulation
        main.material.materialType = ParticleMaterialType.DEFAULT_UNLIT
        main.material.blendingMode = ParticleBlendingMode.ADDITIVE
        main.material.colorMode = ParticleColorMode.COLOR
        main.maxParticleCount = 48
        particle.emitterShape = ParticleEmitterShape(
            ParticleEmitterShapeType.BOX,
            Vector3(0.34f, 0.1f, 0.34f),
            ParticleEmissionLocation.VOLUME,
            0f,
            0f,
        )
        main.startColor = ParticleColorVaryingProperty(
            ParticleVaryingPropertyType.CONSTANT,
            Color4(0.8f, 0.5f, 1f, 0.95f),
            Color4(1f, 0.86f, 1f, 0f),
        )
        main.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 0.07f, 0.07f)
        main.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 0.26f, 0.26f)
        main.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 2.8f, 2.8f)
        main.simulationSpace = ParticleSpace.LOCAL
        particle.isLoop = true
        particle.isEmitting = true
        dust.components.set(particle)
    } catch (failure: RuntimeException) {
        Log.w(SCENE_TAG, "star_dust_unavailable id=$id", failure)
        dust.destroy(true)
        return null
    }
    return dust
}

/** Additive shells retain depth without opaque edges. */
internal fun addLightSphere(parent: Entity, name: String, radius: Float, color: Color4, opacity: Float) {
    val mesh = MeshResource.createSphere(radius)
    val material = UnlitMaterial.create(BlendingMode.ADD).apply {
        setBaseColor(color)
        setOpacity(opacity)
        setDepthWrite(false)
    }
    try {
        attachBox(parent, name, Vector3.ZERO, mesh, material)
    } finally {
        mesh.close()
        material.close()
    }
}

private inline fun forFloorTile(
    name: String, width: Float, center: MazePoint,
    emit: (String, Vector3, Vector3) -> Unit,
) {
    val columns = maxOf(1, (width / 2f).roundToInt())
    val segmentWidth = width / columns
    for (column in 0 until columns) {
        val offset = (column + 0.5f - columns / 2f) * segmentWidth
        emit(
            "${name}_$column",
            Vector3(segmentWidth, FLOOR_TILE_THICKNESS, 2f),
            Vector3(center.x + offset, FLOOR_TILE_CENTER_Y, center.z),
        )
    }
}

/** Keep the full doorway clear. Both eras use the same jambs and diamond inlays. */
private fun addEntranceFrame(assets: MazeSceneResources, root: Entity, profile: MazeHeightProfile, theme: MazeLayerTheme) {
    val future = theme == MazeLayerTheme.FUTURE
    val casing = if (future) Color4(0.75f, 0.76f, 0.79f, 1f) else Color4(0.12f, 0.23f, 0.21f, 1f)
    val trim = if (future) Color4(0.23f, 0.25f, 0.35f, 1f) else Color4(0.52f, 0.34f, 0.17f, 1f)
    val diamond = Quat(Vector3(0f, 0f, 1f), (Math.PI / 4).toFloat())
    val width = 0.24f
    for ((side, sign) in listOf("left" to -1f, "right" to 1f)) {
        val x = sign * (ENTRANCE_HALF_WIDTH + width / 2f)
        val post = assets.addBox(root, "entrance_${side}_post", Vector3(width, profile.wallHeight, 0.23f),
            Vector3(x, profile.wallCenterY, 0f), casing)
        assets.addBox(post, "inlay", Vector3(0.06f, profile.wallHeight - 0.2f, 0.24f),
            Vector3(0f, 0f, 0f), trim)
        assets.addBox(post, "guide", Vector3(0.027f, profile.wallHeight - 0.3f, 0.25f),
            Vector3(0f, 0f, 0f), theme.entranceFrame)
        for (height in listOf(1.24f, 2.425f)) {
            val joint = assets.addBox(post, "joint_$height", Vector3(0.16f, 0.16f, 0.26f),
                Vector3(0f, height - profile.wallCenterY, 0f), trim)
            joint.components[TransformComponent::class.java]?.setQuaternion(diamond)
            assets.addBox(joint, "crystal", Vector3(0.085f, 0.085f, 0.27f), Vector3(0f, 0f, 0f), theme.entranceFrame)
        }
    }
    val lintel = assets.addBox(root, "entrance_lintel", Vector3(2f * ENTRANCE_HALF_WIDTH, 0.22f, 0.23f),
        Vector3(0f, profile.wallHeight - 0.11f, 0f), casing)
    assets.addBox(lintel, "inlay", Vector3(2f * ENTRANCE_HALF_WIDTH, 0.04f, 0.24f), Vector3(0f, 0f, 0f), trim)
}

private class PalmMarker(val root: Entity, private val orbits: List<TransformComponent>) {
    fun show(center: Vector3, scale: Float, nowMs: Long) {
        root.components[TransformComponent::class.java]?.apply {
            position = Vector3(center.x, center.y + 0.052f + scale * 0.042f, center.z)
            scaleVector = Vector3(scale, scale, scale)
            setQuaternion(Quat(Vector3(0f, 1f, 0f), phase(nowMs, 6000L)))
        }
        // Spin inside the tilted planes, including the bright leading stars and their tails.
        orbits[0].setQuaternion(Quat(Vector3(0f, 1f, 0f), phase(nowMs, 2200L)))
        orbits[1].setQuaternion(Quat(Vector3(0f, 1f, 0f), -phase(nowMs, 3100L)))
        root.enabled = true
    }

    private fun phase(nowMs: Long, period: Long) = (nowMs % period) * (2 * Math.PI / period).toFloat()
}

private fun createPalmMarker(root: Entity, target: MazeLayer?): PalmMarker {
    val marker = Entity().apply { setName("palm_time_slot") }
    root.addChild(marker)
    val color = when (target) {
        MazeLayer.FUTURE -> Color4(0.50f, 0.35f, 1f, 1f)
        MazeLayer.NOW -> Color4(0.05f, 0.85f, 0.56f, 1f)
        null -> Color4(1f, 0.31f, 0.06f, 1f)
    }
    // Keep a solid silhouette against the bright walls, with a translucent corona.
    val core = MeshResource.createSphere(0.024f)
    val material = PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(color)
        setRoughness(0.24f)
    }
    try {
        attachBox(marker, "time_core", Vector3.ZERO, core, material)
    } finally {
        core.close()
        material.close()
    }
    val light = Color4(0.66f + 0.34f * color.red, 0.66f + 0.34f * color.green, 0.66f + 0.34f * color.blue, 1f)
    addLightSphere(marker, "time_inner", 0.027f, color, 0.38f)
    addLightSphere(marker, "time_glow", 0.034f, color, 0.16f)
    addLightSphere(marker, "time_aura", 0.052f, color, 0.07f)
    val ringMesh = MeshResource.createBox(Vector3(0.009f, 0.0018f, 0.0018f))
    val ringMaterial = UnlitMaterial.create().apply { setBaseColor(color) }
    val dustMesh = MeshResource.createBox(Vector3(0.00095f, 0.00095f, 0.00095f))
    val dustMaterial = UnlitMaterial.create().apply { setBaseColor(light) }
    val orbits = mutableListOf<TransformComponent>()
    try {
        for (orbit in 0..1) {
            val radius = if (orbit == 0) 0.045f else 0.058f
            val tilt = if (orbit == 0) 0.45f else -0.9f
            val arcs = (0 until 32).filter { it % 8 != 0 }.map { segment ->
                val degrees = segment * 360f / 32f
                val angle = Math.toRadians(degrees.toDouble()).toFloat()
                MeshInstancesResource.Instance(
                    "arc_$segment",
                    Transform(
                        Vector3(radius * sin(angle), 0f, radius * cos(angle)),
                        EulerAngles(0f, degrees, 0f),
                        Vector3(1f, 1f, 1f),
                    ),
                )
            }
            val name = "time_orbit_$orbit"
            val plane = Entity().apply {
                setName("$name-plane")
                components[TransformComponent::class.java]?.setQuaternion(Quat(Vector3(1f, 0f, 0f), tilt))
            }
            marker.addChild(plane)
            val ring = attachBox(plane, name, Vector3.ZERO, ringMesh, ringMaterial)
            orbits.add(requireNotNull(ring.components[TransformComponent::class.java]))
            requireNotNull(ring.components[ModelComponent::class.java]).meshInstances =
                MeshInstancesResource.create(name, arcs)
            val dust = attachBox(ring, "${name}_dust", Vector3.ZERO, dustMesh, dustMaterial)
            val spacing = if (orbit == 0) -0.125 else 0.125
            val sparks = List(40) { index ->
                val trail = index % 10
                val angle = (index / 10 * Math.PI / 2 + trail * spacing).toFloat()
                val spread = 0.001f * trail
                val distance = radius + spread * sin(index * 7f)
                val size = if (trail == 0) 2.3f else 1.4f - 0.105f * trail
                MeshInstancesResource.Instance(
                    "spark_$index",
                    Transform(
                        Vector3(distance * sin(angle), spread * cos(index * 5f), distance * cos(angle)),
                        EulerAngles(0f, Math.toDegrees(angle.toDouble()).toFloat(), 0f),
                        Vector3(size * 1.7f, size, size),
                    ),
                )
            }
            requireNotNull(dust.components[ModelComponent::class.java]).meshInstances =
                MeshInstancesResource.create("${name}_dust", sparks)
        }
    } finally {
        dustMesh.close()
        dustMaterial.close()
        ringMesh.close()
        ringMaterial.close()
    }
    return PalmMarker(marker, orbits)
}

private fun addBox(
    root: Entity, name: String, size: Vector3, position: Vector3, color: Color4,
    texture: TextureResource? = null,
): Entity {
    val mesh = MeshResource.createBox(size)
    val material = UnlitMaterial.create().apply {
        setBaseColor(color)
        texture?.let { setBaseColorTexture(it) }
    }
    return try {
        attachBox(root, name, position, mesh, material)
    } finally {
        material.close()
        mesh.close()
    }
}

private fun attachBox(
    root: Entity, name: String, position: Vector3, mesh: MeshResource, material: Material,
    rotation: Quat? = null,
): Entity = ModelEntity(mesh, material).apply {
    setName(name)
    components[TransformComponent::class.java]?.apply {
        this.position = position
        rotation?.let(::setQuaternion)
    }
    root.addChild(this)
}

/** One passage-local parent keeps the seal, stripes and casing in the same scan band. */
private fun addTimeWall(
    assets: MazeSceneResources,
    root: Entity,
    name: String,
    size: Vector3,
    position: Vector3,
    openLayer: MazeLayer,
    heightProfile: MazeHeightProfile,
    texture: TextureResource,
    theme: MazeLayerTheme,
): Entity {
    val wallHeight = heightProfile.wallHeight
    val across = size.x > size.z
    val frame = Entity().apply {
        setName("${name}_frame")
        components[TransformComponent::class.java]?.position = Vector3(position.x, 0f, position.z)
    }
    root.addChild(frame)
    val energy = if (openLayer == MazeLayer.FUTURE) Color4(0.08f, 0.86f, 1f, 1f)
        else Color4(1f, 0.48f, 0.08f, 1f)
    val glow = addTexturedWall(assets, frame, name, size, Vector3(0f, position.y, 0f), texture, theme)
    // Side walls already rotate their children. The textured face always spans local X.
    val strip = Vector3(0.035f, wallHeight - 0.32f, 0.15f)
    for (offset in listOf(-0.72f, 0f, 0.72f)) {
        assets.addBox(glow, "time_stripe_$offset", strip, Vector3(offset, -0.06f, 0f), energy)
    }
    val casing = if (theme == MazeLayerTheme.FUTURE) Color4(0.85f, 0.83f, 0.76f, 1f)
        else Color4(0.13f, 0.22f, 0.2f, 1f)
    val trim = if (theme == MazeLayerTheme.FUTURE) Color4(0.78f, 0.66f, 0.4f, 1f)
        else Color4(0.52f, 0.34f, 0.17f, 1f)
    val jambWidth = 0.18f
    for ((side, sign) in listOf("left" to -1f, "right" to 1f)) {
        val jambOffset = sign * (1f + jambWidth / 2f)
        val jambSize = if (across) Vector3(jambWidth, wallHeight, 0.24f) else Vector3(0.24f, wallHeight, jambWidth)
        val jambPosition = if (across) Vector3(jambOffset, heightProfile.wallCenterY, 0f)
            else Vector3(0f, heightProfile.wallCenterY, jambOffset)
        assets.addBox(frame, "jamb_$side", jambSize, jambPosition, casing)
        val inlaySize = if (across) Vector3(0.05f, wallHeight - 0.2f, 0.25f)
            else Vector3(0.25f, wallHeight - 0.2f, 0.05f)
        assets.addBox(frame, "inlay_$side", inlaySize, jambPosition, trim)
    }
    val lintelSize = if (across) Vector3(2f + jambWidth * 2f, 0.2f, 0.24f)
        else Vector3(0.24f, 0.2f, 2f + jambWidth * 2f)
    assets.addBox(frame, "lintel", lintelSize, Vector3(0f, wallHeight - 0.1f, 0f), casing)
    return frame
}

/** Contact shadow for a floating or standing prop. */
private fun addGroundShadow(parent: Entity, name: String, position: Vector3, radius: Float) {
    val shadow = Entity().apply { setName(name) }
    parent.addChild(shadow)
    shadow.components[TransformComponent::class.java]?.position = position
    shadow.components[TransformComponent::class.java]?.scaleVector = Vector3(radius, 1f, radius)
    shadow.components.set(GroundShadowComponent(true, true))
}

/** Four crossed additive-ish light planes that pulse around an uncollected star. */
