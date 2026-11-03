# L1-qr-checkin-export-ui.md · 契约层（QR 链 / 数据体系 / 页面重组 / 手册）

> **导览**
> ① 本层位置与职责：L1 契约层——模块边界、接口规格、数据 schema、错误处理契约、UI 结构契约；实现细节归 L2。
> ② 覆盖范围：判型扩展 / QrPayloadParser / QrCodeSubmitter / QrSubmitScreen 与通知 / 签到历史与导出 / 探针样本存储 / 页面六分区重组 / 手册屏 / 测试契约 / 选型复核。
> ③ 上下游依赖：以 [L0](./L0-qr-checkin-export-ui.md) 验收标准与不做清单为硬约束；对 v4 L1 既定契约（§2.4 分型分发 / §2.5 提交体 / §2.6 错误文案族 / §2.7 双屏深链 / §3 选型）做增量修订——判源从 type 改 source（v151 修正）、QrConfirm 走屏内对话框（场景差异）。
> ④ 契约项声明：本层全部接口签名与 schema = 全链硬约束。
>
> 决策来源：L1 W00 问卷（2026-11-03，**25/25 全采纳**，对话速答「无更改，继续」；opt-in 取消默认率 0%——第二波零取消，L2 波再零取消触发预勾退化警告）。出题依据（ML Kit/CameraX 可得性复核 5×200 实测、THU 协议事实、代码现状）见 [归档问卷](../../questionnaires/archive/feature-qr-checkin-export-ui-L1-contract-w00.md)。

## 模块边界表

| 模块 | 动作 | 职责 | 备注 |
|---|---|---|---|
| `service/checkin/polling/TronClassPoller` | 改造 | `RollcallKind` 增 `QR`；`rollcallKind()` 增 qr 分支 | 判据 `source=="qr"`（ignoreCase）；number 优先安全侧不变 |
| `service/checkin/auto/AutoCheckInResult` | 改造 | `Skipped.QrDetected` 终态 + 引导族文案 | 在 `is Skipped` 之前分支（NumberDetected 同构） |
| `service/checkin/auto/AutoCheckInEngine` | 改造 | `kind==QR` 分流：markSession + `QrDetected`（零请求） | 与 number 分流同位（去重后、token 前） |
| `service/checkin/qr/QrPayloadParser` | **新增** | 纯 JVM 解析器（§2） | 无 Android 依赖 |
| `service/checkin/qr/QrCodeSubmitter` | **新增** | 提交器（§3） | NumberCodeSubmitter 同构 |
| `ui/screens/checkinassist/QrSubmitScreen` | **新增** | 三入口提交屏（§4） | CameraX + ML Kit |
| `ui/screens/checkinassist/CheckInManualScreen` | **新增** | 手册屏（§6.3） | 静态数据结构 |
| `data/local/database/entity/CheckInHistoryEntity` + DAO + 迁移 4→5 | **新增** | 签到历史（§5.1） | 迁移前 JSON 备份 |
| `data/repository/CheckInHistoryRepository` | **新增** | 单一写入口 record() + 查询流（§5.2） | |
| `util/CheckInDataExporter` | **新增** | 导出 + 脱敏（§5.3–5.4） | SAF + FileProvider |
| `service/checkin/polling/ProbeSampleStore` | **新增** | 探针结构化样本 JSONL（§5.5） | cap 100 环形 |
| `ui/screens/checkinassist/CheckInAssistScreen` | 改造 | 六分区重组 + 折叠 + 历史卡片 + 手册入口（§6.1） | 破坏式更新 |
| `PollingService` | 改造 | QR 分支引导通知 + 深链 + 历史写入接线 | |
| `UserPreferences` | 改造 | `checkin_qr_submit_confirmed` key | |

## §1 判型扩展契约

- `RollcallKind = { NUMBER, RADAR, QR, UNKNOWN }`。
- `rollcallKind(source, isNumber, isRadar)` 判据优先级（v151 安全侧不变，QR 插入第二位）：
  1. `isNumber == true || source=="number"` → NUMBER（误判 NUMBER = 安全不提交）
  2. `source=="qr"` → QR
  3. `isRadar == true || source=="radar"` → RADAR
  4. else UNKNOWN（保守走现有雷达链，假设 R 风险窗口注记）
