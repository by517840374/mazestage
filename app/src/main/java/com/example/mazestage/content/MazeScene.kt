package com.example.mazestage.content

import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DEMO_GATE_ASSET = "asset://models/now_vine_gate_h_weathered.glb"
private const val SKY_TEXTURE_ASSET = "textures/celadon_memory_sky.png"
private const val DEMO_GATE_TAG = "MazeStage"

enum class MazeWallTheme(val label: String, val textureAsset: String, val floorTextureAsset: String) {
    ANCIENT(
        "青藤古墙",
        "textures/ancient_celadon_wall_tile.png",
        "textures/ancient_celadon_floor_tile.png",
    ),
    TECH(
        "洁净科技",
        "textures/clean_tech_wall_tile.png",
        "textures/clean_tech_floor_tile.png",
    );

    companion object {
        fun forLayout(layout: MazeLayout): MazeWallTheme =
            if (layout.seed == 0L || (layout.seed and 1L) == 0L) ANCIENT else TECH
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
        Log.i(DEMO_GATE_TAG, "texture_cache_miss asset=$asset load_ms=${SystemClock.elapsedRealtime() - started}")
        return texture
    }

    suspend fun prewarm(assets: Collection<String>) {
        assets.distinct().forEach { asset ->
            get(asset)
            yield()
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
    private val crossLayerHintMarkers: MutableMap<String, Entity>,
    private val deferredWalls: Boolean,
    private var deferredWallsReady: Boolean,
    private val textureCache: MazeTextureCache,
) {
    private var worldYaw: Quat? = null
    private var demoGate: Entity? = null

    /**
     * Loads the low-cost Tripo demo asset without changing the deterministic
     * maze geometry. The asset is deliberately an entrance-side decoration:
     * collision, gates and the traversable opening remain code-owned.
     */
    suspend fun loadDemoGateAsset() {
        if (demoGate != null) return
        val model = try {
            Entity.loadSuspend(DEMO_GATE_ASSET)
        } catch (cause: Throwable) {
            Log.w(DEMO_GATE_TAG, "Optional demo gate failed to load", cause)
            return
        }
        model.setName("demo_weathered_vine_gate")
        val doorway = geometry.entrance.doorway
        // Keep the approach corridor open: the prop sits on the side opposite
        // the left/right spawn marker and never becomes the entrance collider.
        val sideOffset = if (geometry.entrance.side == EntranceSide.LEFT) 1.45f else -1.45f
        model.components[TransformComponent::class.java]?.position = Vector3(
            doorway.x + sideOffset,
            1.25f,
            doorway.z + 0.35f + authoredOffsetZ,
        )
        root.addChild(model)
        demoGate = model
    }

    /** Keep the user's current gaze fixed while turning the maze's local -Z toward it. */
    fun alignToHeadset(headsetRotation: Quat) {
        if (worldYaw != null) return
        val forward = headsetRotation.rotateVector(Vector3(0f, 0f, -1f))
        if (hypot(forward.x, forward.z) < 0.1f) return
        val yaw = atan2(-forward.x, -forward.z)
        val rotation = Quat(Vector3(0f, 1f, 0f), yaw)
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
        ensureRouteMarkers()
        val visible = route.mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
        routeMarkers.forEach { (cellId, marker) -> marker.enabled = cellId in visible }
    }

    fun syncPassageWalls() {
        val closed = geometry.closedPassageKeys
        closed.filterNot(dynamicWalls::containsKey).forEach { passageKey ->
            val wallTexture = textureCache.get(MazeWallTheme.forLayout(geometry.layout).textureAsset)
            val passage = geometry.passageByKey(passageKey)
            val center = geometry.passageCenter(passage)
            val size = if (geometry.passageAlongX(passage)) {
                Vector3(2f, heightProfile.wallHeight, 0.14f)
            } else {
                Vector3(0.14f, heightProfile.wallHeight, 2f)
            }
            dynamicWalls[passageKey] = addBox(
                contentRoot,
                "closure_wall_${passageKey.replace(':', '_').replace('-', '_')}",
                size,
                Vector3(center.x, heightProfile.wallCenterY, center.z),
                Color4.WHITE,
                wallTexture,
            )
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
        crossLayerHintMarkers.forEach { (id, marker) ->
            val hintId = MazeCrossLayerPlan.links(geometry.layout)
                .firstOrNull { it.id == id }?.hintId
            marker.enabled = layer == MazeLayer.FUTURE &&
                (id in linkStates || (hintId != null && hintId in discoveredHints))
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
            crossLayerHintMarkers[link.id] = addBox(
                contentRoot,
                "cross_layer_hint_${link.id}",
                Vector3(0.58f, 0.035f, 0.58f),
                Vector3(cell?.center?.x ?: 0f, 0.045f, cell?.center?.z ?: 0f),
                Color4(0.58f, 0.42f, 1f, 1f),
            ).apply { enabled = false }
        }
    }

    /** Build deferred surfaces and wall runs synchronously for restore/startup fallbacks. */
    fun populateDeferredWallsBlocking() {
        if (!deferredWalls || deferredWallsReady) return
        val theme = MazeWallTheme.forLayout(geometry.layout)
        val wallTexture = textureCache.get(theme.textureAsset)
        val floorTexture = textureCache.get(theme.floorTextureAsset)
            val floor = if (layer == MazeLayer.NOW) Color4(0.12f, 0.16f, 0.22f, 1f)
            else Color4(0.12f, 0.12f, 0.28f, 1f)
            val ceiling = if (layer == MazeLayer.NOW) Color4(0.10f, 0.15f, 0.18f, 1f)
            else Color4(0.10f, 0.10f, 0.22f, 1f)
            geometry.floorRuns.forEachIndexed { index, run ->
                addTiledFloor(contentRoot, "floor_$index", run.width, run.center, floorTexture)
                addBox(contentRoot, "ceiling_$index", Vector3(run.width, 0.08f, 2f),
                    Vector3(run.center.x, heightProfile.ceilingHeight, run.center.z), ceiling)
            }
            addEntranceForecourt(contentRoot, geometry, floor, floorTexture)
            geometry.wallRuns.forEachIndexed { index, run ->
                addTiledWall(
                    contentRoot,
                    "wall_$index",
                    if (run.alongX) Vector3(run.length, heightProfile.wallHeight, 0.12f)
                    else Vector3(0.12f, heightProfile.wallHeight, run.length),
                    Vector3(run.center.x, heightProfile.wallCenterY, run.center.z),
                    wallTexture,
                )
            }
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
        data class Tile(
            val name: String, val size: Vector3, val position: Vector3,
            val color: Color4, val texture: TextureResource?,
        )
        val buildStarted = SystemClock.elapsedRealtime()
        val theme = MazeWallTheme.forLayout(geometry.layout)
        val wallTexture = textureCache.get(theme.textureAsset)
        val floorTexture = textureCache.get(theme.floorTextureAsset)
        val floor = if (layer == MazeLayer.NOW) Color4(0.12f, 0.16f, 0.22f, 1f)
            else Color4(0.12f, 0.12f, 0.28f, 1f)
        val ceiling = if (layer == MazeLayer.NOW) Color4(0.10f, 0.15f, 0.18f, 1f)
            else Color4(0.10f, 0.10f, 0.22f, 1f)
        val tiles = mutableMapOf<Int, MutableList<Tile>>()
        fun tile(name: String, size: Vector3, position: Vector3, color: Color4, texture: TextureResource?) {
            val band = scan.bandForBounds(MazePoint(position.x, position.z), size.x, size.z)
            tiles.getOrPut(band) { mutableListOf() }.add(Tile(name, size, position, color, texture))
        }
        geometry.floorRuns.forEachIndexed { index, run ->
            forFloorTile("floor_$index", run.width, run.center) { name, size, position ->
                tile(name, size, position, Color4.WHITE, floorTexture)
                tile("ceiling_$name", size, Vector3(position.x, heightProfile.ceilingHeight, position.z), ceiling, null)
            }
        }
        val approach = geometry.entrance.approachBounds
        val columns = ceil((approach.maxX - approach.minX) / 2f).toInt()
        val rows = ceil((approach.maxZ - approach.minZ) / 2f).toInt()
        val width = (approach.maxX - approach.minX) / columns
        val depth = (approach.maxZ - approach.minZ) / rows
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                tile(
                    "forecourt_${row}_$column",
                    Vector3(width, 0.08f, depth),
                    Vector3(approach.minX + (column + 0.5f) * width, -0.06f, approach.minZ + (row + 0.5f) * depth),
                    floor,
                    floorTexture,
                )
            }
        }
        geometry.wallRuns.forEachIndexed { index, run ->
            val size = if (run.alongX) Vector3(run.length, heightProfile.wallHeight, 0.12f)
                else Vector3(0.12f, heightProfile.wallHeight, run.length)
            forWallTile("wall_$index", size, Vector3(run.center.x, heightProfile.wallCenterY, run.center.z)) { name, dimensions, position ->
                tile(name, dimensions, position, Color4.WHITE, wallTexture)
            }
        }
        val lastBand = maxOf(scan.lastSolidBand, tiles.keys.maxOrNull() ?: 0)
        val meshes = mutableMapOf<Triple<Float, Float, Float>, MeshResource>()
        val materials = mutableMapOf<Pair<Color4, TextureResource?>, UnlitMaterial>()
        try {
            for (band in 0..lastBand) {
                val batch = tiles[band]
                if (!batch.isNullOrEmpty()) {
                    val parent = scan.solidParent(band)
                    batch.forEachIndexed { index, tile ->
                        val key = Triple(tile.size.x, tile.size.y, tile.size.z)
                        val mesh = meshes.getOrPut(key) { MeshResource.createBox(tile.size) }
                        val material = materials.getOrPut(tile.color to tile.texture) {
                            UnlitMaterial.create().apply {
                                setBaseColor(tile.color)
                                tile.texture?.let(::setBaseColorTexture)
                            }
                        }
                        attachBox(parent, tile.name, tile.position, mesh, material)
                        if ((index + 1) % 4 == 0) delay(1L)
                    }
                    Log.i(DEMO_GATE_TAG, "layer_visual_batch layer=$layer ripple_band=$band tiles=${batch.size} " +
                        "elapsed_ms=${SystemClock.elapsedRealtime() - buildStarted}")
                }
                scan.markBuilt(band)
                delay(1L)
            }
            deferredWallsReady = true
        } finally {
            materials.values.forEach { it.close() }
            meshes.values.forEach { it.close() }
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
            // Keep a readable ground plane under the generated cells and the
            // forecourt. The per-cell floor tiles remain on top of it; this
            // fallback prevents unoccupied gaps from reading as a black void
            // when a texture or camera angle leaves the tile grid.
            addBox(
                root,
                "environment_ground",
                Vector3(40f, 0.04f, 40f),
                Vector3(0f, -0.12f, 0f),
                if (layer == MazeLayer.NOW) Color4(0.08f, 0.18f, 0.19f, 1f)
                else Color4(0.08f, 0.10f, 0.24f, 1f),
            )
            val floor = if (layer == MazeLayer.NOW) Color4(0.12f, 0.16f, 0.22f, 1f)
            else Color4(0.12f, 0.12f, 0.28f, 1f)
            val ceiling = if (layer == MazeLayer.NOW) Color4(0.10f, 0.15f, 0.18f, 1f)
            else Color4(0.10f, 0.10f, 0.22f, 1f)
            val gold = Color4(0.95f, 0.67f, 0.13f, 1f)
            val green = Color4(0.18f, 0.85f, 0.68f, 1f)
            val cyan = Color4(0.18f, 0.7f, 0.75f, 1f)

            val theme = MazeWallTheme.forLayout(geometry.layout)
            val wallTexture = theme.textureAsset.takeUnless { deferWalls }?.let { textureCache.get(it) }
            val floorTexture = theme.floorTextureAsset.takeUnless { deferWalls }?.let { textureCache.get(it) }
                if (!deferWalls) {
                    val loadedFloorTexture = requireNotNull(floorTexture)
                    geometry.floorRuns.forEachIndexed { index, run ->
                        addTiledFloor(root, "floor_$index", run.width, run.center, loadedFloorTexture)
                        addBox(root, "ceiling_$index", Vector3(run.width, 0.08f, 2f),
                            Vector3(run.center.x, heightProfile.ceilingHeight, run.center.z), ceiling)
                    }
                    addEntranceForecourt(root, geometry, floor, loadedFloorTexture)
                }
            val doorway = geometry.entrance.doorway
            val spawn = geometry.entrance.spawn
            val sign = if (layer == MazeLayer.NOW) Color4(0.25f, 0.9f, 0.7f, 1f)
            else Color4(0.45f, 0.42f, 1f, 1f)
            // The only opening has a readable frame, independent of wall texture.
            addBox(root, "entrance_left_post", Vector3(0.13f, heightProfile.wallHeight, 0.13f),
                Vector3(doorway.x - 1f, heightProfile.wallCenterY, doorway.z), sign)
            addBox(root, "entrance_right_post", Vector3(0.13f, heightProfile.wallHeight, 0.13f),
                Vector3(doorway.x + 1f, heightProfile.wallCenterY, doorway.z), sign)
            addBox(root, "entrance_lintel", Vector3(2.1f, 0.13f, 0.13f),
                Vector3(doorway.x, heightProfile.wallHeight - 0.03f, doorway.z), sign)
            val lateralLength = kotlin.math.abs(doorway.x - spawn.x)
            if (lateralLength > 0.05f) addBox(root, "entrance_guide_lateral",
                Vector3(lateralLength, 0.018f, 0.1f),
                Vector3((doorway.x + spawn.x) / 2f, 0.008f, spawn.z), sign)
            val forwardLength = kotlin.math.abs(doorway.z - spawn.z)
            if (forwardLength > 0.05f) addBox(root, "entrance_guide_forward",
                Vector3(0.1f, 0.018f, forwardLength),
                Vector3(doorway.x, 0.008f, (doorway.z + spawn.z) / 2f), sign)

                if (!deferWalls) {
                    val loadedWallTexture = requireNotNull(wallTexture)
                    geometry.wallRuns.forEachIndexed { index, run ->
                        val size = if (run.alongX) Vector3(run.length, heightProfile.wallHeight, 0.12f)
                                   else Vector3(0.12f, heightProfile.wallHeight, run.length)
                        addTiledWall(root, "wall_$index", size,
                            Vector3(run.center.x, heightProfile.wallCenterY, run.center.z), loadedWallTexture)
                    }
                }

                fun gate(edge: MazeEdge, name: String, color: Color4, textured: Boolean = false): Entity {
                    val passage = geometry.gatePassage(edge)
                    val center = geometry.passageCenter(passage)
                    val size = if (geometry.passageAlongX(passage)) Vector3(2f, heightProfile.wallHeight, 0.14f)
                               else Vector3(0.14f, heightProfile.wallHeight, 2f)
                    return addBox(root, name, size, Vector3(center.x, heightProfile.wallCenterY, center.z),
                        color, if (textured) wallTexture else null)
                }

                val g1 = gate(MazeEdge.S_H, "gate_g1", gold)
                val left = gate(MazeEdge.H_A, "wall_w2_left", Color4.WHITE, true)
                val right = gate(MazeEdge.H_C, "wall_w2_right", Color4.WHITE, true)
                val g3 = gate(MazeEdge.C_E, "gate_g3", gold)

                fun marker(name: String, trigger: MazeTrigger, size: Vector3, y: Float, color: Color4): Entity {
                    val center = geometry.triggerCenters.getValue(trigger)
                    return addBox(root, name, size, Vector3(center.x, y, center.z), color)
                }
                marker("plate_p1", MazeTrigger.P1, Vector3(0.9f, 0.025f, 0.7f), 0.005f, gold)
                marker("plate_p2", MazeTrigger.P2, Vector3(0.9f, 0.025f, 0.7f), 0.005f, gold)
                marker("plate_p3", MazeTrigger.P3, Vector3(0.9f, 0.025f, 0.7f), 0.005f, gold)
                val key = marker("memory_key", MazeTrigger.K, Vector3(0.28f, 0.28f, 0.28f), 1.2f, cyan)
                val exitMarker = marker("exit_marker", MazeTrigger.EXIT, Vector3(0.9f, 0.025f, 0.55f), 0.005f, green)
                val routeMarkers = mutableMapOf<String, Entity>()

                val leftCenter = geometry.passageCenter(geometry.gatePassage(MazeEdge.H_A))
                val rightCenter = geometry.passageCenter(geometry.gatePassage(MazeEdge.H_C))
                val leftHint = addBox(root, "hint_left", Vector3(0.8f, 0.018f, 0.08f),
                    Vector3(leftCenter.x, 0.008f, leftCenter.z), gold)
                val rightHint = addBox(root, "hint_right", Vector3(0.8f, 0.018f, 0.08f),
                    Vector3(rightCenter.x, 0.008f, rightCenter.z), gold)

                val dynamicWalls = mutableMapOf<String, Entity>()
                val crossLayerHintMarkers = mutableMapOf<String, Entity>()

                val authoredOffsetZ = if (layer == MazeLayer.NOW) 0f else -900f
                val layerRoot = Entity().apply { setName("maze_layer_${layer.name.lowercase()}") }
                root.components[TransformComponent::class.java]?.position =
                    Vector3(0f, 0f, authoredOffsetZ)
                layerRoot.addChild(root)
                return MazeLayerScene(
                    layerRoot, root, geometry, layer, heightProfile, authoredOffsetZ, g1, left, right, g3, key,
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
    private val themes: Map<MazeLayer, MazeWallTheme>,
    private var active: MazeLayer,
) {
    private var gates = floatArrayOf(0f, 1f, 0f, 0f)
    private var state = MazeState.T0
    private var linkStates: Set<String> = emptySet()
    private var discoveredHints: Set<String> = emptySet()
    private var disposed = false

    /** Load the inactive layer's shared visual resources after the first frame.
     * TextureResource.load is synchronous on the SDK side, so each asset is
     * loaded separately with a coroutine yield between assets. This keeps
     * prewarming away from scene composition and makes it idempotent through
     * the scene-lifetime cache.
     */
    suspend fun prewarmInactiveTextures() {
        val target = active.toggled()
        val theme = themes.getValue(target)
        val started = SystemClock.elapsedRealtime()
        textureCache.prewarm(listOf(SKY_TEXTURE_ASSET, theme.textureAsset, theme.floorTextureAsset))
        Log.i(DEMO_GATE_TAG, "texture_prewarm layer=$target elapsed_ms=${SystemClock.elapsedRealtime() - started}")
    }

    fun dispose() {
        if (disposed) return
        disposed = true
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
        active = layer
        layers.forEach { (candidate, scene) ->
            scene.root.enabled = candidate == layer
        }
        val scene = requireNotNull(layers[layer])
        scene.setGates(gates[0], gates[1], gates[2], gates[3])
        scene.applyState(state)
        scene.syncPassageWalls()
        scene.setCrossLayerState(linkStates, discoveredHints)
        Log.i(DEMO_GATE_TAG, "layer_visual_ready layer=$layer build_ms=${SystemClock.elapsedRealtime() - buildStarted} resident_layers=${layers.size}")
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
        layers.remove(active)?.root?.destroy(true)
        val created = requireNotNull(layerFactories[layer]?.invoke()) {
            "Maze layer $layer was not prepared"
        }
        created.root.enabled = false
        layers[layer] = created
        root.addChild(created.root)
        active = layer
        headRotation?.let(created::alignToHeadset)
        headPosition?.let { created.placeForPlayer(it.x, it.z, player) }
        Log.i(DEMO_GATE_TAG, "layer_visual_shell_ready layer=$layer resident_layers=${layers.size}")
        created.setGates(gates[0], gates[1], gates[2], gates[3])
        created.applyState(state)
        created.syncPassageWalls()
        created.setCrossLayerState(linkStates, discoveredHints)
        val scan = created.startScan(player)
        created.root.enabled = true
        val scanStarted = SystemClock.elapsedRealtime()
        Log.i(DEMO_GATE_TAG, "layer_scan_started layer=$layer mode=ripple")
        coroutineScope {
            val wave = launch { scan.play() }
            created.populateDeferredWallsBatched(scan)
            Log.i(DEMO_GATE_TAG, "layer_scan_geometry_ready layer=$layer elapsed_ms=${SystemClock.elapsedRealtime() - buildStarted}")
            scan.finishBuilding()
            wave.join()
        }
        created.revealCoreEntities()
        Log.i(DEMO_GATE_TAG, "layer_scan_finished layer=$layer elapsed_ms=${SystemClock.elapsedRealtime() - scanStarted}")
        Log.i(DEMO_GATE_TAG, "layer_visual_ready layer=$layer build_ms=${SystemClock.elapsedRealtime() - buildStarted} resident_layers=${layers.size}")
    }

    fun alignToHeadset(headsetRotation: Quat) = activeScene().alignToHeadset(headsetRotation)

    fun worldVectorToMaze(dx: Float, dz: Float): MazePoint = activeScene().worldVectorToMaze(dx, dz)

    fun placeForPlayer(physicalX: Float, physicalZ: Float, virtual: MazePoint) =
        activeScene().placeForPlayer(physicalX, physicalZ, virtual)

    fun setGates(g1Open: Float, leftOpen: Float, rightOpen: Float, g3Open: Float) {
        gates = floatArrayOf(g1Open, leftOpen, rightOpen, g3Open)
        layers.values.forEach { it.setGates(g1Open, leftOpen, rightOpen, g3Open) }
    }

    fun applyState(next: MazeState) {
        state = next
        layers.values.forEach { it.applyState(next) }
    }

    fun showCompletedRoute(route: List<String>) = activeScene().showCompletedRoute(route)

    fun syncPassageWalls() = layers.values.forEach { it.syncPassageWalls() }

    fun setCrossLayerState(
        nextLinks: Set<String>,
        nextHints: Set<String>,
    ) {
        linkStates = nextLinks.toSet()
        discoveredHints = nextHints.toSet()
        layers.values.forEach { it.setCrossLayerState(linkStates, discoveredHints) }
    }

    suspend fun loadDemoGateAssets() {
        // Only the NOW stone gate exists in the current asset chain. FUTURE
        // deliberately keeps its procedural phase-colored frame until a
        // matching future_phase_gate asset is generated and reviewed.
        layers[MazeLayer.NOW]?.loadDemoGateAsset()
    }

    private fun activeScene(): MazeLayerScene = requireNotNull(layers[active])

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
            addSkySphere(root, textureCache)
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
                themes = mapOf(
                    MazeLayer.NOW to MazeWallTheme.forLayout(nowGeometry.layout),
                    MazeLayer.FUTURE to MazeWallTheme.forLayout(futureGeometry.layout),
                ),
                active = initialLayer,
            )
        }
    }
}

/** A virtual sky that keeps the Full Stage readable while the safety system is idle. */
private fun addSkySphere(root: Entity, textureCache: MazeTextureCache) {
    val mesh = MeshResource.createSphere(30f)
    val skyTexture = textureCache.get(SKY_TEXTURE_ASSET)
    val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        // The generated panorama carries the celadon cloud gradient. Keep the
        // material white so the texture is not multiplied into the old blue
        // placeholder color; NOW/FUTURE identity remains in the maze materials.
        setBaseColor(Color4.WHITE)
        setBaseColorTexture(skyTexture)
        // Render both faces so the dome remains visible from inside across
        // emulator and headset renderer variants.
        setCullingMode(MaterialCullingMode.NONE)
    }
    ModelEntity(mesh, material).apply {
        setName("maze_sky")
        components[TransformComponent::class.java]?.position = Vector3(0f, 1.3f, 0f)
        root.addChild(this)
    }
    mesh.close()
    material.close()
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
            val visited = Color4(0.28f, 0.48f, 0.49f, 1f)
            val line = Color4(0.26f, 0.37f, 0.38f, 1f)
            val glow = Color4(0.14f, 0.95f, 0.71f, 1f)
            val gold = Color4(0.98f, 0.72f, 0.16f, 1f)
            val explored = receipt.visitedCells.mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
            for (passage in layout.passages) {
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

private fun addTiledWall(root: Entity, name: String, size: Vector3, position: Vector3, texture: TextureResource) {
    forWallTile(name, size, position) { tileName, tileSize, tilePosition ->
        addBox(root, tileName, tileSize, tilePosition, Color4.WHITE, texture)
    }
}

private inline fun forWallTile(
    name: String, size: Vector3, position: Vector3,
    emit: (String, Vector3, Vector3) -> Unit,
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
        emit("${name}_$column", segmentSize, segmentPosition)
    }
}

private fun addEntranceForecourt(
    root: Entity,
    geometry: MazeWorldGeometry,
    floor: Color4,
    floorTexture: TextureResource,
) {
    val approach = geometry.entrance.approachBounds
    addBox(root, "entrance_forecourt_floor",
        Vector3(approach.maxX - approach.minX, 0.08f, approach.maxZ - approach.minZ),
        Vector3((approach.minX + approach.maxX) / 2f, -0.06f,
            (approach.minZ + approach.maxZ) / 2f), floor, floorTexture)
}

private fun addTiledFloor(root: Entity, name: String, width: Float, center: MazePoint, texture: TextureResource) {
    forFloorTile(name, width, center) { tileName, tileSize, tilePosition ->
        addBox(root, tileName, tileSize, tilePosition, Color4.WHITE, texture)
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
            Vector3(segmentWidth, 0.08f, 2f),
            Vector3(center.x + offset, -0.06f, center.z),
        )
    }
}

private fun addBox(root: Entity, name: String, size: Vector3, position: Vector3, color: Color4, texture: TextureResource? = null): Entity {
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
    root: Entity, name: String, position: Vector3, mesh: MeshResource, material: UnlitMaterial,
): Entity = ModelEntity(mesh, material).apply {
    setName(name)
    components[TransformComponent::class.java]?.position = position
    root.addChild(this)
}
