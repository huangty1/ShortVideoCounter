package com.shortvideo.counter.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.shortvideo.counter.model.Platform
import java.util.EnumMap

data class DailyPlatformRecord(
    val dateKey: String,
    val platform: Platform,
    val watchMillis: Long,
    val videoCount: Int
)

class UsageDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_DAILY_USAGE (
                $COL_DATE_KEY TEXT NOT NULL,
                $COL_PLATFORM_KEY TEXT NOT NULL,
                $COL_WATCH_MILLIS INTEGER NOT NULL DEFAULT 0,
                $COL_VIDEO_COUNT INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY ($COL_DATE_KEY, $COL_PLATFORM_KEY)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_daily_usage_date ON $TABLE_DAILY_USAGE ($COL_DATE_KEY)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 initial schema
    }

    fun upsertDayPlatform(dateKey: String, platformKey: String, watchMillis: Long, videoCount: Int) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_DATE_KEY, dateKey)
            put(COL_PLATFORM_KEY, platformKey)
            put(COL_WATCH_MILLIS, watchMillis.coerceAtLeast(0L))
            put(COL_VIDEO_COUNT, videoCount.coerceAtLeast(0))
        }
        db.insertWithOnConflict(TABLE_DAILY_USAGE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getDayMap(dateKey: String): EnumMap<Platform, Pair<Long, Int>> {
        val result = EnumMap<Platform, Pair<Long, Int>>(Platform::class.java)
        val db = readableDatabase
        db.query(
            TABLE_DAILY_USAGE,
            arrayOf(COL_PLATFORM_KEY, COL_WATCH_MILLIS, COL_VIDEO_COUNT),
            "$COL_DATE_KEY = ?",
            arrayOf(dateKey),
            null,
            null,
            null
        ).use { cursor ->
            val idxPlatform = cursor.getColumnIndexOrThrow(COL_PLATFORM_KEY)
            val idxMillis = cursor.getColumnIndexOrThrow(COL_WATCH_MILLIS)
            val idxCount = cursor.getColumnIndexOrThrow(COL_VIDEO_COUNT)
            while (cursor.moveToNext()) {
                val pKey = cursor.getString(idxPlatform)
                val platform = Platform.entries.firstOrNull { it.key == pKey } ?: continue
                result[platform] = cursor.getLong(idxMillis) to cursor.getInt(idxCount)
            }
        }
        return result
    }

    fun getRangeRecords(startDateKey: String, endDateKey: String): List<DailyPlatformRecord> {
        val records = ArrayList<DailyPlatformRecord>()
        val db = readableDatabase
        db.query(
            TABLE_DAILY_USAGE,
            arrayOf(COL_DATE_KEY, COL_PLATFORM_KEY, COL_WATCH_MILLIS, COL_VIDEO_COUNT),
            "$COL_DATE_KEY >= ? AND $COL_DATE_KEY <= ?",
            arrayOf(startDateKey, endDateKey),
            null,
            null,
            "$COL_DATE_KEY ASC"
        ).use { cursor ->
            val idxDate = cursor.getColumnIndexOrThrow(COL_DATE_KEY)
            val idxPlatform = cursor.getColumnIndexOrThrow(COL_PLATFORM_KEY)
            val idxMillis = cursor.getColumnIndexOrThrow(COL_WATCH_MILLIS)
            val idxCount = cursor.getColumnIndexOrThrow(COL_VIDEO_COUNT)
            while (cursor.moveToNext()) {
                val pKey = cursor.getString(idxPlatform)
                val platform = Platform.entries.firstOrNull { it.key == pKey } ?: continue
                records.add(
                    DailyPlatformRecord(
                        dateKey = cursor.getString(idxDate),
                        platform = platform,
                        watchMillis = cursor.getLong(idxMillis),
                        videoCount = cursor.getInt(idxCount)
                    )
                )
            }
        }
        return records
    }

    fun deleteDate(dateKey: String) {
        writableDatabase.delete(TABLE_DAILY_USAGE, "$COL_DATE_KEY = ?", arrayOf(dateKey))
    }

    fun deleteDatePlatform(dateKey: String, platformKey: String) {
        writableDatabase.delete(
            TABLE_DAILY_USAGE,
            "$COL_DATE_KEY = ? AND $COL_PLATFORM_KEY = ?",
            arrayOf(dateKey, platformKey)
        )
    }

    companion object {
        private const val DB_NAME = "usage_stats.db"
        private const val DB_VERSION = 1
        private const val TABLE_DAILY_USAGE = "daily_usage"
        private const val COL_DATE_KEY = "date_key"
        private const val COL_PLATFORM_KEY = "platform_key"
        private const val COL_WATCH_MILLIS = "watch_millis"
        private const val COL_VIDEO_COUNT = "video_count"
    }
}