- `type` 字段继续不参与判型（恒 "another"）；rawFields 原文保留。
- 引擎分流：`kind==QR` → `markSession(event)` + `Skipped.QrDetected`（零请求，位置在会话去重检查后、baseUrl/token 检查前——引导不依赖网络凭据）。

## §2 QrPayloadParser 契约（纯函数）

```kotlin
sealed interface ParseResult {
    data class ParsedQrPayload(val rollcallId: String, val data: String, val extras: Map<String, String>) : ParseResult
    data class Invalid(val reason: String) : ParseResult
}
object QrPayloadParser { fun parse(raw: String?): ParseResult }
```

- **容错集按序尝试**：① 完整 URL（任意 host，路径 `/j` 或 `/scanner-jumper`，query 取 `_p=` → URL-encoded JSON 或 `p=` → 紧凑串）→ ② 裸 JSON → ③ percent-encoded JSON → ④ 裸紧凑串。
- **紧凑格式解码**（自研，AGPL 隔离）：URL-decode 后先还原转义（`\x1E`→`!`、`\x1F`→`~` 的转义语义在分段前处理——实现按「先转义还原后分段」或「分段时识别转义」二选一，以单测往返矩阵为准）→ 按 `!` 分段 → 每段 `~` 分键值 → key = base36 索引查 QR_KEYS 十一键（0=courseId 1=activityId 2=activityType **3=data** **4=rollcallId** 5=groupSetId 6=accessCode 7=action 8=enableGroupRollcall 9=createUser 10=joinCourse）→ 值前缀：`\x10`+base36 → 数字串还原；`\x1A1`/`\x1A0` → "true"/"false"；其余按原字符串。
- **data 前置闸**：`data` 必须匹配 `^[0-9]{10}[0-9a-f]{32}$`（42 字符）——不符 → `Invalid("data 格式非畅课二维码 token")`，零请求。
- **必需字段**：`rollcallId` 与 `data` 缺一 → `Invalid`；rollcallId 宽松保留字符串形态。
- 解析失败文案即时报「不是畅课二维码内容」（附 reason）。

## §3 QrCodeSubmitter 契约

- `PUT {base}/api/rollcall/{id}/answer_qr_rollcall`，body `{"deviceId":"…","data":"…"}`；headers：`Content-Type: application/json` + `Cookie` + `X-Requested-With`；8s 超时、禁跟随重定向；**单发不重试**（QR 无额度限制实证但纪律对齐——过期 data 重试无意义）。
- `sealed Result`：`Submitted` / `QrExpired`（code ∈ {qr_code_expired, invalid_qr_create_time, invalid_create_time_hash}）/ `AlreadyClosed`（rollcall_already_closed）/ `Rejected(code)`（含 not_found_qr_rollcall / rollcall_device_already_in_use / rollcall_unknown_student）/ `Network(msg)` / `SessionExpired`（302/401）。
- 文案族（notificationTitle/Text）：QrExpired =「二维码已过期或无效」+ 引导重拍/重贴（用户显式重试）；沿用 v4 L1 §2.6 其余映射；两族纪律（Skipped=「未能自动签到」/ Failed=「提交失败」）不破坏。
- **rollcallId 一致性**：调用方（QrSubmitScreen）在深链带 rollcallId 且 ≠ 解析值时显示警示「二维码属于另一场签到」——允许提交（在场用户自行判断）；手动入口以解析值为准。
- **首次确认（grill W01 Q1 修订）**：QrSubmitScreen 屏内 Material AlertDialog，**确认动作 = 提交动作**——点「确认并提交」直接连带已解析 data 发出（数字链 NumberConfirmActivity 续传模式同构，抢 data 秒级时效）；对话框文案极简（≤2 行 + 风险关键词）；确认态 DataStore `checkin_qr_submit_confirmed`（booleanPreferencesKey）。**不复用** NumberConfirmActivity（那是通知后台拉起方案，前台屏无必要）。
- 成功 → `CheckInDeduper.markSession(source=Manual)` + 历史 record；`QrExpired` → 屏内引导重拍（不自动重试）。

## §4 UI 契约（QrSubmitScreen / 通知 / 权限 / 手动入口）

