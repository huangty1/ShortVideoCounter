package com.shortvideo.counter.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.shortvideo.counter.data.DayBarPoint
import java.util.Locale

class UsageBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var bars: List<DayBarPoint> = emptyList()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1677FF")
        style = Paint.Style.FILL
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EEF2F7")
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E5E7EB")
        strokeWidth = resources.displayMetrics.density
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6B7280")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val maxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        textAlign = Paint.Align.RIGHT
    }

    private val rect = RectF()

    fun setBars(points: List<DayBarPoint>) {
        bars = points
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty() || width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val topPad = 18f * density
        val bottomPad = 22f * density
        val sidePad = 6f * density
        val chartHeight = (height - topPad - bottomPad).coerceAtLeast(20f)
        val chartBottom = topPad + chartHeight
        val chartWidth = (width - sidePad * 2f).coerceAtLeast(20f)

        val maxMillis = bars.maxOfOrNull { it.watchMillis }?.coerceAtLeast(60_000L) ?: 60_000L

        canvas.drawLine(sidePad, chartBottom, width - sidePad, chartBottom, linePaint)
        canvas.drawText(formatShortMax(maxMillis), width - sidePad, 12f * density, maxPaint)

        val n = bars.size
        val slotWidth = chartWidth / n.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceIn(4f * density, 22f * density)
        val radius = (barWidth / 2f).coerceAtMost(6f * density)

        for (i in 0 until n) {
            val point = bars[i]
            val cx = sidePad + slotWidth * (i + 0.5f)
            val left = cx - barWidth / 2f
            val right = cx + barWidth / 2f

            // Background track
            rect.set(left, topPad, right, chartBottom)
            canvas.drawRoundRect(rect, radius, radius, trackPaint)

            // Active bar
            if (point.watchMillis > 0L) {
                val ratio = (point.watchMillis.toFloat() / maxMillis.toFloat()).coerceIn(0.03f, 1f)
                val barTop = chartBottom - chartHeight * ratio
                rect.set(left, barTop, right, chartBottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }

            if (point.label.isNotEmpty()) {
                canvas.drawText(point.label, cx, height - 5f * density, labelPaint)
            }
        }
    }

    private fun formatShortMax(millis: Long): String {
        val totalMin = millis / 60_000.0
        return if (totalMin >= 60.0) {
            String.format(Locale.US, "%.1fh", totalMin / 60.0)
        } else {
            String.format(Locale.US, "%.0fm", totalMin)
        }
    }
}
