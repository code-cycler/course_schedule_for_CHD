# L1-contract-checkin-assist-v3.md · 签到辅助 v3 契约层

> **导览**
> ① 本层位置与职责：L1 契约层——跨实现阶段稳定的架构骨架：模块边界、接口契约、全局选型。
> ② 覆盖：新增三模块 + 改造五处现有的全部契约；不含分批拆分与 DoD（归 L2）。
> ③ 上下游依赖：继承 [L0-vision-checkin-assist-v3](./L0-vision-checkin-assist-v3.md) 验收 A1'–A7' 与边界清单（硬约束）；约束 L2 阶段拆分与实现。
> ④ **契约项声明**（下层硬约束）：§2 接口契约全表 + §3 选型定稿 + §4 部署变更清单 = L2 实现不得偏离；偏离须走回退协议修订本层。
>
> 决策来源：L1 W00 问卷（2026-10-27，15/15 全采纳 + 补充声明「完善通知机制，监听到签到消息就强通知」→ 并入 §2.8 全屏通知触发契约）；入口校准确认「新增三 + 改造五 / 自动引擎先走 / 无 schema 变更」框架。出题依据见 [归档问卷](../../questionnaires/archive/feature-checkin-assist-v3-L1-contract-w00.md)。

## 1 模块与边界

| 模块 | 新增/改造 | 职责（一句话） | 关键依赖 |
|---|---|---|---|
| `service/checkin/auto/AutoCheckInEngine` | **新增** | 单次签到「预检 lite → 闸（开关/去重/位置）→ 提交 PUT → 结果分发」同步状态机；不做发现、不做通知/Mock（回调给调用方） | TronClassPoller 同源的 OkHttp 栈、DataStore |
| `util/geo/CoordinateConverter` | **新增** | WGS-84 ⇄ GCJ-02 纯函数双向转换；地图入库链与自动提交链共用 | 无（JVM 可测） |
| `ui/screens/checkinassist/MapPickerScreen` | **新增** | 地图浏览 + 置点 + 坐标预览 + 回传 WGS-84 (lat, lng)；校区按钮 | OSMDroid 6.1.20 |
| `service/checkin/polling/PollingService` + `TronClassPoller` | 改造 | 间隔 60s→30s、窗口合并、每拍留痕、`FoundCheckIn` 后**先调自动引擎**、失败回落旧管线 | AutoCheckInEngine |
| `service/checkin/polling/ClassWindowScheduler` | 改造 | 节次窗口校区参数化（渭水现状值 / 本部待数据回退渭水）；窗口合并规则 | `Campus` 域模型 |
| `service/checkin/CheckInGuidance` | 改造 | 增 `postFullScreen` 变体 + 全屏 Activity + 降级回退横幅 | — |
| `ui/screens/checkinassist/TronClassConnectScreen` | 改造 | token 捕获多信号判定 + 连接成功即自动测试连接自检 | Poller |
| `util/` WorkManager 任务族（`KeepAliveWorker` 等） | **新增（归入改造清单外挂）** | 课前 10 分钟确保 PollingService 在位 + 窗内 15 分钟存活兜底 | androidx.work |

自动引擎与现有触发管线的关系（入口校准 + 要素 2）：轮询 `FoundCheckIn` → 先走自动引擎 → `Submitted` 只发结果通知不进旧管线；`Skipped.*` / `Failed.*` 回落 `CheckInTriggerCoordinator.onEvent` 旧链（强通知 + Mock + 引导原样复用）；**通知源触发永不进自动引擎**，但通知源命中签到时直接触发全屏强通知（§2.8）。

## 2 接口契约（硬约束）

### 2.1 AutoCheckInEngine

```kotlin
class AutoCheckInEngine(/* poller 同源 http, prefs, locationRepo, deviceIdProvider, deduper */) {
    suspend fun handle(rollcallId: String, courseIdHint: String?): AutoCheckInResult
}
```

- 输入：rollcallId + 可选 courseId（位置匹配辅助）；内部顺序 = `GET /api/rollcall/{id}/lite` 预检 → 闸（总开关 / 会话去重 / useBeacon / 位置匹配）→ `PUT` 提交（WGS-84 库存坐标经 `wgs84ToGcj02` 转换，body 全参数按 B5 §6.1）。
- 超时：单请求 10s；全链 30s 上限（超时按 `Failed.Network` 处理，不重试提交——`OutOfScope` 不换坐标重试，宁可降级不可乱试）。

### 2.2 AutoCheckInResult（sealed）

