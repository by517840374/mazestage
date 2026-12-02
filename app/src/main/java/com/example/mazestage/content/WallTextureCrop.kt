package com.example.mazestage.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3

/** Aspect-preserving wall UVs shared by all render segments of a run. */
internal data class WallTextureCrop(
    val imageHeightMeters: Float,
    val imageAspect: Float,
    val repeatHorizontally: Boolean,
    val verticalUvDirection: Float,
    val segmentOffset: Float,
) {
    val imageWidthMeters: Float get() = imageHeightMeters * imageAspect

    fun u(x: Float): Float = 0.5f + (segmentOffset + x) / imageWidthMeters
    fun v(y: Float): Float = 0.5f + verticalUvDirection * y / imageHeightMeters

    fun createMesh(size: Vector3): MeshResource {
        val x = size.x / 2f
        val y = size.y / 2f
        val z = size.z / 2f
        val positions = ArrayList<Vector3>(24)
        val indices = ArrayList<Int>(36)
        val uv = ArrayList<Vector2>(24)

        fun face(a: Vector3, b: Vector3, c: Vector3, d: Vector3, project: (Vector3) -> Vector2) {
            val start = positions.size
            val facePositions = listOf(a, b, c, d)
            positions.addAll(facePositions)
            uv.addAll(facePositions.map(project))
            indices.addAll(listOf(start, start + 1, start + 2, start, start + 2, start + 3))
        }

        val frontBottomLeft = Vector3(-x, -y, z)
        val frontBottomRight = Vector3(x, -y, z)
        val frontTopRight = Vector3(x, y, z)
        val frontTopLeft = Vector3(-x, y, z)
        val backBottomLeft = Vector3(-x, -y, -z)
        val backBottomRight = Vector3(x, -y, -z)
        val backTopRight = Vector3(x, y, -z)
        val backTopLeft = Vector3(-x, y, -z)

        val wall: (Vector3) -> Vector2 = { point -> Vector2(u(point.x), v(point.y)) }
        val end: (Vector3) -> Vector2 = { point -> Vector2(0.5f + point.z / imageWidthMeters, v(point.y)) }
        val cap: (Vector3) -> Vector2 = { point -> Vector2(u(point.x), v(point.z)) }
        face(frontBottomLeft, frontBottomRight, frontTopRight, frontTopLeft, wall)
        face(backBottomRight, backBottomLeft, backTopLeft, backTopRight, wall)
        face(backBottomLeft, frontBottomLeft, frontTopLeft, backTopLeft, end)
        face(frontBottomRight, backBottomRight, backTopRight, frontTopRight, end)
        face(frontTopLeft, frontTopRight, backTopRight, backTopLeft, cap)
        face(backBottomLeft, backBottomRight, frontBottomRight, frontBottomLeft, cap)

        return MeshResource.createWithMeshModel(
            name = "wall_texture_crop",
            model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uv),
            bounds = BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(x, y, z)),
        )
    }

    companion object {
        fun forWall(
            width: Float,
            height: Float,
            imageAspect: Float,
            repeatImageHeight: Float? = null,
            sourceTopAtV1: Boolean = false,
        ): WallTextureCrop = WallTextureCrop(
            imageHeightMeters = maxOf(height, repeatImageHeight ?: width / imageAspect),
            imageAspect = imageAspect,
            repeatHorizontally = repeatImageHeight != null,
            verticalUvDirection = if (sourceTopAtV1) 1f else -1f,
            segmentOffset = 0f,
        )
    }
}
