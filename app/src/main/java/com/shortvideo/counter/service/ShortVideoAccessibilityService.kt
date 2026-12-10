package com.shortvideo.counter.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.detector.AccessibilityNodeExtractor
import com.shortvideo.counter.detector.ShortVideoDetector
import com.shortvideo.counter.detector.VideoCountTracker
import com.shortvideo.counter.detector.WindowSnapshot
import com.shortvideo.counter.model.Platform
import com.shortvideo.counter.overlay.FloatingOverlayManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ShortVideoAccessibilityService : AccessibilityService() {

    private lateinit var repository: StatsRepository
    private lateinit var detector: ShortVideoDetector
    private lateinit var tracker: VideoCountTracker
    private lateinit var overlayManager: FloatingOverlayManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inspectExecutor = Executors.newSingleThreadExecutor()
    private val isInspectRunning = AtomicBoolean(false)
    private val activityByPackage = ConcurrentHashMap<String, String>()
    private var lastInspectAtMs: Long = 0L
    private var lastInspectedPackage: String? = null
    private var lastFingerprint: String = ""
    private var lastLoggedDiag: String = ""
    private var lastOverlayVisible: Boolean = false
    private var isTicking = false
    private var isScreenReceiverRegistered = false
    private var isTestReceiverRegistered = false

    private val testSignalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_TEST_SIGNAL) return
            val signal = intent.getStringExtra("signal")?.uppercase().orEmpty()
            val now = nowMono()
            when (signal) {
                "START" -> {
                    val activePlatform = tracker.getCurrentPlatform()
                    if (activePlatform != null) {
                        repository.resetPlatformToday(activePlatform)
                    } else {
                        repository.resetAllToday()
                    }
                    tracker.onManualReset(now, resetBaselineForTest = true)
                    lastFingerprint = ""
                    if (activePlatform != null) {
                        overlayManager.show(activePlatform, 0L, 0, isActive = !tracker.isPausedInApp())
                    }
                    overlayManager.flashMessage("▶ 测试开始", 1800L)
                    Toast.makeText(this@ShortVideoAccessibilityService, "▶ 测试开始！请开始滑视频（1分钟）", Toast.LENGTH_LONG).show()
                    vibratePulse(longArrayOf(0L, 180L))
                    Log.d(TAG, "=== TEST_START === platform=${activePlatform?.shortLabel}")
                    scheduleInspect(80L)
                }

                "END" -> {
                    val status = repository.getLiveStatus()
                    Log.d(TAG, "=== TEST_END === watchSeconds=${status.watchSeconds} videoCount=${status.videoCount}")
                    overlayManager.flashMessage("■ 结束: ${status.videoCount}次", 3000L)
                    Toast.makeText(this@ShortVideoAccessibilityService, "■ 测试结束！记录到 ${status.videoCount} 次", Toast.LENGTH_LONG).show()
                    vibratePulse(longArrayOf(0L, 150L, 100L, 150L))
                }
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val now = nowMono()
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    tracker.onScreenOff(now)
                    stopTickLoop()
                    overlayManager.hide()
                }

                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> {
                    tracker.onScreenOn(now)
                    scheduleInspect(0L)
                }
            }
        }
    }

    private val inspectRunnable = Runnable {
        runCatching { inspectCurrentWindow() }
            .onFailure { Log.e(TAG, "inspectCurrentWindow failed", it) }
    }
    private val postScrollRunnable = Runnable {
        runCatching { checkPostScrollFingerprint() }
            .onFailure { Log.e(TAG, "checkPostScrollFingerprint failed", it) }
    }
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isTicking) return
            val keepRunning = runCatching { flushTimerIfNeeded(nowMono()) }
                .onFailure { Log.e(TAG, "tickRunnable error", it) }
                .getOrDefault(true)
            if (isTicking && keepRunning) {
                mainHandler.postDelayed(this, tracker.nextTickDelayMs())
            }
        }
    }

    private fun flushTimerIfNeeded(nowMs: Long): Boolean {
        if (repository.ensureDailyRollover()) {
            tracker.onDayRollover()
        }
        val outcome = tracker.onTickSecond(nowMs)
        val outcomePlatform = outcome.platform ?: tracker.getCurrentPlatform()

        if (outcome.shouldCountInitialVideo && outcomePlatform != null) {
            repository.incrementVideoCount(outcomePlatform)
            val (_, cnt) = repository.getTodayPlatformStats(outcomePlatform)
            Log.d(TAG, "initial video counted: platform=${outcomePlatform.shortLabel} count=$cnt")
        }
        if (outcome.millisToAdd > 0L && outcomePlatform != null) {
            repository.addMillis(outcomePlatform, outcome.millisToAdd)
        }

        if (outcome.shouldHideOverlay) {
            overlayManager.hide()
            if (lastOverlayVisible) {
                Log.d(TAG, "overlay hidden (exit grace elapsed)")
                lastOverlayVisible = false
            }
            repository.updateRuntimeState(null, "待机中")
            stopTickLoop()
            return false
        }

        val currentPlatform = tracker.getCurrentPlatform()
        if (currentPlatform != null) {
            val (ms, cnt) = repository.getTodayPlatformStats(currentPlatform)
            overlayManager.update(
                currentPlatform,
                ms,
                cnt,
                isActive = !tracker.isPausedInApp()
            )
        }
        return true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceRunning = true
        repository = StatsRepository.getInstance(this)
        detector = ShortVideoDetector()
        tracker = VideoCountTracker(repository.getCountMode())
        overlayManager = FloatingOverlayManager(
            context = this,
            repository = repository,
            allowAccessibilityOverlay = true,
            onManualResetRequested = {
                val active = tracker.getCurrentPlatform()
                if (active != null) {
                    repository.resetPlatformToday(active)
                } else {
                    repository.resetAllToday()
                }
                tracker.onManualReset(nowMono())
            }
        )

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            isScreenReceiverRegistered = true
        }.onFailure {
            Log.e(TAG, "registerReceiver failed", it)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                testSignalReceiver,
                IntentFilter(ACTION_TEST_SIGNAL),
                ContextCompat.RECEIVER_EXPORTED
            )
            isTestReceiverRegistered = true
        }.onFailure {
            Log.e(TAG, "register testSignalReceiver failed", it)
        }
        Log.d(TAG, "onServiceConnected: service active")
        repository.updateRuntimeState(null, "服务已连接，等待进入短视频")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching { handleAccessibilityEvent(event) }
            .onFailure { Log.e(TAG, "onAccessibilityEvent error", it) }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        if (pkg in IGNORED_PACKAGES || pkg == packageName || "inputmethod" in pkg.lowercase()) {
            return
        }

        val eventType = event.eventType
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val className = event.className?.toString().orEmpty()
            if (looksLikeActivityOrWindow(className)) {
                activityByPackage[pkg] = className
                tracker.onActivityChanged(className)
            }
        }

        val platform = Platform.fromPackage(pkg)
        if (platform == null || !repository.isPlatformEnabled(platform)) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && tracker.isWatchingOrGrace()) {
                val now = nowMono()
                tracker.onDetectionUpdate(null, null, "", now)
                repository.updateRuntimeState(tracker.getCurrentPlatform(), "离开目标应用 ($pkg)")
                ensureTickLoop()
            }
            return
        }

        when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                scheduleInspect(60L)
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val now = nowMono()
                val metrics = resources.displayMetrics
                val meta = AccessibilityNodeExtractor.extractScrollMeta(
                    event.source,
                    metrics.widthPixels,
                    metrics.heightPixels
                )
                val isHorizontalPager = meta.className in HORIZONTAL_PAGER_CLASSES
                val fromIdx = event.fromIndex
                val toIdx = event.toIndex
                val counted = tracker.onScrollEvent(
                    platform = platform,
                    fromIndex = fromIdx,
                    toIndex = toIdx,
                    isFullScreenContainer = meta.isFullScreen,
                    fingerprint = lastFingerprint,
                    nowMs = now,
                    scrollDeltaX = event.scrollDeltaX,
                    scrollDeltaY = event.scrollDeltaY,
                    isHorizontalPager = isHorizontalPager,
                    scrollX = event.scrollX,
                    scrollY = event.scrollY,
                    screenHeight = metrics.heightPixels,
                    containerClassName = meta.className,
                    containerViewId = meta.viewId
                )
                if (counted) {
                    repository.incrementVideoCount(platform)
                }
                val (ms, cnt) = repository.getTodayPlatformStats(platform)
                if (counted) {
                    overlayManager.update(platform, ms, cnt)
                }
                Log.d(
                    TAG,
                    "scrollRaw: platform=${platform.shortLabel} cls=${meta.className} id=${meta.viewId} " +
                        "from=$fromIdx to=$toIdx itemCount=${event.itemCount} sx=${event.scrollX} sy=${event.scrollY} " +
                        "dx=${event.scrollDeltaX} dy=${event.scrollDeltaY} full=${meta.isFullScreen} " +
                        "horiz=$isHorizontalPager bounds=${meta.boundsStr} counted=$counted count=$cnt"
                )
                lastInspectedPackage = pkg
                if (!counted &&
                    meta.isFullScreen &&
                    !isHorizontalPager &&
                    event.scrollY <= 0 &&
                    fromIdx < 0 &&
                    event.scrollDeltaY > 0 &&
                    kotlin.math.abs(event.scrollDeltaY) >= kotlin.math.abs(event.scrollDeltaX)
                ) {
                    mainHandler.removeCallbacks(postScrollRunnable)
                    mainHandler.postDelayed(postScrollRunnable, 300L)
                }
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val now = nowMono()
                val throttle = when {
                    !tracker.isWatchingOrGrace() -> INSPECT_THROTTLE_MS
                    platform == Platform.X -> X_CONTENT_INSPECT_THROTTLE_MS
                    platform == Platform.BILIBILI -> BILIBILI_CONTENT_INSPECT_THROTTLE_MS
                    else -> CONTENT_INSPECT_THROTTLE_MS
                }
                val elapsed = now - lastInspectAtMs
                if (elapsed >= throttle) {
                    scheduleInspect(0L)
                } else {
                    scheduleInspect(throttle - elapsed)
                }
            }
        }
    }

    private fun scheduleInspect(delayMs: Long) {
        mainHandler.removeCallbacks(inspectRunnable)
        mainHandler.postDelayed(inspectRunnable, delayMs)
    }

    private fun inspectCurrentWindow() {
        if (!isInspectRunning.compareAndSet(false, true)) return
        lastInspectAtMs = nowMono()
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels

        inspectExecutor.execute {
            try {
                val root = rootInActiveWindow ?: return@execute
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg in IGNORED_PACKAGES || pkg == packageName) return@execute

                val platform = Platform.fromPackage(pkg)
                if (platform == null || !repository.isPlatformEnabled(platform)) {
                    mainHandler.post {
                        if (!isServiceRunning) return@post
                        lastInspectedPackage = pkg
                        tracker.onDetectionUpdate(null, null, "", nowMono())
                        if (tracker.isWatchingOrGrace()) {
                            ensureTickLoop()
                        }
                        repository.updateRuntimeState(tracker.getCurrentPlatform(), "非监控应用: $pkg")
                    }
                    return@execute
                }

                val activityName = activityByPackage[pkg].orEmpty()
                val snapshot = AccessibilityNodeExtractor.extract(
                    root = root,
                    platform = platform,
                    packageName = pkg,
                    activityClassName = activityName,
                    screenWidth = width,
                    screenHeight = height
                ) ?: return@execute

                mainHandler.post {
                    if (!isServiceRunning) return@post
                    applyInspectionSnapshot(snapshot, activityName)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "inspectCurrentWindow background error", t)
            } finally {
                isInspectRunning.set(false)
            }
        }
    }

    private fun applyInspectionSnapshot(snapshot: WindowSnapshot, activityName: String) {
        val now = nowMono()
        val platform = snapshot.platform
        lastInspectedPackage = snapshot.packageName
        tracker.setCountMode(repository.getCountMode())

        val previousFp = lastFingerprint
        lastFingerprint = snapshot.contentFingerprint
        val inFavorites = tracker.updateDouyinFavoritesContext(snapshot, now)
        val trackingKey = if (platform == Platform.BILIBILI) {
            snapshot.bilibiliVideoKey
        } else {
            snapshot.contentFingerprint
        }
        val result = detector.detect(snapshot, isInDouyinFavoritesSession = inFavorites)
        val output = tracker.onDetectionUpdate(platform, result, trackingKey, now)

        if (output.shouldResetSessionStats) {
            repository.resetPlatformToday(platform)
        }
        if (output.shouldCountVideo) {
            repository.incrementVideoCount(platform)
            val (_, newCount) = repository.getTodayPlatformStats(platform)
            Log.d(
                TAG,
                "fingerprint video counted: platform=${platform.shortLabel} key=$trackingKey count=$newCount"
            )
        }

        if (output.shouldShowOverlay && snapshot.contentFingerprint.isNotEmpty() && snapshot.contentFingerprint != previousFp) {
            val (_, cnt) = repository.getTodayPlatformStats(platform)
            Log.d(
                TAG,
                "fpChange: platform=${platform.shortLabel} fp=${snapshot.contentFingerprint} " +
                    "preview=[${snapshot.fingerprintPreview}] count=$cnt"
            )
        }

        val diag = buildString {
            append(platform.shortLabel)
            append(" | ")
            append(activityName.substringAfterLast('.').ifEmpty { "?" })
            append(" | pager=").append(snapshot.hasFullScreenVerticalPager)
            append(" single=").append(snapshot.fullScreenPagerHasSinglePageItem)
            append(" right=").append(snapshot.rightEdgeActionCount)
            append(" | ").append(result.reason)
            if (result.isCommentOverlayOpen) append(" [评论区]")
        }
        repository.updateRuntimeState(output.activePlatform, diag)
        if (diag != lastLoggedDiag) {
            lastLoggedDiag = diag
            val extraIds = if (platform == Platform.BILIBILI || platform == Platform.YOUTUBE) {
                val ids = snapshot.matchedViewIds.filter { id ->
                    "story" in id || "video" in id || "reel" in id || "short" in id ||
                        "pager" in id || "player" in id || "recycler" in id || "feed" in id
                }.take(6)
                if (ids.isEmpty()) "" else " ids=${ids.joinToString(",")}"
            } else {
                ""
            }
            Log.d(TAG, "detect: show=${output.shouldShowOverlay} $diag$extraIds")
        }

        if (output.shouldShowOverlay) {
            flushTimerIfNeeded(now)
            val displayPlatform = output.activePlatform ?: platform
            val (ms, cnt) = repository.getTodayPlatformStats(displayPlatform)
            overlayManager.show(
                displayPlatform,
                ms,
                cnt,
                isActive = output.isActivelyCounting
            )
            if (!lastOverlayVisible) {
                lastOverlayVisible = true
                Log.d(TAG, "overlay shown: platform=${output.activePlatform?.shortLabel} active=${output.isActivelyCounting}")
            }
            if (output.isActivelyCounting || tracker.isWatchingOrGrace()) {
                ensureTickLoop()
            }
        } else {
            overlayManager.hide()
            if (lastOverlayVisible) {
                lastOverlayVisible = false
                Log.d(TAG, "overlay hidden (not short video)")
            }
            stopTickLoop()
        }
    }

    private fun checkPostScrollFingerprint() {
        if (!isInspectRunning.compareAndSet(false, true)) return
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels

        inspectExecutor.execute {
            try {
                val root = rootInActiveWindow ?: return@execute
                val pkg = root.packageName?.toString() ?: return@execute
                val platform = Platform.fromPackage(pkg) ?: return@execute
                if (!repository.isPlatformEnabled(platform)) return@execute

                val snapshot = AccessibilityNodeExtractor.extract(
                    root = root,
                    platform = platform,
                    packageName = pkg,
                    activityClassName = activityByPackage[pkg].orEmpty(),
                    screenWidth = width,
                    screenHeight = height
                ) ?: return@execute

                mainHandler.post {
                    if (!isServiceRunning) return@post
                    lastFingerprint = snapshot.contentFingerprint
                    val now = nowMono()
                    val inFavorites = tracker.updateDouyinFavoritesContext(snapshot, now)
                    val result = detector.detect(snapshot, isInDouyinFavoritesSession = inFavorites)
                    tracker.onDetectionUpdate(platform, result, snapshot.contentFingerprint, now)

                    if (tracker.onPostScrollFingerprintCheck(platform, snapshot.contentFingerprint, now)) {
                        repository.incrementVideoCount(platform)
                        val (ms, cnt) = repository.getTodayPlatformStats(platform)
                        overlayManager.update(platform, ms, cnt)
                        Log.d(TAG, "post-scroll fingerprint counted: platform=${platform.shortLabel} count=$cnt")
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "checkPostScrollFingerprint background error", t)
            } finally {
                isInspectRunning.set(false)
            }
        }
    }

    private fun ensureTickLoop() {
        if (!isTicking) {
            isTicking = true
            mainHandler.postDelayed(tickRunnable, tracker.nextTickDelayMs())
        }
    }

    private fun nowMono(): Long = SystemClock.elapsedRealtime()

    private fun stopTickLoop() {
        isTicking = false
        mainHandler.removeCallbacks(tickRunnable)
    }

    private fun looksLikeActivityOrWindow(className: String): Boolean {
        if (className.isEmpty()) return false
        if (className.startsWith("android.") ||
            className.startsWith("androidx.") ||
            className.startsWith("com.android.internal.")
        ) {
            return false
        }
        val lower = className.lowercase()
        if ("layout" in lower || "view" in lower || "toast" in lower ||
            "popup" in lower || "dialog" in lower || "widget" in lower
        ) {
            return false
        }
        return "activity" in lower || className.endsWith("UI")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayManager.isInitialized) {
            overlayManager.onDisplayMetricsChanged()
        }
        scheduleInspect(100L)
    }

    override fun onInterrupt() {
        stopTickLoop()
        overlayManager.hide()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        Log.d(TAG, "cleanup: service stopping")
        isServiceRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        stopTickLoop()
        runCatching { inspectExecutor.shutdownNow() }
        if (::repository.isInitialized) {
            repository.flushPersistence()
        }
        if (::overlayManager.isInitialized) {
            overlayManager.hide()
        }
        if (isScreenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            isScreenReceiverRegistered = false
        }
        if (isTestReceiverRegistered) {
            runCatching { unregisterReceiver(testSignalReceiver) }
            isTestReceiverRegistered = false
        }
    }

    @Suppress("DEPRECATION")
    private fun vibratePulse(pattern: LongArray) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (pattern.size <= 2) {
                vibrator.vibrate(VibrationEffect.createOneShot(pattern.last(), VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            }
        }
    }

    companion object {
        private const val TAG = "ShortVideoCounter"
        private const val ACTION_TEST_SIGNAL = "com.shortvideo.counter.ACTION_TEST_SIGNAL"
        private const val INSPECT_THROTTLE_MS = 180L
        private const val CONTENT_INSPECT_THROTTLE_MS = 1500L
        private const val X_CONTENT_INSPECT_THROTTLE_MS = 350L
        private const val BILIBILI_CONTENT_INSPECT_THROTTLE_MS = 800L
        private val HORIZONTAL_PAGER_CLASSES = setOf(
            "RTMainScrollableViewPager",
            "RTMainFlippableViewPager",
            "XTabContainerCustomViewPager",
            "BannerViewPager"
        )
        private val IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "com.miui.systemui",
            "com.google.android.inputmethod.latin",
            "com.sohu.inputmethod.sogou.xiaomi",
            "com.baidu.input_mi",
            "com.iflytek.inputmethod.miui"
        )

        @Volatile
        var isServiceRunning: Boolean = false
            private set
    }
}
