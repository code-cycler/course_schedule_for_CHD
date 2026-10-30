# L2-build-checkin-assist-v4.md · 签到辅助 v4 构建层

> **导览**
> ① 本层位置与职责：L2 构建层——分几步建、每步做什么、何时算完。
> ② 覆盖：五批 D1–D5 阶段拆分、每批详细设计与 DoD、横切纪律。
> ③ 上下游依赖：受 [L1-contract](./L1-contract-checkin-assist-v4.md) §1–§5 硬约束（偏离走回退协议）；验收对齐 [L0](./L0-vision-checkin-assist-v4.md) A1''–A6''；[R1 复盘](./R1-radar-skip-ambiguous-incident.md) 驱动 D1 P0 内容。
> ④ **契约项声明**：§2 每批 DoD = 验收硬约束；§1 依赖链 = 实施顺序硬约束。
>
> 决策来源：L2 W00 问卷（2026-10-29，17/17 全采纳，补充声明空）。出题依据见 [归档问卷](../../questionnaires/archive/feature-checkin-assist-v4-L2-build-w00.md)。实现迭代号 **v148 起**。

## 1 阶段拆分

| 批 | 内容 | 依赖 | 预估 |
|---|---|---|---|
| **D1 探针+匹配桥修复（P0）** | 行长放宽 + 类型解析 + RollcallProbe 三连 + 自适应间隔 + CourseTitleMatcher + PollingService 接线 + 引擎留痕加密度 + 文案语义 | 无（最优先，抢在下次真实点名前装机） | 中（1 天） |
| **D2 识别栈实测闸门** | ML Kit 17.3.0 + CameraX 1.6.2 入 toml，闸门三步（编译 → 真机拍码 → 相册识别） | 无代码依赖（可与 D1 并行开发，装机序列在 D1 后） | 小（0.5 天 + 闸门风险） |
| **D3 兜底链** | 双提交屏 + 三入口 + 深链导航 + 手动入口组 + ManualSubmit 留痕 + 错误码文案 + 去重写入 | D2 闸门过 | 中（1–2 天） |
| **D4 自动链条件扩展** | 分型分发 + number/qr 提交器 + 码值闸 + 观察期计数 + mockwebserver 扩展（J/K 均败则缩为 TypeNotSupported 小改） | D1 探针数据裁决假设 J/K（等下次真实签到） | 大（2–3 天 + 等课堂 A2''） |
| **D5 统一验收** | A1''–A6'' 全表 + 假设 H/M/N 定稿 + B5 补记 2.16.1 增量 + DESIGN §7¾ 补记 v4 + 文档回链 | 全部 | 验收等待期 |

**开工前置**：无（工作区干净，git status 仅未跟踪目录；v3 式遗留混批问题不存在）。

## 2 每批详细设计与 DoD

### D1 · 探针+匹配桥修复（P0 首批）

设计：① `AppLogger` 新增 `logRaw` 专用通道——**仅「响应原文类」行放宽至 4KB 上限**（grill W01 Q9：常规日志行维持现状上限，防内存缓存与导出体积无意义放大；截断标记保留）；② `TronClassPoller` 解析 `type`/`is_radar`/`is_number`（null 容忍，键候选 snake/camel）；③ 新类 `RollcallProbe`（L1 §2.1：lite + 详情 + student_rollcalls 三连，fire-and-forget，10s 超时，每 rollcall ≤ 3 次硬上限，全量留痕 TAG `Probe`，cookie 永不入日志）；④ `PollingService` 自适应间隔（上一拍有未结束 rollcall ? 15s : 30s，判定不确定保守 30s）+ course_title 接线（`CourseTitleMatcher.match(courseTitle)` 优先、节次推断降兜底）；⑤ `CourseTitleMatcher` 纯函数（L1 §2.3 规则：去空白 + 全半角括号统一 + 剥课程号尾缀 `\(\d{2}[A-Z]{2}\d+\.\d+\)$` + 精确/前缀双级 + 多命中取最长）；⑥ 引擎位置闸留痕加密度（course_title 匹配结果 / 推断结果 / effectiveHint / 两级命中数与位置名）；⑦ 通知文案语义区分（`Skipped.*` =「未能自动签到（原因）」，`Failed.*` =「自动签到提交失败」）。

**DoD**：编译三件套（`./gradlew test` 全绿零破坏 + lintDebug + assembleDebug）+ 新增单测全绿（CourseTitleMatcher R1 三对锚 + 类型解析 + 探针触发上限（第 4 次请求不发）+ 间隔两档 + 文案语义）+ **装机即验**（真机「测试连接 + 模拟触发」无回归；装机纪律 `--stop && clean` + `verify_apk.sh`）+ 下次真实签到留痕结构预检查（日志模板先行）+ **链路可见性核验口径**（grill W01 Q10：下次任意真实点名后，日志可回答「effectiveHint 是什么 / course_title 匹配与两级匹配各命中多少 / 终态为何」——验收与场景解耦，任何点名可验；「同场景应 Auto(wh)」降为期望注记而非 DoD 本体）——探针数据正式裁决留 D5，D1 装机当天起采集即开始（A1'' 前半）。真机窗口：本批装机后必须连真机走一遍连接流程。