- **QrSubmitScreen** 三区：拍码区（视觉优先：CameraX Preview + ImageAnalysis 流式帧 + ML Kit BarcodeScanner FORMAT_QR_CODE，检出即停分析回填）/ 相册入口（PickVisualMedia + InputImage.fromFilePath 静态识别）/ 粘贴入口（TextField + 输入即时解析反馈）。
- 解析成功 → 预览卡：rollcallId + data 前 8 位脱敏 + 「二维码有时效（秒级），请尽快提交」提示；提交 → 结果态（成功/过期/失败文案族 + 重试入口按错误类型）。
- 深链路由：`qr_submit/{rollcallId}?courseHint=`（通知与手动入口共用）。
- **QR 引导通知**：挂老渠道 `checkin_assist_alert_channel`（荣耀坑 2）；通知 id = `CheckInGuidance.notificationIdFor(rollcallId)`（同签到覆盖）；contentIntent 深链 QrSubmitScreen；标题「检测到二维码签到」+ courseHint；正文「点开拍码/粘贴二维码内容，App 代提交」。
- **CAMERA 权限**：进入拍码区触发运行时申请（`rememberLauncherForActivityResult`）；denied → 拍码区降级卡「相机权限未授予」+ 系统设置深链；相册/粘贴全程可用。
- **手动入口组（grill W01 Q8 修订）**：签到辅助页「手动提交」——数据源双兜底：进程内缓存优先（PollingService 最近发现列表），缓存空时查历史表「近 2h 内检出且无 Submitted 终态」的 rollcall 列表（条目标注「状态未知，可能已关闭」——签到关闭无服务端推送，文案管理过期预期）；点击进对应提交屏；两源皆空 → 提示先连接畅课。

## §5 数据体系契约

### 5.1 checkin_history 表（Room v4→v5）

| 列 | 类型 | 说明 |
|---|---|---|
| id | Long PK auto | |
| rollcallId | String | 索引 |
| kind | String | `RollcallKind.name`（闭集：NUMBER/RADAR/QR/UNKNOWN） |
| sourceRaw | String? | 服务端 source 原文（grill W01 Q7：判型证据保真，假设 R 裁决后可回溯当时取值；null 容忍） |
| outcome | String | 终态短码（SUBMITTED/SKIP_NUMBER_DETECTED/QR_EXPIRED/…） |
| courseHint | String? | 匹配课程提示 |
| channel | String | Auto/Manual/RemoteInput/Guidance |
| errorCode | String? | 服务端错误码 |
| occurredAt | Long | epoch millis，索引（查询按此倒序） |

- **不存** cookie/坐标原文（敏感最小化——雷达命中位置仅位置名入 courseHint/note 语义）；无容量上限 + 用户可清空。
- 迁移 4→5：建表；迁移前写 JSON 备份到 `filesDir/backup/`（既有纪律）。

### 5.2 写入口

四处统一经 `CheckInHistoryRepository.record(CheckInHistoryEvent)`：① PollingService 自动链终态分发处 ② NumberCodeActionReceiver 提交后 ③ QrSubmitScreen 提交后 ④ QR/数字引导检出时。查询：`recent(limit): Flow<List<…>>`、`all(): List<…>`（导出用）、`clear()`。

### 5.3 导出 schema（`chd-checkin-export/1`）

```json
{ "format": "chd-checkin-export/1", "exportedAt": 0, "appVersion": "…",
  "history": [ …checkin_history 行… ],
  "probeSamples": [ { "rollcallId": "…", "endpoint": "lite|detail|student|list", "httpStatus": 200, "responseDigest": "…", "occurredAt": 0 } ],
  "notificationLog": [ …TronClassNotificationRecord… ] }
```

- 通道：SAF `CreateDocument("application/json")` 另存 + FileProvider `ACTION_SEND` 分享（复用现有范式）。

### 5.4 脱敏函数（纯函数，单测矩阵）

1. cookie/token：**结构性零字段**（导出组装层不接触凭据，非运行时过滤）；
2. 坐标：截断至小数 3 位（约百米级）；
3. deviceId：前 8 位 + `…`；
4. **不脱敏清单（grill W01 Q5 用户裁决，ADR-0014 决策 4 补款）**：课程名/教室与位置名/老师名/rollcallId **原样保留**——实验价值优先，重识别风险由用户知情自担、分发对象人工把控；
5. responseDigest：探针响应摘要 ≤256 字符且过脱敏（无 Set-Cookie 形态串）。

### 5.5 ProbeSampleStore（grill W01 Q4 修订：完整响应）

