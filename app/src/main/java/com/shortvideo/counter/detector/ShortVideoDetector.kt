package com.shortvideo.counter.detector

import com.shortvideo.counter.model.Platform

/**
 * Rule-based short-video UI detector for Douyin, Bilibili Story, YouTube Shorts, and X Immersive Video.
 */
class ShortVideoDetector {

    fun detect(
        snapshot: WindowSnapshot,
        isInDouyinFavoritesSession: Boolean = false
    ): DetectionResult {
        val activityLower = snapshot.activityClassName.lowercase()
        return when (snapshot.platform) {
            Platform.DOUYIN -> detectDouyin(snapshot, activityLower, isInDouyinFavoritesSession)
            Platform.BILIBILI -> detectBilibili(snapshot, activityLower)
            Platform.YOUTUBE -> detectYoutube(snapshot, activityLower)
            Platform.X -> detectX(snapshot, activityLower)
        }
    }

    private fun detectDouyin(
        snapshot: WindowSnapshot,
        activityLower: String,
        isInDouyinFavoritesSession: Boolean
    ): DetectionResult {
        if (DOUYIN_EXCLUDED_ACTIVITIES.any { it in activityLower }) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "douyin_excluded_activity")
        }
        if (snapshot.selectedBottomNavLabels.any { it in DOUYIN_EXCLUDED_TABS }) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "douyin_excluded_tab")
        }
        if (snapshot.isFavoritesListVisible) {
            return DetectionResult(false, false, "douyin_favorites_list_excluded")
        }
        if (isInDouyinFavoritesSession && "detailactivity" in activityLower) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "douyin_favorites_video_excluded")
        }
        if (snapshot.isProfileGridVisible) {
            return DetectionResult(false, false, "douyin_profile_grid_excluded")
        }
        if (snapshot.isLiveIndicatorVisible && !snapshot.hasFullScreenVerticalPager) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "douyin_live")
        }
        if (snapshot.isLiveIndicatorVisible && "live" in activityLower) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "douyin_live_activity")
        }

        val hasFeedActivityHint = DOUYIN_FEED_ACTIVITIES.any { it in activityLower } &&
            (snapshot.fullScreenPagerHasSinglePageItem || snapshot.matchedViewIds.any { "feed" in it || "aweme" in it || "pager" in it })

        val matched = snapshot.hasFullScreenVerticalPager ||
            snapshot.rightEdgeActionCount >= 3 ||
            hasFeedActivityHint

        val reason = when {
            !matched -> "douyin_not_feed"
            !snapshot.isPortrait -> "douyin_landscape_feed_matched"
            else -> "douyin_feed_matched"
        }
        return DetectionResult(
            isShortVideo = matched,
            isCommentOverlayOpen = snapshot.isCommentOverlayOpen,
            reason = reason
        )
    }

    private fun detectBilibili(snapshot: WindowSnapshot, activityLower: String): DetectionResult {
        if (snapshot.isLiveIndicatorVisible || BILIBILI_EXCLUDED_ACTIVITIES.any { it in activityLower }) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "bilibili_excluded")
        }
        if (snapshot.isBilibiliBrowsePage) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "bilibili_browse_excluded")
        }
        if (snapshot.selectedBottomNavLabels.any { it in BILIBILI_HOME_TABS }) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "bilibili_home_tab_excluded")
        }

        val isMainActivity = "mainactivity" in activityLower
        val hasVideoActivity = !isMainActivity && BILIBILI_VIDEO_ACTIVITIES.any { it in activityLower }
        val hasVideoPlayerId = snapshot.matchedViewIds.any { it in BILIBILI_VIDEO_PLAYER_IDS }
        val hasStoryId = snapshot.matchedViewIds.any { id ->
            "story_player" in id || "story_pager" in id || "story_video" in id ||
                "vertical_video" in id || "short_video" in id ||
                (!isMainActivity && "story" in id)
        }

        val matched = hasVideoActivity || hasVideoPlayerId || hasStoryId
        val reason = when {
            hasVideoActivity -> "bilibili_video_detail"
            hasVideoPlayerId -> "bilibili_video_player_id"
            hasStoryId -> "bilibili_story_id"
            else -> "bilibili_not_video"
        }
        return DetectionResult(matched, snapshot.isCommentOverlayOpen, reason)
    }

    private fun detectYoutube(snapshot: WindowSnapshot, activityLower: String): DetectionResult {
        if (!snapshot.isPortrait) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "landscape_excluded")
        }
        if ("live" in activityLower || snapshot.isLiveIndicatorVisible) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "youtube_live_excluded")
        }

        val hasStrongShortsId = snapshot.matchedViewIds.any { id ->
            id in YOUTUBE_STRONG_IDS ||
                ("reel_" in id && (snapshot.hasFullScreenVerticalPager || snapshot.rightEdgeActionCount >= 2))
        }
        val hasShortsTabAndLayout = snapshot.selectedBottomNavLabels.any { "shorts" in it } &&
            (snapshot.hasFullScreenVerticalPager || snapshot.rightEdgeActionCount >= 2)
        val hasFullScreenShortsLayout = snapshot.hasFullScreenVerticalPager &&
            snapshot.fullScreenPagerHasSinglePageItem &&
            snapshot.rightEdgeActionCount >= 3

        val matched = hasStrongShortsId || hasShortsTabAndLayout || hasFullScreenShortsLayout
        val reason = when {
            hasStrongShortsId -> "youtube_shorts_id"
            hasShortsTabAndLayout -> "youtube_shorts_tab"
            hasFullScreenShortsLayout -> "youtube_fullscreen_layout"
            else -> "youtube_not_shorts"
        }
        return DetectionResult(matched, snapshot.isCommentOverlayOpen, reason)
    }

    private fun detectX(snapshot: WindowSnapshot, activityLower: String): DetectionResult {
        if (!snapshot.isPortrait) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "landscape_excluded")
        }
        if (X_EXCLUDED_ACTIVITIES.any { it in activityLower }) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "x_excluded_activity")
        }
        if (snapshot.isXTimelineChromeVisible) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "x_timeline_excluded")
        }
        if (snapshot.isXAdVisible) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "x_ad_excluded")
        }
        if (snapshot.selectedBottomNavLabels.any { it in X_NON_VIDEO_TABS } &&
            snapshot.selectedBottomNavLabels.none { "video" in it || "视频" in it }
        ) {
            return DetectionResult(false, snapshot.isCommentOverlayOpen, "x_non_video_tab_excluded")
        }

        val hasImmersiveActivity = X_IMMERSIVE_ACTIVITIES.any { it in activityLower }
        val hasImmersiveId = snapshot.matchedViewIds.any { "immersive" in it }
        val hasVideoTab = snapshot.selectedBottomNavLabels.any { "video" in it || "视频" in it } &&
            snapshot.hasFullScreenVerticalPager
        val hasFullScreenVideoFeed = snapshot.hasFullScreenVerticalPager &&
            snapshot.fullScreenPagerHasSinglePageItem &&
            (snapshot.rightEdgeActionCount >= 3 || snapshot.matchedViewIds.any { id ->
                X_VIDEO_ID_HINTS.any { it in id }
            })

        val matched = hasImmersiveActivity || hasImmersiveId || hasVideoTab || hasFullScreenVideoFeed
        val reason = when {
            hasImmersiveActivity -> "x_immersive_activity"
            hasImmersiveId -> "x_immersive_id"
            hasVideoTab -> "x_video_tab"
            hasFullScreenVideoFeed -> "x_fullscreen_video_feed"
            else -> "x_not_short_video"
        }
        return DetectionResult(matched, snapshot.isCommentOverlayOpen, reason)
    }

    companion object {
        private val DOUYIN_EXCLUDED_ACTIVITIES = listOf(
            "live", "chat", "im.", "profile", "userprofile", "setting",
            "login", "mall", "shop", "ecommerce", "search", "camera",
            "record", "publish", "scan"
        )
        private val DOUYIN_EXCLUDED_TABS = setOf("消息", "我", "商城", "团购", "我的")
        private val DOUYIN_FEED_ACTIVITIES = listOf(
            "mainactivity", "detailactivity", "aweme", "splashactivity",
            "landscapefeedactivity", "landscape"
        )

        private val BILIBILI_EXCLUDED_ACTIVITIES = listOf(
            "live", "search", "setting", "login", "space", "history", "favorite", "mall", "vip", "message"
        )
        private val BILIBILI_VIDEO_ACTIVITIES = listOf(
            "unitedbizdetails", "videodetails", "story", "bangumi", "ogv", "videoplayer", "playeractivity"
        )
        private val BILIBILI_VIDEO_PLAYER_IDS = setOf(
            "video_area", "video_container", "video_area_float_layer_container", "player_container", "bili_player"
        )
        private val BILIBILI_HOME_TABS = setOf(
            "首页", "动态", "我的", "会员购", "频道", "home", "following", "me", "mine"
        )

        private val YOUTUBE_STRONG_IDS = setOf(
            "reel_recycler", "reel_watch", "reel_player", "reel_dyn",
            "reel_progress", "reel_main_title", "reel_channel",
            "shorts_player", "shorts_container"
        )

        private val X_EXCLUDED_ACTIVITIES = listOf(
            "compose", "dm", "message", "setting", "search", "spaces", "broadcast"
        )
        private val X_NON_VIDEO_TABS = setOf(
            "主页", "home", "搜索", "search", "探索", "explore",
            "通知", "notifications", "私信", "messages", "grok"
        )
        private val X_IMMERSIVE_ACTIVITIES = listOf(
            "immersive", "mediaviewer", "videoplayer", "videofeed"
        )
        private val X_VIDEO_ID_HINTS = listOf("video", "av_", "seek", "mute", "play_pause")
    }
}