### D2 · 识别栈实测闸门

设计：批内第一件事 = 三步闸门——① `libs.versions.toml` 加 `com.google.mlkit:barcode-scanning:17.3.0` + `androidx.camera:*:1.6.2`，编译过 + `dependencyInsight` 复核依赖树（CLAUDE.md 坑 5）；② 真机拍码识别投影二维码（相机流式帧 → ML Kit → 回填）；③ 相册选图识别（`PickVisualMedia` + `InputImage.fromFilePath`）。三步全过才进 D3；任一不过 → 停批、退 zxing 备选链、轻量修订 L1 §3 选型表。

**DoD**：闸门三步全过留证（编译输出 + 真机识别日志/截图）；不过 → 备选链重估记录进处理留痕。

### D3 · 兜底链

设计：① `NumberCodeEntryScreen`（4 格输入 + 提交 + 结果反馈）；② `QrSubmitScreen`（拍码（D2 闸门栈）/ 相册 / 粘贴文本三入口 + JSON 解析预览（rollcallId + data 前 8 位脱敏）+ 提交）；③ 深链路由（`number_entry/{rollcallId}` / `qr_submit/{rollcallId}`，通知 PendingIntent 带 type）；④ 签到辅助页「手动提交」入口组（无 rollcallId 时列进行中签到）；⑤ ManualSubmit 留痕 + 错误码文案映射（L1 §2.6）+ 提交成功写去重（与自动链同 key）。

**DoD**：编译三件套 + mockwebserver 模拟 number/qr 端点全链单测（成功 / `wrong_number_code` / `rollcall_already_closed` / `qr_code_expired` / `invalid_create_time_hash` / `rollcall_unknown_student`）+ **真机 A3''**（每入口一次端到端走通 + 数字错误顺带观察记录假设 L——手输故意错一次 → 服务端反应入日志 → 再输正确码成功）。真机窗口：在场任意时点（手动触发不依赖真实点名）。

### D4 · 自动链条件扩展（假设 J/K 裁决后启动）

设计：① `AutoCheckInEngine.handle` 增 type 参数分型分发（L1 §2.4：radar 现状链 / number/qr **引擎内同步详情预检**取 type+码值（grill W01 Q2：与雷达 lite 同构，不经探针）→ 码值闸；位置闸与 lite 仅 radar；type=null 保守回雷达链——假设 O 裁决前风险窗口注记）；② number/qr 提交器（L1 §2.5 提交体与成功判定，qr 加 `status==="on_call"` 校验）；③ 观察期按类型独立计数（DataStore）；④ mockwebserver 扩展（分型闸序 + 观察期计数单测）。**启动条件 = A1'' 探针数据**：响应下发 `number_code`（J）→ number 自动链；可获取 QR `data`（K）→ qr 自动链；均不下发 → 本批缩为「`TypeNotSupported` 显式留痕」小改（number/qr 命中时正确跳过回落兜底链，不误走雷达链）。

**DoD**：编译三件套 + 分型闸序单测（type=null 保守 / number 码值闸缺失 `Skipped.CodeUnavailable` / qr 无位置闸）+ 观察期计数单测 + **A2'' 首验在场**（连续两次真实成功 + 观察期文案，时序不可控先出批后补验）。真机窗口：需真实数字/二维码点名（等课堂）。

### D5 · 统一验收

| 验收 | 裁决方式 |
|---|---|
| A1'' 探针端到端 | D1 装机后的首次真实签到响应全量日志，回答假设 J/K |
| A2'' 自动链（D4 条件启动后） | 数字/二维码各连续两次真实成功（A2' 观察期模式） |
| A3'' 兜底链 | D3 DoD 已覆盖，D5 复核（含数字错误观察 = 假设 L 裁决） |
| A4'' 必然失败测试 | A2'/A2'' 首验通过后的在场点名执行（成功先行；错误坐标 = 不关联教室的远坐标位置；≤1 次/场景）= 假设 M 裁决 |
| A5'' 回归 | `./gradlew test` 全绿零破坏 |
| A6'' 自适应间隔 | 导出日志拍点差分两档（30s/15s） |

收尾动作：假设 H/M/N 台账定稿 + B5 补记 2.16.1 校验增量（四端点/提交体/类型枚举/错误码全表/模型字段——出处 R1 归档问卷出题依据）+ DESIGN.md §7¾ 补记 v4 + CONTEXT/ADR 回链检查 + TODO 勾销。

## 3 横切纪律（每批硬 DoD）

1. `./gradlew test` 全绿且现有用例零破坏；
2. `lintDebug` + `assembleDebug` 过；
3. 批内新增单测全绿；
4. 真机验证清单执行——无真机数据的场景用 mockwebserver / 模拟通知替代并注明（DoD 模板两条前置沿用）；
5. 装机纪律：`./gradlew --stop && ./gradlew clean assembleDebug` + `bash scripts/verify_apk.sh` 三查；D2 加依赖后跑 `dependencyInsight` 复核依赖树（compose BOM 零改动）。
