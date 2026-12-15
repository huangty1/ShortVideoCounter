package com.shortvideo.counter.lock

import android.content.Context
import android.content.SharedPreferences
import com.shortvideo.counter.data.StatsRepository
import com.shortvideo.counter.model.Platform
import java.util.Calendar
import java.util.concurrent.CopyOnWriteArraySet

data class LockSnapshot(
    val config: LockConfig = LockConfig(),
    val state: LockState = LockState(),
    val isBuBeiStudying: Boolean = false,
    val bubeiDiagnostic: String = "待机"
) {
    val isLocked: Boolean
        get() = state.isLocked

    val isPendingLock: Boolean
        get() = state.isPendingLock

    val remainingStudyMillis: Long
        get() = AppLockController.remainingStudyMillis(state, config)

    val quotaProgressFraction: Float
        get() = AppLockController.quotaProgressFraction(state, config)

    val studyProgressFraction: Float
        get() = AppLockController.studyProgressFraction(state, config)
}

class LockRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<(LockSnapshot) -> Unit>()

    private var config: LockConfig
    private var state: LockState
    private var savedDateKey: String
    private var lastPersistedVideoSec: Long = -1L
    private var lastPersistedStudySec: Long = -1L

    @Volatile
    private var isBuBeiStudying: Boolean = false

    @Volatile
    private var bubeiDiagnostic: String = "待机"

    init {
        synchronized(lock) {
            val today = StatsRepository.todayDateKey()
            var startMin = prefs.getInt(KEY_PARDON_START_MIN, LockConfig.DEFAULT_PARDON_START_MINUTE)
            var endMin = prefs.getInt(KEY_PARDON_END_MIN, LockConfig.DEFAULT_PARDON_END_MINUTE)
            var migratedPardon = false
            if (prefs.contains(KEY_PARDON_ENABLED)) {
                if (!prefs.getBoolean(KEY_PARDON_ENABLED, false)) {
                    endMin = startMin
                }
                migratedPardon = true
            }
            config = LockConfig(
                enabled = prefs.getBoolean(KEY_ENABLED, true),
                maxWatchMinutes = prefs.getInt(KEY_MAX_WATCH_MIN, LockConfig.DEFAULT_MAX_WATCH_MINUTES)
                    .coerceAtLeast(1),
                unlockStudyMinutes = prefs.getInt(KEY_UNLOCK_STUDY_MIN, LockConfig.DEFAULT_UNLOCK_STUDY_MINUTES)
                    .coerceAtLeast(1),
                bilibiliPardonStartMinute = startMin,
                bilibiliPardonEndMinute = endMin
            )
            val reason = runCatching {
                LockReason.valueOf(prefs.getString(KEY_LOCK_REASON, LockReason.NONE.name) ?: LockReason.NONE.name)
            }.getOrDefault(LockReason.NONE)

            var loadedState = LockState(
                isLocked = prefs.getBoolean(KEY_IS_LOCKED, false),
                isPendingLock = prefs.getBoolean(KEY_IS_PENDING_LOCK, false),
                cycleWatchMillis = prefs.getLong(KEY_CYCLE_WATCH_MS, 0L).coerceAtLeast(0L),
                studyProgressMillis = prefs.getLong(KEY_STUDY_PROGRESS_MS, 0L).coerceAtLeast(0L),
                lockReason = reason,
                unlockedCountToday = prefs.getInt(KEY_UNLOCKED_TODAY, 0).coerceAtLeast(0)
            )

            val prevDate = prefs.getString(KEY_SAVED_DATE, null)
            savedDateKey = today
            if (prevDate != null && prevDate != today) {
                loadedState = AppLockController.onDayRollover(loadedState)
            }
            state = loadedState
            lastPersistedVideoSec = state.cycleWatchMillis / 1000L
            lastPersistedStudySec = state.studyProgressMillis / 1000L
            if (migratedPardon) {
                saveConfigLocked()
            }
            saveStateLocked()
        }
    }

    fun addListener(listener: (LockSnapshot) -> Unit) {
        listeners.add(listener)
        listener(getSnapshot())
    }

    fun removeListener(listener: (LockSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun getSnapshot(): LockSnapshot {
        synchronized(lock) {
            return LockSnapshot(
                config = config,
                state = state,
                isBuBeiStudying = isBuBeiStudying,
                bubeiDiagnostic = bubeiDiagnostic
            )
        }
    }

    fun isLocked(): Boolean {
        synchronized(lock) {
            return state.isLocked
        }
    }

    fun isPendingLock(): Boolean {
        synchronized(lock) {
            return state.isPendingLock
        }
    }

    fun isPlatformExemptNow(platform: Platform): Boolean {
        val cfg = synchronized(lock) { config }
        return AppLockController.isPlatformExemptNow(platform, cfg, currentMinuteOfDay())
    }

    fun isBilibiliPardonActiveNow(): Boolean {
        val cfg = synchronized(lock) { config }
        return AppLockController.isInBilibiliPardonWindow(cfg, currentMinuteOfDay())
    }

    fun updateConfig(transform: (LockConfig) -> LockConfig): Boolean {
        val updated = synchronized(lock) {
            if (!AppLockController.canModifyConfig(state)) {
                return@synchronized false
            }
            config = transform(config)
            saveConfigLocked()
            true
        }
        if (updated) {
            notifyListeners()
        }
        return updated
    }

    fun recordVideoUsage(
        deltaMillis: Long,
        deferUntilVideoEnds: Boolean = false
    ): LockUpdateResult {
        if (deltaMillis <= 0L) {
            return LockUpdateResult(getSnapshot().state)
        }
        val result: LockUpdateResult
        synchronized(lock) {
            rolloverIfNeededLocked()
            result = AppLockController.recordVideoUsage(
                state = state,
                config = config,
                deltaMillis = deltaMillis,
                deferUntilVideoEnds = deferUntilVideoEnds
            )
            state = result.state
            val newSec = state.cycleWatchMillis / 1000L
            if (result.justLocked || result.justPendingLock || newSec != lastPersistedVideoSec) {
                lastPersistedVideoSec = newSec
                saveStateLocked()
            }
        }
        notifyListeners()
        return result
    }

    fun promotePendingLock(): LockUpdateResult {
        val result: LockUpdateResult
        synchronized(lock) {
            result = AppLockController.promotePendingLock(state)
            state = result.state
            if (result.justLocked) {
                saveStateLocked()
            }
        }
        if (result.justLocked) {
            notifyListeners()
        }
        return result
    }

    fun recordStudyMillis(deltaMillis: Long): LockUpdateResult {
        if (deltaMillis <= 0L) {
            return LockUpdateResult(getSnapshot().state)
        }
        val result: LockUpdateResult
        synchronized(lock) {
            rolloverIfNeededLocked()
            result = AppLockController.recordStudyMillis(state, config, deltaMillis)
            state = result.state
            val newSec = state.studyProgressMillis / 1000L
            if (result.justUnlocked || newSec != lastPersistedStudySec) {
                lastPersistedStudySec = newSec
                saveStateLocked()
            }
        }
        notifyListeners()
        return result
    }

    fun updateBuBeiRuntime(isStudying: Boolean, diagnostic: String) {
        if (isBuBeiStudying == isStudying && bubeiDiagnostic == diagnostic) return
        isBuBeiStudying = isStudying
        bubeiDiagnostic = diagnostic
        notifyListeners()
    }

    fun onDayRollover() {
        var changed = false
        synchronized(lock) {
            changed = rolloverIfNeededLocked()
        }
        if (changed) {
            notifyListeners()
        }
    }

    fun flushPersistence() {
        synchronized(lock) {
            saveStateLocked()
            saveConfigLocked()
        }
    }

    private fun currentMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    private fun rolloverIfNeededLocked(): Boolean {
        val today = StatsRepository.todayDateKey()
        if (savedDateKey == today) return false
        savedDateKey = today
        state = AppLockController.onDayRollover(state)
        lastPersistedVideoSec = state.cycleWatchMillis / 1000L
        lastPersistedStudySec = state.studyProgressMillis / 1000L
        saveStateLocked()
        return true
    }

    private fun saveConfigLocked() {
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putInt(KEY_MAX_WATCH_MIN, config.maxWatchMinutes)
            .putInt(KEY_UNLOCK_STUDY_MIN, config.unlockStudyMinutes)
            .remove(KEY_PARDON_ENABLED)
            .putInt(KEY_PARDON_START_MIN, config.bilibiliPardonStartMinute)
            .putInt(KEY_PARDON_END_MIN, config.bilibiliPardonEndMinute)
            .apply()
    }

    private fun saveStateLocked() {
        prefs.edit()
            .putBoolean(KEY_IS_LOCKED, state.isLocked)
            .putBoolean(KEY_IS_PENDING_LOCK, state.isPendingLock)
            .putLong(KEY_CYCLE_WATCH_MS, state.cycleWatchMillis)
            .putLong(KEY_STUDY_PROGRESS_MS, state.studyProgressMillis)
            .putString(KEY_LOCK_REASON, state.lockReason.name)
            .putInt(KEY_UNLOCKED_TODAY, state.unlockedCountToday)
            .putString(KEY_SAVED_DATE, savedDateKey)
            .apply()
    }

    private fun notifyListeners() {
        if (listeners.isEmpty()) return
        val snapshot = getSnapshot()
        listeners.forEach { it(snapshot) }
    }

    companion object {
        private const val PREFS_NAME = "short_video_lock_prefs"
        private const val KEY_ENABLED = "lock_enabled"
        private const val KEY_MAX_WATCH_MIN = "lock_max_watch_min"
        private const val KEY_UNLOCK_STUDY_MIN = "lock_unlock_study_min"
        private const val KEY_PARDON_ENABLED = "lock_bilibili_pardon_enabled"
        private const val KEY_PARDON_START_MIN = "lock_bilibili_pardon_start_min"
        private const val KEY_PARDON_END_MIN = "lock_bilibili_pardon_end_min"
        private const val KEY_IS_LOCKED = "lock_is_locked"
        private const val KEY_IS_PENDING_LOCK = "lock_is_pending_lock"
        private const val KEY_CYCLE_WATCH_MS = "lock_cycle_watch_ms"
        private const val KEY_STUDY_PROGRESS_MS = "lock_study_progress_ms"
        private const val KEY_LOCK_REASON = "lock_reason"
        private const val KEY_UNLOCKED_TODAY = "lock_unlocked_today"
        private const val KEY_SAVED_DATE = "lock_saved_date"

        @Volatile
        private var instance: LockRepository? = null

        fun getInstance(context: Context): LockRepository {
            return instance ?: synchronized(this) {
                instance ?: LockRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
