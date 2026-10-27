---
mode: feature
wave: 0
stage: L1-contract
created: 2026-10-27
status: archived
---
# 问卷 L1-contract W00 · Preview（决策默认值 yes/no 速答）· checkin-assist-v3

> **本波是 preview 预答层**（独立 wave 0）：把 AI 有明确默认倾向的契约决策点逐条列出，人只做 yes/no 速答。
>
> **作答规则**：
>
> - 未启用预勾选：全部 `[ ]`，你逐条作答；**勾 `[x]` = 采纳默认**；**留空 = 不采纳 → 转 W01 深究**
> - 本波不用 🤔；真定不了 → 留空即可
>
> 上游硬约束：[L0-vision-checkin-assist-v3](../../design/checkin-assist-v3/L0-vision-checkin-assist-v3.md) 验收 A1'–A7' 与边界清单；[ADR-0008](../../../docs/adr/0008-auto-checkin-launch.md) / [ADR-0009](../../../docs/adr/0009-map-pick-revisit.md)。
> 入口校准已确认框架（2026-10-27）：新增三模块（AutoCheckInEngine / CoordinateConverter / MapPicker）+ 改造五处现有；自动引擎先走、不适用回落旧链；无 Room schema 变更、无新 Service。

## 决策默认值清单

### 模块与边界

- [X] **1 AutoCheckInEngine 模块边界**：新增 `service/checkin/auto/AutoCheckInEngine.kt`（+ 结果模型 + deviceId 提供者），职责 = 单次签到的「预检 lite → 开关/去重/位置匹配闸 → 提交 PUT → 结果分发」同步状态机；**不做**发现（发现仍归 PollingService）、**不做**通知与 Mock（结果分发回调给调用方）；由 PollingService 在 `FoundCheckIn` 后调用，与 UI 无耦合（可单测） 〔来源：L0 范围 3；B5 §6.2 预检分叉；与 CheckInTriggerCoordinator 管线分层同构〕
- [X] **2 自动引擎与触发管线的关系**：轮询 `FoundCheckIn` 后**先走自动引擎**——`Submitted` → 只发结果通知，不进旧管线；`Skipped.*`（开关关 / 蓝牙 / 无位置 / 去重）与 `Failed.*` → **回落现有触发管线**（CheckInTriggerCoordinator.onEvent，强通知 + Mock + 引导链原样复用）；通知源触发永不进自动引擎 〔来源：L0 范围 3「仅轮询通道触发」；入口校准确认〕
- [X] **3 AutoCheckInResult 契约**：sealed，`Submitted(submittedAt, courseHint, locationName)` / `Skipped`（子类 `SwitchOff` / `BeaconNotSupported` / `NoLocation` / `DebouncedBySession`）/ `Failed`（子类 `OutOfScope` / `Rejected(服务端业务拒绝码)` / `Network` / `SessionExpired`）；每态→动作映射表进 L2（结果通知文案 / 强通知 / 降级链） 〔来源：B5 §6.1 错误码 `radar_out_of_rollcall_scope` 等；L0 S2' 降级场景〕
- [X] **4 deviceId 策略**：首次生成 UUID v4 存 DataStore（key `checkin_device_id`）**永不变更**，模拟稳定设备身份；不采集真实设备标识（服务端约束 = 一设备一账号，稳定性优先；与真机畅课 deviceId 并存共用的风险由假设 H 真机裁决） 〔来源：B5 §6.1 deviceId 明文可任填 + `rollcall_device_already_in_use` 约束〕
- [X] **5 轮询间隔与窗口合并**：窗口内固定 **30s**（60s → 30s：1 分钟签到窗口最坏 30s 发现 + 预检提交约 5s 内完成，A3' 口径满足；无课时段维持零请求）；同一课程连堂窗口合并为连续窗；相邻两窗间隙 ≤ 20 分钟时合并为一窗（避免服务停启抖动） 〔来源：L0 A3' + 补充声明「1 分钟窗口期」；服务器克制约束〕
- [X] **6 token 捕获修复契约**：TronClassConnectScreen 完成判定从单点改为**多信号**——① 页面跳变侦测（identity OAuth 回跳后）② `localStorage["token"]` 轮询探测（每 2s，最长 3 分钟）③ 手动「我已登录，尝试读取」按钮兜底；任一信号捕获到 token → 落库 → **立即自动执行测试连接自检**并把结果显现在连接页（成功 / 401 / 网络错误） 〔来源：L0 假设 C 已证实故障（2026-10-27 token 从未落库）+ 要点 2〕
- [X] **7 WorkManager 调度契约**：每窗开始前 **10 分钟** OneTime 任务「确保 PollingService 在位」（未运行则 startForegroundService 拉起，App 后台时由 WorkManager 的 expedited / 前台豁免路径处理）；窗内 Periodic **15 分钟**存活检查兜底（死了拉起，前台服务启动豁免权由系统 JobScheduler 通道授予，不受 Android 14 FGS 后台限制约束）；窗口数据源 = 校区感知节次表（要点 8）；无课日零任务 〔来源：W01 Q1 用户补充「上课前先确保服务活着 / 根据上课时间窗口做」；WorkManager 15 分钟最小粒度〕
- [X] **8 校区感知节次表**：`ClassWindowScheduler` 签名升级为 `inAnyClassWindow(campus, …)`——渭水 = 现有节次表硬编码值；**本部 = 待数据**（假设 I：数据未到位前本部课程回退渭水表 + 不崩，数据到位后接 `Campus` 域模型挂点）；地图初始视野同取该校区中心 〔来源：domain 已有 Campus 模型；W01 Q1 用户补充「注意根据校区处理时间窗口」〕

