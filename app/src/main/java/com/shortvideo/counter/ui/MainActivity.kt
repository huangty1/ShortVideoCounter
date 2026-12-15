package com.shortvideo.counter.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.shortvideo.counter.R
import com.shortvideo.counter.data.LiveStatus
import com.shortvideo.counter.data.StatsPeriod
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.databinding.ActivityMainBinding
import com.shortvideo.counter.lock.AppLockController
import com.shortvideo.counter.lock.BuBeiStudyDetector
import com.shortvideo.counter.lock.LockRepository
import com.shortvideo.counter.lock.LockSnapshot
import com.shortvideo.counter.model.Platform
import com.shortvideo.counter.overlay.FloatingOverlayManager
import com.shortvideo.counter.service.ShortVideoAccessibilityService
import java.util.EnumMap

class MainActivity : AppCompatActivity() {

    private data class PlatformRowHolder(
        val root: View,
        val dot: View,
        val name: TextView,
        val duration: TextView,
        val videos: TextView,
        val progress: RoundedProgressBarView
    )

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: StatsRepository
    private lateinit var lockRepository: LockRepository
    private lateinit var previewOverlayManager: FloatingOverlayManager

    private val platformRows = EnumMap<Platform, PlatformRowHolder>(Platform::class.java)
    private var currentRowOrder: List<Platform> = emptyList()
    private var currentPeriod: StatsPeriod = StatsPeriod.DAILY
    private var lastUiRefreshMs: Long = 0L

    private var userToggledPermissions: Boolean = false
    private var isPermissionsExpanded: Boolean = true
    private var isLockBodyExpanded: Boolean? = null
    private var suppressLockSwitchCallback: Boolean = false
    private var chartVisibilityAnimator: ValueAnimator? = null
    private var permVisibilityAnimator: ValueAnimator? = null
    private var lockVisibilityAnimator: ValueAnimator? = null

    private val statusListener: (LiveStatus) -> Unit = { status ->
        runOnUiThread {
            val now = SystemClock.elapsedRealtime()
            if (currentPeriod == StatsPeriod.DAILY || (now - lastUiRefreshMs) >= 500L) {
                lastUiRefreshMs = now
                renderLiveAndSummary(status, animateTransitions = false)
            }
        }
    }

