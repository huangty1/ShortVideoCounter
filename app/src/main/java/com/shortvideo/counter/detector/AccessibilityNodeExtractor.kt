package com.shortvideo.counter.detector

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.shortvideo.counter.lock.BuBeiWindowSnapshot
import com.shortvideo.counter.model.Platform

/**
 * Bounded traversal of AccessibilityNodeInfo tree (< 3 ms) to produce a WindowSnapshot.
 */
object AccessibilityNodeExtractor {

    private const val MAX_NODES = 420
    private const val MAX_DEPTH = 20

    private val COMMENT_PANEL_ID_HINTS = listOf(
        "comment_list", "comment_panel", "engagement_panel", "reply_composer"
    )
    private val COMMENT_INPUT_PHRASES = listOf(
        "写评论", "说点什么", "友善的评论", "善语结善缘", "有爱评论",
        "add a comment", "post your reply"
    )
    private val COMMENT_SHEET_PHRASES = listOf(
        "回复 按钮", "ai 解析", "大家都在搜"
    )
    private val LIVE_ID_HINTS = listOf("live_room", "live_chat", "live_player")
    private val LIVE_TEXT_HINTS = listOf("直播中", "进入直播间")
    private val X_TIMELINE_HINTS = listOf(
        "让 grok 解释此帖子", "发帖选项", "展示量", "查看引用", "次浏览"
    )
    private val X_AD_EXACT_LABELS = setOf(
        "广告", "赞助", "ad", "promoted", "sponsored"
    )
    private val BILIBILI_TITLE_IDS = setOf(
        "title", "video_title", "tv_title", "detail_title", "archive_title"
    )
    private val GENERIC_LABELS = setOf(
        "点赞", "赞", "评论", "分享", "收藏", "转发", "关注", "已关注", "更多",
        "推荐", "朋友", "同城", "直播", "商城", "团购", "首页", "消息", "我",
        "搜索", "原声", "点击进入直播间", "双击点赞",
        "暂停", "播放", "回复", "转帖", "喜欢", "已喜欢", "取消喜欢", "书签", "已加入书签", "移除书签",
        "已转帖", "取消转帖", "隐藏", "静音", "取消静音", "声音已关闭", "声音已开启",
        "更多选项", "发帖选项", "图像", "已验证", "认证企业", "展开", "收起", "显示更多",
        "字幕", "开启字幕", "关闭字幕", "显示字幕", "隐藏字幕", "全屏", "退出全屏", "返回", "关闭",
        "播放速度", "画中画",
        "like", "comment", "share", "dislike", "mute", "unmute", "pause", "play",
        "repost", "bookmark", "subscribe", "subscribed", "follow", "following",
        "reply", "verified", "hide", "more options", "captions", "fullscreen"
    )
    private val PURE_COUNT_REGEX = Regex("^[\\d.,+\\-万kKmMwW亿:：/\\s]+$")
    private val DYNAMIC_CHROME_REGEX = Regex(
        "^(剩余|已播放|回复|转帖|喜欢|书签|赞|评论|分享|收藏|观看|播放|浏览)\\s*[\\d.,+\\-万kKmMwW亿:：/]+$" +
            "|^[\\d.,+\\-万kKmMwW亿]+\\s*(次|条)?(喜欢|回复|转帖|书签|赞|评论|浏览|观看|likes?|replies|reposts?|bookmarks?|views?)$",
        RegexOption.IGNORE_CASE
    )
    private val PLAYBACK_END_EXACT_LABELS = setOf(
        "重播", "重新播放", "再看一遍", "重看", "播放完毕", "replay", "play again"
    )
    private val PLAYBACK_END_PHRASES = listOf("即将播放", "秒后播放", "自动连播")
    private val TIME_PAIR_REGEX = Regex("^(\\d{1,2}:)?\\d{1,2}:\\d{2}\\s*/\\s*(\\d{1,2}:)?\\d{1,2}:\\d{2}$")
    private val BUBEI_HOME_BOTTOM_TABS = setOf("首页", "学习", "词库", "发现", "我的", "词典")

