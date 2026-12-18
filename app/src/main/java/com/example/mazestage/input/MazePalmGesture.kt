package com.example.mazestage.input

import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose

private val tips = listOf(Index.INDEX_TIP, Index.MIDDLE_TIP, Index.RING_TIP, Index.LITTLE_TIP)

internal data class PalmPose(val center: Vector3, val open: Boolean, val fist: Boolean)

/** Right hand only. The SDK reports global positions in metres. */
internal fun HandPose.timePalm(head: Vector3, pinching: Boolean, allowFist: Boolean = false): PalmPose? {
    if (handJoints.size < 26 || !head.isFinite()) return null
    val center = this[Index.PALM].position
    val wrist = this[Index.WRIST].position
    val index = this[Index.INDEX_PROXIMAL].position
    val little = this[Index.LITTLE_PROXIMAL].position
    if (center == Vector3.ZERO || wrist == Vector3.ZERO || index == Vector3.ZERO || little == Vector3.ZERO) return null
    val toHead = head - center
    if (toHead.y !in 0.16f..0.72f || toHead.x * toHead.x + toHead.z * toHead.z !in 0.04f..0.64f) return null
    val width = Vector3.distance(index, little)
    if (width !in 0.035f..0.105f || Vector3.distance(wrist, center) !in 0.02f..0.12f) return null
    val normal = Vector3.cross(index - wrist, little - wrist)
    if (normal.length() < 0.001f) return null
    val up = normal.normalize()
    // Reject a palm facing the headset even when tilted partly upwards.
    if (up.y !in 0.76f..1.001f || Vector3.dot(up, toHead.normalize()) > 0.88f) return null

    var valid = 0
    var extended = 0
    var curled = 0
    for (tip in tips) {
        val position = this[tip].position
        if (position == Vector3.ZERO) continue
        val distance = Vector3.distance(position, center) / width
        if (distance !in 0.05f..3.5f) continue
        valid++
        if (distance >= 1.18f) extended++
        if (distance <= 0.91f) curled++
    }
    if (valid < 3) return null
    val fist = curled >= 3 && extended == 0
    // During a natural close the thumb can touch the index before the fist is complete.
    if (pinching && (!allowFist || extended > 0)) return null
    return PalmPose(center, open = extended >= 3 && curled == 0, fist = fist)
}

internal class MazePalmGesture {
    private var anchor: Vector3? = null
    private var openSince = 0L
    private var fistSince: Long? = null
    var preview: Vector3? = null
        private set
    var confirmed = false
        private set
    private var waitForLowering = false

    fun clear() {
        anchor = null
        preview = null
        fistSince = null
        confirmed = false
        waitForLowering = false
    }

    fun update(pose: PalmPose?, nowMs: Long) {
        if (pose == null) return clear()
        if (waitForLowering) return
        val start = anchor
        if (preview == null) {
            if (!pose.open) return clear()
            if (start == null || Vector3.distance(start, pose.center) > 0.05f) {
                anchor = pose.center
                openSince = nowMs
                return
            }
            if (nowMs - openSince < 300L) return
        }
        if (nowMs - openSince > 3300L) {
            clear()
            waitForLowering = true
            return
        }
        if (pose.center.y < requireNotNull(start).y - 0.12f) return clear()
        preview = pose.center
        if (!pose.fist) {
            fistSince = null
        } else if (fistSince == null) {
            fistSince = nowMs
        }
        confirmed = fistSince?.let { nowMs - it >= 120L } == true
    }

    fun scale(nowMs: Long): Float {
        val expand = ((nowMs - openSince - 300L) / 180f).coerceIn(0.2f, 1f)
        val close = fistSince?.let { ((nowMs - it) / 120f).coerceIn(0f, 1f) } ?: 0f
        return expand * (1f - 0.9f * close)
    }
}
