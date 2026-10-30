# L1-contract-checkin-assist-v4.md · 签到辅助 v4 契约层

> **导览**
> ① 本层位置与职责：L1 契约层——跨实现阶段稳定的架构骨架：模块边界、接口契约、全局选型。
> ② 覆盖：探针器 + 类型解析 + 引擎分型分发 + 兜底链 UI/导航 + 识别与相机栈选型 + 部署横切；不含分批拆分与 DoD（归 L2）。
> ③ 上下游依赖：继承 [L0-vision-checkin-assist-v4](./L0-vision-checkin-assist-v4.md) 验收 A1''–A6'' 与边界清单（硬约束）；受 [R1 事件复盘](./R1-radar-skip-ambiguous-incident.md) 驱动新增 courseHint 匹配桥契约（匹配规则 W01 裁决）；约束 L2 阶段拆分与实现。
> ④ **契约项声明**（下层硬约束）：§2 接口契约全表 + §3 选型定稿 + §4 部署变更清单 = L2 实现不得偏离；偏离须走回退协议修订本层。
>
> 决策来源：L1 W00 问卷（2026-10-29，22/22 全采纳，补充声明空）。出题依据（依赖实测 GMS/ML Kit/CameraX/zxing、代码现状契约、2.16.1 路由表）见 [归档问卷](../../questionnaires/archive/feature-checkin-assist-v4-L1-contract-w00.md)。

## 1 模块与边界

| 模块 | 新增/改造 | 职责（一句话） | 关键依赖 |
|---|---|---|---|
| `service/checkin/polling/RollcallProbe` | **新增** | 发现 rollcall 后追发三只读探针（lite/详情/student_rollcalls）并全量落日志；不提交、不阻塞主链 | Poller 同源 OkHttp 栈 |
| `service/checkin/polling/TronClassPoller` | 改造 | `OngoingRollcall` 增 `type`/`isRadar`/`isNumber` 解析（null 容忍）；rawFields 保留 | — |
| `service/checkin/polling/PollingService` | 改造 | ① FoundCheckIn 处理链内 fire-and-forget 触发探针；② 自适应间隔（30s/15s）；③ courseHint 接线（R1 P0，匹配桥见 §2.3）；④ 引擎调用传 type | RollcallProbe、AutoCheckInEngine |
| `service/checkin/auto/AutoCheckInEngine` | 改造 | `handle` 增 type 参数分型分发（radar/number/qr 三提交器）；闸序按类型分化；新结果态 | 现有骨架不动 |
| `service/checkin/CourseTitleMatcher`（名暂定） | **新增（R1 引出）** | 畅课 `course_title` → 本地 Room 课表课程名模糊匹配，产出 courseHint（匹配规则 L1 W01 裁决后冻结） | Room 课表 |
| `ui/screens/checkinassist/NumberCodeEntryScreen` | **新增** | 4 格码手输 + 提交 + 结果反馈（兜底链·数字） | 引擎提交器 |
| `ui/screens/checkinassist/QrSubmitScreen` | **新增** | 拍码/相册/粘贴文本三入口 + 解析预览 + 提交 + 结果反馈（兜底链·二维码） | CameraX + ML Kit |
| `ui/screens/checkinassist/CheckInAssistScreen` | 改造 | 加「手动提交」入口组（无 rollcallId 时列进行中签到） | Poller |
| 通知链（`CheckInGuidance`/`FullScreenAlertActivity`） | 改造 | PendingIntent 带 `rollcallId + type` 深链到对应提交屏；歧义/失败文案语义区分（R1 #3） | 导航 |

与现有触发管线的关系（沿用 v3 §1 尾段）：自动链结果 `Submitted` 只发结果通知；`Skipped.*`/`Failed.*` 回落旧管线；**新增**：兜底链提交屏是旧管线的「进 App 手动处理」落地形态（用户点全屏通知直达提交屏，替代「进 App 后自己去找畅课」）。

## 2 接口契约（硬约束）

### 2.1 RollcallProbe（探针器）