    private val lockListener: (LockSnapshot) -> Unit = { snapshot ->
        runOnUiThread {
            renderLockCard(snapshot, animateProgress = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configureSystemBarAppearance()
        applySystemBarInsets()

        repository = StatsRepository.getInstance(this)
        lockRepository = LockRepository.getInstance(this)
        previewOverlayManager = FloatingOverlayManager(
            context = this,
            repository = repository,
            allowAccessibilityOverlay = false,
            onManualResetRequested = { repository.resetAllOverlay() }
        )

        initPlatformRows()
        initPlatformDots()
        setupControls()
    }

    override fun onStart() {
        super.onStart()
        repository.addListener(statusListener)
        lockRepository.addListener(lockListener)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
        renderLiveAndSummary(repository.getLiveStatus(), animateTransitions = false)
        renderLockCard(lockRepository.getSnapshot(), animateProgress = false)
    }

    override fun onStop() {
        repository.removeListener(statusListener)
        lockRepository.removeListener(lockListener)
        previewOverlayManager.hide(immediate = true)
        super.onStop()
    }

    override fun onDestroy() {
        chartVisibilityAnimator?.cancel()
        permVisibilityAnimator?.cancel()
        lockVisibilityAnimator?.cancel()
        super.onDestroy()
    }

    private fun configureSystemBarAppearance() {
        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isLight = nightMask != Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = isLight
        controller.isAppearanceLightNavigationBars = isLight
    }

    private fun applySystemBarInsets() {
        val baseLeft = binding.rootContainer.paddingLeft
        val baseTop = binding.rootContainer.paddingTop
        val baseRight = binding.rootContainer.paddingRight
        val baseBottom = binding.rootContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun initPlatformRows() {
        binding.platformBreakdownContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val initialOrder = ArrayList<Platform>(Platform.entries.size)
        for (platform in Platform.entries) {
            val rowView = inflater.inflate(R.layout.item_platform_usage, binding.platformBreakdownContainer, false)
            val holder = PlatformRowHolder(
                root = rowView,
                dot = rowView.findViewById(R.id.platformDot),
                name = rowView.findViewById(R.id.tvPlatformName),
                duration = rowView.findViewById(R.id.tvPlatformDuration),
                videos = rowView.findViewById(R.id.tvPlatformVideos),
                progress = rowView.findViewById(R.id.progressPlatformShare)
            )
            val color = platformColor(platform)
            holder.name.text = platform.displayName
            tintDot(holder.dot, color)
            holder.progress.setIndicatorColor(color)
            binding.platformBreakdownContainer.addView(rowView)
            platformRows[platform] = holder
            initialOrder.add(platform)
        }
        currentRowOrder = initialOrder
    }

    private fun initPlatformDots() {
        tintDot(binding.dotDouyin, platformColor(Platform.DOUYIN))
        tintDot(binding.dotBilibili, platformColor(Platform.BILIBILI))
        tintDot(binding.dotYoutube, platformColor(Platform.YOUTUBE))
        tintDot(binding.dotX, platformColor(Platform.X))
    }

    private fun tintDot(dotView: View, color: Int) {
        val mutated = dotView.background?.mutate()
        if (mutated is GradientDrawable) {
            mutated.setColor(color)
            dotView.background = mutated
        }
    }

    private fun setupControls() {
        binding.segmentedPeriod.setItems(
            listOf(
                getString(R.string.mode_daily),
                getString(R.string.mode_weekly),
                getString(R.string.mode_monthly)
            )
        )
        binding.segmentedPeriod.setSelectedIndex(0, animate = false)
        binding.segmentedPeriod.onSelectedChanged = { index ->
            currentPeriod = when (index) {
                1 -> StatsPeriod.WEEKLY
                2 -> StatsPeriod.MONTHLY
                else -> StatsPeriod.DAILY
            }
            binding.usageBarChart.clearSelection()
            renderLiveAndSummary(repository.getLiveStatus(), animateTransitions = true)
        }

        binding.btnResetStats.onConfirmed = {
            repository.resetAllOverlay()
            renderLiveAndSummary(repository.getLiveStatus(), animateTransitions = true)
        }

        UiMotion.attachPressScale(binding.btnAccessibility)
        UiMotion.attachPressScale(binding.btnOverlay)
        UiMotion.attachPressScale(binding.btnBattery)
        UiMotion.attachPressScale(binding.btnPreviewOverlay)
        UiMotion.attachPressScale(binding.permissionHeaderRow, pressedScale = 0.985f)

        binding.permissionHeaderRow.setOnClickListener {
            userToggledPermissions = true
            setPermissionsExpanded(!isPermissionsExpanded, animate = true)
        }

        binding.btnAccessibility.setOnClickListener { openAccessibilitySettings() }
        binding.btnOverlay.setOnClickListener { openOverlayPermissionSettings() }
        binding.btnBattery.setOnClickListener { requestIgnoreBatteryOptimizations() }

        binding.switchDouyin.isChecked = repository.isPlatformEnabled(Platform.DOUYIN)
        binding.switchBilibili.isChecked = repository.isPlatformEnabled(Platform.BILIBILI)
        binding.switchYoutube.isChecked = repository.isPlatformEnabled(Platform.YOUTUBE)
        binding.switchX.isChecked = repository.isPlatformEnabled(Platform.X)

        binding.switchDouyin.setOnCheckedChangeListener { _, checked ->
            repository.setPlatformEnabled(Platform.DOUYIN, checked)
        }
        binding.switchBilibili.setOnCheckedChangeListener { _, checked ->
            repository.setPlatformEnabled(Platform.BILIBILI, checked)
        }
        binding.switchYoutube.setOnCheckedChangeListener { _, checked ->
            repository.setPlatformEnabled(Platform.YOUTUBE, checked)
        }
        binding.switchX.setOnCheckedChangeListener { _, checked ->
            repository.setPlatformEnabled(Platform.X, checked)
        }

        binding.btnPreviewOverlay.setOnClickListener {
            if (!previewOverlayManager.showPreview(5000L)) {
                Toast.makeText(this, R.string.preview_need_overlay, Toast.LENGTH_SHORT).show()
            }
        }

        val debugEnabled = repository.isDebugModeEnabled()
        binding.switchDebugMode.isChecked = debugEnabled
        binding.tvDebugOutput.visibility = if (debugEnabled) View.VISIBLE else View.GONE
        binding.switchDebugMode.setOnCheckedChangeListener { _, checked ->
            repository.setDebugModeEnabled(checked)
            binding.tvDebugOutput.visibility = if (checked) View.VISIBLE else View.GONE
        }

        setupLockControls()
    }

    private fun setupLockControls() {
        val lockButtons = listOf(
            binding.btnLockDurationMinus,
            binding.btnLockDurationPlus,
            binding.btnLockStudyMinus,
            binding.btnLockStudyPlus,
            binding.btnPardonStartTime,
            binding.btnPardonEndTime,
            binding.btnLockLaunchBuBei
        )
        lockButtons.forEach { UiMotion.attachPressScale(it) }

        binding.switchLockEnabled.setOnCheckedChangeListener { _, checked ->
            if (suppressLockSwitchCallback) return@setOnCheckedChangeListener
            if (!lockRepository.updateConfig { it.copy(enabled = checked) }) {
                renderLockCard(lockRepository.getSnapshot(), animateProgress = false)
            }
        }

        binding.btnLockDurationMinus.setOnClickListener {
            lockRepository.updateConfig { cfg ->
                cfg.copy(maxWatchMinutes = stepPreset(DURATION_PRESETS, cfg.maxWatchMinutes, -1))
            }
        }
        binding.btnLockDurationPlus.setOnClickListener {
            lockRepository.updateConfig { cfg ->
                cfg.copy(maxWatchMinutes = stepPreset(DURATION_PRESETS, cfg.maxWatchMinutes, +1))
            }
        }
        binding.btnLockStudyMinus.setOnClickListener {
            lockRepository.updateConfig { cfg ->
                cfg.copy(unlockStudyMinutes = stepPreset(STUDY_PRESETS, cfg.unlockStudyMinutes, -1))
            }
        }
        binding.btnLockStudyPlus.setOnClickListener {
            lockRepository.updateConfig { cfg ->
                cfg.copy(unlockStudyMinutes = stepPreset(STUDY_PRESETS, cfg.unlockStudyMinutes, +1))
            }
        }

        binding.btnPardonStartTime.setOnClickListener {
            val currentMin = lockRepository.getSnapshot().config.bilibiliPardonStartMinute
            openMinutePicker(R.string.time_picker_start, currentMin) { pickedMin ->
                lockRepository.updateConfig { it.copy(bilibiliPardonStartMinute = pickedMin) }
            }
        }
        binding.btnPardonEndTime.setOnClickListener {
            val currentMin = lockRepository.getSnapshot().config.bilibiliPardonEndMinute
            openMinutePicker(R.string.time_picker_end, currentMin) { pickedMin ->
                lockRepository.updateConfig { it.copy(bilibiliPardonEndMinute = pickedMin) }
            }
        }

        binding.btnLockLaunchBuBei.setOnClickListener {
            val intent = packageManager.getLaunchIntentForPackage(BuBeiStudyDetector.BUBEI_PACKAGE)
            if (intent != null) {
                runCatching { startActivity(intent) }
                    .onFailure {
                        Toast.makeText(this, R.string.lock_bubei_missing, Toast.LENGTH_SHORT).show()
                    }
            } else {
                Toast.makeText(this, R.string.lock_bubei_missing, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openMinutePicker(titleRes: Int, initialMinute: Int, onPicked: (Int) -> Unit) {
        SmoothTimePickerDialog.show(
            context = this,
            title = getString(titleRes),
            initialMinuteOfDay = initialMinute,
            onConfirm = onPicked
        )
    }

    private fun renderLockCard(snapshot: LockSnapshot, animateProgress: Boolean) {
        val config = snapshot.config
        val state = snapshot.state
        val isLocked = snapshot.isLocked
        val isPendingLock = snapshot.isPendingLock

        suppressLockSwitchCallback = true
        binding.switchLockEnabled.isChecked = config.enabled
        suppressLockSwitchCallback = false
        binding.switchLockEnabled.isEnabled = !isLocked && !isPendingLock

        when {
            isLocked -> {
                binding.tvLockStatusBadge.text = getString(R.string.lock_status_locked)
                applyBadgeStyle(binding.tvLockStatusBadge, positive = false)
            }
            isPendingLock -> {
                binding.tvLockStatusBadge.text = getString(R.string.lock_status_pending)
                applyBadgeStyle(binding.tvLockStatusBadge, positive = false)
            }
            config.enabled -> {
                binding.tvLockStatusBadge.text = getString(R.string.lock_status_on)
                applyBadgeStyle(binding.tvLockStatusBadge, positive = true)
            }
            else -> {
                binding.tvLockStatusBadge.text = getString(R.string.lock_status_off)
                applyNeutralBadgeStyle(binding.tvLockStatusBadge)
            }
        }

        val shouldExpand = config.enabled || isLocked || isPendingLock
        val animateExpand = isLockBodyExpanded != null && isLockBodyExpanded != shouldExpand
        if (isLockBodyExpanded != shouldExpand) {
            setLockBodyExpanded(shouldExpand, animate = animateExpand)
        }
        binding.btnLockLaunchBuBei.visibility = if (isLocked) View.VISIBLE else View.GONE

        if (isLocked) {
            binding.tvLockProgressLabel.text = getString(R.string.lock_study_progress_label)
            val studiedSec = state.studyProgressMillis / 1000L
            val targetSec = config.targetStudyMillis / 1000L
            binding.tvLockProgressValue.text =
                "${StatsRepository.formatDuration(studiedSec)} / ${StatsRepository.formatDuration(targetSec)}"
            binding.progressLockBar.setIndicatorColor(ContextCompat.getColor(this, R.color.accent_green))
            binding.progressLockBar.setProgress(snapshot.studyProgressFraction, animate = animateProgress)
        } else {
            binding.tvLockProgressLabel.text = getString(R.string.lock_progress_label)
            val watchedSec = state.cycleWatchMillis / 1000L
            val limitSec = config.maxWatchMinutes * 60L
            binding.tvLockProgressValue.text =
                "${StatsRepository.formatDuration(watchedSec)} / ${StatsRepository.formatDuration(limitSec)}"
            val barColor = if (isPendingLock) R.color.accent_orange else R.color.accent_primary
            binding.progressLockBar.setIndicatorColor(ContextCompat.getColor(this, barColor))
            binding.progressLockBar.setProgress(snapshot.quotaProgressFraction, animate = animateProgress)
        }

        binding.tvLockDurationValue.text = "${config.maxWatchMinutes} 分钟"
        binding.tvLockStudyValue.text = "${config.unlockStudyMinutes} 分钟"

        val pardonConfigured = config.isBilibiliPardonEnabled
        val pardonActiveNow = pardonConfigured && lockRepository.isBilibiliPardonActiveNow()
        when {
            !pardonConfigured -> {
                binding.tvPardonActiveBadge.visibility = View.VISIBLE
                binding.tvPardonActiveBadge.text = getString(R.string.lock_pardon_off)
                applyNeutralBadgeStyle(binding.tvPardonActiveBadge)
            }
            pardonActiveNow -> {
                binding.tvPardonActiveBadge.visibility = View.VISIBLE
                binding.tvPardonActiveBadge.text = getString(R.string.lock_pardon_active)
                applyBadgeStyle(binding.tvPardonActiveBadge, positive = true)
            }
            else -> {
                binding.tvPardonActiveBadge.visibility = View.GONE
            }
        }
        binding.btnPardonStartTime.text = AppLockController.formatMinuteOfDay(config.bilibiliPardonStartMinute)
        binding.btnPardonEndTime.text = AppLockController.formatMinuteOfDay(config.bilibiliPardonEndMinute)

        val canEdit = !isLocked && !isPendingLock
        val stepperAlpha = if (canEdit) 1f else 0.4f
        val stepperControls = listOf(
            binding.btnLockDurationMinus,
            binding.btnLockDurationPlus,
            binding.btnLockStudyMinus,
            binding.btnLockStudyPlus
        )
        stepperControls.forEach { btn ->
            btn.isEnabled = canEdit
            btn.alpha = stepperAlpha
        }
        val timeAlpha = when {
            !canEdit -> 0.4f
            !pardonConfigured -> 0.68f
            else -> 1f
        }
        listOf(binding.btnPardonStartTime, binding.btnPardonEndTime).forEach { btn ->
            btn.isEnabled = canEdit
            btn.alpha = timeAlpha
        }
    }

    private fun setLockBodyExpanded(expanded: Boolean, animate: Boolean) {
        isLockBodyExpanded = expanded
        val body = binding.lockBodyContainer
        lockVisibilityAnimator?.cancel()
        if (!animate || UiMotion.isReducedMotion(this)) {
            body.alpha = 1f
            body.layoutParams = body.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            return
        }

        if (expanded) {
            val contentWidth = (binding.rootContainer.width -
                binding.rootContainer.paddingLeft -
                binding.rootContainer.paddingRight)
                .takeIf { it > 0 }
                ?: (resources.displayMetrics.widthPixels - (32f * resources.displayMetrics.density).toInt())
                    .coerceAtLeast(1)
            val widthSpec = View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.AT_MOST)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            body.measure(widthSpec, heightSpec)
            val targetH = body.measuredHeight.coerceAtLeast(1)
            val startH = if (body.visibility == View.VISIBLE) body.height else 0
            body.visibility = View.VISIBLE
            body.layoutParams = body.layoutParams.apply { height = startH }
            body.alpha = if (startH == 0) 0f else body.alpha

            lockVisibilityAnimator = ValueAnimator.ofInt(startH, targetH).apply {
                duration = 220L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    body.layoutParams = body.layoutParams.apply { height = h }
                    body.alpha = anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        body.layoutParams = body.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        body.alpha = 1f
                    }
                })
                start()
            }
        } else {
            val startH = body.height
            if (startH <= 0) {
                body.visibility = View.GONE
                return
            }
            lockVisibilityAnimator = ValueAnimator.ofInt(startH, 0).apply {
                duration = 170L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    body.layoutParams = body.layoutParams.apply { height = h }
                    body.alpha = 1f - anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        body.visibility = View.GONE
                        body.layoutParams = body.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        body.alpha = 1f
                    }
                })
                start()
            }
        }
    }

