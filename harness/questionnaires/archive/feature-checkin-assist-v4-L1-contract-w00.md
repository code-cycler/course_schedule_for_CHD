---
mode: feature
wave: 0
stage: L1-contract
created: 2026-10-29
status: archived
---
# 问卷 L1-contract W00 · Preview（决策默认值 yes/no 速答）· checkin-assist-v4

> **本波是 preview 预答层**（独立 wave 0）：把 AI 有明确默认倾向的决策点逐条列出，人只做 yes/no 速答。
>
> **作答规则**：
>
> - **预勾选 = opt-in 开关**（opt-in 默认关）：本波未启用预勾选，全部 `[ ]`，人逐条作答（勾 = 采纳默认按默认落盘）
> - **取消勾选（留空）= 不采纳** → 该要点转入 W01 单独拷问（出选项深究）
> - **单向门要点永不预勾**，强制人逐条显式勾选确认
> - 本波**不用 🤔**；真定不了 → 取消勾选即可，转 W01 深究
>
> 默认来源标注于〔〕。本层设计焦点已于 L0 层闸门问题中出示并经用户确认（2026-10-29）：探针器与追发时机接口契约、自动链分型分发改造点、兜底链 UI 骨架与导航契约、扫码/识别技术选型（含实测闸门）、提交体构造与错误码映射表。

## 出题依据（实测证据 + 现状契约）

1. **依赖实测（2026-10-29）**：ML Kit `com.google.mlkit:barcode-scanning` 阿里云 Google 镜像可得，最新 **17.3.0**（bundled 离线版，不依赖运行期网络）；CameraX `androidx.camera` 最新 **stable 1.6.2**（1.7.0-rc01 预发）；zxing-android-embedded **4.3.0 仅 Maven Central 可查、阿里云 public 镜像未确认**（项目 settings 配阿里云镜像，拉取走 central 直连有网络风险）；荣耀 SER-AN00 **GMS 包在位**（`com.google.android.gms` 已装——bundled ML Kit 本不依赖 GMS，此为双保险）。**编译兼容性未验证**（AGP 9.0 / Kotlin 2.0.21 / minSdk 28 / Compose BOM 2024.09.00 组合）→ 按项目惯例设 **L2 首批实测闸门**（对齐 v3 OSMDroid 三步闸门模式），闸门不过走备选链。
2. **代码现状契约**（Explore 实测）：`AutoCheckInEngine.handle(rollcallId, courseIdHint)` 顺序 = 总开关 → 去重 → lite 预检 → 位置闸 → PUT；结果态 `Submitted/Skipped.*/Failed.*`；`OngoingRollcall(rollcallId, courseId, rawFields)` 无类型字段；`PollingService` 发现后调 `autoEngine.handle(rollcallId, null)`；`FullScreenAlertActivity` 两按钮「进 App 手动处理 / 本次忽略」；`PermissionStatusRow` 权限状态行组件已在位。
3. **v3 L1 既有契约**（[L1-contract-checkin-assist-v3](../../design/checkin-assist-v3/L1-contract-checkin-assist-v3.md)）：§2.1 引擎骨架 / §2.2 结果态表 / §2.3 deviceId / §2.4 轮询节奏（v4 已修订注记：自适应间隔）/ §2.8 全屏通知（通知 id 绑 rollcallId）/ §2.9 鉴权与留痕（Cookie 全串 + followRedirects(false)）。
4. **畅课 2.16.1 路由表新端点**（静态校验）：`getStudentRollcalls: /api/rollcall/{id}/student_rollcalls`（学生自己的签到记录，探针第三变体候选）；详情 `GET /api/rollcall/{id}`（模型全字段）；`stop_qr_rollcall`/`stop_number_rollcall`（教师端，不涉学生）。
5. **L0 硬约束**（[L0-vision-checkin-assist-v4](../../design/checkin-assist-v4/L0-vision-checkin-assist-v4.md)）：探针只读 ≤ 3 次/rollcall、发现即追发、自适应间隔 30s/15s、数字/二维码自动链条件启动（假设 J/K）、兜底链无条件做、暴力猜测排除、失败测试纪律。

## 决策默认值清单

### 甲 · 探针器与类型解析（模块边界）

