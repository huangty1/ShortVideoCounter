package com.shortvideo.counter.lock

import com.shortvideo.counter.model.Platform
import java.util.Locale

enum class LockReason {
    NONE,
    DURATION_LIMIT
}

data class LockConfig(
    val enabled: Boolean = true,
    val maxWatchMinutes: Int = DEFAULT_MAX_WATCH_MINUTES,
    val unlockStudyMinutes: Int = DEFAULT_UNLOCK_STUDY_MINUTES,
    val bilibiliPardonStartMinute: Int = DEFAULT_PARDON_START_MINUTE,
    val bilibiliPardonEndMinute: Int = DEFAULT_PARDON_END_MINUTE
) {
    val isBilibiliPardonEnabled: Boolean
        get() = AppLockController.normalizeMinuteOfDay(bilibiliPardonStartMinute) !=
            AppLockController.normalizeMinuteOfDay(bilibiliPardonEndMinute)

    val targetStudyMillis: Long
        get() = unlockStudyMinutes.coerceAtLeast(1) * 60_000L

    companion object {
        const val DEFAULT_MAX_WATCH_MINUTES = 30
        const val DEFAULT_UNLOCK_STUDY_MINUTES = 10
        const val DEFAULT_PARDON_START_MINUTE = 19 * 60
        const val DEFAULT_PARDON_END_MINUTE = 19 * 60
    }
}

data class LockState(
    val isLocked: Boolean = false,
    val isPendingLock: Boolean = false,
    val cycleWatchMillis: Long = 0L,
    val studyProgressMillis: Long = 0L,
    val lockReason: LockReason = LockReason.NONE,
    val unlockedCountToday: Int = 0
)

data class LockUpdateResult(
    val state: LockState,
    val justLocked: Boolean = false,
    val justPendingLock: Boolean = false,
    val justUnlocked: Boolean = false
)

/**
 * Pure-Kotlin state machine governing combined short-video duration quota locking,
 * BuBeiDanCi study-duration unlocking with 10s hand-activity timeout, and Bilibili pardon windows.
 */
object AppLockController {

    const val STUDY_IDLE_TIMEOUT_MS = 10_000L

    fun canModifyConfig(state: LockState): Boolean = !state.isLocked && !state.isPendingLock

    fun isStudyActive(
        isInStudyPage: Boolean,
        isScreenOn: Boolean,
        nowMs: Long,
        lastHandActivityMs: Long
    ): Boolean {
        return isInStudyPage &&
            isScreenOn &&
            lastHandActivityMs > 0L &&
            (nowMs - lastHandActivityMs) < STUDY_IDLE_TIMEOUT_MS
    }

    fun normalizeMinuteOfDay(minuteOfDay: Int): Int {
        return ((minuteOfDay % 1440) + 1440) % 1440
    }

    fun isInBilibiliPardonWindow(config: LockConfig, minuteOfDay: Int): Boolean {
        val start = normalizeMinuteOfDay(config.bilibiliPardonStartMinute)
        val end = normalizeMinuteOfDay(config.bilibiliPardonEndMinute)
        if (start == end) return false
        val minute = normalizeMinuteOfDay(minuteOfDay)
        return if (start < end) {
            minute in start until end
        } else {
            minute >= start || minute < end
        }
    }

    fun isPlatformExemptNow(platform: Platform, config: LockConfig, minuteOfDay: Int): Boolean {
        return platform == Platform.BILIBILI && isInBilibiliPardonWindow(config, minuteOfDay)
    }

    fun formatMinuteOfDay(minuteOfDay: Int): String {
        val safe = normalizeMinuteOfDay(minuteOfDay)
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
    }

    fun recordVideoUsage(
        state: LockState,
        config: LockConfig,
        deltaMillis: Long,
        deferUntilVideoEnds: Boolean = false
    ): LockUpdateResult {
        if (!config.enabled || state.isLocked || state.isPendingLock) {
            return LockUpdateResult(state)
        }
        val safeMillis = deltaMillis.coerceAtLeast(0L)
        if (safeMillis == 0L) {
            return LockUpdateResult(state)
        }

        val newMillis = state.cycleWatchMillis + safeMillis
        val hitDuration = config.maxWatchMinutes > 0 && newMillis >= config.maxWatchMinutes * 60_000L

        if (hitDuration) {
            return if (deferUntilVideoEnds) {
                LockUpdateResult(
                    state = state.copy(
                        isLocked = false,
                        isPendingLock = true,
                        cycleWatchMillis = newMillis,
                        studyProgressMillis = 0L,
                        lockReason = LockReason.DURATION_LIMIT
                    ),
                    justPendingLock = true
                )
            } else {
                LockUpdateResult(
                    state = state.copy(
                        isLocked = true,
                        isPendingLock = false,
                        cycleWatchMillis = newMillis,
                        studyProgressMillis = 0L,
                        lockReason = LockReason.DURATION_LIMIT
                    ),
                    justLocked = true
                )
            }
        }

        return LockUpdateResult(
            state = state.copy(cycleWatchMillis = newMillis)
        )
    }

    fun recordStudyMillis(
        state: LockState,
        config: LockConfig,
        deltaMillis: Long
    ): LockUpdateResult {
        if (!config.enabled || !state.isLocked) {
            return LockUpdateResult(state)
        }
        val safeDelta = deltaMillis.coerceAtLeast(0L)
        if (safeDelta == 0L) {
            return LockUpdateResult(state)
        }

        val targetMillis = config.targetStudyMillis
        val newStudy = state.studyProgressMillis + safeDelta
        if (newStudy >= targetMillis) {
            return LockUpdateResult(
                state = LockState(
                    isLocked = false,
                    isPendingLock = false,
                    cycleWatchMillis = 0L,
                    studyProgressMillis = 0L,
                    lockReason = LockReason.NONE,
                    unlockedCountToday = state.unlockedCountToday + 1
                ),
                justUnlocked = true
            )
        }

        return LockUpdateResult(
            state = state.copy(studyProgressMillis = newStudy)
        )
    }

    fun promotePendingLock(state: LockState): LockUpdateResult {
        if (!state.isPendingLock || state.isLocked) {
            return LockUpdateResult(state)
        }
        return LockUpdateResult(
            state = state.copy(
                isLocked = true,
                isPendingLock = false,
                studyProgressMillis = 0L
            ),
            justLocked = true
        )
    }

    fun remainingStudyMillis(state: LockState, config: LockConfig): Long {
        if (!state.isLocked) return 0L
        return (config.targetStudyMillis - state.studyProgressMillis).coerceAtLeast(0L)
    }

    fun quotaProgressFraction(state: LockState, config: LockConfig): Float {
        if (state.isLocked || state.isPendingLock) return 1f
        if (!config.enabled || config.maxWatchMinutes <= 0) return 0f
        return (state.cycleWatchMillis.toFloat() / (config.maxWatchMinutes * 60_000L)).coerceIn(0f, 1f)
    }

    fun studyProgressFraction(state: LockState, config: LockConfig): Float {
        if (!state.isLocked) return 0f
        val target = config.targetStudyMillis.coerceAtLeast(1L)
        return (state.studyProgressMillis.toFloat() / target).coerceIn(0f, 1f)
    }

    fun onDayRollover(state: LockState): LockState {
        return if (state.isLocked || state.isPendingLock) {
            state.copy(
                isLocked = true,
                isPendingLock = false,
                unlockedCountToday = 0
            )
        } else {
            state.copy(
                cycleWatchMillis = 0L,
                studyProgressMillis = 0L,
                lockReason = LockReason.NONE,
                unlockedCountToday = 0
            )
        }
    }
}
