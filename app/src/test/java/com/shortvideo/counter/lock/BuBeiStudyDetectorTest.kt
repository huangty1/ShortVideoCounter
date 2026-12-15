package com.shortvideo.counter.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuBeiStudyDetectorTest {

    private val detector = BuBeiStudyDetector()

    @Test
    fun homeAndBookScreensAreExcluded() {
        val homeByTabs = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.MainActivity",
            visibleTexts = setOf("学习", "复习", "今日目标 20"),
            hasBottomNavHomeTabs = true
        )
        val res1 = detector.detect(homeByTabs)
        assertFalse(res1.isStudying)
        assertEquals("bubei_home_excluded", res1.reason)

        val homeByButtons = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.HomeActivity",
            visibleTexts = setOf("学习", "复习", "学习计划", "换书")
        )
        val res2 = detector.detect(homeByButtons)
        assertFalse(res2.isStudying)
        assertEquals("bubei_home_excluded", res2.reason)

        val settingsScreen = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.SettingsActivity",
            visibleTexts = setOf("学习设置", "每日词量")
        )
        assertFalse(detector.detect(settingsScreen).isStudying)
    }

    @Test
    fun studyAndReviewScreensAreDetected() {
        val byActivity = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.WordStudyActivity",
            visibleTexts = setOf("abandon")
        )
        val res1 = detector.detect(byActivity)
        assertTrue(res1.isStudying)
        assertEquals("bubei_study_activity", res1.reason)

        val byIds = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.ContainerActivity",
            matchedViewIds = setOf("word_card", "know_btn")
        )
        val res2 = detector.detect(byIds)
        assertTrue(res2.isStudying)
        assertEquals("bubei_study_id", res2.reason)

        val byTexts = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.activity.ContainerActivity",
            visibleTexts = setOf("resilient", "认识", "不认识", "看答案")
        )
        val res3 = detector.detect(byTexts)
        assertTrue(res3.isStudying)
        assertEquals("bubei_study_text", res3.reason)

        // Real REDMI K80 Pro logcat cases: spelling check & active main study fragment
        val spellCheckBar = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.MainActivity",
            matchedViewIds = setOf("fl_spellcheck_fragment_holder", "spell_top_bar", "iv_spell_collect")
        )
        assertTrue(detector.detect(spellCheckBar).isStudying)

        val mainStudyWords = BuBeiWindowSnapshot(
            activityClassName = "cn.com.langeasy.LangEasyLexis.MainActivity",
            matchedViewIds = setOf("main_content_view_container", "lev_main"),
            visibleTexts = setOf("返回", "5/40", "小窍门", "取消收藏单词", "标熟单词", "练习拼写", "conclude")
        )
        assertTrue(detector.detect(mainStudyWords).isStudying)
    }
}