    data class ScrollContainerMeta(
        val isFullScreen: Boolean,
        val className: String,
        val viewId: String,
        val boundsStr: String
    )

    fun extract(
        root: AccessibilityNodeInfo?,
        platform: Platform,
        packageName: String,
        activityClassName: String,
        screenWidth: Int,
        screenHeight: Int
    ): WindowSnapshot? {
        if (root == null || screenWidth <= 0 || screenHeight <= 0) return null

        var visited = 0
        var hasFullScreenVerticalPager = false
        var fullScreenPagerHasSinglePageItem = false
        var rightEdgeActionCount = 0
        var isCommentOverlayOpen = false
        var isLiveIndicatorVisible = "live" in activityClassName.lowercase()
        var commentPanelIdMatched = false
        var commentSheetPhraseMatched = false
        var hasLowerCommentList = false
        var profileLikeTileCount = 0
        var hasFavoritesHeader = false
        var hasFavoritesFolderKeyword = false
        var isFavoritedVideo = false
        var isXTimelineChromeVisible = false
        var isXAdVisible = false
        var hasBilibiliGridFeed = false
        var bilibiliFeedCardCount = 0
        var bilibiliUpName = ""
        var bilibiliTitleText = ""
        var playbackProgressFraction = -1f
        var isPlaybackEndedUiVisible = false

        val matchedViewIds = LinkedHashSet<String>()
        val selectedBottomNavLabels = LinkedHashSet<String>()
        val fingerprintParts = LinkedHashSet<String>()
        val rect = Rect()
        val childRect = Rect()

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)

        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = stack.removeLast()
            visited++

            if (!node.isVisibleToUser) continue

            node.getBoundsInScreen(rect)
            val width = rect.width()
            val height = rect.height()
            if (width <= 0 || height <= 0) continue

            val className = node.className?.toString().orEmpty()
            val classLower = className.lowercase()
            val idSuffix = node.viewIdResourceName
                ?.substringAfter(":id/", "")
                ?.lowercase()
                .orEmpty()
            if (idSuffix.isNotEmpty() && matchedViewIds.size < 40) {
                matchedViewIds.add(idSuffix)
            }

            // 1. Detect full-screen vertical pager / recycler container
            val isContainerClass = "viewpager" in classLower ||
                "recyclerview" in classLower ||
                "listview" in classLower ||
                node.isScrollable
            if (isContainerClass &&
                width >= screenWidth * 0.80f &&
                height >= screenHeight * 0.68f
            ) {
                hasFullScreenVerticalPager = true
                if (!fullScreenPagerHasSinglePageItem &&
                    hasLargeSingleChild(node, childRect, screenHeight, 0)
                ) {
                    fullScreenPagerHasSinglePageItem = true
                }
            }

            // 2. Detect right-edge vertical action stack (like / comment / share / avatar)
            if ((node.isClickable || "imageview" in classLower || "button" in classLower) &&
                rect.left >= screenWidth * 0.72f &&
                width <= screenWidth * 0.28f &&
                rect.top >= screenHeight * 0.28f &&
                rect.top <= screenHeight * 0.92f
            ) {
                rightEdgeActionCount++
            }

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()

            // 3. Bottom navigation selected label detection
            if (rect.top >= screenHeight * 0.84f && (node.isSelected || node.isChecked)) {
                if (text.isNotEmpty() && text.length <= 16) {
                    selectedBottomNavLabels.add(text.lowercase())
                }
                if (desc.isNotEmpty() && desc.length <= 24) {
                    selectedBottomNavLabels.add(desc.lowercase())
                }
            }

