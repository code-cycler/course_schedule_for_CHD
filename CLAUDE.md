# CLAUDE.md（项目级 · course_schedule_for_CHD）

> 给 Claude Code 和「未来的自己」：快速上手 + 避坑。只记本项目特有的，通用规则见全局 `~/.claude/CLAUDE.md`。

## 这是什么

长安大学（CHD）课表 Android App。把教务系统（`bkjw.chd.edu.cn`，beangle 框架）的课表搬到手机、可离线查看。核心做法：用 WebView 登录。首页与课表页由 `EamsPageFetcher` 代取，原样交给网页控件，不注入任何脚本。页面自己生成课表数据后，用只读脚本读出来再解析。旧做法「注入自写 JS 环境模拟」已下线，见 [ADR-0017](docs/adr/0017-course-table-direct-read.md)。

另带签到辅助（针对畅课）：只做雷达签到的自动签到。二维码与数字码不做，检出后只提醒用户去畅课自行签到。

技术栈：Kotlin · Jetpack Compose · Material 3 · Room · Koin · OkHttp · Navigation Compose · DataStore。

## 构建

```bash
./gradlew assembleDebug        # Debug APK
./gradlew assembleRelease      # Release APK（混淆+资源压缩）
./gradlew test                 # 单元测试
./gradlew connectedAndroidTest # 仪器测试（需连真机/模拟器）
```

- JDK 17 · AGP 9.2.1 · Kotlin 2.2.10 · Compose BOM 2024.09.00
- compileSdk/targetSdk 36 · minSdk 28（Android 9+）
- **只打 arm64-v8a**（其它架构被 packaging 排除）
- APK 自动命名：`课程表_CHD_v{versionName}_{buildType}_{yyyyMMdd}_{HHmmss}.apk`
- **版本号真相**：以 git tag 为准（当前 `v2.7`）。`app/build.gradle.kts` 的 `versionName` 必须与最新 tag 对齐；`scripts/verify_apk.sh` 第四查会核对，不一致或取不到标记都报错。`versionCode` 暂未随发布递增。

## 架构速览（详见 [docs/DESIGN.md](docs/DESIGN.md)）

```
ui/        Compose 屏幕 + ViewModel(StateFlow)。启动直接进 Schedule，"同步"按钮进 Login
domain/    纯模型(Course/Campus/...) + ICourseRepository 等接口
data/      remote(EamsClient/CasApi/EamsApi/CookieManager/ScheduleHtmlParser)
           local(database: Room / preferences: DataStore / security: 凭据存储 / trace: 留痕)
           repository/CourseRepositoryImpl(整合)
service/   日历同步、签到(轮询 / 自动签到 / 失效提醒 / 自动重连)、定位
di/        Koin: networkModule / databaseModule / appModule
util/      TimeUtils / JsonUtils / Constants / WebViewLogger / AppLogger ...
```

登录数据流：`WebViewScreen`（状态机 CAS_LOGIN→…→DONE）→ `EamsPageFetcher` 代取首页与课表页、原样交给网页控件（不注入）→ `CourseTableReader` 等页面自己生成课表数据，用只读脚本读出 JSON → `ScheduleHtmlParser.parseTableObject` 解析学生课表 → 刷新课表入口页的培养层次与班级课表编号 → 隔 1.5 秒接口取班级课表、`ScheduleHtmlParser.parse` 解析、`AdjacentNodeMerger` 归并相邻单节 → `CourseMerger` 合并标来源后 Room 入库 → `parseCurrentWeek` 从首页 HTML 得学期与周 → Schedule 展示。读不到学生课表时重载课表页一次，再读不到就中止，不覆盖本地课表；班级课表取不到时保留本地原有班级来源记录并给轻提示。后台同步与取其它学期走接口取两张表。

## ⚠ 改代码前必知的坑

