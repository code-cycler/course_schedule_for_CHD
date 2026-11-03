---
mode: feature
wave: 0
stage: L1-contract
created: 2026-11-03
status: archived
---

# 问卷 feature-qr-checkin-export-ui · L1-contract W00 · Preview（决策默认值 yes/no 速答）

> **作答规则**：opt-in 预勾选**开启**——有默认倾向的要点已预勾 `[x]`（勾 = 采纳默认）；**取消勾选（留空）= 不采纳** → 转 W01 深究；单向门永不预勾；本波不用 🤔。
>
> 默认来源标注于〔〕。

## 出题依据（契约层事实，均已核实）

- **ML Kit/CameraX 可得性复核通过**（本轮实测，2026-11-03）：阿里云镜像 `barcode-scanning:17.3.0` + `camera-{core,camera2,lifecycle,view}:1.6.2` 五 artifact 全 200——v4 L1 §3 选型维持，实测闸门维持三步（编译 → 真机拍码 → 相册识别）。
- **THU 协议事实**（源码精读）：QR 图 = URL（路径 `/j` 或 `/scanner-jumper`）+ `_p=` URL-encoded JSON 或 `p=` 紧凑格式（`key~value!` 分隔；QR_KEYS base36 十一键 0=courseId…3=data 4=rollcallId…；值前缀 `\x10`+base36 数字、`\x1A1`/`\x1A0` 布尔；转义 `\x1E`→`!`、`\x1F`→`~`）；兼容裸 JSON/percent-JSON/裸紧凑串；必需字段 rollcallId+data；data 形态 = 10 位 unix 秒 + 32 hex = 42 字符；真实样例 `https://ilearn.thu.edu.tw/scanner-jumper?_p=...` 在其 tests/fixtures。
- **v4 L1 已有契约**（继续有效，本轮增量修订）：§2.4 分型分发（引擎内详情预检）/ §2.5 提交体（`{data, deviceId}`，200 判定）/ §2.6 错误码文案族 / §2.7 双屏+深链+手动入口组 / §3 选型表。
- **代码现状**：NumberCodeSubmitter 模式（8s 单发不重试 + sealed Result + 文案族）可同构复制；CheckInAssistScreen 809 行 7 大块 + UiState 24 字段；Room v4（两表）；RollcallProbe 响应只落日志文本（无结构化存储）。

## 决策默认值清单

### A · 判型与解析器

- [x] **1 RollcallKind.QR 判据与优先级**：`source=="qr"`（ignoreCase）→ QR；优先级维持 v151 安全侧——number 证据最先（误判 NUMBER = 安全不提交），QR 次之，radar 最后；`type` 字段继续不参与判型；判据缺失落 UNKNOWN 保守〔v151 单源模式 + bundle 静态证据 + L0 要点 4〕
- [x] **2 QrPayloadParser = 纯 JVM 纯函数**：无 Android 依赖（可全形态矩阵单测）；输入 String（扫码/粘贴文本），输出 `sealed ParseResult { ParsedQrPayload(rollcallId, data, extras); Invalid(reason) }`；容错集按序尝试：完整 URL（任意 host，路径 `/j` 或 `/scanner-jumper`，query `_p=` 或 `p=`）→ 裸 JSON → percent-encoded JSON → 裸紧凑串〔THU qr_rollcall.py:277-336 + 出题依据〕
- [x] **3 紧凑格式解码规则**（THU 协议事实转写，自研实现）：URL-decode 后按 `!` 分段、`~` 分键值；key = base36 索引映射 QR_KEYS 十一键；值前缀 `\x10`=数字（base36 解析）、`\x1A1`/`\x1A0`=布尔、其余按字符串；转义 `\x1E`→`!`、`\x1F`→`~` 先还原再分段〔THU qr_rollcall.py:20-63 源码精读〕
- [x] **4 data 形态校验前置闸**：解析出的 data 必须匹配 `^[0-9]{10}[0-9a-f]{32}$`（42 字符）——不符 → `Invalid`，**零请求零额度**（与数字链 normalizeInput 前置闸同哲学）〔THU qr_remote_runtime.py:35 正则 + v151 模式〕
- [x] **5 AGPL 隔离**：解析器按上述协议规则**自研**，不复制 THU 代码文本；QR_KEYS 表与语法 = 协议事实〔ADR-0014 决策 6 + L0 不做清单〕

### B · 提交器与提交流

