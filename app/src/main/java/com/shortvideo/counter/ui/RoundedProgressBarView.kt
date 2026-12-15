package com.shortvideo.counter.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R
import kotlin.math.abs

class RoundedProgressBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.chart_track)
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_primary)
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    private var currentFraction: Float = 0f
    private var targetFraction: Float = 0f
    private var animator: ValueAnimator? = null

    fun setIndicatorColor(color: Int) {
        if (fillPaint.color != color) {
            fillPaint.color = color
            invalidate()
        }
    }

    fun setProgress(fraction: Float, animate: Boolean) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (abs(clamped - targetFraction) < 0.001f && animator?.isRunning != true) {
            return
        }
        targetFraction = clamped
        animator?.cancel()

        if (!animate || UiMotion.isReducedMotion(context) || abs(clamped - currentFraction) <= 0.005f) {
            currentFraction = clamped
            invalidate()
            return
        }

        val start = currentFraction
        animator = ValueAnimator.ofFloat(start, clamped).apply {
            duration = 260L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                currentFraction = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val radius = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        if (currentFraction > 0f) {
            val fillWidth = (w * currentFraction).coerceAtLeast(h).coerceAtMost(w)
            rect.set(0f, 0f, fillWidth, h)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
