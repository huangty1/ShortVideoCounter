# ShortVideoCounter（止滑）

一款**纯离线、零网络权限**的原生 Android 短视频统计与防沉迷工具（当前版本：**v1.6.0**）。当你在刷抖音、X、B站、YouTube Shorts 时，通过无障碍服务在本地实时识别所处页面与视频切换，在屏幕顶部挖孔区域以**灵动岛**展示视频数量与精准到 0.1 秒的观看时长，并在应用内提供类似「屏幕使用时间」的统计看板与「自律模式」防刷锁定。

---

## 核心特性

- **顶栏灵动岛悬浮显示**：适配前置居中挖孔屏，自动贴合状态栏与挖孔几何并绕开镜头——左翼展示绿/灰状态圆点、平台名与视频数，右翼单独展示 `MM:SS.d` 观看时长；点按或下滑可平滑展开大字号详情并约 4.2 秒后自动收起，长按进度填充清零；横屏自动收拢居中紧凑胶囊。
- **自律模式与「不背单词」联动解锁**：按累计观看时长上限自动触发锁定；到达上限后等待当前视频播放完毕再弹出全屏防刷遮罩；前往「不背单词」真实背词页达到目标时长后自动解锁并隐藏灵动岛，无手部操作满 10 秒自动暂停解锁倒计时；关闭自律模式时下级配置项平滑折叠。
- **「赦B模式」与 1:1 跟手圆形表盘**：无独立开关，起止时间相同即关闭，支持跨午夜时间段且仅在时段内豁免 B 站；采用 1:1 实时跟手 24 小时双环 / 60 分钟圆形表盘选时，调用系统 `USAGE_TOUCH` 线性马达预置波形（设置小时为强触感 `EFFECT_HEAVY_CLICK`，设置分钟为轻触感 `EFFECT_TICK`）。
- **绿 / 灰双态指示灯**：
  - **绿点**：正在目标视频流中，**持续计时 + 统计条数**。
  - **灰点**：停留在已监控 App 的非目标页面（如信息流、主页、评论区、个人空间、收藏夹列表等），**仅计时不计数**，离开应用 1.5 秒或熄屏后自动隐藏。
- **各平台独立计时与屏幕使用时间看板**：4 个平台各自拥有独立计时器与悬浮清零基线，到达本地时间 `00:00` 自动跨天归档；内置 SQLite（`usage_stats.db`），支持切换**每日 / 每周（柱状图 + 日均） / 每月（逐日柱状图 + 日均）**视图；支持深/浅色双主题与智能折叠权限卡片。
- **严谨防误触 / 防重复计数**：支持高水位线前向翻页与已看视频指纹去重（往上回看、重刷看过的视频、滑动评论区均不重复涨数）。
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
1. 前往 [Releases](https://github.com/huangty1/ShortVideoCounter/releases) 下载最新 `ShortVideoCounter-v1.6.0.apk` 并安装。
2. 打开「**止滑**」，按首页「权限设置」卡片依次开启权限：
   - **无障碍**（必需）：用于识别当前页面、视频切换与背词页状态。
   - **悬浮窗**（推荐）：用于在状态栏挖孔区显示顶层灵动岛。
   - **后台保活**（建议）：忽略电池优化，避免系统在刷视频期间挂起后台服务。

### HyperOS / MIUI 14+（Android 13–16）“受限设置”解锁说明
如果系统限制侧载 APK 开启无障碍服务，请按以下步骤操作：
1. 打开手机 **设置 → 应用设置 → 应用管理 → 止滑**；
2. 点击右上角 `⋮` → 选择 **允许受限设置**（通过锁屏验证）；
3. 返回应用内即可正常开启「无障碍」；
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
│   └── StatsRepository.kt                # 今日状态缓存、独立悬浮基线、00:00 跨天与 0.1s 格式化
├── detector/
│   ├── WindowSnapshot.kt                 # 无障碍界面快照与检测结果模型
│   ├── AccessibilityNodeExtractor.kt     # 后台节点树遍历（短视频与不背单词界面特征提取）
│   ├── ShortVideoDetector.kt             # 分平台规则检测器
│   └── VideoCountTracker.kt              # 高水位线 / 指纹去重 / 连续计时状态机（纯 Kotlin）
├── lock/
│   ├── AppLockController.kt              # 自律时长阈值、播完锁定、10s 无动作暂停、赦B时段判定
│   ├── BuBeiStudyDetector.kt             # 不背单词真实背词 / 拼写界面识别器
│   └── LockRepository.kt                 # 自律配置与锁定进度持久化
├── overlay/
│   ├── FloatingOverlayManager.kt         # 顶栏灵动岛生命周期、挖孔几何适配、展开与长按清零
│   ├── FloatingPillLayout.kt             # 纯黑灵动岛背景、轮廓描边与长按进度裁剪绘制
│   └── LockOverlayManager.kt             # 防刷全屏锁定遮罩浮窗管理
├── service/
│   └── ShortVideoAccessibilityService.kt # 无障碍服务入口、后台解析线程池与计时/防抖循环
└── ui/
    ├── MainActivity.kt                   # 屏幕使用时间看板、自律模式、折叠权限与平台开关
    ├── UsageBarChartView.kt              # 自定义柱状图视图
    ├── RadialClockView.kt                # 1:1 实时跟手圆形表盘（24h 双环 / 60m + 线性马达触感）
    ├── SmoothTimePickerDialog.kt         # 圆形表盘选时弹窗
    ├── SegmentedControlView.kt           # 分段切换控件
    ├── RoundedProgressBarView.kt         # 圆角进度条
    ├── HoldToResetButton.kt              # 长按进度确认按钮
    └── UiMotion.kt                       # 缓动曲线、按压缩放与降噪动画辅助
```

---

## 编译与测试

### 前置环境
- JDK 17 或 JDK 21
- Android SDK Platform 35 与 Build-Tools 35.0.0

### 构建命令
在项目根目录运行（Windows 下如项目路径包含中文，建议通过纯英文目录或 Junction 运行 Gradle，以免 JUnit TestWorker 类加载受影响）：

```bash
# 运行全部单元测试（共 42 条）并构建 Debug APK
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

单元测试位于 `app/src/test/java/com/shortvideo/counter/`：
- `UsageStatsAggregatorTest.kt`（3 条）：验证日 / 周 / 月区间计算与平均值聚合
- `ShortVideoDetectorTest.kt`（10 条）：验证抖音、B站、YouTube、X 的正反场景与排除规则
- `VideoCountTrackerTest.kt`（20 条）：基于真实设备抓包轨迹验证高水位线、去重、广告后首条视频、连续计时与 00:00 跨天重置
- `AppLockControllerTest.kt`（7 条）：验证时长锁定、播完锁定晋升、背词解锁、10 秒无操作暂停与赦B时段（含相同时间关闭）
- `BuBeiStudyDetectorTest.kt`（2 条）：验证不背单词背词与拼写界面识别规则

---

## 隐私声明

本应用 **不请求任何网络权限（无 `android.permission.INTERNET`）**，所有无障碍事件解析均在本地内存即时完成且不落盘界面文本，所有使用时长与条数统计仅保存在设备本地私有目录中，不会收集、上传或分享任何个人数据。

## License

基于 [MIT License](LICENSE) 开源。