- [X] **1 探针器归属**：新类 `RollcallProbe` 放 `service/checkin/polling/` 包（与 TronClassPoller 同包），不建独立 `probe/` 子包——追发是轮询发现的内联回调动作，独立模块过度设计 〔v3 轮询包结构 + 克制原则〕
- [X] **2 探针端点三连**：① `GET /api/rollcall/{id}/lite`（全文）② `GET /api/rollcall/{id}`（详情，模型全字段——假设 J/K 主裁决源）③ `GET /api/rollcall/{id}/student_rollcalls`（本人签到记录，观察服务端如何记学生状态）——正好 3 次用满「≤ 3 次」上限 〔出题依据 4/5；路由表实测〕
- [X] **3 追发时序契约**：`PollingService` 在 `FoundCheckIn` 处理链内**异步 fire-and-forget** 发探针（每探针 10s 超时，互不阻塞、不阻塞自动链、失败仅留痕不重试）——发现即发但不挡主链 〔L0「发现即追发」+ v3 超时纪律〕
- [X] **4 自适应间隔实现点**：`PollingService.pollingLoop` 的 nextDelay 计算 = 上一拍存在未结束 rollcall ? 15s : 30s（rollcall 结束判定 = 列表响应中该 id 消失或探针显示已关闭；判定不确定时保守回 30s）〔L0 W01 Q1 + 轮询循环现状〕
- [X] **5 类型解析契约**：`OngoingRollcall` 增 `type: String?`（六枚举原文）/ `isRadar: Boolean?` / `isNumber: Boolean?`（服务端不下发即 null，不猜）；`rawFields` 继续保留原文 〔出题依据 2 + L0 范围·乙〕

### 乙 · 自动链分型分发（引擎改造）

- [X] **6 分型分发骨架**：`AutoCheckInEngine.handle` 增第二参 `type: RollcallType?`——type 已知时分发到三个提交器（radar 沿用现有链 / number / qr 新增）；type 未知（null）时**保守沿用现有雷达链**（现状行为不变，2.16.1 前向兼容）〔引擎现状 + 保守缺省〕
- [X] **7 分型后的闸序语义**：位置闸**仅 radar 类型**生效（number/qr 无坐标提交，位置库匹配跳过）；lite 预检**仅 radar 类型**需要（useBeacon 分叉只对雷达有意义）；number/qr 的码值闸新增——`number_code` 字段在响应中存在且非空才走自动，否则 `Skipped.CodeUnavailable` 回落兜底链 〔L0 假设 J/K 条件链 + 提交体无坐标实证〕
- [X] **8 提交体契约**：number = `PUT .../answer_number_rollcall` body `{deviceId, numberCode}`（numberCode 源 = 响应字段，string 原文）；qr = `PUT .../answer_qr_rollcall` body `{data, deviceId}`（data 源 = 探针响应字段，自动链）/ 码内容 JSON 解析（兜底链）；成功判定沿用 200 + 无错误键，增加 qr 的 `status==="on_call"` 校验 〔2.16.1 提交铁证 + v3 §2.1 模式〕
- [X] **9 错误码映射表（用户可读文案层）**：`wrong_number_code`→「码错误」（兜底链可重输，自动链回落）；`qr_code_expired`/`invalid_qr_create_time`/`invalid_create_time_hash`→「二维码已过期/无效」（可重拍）；`not_found_qr_rollcall`→「签到不存在」；`rollcall_already_closed`→「签到已结束」；`rollcall_device_already_in_use`→「设备已被其他账号使用」；其余沿用 v3 `Failed.Rejected(code)` 透传 〔2.16.1 错误码全表 + v3 §2.2〕
- [X] **10 结果态扩展**：`Skipped.CodeUnavailable`（新，number/qr 码值不可得）/ `Skipped.TypeNotSupported`（新，manual/bluetooth 等未支持类型显式跳过留痕）——下游动作均回落旧管线（强通知 + 兜底链入口）〔v3 §2.2 表扩展〕

### 丙 · 兜底链 UI 与导航

