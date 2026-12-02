package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallTextureCropTest {
    @Test fun narrowAndWideWallsPreserveTheSourceAspect() {
        for ((width, height) in listOf(2f to 4.6f, 4.2f to 2.4f, 12f to 6f)) {
            val crop = WallTextureCrop.forHeight(height)
            val uSpan = crop.u(width / 2f) - crop.u(-width / 2f)
            val vSpan = crop.v(height / 2f) - crop.v(-height / 2f)
            assertTrue(vSpan in 0f..1f)
            assertEquals(width / height, uSpan * 768f / (vSpan * 1024f), 0.0001f)
        }
    }

    @Test fun wallsCropOrRepeatAtTheSameScaleOnTallAndShortWalls() {
        val narrow = WallTextureCrop.forHeight(4.6f)
        val wide = WallTextureCrop.forHeight(2.4f)
        assertTrue(narrow.u(-1f) > 0f && narrow.u(1f) < 1f)
        assertTrue(wide.u(6f) - wide.u(-6f) > 3f)
        assertEquals(0.75f, wide.imageWidthMeters / wide.imageHeightMeters, 0.0001f)
        assertEquals(narrow.imageWidthMeters, wide.imageWidthMeters, 0f)
        assertTrue(wide.v(-1.2f) > 0f && wide.v(1.2f) < 1f)
        assertTrue(narrow.v(2.3f) > narrow.v(-2.3f))
    }

    @Test fun adjacentSegmentsSampleTheSamePixelsAtTheirJoin() {
        val crop = WallTextureCrop.forHeight(4.6f)
        val left = crop.copy(segmentOffset = -2f)
        val right = crop.copy(segmentOffset = 2f)
        assertEquals(left.u(2f), right.u(-2f), 0f)
        assertEquals(left.v(2.3f), right.v(2.3f), 0f)
    }
}
