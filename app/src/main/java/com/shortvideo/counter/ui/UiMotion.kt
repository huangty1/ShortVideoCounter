package com.shortvideo.counter.ui

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.sqrt

object UiMotion {
    val EASE_OUT_STRONG = PathInterpolator(0.23f, 1f, 0.32f, 1f)
    val EASE_IN_OUT = PathInterpolator(0.77f, 0f, 0.175f, 1f)

    fun isReducedMotion(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        return scale <= 0f
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View, pressedScale: Float = 0.97f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isReducedMotion(v.context)) {
                        v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .setDuration(110L)
                            .setInterpolator(EASE_OUT_STRONG)
                            .start()
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(170L)
                        .setInterpolator(EASE_OUT_STRONG)
                        .start()
                }
            }
            false
        }
    }

    /**
     * Apple's exponential-decay momentum projection:
     * projects resting offset from release velocity (px/s).
     */
    fun project(velocityPxPerSec: Float, decelerationRate: Float = 0.995f): Float {
        return (velocityPxPerSec / 1000f) * decelerationRate / (1f - decelerationRate)
    }
}

/**
 * Zero-dependency Choreographer-driven 2D spring solver with independent X/Y axes
 * and velocity handoff for interruptible physical gestures.
 */
class Spring2DAnimator(
    private val stiffness: Float = 380f,
    private val dampingRatio: Float = 0.84f
) {
    private val choreographer = Choreographer.getInstance()

    var currentX: Float = 0f
        private set
    var currentY: Float = 0f
        private set
    var isRunning: Boolean = false
        private set

    private var targetX: Float = 0f
    private var targetY: Float = 0f
    private var velX: Float = 0f
    private var velY: Float = 0f
    private var lastFrameNanos: Long = 0L

    private var onUpdateCallback: ((x: Float, y: Float) -> Unit)? = null
    private var onEndCallback: (() -> Unit)? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return

            val rawDt = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
            }
            lastFrameNanos = frameTimeNanos

            val damping = 2f * dampingRatio * sqrt(stiffness)
            var remaining = rawDt
            while (remaining > 0f) {
                val step = remaining.coerceAtMost(0.008f)
                val ax = -stiffness * (currentX - targetX) - damping * velX
                val ay = -stiffness * (currentY - targetY) - damping * velY
                velX += ax * step
                velY += ay * step
                currentX += velX * step
                currentY += velY * step
                remaining -= step
            }

            val settledX = abs(targetX - currentX) < 0.5f && abs(velX) < 12f
            val settledY = abs(targetY - currentY) < 0.5f && abs(velY) < 12f
            if (settledX && settledY) {
                currentX = targetX
                currentY = targetY
                velX = 0f
                velY = 0f
                isRunning = false
                onUpdateCallback?.invoke(currentX, currentY)
                val end = onEndCallback
                onUpdateCallback = null
                onEndCallback = null
                end?.invoke()
                return
            }

            onUpdateCallback?.invoke(currentX, currentY)
            if (isRunning) {
                choreographer.postFrameCallback(this)
            }
        }
    }

    fun start(
        startX: Float,
        targetX: Float,
        velX: Float,
        startY: Float,
        targetY: Float,
        velY: Float,
        onUpdate: (x: Float, y: Float) -> Unit,
        onEnd: (() -> Unit)? = null
    ) {
        cancel()
        this.currentX = startX
        this.targetX = targetX
        this.velX = velX
        this.currentY = startY
        this.targetY = targetY
        this.velY = velY
        this.lastFrameNanos = 0L
        this.onUpdateCallback = onUpdate
        this.onEndCallback = onEnd
        this.isRunning = true
        choreographer.postFrameCallback(frameCallback)
    }

    fun cancel() {
        if (isRunning) {
            isRunning = false
            choreographer.removeFrameCallback(frameCallback)
        }
        onUpdateCallback = null
        onEndCallback = null
    }
}
