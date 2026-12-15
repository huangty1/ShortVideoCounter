package com.shortvideo.counter.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class RadialClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Mode {
        HOUR,
        MINUTE
    }

    var onTimeChanged: ((hour: Int, minute: Int) -> Unit)? = null
    var onDialInteractionStarted: (() -> Unit)? = null
    var onHourSelectionCommitted: (() -> Unit)? = null

    var hour: Int = 19
        private set
    var minute: Int = 0
        private set
    var mode: Mode = Mode.HOUR
        private set

    private val density = resources.displayMetrics.density
    private val ringHysteresisPx = 6f * density
    private val outerRatio = 0.80f
    private val innerRatio = 0.52f
    private val selectorRadiusPx = 20f * density
    private val innerSelectorRadiusPx = 17f * density

    private var displayAngleDeg: Float = hourToAngle(hour)
    private var displayRadiusRatio: Float = if (isInnerHour(hour)) innerRatio else outerRatio
    private var modeScale: Float = 1f
    private var modeAlpha: Float = 1f
    private var isDragging = false

    private var angleSettleAnimator: ValueAnimator? = null
    private var radiusAnimator: ValueAnimator? = null
    private var modeAnimator: ValueAnimator? = null

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private val dialBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.bg_segmented_track)
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.text_tertiary)
    }

    private val handLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.2f * density
        color = ContextCompat.getColor(context, R.color.accent_primary)
    }

    private val selectorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.accent_primary)
    }

    private val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.accent_primary)
    }

    private val minuteSubDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val outerLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val innerLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    private val textPrimaryColor = ContextCompat.getColor(context, R.color.text_primary)
    private val textSecondaryColor = ContextCompat.getColor(context, R.color.text_secondary)

    fun setTime(hour: Int, minute: Int) {
        this.hour = ((hour % 24) + 24) % 24
        this.minute = ((minute % 60) + 60) % 60
        syncVisualTargets(animate = false)
    }

    fun setMode(newMode: Mode, animate: Boolean = true) {
        if (mode == newMode) return
        mode = newMode
        angleSettleAnimator?.cancel()
        radiusAnimator?.cancel()
        modeAnimator?.cancel()

        val targetAngle = if (mode == Mode.HOUR) hourToAngle(hour) else minuteToAngle(minute)
        val targetRatio = if (mode == Mode.HOUR && isInnerHour(hour)) innerRatio else outerRatio
        displayAngleDeg = targetAngle
        displayRadiusRatio = targetRatio

        if (!animate || UiMotion.isReducedMotion(context)) {
            modeScale = 1f
            modeAlpha = 1f
            invalidate()
            return
        }

        modeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                val t = anim.animatedFraction
                modeScale = 0.93f + 0.07f * t
                modeAlpha = 0.35f + 0.65f * t
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        angleSettleAnimator?.cancel()
        radiusAnimator?.cancel()
        modeAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultSize = (264f * density).toInt()
        val w = resolveSize(defaultSize, widthMeasureSpec)
        val h = resolveSize(defaultSize, heightMeasureSpec)
        val size = min(w, h)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val dialRadius = min(w, h) / 2f - 4f * density
        if (dialRadius <= 0f) return

        canvas.drawCircle(cx, cy, dialRadius, dialBgPaint)

        canvas.save()
        if (modeScale != 1f) {
            canvas.scale(modeScale, modeScale, cx, cy)
        }

        val currentRadius = dialRadius * displayRadiusRatio
        val rad = Math.toRadians((displayAngleDeg - 90f).toDouble())
        val tipX = cx + (currentRadius * cos(rad)).toFloat()
        val tipY = cy + (currentRadius * sin(rad)).toFloat()

        val activeSelectorRadius = if (mode == Mode.HOUR && displayRadiusRatio < 0.66f) {
            innerSelectorRadiusPx
        } else {
            selectorRadiusPx
        }

        // Draw clock hand line stopping cleanly at the edge of the selector circle
        val distToTip = hypot(tipX - cx, tipY - cy)
        if (distToTip > activeSelectorRadius) {
            val stopX = cx + ((distToTip - activeSelectorRadius) * cos(rad)).toFloat()
            val stopY = cy + ((distToTip - activeSelectorRadius) * sin(rad)).toFloat()
            canvas.drawLine(cx, cy, stopX, stopY, handLinePaint)
        }
        canvas.drawCircle(cx, cy, 4f * density, centerDotPaint)
        canvas.drawCircle(tipX, tipY, activeSelectorRadius, selectorFillPaint)

        if (mode == Mode.MINUTE) {
            drawMinuteTicks(canvas, cx, cy, dialRadius)
            drawMinuteLabels(canvas, cx, cy, dialRadius * outerRatio)
            if (minute % 5 != 0) {
                canvas.drawCircle(tipX, tipY, 2.8f * density, minuteSubDotPaint)
            }
        } else {
            drawHourLabels(canvas, cx, cy, dialRadius * outerRatio, dialRadius * innerRatio)
        }

        canvas.restore()
    }

    private fun drawMinuteTicks(canvas: Canvas, cx: Float, cy: Float, dialRadius: Float) {
        val outerTickR = dialRadius * 0.96f
        for (i in 0 until 60) {
            val isMajor = i % 5 == 0
            val innerTickR = dialRadius * if (isMajor) 0.905f else 0.93f
            tickPaint.strokeWidth = if (isMajor) 1.5f * density else 1f * density
            tickPaint.alpha = ((if (isMajor) 115 else 50) * modeAlpha).toInt()
            val angleRad = Math.toRadians((i * 6f - 90f).toDouble())
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            canvas.drawLine(
                cx + innerTickR * cosA,
                cy + innerTickR * sinA,
                cx + outerTickR * cosA,
                cy + outerTickR * sinA,
                tickPaint
            )
        }
    }

    private fun drawMinuteLabels(canvas: Canvas, cx: Float, cy: Float, ringRadius: Float) {
        val metrics = outerLabelPaint.fontMetrics
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        for (i in 0 until 12) {
            val minVal = i * 5
            val angleRad = Math.toRadians((i * 30f - 90f).toDouble())
            val lx = cx + ringRadius * cos(angleRad).toFloat()
            val ly = cy + ringRadius * sin(angleRad).toFloat() + baselineOffset
            val isSelected = minute == minVal
            outerLabelPaint.color = if (isSelected) Color.WHITE else textPrimaryColor
            outerLabelPaint.alpha = (255 * modeAlpha).toInt()
            canvas.drawText(String.format("%02d", minVal), lx, ly, outerLabelPaint)
        }
    }

    private fun drawHourLabels(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerRingRadius: Float,
        innerRingRadius: Float
    ) {
        val outerMetrics = outerLabelPaint.fontMetrics
        val outerBaseline = -(outerMetrics.ascent + outerMetrics.descent) / 2f
        val innerMetrics = innerLabelPaint.fontMetrics
        val innerBaseline = -(innerMetrics.ascent + innerMetrics.descent) / 2f

        for (sector in 0 until 12) {
            val angleRad = Math.toRadians((sector * 30f - 90f).toDouble())
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()

            val outerHour = if (sector == 0) 12 else sector
            val outerSelected = hour == outerHour
            outerLabelPaint.color = if (outerSelected) Color.WHITE else textPrimaryColor
            outerLabelPaint.alpha = (255 * modeAlpha).toInt()
            canvas.drawText(
                outerHour.toString(),
                cx + outerRingRadius * cosA,
                cy + outerRingRadius * sinA + outerBaseline,
                outerLabelPaint
            )

            val innerHour = if (sector == 0) 0 else sector + 12
            val innerSelected = hour == innerHour
            innerLabelPaint.color = if (innerSelected) Color.WHITE else textSecondaryColor
            innerLabelPaint.alpha = ((if (innerSelected) 255 else 210) * modeAlpha).toInt()
            canvas.drawText(
                String.format("%02d", innerHour),
                cx + innerRingRadius * cosA,
                cy + innerRingRadius * sinA + innerBaseline,
                innerLabelPaint
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val dialRadius = min(width, height) / 2f - 4f * density
        if (dialRadius <= 0f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onDialInteractionStarted?.invoke()
                isDragging = true
                angleSettleAnimator?.cancel()
                updateFromFinger(event.x - cx, event.y - cy, dialRadius, isMove = false)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                updateFromFinger(event.x - cx, event.y - cy, dialRadius, isMove = true)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                settleHandToSnappedTick()
                if (event.actionMasked == MotionEvent.ACTION_UP && mode == Mode.HOUR) {
                    onHourSelectionCommitted?.invoke()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromFinger(dx: Float, dy: Float, dialRadius: Float, isMove: Boolean) {
        val fingerAngleDeg = (((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0) % 360.0 + 360.0) % 360.0).toFloat()

        // 1:1 direct pointer angle tracking while touching/dragging so hand always points toward finger.
        displayAngleDeg = fingerAngleDeg

        if (mode == Mode.HOUR) {
            val fingerDist = hypot(dx, dy)
            val threshold = dialRadius * 0.66f
            val currentlyInner = isInnerHour(hour)
            val useInner = if (isMove) {
                if (currentlyInner) {
                    fingerDist < threshold + ringHysteresisPx
                } else {
                    fingerDist < threshold - ringHysteresisPx
                }
            } else {
                fingerDist < threshold
            }

            val sector = (((fingerAngleDeg + 15f) % 360f) / 30f).toInt() % 12
            val newHour = if (useInner) {
                if (sector == 0) 0 else sector + 12
            } else {
                if (sector == 0) 12 else sector
            }

            val targetRatio = if (useInner) innerRatio else outerRatio
            animateRadiusRatioIfNeeded(targetRatio)

            if (newHour != hour) {
                hour = newHour
                vibrateTick(isHour = true)
                onTimeChanged?.invoke(hour, minute)
            }
        } else {
            val newMinute = (((fingerAngleDeg + 3f) % 360f) / 6f).toInt() % 60
            animateRadiusRatioIfNeeded(outerRatio)
            if (newMinute != minute) {
                minute = newMinute
                vibrateTick(isHour = false)
                onTimeChanged?.invoke(hour, minute)
            }
        }
        invalidate()
    }

    private fun settleHandToSnappedTick() {
        val targetAngle = if (mode == Mode.HOUR) hourToAngle(hour) else minuteToAngle(minute)
        val delta = ((targetAngle - displayAngleDeg + 540f) % 360f) - 180f
        if (abs(delta) < 0.25f || UiMotion.isReducedMotion(context)) {
            displayAngleDeg = targetAngle
            invalidate()
            return
        }
        val startAngle = displayAngleDeg
        angleSettleAnimator?.cancel()
        angleSettleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 150L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                displayAngleDeg = (((startAngle + delta * anim.animatedFraction) % 360f) + 360f) % 360f
                invalidate()
            }
            start()
        }
    }

    private fun animateRadiusRatioIfNeeded(targetRatio: Float) {
        if (abs(displayRadiusRatio - targetRatio) < 0.001f) return
        if (UiMotion.isReducedMotion(context)) {
            displayRadiusRatio = targetRatio
            return
        }
        radiusAnimator?.cancel()
        val start = displayRadiusRatio
        radiusAnimator = ValueAnimator.ofFloat(start, targetRatio).apply {
            duration = 120L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                displayRadiusRatio = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun syncVisualTargets(animate: Boolean) {
        val targetAngle = if (mode == Mode.HOUR) hourToAngle(hour) else minuteToAngle(minute)
        val targetRatio = if (mode == Mode.HOUR && isInnerHour(hour)) innerRatio else outerRatio
        if (!animate) {
            displayAngleDeg = targetAngle
            displayRadiusRatio = targetRatio
            invalidate()
        } else {
            animateRadiusRatioIfNeeded(targetRatio)
            settleHandToSnappedTick()
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateTick(isHour: Boolean) {
        runCatching {
            val vib = vibrator ?: run {
                performHapticFeedback(
                    if (isHour) HapticFeedbackConstants.KEYBOARD_TAP else HapticFeedbackConstants.CLOCK_TICK
                )
                return
            }
            if (!vib.hasVibrator()) return

            val effect = buildMechanicalTickEffect(vib, isHour)
            if (effect == null) {
                performHapticFeedback(
                    if (isHour) HapticFeedbackConstants.KEYBOARD_TAP else HapticFeedbackConstants.CLOCK_TICK
                )
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                vib.vibrate(effect, attrs)
            } else {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                vib.vibrate(effect, attrs)
            }
        }
    }

    private fun isXiaomiLraTable(): Boolean {
        val m = Build.MANUFACTURER.orEmpty()
        val b = Build.BRAND.orEmpty()
        return m.equals("Xiaomi", ignoreCase = true) ||
            b.equals("Xiaomi", ignoreCase = true) ||
            b.equals("Redmi", ignoreCase = true) ||
            b.equals("POCO", ignoreCase = true)
    }

    private fun buildMechanicalTickEffect(vib: Vibrator, isHour: Boolean): VibrationEffect? {
        val preferredEffect = if (isXiaomiLraTable()) {
            if (isHour) VibrationEffect.EFFECT_TICK else VibrationEffect.EFFECT_HEAVY_CLICK
        } else {
            if (isHour) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (vib.areAllEffectsSupported(preferredEffect) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES) {
                return VibrationEffect.createPredefined(preferredEffect)
            }
            if (vib.areAllEffectsSupported(VibrationEffect.EFFECT_CLICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES) {
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }
            return null
        }
        return VibrationEffect.createPredefined(preferredEffect)
    }

    private fun hourToAngle(h: Int): Float = ((h % 12) * 30f)

    private fun minuteToAngle(m: Int): Float = ((m % 60) * 6f)

    private fun isInnerHour(h: Int): Boolean = h == 0 || h in 13..23
}
