package com.shortvideo.counter.data

import com.shortvideo.counter.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatsAggregatorTest {

    @Test
    fun dailyAggregation_filtersTodayAndComputesShares() {
        val records = listOf(
            DailyPlatformRecord("2026-12-10", Platform.DOUYIN, 999_000L, 50),
            DailyPlatformRecord("2026-12-11", Platform.DOUYIN, 300_000L, 12),
            DailyPlatformRecord("2026-12-11", Platform.X, 100_000L, 0)
        )
        val summary = UsageStatsAggregator.aggregate(StatsPeriod.DAILY, "2026-12-11", records)

        assertEquals(400_000L, summary.totalWatchMillis)
        assertEquals(12, summary.totalVideoCount)
        assertEquals(400_000L, summary.dailyAverageMillis)
        assertTrue(summary.dayBars.isEmpty())
        assertEquals(Platform.DOUYIN, summary.platformStats[0].platform)
        assertEquals(75f, summary.platformStats[0].sharePercent, 0.1f)
        assertEquals(Platform.X, summary.platformStats[1].platform)
        assertEquals(25f, summary.platformStats[1].sharePercent, 0.1f)
    }

    @Test
    fun weeklyAggregation_computesMonToSunBarsAndElapsedDailyAverage() {
        // 2026-12-11 is Friday (5th day of Mon-Sun week: 2026-12-07 .. 2026-12-13)
        val records = listOf(
            DailyPlatformRecord("2026-12-07", Platform.DOUYIN, 100_000L, 5),
            DailyPlatformRecord("2026-12-09", Platform.BILIBILI, 200_000L, 8),
            DailyPlatformRecord("2026-12-11", Platform.YOUTUBE, 200_000L, 10),
            DailyPlatformRecord("2026-12-01", Platform.DOUYIN, 900_000L, 40) // outside this week
        )
        val summary = UsageStatsAggregator.aggregate(StatsPeriod.WEEKLY, "2026-12-11", records)

        assertEquals("12/07 - 12/13", summary.rangeLabel)
        assertEquals(500_000L, summary.totalWatchMillis)
        assertEquals(23, summary.totalVideoCount)
        assertEquals(100_000L, summary.dailyAverageMillis) // 500_000 / 5 elapsed days
        assertEquals(7, summary.dayBars.size)
        assertEquals("一", summary.dayBars[0].label)
        assertEquals(100_000L, summary.dayBars[0].watchMillis)
        assertEquals(200_000L, summary.dayBars[2].watchMillis)
        assertEquals(200_000L, summary.dayBars[4].watchMillis)
        assertEquals(0L, summary.dayBars[6].watchMillis)
    }

    @Test
    fun monthlyAggregation_computes31DaysForDecemberAndElapsedAverage() {
        val records = listOf(
            DailyPlatformRecord("2026-12-01", Platform.DOUYIN, 600_000L, 20),
            DailyPlatformRecord("2026-12-11", Platform.X, 500_000L, 4),
            DailyPlatformRecord("2026-11-30", Platform.DOUYIN, 999_000L, 30) // previous month
        )
        val summary = UsageStatsAggregator.aggregate(StatsPeriod.MONTHLY, "2026-12-11", records)

        assertEquals("2026年12月", summary.rangeLabel)
        assertEquals(1_100_000L, summary.totalWatchMillis)
        assertEquals(24, summary.totalVideoCount)
        assertEquals(100_000L, summary.dailyAverageMillis) // 1_100_000 / 11 days
        assertEquals(31, summary.dayBars.size)
        assertEquals(600_000L, summary.dayBars[0].watchMillis)
        assertEquals(500_000L, summary.dayBars[10].watchMillis)
    }
}
