package com.example.mazestage.content

import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GroundShadowComponent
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
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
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

/**
 * Live key light state. MazeScene owns the light, but the deferred layer
 * rebuild happens in MazeLayerScene, so the intensity travels through here
 * instead of through the whole scene graph.
 */
object MazeKeyLight {
    var intensity: Float = 1f
}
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
    val entranceGuide: Color4 = entranceFrame,
    val entranceGuideEdge: Color4? = null,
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
        "textures/now_celadon_sky.png",
        Color4(0.31f, 0.36f, 0.34f, 1f),
        Color4(0.35f, 0.41f, 0.39f, 1f),
        Color4(0.46f, 0.68f, 0.60f, 1f),
        "textures/now_ivy_wall.png",
        surfaceLift = 1.55f,
        surfaceRoughness = 0.85f,
    ),
    FUTURE(
        "灰紫梦核",
        "textures/future_inlaid_wall.png",
        "textures/future_inlaid_floor.png",
        "textures/future_plate.png",
        "textures/future_violet_sky.png",
        Color4(0.44f, 0.46f, 0.56f, 1f),
        Color4(0.51f, 0.52f, 0.61f, 1f),
        Color4(0.65f, 0.57f, 0.79f, 1f),
        entranceGuide = Color4(0.86f, 0.85f, 0.82f, 1f),
        entranceGuideEdge = Color4(0.66f, 0.64f, 0.60f, 1f),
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

/** Scene-lifetime texture registry shared by NOW/FUTURE visual rebuilds. */
private class MazeTextureCache {
    private val textures = mutableMapOf<String, TextureResource>()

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
        textures.values.forEach { it.close() }
        textures.clear()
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
    private val textureCache: MazeTextureCache,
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
                val tile = addBox(contentRoot, "trail_${cell.col}_${cell.row}", Vector3(0.22f, 0.008f, 0.22f),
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
            val marker = starMarkers.getOrPut(id) {
                val anchor = Entity().apply { setName("star_$id") }
                contentRoot.addChild(anchor)
                val origin = Vector3(0f, 0f, 0f)
                val violet = Color4(0.58f, 0.14f, 1f, 1f)
                val glint = Color4(0.96f, 0.78f, 1f, 1f)
                val crystal = addBox(anchor, "crystal", Vector3(0.22f, 0.22f, 0.22f), origin, violet)
                crystal.components[TransformComponent::class.java]?.setQuaternion(
                    Quat(Vector3(0f, 0f, 1f), (Math.PI / 4).toFloat()),
                )
                addBox(anchor, "star_vertical", Vector3(0.045f, 0.51f, 0.045f), origin, glint)
                addBox(anchor, "star_horizontal", Vector3(0.43f, 0.045f, 0.045f), origin, glint)
                addBox(anchor, "star_depth", Vector3(0.045f, 0.045f, 0.43f), origin, glint)
                val position = MazeTriggerProps.starPosition(geometry, cell)
                starGlows[id] = addStarGlow(contentRoot, id, position)
                starDusts[id] = addStarDust(contentRoot, id, position)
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
            val panel = addBox(contentRoot, "bearing_panel_$key", Vector3(2f, heightProfile.wallHeight, 0.16f),
                Vector3(centre.x, heightProfile.wallCenterY, centre.z), Color4(0.42f, 0.44f, 0.42f, 1f))
            if (!geometry.passageAlongX(passage)) {
                panel.components[TransformComponent::class.java]?.setQuaternion(SIDE_WALL_ROTATION)
            }
            val hub = addBox(panel, "bearing_hub", Vector3(0.34f, 0.34f, 0.22f),
                Vector3(0f, 1.25f - heightProfile.wallCenterY, 0f), Color4(0.86f, 0.7f, 0.32f, 1f))
            for (side in listOf(-1, 1)) {
                addBox(hub, "bearing_handle_$side", Vector3(0.5f, 0.08f, 0.1f), Vector3(0f, 0f, side * 0.16f),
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

    fun applyState(state: MazeState) {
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
            val wallTexture = textureCache.get(theme.wallAsset)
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
                addTexturedWall(contentRoot, name, size, position, wallTexture, theme)
            } else {
                addTimeWall(contentRoot, name, size, position, openIn, heightProfile)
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
            routeMarkers[cellId] = addBox(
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
            val marker = addBox(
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
        addLayerSurfaces(contentRoot, geometry, heightProfile, theme, textureCache)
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
        forLayerSurface(geometry, heightProfile, theme, textureCache) { tile ->
            val band = scan.bandForBounds(MazePoint(tile.position.x, tile.position.z), tile.size.x, tile.size.z)
            tiles.getOrPut(band) { mutableListOf() }.add(tile)
        }
        val lastBand = maxOf(scan.lastSolidBand, tiles.keys.maxOrNull() ?: 0)
        val lift = tileLift(theme)
        MazeSurfaceResources(lift, theme.floorLift, theme.surfaceRoughness, theme.litTiles).use { resources ->
            for (band in 0..lastBand) {
                val batch = tiles[band]
                if (!batch.isNullOrEmpty()) {
                    val parent = scan.solidParent(band)
                    batch.forEachIndexed { index, tile ->
                        resources.attach(parent, tile)
                        if ((index + 1) % 4 == 0) delay(1L)
                    }
                    Log.i(SCENE_TAG, "layer_visual_batch layer=$layer ripple_band=$band tiles=${batch.size} " +
                        "elapsed_ms=${SystemClock.elapsedRealtime() - buildStarted}")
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
            textureCache: MazeTextureCache,
        ): MazeLayerScene {
            val root = Entity().apply { setName("maze_root") }
            val theme = MazeLayerTheme.forLayer(layer)
            // Keep a readable ground plane under the generated cells and the
            // forecourt. The per-cell floor tiles remain on top of it; this
            // fallback prevents unoccupied gaps from reading as a black void
            // when a texture or camera angle leaves the tile grid.
            addBox(
                root,
                "environment_ground",
                Vector3(40f, 0.04f, 40f),
                Vector3(0f, -0.12f, 0f),
                theme.ground,
            )
            val gold = Color4(0.95f, 0.67f, 0.13f, 1f)
            val green = Color4(0.18f, 0.85f, 0.68f, 1f)
            val cyan = Color4(0.18f, 0.7f, 0.75f, 1f)

            val wallTexture = textureCache.get(theme.wallAsset)
            if (!deferWalls) {
                addLayerSurfaces(root, geometry, heightProfile, theme, textureCache)
            }
            val doorway = geometry.entrance.doorway
            val spawn = geometry.entrance.spawn
            val frame = Entity().apply {
                setName("entrance_frame")
                components[TransformComponent::class.java]?.position = Vector3(doorway.x, 0f, doorway.z)
            }
            root.addChild(frame)
            addEntranceFrame(frame, heightProfile, theme)

            fun addGuideSegment(name: String, width: Float, depth: Float, x: Float, z: Float) {
                val edge = theme.entranceGuideEdge
                if (edge == null) {
                    addBox(root, name, Vector3(width, 0.018f, depth), Vector3(x, 0.008f, z), theme.entranceGuide)
                    return
                }
                // Set the 8 mm rim just above the paving and the inlay 2 mm above the rim.
                val pavingY = FLOOR_TILE_CENTER_Y + FLOOR_TILE_THICKNESS / 2f
                addBox(root, "${name}_edge", Vector3(width + 0.016f, 0.004f, depth + 0.016f),
                    Vector3(x, pavingY, z), edge)
                addBox(root, name, Vector3(width, 0.006f, depth), Vector3(x, pavingY + 0.001f, z), theme.entranceGuide)
            }

            val lateralLength = kotlin.math.abs(doorway.x - spawn.x)
            if (lateralLength > 0.05f) addGuideSegment("entrance_guide_lateral",
                lateralLength, 0.055f, (doorway.x + spawn.x) / 2f, spawn.z)
            val forwardLength = kotlin.math.abs(doorway.z - spawn.z)
            if (forwardLength > 0.05f) addGuideSegment("entrance_guide_forward",
                0.055f, forwardLength, doorway.x, (doorway.z + spawn.z) / 2f)

                fun gate(edge: MazeEdge, name: String, color: Color4, textured: Boolean = false): Entity {
                    val passage = geometry.gatePassage(edge)
                    val center = geometry.passageCenter(passage)
                    val size = if (geometry.passageAlongX(passage)) Vector3(2f, heightProfile.wallHeight, 0.14f)
                               else Vector3(0.14f, heightProfile.wallHeight, 2f)
                    val position = Vector3(center.x, heightProfile.wallCenterY, center.z)
                    return if (textured) addTexturedWall(root, name, size, position, wallTexture, theme)
                        else addBox(root, name, size, position, color)
                }

                val g1 = gate(MazeEdge.S_H, "gate_g1", gold)
                val left = gate(MazeEdge.H_A, "wall_w2_left", Color4.WHITE, true)
                val right = gate(MazeEdge.H_C, "wall_w2_right", Color4.WHITE, true)
                val g3 = gate(MazeEdge.C_E, "gate_g3", gold)

                fun marker(name: String, trigger: MazeTrigger, size: Vector3, y: Float, color: Color4): Entity {
                    val center = geometry.triggerCenters.getValue(trigger)
                    return addBox(root, name, size, Vector3(center.x, y, center.z), color)
                }
                val plateTexture = textureCache.get(theme.plateAsset)
                for (trigger in listOf(MazeTrigger.P1, MazeTrigger.P2, MazeTrigger.P3)) {
                    val center = geometry.triggerCenters.getValue(trigger)
                    addBox(root, "plate_${trigger.name.lowercase()}", Vector3(0.9f, 0.025f, 0.7f),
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
                val leftHint = addBox(root, "hint_left", Vector3(0.8f, 0.018f, 0.08f),
                    Vector3(leftCenter.x, 0.008f, leftCenter.z), gold)
                val rightHint = addBox(root, "hint_right", Vector3(0.8f, 0.018f, 0.08f),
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
                    crossLayerHintMarkers, deferWalls, !deferWalls, textureCache,
                )
        }
    }
}

/** Owns the authoring-separated NOW/FUTURE chunks and activates one near the player. */
class MazeScene private constructor(
    val root: Entity,
    private val layers: MutableMap<MazeLayer, MazeLayerScene>,
    private val layerFactories: Map<MazeLayer, () -> MazeLayerScene>,
    private val textureCache: MazeTextureCache,
    private var sky: Entity,
    private var active: MazeLayer,
    private val heightProfile: MazeHeightProfile,
    exitLightTarget: MazePoint? = null,
    exitLightHeight: Float = MazeHeightProfile.DEFAULT.wallHeight,
) {
    private var gates = floatArrayOf(0f, 1f, 0f, 0f)
    private var state = MazeState.T0
    private var linkStates: Set<String> = emptySet()
    private var discoveredHints: Set<String> = emptySet()
    private val entranceModels = MazeEntranceModels()
    private val triggerProps = MazeTriggerProps()
    private var disposed = false
    private var collectedStars: Set<String> = emptySet()
    private var trail: Set<MazeCell> = emptySet()
    private var bearingOpen = false
    private var exitLight: Entity? = null
    private var keyLight: Entity? = null
    private var exitLightTarget: MazePoint? = exitLightTarget
    private var exitLightHeight = exitLightHeight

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
            setQuaternion(Quat(Vector3(0f, 1f, 0f), atan2(-beam.x, -beam.z)))
        }
        entity.components.set(DirectionalLightComponent(
            Color4(1f, 0.96f, 0.88f, 1f), KEY_LIGHT_INTENSITY, true,
        ))
        root.addChild(entity)
        keyLight = entity
        MazeKeyLight.intensity = KEY_LIGHT_INTENSITY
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
    private var palmMarker: Entity? = null
    private var palmTarget: MazeLayer? = null

    /** Hand joints are in tracking space, outside the moving layer roots. */
    internal fun showPalm(center: Vector3?, target: MazeLayer? = null, scale: Float = 1f) {
        if (disposed) return
        if (center == null) {
            palmMarker?.enabled = false
            return
        }
        if (palmMarker == null || palmTarget != target) {
            palmMarker?.destroy(true)
            palmMarker = createPalmMarker(root, target)
            palmTarget = target
        }
        val marker = requireNotNull(palmMarker)
        marker.components[TransformComponent::class.java]?.apply {
            position = Vector3(center.x, center.y + 0.052f + scale * 0.042f, center.z)
            scaleVector = Vector3(scale, scale, scale)
        }
        marker.enabled = true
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
        textureCache.prewarm(listOfNotNull(theme.skyAsset, theme.wallAsset, theme.floorAsset,
            theme.plateAsset, theme.wallAccentAsset))
        Log.i(SCENE_TAG, "texture_prewarm layer=$target elapsed_ms=${SystemClock.elapsedRealtime() - started}")
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        entranceModels.close()
        triggerProps.close()
        root.destroy(true)
        textureCache.close()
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
        root.addChild(created.root)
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

    /** Rotate the active layer around the world origin, used by the shooting rig. */
    fun setHeading(rotation: Quat) {
        activeScene().setHeading(rotation)
    }

    private var glowClock = 0f

    /** Advance the star glow pulse once per frame. */
    fun tickGlow(deltaSeconds: Float) {
        glowClock += deltaSeconds
        if (glowClock < 0.05f) return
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
        syncExitLight()
        refreshProps()
    }

    /** A soft light above the exit device so the finale reads as a destination. */
    private fun syncExitLight() {
        if (disposed) return
        val exitCenter = exitLightTarget ?: return
        if (exitLight == null) {
            val anchor = Entity().apply { setName("exit_light") }
            anchor.components[TransformComponent::class.java]?.position =
                Vector3(exitCenter.x, exitLightHeight + 1.0f, exitCenter.z)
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
            root.addChild(anchor)
            exitLight = anchor
            Log.i(SCENE_TAG, "exit_light_placed")
        }
        exitLight?.enabled = state == MazeState.T4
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

    suspend fun loadEntranceModels() = entranceModels.load(active)

    /** Props load after the entrance models so the first frame is not doubled. */
    suspend fun loadTriggerProps() {
        triggerProps.load()
        refreshProps()
    }

    fun animateEntrance(playing: Boolean) = entranceModels.setPlaying(playing)

    private fun activeScene(): MazeLayerScene = requireNotNull(layers[active])

    private fun showLayerSky(layer: MazeLayer) {
        val nextSky = addSkySphere(root, textureCache, MazeLayerTheme.forLayer(layer))
        sky.destroy(true)
        sky = nextSky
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
            val textureCache = MazeTextureCache()
            val sky = addSkySphere(root, textureCache, MazeLayerTheme.forLayer(initialLayer))
            val initialGeometry = if (initialLayer == MazeLayer.NOW) nowGeometry else futureGeometry
            val initialScene = MazeLayerScene.create(initialGeometry, initialLayer, heightProfile, textureCache = textureCache)
            root.addChild(initialScene.root)
            return MazeScene(
                root = root,
                layers = mutableMapOf(initialLayer to initialScene),
                layerFactories = mapOf(
                    MazeLayer.NOW to {
                        MazeLayerScene.create(nowGeometry, MazeLayer.NOW, heightProfile, deferWalls = true, textureCache = textureCache)
                    },
                    MazeLayer.FUTURE to {
                        MazeLayerScene.create(futureGeometry, MazeLayer.FUTURE, heightProfile, deferWalls = true, textureCache = textureCache)
                    },
                ),
                textureCache = textureCache,
                sky = sky,
                active = initialLayer,
                heightProfile = heightProfile,
                exitLightTarget = initialGeometry.layout.triggerCenters[MazeTrigger.EXIT],
                exitLightHeight = heightProfile.wallHeight,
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

/** A virtual sky that keeps the Full Stage readable while the safety system is idle. */
private fun addSkySphere(root: Entity, textureCache: MazeTextureCache, theme: MazeLayerTheme): Entity {
    val skyTexture = textureCache.get(theme.skyAsset)
    val mesh = MeshResource.createSphere(30f)
    val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(Color4.WHITE)
        setBaseColorTexture(skyTexture)
        // Render both faces so the dome remains visible from inside across
        // emulator and headset renderer variants.
        setCullingMode(MaterialCullingMode.NONE)
    }
    return try {
        attachBox(root, "maze_sky_${theme.name.lowercase()}", Vector3(0f, 1.3f, 0f), mesh, material)
    } finally {
        material.close()
        mesh.close()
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

private class MazeSurfaceResources : AutoCloseable {
    private data class MeshKey(val width: Float, val height: Float, val depth: Float, val wallCrop: WallTextureCrop?)

    private val meshes = mutableMapOf<MeshKey, MeshResource>()
    private val materials = mutableMapOf<Triple<Color4, TextureResource?, Boolean>, Material>()

    private val floorLift: Float
    private val lift: Float
    private val roughness: Float
    private val lit: Boolean

    constructor(lift: Float, floorLift: Float, roughness: Float, lit: Boolean) {
        this.lift = lift
        this.floorLift = floorLift
        this.roughness = roughness
        this.lit = lit
    }

    fun attach(parent: Entity, tile: MazeSurfaceTile): Entity {
        val size = tile.meshSize
        val mesh = meshes.getOrPut(MeshKey(size.x, size.y, size.z, tile.wallCrop)) {
            tile.wallCrop?.createMesh(size) ?: MeshResource.createBox(size)
        }
        val isWall = tile.wallCrop != null
        val key = Triple(tile.color, tile.texture, isWall)
            val material = materials.getOrPut(key) {
                // Textured tiles respond to light so walls and floors read as
                // surfaces instead of printed boards. Flat tinted tiles stay unlit
                // because their colour is the design intent.
                if (tile.texture != null && lit) {
                    // The PBR path divides the albedo by the light budget, so the
                    // painted colour is lifted back up per layer. FUTURE's pearl
                    // panels need a lift and sheen, NOW's dark stone needs almost
                    // nothing beyond the light itself.
                    val c = tile.color
                    val boost = if (tile.wallCrop == null) floorLift else lift
                    val tint = Color4(c.red * boost, c.green * boost, c.blue * boost, c.alpha)
                    PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                        setBaseColor(tint)
                        setRoughness(roughness)
                        if (isWall) setCullingMode(MaterialCullingMode.NONE)
                        setBaseColorTextureParameter(MaterialTextureParameter(tile.texture, REPEATING_WALL_SAMPLER, 0))
                    }
                } else {
                UnlitMaterial.create().apply {
                    setBaseColor(tile.color)
                    tile.texture?.let { tex ->
                        setBaseColorTextureParameter(MaterialTextureParameter(tex, REPEATING_WALL_SAMPLER, 0))
                    }
                    if (isWall) setCullingMode(MaterialCullingMode.NONE)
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
    textureCache: MazeTextureCache,
) {
    val lift = tileLift(theme)
    MazeSurfaceResources(lift, theme.floorLift, theme.surfaceRoughness, theme.litTiles).use { resources ->
        forLayerSurface(geometry, heightProfile, theme, textureCache) { tile -> resources.attach(root, tile) }
    }
}

/** Albedo lift for textured tiles: the theme value scaled by the key light. */
private fun tileLift(theme: MazeLayerTheme): Float {
    val ratio = MazeKeyLight.intensity / KEY_LIGHT_INTENSITY
    return theme.surfaceLift * ratio.coerceIn(0.75f, 1.3f)
}

/** The same tiles feed initial build, synchronous restore and the radial reveal. */
private inline fun forLayerSurface(
    geometry: MazeWorldGeometry,
    heightProfile: MazeHeightProfile,
    theme: MazeLayerTheme,
    textureCache: MazeTextureCache,
    emit: (MazeSurfaceTile) -> Unit,
) {
    val floor = textureCache.get(theme.floorAsset)
    val wall = textureCache.get(theme.wallAsset)
    val ivy = theme.wallAccentAsset?.let(textureCache::get) ?: wall
    geometry.floorRuns.forEachIndexed { index, run ->
        forFloorTile("floor_$index", run.width, run.center) { name, size, position ->
            emit(MazeSurfaceTile(name, size, position, Color4.WHITE, floor))
            val ceilingPosition = Vector3(position.x, heightProfile.ceilingHeight, position.z)
            emit(MazeSurfaceTile("ceiling_$name", size, ceilingPosition, theme.ceiling, null))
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
    root: Entity, name: String, size: Vector3, position: Vector3, texture: TextureResource,
    theme: MazeLayerTheme,
): Entity {
    val crop = WallTextureCrop.forHeight(size.y)
    val tile = MazeSurfaceTile(name, size, position, Color4.WHITE, texture, alongZ = size.z > size.x, wallCrop = crop)
    val lift = tileLift(theme)
    return MazeSurfaceResources(lift, theme.floorLift, theme.surfaceRoughness, theme.litTiles)
        .use { resources -> resources.attach(root, tile) }
}

/** Four crossed additive-ish light planes that pulse around an uncollected star. */
private fun addStarGlow(parent: Entity, id: String, position: Vector3): Entity {
    val violet = Color4(0.78f, 0.5f, 1f, 1f)
    val glint = Color4(0.9f, 0.78f, 1f, 1f)
    val glow = Entity().apply { setName("star_glow_$id") }
    parent.addChild(glow)
    addGlowPlane(glow, "glow_a", Vector3(0.78f, 0.78f, 0.06f), violet)
    addGlowPlane(glow, "glow_b", Vector3(0.06f, 0.78f, 0.78f), violet)
    addGlowPlane(glow, "glow_c", Vector3(0.44f, 0.06f, 0.06f), glint)
    addGlowPlane(glow, "glow_d", Vector3(0.06f, 0.44f, 0.06f), glint)
    glow.components[TransformComponent::class.java]?.apply {
        this.position = position
        setQuaternion(Quat(Vector3(0f, 1f, 0f), 0f))
    }
    return glow
}

/** Additive dust rising from the star so the glow reads as volume, not boards. */
private fun addStarDust(parent: Entity, id: String, position: Vector3): Entity {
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
    }
    return dust
}

private fun addGlowPlane(parent: Entity, name: String, size: Vector3, color: Color4) {
    val mesh = MeshResource.createBox(size)
    val material = UnlitMaterial.create(BlendingMode.ADD)
    try {
        material.setBaseColor(color)
        material.setOpacity(0.85f)
        material.setDepthWrite(false)
        attachBox(parent, name, Vector3(0f, 0f, 0f), mesh, material)
    } finally {
        material.close()
        mesh.close()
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
private fun addEntranceFrame(root: Entity, profile: MazeHeightProfile, theme: MazeLayerTheme) {
    val future = theme == MazeLayerTheme.FUTURE
    val casing = if (future) Color4(0.75f, 0.76f, 0.79f, 1f) else Color4(0.12f, 0.23f, 0.21f, 1f)
    val trim = if (future) Color4(0.23f, 0.25f, 0.35f, 1f) else Color4(0.52f, 0.34f, 0.17f, 1f)
    val diamond = Quat(Vector3(0f, 0f, 1f), (Math.PI / 4).toFloat())
    val width = 0.24f
    for ((side, sign) in listOf("left" to -1f, "right" to 1f)) {
        val x = sign * (ENTRANCE_HALF_WIDTH + width / 2f)
        val post = addBox(root, "entrance_${side}_post", Vector3(width, profile.wallHeight, 0.23f),
            Vector3(x, profile.wallCenterY, 0f), casing)
        addBox(post, "inlay", Vector3(0.06f, profile.wallHeight - 0.2f, 0.24f),
            Vector3(0f, 0f, 0f), trim)
        addBox(post, "guide", Vector3(0.027f, profile.wallHeight - 0.3f, 0.25f),
            Vector3(0f, 0f, 0f), theme.entranceFrame)
        for (height in listOf(1.24f, 2.425f)) {
            val joint = addBox(post, "joint_$height", Vector3(0.16f, 0.16f, 0.26f),
                Vector3(0f, height - profile.wallCenterY, 0f), trim)
            joint.components[TransformComponent::class.java]?.setQuaternion(diamond)
            addBox(joint, "crystal", Vector3(0.085f, 0.085f, 0.27f), Vector3(0f, 0f, 0f), theme.entranceFrame)
        }
    }
    val lintel = addBox(root, "entrance_lintel", Vector3(2f * ENTRANCE_HALF_WIDTH, 0.22f, 0.23f),
        Vector3(0f, profile.wallHeight - 0.11f, 0f), casing)
    addBox(lintel, "inlay", Vector3(2f * ENTRANCE_HALF_WIDTH, 0.04f, 0.24f), Vector3(0f, 0f, 0f), trim)
}

private fun createPalmMarker(root: Entity, target: MazeLayer?): Entity {
    val marker = Entity().apply { setName("palm_time_slot") }
    root.addChild(marker)
    val color = when (target) {
        MazeLayer.FUTURE -> Color4(0.86f, 0.89f, 1f, 1f)
        MazeLayer.NOW -> MazeLayerTheme.NOW.entranceFrame
        null -> Color4(1f, 0.31f, 0.06f, 1f)
    }
    val crystal = addBox(marker, "core", Vector3(0.022f, 0.022f, 0.022f), Vector3.ZERO, color)
    crystal.components[TransformComponent::class.java]?.setQuaternion(Quat(Vector3(0f, 0f, 1f), 0.7854f))
    val mesh = MeshResource.createBox(Vector3(0.014f, 0.003f, 0.003f))
    val material = UnlitMaterial.create()
    try {
        material.setBaseColor(color)
        for (segment in 0 until 16) {
            if (segment % 8 == 0) continue
            val angle = (segment * Math.PI / 8).toFloat()
            val position = Vector3(0.038f * sin(angle), 0f, 0.038f * cos(angle))
            attachBox(marker, "arc_$segment", position, mesh, material, Quat(Vector3(0f, 1f, 0f), angle))
        }
    } finally {
        mesh.close()
        material.close()
    }
    return marker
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

/**
 * A time-sealed passage framed like part of the architecture: a static frame
 * in the layer's casing colour keeps the opening reading as a doorway, while
 * the energy plane and stripes inside it dissolve when the layer opens.
 */
private fun addTimeWall(
    root: Entity,
    name: String,
    size: Vector3,
    position: Vector3,
    openLayer: MazeLayer,
    heightProfile: MazeHeightProfile,
): Entity {
    val wallHeight = heightProfile.wallHeight
    val across = size.x > size.z
        val energy = if (openLayer == MazeLayer.FUTURE) Color4(0.08f, 0.86f, 1f, 1f)
            else Color4(1f, 0.48f, 0.08f, 1f)
        val glow = addBox(root, name, size, position, Color4(0.05f, 0.1f, 0.16f, 1f))
    val strip = if (across) Vector3(0.06f, 2.3f, 0.17f) else Vector3(0.17f, 2.3f, 0.06f)
    for (offset in listOf(-0.72f, 0f, 0.72f)) {
        val height = 1.2f - heightProfile.wallCenterY
        val local = if (across) Vector3(offset, height, 0f) else Vector3(0f, height, offset)
        addBox(glow, "time_stripe_$offset", strip, local, energy)
    }
    val casing = if (openLayer == MazeLayer.FUTURE) Color4(0.72f, 0.73f, 0.77f, 1f)
        else Color4(0.13f, 0.22f, 0.2f, 1f)
    val trim = if (openLayer == MazeLayer.FUTURE) Color4(0.66f, 0.62f, 0.52f, 1f)
        else Color4(0.52f, 0.34f, 0.17f, 1f)
    val frame = Entity().apply { setName("${name}_frame") }
    root.addChild(frame)
    val jambWidth = 0.18f
    for ((side, sign) in listOf("left" to -1f, "right" to 1f)) {
        val jambOffset = sign * (1f + jambWidth / 2f)
        val jambSize = if (across) Vector3(jambWidth, wallHeight, 0.24f) else Vector3(0.24f, wallHeight, jambWidth)
        val jambPosition = if (across) Vector3(jambOffset, heightProfile.wallCenterY, 0f)
            else Vector3(0f, heightProfile.wallCenterY, jambOffset)
        addBox(frame, "jamb_$side", jambSize, jambPosition, casing)
        val inlaySize = if (across) Vector3(0.05f, wallHeight - 0.2f, 0.25f)
            else Vector3(0.25f, wallHeight - 0.2f, 0.05f)
        addBox(frame, "inlay_$side", inlaySize, jambPosition, trim)
    }
    val lintelSize = if (across) Vector3(2f + jambWidth * 2f, 0.2f, 0.24f)
        else Vector3(0.24f, 0.2f, 2f + jambWidth * 2f)
    addBox(frame, "lintel", lintelSize, Vector3(0f, wallHeight - 0.1f, 0f), casing)
    return glow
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
