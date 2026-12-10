# ShortVideoCounter（短视频统计）

一款**纯离线、零网络权限**的原生 Android 悬浮统计工具。当你在刷抖音、X、B站、YouTube Shorts 时，通过无障碍服务在本地实时识别所处页面与视频切换，在屏幕最上层以小胶囊悬浮窗展示**精准到 0.1 秒的观看时长**与**观看条数**，并在应用内提供类似“屏幕使用时间”的每日 / 每周 / 每月本地统计看板。

---

## 核心特性

- **0.1 秒精度悬浮胶囊**：基于 `SystemClock.elapsedRealtime()` 单调时钟累计观看时长，等宽数字显示 `MM:SS.d`（或 `H:MM:SS.d`），带来更直观的时间感知。
- **绿 / 灰双态指示灯**：
  - **绿点**：正在目标视频流中，**持续计时 + 统计条数**。
  - **灰点**：停留在已监控 App 的非目标页面（如信息流、主页、评论区、个人空间、收藏夹列表等），**仅计时不计数**，离开应用 1.5 秒或熄屏后自动隐藏。
- **各平台独立计时与 00:00 自动归零**：4 个平台各自拥有独立的每日时长与计数，到达本地时间 `00:00` 自动切分新一天并写入历史记录。
- **严谨防误触 / 防重复计数**：
  - 支持**高水位线前向翻页**与**已看视频指纹 / 标识去重**，往上回看、重刷看过的视频、滑动评论区均不重复涨数。
- **屏幕使用时间式本地看板**：内置 SQLite（`usage_stats.db`），支持切换**每日 / 每周（周一至周日柱状图 + 日均） / 每月（当月逐日柱状图 + 日均）**维度查看各平台明细。
- **悬浮窗交互**：
  - **点按**：切换展开（含平台名）与精简模式
  - **拖动**：自由调整悬浮位置并自动记忆，横竖屏切换自动夹紧边界
  - **长按**：直接清零当前平台今日统计（并保留当前视频为 0 基线）
- **低功耗与完全离线**：AndroidManifest 中**未声明 `INTERNET` 权限**；无障碍节点树检查在后台单线程运行并带节流与渲染 diff 缓存，日常空闲 CPU 占用接近 0%。

---

## 平台识别与计数规则

| 平台 | 覆盖包名 | 计数条件（绿点） | 仅计时不计数场景（灰点） | 验证状态 |
| --- | --- | --- | --- | --- |
| **抖音** | `com.ss.android.ugc.aweme`<br>`com.ss.android.ugc.aweme.lite` | 推荐/详情页竖屏翻页、横屏模式 `LandscapeFeedActivity`，仅前向超越高水位线时 `+1` | 评论区、作者个人作品网格、我的收藏夹及收藏页播放、直播间、商城/消息等 | 已实机校准 |
| **X** | `com.twitter.android` | 沉浸式全屏短视频流，基于清理 HUD 后的视频指纹去重计数（最多记忆 500 条） | 普通图文时间线（`x_timeline_excluded`）、广告贴文（`x_ad_excluded`）、向上回滑或重看已看视频 | 已实机校准 |
| **B站** | `com.bilibili.app.in`（国际版）<br>`tv.danmaku.bili` / `com.bilibili.app.blue` | 点开视频详情/播放页（`UnitedBizDetailsActivity` / Story / 全屏横屏），按不同视频去重计 `+1` | 首页双列推荐流（含带 `story_tag` 的卡片）、搜索、个人空间、评论区及推荐列表滚动 | 已实机校准（国际版） |
| **YouTube Shorts** | `com.google.android.youtube` | Shorts 竖屏播放器视图（`reel_recycler` / Shorts 标签页）前向翻页计数 | 普通横屏视频播放、首页浏览、直播、评论区 | 规则已内置，待实机深度微调 |

---

## 安装与使用指南

