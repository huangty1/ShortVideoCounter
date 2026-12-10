package com.shortvideo.counter.detector

import com.shortvideo.counter.model.CountMode
import com.shortvideo.counter.model.Platform
import kotlin.math.abs

data class TrackerStateOutput(
    val shouldShowOverlay: Boolean,
    val activePlatform: Platform?,
    val shouldResetSessionStats: Boolean,
    val isActivelyCounting: Boolean = true,
    val shouldCountVideo: Boolean = false
)

data class TickOutcome(
    val platform: Platform? = null,
    val shouldCountInitialVideo: Boolean = false,
    val millisToAdd: Long = 0L,
    val shouldHideOverlay: Boolean = false
) {
    val secondsToAdd: Long
        get() = millisToAdd / 1000L
    val shouldIncrementSecond: Boolean
        get() = millisToAdd > 0L
}

/**
 * Pure Kotlin state machine for confirming short-video entry, forward-only swipe counting,
 * continuous per-app timing while staying inside any monitored app, exit grace period, and resets.
 */
class VideoCountTracker(
    private var countMode: CountMode = CountMode.DAILY
) {
    private var activePlatform: Platform? = null
    private var shortVideoEnteredAtMs: Long = 0L
    private var initialVideoCounted: Boolean = false
    private var isPausedInApp: Boolean = false

    private var exitPendingSinceMs: Long = 0L
    private var lastAwayAtMs: Long = 0L
    private var isScreenOn: Boolean = true
    private var isCommentOverlayOpen: Boolean = false

    private var lastActivityName: String = ""
    private val maxScrollYByActivity = HashMap<String, Int>()
    private var maxReachedPagerIndex: Int = -1
    private var maxReachedScrollY: Int = -1
    private var lastFingerprint: String = ""
    private val seenXVideoFingerprints = LinkedHashSet<String>()
    private val seenBilibiliVideoKeys = LinkedHashSet<String>()
    private var currentBilibiliVideoKey: String = ""
    private var lastCountMs: Long = 0L
    private var lastClockMs: Long = 0L

    private var lastSawFavoritesListMs: Long = 0L
    private var cameFromAuthorProfile: Boolean = false
    private var inDouyinFavoritesDetail: Boolean = false

    fun setCountMode(mode: CountMode) {
        countMode = mode
    }

    fun isWatchingOrGrace(): Boolean = activePlatform != null

    fun isPausedInApp(): Boolean = isPausedInApp

    fun updateDouyinFavoritesContext(snapshot: WindowSnapshot, nowMs: Long): Boolean {
        if (snapshot.platform != Platform.DOUYIN) return false
        if (snapshot.isFavoritesListVisible) {
            lastSawFavoritesListMs = nowMs
            cameFromAuthorProfile = false
            inDouyinFavoritesDetail = false
            return false
        }
        if (snapshot.isProfileGridVisible) {
            cameFromAuthorProfile = true
            inDouyinFavoritesDetail = false
            return false
        }
        val activityLower = snapshot.activityClassName.lowercase()
        if ("detailactivity" in activityLower) {
            if (!inDouyinFavoritesDetail) {
                if (lastSawFavoritesListMs > 0L && (nowMs - lastSawFavoritesListMs) <= FAVORITES_ENTRY_WINDOW_MS) {
                    inDouyinFavoritesDetail = true
                } else if (lastSawFavoritesListMs == 0L && !cameFromAuthorProfile && snapshot.isFavoritedVideo) {
                    inDouyinFavoritesDetail = true
                }
            }
            return inDouyinFavoritesDetail
        }
        inDouyinFavoritesDetail = false
        return false
    }

    fun onActivityChanged(activityName: String) {
        if (activityName.isNotEmpty() && activityName != lastActivityName) {
            if (isMainFeedActivity(lastActivityName) && maxReachedScrollY >= 0) {
                maxScrollYByActivity[lastActivityName] = maxReachedScrollY
            }
            lastActivityName = activityName
            maxReachedScrollY = if (isMainFeedActivity(activityName)) {
                maxScrollYByActivity[activityName] ?: -1
            } else {
                -1
            }
            maxReachedPagerIndex = -1
        }
    }

    private fun isMainFeedActivity(name: String): Boolean {
        val lower = name.lowercase()
        return "mainactivity" in lower || "splashactivity" in lower
    }

    fun onDetectionUpdate(
        platform: Platform?,
        result: DetectionResult?,
        fingerprint: String,
        nowMs: Long
    ): TrackerStateOutput {
        if (platform != null && result != null && result.isShortVideo) {
            isCommentOverlayOpen = result.isCommentOverlayOpen
            val wasPaused = isPausedInApp
            isPausedInApp = false
            exitPendingSinceMs = 0L

            var shouldResetSession = false
            var shouldCountVideo = false
            if (activePlatform == null) {
                if (countMode == CountMode.SESSION &&
                    lastAwayAtMs > 0L &&
                    (nowMs - lastAwayAtMs) >= SESSION_RESET_MS
                ) {
                    shouldResetSession = true
                }
                activePlatform = platform
                shortVideoEnteredAtMs = nowMs
                lastClockMs = nowMs
                initialVideoCounted = false
                maxReachedPagerIndex = -1
                maxReachedScrollY = -1
                lastFingerprint = fingerprint
            } else if (activePlatform != platform) {
                activePlatform = platform
                shortVideoEnteredAtMs = nowMs
                lastClockMs = nowMs
                initialVideoCounted = false
                maxReachedPagerIndex = -1
                maxReachedScrollY = -1
                lastFingerprint = fingerprint
            } else {
                if ((platform == Platform.X || platform == Platform.BILIBILI) && wasPaused) {
                    // Re-entering X/Bilibili video from feed/timeline waits for loading frame to settle
                    initialVideoCounted = false
                    shortVideoEnteredAtMs = nowMs
                    if (platform == Platform.BILIBILI) {
                        currentBilibiliVideoKey = fingerprint
                    }
                } else if (!initialVideoCounted && (wasPaused || shortVideoEnteredAtMs <= 0L)) {
                    shortVideoEnteredAtMs = nowMs
                }
                if (lastClockMs <= 0L) {
                    lastClockMs = nowMs
                }
            }

            if (platform == Platform.X) {
                if (!initialVideoCounted) {
                    if (fingerprint.isNotEmpty()) {
                        lastFingerprint = fingerprint
                    }
                } else if (!result.isCommentOverlayOpen &&
                    isScreenOn &&
                    fingerprint.isNotEmpty() &&
                    fingerprint != lastFingerprint
                ) {
                    lastFingerprint = fingerprint
                    if (fingerprint !in seenXVideoFingerprints &&
                        (nowMs - lastCountMs) >= X_FINGERPRINT_SWIPE_COOLDOWN_MS
                    ) {
                        recordSeenXFingerprint(fingerprint)
                        lastCountMs = nowMs
                        shouldCountVideo = true
                    }
                }
            } else if (platform == Platform.BILIBILI) {
                if (!initialVideoCounted) {
                    if (fingerprint.isNotEmpty()) {
                        currentBilibiliVideoKey = fingerprint
                    }
                } else if (fingerprint.isNotEmpty() && isScreenOn) {
                    if (currentBilibiliVideoKey.isEmpty()) {
                        currentBilibiliVideoKey = fingerprint
                        recordSeenBilibiliKey(fingerprint)
                    } else if (fingerprint != currentBilibiliVideoKey) {
                        currentBilibiliVideoKey = fingerprint
                        if (fingerprint !in seenBilibiliVideoKeys &&
                            (nowMs - lastCountMs) >= BILIBILI_VIDEO_SWITCH_COOLDOWN_MS
                        ) {
                            recordSeenBilibiliKey(fingerprint)
                            lastCountMs = nowMs
                            shouldCountVideo = true
                        }
                    }
                }
            } else if (lastFingerprint.isEmpty() && fingerprint.isNotEmpty()) {
                lastFingerprint = fingerprint
            }

            return TrackerStateOutput(
                shouldShowOverlay = true,
                activePlatform = platform,
                shouldResetSessionStats = shouldResetSession,
                isActivelyCounting = true,
                shouldCountVideo = shouldCountVideo
            )
        }

        // Still inside a monitored app, but on a non-short-video screen (e.g. X timeline, Douyin profile, Bilibili home)
        if (platform != null) {
            isCommentOverlayOpen = false
            exitPendingSinceMs = 0L
            isPausedInApp = true
            shortVideoEnteredAtMs = 0L
            if (platform == Platform.BILIBILI) {
                currentBilibiliVideoKey = ""
            }

            var shouldResetSession = false
            if (activePlatform == null) {
                if (countMode == CountMode.SESSION &&
                    lastAwayAtMs > 0L &&
                    (nowMs - lastAwayAtMs) >= SESSION_RESET_MS
                ) {
                    shouldResetSession = true
                }
                activePlatform = platform
                lastClockMs = nowMs
                initialVideoCounted = false
                maxReachedPagerIndex = -1
                maxReachedScrollY = -1
                lastFingerprint = fingerprint
            } else if (activePlatform != platform) {
                activePlatform = platform
                lastClockMs = nowMs
                initialVideoCounted = false
                maxReachedPagerIndex = -1
                maxReachedScrollY = -1
                lastFingerprint = fingerprint
            } else if (lastClockMs <= 0L) {
                lastClockMs = nowMs
            }

            return TrackerStateOutput(
                shouldShowOverlay = true,
                activePlatform = platform,
                shouldResetSessionStats = shouldResetSession,
                isActivelyCounting = false
            )
        }

        // Left all monitored apps -> start exit grace period
        isCommentOverlayOpen = false
        if (activePlatform != null) {
            if (exitPendingSinceMs == 0L) {
                exitPendingSinceMs = nowMs
            }
            return TrackerStateOutput(
                shouldShowOverlay = true,
                activePlatform = activePlatform,
                shouldResetSessionStats = false,
                isActivelyCounting = !isPausedInApp
            )
        }

        return TrackerStateOutput(
            shouldShowOverlay = false,
            activePlatform = null,
            shouldResetSessionStats = false,
            isActivelyCounting = false
        )
    }

    fun onScrollEvent(
        platform: Platform,
        fromIndex: Int,
        toIndex: Int,
        isFullScreenContainer: Boolean,
        fingerprint: String,
        nowMs: Long,
        scrollDeltaX: Int = 0,
        scrollDeltaY: Int = 0,
        isHorizontalPager: Boolean = false,
        scrollX: Int = 0,
        scrollY: Int = 0,
        screenHeight: Int = 2400,
        containerClassName: String = "",
        containerViewId: String = ""
    ): Boolean {
        val current = activePlatform ?: return false
        if (current != platform || platform == Platform.X || platform == Platform.BILIBILI) return false
        if (isPausedInApp || isCommentOverlayOpen || !isScreenOn) return false

        // Strictly require an on-screen full-screen vertical container
        if (!isFullScreenContainer || isHorizontalPager) return false
        if (abs(scrollDeltaX) > abs(scrollDeltaY) && abs(scrollDeltaX) > 0) return false
        if (scrollX > 0 && scrollY == 0) return false

        val clsLower = containerClassName.lowercase()
        val idLower = containerViewId.lowercase()
        if (clsLower in NON_PAGER_LAYOUT_CLASSES || idLower == "scroll_layout" || idLower == "i+2") {
            return false
        }
        if (fromIndex >= 0 && toIndex >= 0 && (toIndex - fromIndex) >= 4) {
            return false
        }
        if (platform == Platform.DOUYIN && clsLower.isNotEmpty() && "viewpager" !in clsLower && idLower != "viewpager") {
            return false
        }

        val wasInitialCounted = initialVideoCounted
        val pageStepThreshold = (screenHeight * 0.35f).toInt().coerceAtLeast(600)

        // Signal 1: Forward-only vertical scrollY page stepping (e.g. Douyin ViewPager)
        if (scrollY > 0) {
            if (maxReachedScrollY < 0) {
                if (scrollDeltaY < 0) {
                    maxReachedScrollY = scrollY
                    return false
                }
                if (scrollY < pageStepThreshold) {
                    maxReachedScrollY = 0
                    return false
                }
                val validFirstForwardJump = (scrollDeltaY >= 5 || (scrollDeltaY == 0 && fromIndex >= 0)) &&
                    (nowMs - lastCountMs) >= PAGER_SWIPE_COOLDOWN_MS
                maxReachedScrollY = scrollY
                if (validFirstForwardJump) {
                    initialVideoCounted = true
                    shortVideoEnteredAtMs = 0L
                    lastCountMs = nowMs
                    if (fingerprint.isNotEmpty()) lastFingerprint = fingerprint
                    return true
                }
                return false
            }

            val forwardDelta = scrollY - maxReachedScrollY
            if (forwardDelta >= pageStepThreshold &&
                scrollDeltaY >= 0 &&
                (nowMs - lastCountMs) >= PAGER_SWIPE_COOLDOWN_MS
            ) {
                initialVideoCounted = true
                shortVideoEnteredAtMs = 0L
                maxReachedScrollY = scrollY
                lastCountMs = nowMs
                if (fingerprint.isNotEmpty()) lastFingerprint = fingerprint
                return true
            }

            if (forwardDelta in 1..450) {
                maxReachedScrollY = scrollY
            }
            return false
        }

        // Signal 2: Forward-only pager adapter index advance (RecyclerView / ViewPager2)
        if (fromIndex >= 0) {
            if (maxReachedPagerIndex < 0) {
                val validFirstAdvance = fromIndex > 0 &&
                    wasInitialCounted &&
                    scrollDeltaY >= 0 &&
                    (nowMs - lastCountMs) >= PAGER_SWIPE_COOLDOWN_MS
                maxReachedPagerIndex = fromIndex
                if (validFirstAdvance) {
                    initialVideoCounted = true
                    shortVideoEnteredAtMs = 0L
                    lastCountMs = nowMs
                    if (fingerprint.isNotEmpty()) lastFingerprint = fingerprint
                    return true
                }
                return false
            }

            val indexAdvance = fromIndex - maxReachedPagerIndex
            if (indexAdvance in 1..3 &&
                scrollDeltaY >= 0 &&
                (nowMs - lastCountMs) >= PAGER_SWIPE_COOLDOWN_MS
            ) {
                initialVideoCounted = true
                shortVideoEnteredAtMs = 0L
                maxReachedPagerIndex = fromIndex
                lastCountMs = nowMs
                if (fingerprint.isNotEmpty()) lastFingerprint = fingerprint
                return true
            }
            return false
        }

        // Signal 3: Forward-only large vertical delta fallback
        val deltaThreshold = (screenHeight * 0.15f).toInt().coerceAtLeast(250)
        if (scrollDeltaY >= deltaThreshold && (nowMs - lastCountMs) >= PAGER_SWIPE_COOLDOWN_MS) {
            initialVideoCounted = true
            shortVideoEnteredAtMs = 0L
            lastCountMs = nowMs
            if (fingerprint.isNotEmpty()) lastFingerprint = fingerprint
            return true
        }

        if (fingerprint.isNotEmpty() && lastFingerprint.isEmpty()) {
            lastFingerprint = fingerprint
        }
        return false
    }

    fun onPostScrollFingerprintCheck(
        platform: Platform,
        fingerprint: String,
        nowMs: Long
    ): Boolean {
        val current = activePlatform ?: return false
        if (current != platform || isPausedInApp || isCommentOverlayOpen || !isScreenOn) return false
        if (fingerprint.isEmpty()) return false
        if (lastFingerprint.isEmpty()) {
            lastFingerprint = fingerprint
            return false
        }
        if (fingerprint != lastFingerprint && (nowMs - lastCountMs) >= FINGERPRINT_SWIPE_COOLDOWN_MS) {
            lastCountMs = nowMs
            lastFingerprint = fingerprint
            return true
        }
        return false
    }

    fun onTickSecond(nowMs: Long): TickOutcome {
        if (!isScreenOn) {
            lastClockMs = 0L
            return TickOutcome()
        }

        if (exitPendingSinceMs > 0L) {
            if ((nowMs - exitPendingSinceMs) >= EXIT_GRACE_MS) {
                clearActiveState(nowMs)
                return TickOutcome(shouldHideOverlay = true)
            }
            lastClockMs = 0L
            return TickOutcome()
        }

        val current = activePlatform ?: return TickOutcome()

        var countInitial = false
        if (!isPausedInApp &&
            !initialVideoCounted &&
            shortVideoEnteredAtMs > 0L &&
            (nowMs - shortVideoEnteredAtMs) >= INITIAL_CONFIRM_MS
        ) {
            initialVideoCounted = true
            shortVideoEnteredAtMs = 0L
            if (current == Platform.X && lastFingerprint.isNotEmpty() && lastFingerprint in seenXVideoFingerprints) {
                countInitial = false
            } else if (current == Platform.BILIBILI &&
                currentBilibiliVideoKey.isNotEmpty() &&
                currentBilibiliVideoKey in seenBilibiliVideoKeys
            ) {
                countInitial = false
            } else {
                if (current == Platform.X && lastFingerprint.isNotEmpty()) {
                    recordSeenXFingerprint(lastFingerprint)
                } else if (current == Platform.BILIBILI && currentBilibiliVideoKey.isNotEmpty()) {
                    recordSeenBilibiliKey(currentBilibiliVideoKey)
                }
                lastCountMs = nowMs
                countInitial = true
            }
        }

        if (lastClockMs <= 0L) {
            lastClockMs = nowMs
            return TickOutcome(platform = current, shouldCountInitialVideo = countInitial)
        }

        val elapsed = (nowMs - lastClockMs).coerceIn(0L, MAX_SINGLE_TICK_MS)
        lastClockMs = nowMs

        return TickOutcome(
            platform = current,
            shouldCountInitialVideo = countInitial,
            millisToAdd = elapsed,
            shouldHideOverlay = false
        )
    }

    fun nextTickDelayMs(): Long = 100L

    fun onScreenOff(nowMs: Long) {
        isScreenOn = false
        lastClockMs = 0L
        if (activePlatform != null) {
            lastAwayAtMs = nowMs
        }
    }

    fun onScreenOn(nowMs: Long) {
        isScreenOn = true
        if (exitPendingSinceMs > 0L) {
            exitPendingSinceMs = nowMs
        }
        if (activePlatform != null) {
            lastClockMs = nowMs
        }
    }

    fun onManualReset(nowMs: Long, resetBaselineForTest: Boolean = false) {
        val currentFp = lastFingerprint
        val currentBiliKey = currentBilibiliVideoKey
        lastCountMs = nowMs
        lastClockMs = nowMs
        maxReachedPagerIndex = -1
        maxReachedScrollY = -1
        maxScrollYByActivity.clear()
        seenXVideoFingerprints.clear()
        seenBilibiliVideoKeys.clear()
        if (activePlatform == Platform.X && currentFp.isNotEmpty()) {
            lastFingerprint = currentFp
            recordSeenXFingerprint(currentFp)
        } else {
            lastFingerprint = ""
        }
        if (activePlatform == Platform.BILIBILI && currentBiliKey.isNotEmpty()) {
            currentBilibiliVideoKey = currentBiliKey
            recordSeenBilibiliKey(currentBiliKey)
        } else {
            currentBilibiliVideoKey = ""
        }
        if (resetBaselineForTest && activePlatform != null) {
            initialVideoCounted = true
            shortVideoEnteredAtMs = 0L
        }
    }

    fun onDayRollover() {
        seenXVideoFingerprints.clear()
        seenBilibiliVideoKeys.clear()
        currentBilibiliVideoKey = ""
        maxScrollYByActivity.clear()
        maxReachedPagerIndex = -1
        maxReachedScrollY = -1
    }

    private fun recordSeenXFingerprint(fp: String) {
        recordBoundedKey(seenXVideoFingerprints, fp)
    }

    private fun recordSeenBilibiliKey(key: String) {
        recordBoundedKey(seenBilibiliVideoKeys, key)
    }

    private fun recordBoundedKey(set: LinkedHashSet<String>, key: String) {
        if (key.isEmpty() || key in set) return
        if (set.size >= MAX_SEEN_X_FINGERPRINTS) {
            val oldest = set.firstOrNull()
            if (oldest != null) {
                set.remove(oldest)
            }
        }
        set.add(key)
    }

    fun getCurrentPlatform(): Platform? = activePlatform

    private fun clearActiveState(nowMs: Long) {
        activePlatform = null
        shortVideoEnteredAtMs = 0L
        initialVideoCounted = false
        isPausedInApp = false
        exitPendingSinceMs = 0L
        lastAwayAtMs = nowMs
        lastActivityName = ""
        maxScrollYByActivity.clear()
        maxReachedPagerIndex = -1
        maxReachedScrollY = -1
        lastFingerprint = ""
        currentBilibiliVideoKey = ""
        lastSawFavoritesListMs = 0L
        cameFromAuthorProfile = false
        inDouyinFavoritesDetail = false
        lastClockMs = 0L
    }

    companion object {
        const val INITIAL_CONFIRM_MS = 500L
        const val EXIT_GRACE_MS = 1500L
        const val SESSION_RESET_MS = 30_000L
        const val PAGER_SWIPE_COOLDOWN_MS = 380L
        const val FINGERPRINT_SWIPE_COOLDOWN_MS = 450L
        const val X_FINGERPRINT_SWIPE_COOLDOWN_MS = 350L
        const val BILIBILI_VIDEO_SWITCH_COOLDOWN_MS = 500L
        private const val MAX_SEEN_X_FINGERPRINTS = 500
        private const val MAX_SINGLE_TICK_MS = 15_000L
        private const val FAVORITES_ENTRY_WINDOW_MS = 15_000L
        private val NON_PAGER_LAYOUT_CLASSES = setOf(
            "linearlayout", "framelayout", "relativelayout", "scrollview", "nestedscrollview"
        )
    }
}
