package com.shortvideo.counter.detector

import com.shortvideo.counter.model.Platform
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVideoDetectorTest {

    private val detector = ShortVideoDetector()

    @Test
    fun douyin_feed_isDetected() {
        val snapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 4
        )
        val result = detector.detect(snapshot)
        assertTrue(result.isShortVideo)
    }

    @Test
    fun douyin_favoritesListAndFavoritesPlayback_areExcluded_whileAuthorDetailCounts() {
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
        assertFalse(detector.detect(favList, isInDouyinFavoritesSession = false).isShortVideo)

        val detailPage = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.detail.ultra.ui.UltraDetailActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 10,
            isFavoritedVideo = true
        )
        assertFalse(detector.detect(detailPage, isInDouyinFavoritesSession = true).isShortVideo)
        assertTrue(detector.detect(detailPage, isInDouyinFavoritesSession = false).isShortVideo)
    }

    @Test
    fun douyin_splashActivityFeed_isDetected() {
        val snapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.splash.SplashActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = false,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 2
        )
        assertTrue(detector.detect(snapshot).isShortVideo)
    }

    @Test
    fun douyin_landscapeFeedActivity_isDetected() {
        val snapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.longervideo.landscape.home.activity.LandscapeFeedActivity",
            screenWidth = 3200,
            screenHeight = 1440,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 0
        )
        val result = detector.detect(snapshot)
        assertTrue(result.isShortVideo)
    }

    @Test
    fun douyin_profileGrid_isExcluded() {
        val snapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 3,
            isProfileGridVisible = true
        )
        assertFalse(detector.detect(snapshot).isShortVideo)
    }

    @Test
    fun douyin_chatOrMall_isExcluded() {
        val chatSnapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.im.ChatRoomActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 1
        )
        assertFalse(detector.detect(chatSnapshot).isShortVideo)

        val mallTabSnapshot = WindowSnapshot(
            platform = Platform.DOUYIN,
            packageName = "com.ss.android.ugc.aweme",
            activityClassName = "com.ss.android.ugc.aweme.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 1,
            selectedBottomNavLabels = setOf("商城")
        )
        assertFalse(detector.detect(mallTabSnapshot).isShortVideo)
    }

    @Test
    fun bilibili_story_isDetected_butHomeAndLandscapeAreExcluded() {
        val detailSnapshot = WindowSnapshot(
            platform = Platform.BILIBILI,
            packageName = "com.bilibili.app.in",
            activityClassName = "com.bilibili.video.unitedvideodetail.UnitedBizDetailsActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = false,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 9,
            matchedViewIds = setOf("video_area", "video_container")
        )
        assertTrue(detector.detect(detailSnapshot).isShortVideo)

        val landscapeFullscreenDetail = detailSnapshot.copy(screenWidth = 3200, screenHeight = 1440)
        assertTrue(detector.detect(landscapeFullscreenDetail).isShortVideo)

        val storySnapshot = WindowSnapshot(
            platform = Platform.BILIBILI,
            packageName = "tv.danmaku.bili",
            activityClassName = "com.bilibili.video.story.StoryVideoActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 3
        )
        assertTrue(detector.detect(storySnapshot).isShortVideo)

        val homeSnapshot = WindowSnapshot(
            platform = Platform.BILIBILI,
            packageName = "tv.danmaku.bili",
            activityClassName = "tv.danmaku.bili.MainActivityV2",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 1,
            isBilibiliBrowsePage = true
        )
        assertFalse(detector.detect(homeSnapshot).isShortVideo)

        val liveSnapshot = detailSnapshot.copy(isLiveIndicatorVisible = true)
        assertFalse(detector.detect(liveSnapshot).isShortVideo)
    }

    @Test
    fun bilibili_mainActivityV2_homeGridWithStoryBadgeId_isExcluded() {
        val homeWithStoryBadge = WindowSnapshot(
            platform = Platform.BILIBILI,
            packageName = "com.bilibili.app.in",
            activityClassName = "tv.danmaku.bili.MainActivityV2",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 4,
            matchedViewIds = setOf("pager", "recycler_view", "story_badge"),
            isBilibiliBrowsePage = true
        )
        assertFalse(detector.detect(homeWithStoryBadge).isShortVideo)

        val homeWithoutGridFlag = homeWithStoryBadge.copy(isBilibiliBrowsePage = false)
        assertFalse(detector.detect(homeWithoutGridFlag).isShortVideo)
    }

    @Test
    fun youtube_shorts_isDetected_butRegularVideoIsExcluded() {
        val shortsSnapshot = WindowSnapshot(
            platform = Platform.YOUTUBE,
            packageName = "com.google.android.youtube",
            activityClassName = "com.google.android.apps.youtube.app.watchwhile.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 4,
            matchedViewIds = setOf("reel_recycler", "reel_player_overlay")
        )
        assertTrue(detector.detect(shortsSnapshot).isShortVideo)

        val normalWatchSnapshot = WindowSnapshot(
            platform = Platform.YOUTUBE,
            packageName = "com.google.android.youtube",
            activityClassName = "com.google.android.apps.youtube.app.watchwhile.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = false,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 1,
            matchedViewIds = setOf("watch_player", "related_list")
        )
        assertFalse(detector.detect(normalWatchSnapshot).isShortVideo)
    }

    @Test
    fun x_immersiveVideo_isDetected_butTimelineIsExcluded() {
        val immersiveSnapshot = WindowSnapshot(
            platform = Platform.X,
            packageName = "com.twitter.android",
            activityClassName = "com.twitter.explore.immersivemediaplayer.ImmersiveVideoActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 4
        )
        assertTrue(detector.detect(immersiveSnapshot).isShortVideo)

        val timelineSnapshot = WindowSnapshot(
            platform = Platform.X,
            packageName = "com.twitter.android",
            activityClassName = "com.twitter.app.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = false,
            rightEdgeActionCount = 1,
            matchedViewIds = setOf("list", "tweet_text")
        )
        assertFalse(detector.detect(timelineSnapshot).isShortVideo)

        val tallImageTimeline = WindowSnapshot(
            platform = Platform.X,
            packageName = "com.twitter.android",
            activityClassName = "com.x.android.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 13,
            isXTimelineChromeVisible = true
        )
        assertFalse(detector.detect(tallImageTimeline).isShortVideo)

        val adSnapshot = WindowSnapshot(
            platform = Platform.X,
            packageName = "com.twitter.android",
            activityClassName = "com.x.android.main.MainActivity",
            screenWidth = 1440,
            screenHeight = 3200,
            hasFullScreenVerticalPager = true,
            fullScreenPagerHasSinglePageItem = true,
            rightEdgeActionCount = 4,
            isXAdVisible = true
        )
        val adResult = detector.detect(adSnapshot)
        assertFalse(adResult.isShortVideo)
        org.junit.Assert.assertEquals("x_ad_excluded", adResult.reason)
    }
}