- 端点三连（每个 rollcall 恰好 3 次，用满 L0 上限）：① `GET /api/rollcall/{id}/lite`（全文）② `GET /api/rollcall/{id}`（详情，模型全字段——假设 J/K 主裁决源）③ `GET /api/rollcall/{id}/student_rollcalls`（本人签到记录）。
- **触发基准（grill W01 Q5 定稿）：每 rollcall 生命周期一轮**——仅首次发现该 rollcallId 时发 3 连（rollcallId 维度探针去重表），后续拍（含去重拍）零探针；「进行中/已关闭」状态观察由轮询列表本身承担（列表在 = 进行中）。R1 实证同 rollcall 连续 6 拍 FOUND，按拍触发会击穿 ≤3 承诺（已否决：每拍全三连 / 首轮全三+后续 lite 单次）。
- 触发方式：`PollingService` 在 `FoundCheckIn` 处理链内**异步 fire-and-forget**（协程 launch，不 await）；每探针 10s 超时；失败仅留痕不重试；互不阻塞、不阻塞自动链。
- 留痕：每探针一条请求行（端点 + 状态码 + 耗时）+ 一条响应行（全文，受 4KB 截断上限）；TAG `Probe`；cookie 永不入日志。**前提修正（R1 #2）**：现有 AppLogger 单行长度限制须先放宽——放宽面仅「响应原文类」行（`logRaw` 专用通道，见 L2 D1；grill W01 Q9），常规行维持现状上限。
- 探针结果**不驱动任何动作**（纯观察，数据供假设裁决与后续版本决策）。**探针错误语义（grill W01 Q8 定稿）：纯留痕不分类**——任何探针失败（含 404/403/超时）不触发任何状态迁移；`SessionExpired` 的唯一判定来源 = 轮询主端点（`GET /api/radar/rollcalls`）的 302/401/403，探针永不污染该判定。
- **探针与引擎数据通道的边界（grill W01 Q2 定稿）**：探针保持纯观察身份；number/qr 自动链的 type 与码值由**引擎内同步详情预检**获取（§2.4），不经探针——探针与引擎预检各至多一次详情 GET，总请求量 ≤ 5 次/rollcall（列表轮询外：探针 3 + 引擎详情预检 1 + 提交 1）。

### 2.2 类型解析（TronClassPoller）

`OngoingRollcall` 增字段：`type: String?`（`number`/`radar`/`bluetooth`/`qr`/`manual`/`self_registration` 六枚举原文）、`isRadar: Boolean?`、`isNumber: Boolean?`——服务端不下发即 null，**不猜测不默认**；`rawFields` 原文保留（探针日志源）。解析键候选：`type`/`is_radar`/`is_number`（snake_case 兼容）。

### 2.3 courseHint 匹配桥（R1 P0，规则 W01 裁决；2026-10-29 R1 深挖后机制升级）

**优先级反转**（R1 修正版结论）：签到事件自带的 `course_title` 是**权威课程信息**（畅课明确告知本次点名属于哪门课），优先于「按时间猜课」的节次推断——匹配顺序 = **course_title 匹配（新，主）→ 节次推断（现有，兜底）**。R1 实证：14:00 节次边界推断无果 → effectiveHint null → 两级匹配无输入 → NeedManual(全部位置)；若 course_title 生效，wh 位置课程 tag「模式识别与机器学习 (一) (双语)(24ZY1820.01)」与畅课 title「模式识别与机器学习 (一) (双语)」前缀关系直接命中，本次签到本可自动完成。

- 输入输出契约：`CourseTitleMatcher.match(courseTitle: String): String?`（输出 = 本地课程名/位置课程 tag 体系的名，供 resolveLocationFor 作 effectiveHint）；匹配失败返回 null → 落到节次推断兜底（现状行为，不劣化）。
- **匹配规则定稿（L1 W01 裁决 2026-10-29：规范化 + 剥尾缀，否决打分制与两层瀑布——教务课名与位置 tag 同源同串，无模糊匹配实证需要）**：
  1. 双方规范化：去全部空白 + 全半角括号统一（`（）`→`()`）；
  2. 教务名/tag 侧剥离课程号尾缀（正则 `\(\d{2}[A-Z]{2}\d+\.\d+\)$`，如 `(24ZY1820.01)`）；
  3. 先精确比较（规范化+剥尾缀后 `==`），不中再前缀匹配（教务名以畅课 title 规范化结果为前缀）；多命中取最长（最具体）；
  4. 纯函数实现，R1 三对实证名（模式识别/数电/英文课全角括号）作单测锚。
- **单源匹配器收编（grill W01 Q1 定稿）**：`CourseTitleMatcher` 同时收编通知链——现有 `CourseHintExtractor`（原文双向 contains，R1 实证对带课程号尾缀课名必然失配：courseHint=null）重构为同匹配核心的壳层（只做通知文本预处理），轮询链与通知链共用一个匹配器；D1 批顺带落地（同根因双修，防「课程号尾缀」类坑修两次）。
- 修复后 `SKIP_AMBIGUOUS` 的出现条件回归为「course_title 与节次推断均无果」或「真多教室多位置并存歧义课」。

