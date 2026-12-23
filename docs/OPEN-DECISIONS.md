# Open Decisions

未决问题的 living list。每条有可逆的当前处置和明确的 revisit 触发条件——让"以后再说"不变成"永远没说"。

> **已解决 / 已决策（已移出本清单，详见 git log）：**
> - 未用 Retrofit 依赖 + 空 `EamsService.kt` — 2026-06 删除（grep 证零引用）
> - GeckoView 注释残留 — 2026-06 清理
> - 默认学期硬编码 `"2024-2025-1"` — 2026-07 分两步彻底解决：①同步入库用真实学期（`LoginViewModel.onCasLoginSuccess` 先 `parseCurrentWeekFromHtml` 再入库，07-12）；②启动读真实学期不再靠 NavHost startDestination 带路径参数（首次组合 `{semester}` 绑不上 → fallback 硬编码），改无参 `schedule_root` 跳板读 DataStore 后 navigate（07-13）。设计见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)。
> - Navigation Compose startDestination 路径参数首次组合绑不上 — 2026-07-13 规避。`NavHost(startDestination="schedule/2025-2026-2")` + `composable("schedule/{semester}")` 首次组合时 `arguments.getString("semester")` 返回 null（正常 navigate 不复现，故长期未发现）。根因未深究（疑 Navigation 版本行为）；处置：加无参 `Screen.ScheduleRoot` 作 startDestination，读 DataStore 后 navigate 规避。可逆——升级 Navigation 后想还原，直接回退 `AppNavigation.kt`。
> - getStudentId 用错 URL 拿 500（"获取其他学期"长期失败、误报 Cookie 过期）— 2026-07-13 修复。`getStudentId()` 原 GET `courseTableForStd!courseTable.action`（须 POST），改 GET `courseTableForStd.action`（不带感叹号）。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「getStudentId 坑」。
> - POST `!courseTable.action` 缺 `setting.kind=std` 致 500（`Resource type:null`）— 2026-07-14 修复。`getCourseTableHtml` formBuilder 加 `.add("setting.kind", "std")`。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「setting.kind 坑」。
> - ScheduleViewModelTest 套件腐烂（原基于 v37/v61 旧 API、整个类 @Ignore）— 2026-07 重写（commit 419ea3c），基于当前 API，7 个 @Test 全绿，去掉 @Ignore。
> - LoginScreen + 表单登录死代码 — 2026-06 删除（`LoginScreen.kt` / `CasApi.kt` / `CasLoginPage.kt` + `LoginViewModel` 表单方法 + `ICourseRepository.login` + `LoginResult` + 对应测试）。命令行编译验证通过。**〔2026-12-18 订正〕** 2026-07-12 一次合并修复（提交 `b7e44b5`）把 `CasApi.kt`、`CasLoginPage.kt`、`CasAuthTest.kt` 与 `ICourseRepository.login` 带回，界面层未回归，本条记录此后失实。现状处置见 [ADR-0016](./adr/0016-silent-relogin-launch.md)：作底子改造为静默重登。**〔2026-12-21 落实〕** ADR-0016 的处置已落地：`CasApi` 改造为静默重登的登录客户端（加密、验证码预判、结果六类）；仓库层的 `ICourseRepository.login`、`CourseRepositoryImpl.login` 与 `LoginResult` 已删（F042，提交 2fd7cd4）。本条到此与代码一致。
> - AGP 9.0 命令行构建失败 — 2026-06 解决。根因：Gradle daemon 缓存了旧 JVM 的代理配置（`127.0.0.1:7890`）；处置：`./gradlew --stop` 重启 daemon + `settings.gradle.kts` 加阿里云镜像 + 补 `local.properties`（SDK 路径，gitignore）。
> - 重启后"获取其他学期"提示登录已过期 — 2026-07-14 修复（v113）。根因：OkHttp `cookieStore` 纯内存重启丢 + 登录未 `CookieManager.flush()` 写盘。处置：`syncFromWebView` 内 `flush()` + ScheduleRoot 跳板启动同步 + `fetchSpecifiedSemester` 前兜底同步。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「cookie 持久化坑」。
> - 非当前学期表头日期错 — 2026-07-14 修复（v113）。根因：`semesterStartDate` 全局单值只存当前学期的，`fetchSpecifiedSemester` 不存指定学期开始日期。处置：删 `fetchSpecifiedSemester` 的 `saveCurrentSemester`；`ScheduleViewModel` 判断 `semester == currentSemester`，非当前学期 `weekStartDate=null`+`actualCurrentWeek=null`（表头只显示周几）。详见 [SEMESTER-SWITCH.md](./SEMESTER-SWITCH.md)「非当前学期表头日期坑」。
> - 签到辅助真实 TronClass 通知监听 — 2026-07 实现（阶段二）。第一阶段以设置页「模拟触发」按钮占位、本条 deferred；阶段一 Mock 验证稳定后接入 `CheckInNotificationListener`（NotificationListenerService，包名 `com.wisdomgarden.trpc` + 关键字「签到/考勤/点名」识别，15s 防抖）。触发逻辑抽到 `CheckInTriggerCoordinator`，UI 模拟触发与后台通知监听共用同一套。

