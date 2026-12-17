package com.example.mazestage.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class MazeRipplePlanTest {
    private val origin = MazePoint(5f, -2f)
    private val plan = MazeRipplePlan(origin)

    @Test fun distantRippleSpeedsUpButWaitsForTheBuiltEdge() {
        assertEquals(1.8f, plan.advance(0f, 0.1f, 20f), 0.001f)
        assertTrue(plan.advance(10f, 0.1f, 20f) > 11.8f)
        val edge = plan.builtRadius(7)
        assertEquals(edge, plan.advance(10f, 0.1f, edge), 0.001f)
        assertEquals(edge, plan.advance(edge, 0.1f, edge), 0.001f)
    }

    @Test fun equalDistancesInAllDirectionsRevealTogether() {
        val directions = listOf(MazePoint(8f, -2f), MazePoint(2f, -2f), MazePoint(5f, 1f), MazePoint(5f, -5f))
        val band = plan.bandForBounds(directions.first(), 0f, 0f)
        directions.forEach { assertEquals(band, plan.bandForBounds(it, 0f, 0f)) }
        assertTrue(plan.bandForBounds(origin, 0f, 0f) < band)
    }

    @Test fun tileStaysHiddenUntilRipplePassesItsFarthestCorner() {
        val tile = MazePoint(9f, -1f)
        val band = plan.bandForBounds(tile, 2f, 2f)
        val farCorner = hypot(5f, 2f)
        assertTrue(plan.revealedThrough(farCorner - 0.001f) < band)
        assertTrue(plan.revealedThrough(plan.builtRadius(band)) >= band)
    }
}
