package com.shortvideo.counter.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.shortvideo.counter.R
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.lock.LockReason
import com.shortvideo.counter.lock.LockSnapshot
import com.shortvideo.counter.ui.RoundedProgressBarView
import com.shortvideo.counter.ui.UiMotion

/**
 * Full-screen system overlay blocking monitored short-video apps once the quota is hit
 * until the configured BuBeiDanCi study requirement is completed.
 */
class LockOverlayManager(
    private val context: Context,
    private val allowAccessibilityOverlay: Boolean,
    private val onOpenBuBei: () -> Unit,
    private val onGoHome: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val themedContext = ContextThemeWrapper(context, R.style.Theme_ShortVideoCounter)

    private var rootView: View? = null
    private var cardView: MaterialCardView? = null
    private var badgeView: TextView? = null
    private var reasonMetricView: TextView? = null
    private var countdownView: TextView? = null
    private var progressView: RoundedProgressBarView? = null

    private var isShowing = false
    private var isExiting = false
    private var lastReasonText = ""
    private var lastCountdownText = ""

    fun show(snapshot: LockSnapshot) {
        if (!Settings.canDrawOverlays(context) && !allowAccessibilityOverlay) return
        if (isShowing && !isExiting) {
            updateCardMaxWidth()
            render(snapshot, animateProgress = false)
            return
        }
        if (isExiting) {
            isExiting = false
            val root = rootView
            val card = cardView
            if (root != null && card != null) {
                root.animate().cancel()
                card.animate().cancel()
                root.alpha = 1f
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
            }
            updateCardMaxWidth()
        } else if (!attachView()) {
            return
        }
        render(snapshot, animateProgress = false)
    }

    fun onConfigurationChanged() {
        if (isShowing) {
            updateCardMaxWidth()
        }
    }

    fun update(snapshot: LockSnapshot) {
        if (!isShowing || isExiting) return
        render(snapshot, animateProgress = true)
    }

    fun isVisible(): Boolean = isShowing && !isExiting

    fun hide(immediate: Boolean = true) {
        val root = rootView ?: return
        val card = cardView
        if (!isShowing && !isExiting) return

        if (immediate || card == null || UiMotion.isReducedMotion(context)) {
            root.animate().cancel()
            card?.animate()?.cancel()
            detachView(root)
            return
        }

        if (isExiting) return
        isExiting = true
        root.animate().cancel()
        card.animate().cancel()
        root.animate()
            .alpha(0f)
            .setDuration(150L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .withEndAction {
                if (isExiting) {
                    detachView(root)
                }
            }
            .start()
        card.animate()
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(150L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .start()
    }

    private fun attachView(): Boolean {
        val windowType = when {
            Settings.canDrawOverlays(context) -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            allowAccessibilityOverlay -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else -> return false
        }

        if (rootView == null) {
            val view = LayoutInflater.from(themedContext).inflate(R.layout.view_lock_screen, null)
            cardView = view.findViewById(R.id.lockShieldCard)
            badgeView = view.findViewById(R.id.tvLockBadge)
            reasonMetricView = view.findViewById(R.id.tvLockReasonMetric)
            countdownView = view.findViewById(R.id.tvLockCountdown)
            progressView = view.findViewById(R.id.progressLockStudy)
            progressView?.setIndicatorColor(ContextCompat.getColor(context, R.color.accent_green))

            val openBtn = view.findViewById<MaterialButton>(R.id.btnLockOpenBuBei)
            val homeBtn = view.findViewById<MaterialButton>(R.id.btnLockGoHome)
            UiMotion.attachPressScale(openBtn)
            UiMotion.attachPressScale(homeBtn)
            openBtn.setOnClickListener { onOpenBuBei() }
            homeBtn.setOnClickListener { onGoHome() }

            view.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    onGoHome()
                    true
                } else {
                    false
                }
            }

            (badgeView?.background?.mutate() as? GradientDrawable)?.let {
                it.setColor(ContextCompat.getColor(context, R.color.accent_orange_bg))
                badgeView?.background = it
            }

            rootView = view
        }

        val root = rootView ?: return false
        val card = cardView
        root.animate().cancel()
        card?.animate()?.cancel()

        root.alpha = 1f
        card?.alpha = 1f
        if (UiMotion.isReducedMotion(context)) {
            card?.scaleX = 1f
            card?.scaleY = 1f
        } else {
            card?.scaleX = 0.97f
            card?.scaleY = 0.97f
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val attached = runCatching {
            windowManager.addView(root, params)
            isShowing = true
            isExiting = false
            true
        }.getOrDefault(false)

        if (attached) {
            updateCardMaxWidth()
            root.requestFocus()
            if (!UiMotion.isReducedMotion(context)) {
                card?.animate()
                    ?.scaleX(1f)
                    ?.scaleY(1f)
                    ?.setDuration(140L)
                    ?.setInterpolator(UiMotion.EASE_OUT_STRONG)
                    ?.start()
            }
        }
        return attached
    }

    private fun render(snapshot: LockSnapshot, animateProgress: Boolean) {
        val reasonText = when (snapshot.state.lockReason) {
            LockReason.DURATION_LIMIT -> "已看 ${StatsRepository.formatDuration(snapshot.state.cycleWatchMillis / 1000L)}"
            LockReason.NONE -> "已达上限"
        }
        if (lastReasonText != reasonText) {
            lastReasonText = reasonText
            reasonMetricView?.text = reasonText
        }

        val remainingSec = (snapshot.remainingStudyMillis + 999L) / 1000L
        val countdownText = StatsRepository.formatDuration(remainingSec)
        if (lastCountdownText != countdownText) {
            lastCountdownText = countdownText
            countdownView?.text = countdownText
        }

        progressView?.setProgress(snapshot.studyProgressFraction, animate = animateProgress)
    }

    private fun updateCardMaxWidth() {
        val card = cardView ?: return
        val metrics = context.resources.displayMetrics
        val horizontalPaddingPx = (40f * metrics.density).toInt()
        val maxCardWidthPx = (380f * metrics.density).toInt()
        val availableWidth = (metrics.widthPixels - horizontalPaddingPx).coerceAtLeast(200)
        val targetWidth = availableWidth.coerceAtMost(maxCardWidthPx)
        val lp = card.layoutParams ?: return
        if (lp.width != targetWidth) {
            lp.width = targetWidth
            card.layoutParams = lp
        }
    }

    private fun detachView(root: View) {
        isExiting = false
        if (isShowing) {
            runCatching { windowManager.removeViewImmediate(root) }
            isShowing = false
        }
        lastReasonText = ""
        lastCountdownText = ""
    }
}
