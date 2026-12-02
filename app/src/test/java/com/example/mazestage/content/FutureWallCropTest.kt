package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FutureWallCropTest {
    @Test fun narrowAndWideWallsPreserveTheSourcePixelAspect() {
        for ((width, height) in listOf(2f to 4.6f, 4.2f to 2.4f, 12f to 4.6f)) {
            val crop = FutureWallCrop.forWall(width, height)
            val uSpan = crop.u(width / 2f) - crop.u(-width / 2f)
            val vSpan = crop.v(-height / 2f) - crop.v(height / 2f)
            assertTrue(uSpan in 0f..1.0001f)
            assertTrue(vSpan in 0f..1.0001f)
            assertEquals(width / height, uSpan * 1024f / (vSpan * 543f), 0.0001f)
        }
    }

    @Test fun adjacentSegmentsSampleTheSamePixelsAtTheirJoin() {
        val crop = FutureWallCrop.forWall(width = 8f, height = 4.6f)
        val left = crop.copy(segmentOffset = -2f)
        val right = crop.copy(segmentOffset = 2f)
        assertEquals(left.u(2f), right.u(-2f), 0f)
        assertEquals(left.v(2.3f), right.v(2.3f), 0f)
    }
}