            // 4. Genuine open comment-sheet detection (excludes right-side "评论1234，按钮" action button)
            if (COMMENT_PANEL_ID_HINTS.any { it in idSuffix } && height >= screenHeight * 0.30f) {
                commentPanelIdMatched = true
            }
            val combinedLower = "$text $desc".lowercase()
            if ("edittext" in classLower && COMMENT_INPUT_PHRASES.any { it in combinedLower }) {
                isCommentOverlayOpen = true
            }
            if ("回复 按钮" in combinedLower || ("展开" in combinedLower && "条回复" in combinedLower)) {
                isCommentOverlayOpen = true
            }
            if (COMMENT_SHEET_PHRASES.any { it in combinedLower }) {
                commentSheetPhraseMatched = true
            }
            if ("recyclerview" in classLower &&
                rect.top >= screenHeight * 0.35f &&
                height >= screenHeight * 0.30f &&
                height < screenHeight * 0.72f
            ) {
                hasLowerCommentList = true
            }

            // 4b. Author profile video-grid & Favorites detection
            if (text.startsWith("点赞数") || desc.startsWith("点赞数")) {
                profileLikeTileCount++
            }
            if ("我的收藏夹" in combinedLower) {
                hasFavoritesHeader = true
            }
            if ("收藏夹" in combinedLower) {
                hasFavoritesFolderKeyword = true
            }
            if ("已选中，收藏" in combinedLower) {
                isFavoritedVideo = true
            }
            if (platform == Platform.BILIBILI) {
                if ("gridview" in classLower && height >= screenHeight * 0.40f) {
                    hasBilibiliGridFeed = true
                }
                if (("观看" in combinedLower && "弹幕" in combinedLower) ||
                    ("时长" in combinedLower && "up主" in combinedLower)
                ) {
                    bilibiliFeedCardCount++
                }
                if (bilibiliUpName.isEmpty() &&
                    desc.startsWith("up主", ignoreCase = true) &&
                    "点击进入空间页" in desc
                ) {
                    bilibiliUpName = desc.substringAfter("主")
                        .substringBefore("，")
                        .substringBefore(",")
                        .trim()
                }
                if (bilibiliTitleText.isEmpty() &&
                    idSuffix in BILIBILI_TITLE_IDS &&
                    text.length >= 2 &&
                    !text.startsWith("视频,") &&
                    rect.top in (screenHeight * 0.25f).toInt()..(screenHeight * 0.56f).toInt()
                ) {
                    bilibiliTitleText = text.take(40)
                }
            }
            if (platform == Platform.X) {
                if (X_TIMELINE_HINTS.any { it in combinedLower }) {
                    isXTimelineChromeVisible = true
                }
                val textLower = text.lowercase()
                val descLower = desc.lowercase()
                if (textLower in X_AD_EXACT_LABELS ||
                    descLower in X_AD_EXACT_LABELS ||
                    "广告选项" in combinedLower
                ) {
                    isXAdVisible = true
                }
            }

            val rangeInfo = node.rangeInfo
            if (rangeInfo != null && ("seekbar" in classLower || "progressbar" in classLower)) {
                val span = rangeInfo.max - rangeInfo.min
                if (span > 1f) {
                    val frac = ((rangeInfo.current - rangeInfo.min) / span).coerceIn(0f, 1f)
                    if ("seekbar" in classLower || playbackProgressFraction < 0f) {
                        playbackProgressFraction = frac
                    }
                }
            }

            // 5. Live room detection
            if (LIVE_ID_HINTS.any { it in idSuffix }) {
                isLiveIndicatorVisible = true
            }
            if (LIVE_TEXT_HINTS.any { it in combinedLower } && rect.top < screenHeight * 0.35f) {
                isLiveIndicatorVisible = true
            }

            val textLower = text.lowercase()
            val descLower = desc.lowercase()
            if (playbackProgressFraction < 0f && '/' in text) {
                val frac = parseTimePairFraction(text)
                if (frac >= 0f) playbackProgressFraction = frac
            }
            if (playbackProgressFraction < 0f && '/' in desc) {
                val frac = parseTimePairFraction(desc)
                if (frac >= 0f) playbackProgressFraction = frac
            }
            if (textLower in PLAYBACK_END_EXACT_LABELS ||
                descLower in PLAYBACK_END_EXACT_LABELS ||
                (text.length <= 20 && PLAYBACK_END_PHRASES.any { it in combinedLower })
            ) {
                isPlaybackEndedUiVisible = true
            }

