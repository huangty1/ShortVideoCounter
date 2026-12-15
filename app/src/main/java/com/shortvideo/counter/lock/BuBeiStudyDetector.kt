package com.shortvideo.counter.lock

data class BuBeiWindowSnapshot(
    val activityClassName: String,
    val matchedViewIds: Set<String> = emptySet(),
    val visibleTexts: Set<String> = emptySet(),
    val hasBottomNavHomeTabs: Boolean = false
)

data class BuBeiDetectionResult(
    val isStudying: Boolean,
    val reason: String
)

/**
 * Rule-based detector distinguishing BuBeiDanCi study/review sessions
 * from its home, vocabulary book, settings, or store screens.
 */
class BuBeiStudyDetector {

    fun detect(snapshot: BuBeiWindowSnapshot): BuBeiDetectionResult {
        val activityLower = snapshot.activityClassName.lowercase()
        val texts = snapshot.visibleTexts

        if (snapshot.hasBottomNavHomeTabs ||
            BUBEI_EXCLUDED_ACTIVITIES.any { it in activityLower } ||
            ("学习" in texts && "复习" in texts) ||
            texts.any { it in BUBEI_HOME_KEYWORDS }
        ) {
            return BuBeiDetectionResult(false, "bubei_home_excluded")
        }

        if (BUBEI_STUDY_ACTIVITY_HINTS.any { it in activityLower }) {
            return BuBeiDetectionResult(true, "bubei_study_activity")
        }

        if (snapshot.matchedViewIds.any { id -> BUBEI_STUDY_ID_HINTS.any { it in id } }) {
            return BuBeiDetectionResult(true, "bubei_study_id")
        }

        val hasRecognitionPair = "认识" in texts && ("不认识" in texts || "模糊" in texts)
        val hasStrongStudyPhrase = texts.any { it in BUBEI_STRONG_STUDY_PHRASES }
        val studyKeywordHits = texts.count { it in BUBEI_STUDY_KEYWORDS }
        if (hasRecognitionPair || hasStrongStudyPhrase || studyKeywordHits >= 2) {
            return BuBeiDetectionResult(true, "bubei_study_text")
        }

        return BuBeiDetectionResult(false, "bubei_not_study")
    }

    companion object {
        const val BUBEI_PACKAGE = "cn.com.langeasy.LangEasyLexis"

        private val BUBEI_EXCLUDED_ACTIVITIES = listOf(
            "splash", "setting", "login", "store", "shop", "mall",
            "mine", "profile", "booklist", "search"
        )
        private val BUBEI_HOME_KEYWORDS = setOf(
            "学习计划", "换书", "词书", "我的词库", "签到", "打卡"
        )
        private val BUBEI_STUDY_ACTIVITY_HINTS = listOf(
            "study", "learn", "review", "recite", "spell", "dictation",
            "memorize", "quiz", "exercise", "practice", "wordtest", "listen"
        )
        private val BUBEI_STUDY_ID_HINTS = listOf(
            "study", "learn_word", "review_word", "recite", "know_btn",
            "unknow", "vague", "familiar", "phonetic", "example_sentence",
            "spell_input", "word_card", "spell_top_bar", "iv_spell_collect", "spell_"
        )
        private val BUBEI_STRONG_STUDY_PHRASES = setOf(
            "看答案", "太简单", "再记一次", "拼写测试",
            "标熟单词", "练习拼写", "取消收藏单词", "收藏单词"
        )
        private val BUBEI_STUDY_KEYWORDS = setOf(
            "认识", "不认识", "模糊", "看答案", "下一个", "拼写",
            "例句", "词根", "助记", "太简单", "记住了", "忘了",
            "再记一次", "继续学习", "组内复习", "拼写测试",
            "标熟单词", "练习拼写", "取消收藏单词", "收藏单词", "小窍门"
        )
    }
}
