package com.shortvideo.counter.detector

import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.model.CountMode
import com.shortvideo.counter.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCountTrackerTest {

    @Test
    fun initialConfirmCountsFirstVideoOnce_andTicksSeconds() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L

        val enter = tracker.onDetectionUpdate(
            platform = Platform.DOUYIN,
            result = DetectionResult(true, false, "douyin_feed_matched"),
            fingerprint = "fp1",
            nowMs = now
        )
        assertTrue(enter.shouldShowOverlay)
        assertEquals(Platform.DOUYIN, enter.activePlatform)

        val earlyTick = tracker.onTickSecond(now + 100L)
        assertFalse(earlyTick.shouldCountInitialVideo)
        assertEquals(100L, earlyTick.millisToAdd)

        now += 600L
        val confirmTick = tracker.onTickSecond(now)
        assertTrue(confirmTick.shouldCountInitialVideo)
        assertEquals(500L, confirmTick.millisToAdd)

        now += 400L
        val firstSecondTick = tracker.onTickSecond(now)
        assertFalse(firstSecondTick.shouldCountInitialVideo)
        assertEquals(400L, firstSecondTick.millisToAdd)

        now += 1_000L
        val nextTick = tracker.onTickSecond(now)
        assertFalse(nextTick.shouldCountInitialVideo)
        assertEquals(1_000L, nextTick.millisToAdd)
    }

    @Test
    fun swipeDeduplicatesPagerAndFingerprintSignals() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 10_000L
        tracker.onDetectionUpdate(
            Platform.YOUTUBE,
            DetectionResult(true, false, "youtube_shorts_id"),
            "fp_a",
            now
        )
        now += 600L
        assertTrue(tracker.onTickSecond(now).shouldCountInitialVideo)

        now += 1_000L
        val firstSwipe = tracker.onScrollEvent(
            platform = Platform.YOUTUBE,
            fromIndex = 1,
            toIndex = 1,
            isFullScreenContainer = true,
            fingerprint = "fp_b",
            nowMs = now
        )
        assertTrue(firstSwipe)

        now += 350L
        assertFalse(tracker.onPostScrollFingerprintCheck(Platform.YOUTUBE, "fp_b", now))
        assertFalse(tracker.onPostScrollFingerprintCheck(Platform.YOUTUBE, "fp_c", now))

        now += 800L
        assertTrue(
            tracker.onScrollEvent(
                platform = Platform.YOUTUBE,
                fromIndex = 2,
                toIndex = 2,
                isFullScreenContainer = true,
                fingerprint = "fp_c",
                nowMs = now
            )
        )
    }

    @Test
    fun ignoresHorizontalAndNonFullscreenScrolls() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L
        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp0",
            now
        )
        now += 600L
        assertTrue(tracker.onTickSecond(now).shouldCountInitialVideo)

        now += 500L
        // Non-fullscreen comment RecyclerView scroll must be ignored
        assertFalse(
            tracker.onScrollEvent(
                platform = Platform.DOUYIN,
                fromIndex = 5,
                toIndex = 10,
                isFullScreenContainer = false,
                fingerprint = "fp_comment",
                nowMs = now,
                scrollDeltaY = 600
            )
        )

        // Horizontal carousel scroll must be ignored
        assertFalse(
            tracker.onScrollEvent(
                platform = Platform.DOUYIN,
                fromIndex = 1,
                toIndex = 1,
                isFullScreenContainer = true,
                fingerprint = "fp_tab",
                nowMs = now,
                scrollDeltaX = 600,
                scrollDeltaY = 0,
                scrollX = 702,
                scrollY = 0,
                isHorizontalPager = false
            )
        )

        // Fullscreen vertical swipe works
        assertTrue(
            tracker.onScrollEvent(
                platform = Platform.DOUYIN,
                fromIndex = 1,
                toIndex = 1,
                isFullScreenContainer = true,
                fingerprint = "fp1",
                nowMs = now,
                scrollDeltaX = 0,
                scrollDeltaY = 900,
                isHorizontalPager = false
            )
        )
    }

    @Test
    fun douyin_realTrace_fourSwipesWithCommentScrolling_countsExactlyFour() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp_init",
            now
        )
        tracker.onManualReset(now, resetBaselineForTest = true)

        // Comment scrolling on video 0 (even if isCommentOverlayOpen wasn't caught once)
        now += 15_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 0, 5, false, "c1", now, scrollDeltaY = 61, scrollY = 0, screenHeight = 3200)) count++
        now += 1_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 5, 10, false, "c2", now, scrollDeltaY = 61, scrollY = 0, screenHeight = 3200)) count++

        // Swipe 1: ViewPager sy=17730, dy=557, then settle sy=17736, dy=6
        now += 2_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v1", now, scrollDeltaY = 557, scrollY = 17730, screenHeight = 3200)) count++
        now += 216L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v1", now, scrollDeltaY = 6, scrollY = 17736, screenHeight = 3200)) count++
        // Off-screen preloaded RecyclerView g1r (full=false now)
        now += 114L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, false, "v1", now, scrollDeltaY = 0, scrollY = 0, screenHeight = 3200)) count++

        // Heavy comment scrolling on video 1 (rj= RecyclerView, full=false)
        for (i in 1..8) {
            now += 800L
            if (tracker.onScrollEvent(Platform.DOUYIN, i * 4, i * 4 + 4, false, "c_$i", now, scrollDeltaY = 700, scrollY = 0, screenHeight = 3200)) count++
        }

        // Swipe 2: ViewPager sy=19953 (+2217)
        now += 3_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v2", now, scrollDeltaY = 19, scrollY = 19953, screenHeight = 3200)) count++

        // Horizontal carousel inside feed (x-8 sx=702..1080)
        now += 9_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 1, 1, true, "v2b", now, scrollDeltaX = 389, scrollDeltaY = 0, scrollX = 702, scrollY = 0, screenHeight = 3200)) count++
        now += 130L
        if (tracker.onScrollEvent(Platform.DOUYIN, 1, 1, true, "v2b", now, scrollDeltaX = 97, scrollDeltaY = 0, scrollX = 1028, scrollY = 0, screenHeight = 3200)) count++

        // Swipe 3: ViewPager sy=22170 (+2217)
        now += 1_500L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v3", now, scrollDeltaY = 12, scrollY = 22170, screenHeight = 3200)) count++

        // Swipe 4: ViewPager sy=24387 (+2217)
        now += 6_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v4", now, scrollDeltaY = 18, scrollY = 24387, screenHeight = 3200)) count++

        assertEquals(4, count)
    }

    @Test
    fun douyin_fiveMinuteRealTrace_mainFeedAndUltraDetail_countsExactly22() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp_init",
            now
        )
        tracker.onManualReset(now, resetBaselineForTest = true)

        // 1..9 in MainActivity feed (sy = 28821 -> 46557)
        val firstMainBatch = listOf(
            28821 to 95, 31031 to 551, 33239 to 846, 35465 to 586, 37687 to 355,
            39906 to 11, 42123 to 18, 44340 to 4, 46557 to 9
        )
        for ((sy, dy) in firstMainBatch) {
            now += 10_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v", now, scrollDeltaY = dy, scrollY = sy, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }

        // Browsing author profile grid (scroll_layout + i+2): must count 0
        now += 10_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "p", now, scrollDeltaY = 54, scrollY = 980, screenHeight = 3200, containerClassName = "LinearLayout", containerViewId = "scroll_layout")) count++
        now += 1_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 6, 20, true, "p", now, scrollDeltaY = 18, scrollY = 0, screenHeight = 3200, containerClassName = "RecyclerView", containerViewId = "i+2")) count++
        now += 1_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 54, 68, true, "p", now, scrollDeltaY = -5, scrollY = 0, screenHeight = 3200, containerClassName = "RecyclerView", containerViewId = "i+2")) count++

        // Enter UltraDetailActivity and swipe 6 videos (sy = 110 -> 2216 -> 2217, 4432 -> 4434, 6366 -> 6651, 8868, 11085, 13299 -> 13302)
        tracker.onActivityChanged("com.ss.android.ugc.aweme.detail.ultra.ui.UltraDetailActivity")
        now += 5_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u1", now, scrollDeltaY = 110, scrollY = 110, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        now += 350L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u1", now, scrollDeltaY = 140, scrollY = 2216, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        now += 135L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u1", now, scrollDeltaY = 1, scrollY = 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        now += 12_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u2", now, scrollDeltaY = 559, scrollY = 4432, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        now += 10L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u2", now, scrollDeltaY = 2, scrollY = 4434, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        now += 11_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u3", now, scrollDeltaY = 1932, scrollY = 6366, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        now += 190L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u3", now, scrollDeltaY = 285, scrollY = 6651, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        now += 9_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u4", now, scrollDeltaY = 10, scrollY = 8868, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        now += 10_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u5", now, scrollDeltaY = 15, scrollY = 11085, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        now += 6_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u6", now, scrollDeltaY = 424, scrollY = 13299, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        now += 5L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "u6", now, scrollDeltaY = 3, scrollY = 13302, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++

        // Return to MainActivity feed (4 more + profile + 3 more = 7 more)
        tracker.onActivityChanged("com.ss.android.ugc.aweme.main.MainActivity")
        val secondMainBatch = listOf(
            48774 to 20, 50983 to 852, 53201 to 792, 55413 to 557
        )
        for ((sy, dy) in secondMainBatch) {
            now += 8_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v", now, scrollDeltaY = dy, scrollY = sy, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }

        // Another profile visit (scroll_layout + i+2): must count 0
        now += 8_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "p2", now, scrollDeltaY = 550, scrollY = 550, screenHeight = 3200, containerClassName = "LinearLayout", containerViewId = "scroll_layout")) count++
        now += 2_000L
        if (tracker.onScrollEvent(Platform.DOUYIN, 5, 11, true, "p2", now, scrollDeltaY = -390, scrollY = 0, screenHeight = 3200, containerClassName = "RecyclerView", containerViewId = "i+2")) count++

        // Final 3 in MainActivity feed (57630 -> 62076)
        val thirdMainBatch = listOf(57630 to 721, 59851 to 647, 62076 to 9)
        for ((sy, dy) in thirdMainBatch) {
            now += 10_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v", now, scrollDeltaY = dy, scrollY = sy, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }

        assertEquals(22, count)
    }

    @Test
    fun upwardSwipesAndRewatchingAlreadySeenVideos_areNotCounted() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L

        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp0",
            now
        )
        tracker.onManualReset(now, resetBaselineForTest = true)

        // ScrollY mode (Douyin): forward to 2217 -> count, forward to 4434 -> count
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v1", now, scrollDeltaY = 500, scrollY = 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v2", now, scrollDeltaY = 500, scrollY = 4434, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))

        // Swipe UP (backward) back to 2217 -> must NOT count
        now += 1_000L
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v1", now, scrollDeltaY = -500, scrollY = 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))

        // Swipe DOWN back to already-seen 4434 -> must NOT double-count
        now += 1_000L
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v2", now, scrollDeltaY = 500, scrollY = 4434, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))

        // Swipe DOWN to new video 6651 -> MUST count
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v3", now, scrollDeltaY = 500, scrollY = 6651, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))

        // Index mode (YouTube Shorts): forward 1 -> 2 -> backward 1 -> forward 2 -> forward 3
        val ytTracker = VideoCountTracker(CountMode.DAILY)
        var t = 1_000L
        ytTracker.onDetectionUpdate(Platform.YOUTUBE, DetectionResult(true, false, "yt"), "a", t)
        t += 600L
        assertTrue(ytTracker.onTickSecond(t).shouldCountInitialVideo)
        t += 1_000L
        assertTrue(ytTracker.onScrollEvent(Platform.YOUTUBE, 1, 1, true, "b", t, scrollDeltaY = 500))
        t += 1_000L
        assertTrue(ytTracker.onScrollEvent(Platform.YOUTUBE, 2, 2, true, "c", t, scrollDeltaY = 500))
        t += 1_000L
        assertFalse(ytTracker.onScrollEvent(Platform.YOUTUBE, 1, 1, true, "b", t, scrollDeltaY = -500))
        t += 1_000L
        assertFalse(ytTracker.onScrollEvent(Platform.YOUTUBE, 2, 2, true, "c", t, scrollDeltaY = 500))
        t += 1_000L
        assertTrue(ytTracker.onScrollEvent(Platform.YOUTUBE, 3, 3, true, "d", t, scrollDeltaY = 500))
    }

    @Test
    fun authorProfileInDouyin_keepsOverlayVisiblePaused_andHidesOnlyAfterLeavingApp() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L

        val enterFeed = tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp1",
            now
        )
        assertTrue(enterFeed.shouldShowOverlay)
        assertTrue(enterFeed.isActivelyCounting)
        now += 600L
        assertTrue(tracker.onTickSecond(now).shouldCountInitialVideo)

        // Swipe into author's profile (still inside Douyin, non-short-video)
        now += 1_000L
        val enterProfile = tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(false, false, "douyin_profile_grid_excluded"),
            "fp_profile",
            now
        )
        assertTrue(enterProfile.shouldShowOverlay)
        assertFalse(enterProfile.isActivelyCounting)

        // Time ticks while on profile in Douyin must STILL increment seconds (continuous timing) and keep overlay visible
        for (i in 1..4) {
            now += 1_000L
            val tick = tracker.onTickSecond(now)
            assertTrue(tick.shouldIncrementSecond)
            assertFalse(tick.shouldHideOverlay)
        }

        // Leave Douyin completely (e.g. home launcher) -> hides after 1.5s grace
        now += 500L
        val leaveApp = tracker.onDetectionUpdate(null, null, "", now)
        assertTrue(leaveApp.shouldShowOverlay)
        now += 1_600L
        assertTrue(tracker.onTickSecond(now).shouldHideOverlay)
    }

    @Test
    fun douyin_favoritesPlayback_keepsTimingWithoutCountingSwipes_whileHomeFeedCounts() {
        val detector = ShortVideoDetector()
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L

        // 1. User opens Favorites list ("我的收藏夹")
        val favList = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 0,
            isFavoritesListVisible = true
        )
        val inFav1 = tracker.updateDouyinFavoritesContext(favList, now)
        val out1 = tracker.onDetectionUpdate(Platform.DOUYIN, detector.detect(favList, inFav1), "fav_list", now)
        assertTrue(out1.shouldShowOverlay)
        assertFalse(out1.isActivelyCounting)

        // Timer keeps ticking inside Douyin Favorites list
        now += 1_000L
        assertTrue(tracker.onTickSecond(now).shouldIncrementSecond)

        // 2. Tap into a video inside Favorites -> UltraDetailActivity
        now += 1_000L
        tracker.onActivityChanged("com.ss.android.ugc.aweme.detail.ultra.ui.UltraDetailActivity")
        val favVideo = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.detail.ultra.ui.UltraDetailActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 12,
            isFavoritedVideo = true
        )
        val inFav2 = tracker.updateDouyinFavoritesContext(favVideo, now)
        assertTrue(inFav2)
        val out2 = tracker.onDetectionUpdate(Platform.DOUYIN, detector.detect(favVideo, inFav2), "fav_v1", now)
        assertTrue(out2.shouldShowOverlay)
        assertFalse(out2.isActivelyCounting)

        // Timer keeps ticking, but swipes inside Favorites playback are NOT counted
        now += 1_000L
        assertTrue(tracker.onTickSecond(now).shouldIncrementSecond)
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "fav_v2", now, scrollDeltaY = 500, scrollY = 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))

        // 3. Return to Home feed -> timing continues AND swipes ARE counted
        now += 2_000L
        tracker.onActivityChanged("com.ss.android.ugc.aweme.splash.SplashActivity")
        val homeFeed = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.splash.SplashActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 10
        )
        val inFav3 = tracker.updateDouyinFavoritesContext(homeFeed, now)
        assertFalse(inFav3)
        val out3 = tracker.onDetectionUpdate(Platform.DOUYIN, detector.detect(homeFeed, inFav3), "home_1", now)
        assertTrue(out3.shouldShowOverlay)
        assertTrue(out3.isActivelyCounting)
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "home_2", now, scrollDeltaY = 500, scrollY = 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager"))
    }

    @Test
    fun delayedTicksUnderThrottling_stillRecordExactRealElapsedSeconds() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 10_000L
        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_feed_matched"),
            "fp1",
            now
        )

        var totalMillis = 0L
        // Simulate irregular delayed ticks: +1300ms, +2400ms, +1800ms, +500ms = 6000ms real time
        now += 1_300L
        totalMillis += tracker.onTickSecond(now).millisToAdd
        now += 2_400L
        totalMillis += tracker.onTickSecond(now).millisToAdd
        now += 1_800L
        totalMillis += tracker.onTickSecond(now).millisToAdd
        now += 500L
        totalMillis += tracker.onTickSecond(now).millisToAdd

        assertEquals(6_000L, totalMillis)
    }

    @Test
    fun formatDurationTenths_formatsWithSingleDecimalPlace() {
        assertEquals("00:00.0", StatsRepository.formatDurationTenths(0L))
        assertEquals("02:03.4", StatsRepository.formatDurationTenths(123_450L))
        assertEquals("1:01:01.9", StatsRepository.formatDurationTenths(3_661_900L))
    }

    @Test
    fun douyin_landscapeFeed_forwardAndBackwardSwipes_countedAccurately() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L
        tracker.onActivityChanged("com.ss.android.ugc.aweme.longervideo.landscape.home.activity.LandscapeFeedActivity")
        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, false, "douyin_landscape_feed_matched"),
            "l0",
            now
        )
        now += 600L
        assertTrue(tracker.onTickSecond(now).shouldCountInitialVideo)

        // Initial settle at item 0
        now += 500L
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, 0, 0, true, "l0", now, scrollDeltaY = 0, scrollY = 0, screenHeight = 1440, containerClassName = "ViewPager", containerViewId = "rfv"))
        // Forward to item 1 -> count
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, 1, 1, true, "l1", now, scrollDeltaY = 105, scrollY = 0, screenHeight = 1440, containerClassName = "ViewPager", containerViewId = "rfv"))
        // Backward to item 0 -> ignore
        now += 1_000L
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, 0, 0, true, "l0", now, scrollDeltaY = -103, scrollY = 0, screenHeight = 1440, containerClassName = "ViewPager", containerViewId = "rfv"))
        // Re-watch item 1 -> ignore
        now += 1_000L
        assertFalse(tracker.onScrollEvent(Platform.DOUYIN, 1, 1, true, "l1", now, scrollDeltaY = 134, scrollY = 0, screenHeight = 1440, containerClassName = "ViewPager", containerViewId = "rfv"))
        // Forward to new item 2 -> count
        now += 1_000L
        assertTrue(tracker.onScrollEvent(Platform.DOUYIN, 2, 2, true, "l2", now, scrollDeltaY = 120, scrollY = 0, screenHeight = 1440, containerClassName = "ViewPager", containerViewId = "rfv"))
    }

    @Test
    fun upwardTenVideosToZero_thenDownEightAndDownThirteen_exactMatch() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L
        tracker.onDetectionUpdate(Platform.DOUYIN, DetectionResult(true, false, "douyin_feed_matched"), "v0", now)
        tracker.onManualReset(now, resetBaselineForTest = true)

        var count = 0
        // Swipe forward 10 videos (sy = 2217 .. 22170)
        for (i in 1..10) {
            now += 1_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v$i", now, scrollDeltaY = 500, scrollY = i * 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }
        assertEquals(10, count)

        // Swipe up 10 videos all the way back to sy=0 (i = 9 down to 0) -> must add 0
        for (i in 9 downTo 0) {
            now += 1_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v$i", now, scrollDeltaY = -500, scrollY = i * 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }
        assertEquals(10, count)

        // Swipe down 8 videos (i = 1..8) -> must add 0
        for (i in 1..8) {
            now += 1_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v$i", now, scrollDeltaY = 500, scrollY = i * 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }
        assertEquals(10, count)

        // Swipe down 5 more videos from 8 to 13 (total 13 down from 0) -> must add +3 (videos 11, 12, 13)
        for (i in 9..13) {
            now += 1_000L
            if (tracker.onScrollEvent(Platform.DOUYIN, -1, -1, true, "v$i", now, scrollDeltaY = 500, scrollY = i * 2217, screenHeight = 3200, containerClassName = "ViewPager", containerViewId = "viewpager")) count++
        }
        assertEquals(13, count)
    }

    @Test
    fun ignoresScrollWhenCommentOverlayIsOpen() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 5_000L
        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, isCommentOverlayOpen = false, "douyin_feed"),
            "fp1",
            now
        )
        now += 600L
        tracker.onTickSecond(now)

        now += 500L
        tracker.onDetectionUpdate(
            Platform.DOUYIN,
            DetectionResult(true, isCommentOverlayOpen = true, "douyin_feed"),
            "fp_comments",
            now
        )

        now += 1_000L
        assertFalse(
            tracker.onScrollEvent(
                platform = Platform.DOUYIN,
                fromIndex = 2,
                toIndex = 2,
                isFullScreenContainer = true,
                fingerprint = "fp_comments_scrolled",
                nowMs = now
            )
        )
    }

    @Test
    fun exitGraceAndSessionResetBehavior() {
        val tracker = VideoCountTracker(CountMode.SESSION)
        var now = 1_000L
        tracker.onDetectionUpdate(
            Platform.BILIBILI,
            DetectionResult(true, false, "bilibili_story"),
            "fp1",
            now
        )
        now += 600L
        tracker.onTickSecond(now)

        now += 500L
        val leave = tracker.onDetectionUpdate(null, null, "", now)
        assertTrue(leave.shouldShowOverlay)

        val beforeGrace = tracker.onTickSecond(now + 1_000L)
        assertFalse(beforeGrace.shouldHideOverlay)

        now += 1_600L
        val afterGrace = tracker.onTickSecond(now)
        assertTrue(afterGrace.shouldHideOverlay)

        now += 31_000L
        val reenter = tracker.onDetectionUpdate(
            Platform.X,
            DetectionResult(true, false, "x_immersive"),
            "fp_x1",
            now
        )
        assertTrue(reenter.shouldResetSessionStats)
    }

    @Test
    fun xTimeline_timesWithoutCounting_thenEnteringShortVideoCounts() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var now = 1_000L

        // 1. Open X timeline -> overlay shows in paused (timing-only) state
        val timeline = tracker.onDetectionUpdate(
            Platform.X,
            DetectionResult(false, false, "x_timeline_excluded"),
            "x_tl_1",
            now
        )
        assertTrue(timeline.shouldShowOverlay)
        assertFalse(timeline.isActivelyCounting)
        assertEquals(Platform.X, timeline.activePlatform)

        // 2. Time ticks continuously while scrolling X timeline, but initial video & scroll must NOT count
        now += 2_000L
        val tick1 = tracker.onTickSecond(now)
        assertEquals(Platform.X, tick1.platform)
        assertEquals(2_000L, tick1.millisToAdd)
        assertFalse(tick1.shouldCountInitialVideo)
        assertFalse(tracker.onScrollEvent(Platform.X, -1, -1, true, "x_tl_2", now, scrollDeltaY = 800))

        // 3. Enter X immersive short video -> counts initial video #1 after 500ms and keeps timing
        val shortVideo = tracker.onDetectionUpdate(
            Platform.X,
            DetectionResult(true, false, "x_immersive_activity"),
            "x_vid_1",
            now
        )
        assertTrue(shortVideo.shouldShowOverlay)
        assertTrue(shortVideo.isActivelyCounting)

        now += 600L
        val tick2 = tracker.onTickSecond(now)
        assertEquals(Platform.X, tick2.platform)
        assertEquals(600L, tick2.millisToAdd)
        assertTrue(tick2.shouldCountInitialVideo)
    }

    @Test
    fun xShortVideo_fingerprintSwipes_countNewVideos_ignoreUpwardRewatchAndComments() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        // 1. Initial X video: @creator_1 -> initial confirm counts 1
        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_1", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)

        // 2. Swipe forward to @creator_2 -> counts 2
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_2", now).shouldCountVideo) count++
        assertEquals(2, count)

        // 3. Open tweet comments (excluded as timeline) -> paused, count stays 2
        now += 1_000L
        val comments = tracker.onDetectionUpdate(Platform.X, DetectionResult(false, false, "x_timeline_excluded"), "fp_comments", now)
        assertFalse(comments.shouldCountVideo)
        assertFalse(comments.isActivelyCounting)

        // 4. Return from comments to same @creator_2 video -> after 500ms settle must NOT double count
        now += 1_000L
        val returnSame = tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_2", now)
        assertFalse(returnSame.shouldCountVideo)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(2, count)

        // 5. Swipe forward to @creator_3 -> counts 3
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_3", now).shouldCountVideo) count++
        assertEquals(3, count)

        // 6. Swipe forward to @creator_4 -> counts 4
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_4", now).shouldCountVideo) count++
        assertEquals(4, count)

        // 7. Swipe UP back to @creator_3 and @creator_2 -> must NOT count
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_3", now).shouldCountVideo) count++
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_2", now).shouldCountVideo) count++
        assertEquals(4, count)

        // 8. Swipe DOWN back through seen @creator_3 and @creator_4 -> must NOT count
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_3", now).shouldCountVideo) count++
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_4", now).shouldCountVideo) count++
        assertEquals(4, count)

        // 9. Swipe DOWN to brand-new @user5 -> counts 5
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_user5", now).shouldCountVideo) count++
        assertEquals(5, count)
    }

    @Test
    fun xShortVideo_upTenDownEightDownThirteen_exactMatch() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_0", now)
        now += 600L
        tracker.onTickSecond(now)
        tracker.onManualReset(now, resetBaselineForTest = true)

        // Forward 10 videos (1..10)
        for (i in 1..10) {
            now += 500L
            if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_$i", now).shouldCountVideo) count++
        }
        assertEquals(10, count)

        // Up 10 videos (9 downTo 0) -> +0
        for (i in 9 downTo 0) {
            now += 500L
            if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_$i", now).shouldCountVideo) count++
        }
        assertEquals(10, count)

        // Down 8 videos (1..8) -> +0
        for (i in 1..8) {
            now += 500L
            if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_$i", now).shouldCountVideo) count++
        }
        assertEquals(10, count)

        // Down 5 more videos (9..13) -> +3 (11, 12, 13)
        for (i in 9..13) {
            now += 500L
            if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_$i", now).shouldCountVideo) count++
        }
        assertEquals(13, count)
    }

    @Test
    fun xShortVideo_reenterSameVideoAfterExit_doesNotDoubleCount_andResetsOnDayRollover() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_same", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)

        // Leave X past 1.5s exit grace
        now += 500L
        tracker.onDetectionUpdate(null, null, "", now)
        now += 1_600L
        assertTrue(tracker.onTickSecond(now).shouldHideOverlay)

        // Re-enter X on the exact same video -> must NOT double count
        now += 2_000L
        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_same", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)

        // Midnight rollover -> leave/re-enter now counts the new day's video
        tracker.onDayRollover()
        now += 500L
        tracker.onDetectionUpdate(null, null, "", now)
        now += 1_600L
        assertTrue(tracker.onTickSecond(now).shouldHideOverlay)
        now += 1_000L
        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "x_same", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(2, count)
    }

    @Test
    fun xShortVideo_afterAd_withDelayedComposeScrollEvent_countsNextVideo() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        // 1. Watching @creator_1 -> counted = 1
        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_1", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)

        // 2. Swipe to X Ad (@ad_account) -> excluded, count stays 1
        now += 1_000L
        val adUpdate = tracker.onDetectionUpdate(Platform.X, DetectionResult(false, false, "x_ad_excluded"), "fp_ad", now)
        assertFalse(adUpdate.shouldCountVideo)
        assertFalse(adUpdate.isActivelyCounting)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)

        // 3. Swipe past ad to @creator_2 -> enters x_fullscreen_video_feed
        now += 1_000L
        val afterAd = tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_2", now)
        assertTrue(afterAd.isActivelyCounting)
        assertFalse(afterAd.shouldCountVideo)

        // 250ms later, X Compose emits delayed TYPE_VIEW_SCROLLED (dx=-1, dy=-1) -> MUST NOT cancel initialVideoCounted!
        now += 250L
        assertFalse(
            tracker.onScrollEvent(
                platform = Platform.X,
                fromIndex = -1,
                toIndex = -1,
                isFullScreenContainer = true,
                fingerprint = "fp_video_2",
                nowMs = now,
                scrollDeltaX = -1,
                scrollDeltaY = -1,
                scrollY = 64000,
                screenHeight = 3200
            )
        )

        // 300ms later (total 550ms >= INITIAL_CONFIRM_MS) -> @creator_2 MUST be counted (count = 2)
        now += 300L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(2, count)

        // 4. Swipe UP back to the ad, then DOWN back to @creator_2 -> must NOT double-count @creator_2
        now += 1_000L
        tracker.onDetectionUpdate(Platform.X, DetectionResult(false, false, "x_ad_excluded"), "fp_ad", now)
        now += 1_000L
        tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_2", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(2, count)

        // 5. Swipe DOWN to @creator_3 -> MUST count (count = 3)
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.X, DetectionResult(true, false, "x_fullscreen_video_feed"), "fp_video_3", now).shouldCountVideo) count++
        assertEquals(3, count)
    }

    @Test
    fun bilibili_openedVideos_countsDistinctOpens_ignoresScrollCommentsAndFullscreenRotation() {
        val tracker = VideoCountTracker(CountMode.DAILY)
        var count = 0
        var now = 1_000L

        // 1. Open Bilibili home (browse excluded) -> timing only, count stays 0
        val home = tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(false, false, "bilibili_browse_excluded"), "", now)
        assertTrue(home.shouldShowOverlay)
        assertFalse(home.isActivelyCounting)
        now += 1_000L
        val homeTick = tracker.onTickSecond(now)
        assertEquals(1_000L, homeTick.millisToAdd)
        assertFalse(homeTick.shouldCountInitialVideo)

        // 2. Tap into Video 1 (loading key="" -> 500ms initial confirm counts 1, then header key binds without double-counting)
        tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(1, count)
        now += 400L
        if (tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "up_1|t1", now).shouldCountVideo) count++
        assertEquals(1, count)

        // 3. Scroll description/comments, switch to comments tab / fullscreen landscape (key=""), then back to portrait (key="up_1|t1") -> count stays 1
        now += 800L
        assertFalse(tracker.onScrollEvent(Platform.BILIBILI, 0, 5, false, "up_1|t1", now, scrollDeltaY = 700))
        tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "", now)
        now += 1_500L
        if (tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "up_1|t1", now).shouldCountVideo) count++
        assertEquals(1, count)

        // 4. Press Back to Home (browse excluded) -> tap Video 2 (key="" -> confirm counts 2, then "up_2|t2" binds)
        now += 1_000L
        tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(false, false, "bilibili_browse_excluded"), "", now)
        now += 1_000L
        tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "", now)
        now += 600L
        if (tracker.onTickSecond(now).shouldCountInitialVideo) count++
        assertEquals(2, count)
        now += 400L
        if (tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "up_2|t2", now).shouldCountVideo) count++
        assertEquals(2, count)

        // 5. Tap related Video 3 directly inside UnitedBizDetailsActivity -> counts 3
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "UP3|t3", now).shouldCountVideo) count++
        assertEquals(3, count)

        // 6. Press Back to Video 2 ("up_2|t2", already seen) -> does NOT double-count
        now += 1_000L
        if (tracker.onDetectionUpdate(Platform.BILIBILI, DetectionResult(true, false, "bilibili_video_detail"), "up_2|t2", now).shouldCountVideo) count++
        assertEquals(3, count)
    }
}
