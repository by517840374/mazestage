package com.example.mazestage.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3

// Dimensions of future_inlaid_wall.png, after cropping out the source floor.
private const val WALL_IMAGE_ASPECT = 1024f / 543f

/** One aspect-preserving image crop for the whole run, sliced by its render segments. */
internal data class FutureWallCrop(
    val imageHeightMeters: Float,
    val segmentOffset: Float,
) {
    val imageWidthMeters: Float get() = imageHeightMeters * WALL_IMAGE_ASPECT

    fun u(x: Float): Float = 0.5f + (segmentOffset + x) / imageWidthMeters
    fun v(y: Float): Float = 0.5f - y / imageHeightMeters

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
            name = "future_wall_crop",
            model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uv),
            bounds = BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(x, y, z)),
        )
    }

    companion object {
        fun forWall(width: Float, height: Float): FutureWallCrop =
            FutureWallCrop(maxOf(height, width / WALL_IMAGE_ASPECT), segmentOffset = 0f)
    }
}