| 态 | 语义 | 下游动作（L2 细化文案） |
|---|---|---|
| `Submitted(submittedAt, courseHint, locationName)` | 提交成功 | 结果通知；不进旧管线。**通知与留痕附「位置名 + 坐标 + 与教室 tag 匹配依据」**（grill Q4：错配可追溯——签错位置比漏签更显眼，事后可查证） |
| `Skipped.SwitchOff` / `Skipped.BeaconNotSupported` / `Skipped.NoLocation` / `Skipped.DebouncedBySession` | 未尝试提交 | 回落旧管线（其中 `SwitchOff`/`DebouncedBySession` 静默，其余按 S2' 强通知 + Mock） |
| `Skipped.AmbiguousLocation(candidates)` | 未尝试提交（多候选位置无法唯一确定） | 回落旧管线交用户手选。**实现期修订（[v139] C4，2026-10-27）**：L1 原表未列此态，但位置闸复用 LocationSelection 存在 NeedManual 既有分支，无表示则语义缺口；下游动作与其它非静默 Skipped 一致，无行为变更 |
| `Failed.OutOfScope` / `Failed.Rejected(code)` / `Failed.Network` / `Failed.SessionExpired` | 提交失败 | 回落旧管线 + full-screen 强通知；`SessionExpired` 另停轮询待重连 |

### 2.3 deviceId（要素 4）

首次生成 UUID v4 存 DataStore key `checkin_device_id`，**永不变更**；不采集真实设备标识。服务端一设备一账号约束下稳定性优先；与真机畅课 deviceId 并存的风险由 L0 假设 H（验收 A2'）真机裁决。

### 2.4 轮询节奏（要素 5 + grill Q1/Q9）

> **v4 修订注记（2026-10-29）**：checkin-assist-v4 W01 Q1 裁决「固定 30s」→「自适应：无签到时段 30s + 发现 rollcall 存续期间 15s」（1 分钟级签到窗口下发现时延余量过紧，W00 补充声明用户疑虑驱动）。见 [v4 L0 范围·甲](../checkin-assist-v4/L0-vision-checkin-assist-v4.md)。下文「固定 30s」按此理解。

- 课时有窗内固定间隔 **30s**（60s→30s；配 10s 全链处理 = 签到发起后最坏 40s 内提交发出，L0 A3' 口径）；窗外 / 无课日零请求。
- 窗口合并：同课程连堂合并；相邻课时有窗间隙 ≤ 20 分钟合并为一窗。
- **窗口数据只认本地**（grill Q1）：课时有窗计算数据源 = Room 本地课表 + DataStore 学期/周次；`ensureScheduleCache` 的教务网络刷新从轮询链路剥离（同步归同步、轮询归轮询），教务 cookie 过期不影响窗口计算；本地课表为空（新学期未同步）时自停留痕，提示用户先完成一次课表同步。

### 2.5 token 捕获（要素 6）

TronClassConnectScreen 完成判定多信号（任一命中即落库）：① 页面跳变侦测（identity OAuth 回跳后）② `localStorage["token"]` 每 2s 轮询探测（最长 3 分钟）③ 手动「我已登录，尝试读取」按钮兜底。落库后**立即自动执行测试连接自检**并在连接页显示结果（成功 / 401 / 网络错误 + 响应摘要）。

### 2.6 WorkManager 任务族（要素 7）

- 每窗开始前 **10 分钟** OneTime「确保 PollingService 在位」（未运行则经 WorkManager 前台豁免路径 `startForegroundService` 拉起）；
- 窗内 Periodic **15 分钟**存活检查兜底（死了拉起）；
- 窗口数据源 = 校区感知节次表（§2.7）；无课日零任务；每次唤醒留痕（§2.9）。
- **轮询服务自检心跳**（grill Q6）：复用 NLS 心跳模式，PollingService 在课时有窗内每拍写心跳 DataStore key；超阈值（连续两拍缺失）App 内警示条提示——服务存活可见，死因可定位（L0 S4' 闭环）。已知限制：课中被杀的短窗口兜不住（WorkManager 15 分钟粒度，见 L0 风险节）。

### 2.7 校区感知节次表（要素 8）

`ClassWindowScheduler.inAnyClassWindow(campus, …)`：渭水 = 现有硬编码值；本部 = **待数据**（假设 I；未到位前本部课程回退渭水表不崩，到位后接 `Campus` 挂点）；地图初始视野同取校区中心（本部坐标亦待数据）。

### 2.8 全屏强通知（要素 11 + 补充声明「监听到签到消息就强通知」）

