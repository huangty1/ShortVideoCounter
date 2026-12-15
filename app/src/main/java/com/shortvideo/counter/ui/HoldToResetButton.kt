package com.shortvideo.counter.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R

class HoldToResetButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onConfirmed: (() -> Unit)? = null

    private val labelView: TextView
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.accent_red_fill)
    }

    private var fillProgress: Float = 0f
    private var progressAnimator: ValueAnimator? = null
    private var isHolding = false
    private var confirmedDuringPress = false
    private var downTimeMs = 0L

    private val restoreLabelRunnable = Runnable {
        labelView.text = context.getString(R.string.reset_hold_label)
        labelView.setTextColor(ContextCompat.getColor(context, R.color.accent_red))
        fillPaint.color = ContextCompat.getColor(context, R.color.accent_red_fill)
        invalidate()
    }

    init {
        setWillNotDraw(false)
        setBackgroundResource(R.drawable.bg_hold_reset_button)
        clipToOutline = true
        isClickable = true
        minimumHeight = (36f * resources.displayMetrics.density).toInt()

        val hPad = (14f * resources.displayMetrics.density).toInt()
        val vPad = (8f * resources.displayMetrics.density).toInt()
        labelView = TextView(context).apply {
            text = context.getString(R.string.reset_hold_label)
            setTextColor(ContextCompat.getColor(context, R.color.accent_red))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(hPad, vPad, hPad, vPad)
        }
        addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (fillProgress > 0f && width > 0 && height > 0) {
            canvas.drawRect(0f, 0f, width * fillProgress.coerceIn(0f, 1f), height.toFloat(), fillPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(restoreLabelRunnable)
                isHolding = true
                confirmedDuringPress = false
                downTimeMs = System.currentTimeMillis()
                fillPaint.color = ContextCompat.getColor(context, R.color.accent_red_fill)
                labelView.text = context.getString(R.string.reset_hold_label)
                labelView.setTextColor(ContextCompat.getColor(context, R.color.accent_red))
                invalidate()
                if (!UiMotion.isReducedMotion(context)) {
                    animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .setDuration(100L)
                        .setInterpolator(UiMotion.EASE_OUT_STRONG)
                        .start()
                }
                startHoldFill()
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isHolding) return true
                isHolding = false
                restoreScale()
                if (!confirmedDuringPress) {
                    val elapsed = System.currentTimeMillis() - downTimeMs
                    cancelHoldFill()
                    if (elapsed < 240L) {
                        labelView.text = context.getString(R.string.reset_hold_hint)
                        postDelayed(restoreLabelRunnable, 1200L)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isHolding = false
                restoreScale()
                if (!confirmedDuringPress) {
                    cancelHoldFill()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(restoreLabelRunnable)
        progressAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun startHoldFill() {
        progressAnimator?.cancel()
        val remainingDuration = ((1f - fillProgress).coerceIn(0f, 1f) * HOLD_DURATION_MS).toLong().coerceAtLeast(1L)
        progressAnimator = ValueAnimator.ofFloat(fillProgress, 1f).apply {
            duration = remainingDuration
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                fillProgress = value
                invalidate()
                if (value >= 1f && isHolding && !confirmedDuringPress) {
                    onHoldCompleted()
                }
            }
            start()
        }
    }

    private fun cancelHoldFill() {
        progressAnimator?.cancel()
        if (fillProgress <= 0f) return
        val start = fillProgress
        progressAnimator = ValueAnimator.ofFloat(start, 0f).apply {
            duration = if (UiMotion.isReducedMotion(context)) 0L else CANCEL_DURATION_MS
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                fillProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun onHoldCompleted() {
        confirmedDuringPress = true
        isHolding = false
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        restoreScale()

        labelView.text = context.getString(R.string.reset_done_short)
        labelView.setTextColor(ContextCompat.getColor(context, R.color.accent_green))
        fillPaint.color = ContextCompat.getColor(context, R.color.accent_green_bg)
        invalidate()

        onConfirmed?.invoke()

        postDelayed({
            fillProgress = 0f
            restoreLabelRunnable.run()
        }, 1100L)
    }

    private fun restoreScale() {
        animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(160L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .start()
    }

    companion object {
        private const val HOLD_DURATION_MS = 800L
        private const val CANCEL_DURATION_MS = 160L
    }
}
