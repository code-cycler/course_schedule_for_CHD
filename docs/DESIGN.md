# 设计备忘（DESIGN.md）

> 本项目的「构想文档」。定位是**回顾性设计文档**（项目已实现完整），不是从零的产品 PRD。
> 给「半年后的自己」看：为什么这么做、系统怎么搭、踩过什么坑。技术细节为主，不官僚。
> 配套阅读：[README.md](../README.md)（是什么 / 怎么用）、[OPEN-DECISIONS.md](./OPEN-DECISIONS.md)（未决问题）、[CLAUDE.md](../CLAUDE.md)（AI 改代码须知）。

---

## 1. 这是什么 & 为什么做

**一句话**：一个把长安大学（CHD）教务系统课表「搬」到手机上、并能离线查看的 Android App。

**要解决的问题**：
- 教务系统（`bkjw.chd.edu.cn`，beangle 框架）的课表页**重度依赖 JavaScript 动态渲染**，安卓系统 WebView 直接打开会白屏（外部 JS 资源加载不全）。〔2026-12-21 修订注：括号里的原因后来查清是误诊，不是「外部 JS 资源加载不全」。真因见 §2 表的修订注与 [ADR-0017](./adr/0017-course-table-direct-read.md) 的修订。〕
- 课表数据不在原始 HTML 里，而是由页面里的 JS（`table0.activities`、`TaskActivity`）运行后才生成。
- 登录要走学校 CAS 单点登录（`ids.chd.edu.cn`），还要处理 Cookie。

**不做什么（非目标）**：
- 不做账号密码的纯接口登录——CAS 有验证码/风控，纯接口不稳定，**实际登录只走 WebView**（让用户在 WebView 里登录，App 偷取渲染后的 HTML）。〔2026-12-18 修订：静默重登已启动，见 [ADR-0016](./adr/0016-silent-relogin-launch.md)。主登录仍走 WebView；登录态过期后的后台恢复改走纯接口。实现落地时改写本条。〕〔2026-12-21 落实：静默重登已实现并真机验证。主登录仍只走 WebView；登录态过期后的后台恢复走纯接口，细节见 ADR-0016 与 `harness/design/mychu-lessons/L1-contract-mychu-lessons.md` §2.1。仓库层的纯接口登录方法已删（F042）。「实现落地时改写本条」到此落实〕
- 不做实时教务（选课、查成绩）——只做课表展示。
- 不做跨校通用——校区时间表只内置了「渭水 / 本部」两个。

---

## 2. 核心难点（为什么不能简单抓接口）

| 难点 | 具体表现 |
|------|---------|
| JS 依赖重 | 页面依赖 jQuery、beangle(`bg`)、underscore(`_`) 等库 |
| 动态渲染 | 课表数据靠 JS 运行后注入 `table0.activities`，原始 HTML 里没有 |
| WebView 加载不全 | 系统 WebView 无法正确加载教务系统的外部 JS 资源 → 白屏〔2026-12-21 修订注：原因已查清，系统网页控件能正常加载外部脚本。真因是网页控件给应用发起的请求自动带一个 X-Requested-With 请求头（自报身份的一行标记）。教务服务器见到它就只给页面主体、省掉 `<head>`，脚本库的引用全在 `<head>` 里。对策是这两个页面由应用自己取回、原样交给网页控件，见 ADR-0017 修订〕 |
| CAS 单点登录 | 要在 `ids.chd.edu.cn` 登录，再把会话带到 `bkjw.chd.edu.cn`，Cookie 跨域 |
| 课表编码诡异 | 时间用「53 位周数位图」表示，还有 +1 偏移（见 §6 的坑） |

---

## 3. 整体方案（一图流）

**核心思路：既然 WebView 能登录，那就让 WebView 把课表「渲染出来」，再把渲染后的 HTML 抠出来自己解析。** 外部 JS 加载不全？那就在 HTML 里**注入自己写的 JS 环境模拟**（假 jQuery / beangle / underscore），骗过页面让它正常渲染。〔2026-12-21 修订注：本段核心思路已作废。现在不注入模拟环境，改为直接读教务页面自己生成的课表数据对象，见 [ADR-0017](./adr/0017-course-table-direct-read.md)。下图与原注保留作历史记录，现状见图后的修订注。〕

```
用户在 WebView 登录 CAS
        │
        ▼  (onPageFinished 状态机驱动)
┌─────────────────────────────────────────────┐
│ CAS_LOGIN → EAMS_HOME → EXTRACT_HOME_HTML  │
│          → COURSE_TABLE → DONE             │
└─────────────────────────────────────────────┘
        │
        │  shouldInterceptRequest 拦截 home.action / courseTableForStd 的 HTML
        │  └─ ScriptInjector 注入 jQuery/bg/_/CourseTable/TaskActivity 模拟脚本
        ▼
  页面正常 JS 渲染（table0.activities 被填充）
        │
        │  waitForPageReady 轮询检测 table0.activities 就绪
        │  evaluateJavascript 抠出 document.documentElement.outerHTML
        ▼
  onCasLoginSuccess(courseTableHtml, homePageHtml)
        │
        ├─ ScheduleHtmlParser.parse(课表HTML) → List<CourseEntity> → Room 入库
        └─ parseCurrentWeek(首页HTML) → (学期, 当前周) → 反推学期开始日期 → DataStore
        ▼
  导航到 ScheduleScreen，离线展示
```

〔2026-12-21 修订注：现状流程如下。`WebViewScreen` 的步骤名没变，只多一步「正在读课表」（READING_TABLE），做法全换了。〕

```
用户在 WebView 登录 CAS
        │
        ▼
CAS_LOGIN → EAMS_HOME → EXTRACT_HOME_HTML
        │  首页与课表页由 EamsPageFetcher 代取，源码原样交给 WebView，不注入
        │  跳转来的第一次首页加载拦不到，仍「1.5 秒后重载一次」
        ▼
  等教学周信息出现，用只读脚本读出首页 HTML
        │
        ▼
COURSE_TABLE → READING_TABLE
        │  等页面自己生成课表数据（最多 9.5 秒），用只读脚本读出 JSON
        │  读不到就重载课表页一次，再读不到就中止，不覆盖本地课表
        ▼
  onCasLoginSuccess(课表数据 JSON, 首页 HTML)
        │
        ├─ parseCurrentWeek(首页HTML) → (学期, 当前周) → 反推学期开始日期 → DataStore
        └─ ScheduleHtmlParser.parseTableObject(课表 JSON) → List<CourseEntity> → Room 入库
        ▼
  导航到 ScheduleScreen，离线展示
```