---

## 导入导出 JSON — 后端做完了，UI 没接线，要不要补入口？

**Status:** deferred（de-risk 评估为 two-way door，不强迫现在决定）
**Why deferred:** can't anticipate（不确定个人使用场景下是否真需要导入导出）
**Current placeholder:** `JsonUtils` + `ScheduleViewModel.exportSchedule()/importSchedule()` + `CourseRepositoryImpl` 实现完整保留；README/DESIGN 如实记录"后端完整、UI 未接线"，不当完整功能宣传。
**Reversibility:** 高 — 补 UI / 删后端 / 将来启动都随时可做、可逆。
**Trigger — revisit when:** 想做课表备份 / 换机迁移 / 分享给同学时。

---

## 内部迭代版本号 [vXX] — 与发布版本号两套并存，要不要统一？

**Status:** deferred
**Why deferred:** can't anticipate（不确定后续是否还想维护内部递增号）
**Current placeholder:** 代码注释里的 `[v25]…[v97]` 内部增量编号保留不动；README/DESIGN 明确区分「发布版本 v2.2（git tag）」与「内部迭代号 v97（代码注释，仅追踪开发改动）」是两套独立体系。
**Reversibility:** 高 — 只是注释/文档表述，随时可改。
**Trigger — revisit when:** 版本号混淆导致维护困难，或决定正式废弃内部号、改用 git commit 追踪改动。


---

## 静默同步更新检测覆盖率受 cookie 存活窗口限制 — 预期管理已落文档，实际覆盖率待实测

**Status:** deferred（grill-W01 Q2，2026-09-13）
**2026-12-18 更新：** 决策层面已解决——静默重登启动（[ADR-0016](./adr/0016-silent-relogin-launch.md)）解除登录态时效限制；同时给静默同步加命中率留痕，一个月后回看数据。实现与回看见 [TODO.md](../TODO.md)「借鉴 MyCHU 改进与签到收缩」节。下方 deferred 时期的原文保留。
**2026-12-18 契约层更新：** 重登救不回时（需要验证码、密码错误、登录页改版），课表页给一条可关闭的轻提示，不再完全静默；网络异常仍然静默。这修订了下方「静默失败语义不变」的占位做法。留痕落在独立小文件，按天数保留不少于 35 天，随日志导出。回看日期 2027-01-18。见 [契约层文档](../harness/design/mychu-lessons/L1-contract-mychu-lessons.md) §2.1 与 §2.2。
**Why deferred:** cannot anticipate（CAS session 实际存活时长未知——数小时到数天不等，且教务系统策略可变）。v113 修的只是「cookie 重启不丢」，session 时效本身无法由 App 延长。
**Current placeholder:** 设计已按用户裁决落地预期管理——L0 风险节说明「覆盖率取决于 cookie 存活窗口，冷启动多为静默 no-op」+ 设置开关文案「需近期登录过教务系统后生效」（TODO R2）。静默失败语义不变（无 toast/无引导）。
**Reversibility:** 高——若实测覆盖率过低，可改「过期轻提示引导重登」（破坏静默）或接受现状，纯行为开关级改动。
**Trigger — revisit when:** D 批真机实测后发现 cookie 存活期过短（如登录后不足半天即失效）导致静默同步实际命中率极低时；或用户反馈「功能感觉没生效」时。