### 环境要求
- Android 10 及以上（`minSdk 29`，`targetSdk 35`）
- 已在 REDMI K80 Pro（HyperOS 3 / Android 16）实机验证运行

### 安装步骤
1. 前往 [Releases](https://github.com/huangty1/ShortVideoCounter/releases) 下载最新 `ShortVideoCounter-v1.0.apk` 并安装。
2. 打开「**短视频统计**」，按首页卡片依次开启权限：
   - **无障碍服务**（必需）：用于识别当前页面与视频切换。
   - **悬浮窗权限**（推荐）：用于显示 `TYPE_APPLICATION_OVERLAY` 顶层小胶囊。
   - **忽略电池优化**（建议）：避免系统在刷视频期间挂起后台服务。

### HyperOS / MIUI 14+（Android 13–16）“受限设置”解锁说明
如果系统限制侧载 APK 开启无障碍服务，请按以下步骤操作：
1. 打开手机 **设置 → 应用设置 → 应用管理 → 短视频统计**；
2. 点击右上角 `⋮` → 选择 **允许受限设置**（通过锁屏验证）；
3. 返回应用内即可正常开启「无障碍服务」；
4. 建议同步将「省电策略」设为 **无限制**，并在最近任务界面下拉锁定本应用。

---

## 项目结构

```text
app/src/main/java/com/shortvideo/counter/
├── model/
│   └── Platform.kt                       # 平台定义与包名映射、统计模式枚举
├── data/
│   ├── UsageDatabaseHelper.kt            # 本地 SQLite 数据库（daily_usage 表）
│   ├── UsageStatsAggregator.kt           # 每日 / 每周 / 每月柱状图与日均聚合
│   └── StatsRepository.kt                # 今日状态缓存、00:00 自动跨天、0.1s 格式化
├── detector/
│   ├── WindowSnapshot.kt                 # 无障碍界面快照与检测结果模型
│   ├── AccessibilityNodeExtractor.kt     # 有界节点树遍历（后台线程）、HUD/广告/浏览流特征提取
│   ├── ShortVideoDetector.kt             # 分平台规则检测器
│   └── VideoCountTracker.kt              # 高水位线 / 指纹去重 / 连续计时状态机（纯 Kotlin）
├── overlay/
│   └── FloatingOverlayManager.kt         # 悬浮窗生命周期、拖拽/点按/长按交互与渲染缓存
├── service/
│   └── ShortVideoAccessibilityService.kt # 无障碍服务入口、后台解析线程池与 10Hz 计时循环
└── ui/
    ├── MainActivity.kt                   # 权限引导、平台开关、日/周/月屏幕使用时间界面
    └── UsageBarChartView.kt              # 自定义柱状图视图
```

---

## 编译与测试

### 前置环境
- JDK 17 或 JDK 21
- Android SDK Platform 35 与 Build-Tools 35.0.0

### 构建命令
在项目根目录运行（Windows 下如项目路径包含中文，建议通过纯英文目录或 Junction 运行 Gradle，以免 JUnit TestWorker 类加载受影响）：

```bash
# 运行全部单元测试（共 33 条）并构建 Debug APK
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

单元测试位于 `app/src/test/java/com/shortvideo/counter/`：
- `UsageStatsAggregatorTest.kt`（3 条）：验证日 / 周 / 月区间计算与平均值聚合
- `ShortVideoDetectorTest.kt`（10 条）：验证抖音、B站、YouTube、X 的正反场景与排除规则
- `VideoCountTrackerTest.kt`（20 条）：基于真实设备抓包轨迹验证高水位线、去重、广告后首条视频、连续计时与 00:00 跨天重置

---

## 隐私声明

本应用 **不请求任何网络权限（无 `android.permission.INTERNET`）**，所有无障碍事件解析均在本地内存即时完成且不落盘界面文本，所有使用时长与条数统计仅保存在设备本地私有目录的 `usage_stats.db` 中，不会收集、上传或分享任何个人数据。

## License

基于 [MIT License](LICENSE) 开源。