### 2.4 引擎分型分发（AutoCheckInEngine 改造）

```kotlin
suspend fun handle(rollcallId: String, courseIdHint: String?, type: String?): AutoCheckInResult
```

- type 已知 → 分发：`radar` 走现有链（总开关 → 去重 → lite 预检 → 位置闸 → PUT answer）；`number`/`qr` 走**引擎内同步详情预检**（grill W01 Q2 定稿：`GET /api/rollcall/{id}` 取 type + 码值——详情 = number/qr 的「lite」，与雷达链 lite 预检同构；不经探针）→ 码值闸（详情响应 `number_code`/`data` 字段存在且非空才自动，否则 `Skipped.CodeUnavailable` 回落兜底链）——**位置闸与 lite 预检仅 radar 生效**（number/qr 提交体无坐标、无 useBeacon 分叉）。
- type 为 null（服务端未下发）→ **保守沿用现有雷达链**（现状行为不变，前向兼容；grill W01 Q4 裁决维持 + 假设 O 显式化——lite 对 number/qr 的响应形态未验证，误提交前提「lite 200 且 useBeacon=false 对 number 成立」同未验证，风险窗口 = D1 装机至 D4 裁决间，A1'' 探针观察面裁决）。
- **回落按类型分流（grill W01 Q3 定稿）**：`radar` 的 `Skipped.*`/`Failed.*` 回落旧管线全链（强通知 + Mock）；`number`/`qr` 的回落 = 强通知 + 兜底链深链（**跳过 Mock**——虚拟定位对数字/二维码签到无意义，避免无意义前台服务）。L0「回落旧管线」表述按此理解为「按类型回落」。
- `manual`/`bluetooth` → `Skipped.TypeNotSupported`（显式跳过留痕，回落强通知）。
- 超时纪律沿用：单请求 10s、全链 30s、不重试提交。

### 2.5 提交体契约

| 类型 | 端点（PUT） | body | 成功判定 |
|---|---|---|---|
| radar | `/api/rollcall/{id}/answer?api_version=1.76`（现有） | `{deviceId, latitude, longitude, speed, accuracy, altitude, altitudeAccuracy, heading}`（GCJ-02，现状不动） | 200 + 无错误键 |
| number | `/api/rollcall/{id}/answer_number_rollcall` | `{deviceId, numberCode}`——numberCode 源：自动链 = 响应字段原文；兜底链 = 用户 4 格输入 join | 200 |
| qr | `/api/rollcall/{id}/answer_qr_rollcall` | `{data, deviceId}`——data 源：自动链 = 探针/响应字段；兜底链 = 码内容 JSON 解析（`rollcallId`+`data`）或粘贴文本解析 | 200 且 `status==="on_call"` |

deviceId 统一 `checkin_device_id`（v3 §2.3 沿用）；鉴权统一 Cookie 全串 + `X-Requested-With` + `followRedirects(false)`（v3 §2.9 沿用）。

### 2.6 错误码映射（用户可读文案层）

`wrong_number_code`→「签到码错误」（兜底链可重输；自动链回落）；`qr_code_expired`/`invalid_qr_create_time`/`invalid_create_time_hash`→「二维码已过期或无效」；`not_found_qr_rollcall`→「签到不存在」；`rollcall_already_closed`→「签到已结束」；`rollcall_device_already_in_use`→「设备已被其他账号占用」；`rollcall_unknown_student`→「不在该课程名单」；其余 `Failed.Rejected(code)` 透传。**文案语义纪律（R1 #3）**：`Skipped.*` 系通知标题 =「未能自动签到（原因）」，`Failed.*` 系 =「自动签到提交失败」——两类不得混用「失败」一词。

### 2.7 自适应轮询间隔

`pollingLoop` nextDelay = 上一拍列表存在未结束 rollcall ? 15s : 30s；rollcall 结束判定 = 该 id 从列表消失或探针显示已关闭；判定不确定保守回 30s（L0 W01 Q1 定稿，修订 v3 L1 §2.4，注记已加）。

### 2.8 兜底链 UI 契约

