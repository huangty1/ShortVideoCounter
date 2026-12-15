package com.shortvideo.counter.data

import android.content.Context
import android.content.SharedPreferences
import com.shortvideo.counter.model.CountMode
import com.shortvideo.counter.model.Platform
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.EnumMap
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

data class LiveStatus(
    val activePlatform: Platform? = null,
    val activeWatchMillis: Long = 0L,
    val activeVideoCount: Int = 0,
    val todayTotalMillis: Long = 0L,
    val todayTotalVideos: Int = 0,
    val countMode: CountMode = CountMode.DAILY,
    val diagnosticLine: String = "idle"
) {
    val watchMillis: Long
        get() = if (activePlatform != null) activeWatchMillis else todayTotalMillis
    val watchSeconds: Long
        get() = watchMillis / 1000L
    val videoCount: Int
        get() = if (activePlatform != null) activeVideoCount else todayTotalVideos
}

class StatsRepository(context: Context) {

    private data class MutableStat(
        var watchMillis: Long = 0L,
        var videoCount: Int = 0,
        var lastPersistedSec: Long = 0L,
        var dirty: Boolean = false
    )

    private data class OverlayBaseline(
        var watchMillis: Long = 0L,
        var videoCount: Int = 0
    )

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dbHelper = UsageDatabaseHelper(context.applicationContext)

    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<(LiveStatus) -> Unit>()
    private val todayStats = EnumMap<Platform, MutableStat>(Platform::class.java)
    private val overlayBaselines = EnumMap<Platform, OverlayBaseline>(Platform::class.java)

    @Volatile
    private var currentActivePlatform: Platform? = null

    @Volatile
    private var currentDiagnosticLine: String = "待机中"

    private var currentDateKey: String = ""
    private var nextMidnightEpochMs: Long = 0L