- 探针采集点（RollcallProbe 各请求完成处）同步 append JSONL：`filesDir/probe_samples.jsonl`，环形 cap 100 条（超出删最旧）；
- 字段：rollcallId / endpoint / httpStatus / **responseFull（完整响应原文，脱敏后——响应体本就不含凭据，脱敏点只有课程名类字段且按 §5.4 规则 4 保留原样）** / responseDigest（≤256 字符，仅列表摘要显示）/ occurredAt；单样本体积上限沿用 logRaw 的 4KB 截断纪律（cap 100 × ~4KB ≈ 400KB 可接受）；
- 导出时整体并入 `probeSamples` 节——「完整数据」就位，假设 K/O/P 裁决材料（lite/detail/student 完整响应形态）可导出分发。

## §6 页面重组与手册契约

### 6.1 六分区信息架构（框架级，视觉顺序 L2 细化）

1. **状态总览**：畅课连接/轮询/自动签到/NLS 四状态芯片（一屏可见健康度，替代散落各区的开关状态重复）
2. **签到历史卡片**：最近 10 条（kind/outcome/时间/courseHint）+ 查看全部 + 导出（SAF）/分享按钮
3. **使用手册入口**：顶部按钮 → ManualScreen
4. **畅课连接与轮询区**：合并现「设置区」（自动打开畅课/Mock 时长/关键字）与「轮询通道区」为一个分组；过时文案真删（「每 30 秒查一次」→ 自适应间隔文案）
5. **签到位置区**：位置列表 + 选用（现状保留）
6. **开发者选项区**（**默认折叠**）：端到端测试通知 / 验证监听绑定 / 模拟触发 / 停止虚拟定位 / 畅课通知记录 / 位置导出导入 / 导出日志——装机核验与荣耀坑排查依赖，**藏不删**（小波 Q2）
- NLS 疑似未绑警示条维持顶部；权限状态区 6 行并入分区 4 或折叠（L2 定）。
- 其余「重复/过时」删除项 L2 盘点后列清单进实现说明（A4‴ 手册核对时同步）。

### 6.2 分区副文案

每分区标题下一句话（≤20 字）说明本区用途——手册集中原则的页面侧轻提示（小波 Q3）。

### 6.3 ManualScreen 手册屏

- 静态数据结构：`List<ManualSection>` → `ManualEntry(controlName, what, when, result)`（控件名/干什么用/什么时候点/结果是什么 四字段）；
- 条目与页面控件一一对应（A4‴ 清单核对数据基础）；内容文案 L2 编写（随实现盘点）；
- 路由独立屏（不进 UiState）。

### 6.4 UiState 扩展最小化

新增字段仅限：history 摘要（最近 N 条）/ 导出进行中标志 / 折叠区开闭（或用本地 state）。手册/深链目标屏不进 UiState。

## §7 测试契约

- **解析器**：全形态矩阵单测——THU fixtures 形态（真实样例 URL `scanner-jumper?_p=…`）+ 紧凑格式全值类型（数字/布尔/字符串/转义 `!`/`~` 往返）+ 裸 JSON + percent-JSON + 垃圾输入（空/非畅课 URL/缺字段/data 形态不符）+ 自造样例 encode→decode 往返。
- **提交器**：mockwebserver 全错误族（Submitted 断言路径/body/头 / QrExpired 三码 / AlreadyClosed / not_found_qr_rollcall / 302/401 SessionExpired / 500 无码 Rejected / 零 baseUrl / blank token 零请求）。
- **判型**：扩展矩阵（source="qr" → QR；number 冲突安全侧；type 不参与）。
- **历史**：repository CRUD + 迁移锚（v4→v5 备份生成）。
- **脱敏**：矩阵（坐标 3 位截断/deviceId 8 位/digest 长度与凭据零命中）。
- **UI/真机链路**不进单测 → A2‴/A3‴（子代理视觉验收）。

## §8 选型复核结论（本轮实测）

ML Kit `barcode-scanning:17.3.0` + CameraX `camera-{core,camera2,lifecycle,view}:1.6.2` 阿里云镜像五 artifact 全 200（2026-11-03 curl 复核）——v4 L1 §3 选型维持；实测闸门维持三步（① 入 toml 编译过 + dependencyInsight 复核 ② 真机拍码识别投影二维码 ③ 相册图识别），任一不过退 zxing-embedded 4.3.0 备选链。ProGuard 规则官方自带，release 构建真机验证兜底。