- [x] **6 QrCodeSubmitter 与 NumberCodeSubmitter 同构**：`PUT /api/rollcall/{id}/answer_qr_rollcall`，body `{data, deviceId}`（deviceId 复用 `checkin_device_id`）；Content-Type application/json + Cookie + X-Requested-With（v149 教训）；8s 超时禁重定向；**单发不重试**；sealed Result：Submitted / QrExpired（qr_code_expired + invalid_qr_create_time + invalid_create_time_hash）/ AlreadyClosed / Rejected(code) / Network / SessionExpired〔v151 NumberCodeSubmitter 模式 + v4 L1 §2.5/§2.6〕
- [x] **7 rollcallId 一致性警示**：深链带入 rollcallId 且与 QR 内容解析值不一致 → 预览页警示「二维码属于另一场签到」但允许提交（用户在场自行判断）；手动入口无上下文 → 以解析值为准〔拍码/粘贴场景差异推理——THU data 跨场通用但 rollcallId 绑定场次〕
- [x] **8 首次确认 = QrSubmitScreen 屏内对话框**：QR 提交都发生在前台屏（不像数字链在通知直输后台），首次提交弹 Material AlertDialog 风险确认（ADR-0008 措辞 + 「不再提示」），确认态落 DataStore `checkin_qr_submit_confirmed`——**不复用** NumberConfirmActivity（那是通知场景的后台拉起方案，改已验证代码无收益）〔ADR-0010 决策 3 + v151 先例的场景差异〕
- [x] **9 提交成功写会话去重 + 历史**：markSession（source=Manual，与自动链同 key）+ 历史表 record〔v151 performSubmitAndNotify 模式〕

### C · UI 契约（QrSubmitScreen / 通知 / 权限）

- [x] **10 QrSubmitScreen 结构**：拍码区（视觉优先位，相机预览 + 实时识别）/ 相册入口 / 粘贴入口三区；解析成功 → 预览卡（rollcallId + data 前 8 位脱敏 + 时效提示）；提交 → 结果态（成功/过期/失败文案族）；深链路由 `qr_submit/{rollcallId}`（courseHint 可选）〔v4 L1 §2.7 + L0 S1‴〕
- [x] **11 QR 引导通知**：PollingService QR 检出 → 挂老渠道 `checkin_assist_alert_channel`（荣耀坑 2 预防），点击深链 QrSubmitScreen；通知 id 绑 rollcallId；文案族 = 引导族「检测到二维码签到」（第三文案族扩展，`Skipped.QrDetected`）〔v151 NumberDetected 同构 + L0 要点 5〕
- [x] **12 拍码 = CameraX ImageAnalysis 流式帧 + ML Kit**（FORMAT_QR_CODE only）检出即停流回填预览；相册 = PickVisualMedia + `InputImage.fromFilePath` 静态识别；粘贴 = TextField + 即时解析反馈〔v4 L1 §3 选型表既定形态〕
- [x] **13 CAMERA 权限契约**：进入拍码区触发运行时申请；denied → 拍码区降级显示「相机权限未授予」+ 系统设置深链；相册/粘贴全程可用（零相机依赖）〔v4 L1 §3 权限设计 + L0 约束〕
- [x] **14 手动入口组**：签到辅助页「手动提交」入口（无 rollcallId 上下文时列出轮询发现的进行中签到供选择；轮询未运行则提示先连接畅课）〔v4 L1 §2.7 + L0 要点 21〕

### D · 数据体系（历史表 / 导出 / 探针样本）

- [x] **15 checkin_history 表 schema**：id(PK auto) / rollcallId / kind(NUMBER·RADAR·QR·UNKNOWN·MANUAL·SELF_REG 原文) / outcome(终态短码) / courseHint / channel(Auto·Manual·RemoteInput·Guidance) / errorCode / occurredAt(epoch millis)；**不存** cookie/坐标原文（敏感最小化，坐标只在 outcome 附注里存命中位置名）；迁移 v4→v5 前写 JSON 备份（既有纪律）；无容量上限（学期量级数百条）+ 用户可手动清空〔L0 范围·丁 + Room 迁移惯例〕
- [x] **16 写入点 = 四处统一经 CheckInHistoryRepository.record()**：PollingService 自动链终态分发处 / NumberCodeActionReceiver 提交后 / QrSubmitScreen 提交后 / QR·数字引导检出时〔单一写入口，防散落〕
- [x] **17 导出 JSON schema**：`{"format":"chd-checkin-export/1","exportedAt":…,"history":[…],"probeSamples":[…],"notificationLog":[…]}`；SAF `CreateDocument` 另存 + FileProvider 分享双通道〔L0 要点 10〕
- [x] **18 脱敏函数 = 纯函数三规则**：cookie/token 零字段（结构性排除，非运行时过滤）；坐标截断至小数 3 位（约百米级）；deviceId 前 8 位 + `…`；单测矩阵覆盖〔ADR-0014 决策 4 + L0 单向门细化〕
- [x] **19 ProbeSampleStore 新增**：探针采集时同步写结构化样本（rollcallId/端点/HTTP 状态/响应摘要/时间戳），文件 JSONL 环形 cap 100；导出时并入 probeSamples 节——探针数据从「日志文本」升级为「可分发结构化数据」〔L0 目标 2「完整数据」+ 现状 RollcallProbe 只落日志〕