〔后台同步与取其它学期不经过登录页：走接口取课表页源码，由 `parse` 解析页面脚本文本。〕

〔2026-12-28 补充（双课表、侧边栏精简与首次引导，[ADR-0018](./adr/0018-dual-timetable-merge.md)）：课程表版本 5 升 6，新增来源字段（`student` / `class` / `both`）。四条取数链路改为先取学生课表、隔 1.5 秒再取班级课表（编号从课表入口页脚本读取，请求头不另设），经 `AdjacentNodeMerger` 归并班级课表中拆开的相邻单节后，由 `CourseMerger` 取并集并标来源入库；「不上」按七字段指纹存偏好并在合并视图过滤；侧边栏瘦身为五项目录（课表设置、提醒与日历、签到辅助、上手引导、数据），前三项与上手引导均改为独立路由。〕

---

## 4. 架构蓝图

### 4.1 分层（标准 clean architecture 三层 + DI）

```
ui/            ← Compose 屏幕 + ViewModel（状态用 StateFlow）
  screens/login/    WebViewScreen（登录入口）、LoginViewModel、LoginUiState
  screens/schedule/ ScheduleScreen、ScheduleViewModel、ScheduleUiState
  components/       ScheduleGrid、CourseCard、WeekSelector
  navigation/       AppNavigation（起始目的地=Schedule）、Screen
domain/        ← 纯领域模型与接口（无 Android 依赖）
  model/      Course、Campus、CourseType、DayOfWeek、Semester
  repository/ ICourseRepository（接口）
data/          ← 实现
  remote/     EamsClient(OkHttp封装)、CasApi、EamsApi、CookieManager、ScheduleHtmlParser、ScriptInjector(在util)
  local/      database(Room: AppDatabase/CourseDao/CourseEntity)、preferences(DataStore: UserPreferences)
  repository/ CourseRepositoryImpl（整合网络+解析+存储）
di/            ← Koin 模块：networkModule / databaseModule / appModule
util/          ← ScriptInjector、TimeUtils、JsonUtils、WebViewLogger、Constants、NetworkUtils、JsCompatibilityPolyfill
```

〔2026-12-21 修订注：图中 `ScriptInjector` 已删，`util/` 一行里的 `JsCompatibilityPolyfill` 也已删（两份共 2,648 行）。代取页面在 `ui/screens/login/EamsPageFetcher.kt`，只读脚本在 `ui/screens/login/CourseTableReader.kt`。图里没有的三个目录是后来加的：`service/`（日历同步、签到、定位）、`data/local/security`（凭据存储、登录态回写）、`data/local/trace`（留痕）。〕

### 4.2 登录状态机（在 `WebViewScreen.kt`）

```
CAS_LOGIN        加载 CAS 登录页，等用户登录
  │ 登录成功，跳到 eams 首页（首次重定向需 1.5s 后重载，避开"请不要过快点击"）
  ▼
EAMS_HOME        首页加载完成（shouldInterceptRequest 已注入脚本）
  ▼
EXTRACT_HOME_HTML 动态轮询"本周为…教学周"渲染完成 → 抠首页 HTML
  ▼
COURSE_TABLE     加载课表页 → 注入脚本 → waitForPageReady 等 table0.activities 就绪 → 抠课表 HTML
  ▼
DONE             回调 onCasLoginSuccess(课表HTML, 首页HTML)
```

**关键**：`shouldInterceptRequest` 拿到 HTML 后，用 `java.net.URL.openConnection()` 带 WebView 的 Cookie 重新抓一份原始 HTML，注入脚本后再作为响应返回给 WebView。CAS 登录页（`ids.chd.edu.cn`）不拦截。

〔2026-12-21 修订注：本节两处「注入脚本」已下线。首页与课表页仍经过 `shouldInterceptRequest`，但只做一件事：由 `EamsPageFetcher` 代取源码后原样放行，不改一个字。真机实测完全不拦截时读不到教学周，所以拦截层留着。课表页不再「抠 HTML」，改为只读脚本读出课表数据对象，状态机多一步 READING_TABLE（正在读，见 §3 图后的修订注）。统一认证登录页不拦，这一点没变。〕

### 4.3 课表解析（`ScheduleHtmlParser.kt`）

三条解析路径，按优先级 fallback：
1. **TaskActivity JS 数据**（主）：正则切 `var teachers[…]…var courseName="…"…new TaskActivity(…)` 块，提取教师/教室/53 位周位图/`index=day*unitCount+node`。
2. **`td.infoTitle` 单元格**（备）：JS 渲染后的表格单元格 `title` 属性。
3. **`table0.activities` JSON**（备）：`parseActivitiesJson`。

〔2026-12-21 修订注：三条路径只剩第 1 条，它解析的是课表页源码里的页面脚本文本，供后台同步与取其它学期的接口链路用。第 2 条「渲染后单元格」与第 3 条已删。登录页直读另走新入口 `parseTableObject`，输入是只读脚本读出的 JSON。两个入口共用下面的合并与去重。〕

解析后做三步加工：
- **连续节次合并**：同一课同一星期相邻节次合成一张卡。
- **单双周识别**（`determineWeekType`）：活跃周全奇→单周，全偶→双周，否则每周。
- **多教学班合并**（`mergeSamePositionCourses`）：同名同位置多条记录（多教学班）合并活跃周与教室。

### 4.4 数据模型