    init {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            currentDateKey = todayDateKey(now)
            nextMidnightEpochMs = computeNextMidnightMs(now)
            loadDayFromDbLocked(currentDateKey)
            migrateLegacyPrefsIfNeededLocked(now)
            loadOverlayBaselinesLocked(currentDateKey)
        }
    }

    fun addListener(listener: (LiveStatus) -> Unit) {
        listeners.add(listener)
        listener(getLiveStatus())
    }

    fun removeListener(listener: (LiveStatus) -> Unit) {
        listeners.remove(listener)
    }

    fun isPlatformEnabled(platform: Platform): Boolean {
        return prefs.getBoolean(KEY_PLATFORM_PREFIX + platform.key, true)
    }

    fun setPlatformEnabled(platform: Platform, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PLATFORM_PREFIX + platform.key, enabled).apply()
    }

    fun getCountMode(): CountMode {
        val raw = prefs.getString(KEY_COUNT_MODE, CountMode.DAILY.name)
        return runCatching { CountMode.valueOf(raw ?: CountMode.DAILY.name) }
            .getOrDefault(CountMode.DAILY)
    }

    fun setCountMode(mode: CountMode) {
        synchronized(lock) {
            prefs.edit().putString(KEY_COUNT_MODE, mode.name).apply()
        }
        notifyListenersIfAny()
    }

    fun isCompactOverlay(): Boolean = prefs.getBoolean(KEY_OVERLAY_COMPACT, false)

    fun setCompactOverlay(compact: Boolean) {
        prefs.edit().putBoolean(KEY_OVERLAY_COMPACT, compact).apply()
    }

    fun getOverlayPosition(defaultX: Int, defaultY: Int): Pair<Int, Int> {
        val x = prefs.getInt(KEY_OVERLAY_X, defaultX)
        val y = prefs.getInt(KEY_OVERLAY_Y, defaultY)
        return x to y
    }

    fun saveOverlayPosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_OVERLAY_X, x)
            .putInt(KEY_OVERLAY_Y, y)
            .apply()
    }

    fun isDebugModeEnabled(): Boolean = prefs.getBoolean(KEY_DEBUG_MODE, false)

    fun setDebugModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEBUG_MODE, enabled).apply()
        notifyListenersIfAny()
    }

    /**
     * Fast-path 00:00 rollover check (single integer compare during normal ticks, zero allocations).
     * Returns true if midnight rollover actually occurred.
     */
    fun ensureDailyRollover(): Boolean {
        val now = System.currentTimeMillis()
        if (now < nextMidnightEpochMs) return false
        var rolledOver = false
        synchronized(lock) {
            if (now >= nextMidnightEpochMs) {
                flushPersistenceLocked()
                currentDateKey = todayDateKey(now)
                nextMidnightEpochMs = computeNextMidnightMs(now)
                loadDayFromDbLocked(currentDateKey)
                clearOverlayBaselinesLocked(currentDateKey)
                rolledOver = true
            }
        }
        if (rolledOver) {
            notifyListenersIfAny()
        }
        return rolledOver
    }

    fun addMillis(platform: Platform, deltaMillis: Long) {
        if (deltaMillis <= 0L) return
        ensureDailyRollover()
        synchronized(lock) {
            val stat = todayStats[platform] ?: MutableStat().also { todayStats[platform] = it }
            stat.watchMillis += deltaMillis
            stat.dirty = true
            val newSec = stat.watchMillis / 1000L
            if (newSec != stat.lastPersistedSec) {
                stat.lastPersistedSec = newSec
                stat.dirty = false
                dbHelper.upsertDayPlatform(currentDateKey, platform.key, stat.watchMillis, stat.videoCount)
            }
        }
        notifyListenersIfAny()
    }

    fun incrementVideoCount(platform: Platform) {
        ensureDailyRollover()
        synchronized(lock) {
            val stat = todayStats[platform] ?: MutableStat().also { todayStats[platform] = it }
            stat.videoCount += 1
            stat.lastPersistedSec = stat.watchMillis / 1000L
            stat.dirty = false
            dbHelper.upsertDayPlatform(currentDateKey, platform.key, stat.watchMillis, stat.videoCount)
        }
        notifyListenersIfAny()
    }

    fun getTodayPlatformStats(platform: Platform): Pair<Long, Int> {
        ensureDailyRollover()
        synchronized(lock) {
            val stat = todayStats[platform]
            return (stat?.watchMillis ?: 0L) to (stat?.videoCount ?: 0)
        }
    }

    fun getOverlayPlatformStats(platform: Platform): Pair<Long, Int> {
        ensureDailyRollover()
        synchronized(lock) {
            val stat = todayStats[platform]
            val base = overlayBaselines[platform]
            val ms = ((stat?.watchMillis ?: 0L) - (base?.watchMillis ?: 0L)).coerceAtLeast(0L)
            val cnt = ((stat?.videoCount ?: 0) - (base?.videoCount ?: 0)).coerceAtLeast(0)
            return ms to cnt
        }
    }

    fun resetPlatformOverlay(platform: Platform) {
        ensureDailyRollover()
        synchronized(lock) {
            val stat = todayStats[platform]
            overlayBaselines[platform] = OverlayBaseline(
                watchMillis = stat?.watchMillis ?: 0L,
                videoCount = stat?.videoCount ?: 0
            )
            saveOverlayBaselinesLocked(currentDateKey)
        }
        notifyListenersIfAny()
    }

    fun resetAllOverlay() {
        ensureDailyRollover()
        synchronized(lock) {
            for (p in Platform.entries) {
                val stat = todayStats[p]
                overlayBaselines[p] = OverlayBaseline(
                    watchMillis = stat?.watchMillis ?: 0L,
                    videoCount = stat?.videoCount ?: 0
                )
            }
            saveOverlayBaselinesLocked(currentDateKey)
        }
        notifyListenersIfAny()
    }

    fun resetPlatformToday(platform: Platform) {
        ensureDailyRollover()
        synchronized(lock) {
            todayStats[platform] = MutableStat()
            overlayBaselines[platform] = OverlayBaseline()
            saveOverlayBaselinesLocked(currentDateKey)
            dbHelper.deleteDatePlatform(currentDateKey, platform.key)
        }
        notifyListenersIfAny()
    }

    fun resetAllToday() {
        ensureDailyRollover()
        synchronized(lock) {
            for (p in Platform.entries) {
                todayStats[p] = MutableStat()
            }
            clearOverlayBaselinesLocked(currentDateKey)
            dbHelper.deleteDate(currentDateKey)
            prefs.edit()
                .putString(KEY_SAVED_DATE, currentDateKey)
                .putLong(KEY_WATCH_MILLIS, 0L)
                .putLong(KEY_WATCH_SECONDS, 0L)
                .putInt(KEY_VIDEO_COUNT, 0)
                .apply()
        }
        notifyListenersIfAny()
    }

    fun flushPersistence() {
        synchronized(lock) {
            flushPersistenceLocked()
        }
    }

    fun getPeriodSummary(period: StatsPeriod): PeriodUsageSummary {
        ensureDailyRollover()
        val (dateKey, records) = synchronized(lock) {
            if (period == StatsPeriod.DAILY) {
                val inMemory = ArrayList<DailyPlatformRecord>(Platform.entries.size)
                for (p in Platform.entries) {
                    val stat = todayStats[p] ?: continue
                    if (stat.watchMillis > 0L || stat.videoCount > 0) {
                        inMemory.add(
                            DailyPlatformRecord(
                                dateKey = currentDateKey,
                                platform = p,
                                watchMillis = stat.watchMillis,
                                videoCount = stat.videoCount
                            )
                        )
                    }
                }
                currentDateKey to inMemory
            } else {
                flushPersistenceLocked()
                val (start, end) = UsageStatsAggregator.dateRangeFor(period, currentDateKey)
                currentDateKey to dbHelper.getRangeRecords(start, end)
            }
        }
        return UsageStatsAggregator.aggregate(period, dateKey, records)
    }

    fun updateRuntimeState(activePlatform: Platform?, diagnosticLine: String) {
        currentActivePlatform = activePlatform
        currentDiagnosticLine = diagnosticLine
        notifyListenersIfAny()
    }

    fun getLiveStatus(): LiveStatus {
        ensureDailyRollover()
        synchronized(lock) {
            val active = currentActivePlatform
            val activeStat = active?.let { todayStats[it] }
            var totalMs = 0L
            var totalCnt = 0
            for (p in Platform.entries) {
                val s = todayStats[p] ?: continue
                totalMs += s.watchMillis
                totalCnt += s.videoCount
            }
            return LiveStatus(
                activePlatform = active,
                activeWatchMillis = activeStat?.watchMillis ?: 0L,
                activeVideoCount = activeStat?.videoCount ?: 0,
                todayTotalMillis = totalMs,
                todayTotalVideos = totalCnt,
                countMode = getCountMode(),
                diagnosticLine = currentDiagnosticLine
            )
        }
    }

    private fun loadDayFromDbLocked(dateKey: String) {
        val map = dbHelper.getDayMap(dateKey)
        for (p in Platform.entries) {
            val pair = map[p]
            val ms = pair?.first ?: 0L
            val cnt = pair?.second ?: 0
            todayStats[p] = MutableStat(
                watchMillis = ms,
                videoCount = cnt,
                lastPersistedSec = ms / 1000L,
                dirty = false
            )
        }
    }

    private fun migrateLegacyPrefsIfNeededLocked(nowMs: Long) {
        if (prefs.getBoolean(KEY_MIGRATED_TO_DB, false)) return
        val savedDate = prefs.getString(KEY_SAVED_DATE, null)
        val legacyMillis = if (prefs.contains(KEY_WATCH_MILLIS)) {
            prefs.getLong(KEY_WATCH_MILLIS, 0L)
        } else {
            prefs.getLong(KEY_WATCH_SECONDS, 0L) * 1000L
        }
        val legacyCount = prefs.getInt(KEY_VIDEO_COUNT, 0)
        if (savedDate == todayDateKey(nowMs) && (legacyMillis > 0L || legacyCount > 0)) {
            val douyin = todayStats[Platform.DOUYIN] ?: MutableStat().also { todayStats[Platform.DOUYIN] = it }
            if (douyin.watchMillis == 0L && douyin.videoCount == 0) {
                douyin.watchMillis = legacyMillis
                douyin.videoCount = legacyCount
                douyin.lastPersistedSec = legacyMillis / 1000L
                douyin.dirty = false
                dbHelper.upsertDayPlatform(currentDateKey, Platform.DOUYIN.key, legacyMillis, legacyCount)
            }
        }
        prefs.edit().putBoolean(KEY_MIGRATED_TO_DB, true).apply()
    }

    private fun loadOverlayBaselinesLocked(dateKey: String) {
        val savedDate = prefs.getString(KEY_OVERLAY_BASELINE_DATE, null)
        if (savedDate != dateKey) {
            clearOverlayBaselinesLocked(dateKey)
            return
        }
        for (p in Platform.entries) {
            val stat = todayStats[p]
            val maxMs = stat?.watchMillis ?: 0L
            val maxCnt = stat?.videoCount ?: 0
            val savedMs = prefs.getLong(KEY_OVERLAY_BASELINE_MS_PREFIX + p.key, 0L).coerceIn(0L, maxMs)
            val savedCnt = prefs.getInt(KEY_OVERLAY_BASELINE_CNT_PREFIX + p.key, 0).coerceIn(0, maxCnt)
            overlayBaselines[p] = OverlayBaseline(savedMs, savedCnt)
        }
    }

    private fun clearOverlayBaselinesLocked(dateKey: String) {
        for (p in Platform.entries) {
            overlayBaselines[p] = OverlayBaseline()
        }
        saveOverlayBaselinesLocked(dateKey)
    }

    private fun saveOverlayBaselinesLocked(dateKey: String) {
        val editor = prefs.edit().putString(KEY_OVERLAY_BASELINE_DATE, dateKey)
        for (p in Platform.entries) {
            val base = overlayBaselines[p]
            editor.putLong(KEY_OVERLAY_BASELINE_MS_PREFIX + p.key, base?.watchMillis ?: 0L)
            editor.putInt(KEY_OVERLAY_BASELINE_CNT_PREFIX + p.key, base?.videoCount ?: 0)
        }
        editor.apply()
    }

    private fun flushPersistenceLocked() {
        for (p in Platform.entries) {
            val stat = todayStats[p] ?: continue
            if (stat.dirty) {
                stat.lastPersistedSec = stat.watchMillis / 1000L
                stat.dirty = false
                dbHelper.upsertDayPlatform(currentDateKey, p.key, stat.watchMillis, stat.videoCount)
            }
        }
    }

    private fun notifyListenersIfAny() {
        if (listeners.isEmpty()) return
        val snapshot = getLiveStatus()
        listeners.forEach { it(snapshot) }
    }

    companion object {
        private const val PREFS_NAME = "short_video_counter_prefs"
        private const val KEY_PLATFORM_PREFIX = "platform_enabled_"
        private const val KEY_COUNT_MODE = "count_mode"
        private const val KEY_WATCH_SECONDS = "watch_seconds"
        private const val KEY_WATCH_MILLIS = "watch_millis"
        private const val KEY_VIDEO_COUNT = "video_count"
        private const val KEY_SAVED_DATE = "saved_date"
        private const val KEY_MIGRATED_TO_DB = "migrated_to_db_v1"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val KEY_OVERLAY_COMPACT = "overlay_compact"
        private const val KEY_OVERLAY_BASELINE_DATE = "overlay_baseline_date"
        private const val KEY_OVERLAY_BASELINE_MS_PREFIX = "overlay_baseline_ms_"
        private const val KEY_OVERLAY_BASELINE_CNT_PREFIX = "overlay_baseline_cnt_"
        private const val KEY_DEBUG_MODE = "debug_mode"

        @Volatile
        private var instance: StatsRepository? = null

        fun getInstance(context: Context): StatsRepository {
            return instance ?: synchronized(this) {
                instance ?: StatsRepository(context.applicationContext).also { instance = it }
            }
        }

        fun todayDateKey(nowMs: Long = System.currentTimeMillis()): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            return sdf.format(Date(nowMs))
        }

        fun computeNextMidnightMs(nowMs: Long): Long {
            val cal = Calendar.getInstance()
            cal.timeInMillis = nowMs
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.add(Calendar.DAY_OF_MONTH, 1)
            return cal.timeInMillis
        }

        fun formatDuration(seconds: Long): String {
            val safe = seconds.coerceAtLeast(0L)
            val hours = safe / 3600
            val mins = (safe % 3600) / 60
            val secs = safe % 60
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
            } else {
                String.format(Locale.US, "%02d:%02d", mins, secs)
            }
        }

        fun formatDurationTenths(millis: Long): String {
            val totalTenths = millis.coerceAtLeast(0L) / 100L
            val tenths = totalTenths % 10
            val totalSec = totalTenths / 10
            val hours = totalSec / 3600
            val mins = (totalSec % 3600) / 60
            val secs = totalSec % 60
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d.%d", hours, mins, secs, tenths)
            } else {
                String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
            }
        }
    }
}