            // 6. Content fingerprint extraction inside middle video-content band
            if (fingerprintParts.size < 8 && rect.top in (screenHeight * 0.14f).toInt()..(screenHeight * 0.90f).toInt()) {
                collectFingerprintToken(text, fingerprintParts)
                collectFingerprintToken(desc, fingerprintParts)
            }

            if (depth < MAX_DEPTH) {
                val childCount = node.childCount
                for (i in childCount - 1 downTo 0) {
                    val child = node.getChild(i) ?: continue
                    stack.addLast(child to (depth + 1))
                }
            }
        }

        if ((commentPanelIdMatched && commentSheetPhraseMatched) ||
            (hasLowerCommentList && commentSheetPhraseMatched)
        ) {
            isCommentOverlayOpen = true
        }
        val isFavoritesListVisible = hasFavoritesHeader || (hasFavoritesFolderKeyword && profileLikeTileCount >= 1)
        val isProfileGridVisible = !isFavoritesListVisible && (profileLikeTileCount >= 2 ||
            ("scroll_layout" in matchedViewIds && "i+2" in matchedViewIds))
        val isBilibiliBrowsePage = platform == Platform.BILIBILI &&
            (hasBilibiliGridFeed || bilibiliFeedCardCount >= 2)
        val bilibiliVideoKey = if (platform == Platform.BILIBILI && !isBilibiliBrowsePage && bilibiliUpName.isNotEmpty()) {
            if (bilibiliTitleText.isNotEmpty()) "$bilibiliUpName|$bilibiliTitleText" else bilibiliUpName
        } else {
            ""
        }

        val fingerprint = if (fingerprintParts.isEmpty()) {
            ""
        } else {
            fingerprintParts.joinToString("|").hashCode().toString(16)
        }

        val fingerprintPreview = if (fingerprintParts.isEmpty()) {
            ""
        } else {
            fingerprintParts.joinToString(" | ").take(100)
        }

        return WindowSnapshot(
            platform = platform,
            packageName = packageName,
            activityClassName = activityClassName,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            hasFullScreenVerticalPager = hasFullScreenVerticalPager,
            fullScreenPagerHasSinglePageItem = fullScreenPagerHasSinglePageItem,
            rightEdgeActionCount = rightEdgeActionCount,
            matchedViewIds = matchedViewIds,
            selectedBottomNavLabels = selectedBottomNavLabels,
            isCommentOverlayOpen = isCommentOverlayOpen,
            isLiveIndicatorVisible = isLiveIndicatorVisible,
            isProfileGridVisible = isProfileGridVisible,
            isFavoritesListVisible = isFavoritesListVisible,
            isFavoritedVideo = isFavoritedVideo,
            isXTimelineChromeVisible = isXTimelineChromeVisible,
            isXAdVisible = isXAdVisible,
            isBilibiliBrowsePage = isBilibiliBrowsePage,
            bilibiliVideoKey = bilibiliVideoKey,
            playbackProgressFraction = playbackProgressFraction,
            isPlaybackEndedUiVisible = isPlaybackEndedUiVisible,
            contentFingerprint = fingerprint,
            fingerprintPreview = fingerprintPreview
        )
    }

    fun extractScrollMeta(
        source: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int
    ): ScrollContainerMeta {
        if (source == null || screenWidth <= 0 || screenHeight <= 0) {
            return ScrollContainerMeta(false, "", "", "")
        }
        val rect = Rect()
        source.getBoundsInScreen(rect)
        val isFullScreen = rect.width() >= screenWidth * 0.80f &&
            rect.height() >= screenHeight * 0.65f &&
            rect.top < screenHeight * 0.35f &&
            rect.bottom > screenHeight * 0.65f
        val cls = source.className?.toString()?.substringAfterLast('.').orEmpty()
        val id = source.viewIdResourceName?.substringAfter(":id/", "").orEmpty()
        val boundsStr = "${rect.left},${rect.top}-${rect.right},${rect.bottom}"
        return ScrollContainerMeta(isFullScreen, cls, id, boundsStr)
    }

    fun isFullScreenScrollSource(
        source: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        if (source == null || screenWidth <= 0 || screenHeight <= 0) return false
        val rect = Rect()
        source.getBoundsInScreen(rect)
        return rect.width() >= screenWidth * 0.80f && rect.height() >= screenHeight * 0.65f
    }

    private fun hasLargeSingleChild(
        node: AccessibilityNodeInfo,
        tmpRect: Rect,
        screenHeight: Int,
        level: Int
    ): Boolean {
        if (level >= 2) return false
        val count = node.childCount.coerceAtMost(8)
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            child.getBoundsInScreen(tmpRect)
            if (tmpRect.height() >= screenHeight * 0.65f) {
                return true
            }
            if (hasLargeSingleChild(child, tmpRect, screenHeight, level + 1)) {
                return true
            }
        }
        return false
    }

    private fun collectFingerprintToken(raw: String, out: MutableSet<String>) {
        if (raw.length !in 2..60) return
        val lower = raw.lowercase()
        if (lower in GENERIC_LABELS) return
        if (PURE_COUNT_REGEX.matches(raw)) return
        if (DYNAMIC_CHROME_REGEX.matches(raw)) return
        out.add(raw)
    }

    private fun parseTimePairFraction(raw: String): Float {
        if (!TIME_PAIR_REGEX.matches(raw)) return -1f
        val parts = raw.split('/')
        if (parts.size != 2) return -1f
        val cur = parseClockSeconds(parts[0].trim())
        val total = parseClockSeconds(parts[1].trim())
        if (total < 3 || cur < 0) return -1f
        return (cur.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }

    private fun parseClockSeconds(raw: String): Int {
        val segs = raw.split(':').mapNotNull { it.toIntOrNull() }
        return when (segs.size) {
            2 -> segs[0] * 60 + segs[1]
            3 -> segs[0] * 3600 + segs[1] * 60 + segs[2]
            else -> -1
        }
    }

    fun extractBuBei(
        root: AccessibilityNodeInfo?,
        activityClassName: String,
        screenHeight: Int
    ): BuBeiWindowSnapshot? {
        if (root == null || screenHeight <= 0) return null

        var visited = 0
        val matchedViewIds = LinkedHashSet<String>()
        val visibleTexts = LinkedHashSet<String>()
        val bottomTabLabels = LinkedHashSet<String>()
        val rect = Rect()

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)

        while (stack.isNotEmpty() && visited < 320) {
            val (node, depth) = stack.removeLast()
            visited++

            if (!node.isVisibleToUser) continue
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue

            val idSuffix = node.viewIdResourceName
                ?.substringAfter(":id/", "")
                ?.lowercase()
                .orEmpty()
            if (idSuffix.isNotEmpty() && matchedViewIds.size < 40) {
                matchedViewIds.add(idSuffix)
            }

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.length in 1..24 && visibleTexts.size < 40) {
                visibleTexts.add(text)
            }
            if (desc.length in 1..24 && visibleTexts.size < 40) {
                visibleTexts.add(desc)
            }
            if (rect.top >= screenHeight * 0.85f) {
                if (text in BUBEI_HOME_BOTTOM_TABS) bottomTabLabels.add(text)
                if (desc in BUBEI_HOME_BOTTOM_TABS) bottomTabLabels.add(desc)
            }

            if (depth < 18) {
                val childCount = node.childCount
                for (i in childCount - 1 downTo 0) {
                    val child = node.getChild(i) ?: continue
                    stack.addLast(child to (depth + 1))
                }
            }
        }

        return BuBeiWindowSnapshot(
            activityClassName = activityClassName,
            matchedViewIds = matchedViewIds,
            visibleTexts = visibleTexts,
            hasBottomNavHomeTabs = bottomTabLabels.size >= 2
        )
    }
}
