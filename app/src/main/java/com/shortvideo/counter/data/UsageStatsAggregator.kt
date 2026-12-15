package com.shortvideo.counter.data

import com.shortvideo.counter.model.Platform
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.EnumMap
import java.util.Locale

enum class StatsPeriod {
    DAILY,
    WEEKLY,
    MONTHLY
}

data class PlatformUsageStat(
    val platform: Platform,
    val watchMillis: Long,
    val videoCount: Int,
    val sharePercent: Float
)

data class DayBarPoint(
    val label: String,
    val dateKey: String,
    val watchMillis: Long
)

data class PeriodUsageSummary(
    val period: StatsPeriod,
    val rangeLabel: String,
    val totalWatchMillis: Long,
    val totalVideoCount: Int,
    val dailyAverageMillis: Long,
    val platformStats: List<PlatformUsageStat>,
    val dayBars: List<DayBarPoint>
)

/**
 * Pure Kotlin aggregator for Daily / Weekly / Monthly screen-time analytics.
 */
object UsageStatsAggregator {

    private val WEEK_DAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

    fun dateRangeFor(period: StatsPeriod, todayDateKey: String): Pair<String, String> {
        return when (period) {
            StatsPeriod.DAILY -> todayDateKey to todayDateKey
            StatsPeriod.WEEKLY -> {
                val cal = parseCalendar(todayDateKey)
                cal.firstDayOfWeek = Calendar.MONDAY
                val dow = cal.get(Calendar.DAY_OF_WEEK)
                val offsetFromMon = if (dow == Calendar.SUNDAY) 6 else (dow - Calendar.MONDAY)
                cal.add(Calendar.DAY_OF_MONTH, -offsetFromMon)
                val start = formatDateKey(cal)
                cal.add(Calendar.DAY_OF_MONTH, 6)
                val end = formatDateKey(cal)
                start to end
            }

            StatsPeriod.MONTHLY -> {
                val cal = parseCalendar(todayDateKey)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                val start = formatDateKey(cal)
                cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
                val end = formatDateKey(cal)
                start to end
            }
        }
    }

    fun aggregate(
        period: StatsPeriod,
        todayDateKey: String,
        records: List<DailyPlatformRecord>
    ): PeriodUsageSummary {
        val (startDateKey, endDateKey) = dateRangeFor(period, todayDateKey)
        val filtered = records.filter { it.dateKey in startDateKey..endDateKey }

        val platformMillis = EnumMap<Platform, Long>(Platform::class.java)
        val platformCounts = EnumMap<Platform, Int>(Platform::class.java)
        val millisByDate = HashMap<String, Long>()

        for (p in Platform.entries) {
            platformMillis[p] = 0L
            platformCounts[p] = 0
        }

        for (rec in filtered) {
            platformMillis[rec.platform] = (platformMillis[rec.platform] ?: 0L) + rec.watchMillis
            platformCounts[rec.platform] = (platformCounts[rec.platform] ?: 0) + rec.videoCount
            millisByDate[rec.dateKey] = (millisByDate[rec.dateKey] ?: 0L) + rec.watchMillis
        }

        val totalMillis = platformMillis.values.sum()
        val totalVideos = platformCounts.values.sum()

        val platformStats = Platform.entries
            .map { p ->
                val ms = platformMillis[p] ?: 0L
                val cnt = platformCounts[p] ?: 0
                val share = if (totalMillis > 0L) (ms.toFloat() / totalMillis.toFloat()) * 100f else 0f
                PlatformUsageStat(
                    platform = p,
                    watchMillis = ms,
                    videoCount = cnt,
                    sharePercent = share
                )
            }
            .sortedWith(compareByDescending<PlatformUsageStat> { it.watchMillis }.thenBy { it.platform.ordinal })

        val todayCal = parseCalendar(todayDateKey)
        val (rangeLabel, elapsedDays, dayBars) = when (period) {
            StatsPeriod.DAILY -> {
                Triple("今日 · $todayDateKey", 1, emptyList<DayBarPoint>())
            }

            StatsPeriod.WEEKLY -> {
                val startCal = parseCalendar(startDateKey)
                val endCal = parseCalendar(endDateKey)
                val label = "${formatShortMd(startCal)} - ${formatShortMd(endCal)}"
                todayCal.firstDayOfWeek = Calendar.MONDAY
                val dow = todayCal.get(Calendar.DAY_OF_WEEK)
                val elapsed = (if (dow == Calendar.SUNDAY) 7 else (dow - Calendar.MONDAY + 1)).coerceIn(1, 7)

                val bars = ArrayList<DayBarPoint>(7)
                val cursor = parseCalendar(startDateKey)
                for (i in 0 until 7) {
                    val dk = formatDateKey(cursor)
                    bars.add(DayBarPoint(WEEK_DAY_LABELS[i], dk, millisByDate[dk] ?: 0L))
                    cursor.add(Calendar.DAY_OF_MONTH, 1)
                }
                Triple(label, elapsed, bars as List<DayBarPoint>)
            }

            StatsPeriod.MONTHLY -> {
                val year = todayCal.get(Calendar.YEAR)
                val month = todayCal.get(Calendar.MONTH) + 1
                val label = "${year}年${month}月"
                val elapsed = todayCal.get(Calendar.DAY_OF_MONTH).coerceAtLeast(1)
                val daysInMonth = todayCal.getActualMaximum(Calendar.DAY_OF_MONTH)

                val bars = ArrayList<DayBarPoint>(daysInMonth)
                val cursor = parseCalendar(startDateKey)
                for (day in 1..daysInMonth) {
                    val dk = formatDateKey(cursor)
                    val axisLabel = if (day == 1 || day % 5 == 0 || day == daysInMonth) day.toString() else ""
                    bars.add(DayBarPoint(axisLabel, dk, millisByDate[dk] ?: 0L))
                    cursor.add(Calendar.DAY_OF_MONTH, 1)
                }
                Triple(label, elapsed, bars as List<DayBarPoint>)
            }
        }

        val dailyAverageMillis = totalMillis / elapsedDays.coerceAtLeast(1)
        return PeriodUsageSummary(
            period = period,
            rangeLabel = rangeLabel,
            totalWatchMillis = totalMillis,
            totalVideoCount = totalVideos,
            dailyAverageMillis = dailyAverageMillis,
            platformStats = platformStats,
            dayBars = dayBars
        )
    }

    private fun parseCalendar(dateKey: String): Calendar {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        cal.time = sdf.parse(dateKey) ?: cal.time
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal
    }

    private fun formatDateKey(cal: Calendar): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return sdf.format(cal.time)
    }

    private fun formatShortMd(cal: Calendar): String {
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return String.format(Locale.US, "%02d/%02d", m, d)
    }
}
