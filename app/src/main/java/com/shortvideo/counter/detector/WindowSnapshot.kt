package com.shortvideo.counter.detector

import com.shortvideo.counter.model.Platform

/**
 * Pure Kotlin representation of the current window state extracted from AccessibilityNodeInfo.
 */
data class WindowSnapshot(
    val platform: Platform,
    val packageName: String,
    val activityClassName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val hasFullScreenVerticalPager: Boolean,
    val fullScreenPagerHasSinglePageItem: Boolean,
    val rightEdgeActionCount: Int,
    val matchedViewIds: Set<String> = emptySet(),
    val selectedBottomNavLabels: Set<String> = emptySet(),
    val isCommentOverlayOpen: Boolean = false,
    val isLiveIndicatorVisible: Boolean = false,
    val isProfileGridVisible: Boolean = false,
    val isFavoritesListVisible: Boolean = false,
    val isFavoritedVideo: Boolean = false,
    val isXTimelineChromeVisible: Boolean = false,
    val isXAdVisible: Boolean = false,
    val isBilibiliBrowsePage: Boolean = false,
    val bilibiliVideoKey: String = "",
    val playbackProgressFraction: Float = -1f,
    val isPlaybackEndedUiVisible: Boolean = false,
    val contentFingerprint: String = "",
    val fingerprintPreview: String = ""
) {
    val isPortrait: Boolean
        get() = screenHeight >= screenWidth
}

data class DetectionResult(
    val isShortVideo: Boolean,
    val isCommentOverlayOpen: Boolean,
    val reason: String
)
