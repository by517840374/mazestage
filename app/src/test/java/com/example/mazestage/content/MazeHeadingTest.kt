package com.example.mazestage.content

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2

class MazeHeadingTest {
    @Test fun threeSnapTurnsFaceSidewaysAndOppositeTurnsRestoreHeading() {
        val forward = Vector3(0f, 0f, -1f)
        for (right in listOf(true, false)) {
            var heading = Quat(Vector3(0f, 1f, 0f), 0f)
            val angle = if (right) 30f else -30f
            repeat(3) { heading = turnedHeading(heading, angle) }
            val turned = heading.conjugate().rotateVector(forward)
            assertEquals(if (right) 1f else -1f, turned.x, 0.001f)
            assertEquals(0f, turned.z, 0.001f)
            repeat(3) { heading = turnedHeading(heading, -angle) }
            assertEquals(-1f, heading.conjugate().rotateVector(forward).z, 0.001f)
        }
    }

    @Test fun initialHeadingMakesWorldForwardEqualMazeForward() {
        val axis = Vector3(0f, 1f, 0f)
        val localForward = Vector3(0f, 0f, -1f)
        for (heading in listOf(0f, (PI / 2).toFloat(), PI.toFloat(), (-PI / 2).toFloat())) {
            val headset = Quat(axis, heading)
            val worldForward = headset.rotateVector(localForward)
            val sceneYaw = atan2(-worldForward.x, -worldForward.z)
            val sceneRotation = Quat(axis, sceneYaw)
            val recovered = sceneRotation.conjugate().rotateVector(worldForward)
            assertEquals(0f, recovered.x, 0.001f)
            assertEquals(-1f, recovered.z, 0.001f)
        }
    }
}
