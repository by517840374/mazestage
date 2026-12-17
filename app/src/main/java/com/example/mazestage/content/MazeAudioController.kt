package com.example.mazestage.content

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import com.example.mazestage.BuildConfig
import com.example.mazestage.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class MazeCue(val resource: Int) {
    NOW(R.raw.maze_ambient_now), FUTURE(R.raw.maze_ambient_future),
    TO_NOW(R.raw.maze_to_now), TO_FUTURE(R.raw.maze_to_future), BLOCKED(R.raw.maze_blocked),
    PRESS(R.raw.maze_press), GATE(R.raw.maze_gate), WALL(R.raw.maze_wall), LOCK(R.raw.maze_lock),
    STAR(R.raw.maze_star), ALL_STARS(R.raw.maze_all_stars), KEY(R.raw.maze_key), HINT(R.raw.maze_hint),
    EXIT(R.raw.maze_exit), COMPLETE(R.raw.maze_complete),
    STONE_LEFT(R.raw.maze_step_now_1), STONE_RIGHT(R.raw.maze_step_now_2),
    METAL_LEFT(R.raw.maze_step_future_1), METAL_RIGHT(R.raw.maze_step_future_2),
}

/** Owned by one play session. SoundPool callbacks and gameplay events run on the main thread. */
internal class MazeAudioController(context: Context, private val scope: CoroutineScope, initialLayer: MazeLayer) : AutoCloseable {
    private val pool = SoundPool.Builder().setMaxStreams(10).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
    ).build()
    private val samples = mutableMapOf<MazeCue, Int>()
    private val ready = mutableSetOf<Int>()
    private val activeEffects = ArrayDeque<Int>()
    private var layer = initialLayer
    private var environment = 0f
    private var effects = 0f
    private var closed = false
    private var nowStream = 0
    private var futureStream = 0
    private var fade: Job? = null
    private var nowVolume = 0f
    private var futureVolume = 0f
    private var distance = 0f
    private var left = true

    init {
        pool.setOnLoadCompleteListener { _, sample, status ->
            if (!closed && status == 0) {
                ready += sample
                if (BuildConfig.DEBUG && ready.size == MazeCue.entries.size) Log.i("MazeStage", "audio_ready samples=${ready.size}")
                if (sample == samples[MazeCue.NOW] || sample == samples[MazeCue.FUTURE]) mixEnvironment()
            } else if (status != 0) Log.w("MazeStage", "audio_load_failed sample=$sample status=$status")
        }
        for (cue in MazeCue.entries) samples[cue] = pool.load(context, cue.resource, 1)
    }

    fun configure(enabled: Boolean, ambientGain: Float, effectGain: Float) {
        if (closed) return
        effects = if (enabled) effectGain else 0f
        environment = if (enabled) ambientGain else 0f
        if (BuildConfig.DEBUG) Log.i("MazeStage", "audio_mix environment=$environment effects=$effects")
        if (effects == 0f) stopEffects()
        mixEnvironment()
    }

    fun changeLayer(target: MazeLayer, withCue: Boolean = true) {
        if (closed) return
        if (layer != target && withCue) play(if (target == MazeLayer.NOW) MazeCue.TO_NOW else MazeCue.TO_FUTURE)
        layer = target
        distance = 0f
        mixEnvironment()
    }

    // Each 16 s mono 24 kHz loop decodes to 768,000 bytes, below SoundPool's 1 MiB sample limit.
    private fun mixEnvironment() {
        fade?.cancel()
        if (environment == 0f) {
            pool.stop(nowStream)
            pool.stop(futureStream)
            nowStream = 0
            futureStream = 0
            nowVolume = 0f
            futureVolume = 0f
            return
        }
        val cue = if (layer == MazeLayer.NOW) MazeCue.NOW else MazeCue.FUTURE
        val id = samples[cue] ?: return
        if (id !in ready) return
        if (layer == MazeLayer.NOW && nowStream == 0) nowStream = pool.play(id, 0f, 0f, 3, -1, 1f)
        if (layer == MazeLayer.FUTURE && futureStream == 0) futureStream = pool.play(id, 0f, 0f, 3, -1, 1f)
        val startNow = nowVolume
        val startFuture = futureVolume
        val targetNow = if (layer == MazeLayer.NOW) environment else 0f
        val targetFuture = if (layer == MazeLayer.FUTURE) environment else 0f
        fade = scope.launch {
            for (frame in 1..20) {
                delay(20)
                nowVolume = startNow + (targetNow - startNow) * frame / 20f
                futureVolume = startFuture + (targetFuture - startFuture) * frame / 20f
                if (nowStream != 0) pool.setVolume(nowStream, nowVolume, nowVolume)
                if (futureStream != 0) pool.setVolume(futureStream, futureVolume, futureVolume)
            }
            if (targetNow == 0f) {
                pool.stop(nowStream)
                nowStream = 0
            }
            if (targetFuture == 0f) {
                pool.stop(futureStream)
                futureStream = 0
            }
        }
    }

    fun play(cue: MazeCue, volume: Float = 1f, pan: Float = 0f) {
        val id = samples[cue] ?: return
        if (closed || effects == 0f || id !in ready) return
        val gain = volume * effects
        val stream = pool.play(id, gain * (1f - pan.coerceAtLeast(0f)),
            gain * (1f + pan.coerceAtMost(0f)), 1, 0, 1f)
        if (stream != 0) {
            if (BuildConfig.DEBUG && cue !in footsteps) Log.i("MazeStage", "audio_play cue=$cue layer=$layer")
            if (activeEffects.size >= 8) pool.stop(activeEffects.removeFirst())
            activeEffects.addLast(stream)
        }
    }

    private val footsteps = setOf(MazeCue.STONE_LEFT, MazeCue.STONE_RIGHT, MazeCue.METAL_LEFT, MazeCue.METAL_RIGHT)

    fun walk(meters: Float) {
        distance += meters
        if (distance < 0.68f) return
        distance %= 0.68f
        val cue = when (layer) {
            MazeLayer.NOW -> if (left) MazeCue.STONE_LEFT else MazeCue.STONE_RIGHT
            MazeLayer.FUTURE -> if (left) MazeCue.METAL_LEFT else MazeCue.METAL_RIGHT
        }
        play(cue, 0.74f)
        left = !left
    }

    fun stopEffects() {
        if (closed) return
        for (stream in activeEffects) pool.stop(stream)
        activeEffects.clear()
        distance = 0f
    }

    override fun close() {
        closed = true
        fade?.cancel()
        pool.setOnLoadCompleteListener(null)
        pool.release()
    }
}