---

## 另一台荣耀设备日历同步「未生效」— 根因未诊断

**Status:** deferred（等待设备侧信息）
**Why deferred:** 信息不足——无该设备日志与日历 app 截图，无法区分「同步未成功执行」（权限/版本/流程问题）与「同步成功但日历 app 不显示」（本地日历可见性问题，与 Pixel 同因或 MagicOS 版本差异）。
**Current placeholder:** v119 修复（目标日历选择器 + 默认 Google 主日历）已覆盖「显示问题」分支；该设备升级新版后若仍不生效即指向「同步未成功」分支，走日志排查。参照物：验证成功的荣耀机在系统「日历账户管理」能看到本软件注册的账户（course_schedule_chd），不生效的设备可对照检查该入口。
**Reversibility:** 高——诊断出分支后按分支处置，无代码依赖。
**Trigger — revisit when:** 拿到该设备的导出日志或日历 app 截图；或该设备安装 v119+ 后复测的结果。

---

## 签到辅助 v2 轮询通道做不做 — 已解决（闸门通过，B5 已实现）

**Status:** resolved（2026-10-15 关闭：假设 B verified-通过、C verified-有条件通过——静态分析替代抓包，见 [B5-trpc-api-research.md](../harness/design/checkin-assist-v2/B5-trpc-api-research.md)；B5 轮询通道已随 [v129] 实现装机。C 的运行时校准点（token 有效期、鉴权头形态收敛）由 B5 文档 §6.3 跟踪。）
**Why deferred（历史）:** 知识缺口——畅课签到 API（假设 B）与登录态来源（假设 C）均未抓包验证；TronClass 社区通用逆向资料与 CHD 实际部署（畅课 v2.16.0）可能不一致。
**Current placeholder:** NLS 通知监听为主通道（现有 `CheckInNotificationListener` 加固）；轮询通道在 L1/L2 中以「验证闸通过」为前提条件性存在，闸门不过则整通道不做（触发源管线抽象保留，未来可插）。若闸门通过后实现，**执行载体已定**：课时有窗前台服务（`dataSync` 型），WorkManager（15 分钟粒度不足）与 AlarmManager 链（复杂易杀）已否决——见 [L1-contract-checkin-assist-v2.md](../harness/design/checkin-assist-v2/L1-contract-checkin-assist-v2.md) 选型表。验证行动项见 TODO.md「验证假设 B/C」。
**Reversibility:** 高——双向门；不做轮询 = 退化为纯通知监听（现状加固版），随时可重启该方向零沉没成本。
**Trigger — revisit when:** 假设 B/C 抓包/调研完成——接口存在且登录态可复用 → 重启轮询设计；确认不存在/不可复用 → 本条移入「已解决」记录结论。

---

## 自动签到（调畅课接口完成签到）是否最终实现 — 单向门悬置 — 已解决（2026-10-27 启动）

**Status:** resolved（2026-10-27 三条件**同时满足**，自动签到正式启动：① B5 静态分析 verified（2026-10-15，四类提交端点全参数明文）；② 用户显式二次确认（checkin-assist-v3 L0 W00 要点 9 显式勾选，2026-10-27）；③ [ADR-0008](./adr/0008-auto-checkin-launch.md) 落盘修订 ADR-0001 对应条款。范围 = GPS 雷达（useBeacon=false）+ 自主签到两类，默认关，仅轮询通道触发，失败降级强通知 + Mock 链。）
**Why deferred（历史）:** 双重不确定——技术侧假设 B（畅课签到提交接口）未验证；用户侧对学术诚信/封号风险明确犹豫（入口校准裁决「侧重监听健壮性，自动签到作为可选方向保留」）。
**Current placeholder:** 已解除——设计见 [L0-vision-checkin-assist-v3](../harness/design/checkin-assist-v3/L0-vision-checkin-assist-v3.md)；实现期风控风险（假设 H：服务端接受度）由验收 A2' 真机裁决，失效时降级链兜底。
**Reversibility:** 低——单向门已过；已提交的签到请求无法收回；若服务端升级风控导致失效，回退 = 自动签到开关默认关（代码保留无害）。
**Trigger — revisit when:** 假设 H 真机裁决（验收 A2'）出现风控拒绝 / deviceId 一致性拦截 → 重新评估范围或回退默认关。

