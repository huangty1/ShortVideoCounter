package com.shortvideo.counter.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout

class FloatingPillLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    var cornerRadiusPx: Float = 17.5f * density
        set(value) {
            val coerced = value.coerceAtLeast(0f)
            if (field != coerced) {
                field = coerced
                invalidateOutline()
                invalidate()
            }
        }

    var holdFillFraction: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var holdFillAlpha: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private val islandRect = RectF()
    private val islandPath = Path()

    private val islandBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }

    private val islandRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.75f * density
        color = Color.parseColor("#2EFFFFFF")
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#EF4444")
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val w = view.width
                val h = view.height
                if (w > 0 && h > 0) {
                    val r = cornerRadiusPx.coerceAtMost(h / 2f)
                    outline.setRoundRect(0, 0, w, h, r)
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            super.onDraw(canvas)
            return
        }

        val radius = cornerRadiusPx.coerceAtMost(h / 2f)
        val halfStroke = islandRimPaint.strokeWidth / 2f

        islandRect.set(0f, 0f, w, h)
        islandPath.reset()
        islandPath.addRoundRect(islandRect, radius, radius, Path.Direction.CW)

        canvas.drawRoundRect(islandRect, radius, radius, islandBgPaint)

        if (holdFillFraction > 0f && holdFillAlpha > 0f) {
            canvas.save()
            canvas.clipPath(islandPath)
            fillPaint.alpha = (0x66 * holdFillAlpha).toInt()
            canvas.drawRect(0f, 0f, w * holdFillFraction, h, fillPaint)
            canvas.restore()
        }

        super.onDraw(canvas)

        islandRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        val rimRadius = (radius - halfStroke).coerceAtLeast(0f)
        canvas.drawRoundRect(islandRect, rimRadius, rimRadius, islandRimPaint)
    }
}