- [X] **11 双屏骨架**：`NumberCodeEntryScreen`（4 格码输入 + 提交按钮 + 结果反馈）与 `QrSubmitScreen`（三入口：拍码 / 相册 / 粘贴文本 + 解析预览 + 提交 + 结果反馈）两屏独立，不合一屏（输入形态差异大）〔v3 MapPickerScreen 单屏单一职责惯例〕
- [X] **12 深链直达**：full-screen 通知与普通强通知的 PendingIntent 带 `rollcallId + type` 深链到对应提交屏（`Screen.NumberCodeEntry("number_entry/{rollcallId}")` 等路由）；签到辅助页加「手动提交」入口组（无 rollcallId 时进列表选进行中签到）〔L0 S4'' + v3 §2.8 通知 id 绑 rollcallId〕
- [X] **13 兜底链与自动链开关的关系**：兜底链**不受 `autoSubmitEnabled` 总开关管**——用户在场手动点「提交」是显式意图，开关管的是「无人值守自动代发」；但兜底链提交沿用同一 deviceId、同一提交器与错误码映射（同风险同实现，只是触发源是人）〔开关语义 = 无人值守自动化；显式手动动作无需开关〕
- [X] **14 粘贴文本入口**：`QrSubmitScreen` 内 TextField 粘贴码内容 → `JSON.parse` 校验 + 提取 `rollcallId`/`data` → 预览（rollcallId + data 前 8 位脱敏）→ 提交；解析失败即时报「格式不是畅课二维码内容」——零新依赖，覆盖同学转发场景 〔2.16.1 QR JSON 实证〕

### 丁 · 识别与相机技术栈（选型 + 实测闸门）

- [X] **15 识别库选型 = ML Kit Barcode Scanning bundled 17.3.0**：离线（无运行期网络）、阿里云镜像实测可得、GMS 在位双保险、Google 维护活跃；被否决：zxing-android-embedded 4.3.0（镜像可得性未确认 + 维护弱 + 识别率低于 ML Kit）、云端识别 API（需网络+Key，违反免 Key 纪律）——**L2 首批实测闸门三步**（编译过 + 真机识别投影二维码 + 相册图识别），不过则退 zxing 备选链 〔出题依据 1 实测 + ADR-0002/0009 免 Key 精神〕
- [X] **16 相机栈 = CameraX 1.6.2 stable**（`camera-camera2` + `camera-lifecycle` + `camera-view`）：生命周期感知 + Compose 互操作（AndroidView 包 PreviewView）；被否决：Camera2 裸写（样板量大无增益）、已停更的 camera1 〔Maven 实测 stable + 生态惯例；编译兼容性并入 L2 闸门〕
- [X] **17 拍码实现形态 = CameraX ImageAnalysis 流式帧 + ML Kit 实时识别**（检测到 QR 即停流回填，不到拍照按钮）——标准扫码体验（对准即得）〔主流扫码 App 行为基线〕
- [X] **18 相册选图识别**：ML Kit `InputImage.fromFilePath` 静态识别（同库零增量）；选图入口 minSdk 28 适配：API 33+ 系统 PhotoPicker（`PickVisualMedia`）、API 28–32 回退 `ACTION_GET_CONTENT`——PhotoPicker 兼容库（`androidx.activity` 1.7+ 自带 `PickVisualMedia` 向下兼容）实为一套代码，L2 闸门一并真机验证 〔minSdk 28 项目事实 + androidx 兼容层〕
- [X] **19 CAMERA 权限链**：Manifest 声明 + 运行时申请（进拍码页时机触发）+ 拒绝时降级引导（`PermissionStatusRow` 模式沿用 + 跳系统设置深链）；相册/粘贴入口**零相机权限**（L0 已定后两者零相机依赖）〔项目权限设计规范（TODO 流程遗留）：运行时申请 + 外部设置页两类覆盖〕

### 戊 · 部署与横切

- [X] **20 部署变更清单**：Manifest +`CAMERA` + 两屏路由；`libs.versions.toml` +`mlkit barcode-scanning 17.3.0` +`camera-* 1.6.2`（compose BOM 零改动，装机前跑 `dependencyInsight` 复核依赖树——CLAUDE.md 坑 5）；ProGuard：ML Kit/CameraX 规则官方自带，release 构建真机验证兜底；APK 体积预估 +2–3 MB（bundled 模型，arm64 单架构）〔v3 §4 部署清单模式〕
- [X] **21 留痕契约沿用**：探针每次请求/响应（截断 4KB）、兜底链每次提交、自动链新分型路径全走 `AppLogger`，TAG `Probe`/`AutoCheckIn`/`ManualSubmit`，rollcallId 串联；cookie 永不入日志 〔v3 §2.9 + L0 探针纪律〕
- [X] **22 观察期文案契约**：数字/二维码自动链首次成功的结果通知带「观察期」提示（对齐 A2' 模式），连续两次后去除——观察期计数按类型独立存 DataStore 〔L0 A2'' + v3 grill Q3〕