> **2026-10-15 二轮深挖留痕**（[B5-trpc-api-research.md](../harness/design/checkin-assist-v2/B5-trpc-api-research.md) §6）：
> ① 已完全满足——四类提交端点全参数明文（PUT，无签名/无设备指纹）；可行性结论：**GPS 雷达/自主/数字可自动化，蓝牙雷达不可行**（须物理 BLE 收包算 radarSignal）。同日用户裁决「暂不实现，只落报告」——② ③ 未动，本条维持悬置；重启时从 §6 直接取实现参数。
>
> **2026-10-27 解除留痕**：checkin-assist-v3 L0 W00 要点 9 显式勾选（条件②）+ ADR-0008 落盘（条件③）；数字签到自动提交维持不做（码值无法自动获取，「手输码代提交」另行裁决）。

---

## 雷达自动签到 answer 提交 HTTP 500 — 根因假设（缺 Content-Type）待真实点名复验

**Status:** resolved（2026-11-03 关闭：雷达签到 669129 真机自动提交成功——发现后 2 秒 `SUBMITTED(loc=wh basis=教室tag匹配)`，补 Content-Type 后 answer 端点 200。假设「500 = 缺 Content-Type」验证成立；v149 同时落地的 answer 失败响应体日志在 11-03 数字签到 404 定位中立功。）
**Status（历史）:** deferred（[v149] 修复已装机，假设待复验；action-questionnaire confirm-radar500-fgs-crash W00 要点 8 确认为「推断」）
**Why deferred:** 2026-10-30 首次真机 answer（PUT `/api/rollcall/{id}/answer?api_version=1.76`）返回 HTTP 500（真实课堂 rollcall、他人可正常签、发现端点同日 200 正常），但整场 session_logs 已被 5 份轮转策略丢失——500 的响应体无据可查，根因只能是假设。
**Current placeholder:** [v149] 已修首要嫌疑：原 `toRequestBody()` 裸发无 Content-Type 头（畅课 Web 端 axios 提交必带 `application/json`）→ 已补 `application/json`；并补观测缺口——answer 非 2xx 响应体前 200 字落 `AppLogger.raw`、session_logs 保留 5→20 份。即使假设不成立，下次 500 必有原文证据。
**Reversibility:** 高——补头无害（Web 端本就带）；若复验仍 500，凭新日志（answer失败响应原文 + v148 探针三连 lite/detail/student 形态）再定位，无需回退。
**Trigger — revisit when:** 下次真实课堂雷达点名自动触发——看结果通知（Submitted 即假设成立关闭本条；仍 500 则凭 `answer失败响应` 日志原文重新归因）。

---

## 数字签到链路处置（分型防 404 + 手输码代提交兜底链）— 已解决（边界探索裁决）

**Status:** resolved（2026-11-03 design-questionnaire `feature-number-checkin-boundary` W00 要点 4/5/6/7 勾选：F2 分型分发 + F3 RemoteInput 代提交链即行动工，边界定案见 [ADR-0013](../docs/adr/0013-number-checkin-remoteinput.md)。探索证据 [B6](../harness/design/checkin-assist-v2/B6-number-checkin-boundary-research.md)：厂商 2026-06-16 补丁（`student_rollcalls` → null + 同账号同场 10 次提交上限）关闭全部「无信息」路径，与 CHD 假设 J 观测交叉吻合。开放性由三条后继条目承接：广播机制 / api_version 观测 / 假设 K 上调。）
**Why deferred（历史）:** 11-03 真机实录：数字签到（669759）被引擎误走雷达 answer 端点 → `HTTP 404 {"message":"Not Found"}` + 误导性「自动签到提交失败」横幅 + 后台引导横幅叠加；窗口仅 5 分钟（15:33:58–15:38:58），用户手动未及签上。修复方向已由 ADR-0010 决策 2/3 预设，未动工仅因用户推迟决策（「关于数字点名，稍后做决策」）。
**Current placeholder:** 已解除——F2/F3 动工（v151）：①分型分发（`source` 判型，number 不打雷达 answer，横幅改引导）②RemoteInput 直输 4 位码 → `PUT answer_number_rollcall {deviceId, numberCode}` + 结果通知 + **10 次额度保护**（wrong_number_code 绝不自动重试）+ 首次使用一次性风险确认（ADR-0010 决策 3）。A2' 数字链计数 0/2 起算。
**Reversibility:** 高——纯增量功能，不做不影响雷达链（11-03 已实证成功）。
**Trigger — revisit when:** F2/F3 实现验收时回填结果；广播机制 / api_version / 假设 K 见各自条目。

