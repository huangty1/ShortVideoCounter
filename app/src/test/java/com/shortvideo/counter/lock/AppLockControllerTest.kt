package com.shortvideo.counter.lock

import com.shortvideo.counter.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockControllerTest {

    @Test
    fun durationThresholdTriggersLock() {
        val config = LockConfig(enabled = true, maxWatchMinutes = 30, unlockStudyMinutes = 10)
        var state = LockState()

        val partial = AppLockController.recordVideoUsage(state, config, deltaMillis = 29 * 60_000L)
        assertFalse(partial.justLocked)
        assertFalse(partial.state.isLocked)
        state = partial.state

        val hit = AppLockController.recordVideoUsage(state, config, deltaMillis = 60_000L)
        assertTrue(hit.justLocked)
        assertTrue(hit.state.isLocked)
        assertEquals(LockReason.DURATION_LIMIT, hit.state.lockReason)
        assertEquals(1f, AppLockController.quotaProgressFraction(hit.state, config), 0.0001f)
    }

    @Test
    fun disabledLockNeverLocksOrAccumulates() {
        val disabledConfig = LockConfig(enabled = false, maxWatchMinutes = 1, unlockStudyMinutes = 10)
        val ignored = AppLockController.recordVideoUsage(LockState(), disabledConfig, 120_000L)
        assertFalse(ignored.state.isLocked)
        assertEquals(0L, ignored.state.cycleWatchMillis)
    }

    @Test
    fun tenMinuteStudyUnlocksAndStartsFreshCycle() {
        val config = LockConfig(enabled = true, maxWatchMinutes = 2, unlockStudyMinutes = 10)
        val locked = AppLockController.recordVideoUsage(LockState(), config, 2 * 60_000L).state
        assertTrue(locked.isLocked)
        assertFalse(AppLockController.canModifyConfig(locked))

        val nineMin = AppLockController.recordStudyMillis(locked, config, 9 * 60_000L)
        assertFalse(nineMin.justUnlocked)
        assertTrue(nineMin.state.isLocked)
        assertEquals(60_000L, AppLockController.remainingStudyMillis(nineMin.state, config))

        val unlocked = AppLockController.recordStudyMillis(nineMin.state, config, 60_000L)
        assertTrue(unlocked.justUnlocked)
        assertFalse(unlocked.state.isLocked)
        assertEquals(0L, unlocked.state.cycleWatchMillis)
        assertEquals(0L, unlocked.state.studyProgressMillis)
        assertEquals(LockReason.NONE, unlocked.state.lockReason)
        assertEquals(1, unlocked.state.unlockedCountToday)
        assertTrue(AppLockController.canModifyConfig(unlocked.state))

        val secondLock = AppLockController.recordVideoUsage(unlocked.state, config, 2 * 60_000L)
        assertTrue(secondLock.justLocked)
        assertTrue(secondLock.state.isLocked)
    }

    @Test
    fun midnightRollover_preservesActiveLock_butResetsUnlockedQuota() {
        val unlockedState = LockState(
            isLocked = false,
            cycleWatchMillis = 15 * 60_000L,
            unlockedCountToday = 2
        )
        val rolledUnlocked = AppLockController.onDayRollover(unlockedState)
        assertFalse(rolledUnlocked.isLocked)
        assertEquals(0L, rolledUnlocked.cycleWatchMillis)
        assertEquals(0, rolledUnlocked.unlockedCountToday)

        val lockedState = LockState(
            isLocked = true,
            cycleWatchMillis = 30 * 60_000L,
            studyProgressMillis = 4 * 60_000L,
            lockReason = LockReason.DURATION_LIMIT,
            unlockedCountToday = 1
        )
        val rolledLocked = AppLockController.onDayRollover(lockedState)
        assertTrue(rolledLocked.isLocked)
        assertEquals(4 * 60_000L, rolledLocked.studyProgressMillis)
        assertEquals(LockReason.DURATION_LIMIT, rolledLocked.lockReason)
        assertEquals(0, rolledLocked.unlockedCountToday)

        val pendingState = LockState(isPendingLock = true, lockReason = LockReason.DURATION_LIMIT, unlockedCountToday = 1)
        val rolledPending = AppLockController.onDayRollover(pendingState)
        assertTrue(rolledPending.isLocked)
        assertFalse(rolledPending.isPendingLock)
        assertEquals(0, rolledPending.unlockedCountToday)
    }

    @Test
    fun deferredLock_entersPendingUntilCurrentVideoFinishes_thenPromotesToLocked() {
        val config = LockConfig(enabled = true, maxWatchMinutes = 1, unlockStudyMinutes = 10)
        val pendingRes = AppLockController.recordVideoUsage(
            state = LockState(),
            config = config,
            deltaMillis = 60_000L,
            deferUntilVideoEnds = true
        )
        assertTrue(pendingRes.justPendingLock)
        assertFalse(pendingRes.justLocked)
        assertTrue(pendingRes.state.isPendingLock)
        assertFalse(pendingRes.state.isLocked)
        assertFalse(AppLockController.canModifyConfig(pendingRes.state))
        assertEquals(1f, AppLockController.quotaProgressFraction(pendingRes.state, config), 0.0001f)

        val extraTick = AppLockController.recordVideoUsage(pendingRes.state, config, 10_000L, deferUntilVideoEnds = true)
        assertFalse(extraTick.justLocked)
        assertTrue(extraTick.state.isPendingLock)

        val promoted = AppLockController.promotePendingLock(extraTick.state)
        assertTrue(promoted.justLocked)
        assertTrue(promoted.state.isLocked)
        assertFalse(promoted.state.isPendingLock)

        val unlocked = AppLockController.recordStudyMillis(promoted.state, config, 10 * 60_000L)
        assertTrue(unlocked.justUnlocked)
        assertFalse(unlocked.state.isLocked)
        assertFalse(unlocked.state.isPendingLock)
    }

    @Test
    fun studyIdlePause_pausesAfterTenSecondsWithoutHandActivity() {
        val handAt = 10_000L
        assertTrue(AppLockController.isStudyActive(isInStudyPage = true, isScreenOn = true, nowMs = 19_999L, lastHandActivityMs = handAt))
        assertFalse(AppLockController.isStudyActive(isInStudyPage = true, isScreenOn = true, nowMs = 20_000L, lastHandActivityMs = handAt))
        assertFalse(AppLockController.isStudyActive(isInStudyPage = false, isScreenOn = true, nowMs = 12_000L, lastHandActivityMs = handAt))
        assertFalse(AppLockController.isStudyActive(isInStudyPage = true, isScreenOn = false, nowMs = 12_000L, lastHandActivityMs = handAt))

        val newHandAt = 25_000L
        assertTrue(AppLockController.isStudyActive(isInStudyPage = true, isScreenOn = true, nowMs = 25_100L, lastHandActivityMs = newHandAt))
    }

    @Test
    fun bilibiliPardonWindow_exemptsOnlyBilibili_includingOvernightRange() {
        val defaultConfig = LockConfig()
        assertFalse(defaultConfig.isBilibiliPardonEnabled)
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, defaultConfig, 19 * 60))

        val sameDayConfig = LockConfig(
            bilibiliPardonStartMinute = 19 * 60,
            bilibiliPardonEndMinute = 22 * 60
        )
        assertTrue(sameDayConfig.isBilibiliPardonEnabled)
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, sameDayConfig, 18 * 60 + 59))
        assertTrue(AppLockController.isPlatformExemptNow(Platform.BILIBILI, sameDayConfig, 19 * 60))
        assertTrue(AppLockController.isPlatformExemptNow(Platform.BILIBILI, sameDayConfig, 21 * 60 + 59))
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, sameDayConfig, 22 * 60))

        // Only Bilibili is exempted; other video apps are never exempted
        assertFalse(AppLockController.isPlatformExemptNow(Platform.DOUYIN, sameDayConfig, 20 * 60))
        assertFalse(AppLockController.isPlatformExemptNow(Platform.X, sameDayConfig, 20 * 60))
        assertFalse(AppLockController.isPlatformExemptNow(Platform.YOUTUBE, sameDayConfig, 20 * 60))

        // Overnight window 22:00 -> 01:00
        val overnightConfig = sameDayConfig.copy(
            bilibiliPardonStartMinute = 22 * 60,
            bilibiliPardonEndMinute = 1 * 60
        )
        assertTrue(overnightConfig.isBilibiliPardonEnabled)
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, overnightConfig, 21 * 60 + 59))
        assertTrue(AppLockController.isPlatformExemptNow(Platform.BILIBILI, overnightConfig, 22 * 60))
        assertTrue(AppLockController.isPlatformExemptNow(Platform.BILIBILI, overnightConfig, 30))
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, overnightConfig, 60))

        // Equal start & end times -> disabled
        val equalTimesConfig = overnightConfig.copy(
            bilibiliPardonStartMinute = 19 * 60,
            bilibiliPardonEndMinute = 19 * 60
        )
        assertFalse(equalTimesConfig.isBilibiliPardonEnabled)
        assertFalse(AppLockController.isPlatformExemptNow(Platform.BILIBILI, equalTimesConfig, 19 * 60))
        assertEquals("19:00", AppLockController.formatMinuteOfDay(19 * 60))
    }
}