| 存储 | 内容 |
|------|------|
| **Room**（`courses` 表，`CourseEntity`） | 课表行：name/teacher/location/dayOfWeek(1-7)/startWeek-endWeek/startNode-endNode/courseType/credit/remark/semester。`remark` 里塞 `weeksBitmap:0101…`（53 位） |
| **DataStore**（`UserPreferences`） | 登录态/学号/姓名/**当前学期**/**校区**/**当前教学周**/**学期开始日期**/上次解析周次/**冲突缓存**(JSON)/**水课列表**(JSON,按学期) |

`Course`（domain）↔ `CourseEntity`（data）双向转换。`remark` 里的位图是周次判断的**真值来源**——`Course.isWeekInRange()`、`hasTimeConflict()`、`getWeeksDisplayText()` 都从它提取，没有位图才回退到 `startWeek..endWeek` 范围。

---

## 5. 关键设计决策与理由

> 这节是「代码和 git log 不会告诉你的」部分。改这些地方前先看这里。

### 5.1 为什么用 WebView + 脚本注入，而不是纯接口抓课表？
CAS 有验证码/风控，纯接口登录极不稳定。**让用户在 WebView 里手动登录最可靠**，登录后 WebView 已经是「已登录 + 已渲染」的状态，直接抠 HTML 即可。外部 JS 加载不全就**自己写一套假环境**（`ScriptInjector`：jQuery + beangle(bg) + underscore(_) + CourseTable + TaskActivity）注入进去骗页面渲染。这是个 hack，但有效。〔2026-12-21 修订注：「脚本注入」已下线，登录让用户在 WebView 里手动做这一条不变。课表不再靠假环境渲染：首页与课表页由应用代取后原样交给网页控件，页面靠教务自带的脚本渲染，再用只读脚本读出课表数据对象。回头看的教训是当年把白屏误诊成「外部 JS 加载不全」，真因见 §2 表。见 [ADR-0017](./adr/0017-course-table-direct-read.md)。〕

### 5.2 网络层就是 OkHttp（`EamsClient`）
当初规划过用 Retrofit（曾有个 `EamsService` 接口），但实际网络全是 OkHttp 手写 `Request`（`CasApi` / `EamsApi`，经 `EamsClient` 统一封装并绑 `CookieManager`）。文档治理后 Retrofit 依赖与空壳 `EamsService` 已删除——网络层没有别的抽象，改网络请求直接看 `data/remote/api/` 和 `client/EamsClient.kt`。

### 5.3 为什么周次信息塞在 `remark` 字段里当位图，不展开成行？
教务系统原始数据就是 53 位周位图（`000000001111111111000…`，每位代表一周）。展开成多行会丢掉「单双周 / 非连续周」的精确信息。**保留位图**才能精确判断「第 X 周是否有这门课」「两门课周次是否真的重叠」。代价是 `Course` 的多个方法都要从 `remark` 里正则抽数据——略丑但正确。

### 5.4 为什么冲突要预计算缓存（v74）？
课表切换周次时，若每次实时两两比对所有课程算冲突，周次滑动会卡。**导入课表时一次性预计算 1~maxWeek 每周的冲突课程 ID**，存进 DataStore（JSON），切周只读缓存。代价：导入时多花一点时间；缓存不完整（换学期/改课表）会自动重算。

### 5.5 为什么有两套版本号？
- **发布版本**：`v1.0 / v2.0 / v2.1 / v2.2`（git tag，面向用户）。当前 `v2.1` 与 `v2.2` 指向同一 commit。
- **内部迭代号**：代码注释里的 `[v25]…[v97]`，是开发过程中每次小改动的递增编号，**不是发布版本**。

`build.gradle` 的 `versionName` 曾长期停在 `1.0`（已修正为 `2.2`）。两套号并存容易混，详见 [OPEN-DECISIONS](./OPEN-DECISIONS.md#内部迭代版本号-vxx--与发布版本号两套并存要不要统一)。

〔2026-12-21 修订注：上面两处版本号已过时。现已发到 `v2.5.1`，`versionName` 同步改成 `2.5.1`（构建层 S4）。装机前检查第四查会核对安装包版本与最新标记，不一致或取不到标记都报错。〕

### 5.6 为什么水课 / 冲突缓存 / 校区存 DataStore，不进 Room？
这些都是「少量、低频、键值型」的用户偏好/派生数据，不是课程实体。Room 适合结构化课程行；DataStore 适合这种零碎状态。水课和冲突缓存用**手写 JSON** 序列化（`UserPreferences` 里自己拼/解 JSON，没用 Gson）——够用就行。

---

## 6. 已知坑与历史遗留

> 这些都是「看着别扭但有原因 / 暂不动」的。完整清单与 revisit 触发条件见 [OPEN-DECISIONS.md](./OPEN-DECISIONS.md)。

- **位图偏移（v96 反复修正过）**：学校系统位图 **bitmap[0] = 第 0 周（预备周）**，不是第 1 周。所以解析时 `week = index + 1` 后还要 `-1` 修正；`Course.isWeekInRange()` 直接用 `bitmap[week]`（因为 bitmap 下标即周次）。改这块务必看 `ScheduleHtmlParser.parseWeeksBitmap` 和 `Course.isWeekInRange` 的注释。
- **`unitCount` = 11，但 `CourseTable` 默认 77**：学校每天 11 节课，解析固定用 11；`ScriptInjector` 里 `CourseTable` 构造的 `unitCounts || 77` 是占位，实际靠 `window.unitCount = 11`。〔2026-12-21 修订注：`ScriptInjector` 已删，`unitCounts || 77` 的占位随之消失。现在每天节数从读出的数据对象取：页面声明是 11，或总格数除以 7 等于 11，才认；否则判页面结构变了（`ScheduleHtmlParser.resolveUnitCount`）〕
- **默认学期硬编码 `2024-2025-1`**（已解决 2026-07）：原散落在 `AppNavigation` / `LoginViewModel`，启动时 NavHost startDestination 带路径参数首次组合绑不上，fallback 到此硬编码 → 进错学期。现 `AppNavigation` 用无参 `schedule_root` 跳板读 DataStore 真实学期后 navigate 规避；`LoginViewModel.onCasLoginSuccess` 先解析真实学期再入库。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)。
- **`getStudentId` URL**：必须 GET `courseTableForStd.action`（不带感叹号）；误用 `!courseTable.action` 会 500（该 action 须 POST）。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「getStudentId 坑」。
- **POST `!courseTable.action` 须带 `setting.kind=std`**：beangle 的 resource type，缺则 500 `Resource type:null`。`getCourseTableHtml` formBuilder 必须加此字段。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「setting.kind 坑」。
- **NavHost startDestination 带路径参数首次组合绑不上**：`schedule/{semester}` 的 `{semester}` 在 startDestination 首次组合时 `getString` 返回 null（正常 navigate 不复现）。用无参 `schedule_root` 跳板规避。切换学期导航勿用 `launchSingleTop`（会复用 entry、ViewModel 不重建），改 `popUpTo(route){inclusive=true}` 强制新建 entry。
- **OkHttp cookie 内存态重启丢失**（v113 修）：`CookieManager.cookieStore` 纯内存，App 重启即丢；WebView cookie 持久化但登录时未 `flush()` 写盘。重启后"获取其他学期"走 OkHttp 报"登录已过期"（同步走 WebView 不受影响）。处置：`syncFromWebView` 内 `flush()` 写盘 + ScheduleRoot 跳板启动时同步 + `fetchSpecifiedSemester` 前兜底同步。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「cookie 持久化坑」。
- **非当前学期表头日期错**（v113 修）：`semesterStartDate` 全局单值只存当前学期的，`fetchSpecifiedSemester` 不存指定学期开始日期，非当前学期表头用当前学期的算 → 全错。处置：`fetchSpecifiedSemester` 不再 `saveCurrentSemester`；`ScheduleViewModel` 判断 `semester == currentSemester`，非当前学期 `weekStartDate=null`（表头只显示周几）+ `actualCurrentWeek=null`。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「非当前学期表头日期坑」。
- **i18n 不完整**：`values-en/strings.xml` 缺水课等字符串，英文环境下回退中文；实际界面以中文为主。
- **本地日历在 Google 日历 app 不可见**（v119 修）：应用原写入自建本地日历（`ACCOUNT_TYPE_LOCAL`，账户 `course_schedule_chd`）。该类型日历不与服务器同步，**Google 日历 app（Pixel 等原生设备）不列出本地日历账户**——事件在 CalendarProvider 里存在但用户看不到（荣耀等国产系统日历会把本软件列为日历账户、显示其日历，故曾实机验证可行）。处置：v119 同步目标解析改为「用户指定日历 → Google 主日历（`com.google` + `isPrimary=1`）→ 回退自建本地日历」；设置加「同步目标日历」选择器（激活遗留的 `ReminderSettings.calendarId` 字段）；写入账户日历的事件带 `CUSTOM_APP_PACKAGE=包名` 标记，删除按标记过滤（绝不误删用户自己的日程），自建本地日历仍整清（兼容无标记的旧版本事件）。
- **多教室课程整卡丢失**（v120 修，2026-09-11 用户报告「周四人工智能课消失」）：教务系统一门课挂**多个教室**时，TaskActivity 的教室参数是逗号连接（`"*WM2303机房,*WM2301机房"`，与教师 ID `join(',')` 同风格）。原提取正则的教室分组 `[^",]*` 不允许逗号 → 主/备正则双双失配 → **教室和周数位图一起丢**，课程按默认周 1-16 入库且 remark 无 `weeksBitmap:`。再被 v90 合并逻辑放大：`mergeCourseGroup` 只从 remark 位图提周次，无位图记录贡献为空被静默丢弃，同位置另一条记录（第 13 周单周 \*WM3305）完全主导合并结果 → 周四这张卡只剩第 13 周。处置：教室分组放宽为 `[^"]*`；合并时无位图成员回退用 `startWeek..endWeek` 参与并集（与 `Course.isWeekInRange` 回退语义对齐）+ 过滤空教室；双正则仍失配时打 WARN 带原始 TaskActivity 片段。回归测试：`parse_taskActivity多教室逗号分隔_教室与位图不丢失`、`parse_合并时无位图记录回退周次范围_不被丢弃`。
- **分周切换线上/线下课程被并卡**（v121 修，2026-09-15 用户报告「心理健康教育识别错误」）：同一教学班在同一时间位置挂多条**周次不相交**的记录（线上 N 周线下 M 周逐周交替，或分周换教室）时，v90 的 `mergeSamePositionCourses` 按「课程名+星期+节次」分组后**无条件合并**：周次取并集拉平成连续区间、教室拼接 → 「哪周在哪上课」映射丢失（第 4 周线下 \*WM1403 的课，详情弹窗也显示「虚拟教室-同步学习平台,\*WM1403」拼接、周次「第3-18周」）。v90 的假设「同位置多记录 = 多教学班」没覆盖此场景。处置：合并前按「活跃周是否相交」聚类（`clusterByWeekOverlap`；活跃周优先 remark 位图、无位图回退 `startWeek..endWeek`，与 v120 回退语义对齐）——**相交照旧合并**（多教学班/v120 降级回退场景行为不变），**不相交各自独立成卡**、各带各的教室+位图；`parse()` 去重 key 加入教室防误吞。课表按周过滤显示（`isWeekInRange`），不相交两卡任何一周同槽最多显示一张，拆卡无重叠副作用；副作用为课程总数 19→21（心理课、计机周五 1-2 节各拆两卡）。已知限制（未修）：infoTitle 兜底路径的周次正则 `\d+-\d+` 吃不下空格分隔周列表（如 `3 5-8 10-11…`），仅 TaskActivity JS 解析整体失败时触发。回归测试：`parse_taskActivity分周切换线上线下_不合并各带教室位图`、`parse_taskActivity多班单双周_周次不相交拆分独立成卡`（v121 语义更新）。
- **Gradle daemon 落在 JDK 26 时 mockk 全挂**（v125 期发现）：系统只装 Oracle JDK 26，daemon 重启若被它拉起，mockk 的 Byte Buddy 1.14.6 不支持 Java 26（`Failed to transform class`）→ mock 不生效 → 单测 `UncaughtExceptionsBeforeTest` 成片挂。命令行构建前 `export JAVA_HOME` 指向 Gradle toolchain 缓存的 Temurin 17（路径见 TODO.md）。
- **Kotlin 成员初始化顺序 + Unconfined 协程 = NPE**（v125 期发现）：`init` 块里启动的协程在 `UnconfinedTestDispatcher` 下**同步立即执行**——若协程体引用的成员属性声明在 init 块**之后**，此刻尚未初始化（null）直接 NPE，且以「未捕获异常」形态炸掉整个测试类。规则：ViewModel 里被 init 调用的方法所需成员，声明必须前置于 init 块。
- **静默同步 diff 必须忽略 `Course.id`**（v125）：本地 `Course.id` 是 Room 自增、远端解析出的 id 恒为 0，diff 若用 data class 默认 `equals`（含 id）会把**所有课程**判成「全删+全增」。`ScheduleDiffCalculator` 用除 id 外的业务全字段拼 key 比对（含 remark 周位图）。

---

## 6¾. 课表体验优化 ux-perf-export（v122–v125，2026-09-13）

> 三需求一批交付：深色导出修复 + 主线程计算迁移 + UI 修缮/静默同步。三层设计与压测修订见 [harness/design/ux-perf-export/](../harness/design/ux-perf-export/)，两条 ADR：[0006](./adr/0006-export-fixed-color-scheme.md)、[0007](./adr/0007-silent-sync-confirm-before-save.md)。
>
> **迭代号说明**：设计期文档写的 [v121]–[v124]；实际发布时 [v120]（课程数据导出）与 [v121]（分周并卡修复）先占了号，且 A 批（导出修复）代码随 [v120] 一并入库——故代码注释实际顺延为 [v122]（导出修复，随 v120 提交）–[v125]（静默同步）。

- **导出固定配色（v122/ADR-0006）**：深色系统下导出图颜色异常的根因 = 导出网格根容器无背景（PNG 透明）+ 取色随 `MaterialTheme` 深浅变化。修复 = `ExportScheduleTheme`：仅导出链路用**固定深浅两套配色**（复用 `Theme.kt` 紫色系常量，不随 Material You）+ `Surface` 填底；分享图跨设备颜色稳定。
- **性能线程迁移（v123）**：瓶颈实测在主线程数据计算（`coursesByWeek` 全周索引 O(周数×课程数)、冲突预计算+DataStore JSON、PNG 压缩），非 UI 绘制。ViewModel/Repository **注入式 dispatcher**（Koin `named("default")/("io")`，单测传 `TestDispatcher`——硬编码 `Dispatchers.Default` 会因真实线程切换让 `advanceUntilIdle` 等不到恢复）；`PerfLog` tag 三场景打点；`Course` 标 `@Immutable`。**迁移纪律：先写行为锚单测（迁移前快照），迁移后不加修改必须仍绿。**
- **UI 修缮（v124）**：首载骨架屏（`ScheduleSkeleton`，仅首载显示切周不显示）；课表统计（`ScheduleStatsCalculator` 纯函数：学分按课名去重、学时同名多条累加、水课按名单交集；抽屉「课表统计」区）；网格打磨（卡片圆角 8dp、正文格线 alpha 弱化）；周切换 tween(260ms)；文案无障碍中文化（周几单字、课程卡 `semantics` 描述——原来读屏读不出课程）；周末折叠手动状态切周不重置（`weekendUserToggled` 标记）。
- **启动静默同步（v125/ADR-0007）**：ON_RESUME 触发 + 15 分钟节流（**每次尝试含失败都更新时间戳**，防失败后反复重试）+ 设置抽屉独立开关（默认开）。链路 = `fetchRemoteCoursesOnly` **只读拉取**（在用路径：`getRemoteSemesterOptions` 解析 remoteId → `getCourseTableHtml`，前置 `syncFromWebView` cookie 兜底；死代码 `fetchRemoteSchedule`/`getCourseTablePage` 不得作为实现基准——压测 Q1 抓过）→ diff → 有差异弹确认框（**明示全量替换语义**：「将替换本地全部课程（含手动添加/编辑的 N 门）」+ 删除条目打「本地独有」标——diff 无法区分教务删除与本地自建）→ 用户确认才走现有入库链路 + 刷新；取消/失败（cookie 过期/网络异常）完全静默。手动同步导航前自动重置静默状态（防过期 diff 二次覆盖）。**已知边界**：更新检测覆盖率取决于 CAS cookie 存活窗口，冷启动多为静默 no-op（OPEN-DECISIONS 有条目，revisit 触发 = 实测命中率极低）。

---

## 7½. 签到辅助（v114）

> 在课表 App 里新增「签到辅助」：收到畅课（TronClass，包名 `com.wisdomgarden.trpc`）签到通知 → 提醒用户 + 把系统虚拟定位临时切到预先标定的位置；最终签到仍由用户在畅课内手动完成。**不破解协议、不自动点击。**
>
> 设计决策见 [docs/adr/0001、0002、0003、0004](./adr/)，术语见根 [CONTEXT.md](../CONTEXT.md)。

**已实现**（两阶段）：
- **阶段一**：位置 CRUD（**采集设备当前真实 GPS**，坐标直接 WGS-84，无任何地图 SDK / Key / 坐标转换）+ 签到辅助设置页（权限状态引导、自动打开畅课开关、Mock 时长）+ Mock 定位前台服务（手动关闭 / 超时自动恢复）+ 设置页「模拟签到触发」按钮。
- **阶段二**：真实 `NotificationListenerService`（`CheckInNotificationListener`）监听畅课签到通知，命中后自动触发虚拟定位；「通知使用权」权限状态行引导授权。

**新增模块**：
```
domain/model/           CheckInLocation / CheckInAssistSettings
domain/repository/      ICheckInLocationRepository
data/local/database/    CheckInLocationDao + CheckInLocationEntity（AppDatabase v2，含 MIGRATION_1_2）
data/repository/        CheckInLocationRepositoryImpl
util/                   GeoConstants（MOCK_ACCURACY_METERS=10f）
service/location/       CurrentLocationPicker（系统 LocationManager，GPS+NETWORK 双源，10s 超时，WGS-84 直出）
service/mocklocation/   MockLocationController（addTestProvider/setTestProviderLocation/clear，反射兼容 API31–34+）
                        MockLocationService（前台服务 foregroundServiceType=location，通知带「停止」Action，超时自动恢复）
                        LocationSelection（触发时选位置规则：单条→课程匹配→记忆→手动）
service/checkin/        CheckInTriggerCoordinator（触发协调器：权限门禁→选位置→启动 Mock→可选开畅课，UI 与后台共用）
                        CheckInNotificationListener（NotificationListenerService，识别畅课签到通知并触发）
                        CheckInNotificationMatcher（包名+关键字识别，纯函数可测）
ui/screens/checkinassist/ CheckInAssistScreen / CheckInAssistViewModel / CheckInAssistUiState / LocationEditorSheet / PermissionStatusRow
```

**关键约定**：
- **位置采集用系统 GPS（免 Key / 免地图）**：`CurrentLocationPicker` 同时请求 `GPS_PROVIDER` + `NETWORK_PROVIDER`，谁先返回带精度的有效定位就用谁，10s 超时。坐标为 **WGS-84**，直接入库 / Mock，**无需任何坐标转换**。设计理由见 [ADR-0004](./adr/0004-collect-current-location.md)。
- **触发逻辑集中在 `CheckInTriggerCoordinator`**：UI「模拟触发」与后台通知监听共用同一套（权限门禁 → `LocationSelection` 选位置 → `MockLocationController.start` → 按设置可选打开畅课）。返回 `TriggerResult`（MockStarted / NoLocation / PermissionMissing / NeedsManualSelection），调用方映射到 UI 状态或引导通知。
- **签到通知识别**：`CheckInNotificationMatcher` 判定来源包名 `com.wisdomgarden.trpc` 且标题/正文含「签到/考勤/点名」；监听服务对 15s 内重复通知做防抖（避免同一通知更新重复触发），真正连续的新签到通知仍按设计重新触发。
- **后台无法弹 UI 的分支**（NeedManual / NoLocation / 权限缺失）：监听服务改发引导通知（点开进 App），由用户在「签到辅助」页手动处理。
- **通知监听服务取依赖**：`CheckInNotificationListener` 由系统创建（非 Koin），实现 `KoinComponent` 用 `by inject()` 取 `CheckInTriggerCoordinator`。
- **Mock 定位精度**当前全局固定 10m（`GeoConstants.MOCK_ACCURACY_METERS`）；采集到的真实精度存入 `accuracyRadiusMeters` 供参考展示（当前 Mock 仍用全局值，未按真实精度下发）。
- **位置关联**用课程名（`linkedCourseId = course.name`）和教室名（`linkedRoomName = course.location`），跨学期稳定。
- **addTestProvider 跨版本**：API 34+ 用 `(String, ProviderProperties)` 重载，旧 `(String, boolean×7, int, int)` 已从 SDK 36 移除——`MockLocationController` 用反射按运行时存在的重载调用。
- **前台服务类型**：targetSdk 36 下 Mock 服务必须 `foregroundServiceType="location"`（Manifest + `startForeground(..., FOREGROUND_SERVICE_TYPE_LOCATION)`）。
- **采集需主线程 Looper**：`CurrentLocationPicker` 用 `requestLocationUpdates(..., Looper.getMainLooper())`，避免在协程 IO 线程抛 "no Looper"。

**已知坑**：
- 模拟定位需用户在「开发者选项 → 选择模拟位置信息应用」中选本 App，否则 `addTestProvider` 抛 `SecurityException`——触发前由 `CheckInAssistScreen` 权限状态行引导跳转。
- **通知使用权需手动授权**：`NotificationListenerService` 不能运行时申请，必须用户在「设置 → 通知 → 通知使用权」中手动开启本应用；`CheckInAssistScreen` 用 `NotificationManagerCompat.getEnabledListenerPackages` 检测并引导跳转 `ACTION_NOTIFICATION_LISTENER_SETTINGS`。
- **荣耀/Honor NLS 装机不绑定**：真机实测（MagicOS）即使 NLS 在授权列表里、app 进程在跑，安装/更新后系统也可能不绑定 NLS（`onNotificationPosted` 完全不触发）。处置：在「通知使用权」里**关掉本应用再重新开**（或 adb `cmd notification disallow_listener <cn>` → `allow_listener <cn>`）触发重绑，之后即正常。这是系统层行为，应用层无法自动修复，只能引导用户重开开关。
- **模拟定位检测的 ProviderProperties 方法名**：API 34+ 的 `ProviderProperties.Builder` 方法名是 `setHasAltitudeSupport/setHasSpeedSupport/setHasBearingSupport/setHas{Network,Satellite,Cell}Requirement`（**不是**网传的 `setSupportsAltitude` 等）；早期反射用错方法名导致 `NoSuchMethodException → 误判未授权`，已改用编译期直接调用（compileSdk 36 校验）。
- **增量构建产出残包**：`assembleDebug` 增量构建偶尔只产出 1 个 dex、无 manifest 的残包（装不上）；真机安装前用 `clean assembleDebug` 保证完整。
- **室内 GPS 弱**：校园教室室内 GPS 信号差，由 `NETWORK_PROVIDER`（Wi-Fi/基站）兜底；仍失败则 10s 超时提示「到窗边重试」，用户可改用手动输入经纬度 fallback。
- **签到通知文案未实测**：识别关键字「签到/考勤/点名」基于推测，真机若发现畅课签到通知文案不含这些词，需调整 `CheckInNotificationMatcher.CHECKIN_KEYWORDS`。

---

## 7¾. 签到辅助 v3（v129–v147，2026-10-15 至 2026-10-29）

> 漏检驱动（2026-10-27 17:02 雷达点名双通道静默死：畅课通知零推送 + 轮询 token 从未落库）→ 四块改造：**发现链修复（轮询升主通道）/ 地图选点 / 自动签到 / 全屏强通知**。三层设计见 [harness/design/checkin-assist-v3/](../harness/design/checkin-assist-v3/)，决策见 [ADR-0008](./adr/0008-auto-checkin-launch.md)/[ADR-0009](./adr/0009-map-pick-revisit.md)；v2 期 B1–B5（教室 tag 化/触发管线/保活/UI 重构/轮询通道）= feature_list F002–F006。

**已实现**（C1–C5 全交付 + [v144]–[v147] 打磨；C6 尾项等真实课堂）：
- **C1 发现链修复**（F008，[v137]）：四层根因闭环——鉴权实锤为 **httpOnly session cookie**（非 Bearer token）、localStorage 本就无 token 键、readToken 跨线程读 WebView.url 静默死、302 跟随污染成 400；修复后 CookieManager 全串落库 + 「测试连接」自检 200。
- **C2 窗口与保活**（F009，[v138]）：轮询 30s 间隔 / 课时有窗 = 课前 5 分钟至课后 10 分钟（**校区参数化**派生 `CalendarSyncService`，本部节次 [v98] 已在库）/ **窗口数据只认本地**（教务网络完全剥离，cookie 过期轮询不死）/ 生效周次主源 = 学期开始日期**现算**（裸 currentWeek 缓存有隔周错判风险）/ WorkManager 任务族（课前 OneTime + 15min Periodic + KeepAlive 留痕）。
- **C3 地图选点**（F010，[v141]–[v147]）：OSMDroid 6.1.20 + **高德栅格瓦片直配**（OSM 真机 100% 丢包；GCJ-02 双向转换纪律：center 用 wgs84ToGcj02 定位、点选回传 gcj02ToWgs84 入库）/ 校区锚点（渭水 z16 瓦片定标 + 用户实测互证 191m；本部 z15 初值待实测）+ 跳转按钮 / [v144] 编辑器教室下拉（当前学期课表数据源）+ 删手输经纬度 + **位置匹配教室优先两级**（当前节次活跃卡教室 > 全并集 > 课程名，matchRooms 归一化单源）。
- **C4 自动签到**（F011 代码全量，[v139]）：`AutoCheckInEngine` 状态机（lite 预检→位置闸→PUT answer，30s 超时不重试）/ deviceId UUID v4 永不变更 / Submitted 结果通知附位置名+坐标+匹配依据。**待 A2'**：连续两次真实课堂成功（PUT 鉴权复验 + 真实 GCJ 点对锚校准）。
- **C5 全屏强通知**（F012，[v140]/[v143]）：full-screen intent + 双降级检测（API34 权限撤销 / importance 降级 → 自动回退横幅不静默）/ `FullScreenAlertActivity` / NLS 让位（自动开+心跳健康时零打扰留痕）/ 通知 id 绑 rollcallId。

**新增模块**（v3 增量）：
```
service/checkin/polling/   TronClassPoller + TronClassOrgResolver + PollingService + ClassWindowScheduler（校区节次窗）
service/checkin/auto/      AutoCheckInEngine（状态机；NeedManual→Skipped.AmbiguousLocation）
util/geo/                  CoordinateConverter（GCJ-02⇄WGS-84 迭代逆解，回环 <1m）
ui/screens/checkinassist/  MapPickerScreen / TronClassConnectScreen / FullScreenAlertActivity
service/checkin/           CheckInGuidance（postFullScreen）/ CheckInDeduper（hasRecentSession 只读与 markSession 写分离）
util/                      AppForegroundTracker
```

**关键约定**：
- **轮询是第一通道**（通知投递不稳定实证），通知为辅助；畅课连接鉴权 = httpOnly session cookie（`x-session-id` 主链路 + Bearer 双发冗余）。
- 库内坐标系 **WGS-84 不变**；仅提交畅课时转 GCJ-02（`CoordinateConverter` 单点转换）。
- 自动签到默认关；蓝牙雷达/超范围/位置不唯一不盲试（Skipped 走提醒）；SessionExpired 停轮询 + 全屏引导重连。
- [v144] 位置匹配优先级：**教室 tag（活跃卡 > 全并集）> 课程关联 > 记忆 > 唯一位置**；两级各自消歧，不跨级稀释候选。

**已知坑（v3 增量，荣耀专项见 CLAUDE.md 速查节）**：
- **Compose AndroidView 不裁剪越界绘制**（[v146]）：MapView 瓦片绘制超出自身 bounds 盖掉 Dialog 标题/按钮，而 uiautomator 语义树 bounds 正常——诊断特征即「语义树正常但视觉覆盖」；修复 = `clipToBounds()` + 原生 FrameLayout（clipChildren）双保险。
- **瓦片视觉定标必须脚本化算瓦片号**（slippy 公式）：[v144] 手算错 3.5 瓦片 ≈7km 偏移，靠 subagent 图内地标反推才纠正。
- **osmdroid overlays 顺序 = 事件分发顺序**（反向遍历，后加先收，[v147]）：MapEventsOverlay 后加会短路 Marker 库原生点击弹窗。InfoWindow **常显**四轮真机全不生效（post/onGlobalLayout/addOnFirstLayoutListener/时序 hack），终态 = 置点 overlay 先加作回退层、校区 Marker 后加优先收事件（点钉弹校名/点空地置点）+ 校区钉染蓝区分置点默认绿钉。
- **GCJ-02 偏移非恒东北向**（西安 dlat 南偏 175m/dlng 东偏 440m）——方向先验不可用。
- **OneTimeWorkRequest delay=0 自旋风暴**（20929 次实证，[v142]）——入队前过滤非正 delay。
- **裸 currentWeek 缓存隔周错判**（[v138]）——生效周次主源 = 学期开始日期现算。
- MagicOS 新建 HIGH 渠道自动降 DEFAULT（假设 G 定稿）——降级检测 + 回退横幅已内建（[v143]）。

**验收状态**（2026-10-29）：C1–C5 真机全过（含 [v144]–[v147] 打磨 subagent 视觉终验）；**待真实课堂**：A2' 连续两次 GPS 雷达自动提交（F011 置 true 尾项）+ A3' 时效对账；残余小项 = 本部锚点待用户实测校准 `BENBU_CENTER_WGS`。

---

## 7⅞. 签到辅助 v6：QR 链 + 数据体系 + 页面重组（v152–v156，2026-11-04）

〔2026-12-21 修订注：本节的二维码手动提交链已整体删除（构建层 S4）。`QrSubmitScreen`、`QrPayloadParser`、`QrCodeSubmitter`，连同数字码的确认页与通知，以及相机与扫码依赖，全部删掉，两种包都不再有入口。检出二维码或数字签到时统一发通用强提醒，让用户去畅课自行签到。`RollcallKind` 的 QR 分型与引擎的零请求处理保留。〕

治理与决策全量见 [ADR-0014](docs/adr/0014-qr-checkin-launch-export-governance.md)；三层设计见 `harness/design/qr-checkin-export-ui/`。要点备忘：

- **QR 分型**：`RollcallKind` 增 QR（判据 `source=="qr"`，number 安全侧优先不变——v151 B5 §6.3 ④ 实锤判源）；引擎 QR 分流在 number 同位（去重后、base/token 前）：markSession + `Skipped.QrDetected` 零请求（THU 逆向实锤 data 服务器生成学生端不回传 → 引导不押注网络）。
- **兜底链主体**：QrSubmitScreen 三入口（拍码 ML Kit 17.3.0 + CameraX 1.6.2 / 相册 / 粘贴即时解析）→ `QrPayloadParser` 四形态容错（URL `_p`/`p` 紧凑自研解码「先分段后转义还原」/裸 JSON/percent-JSON，data 42 字符正则前置闸）→ 预览卡 + rollcallId 一致性警示（允许提交）→ 首次确认 AlertDialog **确认即提交**（data 秒级时效，grill Q1）→ `QrCodeSubmitter` 单发全错误族。深链 `qr_submit/{id}?courseHint=`（通知/手动入口共用，MainActivity extras 归一）。
- **数据体系**：`checkin_history` 表（Room v5，九列双索引，迁移前备份纪律）+ 四写入口（PollingService recordOnce 去重/RemoteInput 白名单/Manual/Guidance）+ `ProbeSampleStore`（JSONL 环形 cap 100 完整响应——假设 K/O/P 裁决材料）+ `CheckInDataExporter`（`chd-checkin-export/1` 三节 schema；脱敏：坐标 >3 位小数一律截断、deviceId 8 位、凭据形态 REDACTED、组装层零凭据接触；**不脱敏**：课程名/位置名/老师名/rollcallId——ADR-0014 决策 4 补款用户裁决）。
- **页面重组**（E5 破坏式）：六分区 + 手动提交区共 7 分组；四状态只读芯片；开发者选项默认折叠（9 工具藏不删）；ManualScreen 手册 6 节 49 条（controlName/what/whenToUse/result）；真删清单以自适应间隔文案对齐 `adaptiveTickMs` 两档为首。
- **坑**：`am start --es` 值含空格会被远端 shell 拆参（courseHint 用无空格词）；「导出日志」产物在 `Download/CHD课程表/logs/` 子目录（查顶层 Download 会漏）；uiautomator 滚动方向 = swipe 起点→终点（起点下终点上才是向下滚）。
- **挂起项**（自然观察）：A2‴ 三入口真实窗口（= 假设 Q 时效裁决）、假设 K 探针（ProbeSampleStore 已接线）、A1‴ 终验（真实 QR 签到 source 运行时取值 = 假设 R）。

## 7⅞′. 借鉴 MyCHU 改进与签到收缩（设计 2026-12-18 至 19，实现未开工）

三层设计见 `harness/design/mychu-lessons/`：[目标层](../harness/design/mychu-lessons/L0-vision-mychu-lessons.md)、[契约层](../harness/design/mychu-lessons/L1-contract-mychu-lessons.md)、[构建层](../harness/design/mychu-lessons/L2-build-mychu-lessons.md)。决策见 [ADR-0015](./adr/0015-checkin-scope-freeze.md)、[ADR-0016](./adr/0016-silent-relogin-launch.md)、[ADR-0017](./adr/0017-course-table-direct-read.md)。实现任务清单在本地功能清单的 F027 至 F050，共 24 条。

设计轮收尾（2026-12-19，用户裁决）：实现期单线程。自用验证不适用，因为设计产物是 App 功能设计，不是工具或模板。对抗压测本轮未做，留到构建层阶段 S1 的四项验证之后，再对实现计划做小范围压测。本节只是占位，完整补记放在实现收尾的阶段 S4。

〔2026-12-21 实现注记：标题里的「实现未开工」已过时。构建层 S0 至 S3c 的代码都已本地提交，从 [v158] 起，记录在各提交信息里；静默重登已真机验证。还在等真机的有三项：失效提醒与课前自检、畅课自动重连、两种包交替安装（验收编号见契约层 §7）。本节仍是占位，完整补记等这三项验过后在 S4 收尾时写。〕

## 7. 心智模型（改代码时的地图）

| 我想… | 去哪改 |
|------|--------|
| 加一个新课表相关功能（UI） | `ui/screens/schedule/`（Screen + ViewModel + UiState） |
| 改登录/抓取流程 | `ui/screens/login/WebViewScreen.kt`（状态机）+ `LoginViewModel.onCasLoginSuccess` |
| 改课表解析（数据不对） | `data/remote/parser/ScheduleHtmlParser.kt`〔2026-12-21 修订注：`util/ScriptInjector.kt` 已删。登录页读课表数据在 `ui/screens/login/CourseTableReader.kt`，代取页面在 `ui/screens/login/EamsPageFetcher.kt`〕 |
| 加/改网络请求 | `data/remote/api/`（`CasApi`/`EamsApi`，OkHttp 裸调）+ `data/remote/client/EamsClient.kt` |
| 改本地存储 | 课程→`data/local/database/`（Room）；偏好/缓存→`data/local/preferences/UserPreferences.kt`（DataStore） |
| 改依赖注入 | `di/`（Koin：networkModule/databaseModule/appModule） |
| 改课表格子怎么画 | `ui/components/ScheduleGrid.kt` + `CourseCard.kt` |
| 看常量（URL/超时/周数） | `util/Constants.kt` |
| 看课表怎么判定某周有课/冲突 | `domain/model/Course.kt`（位图逻辑） |
| 加签到辅助功能（位置 CRUD / Mock / 通知监听 / 设置） | `ui/screens/checkinassist/` + `service/mocklocation/` + `service/checkin/`（详见 §7½） |

**改解析相关的第一原则**：周次判断永远以 `remark` 里的 `weeksBitmap` 为准，位图下标 = 周次（bitmap[0] 是预备周）。