---

## A2' 观察期计数（ADR-0008/0010：连续两次真实课堂成功）— 雷达 1/2

**Status:** deferred（计数跟踪）
**2026-12-18 更新：** 范围冻结（[ADR-0015](./adr/0015-checkin-scope-freeze.md)）后，数字与二维码的计数关闭，只跟踪雷达。雷达链保留三条验收：雷达第二次真实课堂成功、在场超范围坐标的降级提醒、本部校区锚点校准。
**Why deferred:** ADR-0010 决策 6 要求数字/雷达链各需连续两次真实课堂成功；2026-11-03 雷达首验通过（669129 SUBMITTED，v150 匹配桥修复前靠节次推断兜底命中）。
**Current placeholder:** 雷达 1/2；数字 0/2（链路悬置）。下次真实课堂雷达点名自动提交成功即满 2；失败则重计并按日志归因。
**Reversibility:** 观察期计数本身无回退语义。
**Trigger — revisit when:** 每次真实课堂自动签到结果落日志时更新计数；雷达满 2 后在 ADR-0008 补验收留痕。

---

## 同学间数字码共享广播机制 — 用户悬置（构想已记录）

**Status:** deferred（2026-11-03 feature-number-checkin-boundary W00 补充声明：用户构想，「具体方案后续再考虑」）
**2026-12-18 更新：** 数字链已随范围冻结（[ADR-0015](./adr/0015-checkin-scope-freeze.md)）停止开发。本构想维持悬置留痕，探针观测继续；解冻前提是用户先裁决解冻范围。
**Why deferred:** 设计要素全未定——通信载体（服务器中转 / P2P）、隐私边界（谁可见谁的码）、滥用防线（外班蹭签、假码污染）、可靠性；且属多用户协作功能，与现有纯单机架构差异大。
**Current placeholder:** 仅构想留痕：在场同学经本 App 上报本课数字码 → 通信同步到其他 App 实例 → 代提交。TODO.md 已记设计连接项；不动工、不预先设计，等用户发起。
**Reversibility:** 高——纯新方向，零现有代码依赖。
**Trigger — revisit when:** 用户发起广播机制设计（说一声即启动）。

---

## api_version 降级旁路观测 — student_rollcalls 旧版本参数（数字码泄漏残留检查）

