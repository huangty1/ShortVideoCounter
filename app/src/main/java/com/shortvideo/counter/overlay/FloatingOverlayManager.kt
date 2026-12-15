package com.shortvideo.counter.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.DisplayCutout
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.model.Platform
import com.shortvideo.counter.ui.UiMotion
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingOverlayManager(
    private val context: Context,
    private val repository: StatsRepository,
    private val allowAccessibilityOverlay: Boolean,
    private val onManualResetRequested: () -> Unit
) {
    private data class IslandGeometry(
        val screenWidth: Int,
        val screenHeight: Int,
        val isPortrait: Boolean,
        val hasCenterCutout: Boolean,
        val topYPx: Int,
        val offsetXPx: Int,
        val cameraGapPx: Int,
        val compactHeightPx: Int,
        val compactWidthPx: Int,
        val expandedWidthPx: Int,
        val compactCornerPx: Float,
        val expandedCornerPx: Float
    )

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var pillRoot: View? = null
    private var pillCard: FloatingPillLayout? = null
    private var compactRowView: LinearLayout? = null
    private var cutoutSpacerView: View? = null
    private var dotView: View? = null
    private var platformLabelView: TextView? = null
    private var countTextView: TextView? = null
    private var statsTextView: TextView? = null
    private var expandedRowView: LinearLayout? = null
    private var expandedDurationView: TextView? = null
    private var expandedCountView: TextView? = null
    private var expandedHintView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentGeometry: IslandGeometry? = null

    private var isShowing = false
    private var isExiting = false
    private var isExpanded = false
    private var morphFraction = 0f
    private var isStudyMode = false
    private var isStudyIdlePaused = false
    private var isPendingLockMode = false
    private var lastPlatform: Platform? = null
    private var lastMillis: Long = 0L
    private var lastCount: Int = 0
    private var studyRemainingMillis: Long = 0L
    private var isActivelyCounting: Boolean = true
    private var isResetFlash = false
    private var flashText: String? = null

    private var lastRenderedDotColor: Int? = null
    private var currentDotColor: Int = ContextCompat.getColor(context, R.color.pill_dot_idle)
    private var dotColorAnimator: ValueAnimator? = null
    private var morphAnimator: ValueAnimator? = null
    private var holdAnimator: ValueAnimator? = null
    private var holdCancelAnimator: ValueAnimator? = null
    private var lastRenderedLabelText: String = ""
    private var lastRenderedCompactCount: String = ""
    private var lastRenderedStatsText: String = ""
    private var lastRenderedExpandedDuration: String = ""
    private var lastRenderedExpandedCount: String = ""
    private var lastRenderedPlatform: Platform? = null
    private var lastRenderedCount: Int = -1

    private val hidePreviewRunnable = Runnable { hide() }
    private val autoCollapseRunnable = Runnable { setExpanded(expanded = false, animate = true) }
    private val clearFlashRunnable = Runnable {
        isResetFlash = false
        flashText = null
        renderCurrentState()
    }

    fun canShowOverlay(): Boolean {
        return Settings.canDrawOverlays(context) || allowAccessibilityOverlay
    }

    fun show(
        platform: Platform?,
        watchMillis: Long,
        videoCount: Int,
        isActive: Boolean = true,
        isPendingLock: Boolean = false
    ) {
        isStudyMode = false
        isPendingLockMode = isPendingLock
        lastPlatform = platform
        lastMillis = watchMillis
        lastCount = videoCount
        isActivelyCounting = isActive

        if (isExiting) {
            isExiting = false
            val card = pillCard
            if (card != null) {
                card.animate().cancel()
                if (UiMotion.isReducedMotion(context)) {
                    card.alpha = 1f
                    card.scaleX = 1f
                    card.scaleY = 1f
                } else {
                    card.pivotX = (card.width.takeIf { it > 0 } ?: currentGeometry?.compactWidthPx ?: 200) / 2f
                    card.pivotY = (currentGeometry?.compactHeightPx ?: 120) / 2f
                    card.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(UiMotion.EASE_OUT_STRONG)
                        .start()
                }
            }
            onDisplayMetricsChanged()
        } else if (!isShowing) {
            if (!attachView()) return
        } else {
            onDisplayMetricsChanged()
        }
        renderCurrentState()
    }

    fun update(
        platform: Platform?,
        watchMillis: Long,
        videoCount: Int,
        isActive: Boolean = isActivelyCounting,
        isPendingLock: Boolean = isPendingLockMode
    ) {
        isStudyMode = false
        isPendingLockMode = isPendingLock
        lastPlatform = platform
        lastMillis = watchMillis
        lastCount = videoCount
        isActivelyCounting = isActive
        if (isShowing) {
            onDisplayMetricsChanged()
            renderCurrentState()
        }
    }

    fun showStudyCountdown(remainingMillis: Long, isStudying: Boolean, isIdlePaused: Boolean = false) {
        isStudyMode = true
        isPendingLockMode = false
        isStudyIdlePaused = isIdlePaused
        lastPlatform = null
        studyRemainingMillis = remainingMillis.coerceAtLeast(0L)
        isActivelyCounting = isStudying

        if (isExiting) {
            isExiting = false
            val card = pillCard
            if (card != null) {
                card.animate().cancel()
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
            }
            onDisplayMetricsChanged()
        } else if (!isShowing) {
            if (!attachView()) return
        } else {
            onDisplayMetricsChanged()
        }
        renderCurrentState()
    }

    fun onDisplayMetricsChanged() {
        val params = layoutParams ?: return
        val root = pillRoot ?: return
        val newGeom = computeIslandGeometry()
        val prevGeom = currentGeometry
        if (prevGeom == newGeom) return

        val orientationChanged = prevGeom != null && prevGeom.isPortrait != newGeom.isPortrait
        currentGeometry = newGeom
        if (orientationChanged && isExpanded) {
            setExpanded(expanded = false, animate = false)
        }
        applyGeometryToViews(newGeom)
        params.x = newGeom.offsetXPx
        params.y = newGeom.topYPx
        if (isShowing) {
            runCatching { windowManager.updateViewLayout(root, params) }
        }
    }

    fun showPreview(durationMs: Long = 5000L): Boolean {
        if (!canShowOverlay()) return false
        mainHandler.removeCallbacks(hidePreviewRunnable)
        val status = repository.getLiveStatus()
        val previewPlatform = status.activePlatform ?: Platform.DOUYIN
        val (overlayMs, overlayCnt) = repository.getOverlayPlatformStats(previewPlatform)
        show(previewPlatform, overlayMs, overlayCnt)
        mainHandler.postDelayed(hidePreviewRunnable, durationMs)
        return true
    }

    fun flashMessage(message: String, durationMs: Long = 1800L) {
        if (!isShowing || isExiting) {
            if (isExiting) {
                show(lastPlatform, lastMillis, lastCount, isActivelyCounting)
            } else if (!attachView()) {
                return
            }
        }
        isResetFlash = false
        flashText = message
        renderCurrentState()
        mainHandler.removeCallbacks(clearFlashRunnable)
        mainHandler.postDelayed(clearFlashRunnable, durationMs)
    }

    fun hide(immediate: Boolean = false) {
        mainHandler.removeCallbacks(hidePreviewRunnable)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.removeCallbacks(clearFlashRunnable)
        dotColorAnimator?.cancel()
        morphAnimator?.cancel()
        holdAnimator?.cancel()
        holdCancelAnimator?.cancel()

        val root = pillRoot ?: return
        val card = pillCard
        if (!isShowing && !isExiting) return

        if (immediate || card == null || UiMotion.isReducedMotion(context)) {
            card?.animate()?.cancel()
            removeAttachedView(root)
            return
        }

        if (isExiting) return
        isExiting = true
        val geom = currentGeometry ?: computeIslandGeometry()
        card.animate().cancel()
        card.pivotX = (card.width.takeIf { it > 0 } ?: geom.compactWidthPx) / 2f
        card.pivotY = geom.compactHeightPx / 2f
        card.animate()
            .alpha(0f)
            .scaleX(0.45f)
            .scaleY(0.85f)
            .setDuration(160L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .withEndAction {
                if (isExiting) {
                    removeAttachedView(root)
                }
            }
            .start()
    }

    private fun removeAttachedView(root: View) {
        isExiting = false
        isExpanded = false
        morphFraction = 0f
        isStudyMode = false
        isStudyIdlePaused = false
        isPendingLockMode = false
        if (isShowing) {
            runCatching { windowManager.removeViewImmediate(root) }
            isShowing = false
        }
        resetRenderCache()
    }

    private fun resetRenderCache() {
        lastRenderedDotColor = null
        lastRenderedLabelText = ""
        lastRenderedCompactCount = ""
        lastRenderedStatsText = ""
        lastRenderedExpandedDuration = ""
        lastRenderedExpandedCount = ""
        lastRenderedPlatform = null
        lastRenderedCount = -1
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachView(): Boolean {
        val windowType = when {
            Settings.canDrawOverlays(context) -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            allowAccessibilityOverlay -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else -> return false
        }

        if (pillRoot == null) {
            val view = LayoutInflater.from(context).inflate(R.layout.view_floating_pill, null)
            pillCard = view.findViewById(R.id.pillCard)
            compactRowView = view.findViewById(R.id.islandCompactRow)
            cutoutSpacerView = view.findViewById(R.id.islandCutoutSpacer)
            dotView = view.findViewById(R.id.pillStatusDot)
            platformLabelView = view.findViewById(R.id.pillPlatformLabel)
            countTextView = view.findViewById(R.id.pillCountText)
            statsTextView = view.findViewById(R.id.pillStatsText)
            expandedRowView = view.findViewById(R.id.islandExpandedRow)
            expandedDurationView = view.findViewById(R.id.islandExpandedDuration)
            expandedCountView = view.findViewById(R.id.islandExpandedCount)
            expandedHintView = view.findViewById(R.id.islandExpandedHint)
            setupTouchListener(view)
            pillRoot = view
        }

        val geom = computeIslandGeometry()
        currentGeometry = geom
        isExpanded = false
        morphFraction = 0f
        applyGeometryToViews(geom)

        val card = pillCard
        if (card != null) {
            card.animate().cancel()
            card.holdFillFraction = 0f
            card.holdFillAlpha = 0f
            card.pivotX = geom.compactWidthPx / 2f
            card.pivotY = geom.compactHeightPx / 2f
            if (UiMotion.isReducedMotion(context)) {
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
            } else {
                card.alpha = 0f
                card.scaleX = 0.45f
                card.scaleY = 0.85f
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = geom.offsetXPx
            y = geom.topYPx
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
        layoutParams = params

        val attached = runCatching {
            windowManager.addView(pillRoot, params)
            isShowing = true
            isExiting = false
            true
        }.getOrDefault(false)

        if (attached && card != null && !UiMotion.isReducedMotion(context)) {
            card.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(UiMotion.EASE_OUT_STRONG)
                .start()
        }
        return attached
    }

    private fun computeIslandGeometry(): IslandGeometry {
        val density = context.resources.displayMetrics.density
        val screenWidth: Int
        val screenHeight: Int
        val cutout: DisplayCutout?

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            screenWidth = metrics.bounds.width().coerceAtLeast(1)
            screenHeight = metrics.bounds.height().coerceAtLeast(1)
            cutout = metrics.windowInsets.displayCutout
        } else {
            val metrics = context.resources.displayMetrics
            screenWidth = metrics.widthPixels.coerceAtLeast(1)
            screenHeight = metrics.heightPixels.coerceAtLeast(1)
            @Suppress("DEPRECATION")
            cutout = windowManager.defaultDisplay?.cutout
        }

        val isPortrait = screenHeight >= screenWidth
        val topRect: Rect? = cutout?.boundingRectTop
        val centerCutoutRect = if (isPortrait &&
            topRect != null &&
            !topRect.isEmpty &&
            abs(topRect.centerX() - screenWidth / 2) <= (screenWidth * 0.12f).roundToInt()
        ) {
            topRect
        } else {
            null
        }

        return if (centerCutoutRect != null) {
            val compactH = dp(35f, density)
            val topY = (centerCutoutRect.bottom - compactH - dp(1f, density)).coerceIn(dp(6f, density), dp(14f, density))
            val gap = (centerCutoutRect.width() + dp(12f, density)).coerceAtLeast(dp(30f, density))
            val compactW = (dp(98f, density) * 2 + gap).coerceAtMost((screenWidth * 0.78f).roundToInt())
            val expandedW = (screenWidth - dp(32f, density)).coerceAtMost(dp(340f, density))
            IslandGeometry(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                isPortrait = true,
                hasCenterCutout = true,
                topYPx = topY,
                offsetXPx = centerCutoutRect.centerX() - screenWidth / 2,
                cameraGapPx = gap,
                compactHeightPx = compactH,
                compactWidthPx = compactW,
                expandedWidthPx = expandedW.coerceAtLeast(compactW),
                compactCornerPx = compactH / 2f,
                expandedCornerPx = dp(26f, density).toFloat()
            )
        } else {
            val compactH = dp(32f, density)
            val topY = dp(8f, density)
            val compactW = dp(196f, density).coerceAtMost((screenWidth * 0.65f).roundToInt())
            val expandedW = (screenWidth - dp(40f, density)).coerceAtMost(dp(340f, density))
            IslandGeometry(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                isPortrait = isPortrait,
                hasCenterCutout = false,
                topYPx = topY,
                offsetXPx = 0,
                cameraGapPx = 0,
                compactHeightPx = compactH,
                compactWidthPx = compactW,
                expandedWidthPx = expandedW.coerceAtLeast(compactW),
                compactCornerPx = compactH / 2f,
                expandedCornerPx = dp(24f, density).toFloat()
            )
        }
    }

    private fun applyGeometryToViews(geom: IslandGeometry) {
        compactRowView?.let { row ->
            row.layoutParams = row.layoutParams.apply {
                height = geom.compactHeightPx
            }
        }
        cutoutSpacerView?.let { spacer ->
            spacer.layoutParams = spacer.layoutParams.apply {
                width = geom.cameraGapPx
            }
        }
        applyMorphProgress(morphFraction, geom)
    }

    private fun applyMorphProgress(t: Float, geom: IslandGeometry) {
        val clamped = t.coerceIn(0f, 1f)
        morphFraction = clamped
        val card = pillCard ?: return
        val expRow = expandedRowView ?: return

        val widthPx = (geom.compactWidthPx + (geom.expandedWidthPx - geom.compactWidthPx) * clamped).roundToInt()
        val radiusPx = geom.compactCornerPx + (geom.expandedCornerPx - geom.compactCornerPx) * clamped

        card.layoutParams = card.layoutParams.apply { width = widthPx }
        card.cornerRadiusPx = radiusPx

        if (clamped <= 0.01f) {
            expRow.visibility = View.GONE
            expRow.alpha = 0f
            expRow.layoutParams = expRow.layoutParams.apply { height = 0 }
        } else {
            val wSpec = View.MeasureSpec.makeMeasureSpec(geom.expandedWidthPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            expRow.measure(wSpec, hSpec)
            val targetExpH = expRow.measuredHeight.coerceAtLeast(1)
            expRow.visibility = View.VISIBLE
            expRow.layoutParams = expRow.layoutParams.apply {
                height = (targetExpH * clamped).roundToInt().coerceAtLeast(1)
            }
            expRow.alpha = ((clamped - 0.15f) / 0.85f).coerceIn(0f, 1f)
        }
        card.requestLayout()
    }

    private fun setExpanded(expanded: Boolean, animate: Boolean) {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (expanded) {
            mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_DELAY_MS)
        }
        if (isExpanded == expanded && morphAnimator?.isRunning != true) return
        isExpanded = expanded
        renderCurrentState()

        val geom = currentGeometry ?: computeIslandGeometry().also { currentGeometry = it }
        val targetT = if (expanded) 1f else 0f
        morphAnimator?.cancel()

        if (!animate || UiMotion.isReducedMotion(context)) {
            applyMorphProgress(targetT, geom)
            return
        }

        val startT = morphFraction
        val baseDuration = if (expanded) 240L else 180L
        val scaledDuration = (baseDuration * abs(targetT - startT)).roundToInt().toLong().coerceAtLeast(60L)
        morphAnimator = ValueAnimator.ofFloat(startT, targetT).apply {
            duration = scaledDuration
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                if (!isShowing) {
                    cancel()
                    return@addUpdateListener
                }
                applyMorphProgress(anim.animatedValue as Float, currentGeometry ?: geom)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (isShowing) {
                        val row = expandedRowView
                        if (targetT >= 1f && row != null) {
                            row.layoutParams = row.layoutParams.apply { height = LinearLayout.LayoutParams.WRAP_CONTENT }
                            row.alpha = 1f
                        }
                    }
                }
            })
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchListener(root: View) {
        var touchDownX = 0f
        var touchDownY = 0f
        var downTimeMs = 0L
        var moved = false
        var swipeTriggered = false
        var longPressed = false
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        val swipeThresholdPx = dp(18f, context.resources.displayMetrics.density).toFloat()

        val triggerReset = {
            if (!moved && isShowing) {
                longPressed = true
                root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val card = pillCard
                if (card != null) {
                    holdCancelAnimator?.cancel()
                    if (UiMotion.isReducedMotion(context)) {
                        card.holdFillAlpha = 0f
                        card.holdFillFraction = 0f
                    } else {
                        val startAlpha = card.holdFillAlpha
                        holdCancelAnimator = ValueAnimator.ofFloat(startAlpha, 0f).apply {
                            duration = 160L
                            interpolator = UiMotion.EASE_OUT_STRONG
                            addUpdateListener { anim ->
                                card.holdFillAlpha = anim.animatedValue as Float
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    card.holdFillFraction = 0f
                                }
                            })
                            start()
                        }
                    }
                }
                isResetFlash = true
                onManualResetRequested()
                renderCurrentState()
                mainHandler.removeCallbacks(clearFlashRunnable)
                mainHandler.postDelayed(clearFlashRunnable, 1000L)
            }
        }

        val startHoldFillRunnable = Runnable {
            if (moved || !isShowing || isStudyMode || isPendingLockMode) return@Runnable
            val card = pillCard ?: return@Runnable
            holdAnimator?.cancel()
            holdCancelAnimator?.cancel()
            card.holdFillAlpha = 1f
            card.holdFillFraction = 0f

            holdAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 670L
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val progress = anim.animatedValue as Float
                    card.holdFillFraction = progress
                    if (progress >= 1f && !longPressed && !moved && isShowing) {
                        triggerReset()
                    }
                }
                start()
            }
        }

        val cancelHoldVisual = {
            mainHandler.removeCallbacks(startHoldFillRunnable)
            holdAnimator?.cancel()
            holdCancelAnimator?.cancel()
            val card = pillCard
            if (card != null && (card.holdFillFraction > 0f || card.holdFillAlpha > 0f)) {
                if (UiMotion.isReducedMotion(context)) {
                    card.holdFillFraction = 0f
                    card.holdFillAlpha = 0f
                } else {
                    val startFraction = card.holdFillFraction
                    val startAlpha = card.holdFillAlpha
                    holdCancelAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                        duration = 160L
                        interpolator = UiMotion.EASE_OUT_STRONG
                        addUpdateListener { anim ->
                            val t = anim.animatedValue as Float
                            card.holdFillFraction = startFraction * t
                            card.holdFillAlpha = startAlpha * t
                        }
                        start()
                    }
                }
            }
        }

        root.setOnTouchListener { _, event ->
            val card = pillCard
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    holdAnimator?.cancel()
                    holdCancelAnimator?.cancel()
                    mainHandler.removeCallbacks(autoCollapseRunnable)
                    activePointerId = event.getPointerId(0)
                    touchDownX = event.rawX
                    touchDownY = event.rawY
                    downTimeMs = System.currentTimeMillis()
                    moved = false
                    swipeTriggered = false
                    longPressed = false

                    if (card != null && !UiMotion.isReducedMotion(context)) {
                        val geom = currentGeometry
                        card.pivotX = (card.width.takeIf { it > 0 } ?: geom?.compactWidthPx ?: 200) / 2f
                        card.pivotY = (geom?.compactHeightPx ?: 120) / 2f
                        card.animate()
                            .scaleX(0.97f)
                            .scaleY(0.97f)
                            .setDuration(100L)
                            .setInterpolator(UiMotion.EASE_OUT_STRONG)
                            .start()
                    }

                    mainHandler.removeCallbacks(startHoldFillRunnable)
                    mainHandler.postDelayed(startHoldFillRunnable, 180L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener true
                    val pointerIndex = event.findPointerIndex(activePointerId)
                    if (pointerIndex < 0) return@setOnTouchListener true

                    val dx = event.rawX - touchDownX
                    val dy = event.rawY - touchDownY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                        cancelHoldVisual()
                    }
                    if (!swipeTriggered && abs(dy) >= swipeThresholdPx && abs(dy) > abs(dx)) {
                        if (dy > 0f && !isExpanded) {
                            swipeTriggered = true
                            root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            setExpanded(expanded = true, animate = true)
                        } else if (dy < 0f && isExpanded) {
                            swipeTriggered = true
                            root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            setExpanded(expanded = false, animate = true)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    val liftedIndex = event.actionIndex
                    if (event.getPointerId(liftedIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!longPressed) {
                        cancelHoldVisual()
                    }
                    if (card != null && !isExiting) {
                        card.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(160L)
                            .setInterpolator(UiMotion.EASE_OUT_STRONG)
                            .start()
                    }
                    activePointerId = MotionEvent.INVALID_POINTER_ID

                    if (!moved && !longPressed && !swipeTriggered &&
                        event.actionMasked == MotionEvent.ACTION_UP &&
                        (System.currentTimeMillis() - downTimeMs) < 400L
                    ) {
                        root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        setExpanded(expanded = !isExpanded, animate = true)
                    } else if (isExpanded) {
                        mainHandler.removeCallbacks(autoCollapseRunnable)
                        mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_DELAY_MS)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun renderCurrentState() {
        val labelView = platformLabelView ?: return
        val countView = countTextView
        val statsView = statsTextView ?: return
        val dot = dotView ?: return
        val expDurView = expandedDurationView
        val expCountView = expandedCountView
        val expHintView = expandedHintView

        val targetDotColor = ContextCompat.getColor(
            context,
            when {
                isStudyMode -> if (isActivelyCounting) R.color.pill_dot_active else R.color.pill_dot_idle
                isPendingLockMode -> R.color.accent_orange
                lastPlatform != null && isActivelyCounting -> R.color.pill_dot_active
                else -> R.color.pill_dot_idle
            }
        )
        if (lastRenderedDotColor != targetDotColor) {
            val isFirstRender = lastRenderedDotColor == null
            lastRenderedDotColor = targetDotColor
            applyDotColor(dot, targetDotColor, animate = !isFirstRender)
        }

        val targetFlash = flashText
        if (targetFlash != null) {
            val flashLeft = lastPlatform?.shortLabel ?: context.getString(R.string.app_name)
            applyLabel(labelView, flashLeft)
            countView?.visibility = View.GONE
            applyStats(statsView, targetFlash)
            expDurView?.let { applyExpandedDuration(it, targetFlash) }
            expCountView?.visibility = View.GONE
            expHintView?.visibility = View.GONE
            return
        }

        if (isResetFlash) {
            val resetLeft = lastPlatform?.shortLabel ?: context.getString(R.string.app_name)
            val resetText = context.getString(R.string.pill_reset_flash)
            applyLabel(labelView, resetLeft)
            countView?.visibility = View.GONE
            applyStats(statsView, resetText)
            expDurView?.let { applyExpandedDuration(it, resetText) }
            expCountView?.visibility = View.GONE
            expHintView?.visibility = View.GONE
            return
        }

        if (isStudyMode) {
            val remainingText = StatsRepository.formatDurationTenths(studyRemainingMillis)
            val studyLabel = context.getString(
                when {
                    isActivelyCounting -> R.string.pill_study_active
                    isStudyIdlePaused -> R.string.pill_study_idle
                    else -> R.string.pill_study_paused
                }
            )
            applyLabel(labelView, studyLabel)
            countView?.visibility = View.GONE
            applyStats(statsView, remainingText)
            expDurView?.let { applyExpandedDuration(it, remainingText) }
            expCountView?.visibility = View.GONE
            expHintView?.visibility = View.GONE
            return
        }

        val shouldPulseCount = lastRenderedPlatform == lastPlatform &&
            lastRenderedCount >= 0 &&
            lastCount > lastRenderedCount &&
            !UiMotion.isReducedMotion(context)
        lastRenderedPlatform = lastPlatform
        lastRenderedCount = lastCount

        val duration = StatsRepository.formatDurationTenths(lastMillis)
        val countText = "${lastCount}个"
        val leftText = if (isPendingLockMode) {
            context.getString(R.string.pill_pending_lock)
        } else {
            lastPlatform?.shortLabel ?: context.getString(R.string.app_name)
        }
        applyLabel(labelView, leftText)
        if (countView != null) {
            if (countView.visibility != View.VISIBLE) {
                countView.visibility = View.VISIBLE
            }
            if (lastRenderedCompactCount != countText) {
                lastRenderedCompactCount = countText
                countView.text = countText
            }
        }
        applyStats(statsView, duration)

        expDurView?.let { applyExpandedDuration(it, duration) }
        if (expCountView != null) {
            expCountView.visibility = View.VISIBLE
            if (lastRenderedExpandedCount != countText) {
                lastRenderedExpandedCount = countText
                expCountView.text = countText
            }
        }
        expHintView?.visibility = if (isPendingLockMode) View.GONE else View.VISIBLE

        if (shouldPulseCount) {
            countView?.let { pulseTextView(it) }
            if (isExpanded && expCountView != null) {
                pulseTextView(expCountView)
            }
        }
    }

    private fun pulseTextView(view: TextView) {
        view.animate().cancel()
        view.animate()
            .scaleX(1.07f)
            .scaleY(1.07f)
            .setDuration(75L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(85L)
                    .setInterpolator(UiMotion.EASE_OUT_STRONG)
                    .start()
            }
            .start()
    }

    private fun applyDotColor(dot: View, targetColor: Int, animate: Boolean) {
        val drawable = dot.background?.mutate() as? GradientDrawable ?: return
        dotColorAnimator?.cancel()
        if (!animate || UiMotion.isReducedMotion(context)) {
            currentDotColor = targetColor
            drawable.setColor(targetColor)
            dot.background = drawable
            return
        }
        val startColor = currentDotColor
        dotColorAnimator = ValueAnimator.ofArgb(startColor, targetColor).apply {
            duration = 200L
            interpolator = UiMotion.EASE_OUT_STRONG
            addUpdateListener { anim ->
                val c = anim.animatedValue as Int
                currentDotColor = c
                drawable.setColor(c)
                dot.background = drawable
            }
            start()
        }
    }

    private fun applyLabel(labelView: TextView, text: String) {
        if (labelView.visibility != View.VISIBLE) {
            labelView.visibility = View.VISIBLE
        }
        if (lastRenderedLabelText != text) {
            lastRenderedLabelText = text
            labelView.text = text
        }
    }

    private fun applyStats(statsView: TextView, text: String) {
        if (lastRenderedStatsText != text) {
            lastRenderedStatsText = text
            statsView.text = text
        }
    }

    private fun applyExpandedDuration(view: TextView, text: String) {
        if (lastRenderedExpandedDuration != text) {
            lastRenderedExpandedDuration = text
            view.text = text
        }
    }

    private fun dp(value: Float, density: Float): Int = (value * density).roundToInt()

    companion object {
        private const val AUTO_COLLAPSE_DELAY_MS = 4200L
    }
}
