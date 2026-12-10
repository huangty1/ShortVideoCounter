package com.shortvideo.counter.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.model.Platform
import kotlin.math.abs

class FloatingOverlayManager(
    private val context: Context,
    private val repository: StatsRepository,
    private val allowAccessibilityOverlay: Boolean,
    private val onManualResetRequested: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var pillView: View? = null
    private var dotView: View? = null
    private var platformLabelView: TextView? = null
    private var statsTextView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isShowing = false
    private var isCompact = repository.isCompactOverlay()
    private var lastPlatform: Platform? = null
    private var lastMillis: Long = 0L
    private var lastCount: Int = 0
    private var isActivelyCounting: Boolean = true
    private var isResetFlash = false
    private var flashText: String? = null
    private var lastScreenWidth: Int = 0
    private var lastScreenHeight: Int = 0
    private var lastRenderedDotActive: Boolean? = null
    private var lastRenderedLabelVisible: Int = -1
    private var lastRenderedLabelText: String = ""
    private var lastRenderedStatsText: String = ""

    private val hidePreviewRunnable = Runnable { hide() }
    private val clearFlashRunnable = Runnable {
        isResetFlash = false
        flashText = null
        renderCurrentState()
    }

    fun canShowOverlay(): Boolean {
        return Settings.canDrawOverlays(context) || allowAccessibilityOverlay
    }

    fun show(platform: Platform?, watchMillis: Long, videoCount: Int, isActive: Boolean = true) {
        lastPlatform = platform
        lastMillis = watchMillis
        lastCount = videoCount
        isActivelyCounting = isActive

        if (!isShowing) {
            if (!attachView()) return
        } else {
            onDisplayMetricsChanged()
        }
        renderCurrentState()
    }

    fun update(platform: Platform?, watchMillis: Long, videoCount: Int, isActive: Boolean = isActivelyCounting) {
        lastPlatform = platform
        lastMillis = watchMillis
        lastCount = videoCount
        isActivelyCounting = isActive
        if (isShowing) {
            onDisplayMetricsChanged()
            renderCurrentState()
        }
    }

    fun onDisplayMetricsChanged() {
        val params = layoutParams ?: return
        val view = pillView ?: return
        val metrics = context.resources.displayMetrics
        if (metrics.widthPixels == lastScreenWidth && metrics.heightPixels == lastScreenHeight) return
        lastScreenWidth = metrics.widthPixels
        lastScreenHeight = metrics.heightPixels
        val pillWidth = view.width.takeIf { it > 0 } ?: 260
        val pillHeight = view.height.takeIf { it > 0 } ?: 110
        params.x = params.x.coerceIn(0, (metrics.widthPixels - pillWidth).coerceAtLeast(0))
        params.y = params.y.coerceIn(40, (metrics.heightPixels - pillHeight - 40).coerceAtLeast(40))
        if (isShowing) {
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    fun showPreview(durationMs: Long = 5000L): Boolean {
        if (!canShowOverlay()) return false
        mainHandler.removeCallbacks(hidePreviewRunnable)
        val status = repository.getLiveStatus()
        show(status.activePlatform ?: Platform.DOUYIN, status.watchMillis, status.videoCount)
        mainHandler.postDelayed(hidePreviewRunnable, durationMs)
        return true
    }

    fun flashMessage(message: String, durationMs: Long = 1800L) {
        if (!isShowing) {
            if (!attachView()) return
        }
        isResetFlash = false
        flashText = message
        renderCurrentState()
        mainHandler.removeCallbacks(clearFlashRunnable)
        mainHandler.postDelayed(clearFlashRunnable, durationMs)
    }

    fun hide() {
        mainHandler.removeCallbacks(hidePreviewRunnable)
        mainHandler.removeCallbacks(clearFlashRunnable)
        val view = pillView ?: return
        if (isShowing) {
            runCatching { windowManager.removeViewImmediate(view) }
            isShowing = false
        }
        lastRenderedDotActive = null
        lastRenderedLabelVisible = -1
        lastRenderedLabelText = ""
        lastRenderedStatsText = ""
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachView(): Boolean {
        val windowType = when {
            Settings.canDrawOverlays(context) -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            allowAccessibilityOverlay -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else -> return false
        }

        if (pillView == null) {
            val view = LayoutInflater.from(context).inflate(R.layout.view_floating_pill, null)
            dotView = view.findViewById(R.id.pillStatusDot)
            platformLabelView = view.findViewById(R.id.pillPlatformLabel)
            statsTextView = view.findViewById(R.id.pillStatsText)
            setupTouchListener(view)
            pillView = view
        }

        val metrics = context.resources.displayMetrics
        lastScreenWidth = metrics.widthPixels
        lastScreenHeight = metrics.heightPixels
        val defaultX = (metrics.widthPixels * 0.04f).toInt()
        val defaultY = (metrics.heightPixels * 0.14f).toInt()
        val (savedX, savedY) = repository.getOverlayPosition(defaultX, defaultY)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceIn(0, (metrics.widthPixels - 160).coerceAtLeast(0))
            y = savedY.coerceIn(60, (metrics.heightPixels - 180).coerceAtLeast(60))
        }
        layoutParams = params

        return runCatching {
            windowManager.addView(pillView, params)
            isShowing = true
            true
        }.getOrDefault(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchListener(view: View) {
        var initialX = 0
        var initialY = 0
        var touchDownX = 0f
        var touchDownY = 0f
        var downTimeMs = 0L
        var moved = false
        var longPressed = false

        val longPressRunnable = Runnable {
            if (!moved && isShowing) {
                longPressed = true
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                isResetFlash = true
                onManualResetRequested()
                renderCurrentState()
                mainHandler.removeCallbacks(clearFlashRunnable)
                mainHandler.postDelayed(clearFlashRunnable, 1000L)
            }
        }

        view.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            val metrics = context.resources.displayMetrics

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchDownX = event.rawX
                    touchDownY = event.rawY
                    downTimeMs = System.currentTimeMillis()
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, 650L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchDownX
                    val dy = event.rawY - touchDownY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        val maxX = (metrics.widthPixels - view.width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - view.height - 80).coerceAtLeast(80)
                        params.x = (initialX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (initialY + dy.toInt()).coerceIn(60, maxY)
                        if (isShowing) {
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (moved) {
                        repository.saveOverlayPosition(params.x, params.y)
                    } else if (!longPressed && (System.currentTimeMillis() - downTimeMs) < 400L) {
                        isCompact = !isCompact
                        repository.setCompactOverlay(isCompact)
                        renderCurrentState()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun renderCurrentState() {
        val labelView = platformLabelView ?: return
        val statsView = statsTextView ?: return
        val dot = dotView ?: return

        val dotActive = lastPlatform != null && isActivelyCounting
        if (lastRenderedDotActive != dotActive) {
            lastRenderedDotActive = dotActive
            val dotColorRes = if (dotActive) R.color.pill_dot_active else R.color.pill_dot_idle
            (dot.background as? GradientDrawable)?.setColor(ContextCompat.getColor(context, dotColorRes))
        }

        val targetFlash = flashText
        if (targetFlash != null) {
            applyLabel(labelView, View.GONE, "")
            applyStats(statsView, targetFlash)
            return
        }

        if (isResetFlash) {
            applyLabel(labelView, View.GONE, "")
            applyStats(statsView, context.getString(R.string.pill_reset_flash))
            return
        }

        val duration = StatsRepository.formatDurationTenths(lastMillis)
        if (isCompact) {
            applyLabel(labelView, View.GONE, "")
            applyStats(statsView, "$duration · $lastCount")
        } else {
            val platformName = lastPlatform?.shortLabel
            if (platformName != null) {
                applyLabel(labelView, View.VISIBLE, platformName)
            } else {
                applyLabel(labelView, View.GONE, "")
            }
            applyStats(statsView, "$duration · ${lastCount}个")
        }
    }

    private fun applyLabel(labelView: TextView, visibility: Int, text: String) {
        if (lastRenderedLabelVisible != visibility) {
            lastRenderedLabelVisible = visibility
            labelView.visibility = visibility
        }
        if (visibility == View.VISIBLE && lastRenderedLabelText != text) {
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
}