- 触发场景（两路，均先过会话去重，同一签到只强提醒一次）：① 自动引擎 `Skipped`（非静默态）/ `Failed.*` 回落旧管线时；② **通知通道（NLS）命中签到关键字且该签到未被自动完成时**——畅课通知走荣耀 LOW 优先级渠道、息屏无声，全屏升级是触达保底。
- **NLS 让位条件**（grill Q8）：自动签到开关开**且**轮询通道心跳健康（近期有拍点）时，NLS 命中签到只留痕不弹全屏（通知通道让位轮询主通道，双通道都活着时零打扰）；轮询心跳缺失（服务死 / token 失效）时 NLS 自动回位全屏。
- **通知 id 绑 rollcallId**（grill Q8）：同一 rollcall 的全屏 / 结果通知天然覆盖不叠加，防迟到畅课通知在 2 分钟去重窗过后重复弹全屏误导。
- 实现：`CheckInGuidance.postFullScreen(title, text, intent)`，新 channel `checkin_assist_fullscreen_channel`（IMPORTANCE_HIGH + fullScreenIntent）；Manifest 增 `USE_FULL_SCREEN_INTENT`；渠道授权被拒 / 被系统降级时**自动回退现有横幅**（不静默）；全屏 Activity 两按钮 =「进 App 手动处理」/「本次忽略」。
- 真机验证 = L0 验收 A5'（假设 G：不被 MagicOS 降级；降级则设置引导进警示条）。

### 2.9 鉴权头与留痕（要素 12 / 14）

- 鉴权头：轮询与自动提交维持双发（`x-session-id` + `Authorization: Bearer`）至 A1' 首次端到端跑通，按实测日志收敛定稿、删冗余、结论回写 B5 §6.3。**实测收敛提前完成（[v137] 2026-10-28，B5 §6.3 已回写）**：CHD 自建部署 /api = httpOnly `session` cookie 单通道（`Cookie` 全串 + `X-Requested-With`），x-session-id/Bearer 均 302；轮询已改并真机 200 自检通过；C4 自动提交链同通道（PUT 端点待 A2' 复验）。
- 留痕：自动引擎每次状态迁移 + 轮询每拍 + WorkManager 每次唤醒全走 `AppLogger` 会话日志（现有导出链路零改动）；TAG 前缀 `AutoCheckIn` / `Polling` / `KeepAlive`，日志行含 rollcallId 串联链路（L0 A6'/S4'）。**每拍日志附发现延迟对账字段**（grill Q5：`now − rollcall 开始时间`，若响应含开始时间），C6 验收以真实数据回归 L0 A3' 确定性口径。

## 3 全局选型

| 选型点 | 定稿 | 被否决（含理由） |
|---|---|---|
| 地图库 | **OSMDroid 6.1.20**（免 Key / WGS-84 切片 / Maven Central + 阿里云已验证存在；**未验证假设**：本项目 AGP 9.0 / Kotlin 2.0.21 / Compose 互操作表现 → **L2 首批实测闸门**：编译 + 真机渲染 + 点选回传三步；不过则退备选链） | 高德 / 百度 / 腾讯 SDK（Key 写 Manifest 可被反编译，ADR-0002/0009）；WebView 网页地图与系统 Intent = 备选链（交互割裂 / 回传不稳） |
| 后台调度 | **androidx.work:work-runtime-ktx**（系统通道前台豁免、15 分钟粒度够兜底用） | AlarmManager（v2 已否决：复杂易杀）；常驻前台服务（W01 否决：无课时段不占）；双进程互拉 / 1px Activity（黑名单维持） |
| HTTP / 通知 / 存储 | 复用现有：OkHttp（EamsClient 同栈）、NotificationCompat、DataStore、Room（零 schema 变更） | — |

## 4 部署运维（变更清单）

- Manifest：+`USE_FULL_SCREEN_INTENT`；无新 Service / Receiver（WorkManager 系统组件 manifest 自动合并）。
- 依赖：+`osmdroid-android 6.1.20`（libs.versions.toml）；+`androidx.work:work-runtime-ktx`。
- 无 Room schema 迁移；无 ProGuard 新 keep（osmdroid 规则内置；release 构建真机验证兜底）。
- 权限申请时机：`USE_FULL_SCREEN_INTENT` 为安装期声明权限（Android 14+ 用户可撤销渠道授权 → §2.8 降级回退）；`POST_NOTIFICATIONS` / 定位 / 通知使用权沿用现有申请链。

## 5 ADR 识别

- 本层无新 ADR（15 条决策均双向门，三条件不满足）。
- OSMDroid 实测闸门不过而换路线 → 轻量修订 [ADR-0009](../../../docs/adr/0009-map-pick-revisit.md) 首选候选行，非新 ADR。
