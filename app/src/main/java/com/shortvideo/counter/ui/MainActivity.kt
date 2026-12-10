package com.shortvideo.counter.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.shortvideo.counter.R
import com.shortvideo.counter.data.LiveStatus
import com.shortvideo.counter.data.StatsPeriod
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.databinding.ActivityMainBinding
import com.shortvideo.counter.model.Platform
import com.shortvideo.counter.overlay.FloatingOverlayManager
import com.shortvideo.counter.service.ShortVideoAccessibilityService
import java.util.EnumMap

class MainActivity : AppCompatActivity() {

    private data class PlatformRowHolder(
        val dot: View,
        val name: TextView,
        val duration: TextView,
        val videos: TextView,
        val progress: ProgressBar
    )

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: StatsRepository
    private lateinit var previewOverlayManager: FloatingOverlayManager

    private val platformRows = EnumMap<Platform, PlatformRowHolder>(Platform::class.java)
    private var currentPeriod: StatsPeriod = StatsPeriod.DAILY
    private var lastUiRefreshMs: Long = 0L

    private val statusListener: (LiveStatus) -> Unit = { status ->
        runOnUiThread {
            val now = SystemClock.elapsedRealtime()
            if (currentPeriod == StatsPeriod.DAILY || (now - lastUiRefreshMs) >= 200L) {
                lastUiRefreshMs = now
                renderLiveAndSummary(status)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()

        repository = StatsRepository.getInstance(this)
        previewOverlayManager = FloatingOverlayManager(
            context = this,
            repository = repository,
            allowAccessibilityOverlay = false,
            onManualResetRequested = { repository.resetAllToday() }
        )

        initPlatformRows()
        setupControls()
    }

    override fun onStart() {
        super.onStart()
        repository.addListener(statusListener)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
        renderLiveAndSummary(repository.getLiveStatus())
    }

    override fun onStop() {
        repository.removeListener(statusListener)
        previewOverlayManager.hide()
        super.onStop()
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
        for (platform in Platform.entries) {
            val rowView = inflater.inflate(R.layout.item_platform_usage, binding.platformBreakdownContainer, false)
            val holder = PlatformRowHolder(
                dot = rowView.findViewById(R.id.platformDot),
                name = rowView.findViewById(R.id.tvPlatformName),
                duration = rowView.findViewById(R.id.tvPlatformDuration),
                videos = rowView.findViewById(R.id.tvPlatformVideos),
                progress = rowView.findViewById(R.id.progressPlatformShare)
            )
            val color = platformColor(platform)
            holder.name.text = platform.displayName
            val mutated = holder.dot.background?.mutate()
            if (mutated is GradientDrawable) {
                mutated.setColor(color)
                holder.dot.background = mutated
            }
            holder.progress.progressTintList = ColorStateList.valueOf(color)
            binding.platformBreakdownContainer.addView(rowView)
            platformRows[platform] = holder
        }
    }

    private fun setupControls() {
        binding.toggleStatsPeriod.check(R.id.btnPeriodDaily)
        binding.toggleStatsPeriod.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            currentPeriod = when (checkedId) {
                R.id.btnPeriodWeekly -> StatsPeriod.WEEKLY
                R.id.btnPeriodMonthly -> StatsPeriod.MONTHLY
                else -> StatsPeriod.DAILY
            }
            renderLiveAndSummary(repository.getLiveStatus())
        }

        binding.btnResetStats.setOnClickListener {
            repository.resetAllToday()
            Toast.makeText(this, R.string.reset_done_toast, Toast.LENGTH_SHORT).show()
            renderLiveAndSummary(repository.getLiveStatus())
        }

        binding.btnAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }
        binding.btnOverlay.setOnClickListener {
            openOverlayPermissionSettings()
        }
        binding.btnBattery.setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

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
    }

    private fun renderLiveAndSummary(status: LiveStatus) {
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

        if (currentPeriod == StatsPeriod.DAILY) {
            binding.tvWatchDuration.text = StatsRepository.formatDurationTenths(summary.totalWatchMillis)
            binding.tvDailyAverage.visibility = View.GONE
            binding.usageBarChart.visibility = View.GONE
        } else {
            binding.tvWatchDuration.text = StatsRepository.formatDuration(summary.totalWatchMillis / 1000L)
            binding.tvDailyAverage.visibility = View.VISIBLE
            binding.tvDailyAverage.text = "日均 ${StatsRepository.formatDuration(summary.dailyAverageMillis / 1000L)}"
            binding.usageBarChart.visibility = View.VISIBLE
            binding.usageBarChart.setBars(summary.dayBars)
        }
        binding.tvVideoCount.text = "${summary.totalVideoCount} 个"

        for (stat in summary.platformStats) {
            val holder = platformRows[stat.platform] ?: continue
            holder.duration.text = if (currentPeriod == StatsPeriod.DAILY) {
                StatsRepository.formatDurationTenths(stat.watchMillis)
            } else {
                StatsRepository.formatDuration(stat.watchMillis / 1000L)
            }
            holder.videos.text = "${stat.videoCount} 个"
            holder.progress.progress = (stat.sharePercent * 10f).toInt().coerceIn(0, 1000)
        }

        if (repository.isDebugModeEnabled()) {
            binding.tvDebugOutput.visibility = View.VISIBLE
            binding.tvDebugOutput.text = status.diagnosticLine
        } else {
            binding.tvDebugOutput.visibility = View.GONE
        }
    }

    private fun platformColor(platform: Platform): Int {
        return when (platform) {
            Platform.DOUYIN -> Color.parseColor("#111827")
            Platform.BILIBILI -> Color.parseColor("#FB7299")
            Platform.YOUTUBE -> Color.parseColor("#EF4444")
            Platform.X -> Color.parseColor("#1D9BF0")
        }
    }

    private enum class AccessibilityState {
        RUNNING,
        CRASHED_OR_UNBOUND,
        DISABLED
    }

    private fun refreshPermissionStates() {
        val accessibilityState = getAccessibilityState()
        binding.tvAccessibilityState.text = when (accessibilityState) {
            AccessibilityState.RUNNING -> getString(R.string.state_enabled)
            AccessibilityState.CRASHED_OR_UNBOUND -> getString(R.string.state_crashed)
            AccessibilityState.DISABLED -> getString(R.string.state_disabled)
        }
        applyBadgeStyle(
            binding.tvAccessibilityState,
            positive = accessibilityState == AccessibilityState.RUNNING
        )

        val overlayEnabled = Settings.canDrawOverlays(this)
        binding.tvOverlayState.text = getString(
            if (overlayEnabled) R.string.state_enabled else R.string.state_disabled
        )
        applyBadgeStyle(binding.tvOverlayState, positive = overlayEnabled)

        val batteryUnrestricted = isBatteryOptimizationIgnored()
        binding.tvBatteryState.text = getString(
            if (batteryUnrestricted) R.string.state_unrestricted else R.string.state_restricted
        )
        applyBadgeStyle(binding.tvBatteryState, positive = batteryUnrestricted)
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
}