**Status:** deferred（观测项；2026-11-03 feature-number-checkin-boundary W00 补充声明指令加入）
**2026-12-18 更新：** 探针保留（[ADR-0015](./adr/0015-checkin-scope-freeze.md) 决策 4），本观测继续。范围冻结后即使发现旁路也不动工，只留痕。
**Why deferred:** 只能在真实数字签到窗口内观测（平时无进行中签到可读）；THU 情报提示厂商级修补通常覆盖版本面，预期大概率仍 null——价值 = 低成本排除「版本共存期旧接口漏修」这一最常见遗留旁路形态。
**Current placeholder:** 下次真实数字签到时，探针对 `student_rollcalls` 附旧 `api_version` 参数 GET 一次（只读 GET、每 rollcall ≤3 次纪律内、cookie 不入日志）；结果落 [B6](../harness/design/checkin-assist-v2/B6-number-checkin-boundary-research.md) 补记。人工情报源并行：[THU repo Issues](https://github.com/hot-YUser/auto-rollcall-thu-tronclass/issues)（公告明示「重大发现欢迎开 Issue」；不做自动监控，人工偶发查看）。
**Reversibility:** 观测项无回退语义。
**Trigger — revisit when:** 下次真实数字签到窗口；或 THU Issues 出现新旁路报告时。

---

## 签到辅助页 Tab 化形态 — 记录在案备选（grill W01 Q10 裁决）

**Status:** deferred（备选留痕，非当前方案）
**Why deferred:** qr-checkin-export-ui 轮 L1 §6.1 已裁决单屏六分区滚动 + 折叠（小波 Q2）；grill W01 Q10 补上被否决项留痕——Tab 化（状态+历史留主页 / 位置 / 手册+开发者独立 tab）是真实存在的替代形态，当时未记录权衡。
**Current placeholder:** 维持单屏 + 折叠；Tab 化作为备选记录，触发条件满足时再评估（需修 L0「不换导航结构」约束 + 深链/返回栈重设计）。
**Reversibility:** 中——页面级重构，工作量约一个批次；不涉数据与服务层。
**Trigger — revisit when:** E5 破坏式重组真机实测后页面仍超两屏（滚动疲劳可感）时。

---

## 假设 K（二维码 data 学生端可见性）— 优先级上调（THU 情报）— QR 链已启动（兜底链不等 K）

**Status:** deferred（裁决项维持 pending；2026-11-03 晚 `feature-qr-checkin-export-ui` L0 W00 要点 2：THU 情报 = 预期管理不提前否决，QR 主体交付改为兜底链先行——**K 的裁决不再阻塞交付**，见 [ADR-0014](./adr/0014-qr-checkin-launch-export-governance.md)）
**2026-12-18 更新：** 范围冻结修订了下方占位方案的落点——K 过 → 只记录留痕，自动链不动工；是否解冻由用户另行裁决。探针保留，观测继续（[ADR-0015](./adr/0015-checkin-scope-freeze.md) 决策 4）。
**2026-12-24 更新：** 标题里的「QR 链已启动」「兜底链不等 K」是 2026-11-03 的状态，现已不成立：二维码手动提交的代码已于 2026-12-21 删除（F051），兜底链不再存在。探针观测照旧。标题保留原文，免得断链接。
**Why deferred:** 假设 K 本身 pending 探针数据（v4 L0 假设台账）。**2026-11-03 THU 源码精读补强否证信号**：QR data 由服务器端生成、学生端任何 API 不回传（金钥爆破/AES-HMAC 演算/IDOR/BOLA/340 租户普查全败）；但 CHD 租户未验证，探针数据免费，维持裁决。
**Current placeholder:** 现有 RollcallProbe 预案已覆盖（新 rollcall 发现即三连探针，QR 签到自然被采 lite/detail/student 形态）——无需改代码。QR 兜底链（拍码/相册/粘贴）按 ADR-0014 决策 1 先行落地；K 过 → 自动链动工 + A2'' QR 计数起算，K 败 → 兜底链即终态（不缩水）。
**Reversibility:** 高——纯观测 + 条件分支。
**Trigger — revisit when:** 下次真实二维码签到（探针数据到手即裁决）。

---

## 借鉴 MyCHU 的其余改进项 — 伞形挂起（mychu-lessons 轮未纳入）

**Status:** deferred（2026-12-18，mychu-lessons L0 W00 批量区 B6 整包采纳）
**Why deferred:** 主线裁决为「可靠性优先」——这些项不直接提升课表数据常新或雷达自动签到的可用性，本轮不投入。
**Current placeholder:** 清单与每项的重访触发条件见 [R1 调研报告](../harness/design/mychu-lessons/R1-mychu-benchmark-research.md) §3，共九项：本地编辑分层、节假日调休、提醒与导出、首页焦点、换账号清数据、固定东八区、导出互通、自动构建流水线、应用内更新。两点边界：桌面小部件留在 TODO，不进本清单；需要自建服务端的项（远程功能开关、好友课表）不做，也不进本清单（单机架构冲突）。
**Reversibility:** 高——纯新增方向，零现有代码依赖。
**Trigger — revisit when:** R1 §3 表中任一项的触发条件出现；或用户发起其中任一项的设计。

---

## 畅课登录凭据明文存在偏好里 — 要不要并入密钥库保护

**Status:** deferred（2026-12-18，mychu-lessons 契约层 W00 批量区 B7 整包采纳）
**Why deferred:** 范围外——本轮主线是课表常新与雷达签到不掉链，它不属于其中任何一条；目前没有已知的泄露后果。
**Current placeholder:** `checkin_tronclass_token` 明文存在偏好文件（`UserPreferences.kt:65`）。本轮只给教务密码做密钥库加密，不动它。
**Reversibility:** 高——沿用为教务密码新增的凭据存储即可，纯新增改动。
**Trigger — revisit when:** 用户提出要把畅课凭据也加密；或发现导出物里带出了畅课凭据。

---

## 导出日志不打码，日常日志里出现过教务会话标识 — 要不要导出前统一打码

**Status:** deferred（2026-12-18，mychu-lessons 契约层 W00 批量区 B7 整包采纳）
**Why deferred:** 范围外；打码规则要逐类定，属于脱敏边界，`delegation.md` 把脱敏导出边界列为永不下放的禁区。
**Current placeholder:** 导出器原样导出运行日志。新代码（静默重登链路）只写结果分类，不写凭据与响应原文，由 [契约层文档](../harness/design/mychu-lessons/L1-contract-mychu-lessons.md) §2.1 的日志红线约束。
**Reversibility:** 高——加一个导出前的打码步骤即可。
**Trigger — revisit when:** 要把日志发给别人排查之前；或用户提出。

---

## 「采集当前位置」把真实坐标写进应用日志 — 要不要不记或打码

**Status:** deferred（2026-12-21，mychu-lessons S4 隐私说明盘点；人在审查面板选定「先如实写，记入未决清单」）
**Why deferred:** 不在本轮范围。改它要动位置采集这条在用的链路，属于脱敏边界。
**Current placeholder:** `CurrentLocationPicker.kt` 采集成功时以调试级别记一行经纬度，日志导出原样带出。README 的隐私说明已如实写明「日志里可能有采集当前位置时的坐标」。
**Reversibility:** 高——删掉那一行，或改成只记精度即可。
**Trigger — revisit when:** 要把日志发给别人排查之前；或用户提出。

---

## 畅课通知原文写进应用日志 — 要不要只记长度

**Status:** deferred（2026-12-21，mychu-lessons S4 隐私说明盘点；人在审查面板选定「先如实写，记入未决清单」）
**Why deferred:** 不在本轮范围。那两行日志是校准签到关键字时的排查依据，去掉前要先定替代的排查手段。
**Current placeholder:** `CheckInNotificationListener.kt` 把畅课通知的标题与正文整段写进日志，没命中关键字的也记；日志导出原样带出，签到数据导出也含通知记录。README 的隐私说明已如实写明。
**Reversibility:** 高——改成只记长度与命中与否即可。
**Trigger — revisit when:** 收到真实签到通知、关键字校准完成之后；或用户提出。

---

## 应用允许系统备份且备份规则是空模板 — 要不要把凭据排除出备份

**Status:** deferred（2026-12-21，mychu-lessons S4 隐私说明盘点；人在审查面板选定「先如实写，记入未决清单」）
**Why deferred:** 不在本轮范围。备份规则牵涉换机迁移要不要带上密码与登录态，是产品决定。
**Current placeholder:** 主清单 `allowBackup="true"`，两份备份规则文件是未改动的模板。README 的隐私说明已如实写明数据可能随系统云备份一起备份。
**Reversibility:** 高——在备份规则里排除凭据相关的键与文件即可。
**Trigger — revisit when:** 对外分发正式包之前；或用户提出。

---

## 主网络客户端带完整请求体级别的日志组件 — 要不要摘掉

**Status:** deferred（2026-12-21，F040 审查面板「只记录，不立项」；S4 盘点再次看到，人在审查面板选定记入未决清单）
**Why deferred:** 既有代码，不在本功能范围。真机系统日志里没有查到它往外写内容，没有证据它造成泄露。
**Current placeholder:** `EamsClient.okHttpClient` 挂着请求体级别的 `HttpLoggingInterceptor`，两种包都带；静默重登专用的客户端已经摘掉它。它写的是系统日志，不进日志导出的采集范围。
**Reversibility:** 高——正式包里关掉或降级即可。
**Trigger — revisit when:** 对外分发正式包之前；或系统日志里查到它写出了登录态字段。