- 双屏：`NumberCodeEntryScreen`（4 格输入 + 提交 + 结果反馈）与 `QrSubmitScreen`（三入口 + 解析预览 + 提交 + 结果反馈）；
- 深链：通知 PendingIntent 带 `rollcallId + type` → 对应提交屏路由（`number_entry/{rollcallId}` / `qr_submit/{rollcallId}`）；签到辅助页「手动提交」入口组（无 rollcallId 时列出进行中签到）；
- **开关语义**：兜底链不受 `autoSubmitEnabled` 管（手动显式意图）；但提交走同一引擎提交器、同一 deviceId、同一错误码映射（同实现同风险，触发源是人）；**首次使用一次性风险确认**（grill W01 Q6 定稿）：兜底链首次提交前弹一次性对话框，明示与 ADR-0008 同措辞的「提交动作由本 App 代为完成，学术诚信与封号风险自担」+「不再提示」选项（确认态存 DataStore；独立于自动开关，一次性）——治理一致：任何代提交动作（无人值守或手动）都经过明示；
- 粘贴文本入口：TextField → JSON 校验 → 提取 `rollcallId`/`data` → 预览（rollcallId + data 前 8 位脱敏）→ 提交；解析失败即时报「不是畅课二维码内容」；
- 兜底链提交成功写去重记录（与自动链同 key，防同一签到重复提醒）。

### 2.9 留痕与观察期（横切）

- 留痕：探针（§2.1）+ 兜底链提交（TAG `ManualSubmit`）+ 引擎分型新路径（TAG `AutoCheckIn`）全走 AppLogger，rollcallId 串联；**引擎位置闸留痕加密度（R1 教训）**：course_title 匹配结果 / 节次推断结果 / effectiveHint 终值 / 两级匹配各级命中数与命中位置名 全部入日志——R1 只有 `SKIP_AMBIGUOUS(n=3)` 一行、断点定位靠事后拉库推测的教训不再重演；
- 观察期：数字/二维码自动链首次成功结果通知带「观察期」提示，连续两次后去除；**按类型独立计数**存 DataStore（对齐 L0 A2''）。

## 3 全局选型

| 选型点 | 定稿 | 被否决（含理由） |
|---|---|---|
| 识别库 | **ML Kit Barcode Scanning bundled 17.3.0**（离线无运行期网络；阿里云镜像实测可得；GMS 在位双保险；L2 首批实测闸门三步：编译过 + 真机识别投影二维码 + 相册图识别） | zxing-android-embedded 4.3.0（阿里云镜像可得性未确认 + 维护弱 + 识别率低；作为 ML Kit 闸门不过的备选链）；云端识别 API（需网络 + Key，违免 Key 纪律） |
| 相机栈 | **CameraX 1.6.2 stable**（camera2/lifecycle/view 三件套；生命周期感知 + Compose AndroidView 包 PreviewView；编译兼容性并入 L2 闸门） | Camera2 裸写（样板量大无增益）；camera1（停更） |
| 拍码形态 | **ImageAnalysis 流式帧 + ML Kit 实时识别**（检测到 QR 即停流回填） | 拍照后静态识别（多一步交互，体验差） |
| 相册选图 | **ML Kit `InputImage.fromFilePath` 静态识别** + `PickVisualMedia`（androidx 兼容层一套代码覆盖 API 28–36） | 自研选图（无必要） |
| HTTP/存储/通知 | 复用现有（OkHttp/DataStore/NotificationCompat），零 schema 变更 | — |

## 4 部署运维（变更清单）

- Manifest：+`CAMERA`；+两屏路由（无新 Service/Receiver）。
- `libs.versions.toml`：+`com.google.mlkit:barcode-scanning:17.3.0`；+`androidx.camera:*:1.6.2`（compose BOM 零改动；装机前 `dependencyInsight` 复核依赖树——CLAUDE.md 坑 5）。
- AppLogger 单行长度上限放宽至 ≥ 4KB（探针响应全文的前提，R1 #2）。
- ProGuard：ML Kit/CameraX 官方规则自带；release 构建真机验证兜底。
- APK 体积预估 +2–3 MB（bundled 模型，arm64 单架构）。
- 权限申请时机：CAMERA 运行时申请（进拍码页触发）+ 拒绝降级引导（PermissionStatusRow 模式 + 系统设置深链）；相册/粘贴入口零相机权限。

## 5 ADR 识别

- 本层 22 条决策均双向门（选型可换、参数可调、UI 可改），ADR 三条件不满足，无新 ADR。
- ML Kit 实测闸门不过而退 zxing → 轻量修订本层 §3 选型表，非新 ADR（对齐 v3 OSMDroid 先例）。
- R1 复盘的 courseHint 缺口修复 = v3 C4 实现 bug 修正，非架构决策，不入 ADR（证据链留 [R1 文档](./R1-radar-skip-ambiguous-incident.md)）。