### 选型与接口

- [X] **9 地图选点组件**：`MapPickerScreen`（新 Compose 屏，从 LocationEditorSheet「地图选点」入口进入），实现 = **OSMDroid 6.1.20**（Maven Central / 阿里云镜像均已验证存在；纯 Java 无 .so、API 21+；**未验证假设：本项目 AGP 9.0 / Kotlin 2.0.21 / Compose 互操作下的实际表现，L2 首批实测闸门**：加依赖编译 + 真机渲染 + 点选回传三步，不过则按 ADR-0009 备选链退 WebView 网页地图 → 系统 Intent）；选点交互 = 长按置点 + 中心十字准星确认，回传 WGS-84 (lat, lng)；校区按钮切换初始视野 〔来源：ADR-0009；实测记录 2026-10-27：git 历史无 osmdroid 痕迹，历史「用过一次」未入库，不能作为兼容性证据〕
- [X] **10 CoordinateConverter 契约**：`util/geo/CoordinateConverter.kt`（object），`wgs84ToGcj02(lat, lng)` 与 `gcj02ToWgs84(lat, lng)`（迭代逆变换，收敛阈值 ~1e-6 度）；**纯函数无 Android 依赖**（可 JVM 单测）；已知点对单测锚（含渭水校区教学楼实测点 + 公开北京/上海标准点，转换误差断言 ≤ 5 m 量级）；地图入库链与自动签到提交链共用 〔来源：ADR-0009 决策 4；GCJ-02 近似算法米级误差结论〕
- [X] **11 全屏通知契约**：`CheckInGuidance` 扩展 `postFullScreen(title, text, intent)` 变体——新 channel（`checkin_assist_fullscreen_channel`，IMPORTANCE_HIGH + fullScreenIntent）；Manifest 增 `USE_FULL_SCREEN_INTENT`；Android 14+ 渠道授权被拒 / 被系统降级时**自动回退现有横幅通知**（不静默）；弹出的全屏 Activity 提供「进 App 手动处理」与「本次忽略」两按钮 〔来源：L0 要点 15 + 假设 G（真机验证 A5'）〕
- [X] **12 鉴权头收敛策略**：轮询与自动提交请求维持**双发**（`x-session-id` + `Authorization: Bearer`，v130 现状）直至验收 A1' 首次真实端到端跑通，按实测日志（哪套头被接受 / 是否 401）收敛定稿并删冗余头；收敛结论回写 B5 文档 §6.3 〔来源：B5 §6.3 拦截器实锤（Bearer 仅 RMS 子系统）；v130 注释「待首次真实登录后按日志收敛」〕

### 部署与横切

