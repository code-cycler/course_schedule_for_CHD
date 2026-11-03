# L2-build-qr-checkin-export-ui.md · 构建层（六批 E1–E6 + 横切纪律）

> **导览**
> ① 本层位置与职责：L2 构建层——批次拆分、依赖序、每批详细设计与 DoD、横切纪律。
> ② 上下游依赖：以 [L0](./L0-qr-checkin-export-ui.md) 验收标准（A1‴–A6‴）与 [L1](./L1-qr-checkin-export-ui.md) 接口契约为硬约束。
> ③ 开工线程模型（单线程/worktree）由收尾面板裁决，本层不预设。
>
> 决策来源：L2 W00 问卷（2026-11-03，**20/20 全采纳**，对话速答「继续」；第三波零取消触发预勾退化边缘警告——L0 波有实质编辑、L1/L2 两波纯速答，见处理报告）。出题依据见 [归档问卷](../../questionnaires/archive/feature-qr-checkin-export-ui-L2-build-w00.md)。

## 批次总表

| 批 | 内容 | 依赖 | 规模 |
|---|---|---|---|
| **E1 识别栈实测闸门** | ML Kit 17.3.0 + CameraX 1.6.2 入 toml，闸门三步（编译+dependencyInsight → 真机拍自造测试图 → 相册识别） | 无 | 小（0.5 天 + 闸门风险） |
| **E2 后端先行** | QrPayloadParser + QrCodeSubmitter + ProbeSampleStore + 历史表迁移 4→5 + Repository + 判型扩展（RollcallKind.QR） | 无代码依赖（可与 E1 并行开发，装机序列在 E1 后） | 中（1 天） |
| **E3 UI 与接线合批** | QrSubmitScreen 三入口 + 深链 + 首次确认 + 手动入口组 + PollingService 判型接线 + 引导通知 | E1 闸门过 + E2 | 大（1–2 天） |
| **E4 导出链** | CheckInDataExporter（SAF+分享）+ 脱敏 + 历史卡片 UI | E2（历史/样本数据源） | 中（0.5–1 天） |
| **E5 页面重组 + 手册** | 六分区破坏式重组 + 折叠 + 真删盘点 → 手册条目 + 分区副文案 | 全功能定型（E3/E4） | 中（1 天） |
| **E6 统一验收** | A1‴–A6‴ 全表 + 视觉验收统一轮 + 文档回填 + 挂起项清单 | 全部 | 验收等待期 |

## 每批详细设计与 DoD

### E1 · 识别栈实测闸门

设计：① `libs.versions.toml` 增 `com.google.mlkit:barcode-scanning:17.3.0` + `androidx.camera:*:1.6.2`（core/camera2/lifecycle/view 四件），编译过 + `./gradlew :app:dependencyInsight --dependency androidx.camera`（CLAUDE.md 坑 5 复核）；② **自造 QR 测试图**（按 THU 协议形态本地生成：`_p=` URL-encoded JSON 与紧凑格式各若干——含合法 data 形态），打印或副屏显示，真机拍码识别（CameraX 流式帧 → ML Kit → 回填文本）；③ 相册选图识别（PickVisualMedia + InputImage.fromFilePath）。

**DoD**：三步全过（编译/拍码回填正确文本/相册识别正确）；任一不过 → 停批、退 zxing-embedded 4.3.0 备选链、轻量修订 L1 §8（非新 ADR）；`assembleDebug` + `verify_apk.sh` 三查过；现有 350 单测零破坏。真机窗口：本批必须连真机。

### E2 · 后端先行（纯 JVM）

设计：① `QrPayloadParser`（L1 §2：容错集四形态按序 + 紧凑格式自研解码 + data 正则前置闸）；② `QrCodeSubmitter`（L1 §3：单发不重试 + sealed Result 全错误族 + 文案族）；③ `ProbeSampleStore`（JSONL 环形 cap 100，RollcallProbe 各请求完成处 append）；④ `checkin_history` 表 + DAO + 迁移 4→5（前写 JSON 备份）+ `CheckInHistoryRepository`（record/recent/all/clear）；⑤ `RollcallKind.QR` + `rollcallKind()` 判据扩展 + `Skipped.QrDetected` 终态与文案；⑥ `UserPreferences` 增 `checkin_qr_submit_confirmed`；⑦ Koin 注册。

**DoD**：编译三件套 + 新增单测全绿（解析器全形态矩阵含自造样例 encode→decode 往返 + 紧凑格式全值类型/转义；submitter mockwebserver 全错误族；判型扩展矩阵；repository CRUD + 迁移锚；样本 store 环形截断）；**AGPL 隔离自检**（与 THU 本地副本代码文本比对，无连续相同文本段，结果记实现说明）；AGP/依赖零新增（E1 已入）。真机窗口：无（纯 JVM）。

### E3 · UI 与接线合批

设计：① `QrSubmitScreen`（L1 §4：拍码区视觉优先 + 相册 + 粘贴 + 解析预览卡 + rollcallId 一致性警示 + 首次确认对话框 + 结果态 + QrExpired 引导重拍）；② 深链路由 `qr_submit/{rollcallId}?courseHint=`；③ 手动入口组（签到辅助页「手动提交」列进行中签到）；④ `PollingService` 判型接线（kind==QR → 引擎 QrDetected → 引导通知挂老渠道 + 深链，handledByAuto 不回落 Mock）+ 历史写入接线（四处之一）；⑤ QrCodeSubmitter 提交成功 markSession + 历史。