    private fun applyNeutralBadgeStyle(view: TextView) {
        val bgColor = ContextCompat.getColor(this, R.color.bg_debug_box)
        val textColor = ContextCompat.getColor(this, R.color.text_secondary)
        view.background?.mutate()?.setTint(bgColor)
        view.setTextColor(textColor)
    }

    private fun stepPreset(presets: IntArray, current: Int, delta: Int): Int {
        val exactIdx = presets.indexOf(current)
        if (exactIdx >= 0) {
            return presets[(exactIdx + delta).coerceIn(0, presets.lastIndex)]
        }
        val insertIdx = presets.indexOfFirst { it > current }.let { if (it < 0) presets.size else it }
        val targetIdx = if (delta >= 0) {
            insertIdx.coerceIn(0, presets.lastIndex)
        } else {
            (insertIdx - 1).coerceIn(0, presets.lastIndex)
        }
        return presets[targetIdx]
    }

    private fun renderLiveAndSummary(status: LiveStatus, animateTransitions: Boolean) {
        val active = status.activePlatform
        if (active != null) {
            binding.tvLiveStatusBadge.text = getString(R.string.status_active_format, active.displayName)
            applyBadgeStyle(binding.tvLiveStatusBadge, positive = true)
        } else {
            binding.tvLiveStatusBadge.text = getString(R.string.status_idle)
            applyBadgeStyle(binding.tvLiveStatusBadge, positive = false)
        }

        val summary = repository.getPeriodSummary(currentPeriod)
        binding.tvPeriodRange.text = summary.rangeLabel

        val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)
        if (currentPeriod == StatsPeriod.DAILY) {
            val formatted = StatsRepository.formatDurationTenths(summary.totalWatchMillis)
            val dotIndex = formatted.lastIndexOf('.')
            if (dotIndex in 1 until formatted.length - 1) {
                val spannable = SpannableString(formatted)
                spannable.setSpan(
                    RelativeSizeSpan(0.62f),
                    dotIndex,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    ForegroundColorSpan(secondaryColor),
                    dotIndex,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                binding.tvWatchDuration.text = spannable
            } else {
                binding.tvWatchDuration.text = formatted
            }
            binding.tvDailyAverage.visibility = View.GONE
            setChartVisible(visible = false, animate = animateTransitions)
        } else {
            binding.tvWatchDuration.text = StatsRepository.formatDuration(summary.totalWatchMillis / 1000L)
            binding.tvDailyAverage.visibility = View.VISIBLE
            binding.tvDailyAverage.text = "日均 ${StatsRepository.formatDuration(summary.dailyAverageMillis / 1000L)}"
            setChartVisible(visible = true, animate = animateTransitions)
            binding.usageBarChart.setData(
                points = summary.dayBars,
                dailyAverageMillis = summary.dailyAverageMillis,
                todayDateKey = StatsRepository.todayDateKey(),
                animate = animateTransitions
            )
        }

        val videoCountText = "${summary.totalVideoCount} 个"
        val unitStart = videoCountText.indexOf(" 个")
        val countSpannable = SpannableString(videoCountText)
        if (unitStart > 0) {
            countSpannable.setSpan(
                RelativeSizeSpan(0.45f),
                unitStart,
                videoCountText.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            countSpannable.setSpan(
                ForegroundColorSpan(secondaryColor),
                unitStart,
                videoCountText.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        binding.tvVideoCount.text = countSpannable

        val newOrder = summary.platformStats.map { it.platform }
        if (newOrder != currentRowOrder) {
            currentRowOrder = newOrder
            binding.platformBreakdownContainer.removeAllViews()
            for (platform in newOrder) {
                val row = platformRows[platform]?.root ?: continue
                binding.platformBreakdownContainer.addView(row)
            }
        }

        for (stat in summary.platformStats) {
            val holder = platformRows[stat.platform] ?: continue
            holder.duration.text = if (currentPeriod == StatsPeriod.DAILY) {
                StatsRepository.formatDurationTenths(stat.watchMillis)
            } else {
                StatsRepository.formatDuration(stat.watchMillis / 1000L)
            }
            holder.videos.text = "${stat.videoCount} 个"
            holder.progress.setProgress(stat.sharePercent / 100f, animate = animateTransitions)
            val isZero = stat.watchMillis <= 0L && stat.videoCount <= 0
            holder.root.alpha = if (isZero) 0.55f else 1f
        }

        if (repository.isDebugModeEnabled()) {
            binding.tvDebugOutput.visibility = View.VISIBLE
            val lockSnap = lockRepository.getSnapshot()
            val lockDebug = if (lockSnap.isLocked || lockSnap.isBuBeiStudying) {
                " | lock=${lockSnap.isLocked} bubei=${lockSnap.bubeiDiagnostic}"
            } else {
                ""
            }
            binding.tvDebugOutput.text = status.diagnosticLine + lockDebug
        } else {
            binding.tvDebugOutput.visibility = View.GONE
        }
    }

    private fun setChartVisible(visible: Boolean, animate: Boolean) {
        val container = binding.chartSectionContainer
        val currentlyVisible = container.visibility == View.VISIBLE && chartVisibilityAnimator?.isRunning != true
        if (visible == currentlyVisible && chartVisibilityAnimator?.isRunning != true) return

        chartVisibilityAnimator?.cancel()
        if (!animate || UiMotion.isReducedMotion(this)) {
            container.alpha = 1f
            container.layoutParams = container.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            container.visibility = if (visible) View.VISIBLE else View.GONE
            return
        }

        if (visible) {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                (binding.rootContainer.width - binding.rootContainer.paddingLeft - binding.rootContainer.paddingRight)
                    .coerceAtLeast(1),
                View.MeasureSpec.AT_MOST
            )
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            container.measure(widthSpec, heightSpec)
            val targetH = container.measuredHeight.coerceAtLeast(1)
            val startH = if (container.visibility == View.VISIBLE) container.height else 0
            container.visibility = View.VISIBLE
            container.layoutParams = container.layoutParams.apply { height = startH }
            container.alpha = if (startH == 0) 0f else container.alpha

            chartVisibilityAnimator = ValueAnimator.ofInt(startH, targetH).apply {
                duration = 220L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    container.layoutParams = container.layoutParams.apply { height = h }
                    container.alpha = anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        container.layoutParams = container.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        container.alpha = 1f
                    }
                })
                start()
            }
        } else {
            val startH = container.height
            if (startH <= 0) {
                container.visibility = View.GONE
                return
            }
            chartVisibilityAnimator = ValueAnimator.ofInt(startH, 0).apply {
                duration = 160L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    container.layoutParams = container.layoutParams.apply { height = h }
                    container.alpha = 1f - anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        container.visibility = View.GONE
                        container.layoutParams = container.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        container.alpha = 1f
                    }
                })
                start()
            }
        }
    }

    private fun setPermissionsExpanded(expanded: Boolean, animate: Boolean) {
        isPermissionsExpanded = expanded
        val body = binding.permissionBodyContainer
        val chevron = binding.ivPermissionChevron
        val targetRotation = if (expanded) 180f else 0f

        permVisibilityAnimator?.cancel()
        if (!animate || UiMotion.isReducedMotion(this)) {
            chevron.rotation = targetRotation
            body.alpha = 1f
            body.layoutParams = body.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            return
        }

        chevron.animate()
            .rotation(targetRotation)
            .setDuration(200L)
            .setInterpolator(UiMotion.EASE_OUT_STRONG)
            .start()

        if (expanded) {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                (binding.rootContainer.width - binding.rootContainer.paddingLeft - binding.rootContainer.paddingRight)
                    .coerceAtLeast(1),
                View.MeasureSpec.AT_MOST
            )
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            body.measure(widthSpec, heightSpec)
            val targetH = body.measuredHeight.coerceAtLeast(1)
            val startH = if (body.visibility == View.VISIBLE) body.height else 0
            body.visibility = View.VISIBLE
            body.layoutParams = body.layoutParams.apply { height = startH }
            body.alpha = if (startH == 0) 0f else body.alpha

            permVisibilityAnimator = ValueAnimator.ofInt(startH, targetH).apply {
                duration = 220L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    body.layoutParams = body.layoutParams.apply { height = h }
                    body.alpha = anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        body.layoutParams = body.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        body.alpha = 1f
                    }
                })
                start()
            }
        } else {
            val startH = body.height
            if (startH <= 0) {
                body.visibility = View.GONE
                return
            }
            permVisibilityAnimator = ValueAnimator.ofInt(startH, 0).apply {
                duration = 170L
                interpolator = UiMotion.EASE_OUT_STRONG
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    body.layoutParams = body.layoutParams.apply { height = h }
                    body.alpha = 1f - anim.animatedFraction
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        body.visibility = View.GONE
                        body.layoutParams = body.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        body.alpha = 1f
                    }
                })
                start()
            }
        }
    }

    private fun platformColor(platform: Platform): Int {
        val resId = when (platform) {
            Platform.DOUYIN -> R.color.platform_douyin
            Platform.BILIBILI -> R.color.platform_bilibili
            Platform.YOUTUBE -> R.color.platform_youtube
            Platform.X -> R.color.platform_x
        }
        return ContextCompat.getColor(this, resId)
    }

    private enum class AccessibilityState {
        RUNNING,
        CRASHED_OR_UNBOUND,
        DISABLED
    }

    private fun refreshPermissionStates() {
        val accessibilityState = getAccessibilityState()
        val a11yReady = accessibilityState == AccessibilityState.RUNNING
        binding.tvAccessibilityState.text = when (accessibilityState) {
            AccessibilityState.RUNNING -> getString(R.string.state_enabled)
            AccessibilityState.CRASHED_OR_UNBOUND -> getString(R.string.state_crashed)
            AccessibilityState.DISABLED -> getString(R.string.state_disabled)
        }
        applyBadgeStyle(binding.tvAccessibilityState, positive = a11yReady)
        binding.btnAccessibility.text = getString(if (a11yReady) R.string.btn_ready else R.string.btn_go_enable)
        binding.btnAccessibility.alpha = if (a11yReady) 0.65f else 1f

        val overlayEnabled = Settings.canDrawOverlays(this)
        binding.tvOverlayState.text = getString(
            if (overlayEnabled) R.string.state_enabled else R.string.state_disabled
        )
        applyBadgeStyle(binding.tvOverlayState, positive = overlayEnabled)
        binding.btnOverlay.text = getString(if (overlayEnabled) R.string.btn_ready else R.string.btn_go_enable)
        binding.btnOverlay.alpha = if (overlayEnabled) 0.65f else 1f

        val batteryUnrestricted = isBatteryOptimizationIgnored()
        binding.tvBatteryState.text = getString(
            if (batteryUnrestricted) R.string.state_unrestricted else R.string.state_restricted
        )
        applyBadgeStyle(binding.tvBatteryState, positive = batteryUnrestricted)
        binding.btnBattery.text = getString(if (batteryUnrestricted) R.string.btn_ready else R.string.btn_go_setting)
        binding.btnBattery.alpha = if (batteryUnrestricted) 0.65f else 1f

        val pendingCount = listOf(a11yReady, overlayEnabled, batteryUnrestricted).count { !it }
        val allReady = pendingCount == 0
        binding.tvPermissionSummaryBadge.text = if (allReady) {
            getString(R.string.perm_all_ready)
        } else {
            getString(R.string.perm_pending_format, pendingCount)
        }
        applyBadgeStyle(binding.tvPermissionSummaryBadge, positive = allReady)

        if (!userToggledPermissions) {
            setPermissionsExpanded(expanded = !allReady, animate = false)
        }
    }

    private fun applyBadgeStyle(view: TextView, positive: Boolean) {
        val bgColor = ContextCompat.getColor(
            this,
            if (positive) R.color.accent_green_bg else R.color.accent_orange_bg
        )
        val textColor = ContextCompat.getColor(
            this,
            if (positive) R.color.accent_green else R.color.accent_orange
        )
        view.background?.mutate()?.setTint(bgColor)
        view.setTextColor(textColor)
    }

    private fun getAccessibilityState(): AccessibilityState {
        if (ShortVideoAccessibilityService.isServiceRunning) return AccessibilityState.RUNNING
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val targetClass = ShortVideoAccessibilityService::class.java.name
        val listedInAm = enabledServices.any {
            val svc = it.resolveInfo?.serviceInfo
            svc?.packageName == packageName && svc.name == targetClass
        }
        if (listedInAm) return AccessibilityState.CRASHED_OR_UNBOUND

        val enabledInSettings = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val expectedComponent = "$packageName/$targetClass"
        val expectedShort = "$packageName/${targetClass.removePrefix(packageName)}"
        if (expectedComponent in enabledInSettings || expectedShort in enabledInSettings) {
            return AccessibilityState.CRASHED_OR_UNBOUND
        }
        return AccessibilityState.DISABLED
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            openAppDetailsSettings()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        if (!isBatteryOptimizationIgnored()) {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            val launched = runCatching { startActivity(intent) }.isSuccess
            if (launched) return
        }
        openAppDetailsSettings()
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
    }

    companion object {
        private val DURATION_PRESETS = intArrayOf(1, 5, 10, 15, 20, 30, 45, 60, 90, 120)
        private val STUDY_PRESETS = intArrayOf(1, 3, 5, 10, 15, 20, 30)
    }
}
