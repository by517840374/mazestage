package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallTextureCropTest {
    @Test fun futureWallsCropWithoutDistortingTheSourceAspect() {
        for ((width, height) in listOf(2f to 4.6f, 4.2f to 2.4f, 12f to 4.6f)) {
            val crop = MazeLayerTheme.FUTURE.wallCrop(width, height)
            val uSpan = crop.u(width / 2f) - crop.u(-width / 2f)
            val vSpan = crop.v(-height / 2f) - crop.v(height / 2f)
            assertTrue(uSpan in 0f..1.0001f)
            assertTrue(vSpan in 0f..1.0001f)
            assertEquals(width / height, uSpan * 1024f / (vSpan * 543f), 0.0001f)
        }
    }

    @Test fun nowWallsRepeatAtTheSameScaleOnTallAndShortWalls() {
        val narrow = MazeLayerTheme.NOW.wallCrop(width = 2f, height = 4.6f)
        val wide = MazeLayerTheme.NOW.wallCrop(width = 12f, height = 2.4f)
        assertTrue(narrow.u(-1f) > 0f && narrow.u(1f) < 1f)
        assertTrue(wide.u(6f) - wide.u(-6f) > 3f)
        assertEquals(0.75f, wide.imageWidthMeters / wide.imageHeightMeters, 0.0001f)
        assertEquals(narrow.imageWidthMeters, wide.imageWidthMeters, 0f)
        assertTrue(wide.v(-1.2f) > 0f && wide.v(1.2f) < 1f)
        assertTrue(narrow.v(2.3f) > narrow.v(-2.3f))
    }

    @Test fun adjacentSegmentsSampleTheSamePixelsAtTheirJoin() {
        for (theme in MazeLayerTheme.entries) {
            val crop = theme.wallCrop(width = 8f, height = 4.6f)
            val left = crop.copy(segmentOffset = -2f)
            val right = crop.copy(segmentOffset = 2f)
            assertEquals(left.u(2f), right.u(-2f), 0f)
            assertEquals(left.v(2.3f), right.v(2.3f), 0f)
        }
    }
}