**DoD**：编译三件套 + 新增单测（引擎 QR 分流矩阵：零请求/markSession 防重拍/开关先于分型/UNKNOWN 不回归；通知文案族）；装机纪律 + NLS Live 复查（失绑即 adb 恢复）；**A2‴ 可控部分**（自造 QR 测试图走拍码/相册/粘贴全流程至提交按钮按下 + 预览/警示/确认对话框四要素）；**视觉验收时点 1**（QrSubmitScreen 多态截图 → 子代理判读，清单从 L1 §4 派生随批定稿）；A1‴ 模拟触发段（QR 引导链真机走通：通知恰一次/无 404/不回落 Mock）。真机窗口：本批必须连真机。

### E4 · 导出链

设计：① `CheckInDataExporter`（L1 §5.3：`chd-checkin-export/1` schema + SAF CreateDocument + FileProvider 分享）；② 脱敏函数（坐标 3 位截断/deviceId 8 位/responseDigest ≤256 且无凭据形态；cookie/token 结构性零字段）；③ 历史卡片 UI（最近 10 条 + 查看全部 + 导出/分享按钮）。

**DoD**：编译三件套 + 脱敏矩阵单测（凭据零命中/截断精度/digest 长度）+ schema 序列化单测；**A5‴ 真机闭环**：另存 + 分享各一次走通 + 导出文件 grep 核验（无 cookie/token 串、坐标模糊、deviceId 脱敏）；历史卡片视觉随 E5 统一轮。真机窗口：本批必须连真机（导出闭环）。

### E5 · 页面重组 + 手册（一批两步）

设计：**第一步重组**——① 六分区信息架构落地（状态总览四芯片/历史卡片/手册入口/连接与轮询合并区/位置区/开发者选项默认折叠）；② 开发向按钮迁入折叠区（端到端测试/验证监听绑定/模拟触发/停止虚拟定位/畅课通知记录/位置导出导入/导出日志）；③ 真删清单盘点（过时文案「每 30 秒查一次」等 + 重复入口——盘点结果列实现说明）；④ NLS 警示条维持顶部、权限六行归并（L2 现场定）；⑤ 分区副文案（每区一句 ≤20 字）。**第二步手册**——按重组后实际控件盘点写 `ManualScreen` 条目（controlName/what/when/result 四字段，L1 §6.3 schema）。

**DoD**：编译三件套 + 全量单测零破坏；**A3‴ 视觉验收时点 2**（六分区/折叠态/副文案/手册屏截图 → 子代理判读 + 修复环）；**A4‴ 手册完整性**（条目与控件一一对应清单核对）；**功能冒烟清单（grill W01 Q9 新增，重组批的风险对价）**：① 模拟触发管线走通（通知→识别→Mock）② 位置选用与立即触发 ③ 位置导出导入 ④ 导出日志 ⑤ 轮询开关与测试连接 ⑥ QR 引导链（模拟触发 QR 形态）——每项真机点通并留截图；真删清单进实现说明。真机窗口：本批必须连真机（视觉验收 + 冒烟）。

### E6 · 统一验收

| 验收 | 口径 | 状态预期 |
|---|---|---|
| A1‴ 判型 | 单测矩阵 + 模拟触发真机段（E3 已做）+ 真实 QR 签到日志终验 | 前两段即过；终验挂起 |
| A2‴ 三入口端到端 | 可控部分（E3 自造图全流程）✓；自然触发部分（真实窗口每入口一次成功） | 挂起条目 |
| A3‴ 视觉验收 | E3/E5 两时点 + 统一轮全屏清单 | 完成 |
| A4‴ 手册完整性 | E5 清单核对 | 完成 |
| A5‴ 导出闭环 | E4 真机另存/分享 + 脱敏 grep | 完成 |
| A6‴ 回归 | 全量单测 + 雷达/数字链 diff 零改动 | 完成 |

产出：验收全表核对记录 + 视觉验收报告汇总（存 `devfiles/`，不入库）+ DESIGN.md 补记新节 + TODO/feature_list 回填 + **挂起项清单**（A2‴ 自然触发 / 假设 K 探针 / A1‴ 真机终验 / 假设 Q 时效观察）。

## 横切纪律（全批适用）

1. **编译三件套 + 装机纪律**：每批 `./gradlew test`（全绿零破坏）+ lintDebug + `--stop && clean assembleDebug` + `verify_apk.sh` 三查；装机后 NLS Live 复查（失绑即 `cmd notification disallow_listener/allow_listener`，等 2–5s）。
2. **零改动纪律**：雷达/数字链文件 diff 零改动复核（每批 commit 前过一遍）。
3. **commit 粒度**：每批一个 feature commit + 治理/文档收尾单独 commit；内部迭代号 **[v152]** 起；commit-msg hook 自动移除 AI 署名。
4. **AGPL 隔离**：E2 自检（代码文本比对）+ 解析器全程自研。
5. **执行主体（grill W01 Q6 修订：用户指令「子代理完成相关的代码和验收」落地）**：**代码实现由有视觉能力的子代理承担（全批）+ 主 agent 审查合并 + 子代理视觉验收**——每个 feature 的子代理任务包含：上下文文件清单（L1/L2 对应节 + 相关源码 + CLAUDE.md 荣耀坑节）+ 契约引用 + 验收门（编译/单测/视觉清单）；主 agent 审查门 = diff 逐行审 + 契约一致性核对后才合并提交。
6. **视觉验收**：三时点（E3/E5/E6），`adb screencap` 截图 → 有视觉能力子代理按 L1 契约派生清单判读 → fail 修复重截；报告存 `devfiles/`（不入库）。
7. **等待期策略**：真实 QR 窗口不可控的验收项（A2‴ 自然段/A1‴ 终验/假设 K/Q）一律拆「可控入批 + 挂起条目回填 feature_list」，不阻塞批完成。
8. **DoD 前置模板**（TODO 流程规范沿用）：真机验证窗口 + 无真实数据时如何验证（自造 QR 测试图 + mockwebserver + 模拟触发管线，均注明）。
