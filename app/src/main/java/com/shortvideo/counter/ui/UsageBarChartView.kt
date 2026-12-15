package com.shortvideo.counter.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R
import com.shortvideo.counter.data.DayBarPoint
import com.shortvideo.counter.data.StatsRepository
import java.util.Locale
import kotlin.math.abs

class UsageBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var bars: List<DayBarPoint> = emptyList()
    private var dailyAverageMillis: Long = 0L
    private var todayDateKey: String = ""

    private var startRatios: FloatArray = FloatArray(0)
    private var displayedRatios: FloatArray = FloatArray(0)
    private var targetRatios: FloatArray = FloatArray(0)
    private var heightAnimator: ValueAnimator? = null

    private var selectedIndex: Int = -1
    private var touchDownX: Float = 0f
    private var touchDownY: Float = 0f
    private var isScrubbing: Boolean = false
    private var initialSelectedOnDown: Int = -1
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val colorBar = ContextCompat.getColor(context, R.color.chart_bar)
    private val colorBarToday = ContextCompat.getColor(context, R.color.chart_bar_today)
    private val colorTrack = ContextCompat.getColor(context, R.color.chart_track)
    private val colorTrackFuture = ContextCompat.getColor(context, R.color.chart_track_future)
    private val colorTextPrimary = ContextCompat.getColor(context, R.color.text_primary)
    private val colorTextSecondary = ContextCompat.getColor(context, R.color.text_secondary)
    private val colorAvgLine = ContextCompat.getColor(context, R.color.chart_avg_line)
    private val colorDivider = ContextCompat.getColor(context, R.color.divider_subtle)
    private val colorTooltipBg = ContextCompat.getColor(context, R.color.chart_tooltip_bg)
    private val colorTooltipText = ContextCompat.getColor(context, R.color.chart_tooltip_text)

    private val density = resources.displayMetrics.density

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorDivider
        strokeWidth = density
    }
    private val avgLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorAvgLine
        alpha = 155
        strokeWidth = 1.2f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val avgLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorAvgLine
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        textAlign = Paint.Align.RIGHT
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val maxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorTextSecondary
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        textAlign = Paint.Align.RIGHT
    }
    private val tooltipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorTooltipBg
        style = Paint.Style.FILL
    }
    private val tooltipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorTooltipText
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorTooltipBg
        alpha = 130
        strokeWidth = 1.2f * density
    }

    private val rect = RectF()
    private val tooltipRect = RectF()

    fun setBars(points: List<DayBarPoint>) {
        setData(points, dailyAverageMillis = 0L, todayDateKey = "", animate = false)
    }

    fun setData(
        points: List<DayBarPoint>,
        dailyAverageMillis: Long,
        todayDateKey: String,
        animate: Boolean
    ) {
        if (bars == points && this.dailyAverageMillis == dailyAverageMillis && this.todayDateKey == todayDateKey) {
            return
        }

        val sizeChanged = bars.size != points.size
        bars = points
        this.dailyAverageMillis = dailyAverageMillis
        this.todayDateKey = todayDateKey
        if (selectedIndex >= bars.size) {
            selectedIndex = -1
        }

        val maxMillis = computeMaxMillis(points, dailyAverageMillis)
        val newTargets = FloatArray(points.size) { i ->
            val ms = points[i].watchMillis
            if (ms > 0L) (ms.toFloat() / maxMillis.toFloat()).coerceIn(0.04f, 1f) else 0f
        }

        val shouldAnimate = animate && !UiMotion.isReducedMotion(context) && points.isNotEmpty()
        heightAnimator?.cancel()

        if (!shouldAnimate) {
            targetRatios = newTargets
            displayedRatios = newTargets.copyOf()
            startRatios = newTargets.copyOf()
            invalidate()
            return
        }

        startRatios = if (sizeChanged || displayedRatios.size != newTargets.size) {
            FloatArray(newTargets.size) { 0f }
        } else {
            displayedRatios.copyOf()
        }
        targetRatios = newTargets
        if (displayedRatios.size != newTargets.size) {
            displayedRatios = FloatArray(newTargets.size) { 0f }
        }

        heightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                for (i in targetRatios.indices) {
                    val s = startRatios[i]
                    val e = targetRatios[i]
                    displayedRatios[i] = s + (e - s) * t
                }
                invalidate()
            }
            start()
        }
    }

    fun clearSelection() {
        if (selectedIndex != -1) {
            selectedIndex = -1
            invalidate()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bars.isEmpty() || width <= 0) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
                isScrubbing = false
                initialSelectedOnDown = selectedIndex
                val idx = indexForX(event.x)
                if (idx != -1 && idx != selectedIndex) {
                    selectedIndex = idx
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - touchDownX)
                val dy = abs(event.y - touchDownY)
                if (!isScrubbing && dx > touchSlop && dx >= dy) {
                    isScrubbing = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isScrubbing) {
                    val idx = indexForX(event.x)
                    if (idx != -1 && idx != selectedIndex) {
                        selectedIndex = idx
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!isScrubbing) {
                    val idx = indexForX(event.x)
                    if (idx == -1 || idx == initialSelectedOnDown) {
                        clearSelection()
                    }
                }
                isScrubbing = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isScrubbing = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty() || width <= 0 || height <= 0) return

        val topPad = 30f * density
        val bottomPad = 22f * density
        val sidePad = 6f * density
        val chartHeight = (height - topPad - bottomPad).coerceAtLeast(24f)
        val chartBottom = topPad + chartHeight
        val chartWidth = (width - sidePad * 2f).coerceAtLeast(20f)

        val maxMillis = computeMaxMillis(bars, dailyAverageMillis)

        // Baseline
        canvas.drawLine(sidePad, chartBottom, width - sidePad, chartBottom, linePaint)

        // Top scale label (hidden while tooltip is active so top band stays uncluttered)
        if (selectedIndex < 0) {
            canvas.drawText(formatShortDuration(maxMillis), width - sidePad, 14f * density, maxPaint)
        }

        val n = bars.size
        val slotWidth = chartWidth / n.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceIn(4f * density, 22f * density)
        val radius = (barWidth / 2f).coerceAtMost(6f * density)

        var selectedCenterX = 0f
        var selectedBarTop = chartBottom

        for (i in 0 until n) {
            val point = bars[i]
            val cx = sidePad + slotWidth * (i + 0.5f)
            val left = cx - barWidth / 2f
            val right = cx + barWidth / 2f
            val isToday = todayDateKey.isNotEmpty() && point.dateKey == todayDateKey
            val isFuture = todayDateKey.isNotEmpty() && point.dateKey > todayDateKey
            val isSelected = i == selectedIndex

            // Track
            trackPaint.color = if (isFuture) colorTrackFuture else colorTrack
            trackPaint.alpha = if (selectedIndex >= 0 && !isSelected) 130 else 255
            rect.set(left, topPad, right, chartBottom)
            canvas.drawRoundRect(rect, radius, radius, trackPaint)

            // Active bar
            val ratio = displayedRatios.getOrElse(i) { 0f }
            if (ratio > 0f) {
                val barTop = chartBottom - chartHeight * ratio
                barPaint.color = if (isToday) colorBarToday else colorBar
                barPaint.alpha = if (selectedIndex >= 0 && !isSelected) 90 else 255
                rect.set(left, barTop, right, chartBottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
                if (isSelected) {
                    selectedCenterX = cx
                    selectedBarTop = barTop
                }
            } else if (isSelected) {
                selectedCenterX = cx
                selectedBarTop = chartBottom
            }

            if (point.label.isNotEmpty()) {
                labelPaint.color = when {
                    isSelected || isToday -> colorTextPrimary
                    else -> colorTextSecondary
                }
                labelPaint.typeface = if (isSelected || isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                canvas.drawText(point.label, cx, height - 5f * density, labelPaint)
            }
        }

        // Daily average dashed reference line
        if (dailyAverageMillis > 0L) {
            val avgRatio = (dailyAverageMillis.toFloat() / maxMillis.toFloat()).coerceIn(0f, 1f)
            val avgY = chartBottom - chartHeight * avgRatio
            canvas.drawLine(sidePad, avgY, width - sidePad, avgY, avgLinePaint)
            if (selectedIndex < 0) {
                val avgLabel = "日均 ${formatShortDuration(dailyAverageMillis)}"
                val labelY = (avgY - 4f * density).coerceAtLeast(topPad + 10f * density)
                canvas.drawText(avgLabel, width - sidePad, labelY, avgLabelPaint)
            }
        }

        // Selected bar tooltip
        if (selectedIndex in bars.indices) {
            val selected = bars[selectedIndex]
            val dateTitle = formatShortDate(selected.dateKey)
            val durationText = StatsRepository.formatDuration(selected.watchMillis / 1000L)
            val tooltipText = "$dateTitle · $durationText"

            val textW = tooltipTextPaint.measureText(tooltipText)
            val pillW = textW + 18f * density
            val pillH = 22f * density
            val pillTop = 2f * density
            val pillBottom = pillTop + pillH
            val halfW = pillW / 2f
            val clampedCx = selectedCenterX.coerceIn(sidePad + halfW, width - sidePad - halfW)

            canvas.drawLine(selectedCenterX, pillBottom, selectedCenterX, selectedBarTop, stemPaint)
            tooltipRect.set(clampedCx - halfW, pillTop, clampedCx + halfW, pillBottom)
            canvas.drawRoundRect(tooltipRect, pillH / 2f, pillH / 2f, tooltipBgPaint)

            val fm = tooltipTextPaint.fontMetrics
            val textY = tooltipRect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(tooltipText, clampedCx, textY, tooltipTextPaint)
        }
    }

    override fun onDetachedFromWindow() {
        heightAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun indexForX(x: Float): Int {
        if (bars.isEmpty() || width <= 0) return -1
        val sidePad = 6f * density
        val chartWidth = (width - sidePad * 2f).coerceAtLeast(20f)
        val slotWidth = chartWidth / bars.size.toFloat()
        val raw = ((x - sidePad) / slotWidth).toInt()
        return raw.coerceIn(0, bars.size - 1)
    }

    private fun computeMaxMillis(points: List<DayBarPoint>, avgMillis: Long): Long {
        val barMax = points.maxOfOrNull { it.watchMillis } ?: 0L
        return maxOf(barMax, avgMillis, 60_000L)
    }

    private fun formatShortDuration(millis: Long): String {
        val totalSec = millis / 1000.0
        val totalMin = millis / 60_000.0
        return when {
            totalMin >= 60.0 -> String.format(Locale.US, "%.1fh", totalMin / 60.0)
            totalMin >= 1.0 -> String.format(Locale.US, "%.0fm", totalMin)
            else -> String.format(Locale.US, "%.0fs", totalSec)
        }
    }

    private fun formatShortDate(dateKey: String): String {
        val parts = dateKey.split("-")
        return if (parts.size == 3) "${parts[1]}/${parts[2]}" else dateKey
    }
}