1. **周次位图是周次判断的真值来源**。`Course.remark` 里存 `weeksBitmap:0101…`（53 位）。**bitmap[0] = 第 0 周（预备周），位图下标即周次**。`Course.isWeekInRange/hasTimeConflict/getWeeksDisplayText` 都从它提取；改 `ScheduleHtmlParser.parseWeeksBitmap` 和 `Course` 的周次逻辑前，务必先看 `docs/DESIGN.md` §6 的「位图偏移」。
2. **主登录只走 WebView，过期后的后台恢复走静默重登**。`AppNavigation` 的 Login 路由直接渲染 `WebViewScreen`；别重新引入表单登录分支。登录态过期后，仓库层的取数入口交给 `SilentReloginCoordinator`：用系统密钥库里加密保存的密码经 `CasLoginFlow` 重登，成功后回写登录态、访问一次课表入口页，再把原请求重发一次。要验证码就挂起，转网页登录。仓库层早先那个没人调用的登录方法已删。登录态存储按域名隔离，别改回跨域共享（否则统一认证的通行凭据会随教务请求明文发出）。见 `docs/adr/0016-silent-relogin-launch.md`。
3. **网络全是 OkHttp**（`EamsClient` 封装，绑 `CookieManager` 作 CookieJar）。没有 Retrofit——别找 Retrofit 接口（曾经有 `EamsService` 空壳和 Retrofit 依赖，已删除）。
4. **两套版本号**：发布版（git tag `v2.x`）≠ 代码注释里的内部迭代号 `[v97]`。后者只追踪开发改动。
5. **compose 依赖必须与 BOM 同代，否则编译/打包劈叉直接崩**（v133 真机实例）。`activityCompose` 曾升到 1.12.3，它经 activity→navigationevent→ui:1.9.2 把**运行期** compose 家族整体拖到 1.9.2（atomic group 对齐），而**编译期**仍按 BOM 2024.09.00 解析 1.7.0——Kotlin 按 1.7 ABI 编译调用点、APK 却打包 1.9.2 的类，FlowRow 签名在 1.9 加了 `Alignment$Vertical` 参数 → 真机 `NoSuchMethodError` 崩溃（位置编辑页教室 tag 区，且 clean 构建也 100% 复现）。**改 `libs.versions.toml` 任何 compose 相关版本后**：跑 `./gradlew :app:dependencyInsight --dependency androidx.compose.foundation:foundation-layout --configuration debugRuntimeClasspath` 确认与 compileClasspath 一致，再 `bash scripts/verify_apk.sh` 过六查后才装机。另：本项目多次出现 Gradle daemon 输入快照过期（源码改了 compileDebugKotlin 仍 UP-TO-DATE、增量产出残包），**装机用 `./gradlew --stop && ./gradlew clean assembleDebug`，装机前必跑 `scripts/verify_apk.sh`**。
6. **前台服务类型配额（Android 15+ / targetSdk 35+）：`dataSync` 有 6h/24h 上限**。配额触顶 → 系统杀服务 → `START_STICKY` 自动重启 → `startForeground(dataSync)` 抛 `ForegroundServiceStartNotAllowedException`，未捕获 = 进程崩 + 崩溃循环（10-30/11-01 两份崩溃报告实录，深夜「窗外待命」空转最烧配额）。对策（ADR-0011，v149）：API 34+ 用 `specialUse` 类型 + `startForeground` 包容错 + `START_NOT_STICKY` + 覆写 `onTimeout`。**新增前台服务先想类型配额**；另 OkHttp `toRequestBody()` 裸发不带 Content-Type，POST/PUT JSON 必须显式 `toRequestBody("application/json".toMediaType())`（v149 真机 500 教训）。
7. **课程记录带来源，取课要走带视图口径的函数**（[ADR-0018](docs/adr/0018-dual-timetable-merge.md)，`[v185]` 至 `[v199]`）。数据库版本已升至 6，课程表新增 `source` 列（`student`/`class`/`both`）。`ICourseRepository.getLocalSchedule` 返回合并视图口径（已过滤「不上」指纹），日历同步、冲突检测、课表统计与签到辅助教室并集都经它走；差异比较、「班级课表取不到时本地顶上」和全量备份导出必须用不过滤的 `getAllLocalCourses`。另班级课表接口可能把连续两节拆成两个单节块，合并前由纯函数 `AdjacentNodeMerger` 归并，不动 `ScheduleHtmlParser` 与周次位图。

## ⚠ 荣耀真机坑速查（SER-AN00 / MagicOS，连真机前先看）

1. **重装/更新 APK 后 NLS 不自动重绑**：装机/更新后系统不给 `CheckInNotificationListener` 建绑定（`onNotificationPosted` 完全不触发），即使它在授权列表里。恢复 = 重启手机，或在「通知使用权」里关掉再重开本应用；**adb 快速恢复（2026-11-03 实证）**：`adb shell cmd notification disallow_listener <pkg>/<cls>` 再 `allow_listener <pkg>/<cls>`（异步生效，等 2–5s），免重启免手动。验证 = `adb shell dumpsys notification | grep CheckInNotificationListener`，看它在不在 "Live notification listeners"。轮询通道不受影响。
2. **新建 HIGH 渠道被自动降级**：MagicOS 把新渠道 importance 从 4 降到 3（mOriginalImp=4→mImportance=3），full-screen intent 静默失效。应用层对策已内建（importance 检测 + 回退横幅 + 渠道设置深链，[v143]）。核查 = `adb shell dumpsys notification | grep -A3 fullscreen`。新通知族**优先挂老渠道**（[v151] RemoteInput 通知即挂 checkin_assist_alert_channel）。
3. **requestRebind() 程序化重绑无效**：调用成功但不触发系统重绑（2026-10-14 实证），只能引导用户手动或 adb（见坑 1）。代码保留无害。
4. **BOOT_COMPLETED 被荣耀 BootProxy 扣留**：需用户开「自启动」权限后才放行（"don't meet cpuload" 日志可见）。
5. **增量构建残包装不上**：非 clean 构建偶发 `INSTALL_PARSE_FAILED`（残包无 manifest/缺 dex）——必须 `--stop && clean assembleDebug` + `verify_apk.sh`（见上节坑 5）。
6. **uiautomator dump 对 Compose 树不稳**：偶发元素 bounds 只有 6px 高（假坐标）、dump 时机漂移漏元素——对策 = 重新 dump 再定位，别信单次 dump 的可疑坐标。
7. **OSM 瓦片源真机 100% 丢包**（tile.openstreetmap.org 超时）——本项目地图一律用高德栅格瓦片直配（免 Key，见 ADR-0009 修订）。
## 文档导航

| 文档 | 内容 |
|------|------|
| [README.md](README.md) | 是什么 / 怎么用（用户向） |
| [docs/DESIGN.md](docs/DESIGN.md) | 设计备忘：愿景 / 架构 / 决策理由 / 坑（改代码先看这个） |
| [docs/OPEN-DECISIONS.md](docs/OPEN-DECISIONS.md) | 未决问题与历史遗留（含 revisit 触发条件） |
| [docs/eams-urls.txt](docs/eams-urls.txt) | 教务系统关键 URL（亦见 `util/Constants.kt`） |

## 工作约定

- **中文回复**（继承全局）。
- 改动若触及 `OPEN-DECISIONS.md` 列出的历史遗留，先看该条的「Trigger」是否满足，不满足就继续 defer、只在文档里如实记录现状。
- 内部迭代号 `[vXX]` 注释风格保留——它是改动追踪的辅助线索，但**不等于发布版本**。
- 文件版本命名、废弃目录等规则沿用全局 `~/.claude/CLAUDE.md`。