- [X] **13 部署 / Manifest 变更清单**：+`USE_FULL_SCREEN_INTENT` 权限；+`osmdroid-android 6.1.20` 依赖（libs.versions.toml）；+WorkManager 依赖（`androidx.work:work-runtime-ktx`，现无）；无新 Service / Receiver（WorkManager 系统组件自动合并）；无 Room schema 变更；无 ProGuard 新 keep（osmdroid 官方规则内置，release 构建真机验证兜底） 〔来源：Manifest 现状探索；ADR-0009〕
- [X] **14 留痕契约**：自动引擎状态机每次迁移（发现→预检→闸→提交→结果）+ 轮询每拍 + WorkManager 每次唤醒全部走 `AppLogger` 落会话日志（现有导出链路零改动复用）；TAG 命名 `AutoCheckIn` / `Polling` / `KeepAlive` 三前缀，日志行含 rollcallId 便于链路串联 〔来源：L0 A6' / S4'；AppLogger session_logs 现有机制〕
- [X] **15 ADR 识别（L1 层无新 ADR）**：本层决策均不满足 ADR 三条件（双向门为主：间隔值 / deviceId 策略 / WorkManager 参数均可低成本改）；OSMDroid 若实测闸门不过而换路线 → 修订 ADR-0009 的首选候选行（轻量修订，非新 ADR） 〔来源：PROCESSING-RULES ADR 三条件核对〕

## 补充声明

<任何想补充的话……没有就留空。agent 处理时必读>完善通知机制，监听到签到消息就强通知

---

## 处理报告 · L1-contract W00（2026-10-27 处理）

### 摘要（落盘文件速览）

| 文件 | 动作 |
|---|---|
| `harness/design/checkin-assist-v3/L1-contract-checkin-assist-v3.md` | 新增（契约层全文：模块边界表 + §2.1–2.9 接口契约 + 选型表 + 部署清单 + ADR 识别） |
| `harness/design/checkin-assist-v3/L0-vision-checkin-assist-v3.md` | 更新（范围 4 丁块并入通知通道强触发） |

### 每题去向

- 要点 1–4（引擎边界 / 管线关系 / Result 契约 / deviceId）→ L1 §1 模块表 + §2.1–2.3
- 要点 5（轮询 30s + 窗口合并）→ §2.4
- 要点 6（token 捕获多信号）→ §2.5
- 要点 7（WorkManager 调度）→ §2.6
- 要点 8（校区感知节次表）→ §2.7
- 要点 9–10（OSMDroid + 转换器）→ §1 模块表 + §3 选型表
- 要点 11（全屏通知）→ §2.8（并吸收补充声明）
- 要点 12–14（鉴权头 / 部署 / 留痕）→ §2.9 + §4
- 要点 15（ADR 识别：无新 ADR）→ §5
- 补充声明（逐字）「完善通知机制，监听到签到消息就强通知」→ 新需求，方向明确小改动：并入 L1 §2.8 全屏触发场景② + L0 范围 4 丁块（NLS 命中签到且未自动完成 → full-screen；过会话去重防重复打扰）

### preview 统计

- 勾选采纳 15 / 留空不采纳 0 / 转正式题 0（无 W01）
- 全采纳率 15/15 = 100%（opt-in 关闭，护栏观测：L0 波 94.7%、L1 波 100%，连续全采纳未达 3 波阈值，暂不提示疲劳；L2 波若再全采纳将触发提示）

### 异常与逃生舱

- 无。补充声明为方向明确的新需求，直接修订落盘（未来得及深究的风险点：通知源 full-screen 与畅课原生通知同时弹的打扰感——已用会话去重约束，L2 文案细化时复核）。

### 下一波候选

- L2-build 候选题源：阶段拆分（先修发现链 → 再地图 → 后自动引擎？批次依赖）、OSMDroid 实测闸门的具体三步脚本、自动引擎 Result→动作映射文案表、全屏 Activity 与去重交互细节、回归锚单测清单、真机验证批次安排。

### 本层覆盖度（L1 骨架最小必含 6 项）

- ① 模块/边界与职责 ✓（§1 表）② 接口契约（含硬约束标注）✓（§2 全部）③ 全局选型 + 被否决项 ✓（§3 含否决理由）④ 部署运维 ✓（§4）⑤ ADR 识别（三条件核对）✓（§5：无新 ADR）⑥ 契约项声明 ✓（导览④）—— **6/6 全覆盖**
- W00 存在性检查 ✓（本层有 W00，无流程缺口）