### E · 页面重组与手册

- [x] **20 页面分区信息架构（框架级）**：①状态总览（畅课连接/轮询/自动签到/NLS 四状态芯片，一屏可见健康度）→ ②签到历史卡片（最近 10 条 + 查看全部 + 导出/分享按钮）→ ③使用手册入口 → ④畅课连接与轮询区（合并现设置区+轮询区）→ ⑤签到位置区（列表+选用）→ ⑥开发者选项（**默认折叠**：端到端测试通知/验证监听绑定/模拟触发/停止虚拟定位/畅课通知记录）——具体视觉与顺序 L2 细化，本层定分区框架与归属〔小波 Q2 裁决 + L0 范围·戊〕
- [x] **21 重复/过时入口真删清单（契约级）**：「每 30 秒查一次」过时文案（F014 遗留 TODO 项）删除换自适应间隔文案；其余删除项 L2 盘点后列清单进实现说明〔L0 破坏式更新授权 + TODO 遗留〕
- [x] **22 手册屏契约**：`ManualScreen` 静态数据结构 = 分区 → 条目（控件名/干什么用/什么时候点/结果是什么 四字段）；条目与页面控件一一对应（A4‴ 核对清单的数据基础）；内容文案 L2 编写；分区副文案 = 每分区标题下一句话〔小波 Q1/Q3 裁决〕
- [x] **23 UiState 扩展最小化**：新增字段仅限新功能所需（history 摘要/导出状态/手册不进 UiState——静态路由直达），避免 24 字段继续膨胀；分区折叠态用本地 state〔防状态对象继续劣化〕

### F · 测试契约

- [x] **24 单测面**：解析器全形态矩阵（THU fixtures 形态 + 真实样例 URL + 紧凑格式全值类型 + 转义还原 + 垃圾输入）；submitter 全错误族（mockwebserver，含 qr_code_expired/invalid_create_time_hash/not_found_qr_rollcall）；判型扩展矩阵（source="qr" 优先级/冲突）；历史 repository CRUD + 迁移锚；脱敏矩阵；紧凑格式编解码往返（自造样例 encode→decode）〔v4/v151 测试纪律〕
- [x] **25 UI 与真机链路不进单测**：Compose 层 + CameraX/ML Kit 真机行为 = A2‴/A3‴ 视觉与端到端验收（子代理视觉判读）〔L0 要点 14〕

## 补充声明

<任何想补充的话……没有就留空。agent 处理时必读>
（对话速答逐字转写，2026-11-03）：「无更改，继续」= 25/25 全部采纳默认。

---

## 处理报告（2026-11-03 · agent 追加）

### 摘要（落盘文件速览）

- [L1-qr-checkin-export-ui.md](../../design/qr-checkin-export-ui/L1-qr-checkin-export-ui.md)（模块边界表 14 行 + §1–§8 契约）

### preview 统计

- 勾选采纳 **25/25**（对话速答「无更改，继续」）/ 留空 0 / 转正式题 0 / 单向门 0（脱敏红线已在 L0/ADR-0014 定案，本轮仅细化）。
- 预勾统计：默认采纳 25 条（**取消默认率 0%，第二波零取消**——L2 波再零取消且无自定义修改将触发预勾退化警告，届时建议复核问卷质量或关闭开关）。

### 每题去向

1–5 → L1 §1/§2；6–9 → L1 §3；10–14 → L1 §4；15–19 → L1 §5；20–23 → L1 §6；24–25 → L1 §7；选型复核（出题依据）→ L1 §8。

### 异常 / 逃生舱 / 下一波候选

- 异常：无。逃生舱：无。
- 下一波候选（归 L2）：六批分批与依赖序、每批 DoD、视觉子代理验收清单口径、手册文案盘点批次、真删清单盘点、开发者选项区折叠实现选型（自己写 vs 第三方）、A2‴/A3‴ 真机执行序（依赖真实 QR 签到窗口的验收挂起策略）。
- 本阶段覆盖度：L1 骨架（模块边界/接口规格/schema/错误契约/UI 结构/测试契约/选型）全覆盖；动态盲点清零。
