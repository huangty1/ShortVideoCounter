package com.shortvideo.counter.model

enum class Platform(
    val key: String,
    val displayName: String,
    val shortLabel: String,
    val packages: Set<String>
) {
    DOUYIN(
        key = "douyin",
        displayName = "抖音",
        shortLabel = "抖音",
        packages = setOf("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite")
    ),
    BILIBILI(
        key = "bilibili",
        displayName = "B站短视频",
        shortLabel = "B站",
        packages = setOf("tv.danmaku.bili", "com.bilibili.app.in", "com.bilibili.app.blue")
    ),
    YOUTUBE(
        key = "youtube",
        displayName = "YouTube Shorts",
        shortLabel = "YT",
        packages = setOf("com.google.android.youtube")
    ),
    X(
        key = "x",
        displayName = "X 短视频",
        shortLabel = "X",
        packages = setOf("com.twitter.android")
    );

    companion object {
        fun fromPackage(packageName: String?): Platform? {
            if (packageName.isNullOrBlank()) return null
            return entries.firstOrNull { packageName in it.packages }
        }
    }
}

enum class CountMode {
    DAILY,
    SESSION
}
