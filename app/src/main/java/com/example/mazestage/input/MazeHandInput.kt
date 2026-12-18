package com.example.mazestage.input

import kotlin.math.abs
import kotlin.math.sign

internal class MazeHandInput {
    private class Pinch(private val holdMs: Long) {
        var armed = false
            private set
        private var startedAt: Long? = null
        val held get() = startedAt != null
        var active = false
            private set

        fun clear() {
            armed = false
            startedAt = null
            active = false
        }

        fun update(gap: Float?, nowMs: Long, pinch: Float? = null) {
            val open: Boolean
            val closed: Boolean
            if (gap != null && gap.isFinite() && gap >= 0f) {
                open = gap >= 0.038f
                closed = gap <= 0.023f
            } else if (pinch != null && pinch in 0f..1f) {
                open = pinch <= 0.2f
                closed = pinch >= 0.9f
            } else {
                clear()
                return
            }
            if (open) {
                clear()
                armed = true
            } else if (armed && (closed || startedAt != null)) {
                val start = startedAt ?: nowMs.also { startedAt = it }
                active = nowMs - start >= holdMs
            }
        }
    }

    private val walk = Pinch(240L)
    val palm = MazePalmGesture()
    private val switch = Pinch(350L)
    private val steer = Pinch(250L)
    private var origin: Float? = null
    private var offset = 0f
    private var snapped = false
    private var lastTurnMs: Long? = null
    private var suppressClickUntil = 0L
    val steering get() = steer.active
    private var lastFrameMs: Long? = null
    private var walkingSince: Long? = null
    private var switchPending = false
    var tracked = false
        private set
    val readyToWalk get() = walk.armed

    fun clear() {
        palm.clear()
        walk.clear()
        switch.clear()
        steer.clear()
        origin = null
        offset = 0f
        snapped = false
        lastTurnMs = null
        suppressClickUntil = 0L
        lastFrameMs = null
        walkingSince = null
        switchPending = false
        tracked = false
    }

    fun update(
        leftIndex: Float?, rightMiddle: Float?, rightIndex: Float?, nowMs: Long, leftPinch: Float? = null,
        rightLateral: Float? = null,
        palmMode: Boolean = false,
        palmPose: PalmPose? = null,
    ) {
        expire(nowMs)
        lastFrameMs = nowMs
        tracked = leftIndex != null || rightMiddle != null || leftPinch != null || palmPose != null
        val wasPreviewing = palm.preview != null
        palm.update(if (palmMode) palmPose else null, nowMs)
        if (palm.preview != null || wasPreviewing) {
            walk.clear()
            walkingSince = null
            switch.clear()
            switchPending = false
            steer.clear()
            origin = null
            snapped = false
            lastTurnMs = null
            suppressClickUntil = nowMs + 250L
            return
        }
        walk.update(leftIndex, nowMs, leftPinch)
        val wasSwitching = switch.active
        val rightFree = rightIndex != null && rightIndex >= 0.035f
        switch.update(if (rightFree && !palmMode) rightMiddle else null, nowMs)
        val canSteer = rightLateral != null && rightLateral.isFinite() && rightMiddle != null && rightMiddle >= 0.035f
        steer.update(if (canSteer) rightIndex else null, nowMs)
        if (steer.held && rightLateral != null) {
            val start = origin ?: rightLateral.also { origin = it }
            offset = rightLateral - start
            if (abs(offset) <= 0.015f) snapped = false
            if (steer.active && abs(offset) > 0.03f) suppressClickUntil = nowMs + 250L
        } else {
            origin = null
            offset = 0f
            snapped = false
            lastTurnMs = null
        }
        if (switch.active && !wasSwitching) {
            switchPending = true
            walk.clear()
        }
        if (!walk.active) walkingSince = null
        else if (walkingSince == null) walkingSince = nowMs
    }

    private fun expire(nowMs: Long) {
        val last = lastFrameMs ?: return
        if (nowMs - last !in 0L..150L) {
            val clickGuard = suppressClickUntil
            clear()
            if (nowMs >= last) suppressClickUntil = clickGuard
        }
    }

    fun consumeSwitch(nowMs: Long): Boolean {
        expire(nowMs)
        if (palm.confirmed) {
            palm.clear()
            return true
        }
        val requested = switchPending
        switchPending = false
        return requested
    }

    fun acceptsClick(nowMs: Long): Boolean {
        expire(nowMs)
        return palm.preview == null && nowMs >= suppressClickUntil
    }

    fun turnDegrees(nowMs: Long, smooth: Boolean): Float {
        expire(nowMs)
        val elapsed = (nowMs - (lastTurnMs ?: nowMs)).coerceIn(0L, 50L)
        lastTurnMs = nowMs
        if (!steer.active || abs(offset) <= 0.03f) return 0f
        if (smooth) {
            val strength = ((abs(offset) - 0.03f) / 0.12f).coerceIn(0f, 1f)
            return sign(offset) * strength * 60f * elapsed / 1000f
        }
        if (snapped) return 0f
        snapped = true
        return sign(offset) * 30f
    }

    fun forward(nowMs: Long): Float {
        expire(nowMs)
        val start = walkingSince ?: return 0f
        // A held pinch starts at full walk speed. Slower movement comes from
        // the pace setting, not from a ramp that made light pinches drift.
        return 1f
    }
}

internal class MazeStepInput {
    private var startedAt: Long? = null

    fun request(nowMs: Long) {
        if (!active(nowMs)) startedAt = nowMs
    }

    fun cancel() {
        startedAt = null
    }

    fun active(nowMs: Long): Boolean {
        val start = startedAt ?: return false
        if (nowMs - start in 0L until 320L) return true
        cancel()
        return false
    }
}