## 补充声明

<任何想补充的话……没有就留空。agent 处理时必读>


---

## 处理报告 · L1-contract W00（2026-10-29，归档时追加）

### 摘要（落盘文件速览）

- L1 层文件：[harness/design/checkin-assist-v4/L1-contract-checkin-assist-v4.md](../../design/checkin-assist-v4/L1-contract-checkin-assist-v4.md)（新建）
- R1 事件复盘（W00 作答期间真实雷达签到触发，新数据驱动）：[R1-radar-skip-ambiguous-incident.md](../../design/checkin-assist-v4/R1-radar-skip-ambiguous-incident.md)
- L0 假设台账联动：H 行注记「2026-10-29 首次真实尝试未触达提交」
- TODO v4 节：courseHint 匹配桥 P0 + AppLogger 行长放宽 + 通知文案语义区分

### preview 统计

勾选采纳 22 / 留空不采纳 0 / 转正式题 0；全采纳率 100%（本 feature 第二波全采纳，累计两波——连续 3 波才触发疲劳顺勾提示，暂不提示但下波注意）；无单向门要点（识别选型/相机栈均为双向门）。

### 每题去向

- Q1–Q5（探针器归属/端点三连/追发时序/自适应间隔/类型解析）→ L1 §1 模块表 + §2.1/§2.2/§2.7
- Q6–Q10（分型分发/闸序语义/提交体/错误码映射/结果态）→ L1 §2.4/§2.5/§2.6 + §1 引擎改造行
- Q11–Q14（双屏/深链/开关语义/粘贴入口）→ L1 §2.8 + §1 UI 模块行
- Q15–Q19（ML Kit/CameraX/流式拍码/相册识别/CAMERA 权限链）→ L1 §3 选型表（含被否决列）+ §4 部署清单
- Q20–Q22（部署变更/留痕/观察期）→ L1 §4 + §2.9

### R1 事件驱动的契约增量（W00 外新增，均有数据实锤）

1. §2.3 courseHint 匹配桥：优先级反转（course_title 权威信息 > 节次推断）；规则经 W01 单题裁决冻结（规范化+剥尾缀）
2. §2.9 留痕加密度：引擎位置闸每级命中明细入日志（R1 只有一行结果、断点靠事后拉库推测的教训）
3. §2.1 前提修正：AppLogger 单行长度限制须先放宽至 ≥4KB
4. §2.6 文案语义纪律：Skipped（未能自动签到·原因）vs Failed（提交失败）不得混用

### W01 提问波（1 题小波，AskUserQuestion 直问，逐字转写）

**Q1 畅课 course_title → 本地课程/位置 tag 的匹配规则？**
- 用户答：「规范化+剥尾缀 (Recommended)」
- 处理：L1 §2.3 规则定稿（去空白 + 全半角括号统一 + 剥课程号尾缀 `(24ZY\d+\.\d+)` + 精确/前缀双级 + 多命中取最长 + R1 三对实证名单测锚）；打分制与两层瀑布否决留痕。

### 异常 / 逃生舱

无异常；无 🤔 触发。用户插话「这里不应该根据课程匹配教室然后再选定位置吗」经数据实锤（节次边界推断失败 + course_title 未使用）转为本波核心议题，问答已留痕上文。

### 下一波候选

- L2-build 层焦点（层闸门后）：批次拆分（探针批/匹配桥修复批/识别闸门批/兜底链批/自动链条件批/统一验收）+ 每批 DoD + 依赖链；ML Kit/CameraX 实测闸门三步落在哪批。

### 本阶段覆盖度

L1 骨架必含 ①模块/边界 ②接口契约 ③全局选型+被否决 ④部署运维 ⑤ADR 识别（无新 ADR，理由留痕）⑥导览契约项声明——6/6 全覆盖；动态盲点清零（R1 四项缺口全部契约化）。
