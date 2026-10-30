---
mode: feature
wave: 0
stage: L2-build
created: 2026-10-29
status: archived
---
# 问卷 L2-build W00 · Preview（决策默认值 yes/no 速答）· checkin-assist-v4

> **本波是 preview 预答层**（独立 wave 0）：把 AI 有明确默认倾向的决策点逐条列出，人只做 yes/no 速答。
>
> **作答规则**：
>
> - **预勾选 = opt-in 开关**（opt-in 默认关）：本波未启用预勾选，全部 `[ ]`，人逐条作答（勾 = 采纳默认按默认落盘）
> - **取消勾选（留空）= 不采纳** → 该要点转入 W01 单独拷问（出选项深究）
> - **单向门要点永不预勾**，强制人逐条显式勾选确认
> - 本波**不用 🤔**；真定不了 → 取消勾选即可，转 W01 深究
>
> 默认来源标注于〔〕。本层焦点已于 L1 层闸门问题中出示并经用户确认（2026-10-29）：批次拆分与依赖链、每批详细设计与 DoD、ML Kit/CameraX 实测闸门落位、mockwebserver 测试面、真机验证清单。

## 出题依据（上游契约 + 现状实测）

1. **L0/L1 硬约束**：[L0](../../design/checkin-assist-v4/L0-vision-checkin-assist-v4.md) A1''–A6'' 验收 + 边界（探针只读 ≤3 次、自适应间隔、暴力排除、失败测试纪律）；[L1](../../design/checkin-assist-v4/L1-contract-checkin-assist-v4.md) §1 模块表（5 新增 4 改造）+ §2 九节契约 + §3 选型（ML Kit 17.3.0 / CameraX 1.6.2）+ §4 部署清单。
2. **R1 事件**（[复盘](../../design/checkin-assist-v4/R1-radar-skip-ambiguous-incident.md)）：courseHint 匹配桥 P0 + 引擎留痕加密度 + 文案语义 + 行长放宽——全部必须在首批落地（下次真实点名前装机才有价值：探针采集 A1'' + SKIP_AMBIGUOUS 修复验证）。
3. **现状实测**：工作区干净（git status 仅未跟踪目录，无代码遗留混批问题——无需 v3 式「开工前置」项）；内部迭代号最新 [v147]（git log 31d03ba），本轮 v148 起；现有 mockwebserver 测试面 = rollcalls/lite/answer 三端点（AutoCheckInEngineTest）。
4. **v3 L2 横切纪律沿用**：编译三件套（test + lintDebug + assembleDebug）+ 装机纪律（`--stop && clean assembleDebug` + `verify_apk.sh` 三查）+ 真机验证清单（无真机数据场景 mockwebserver 替代注明）+ DoD 模板两条前置（真机验证窗口 / 无真实数据时如何验证）。

## 决策默认值清单

### 甲 · 批次拆分与依赖链

- [X] **1 五批结构 D1–D5**：D1 探针+匹配桥修复（P0 首批）/ D2 识别栈实测闸门 / D3 兜底链 / D4 自动链条件扩展 / D5 统一验收——对齐 v3 C 批模式（发现链先行、验收收官）〔L1 §1 模块表 + R1 时效性〕
- [X] **2 D1 批内容打包**：AppLogger 行长放宽（≥4KB）+ 类型解析（type/isRadar/isNumber）+ RollcallProbe 三连 + 自适应间隔（30s/15s）+ CourseTitleMatcher（含 R1 三对实证名单测锚）+ PollingService 接线（course_title 优先/推断兜底）+ 引擎位置闸留痕加密度 + 通知文案语义区分——**纯发现链与选位修复，不碰提交、不碰相机、零新依赖**，装机即生效 〔L1 §2.1–§2.3/§2.7/§2.9 + R1 四项缺口〕
- [X] **3 D2 闸门批三步**：① 依赖入 toml + 编译过（dependencyInsight 复核）② 真机拍码识别投影二维码 ③ 相册选图识别——三步全过才进 D3，任一不过退 zxing 备选链并轻量修订 L1 §3 〔L1 §3 选型表闸门条款 + v3 C3 OSMDroid 先例〕
- [X] **4 D3 兜底链批**：NumberCodeEntryScreen + QrSubmitScreen（三入口）+ 深链导航 + 签到辅助页手动入口组 + ManualSubmit 留痕 + 错误码文案映射 + 去重写入——完成后 A3'' 逐入口真机验收（含数字错误顺带观察假设 L）〔L1 §2.5/§2.6/§2.8 + L0 A3''〕
- [X] **5 D4 条件启动语义**：启动条件 = A1'' 探针数据裁决假设 J/K——J 或 K 通过 → 实现对应类型自动链（分型分发 + number/qr 提交器 + 码值闸 + 观察期按类型计数 + mockwebserver 扩展）；J/K 均失败 → 本批缩为「TypeNotSupported 显式留痕」小改（多类型命中时正确跳过而非误走雷达链）〔L0 范围·丙条件语义 + L1 §2.4〕
- [X] **6 D5 统一验收批**：A1''–A6'' 全表裁决 + 假设 H/M/N 台账定稿 + B5 补记 2.16.1 校验增量 + DESIGN.md §7¾ 补记 v4 + CONTEXT/ADR 回链检查 〔v3 C6 模式〕
- [X] **7 依赖链**：D1 无依赖（最优先，抢在下次真实点名前装机）；D2 无代码依赖可与 D1 并行但装机序列在 D1 后；D3 依赖 D2 闸门过；D4 依赖 D1 探针数据（等下次真实签到）；D5 依赖全部 〔R1 时效性 + 探针裁决时序〕

### 乙 · 每批 DoD 骨架

- [X] **8 D1 DoD**：编译三件套 + 新增单测全绿（CourseTitleMatcher 三对锚 + 类型解析 + 探针触发次数上限 + 自适应间隔两档）+ **装机后真机走一遍「测试连接 + 模拟触发」无回归** + 下次真实签到的留痕结构预检查（日志模板先行）——探针数据的正式裁决留 D5，但 D1 装机当天起采集即开始 〔v3 C1 DoD 模式 + L0 A1'' 前半〕
- [X] **9 D2 DoD**：闸门三步全过留证（编译输出 + 真机识别截图/日志）；不过 → 备选链重估记录 〔L1 §3〕
- [X] **10 D3 DoD**：编译三件套 + mockwebserver 模拟 number/qr 提交端点全链单测（成功/各错误码分支）+ 真机 A3'' 每入口一次走通 + 数字错误观察记录（假设 L）〔L0 A3'' + v3 C4 测试模式〕
- [X] **11 D4 DoD**：编译三件套 + 分型闸序单测（type=null 保守回雷达链 / number 码值闸 / qr 无位置闸）+ 观察期计数单测 + A2'' 首验在场（连续两次真实成功，时序不可控先出批后补验）〔L0 A2'' + L1 §2.4〕
- [X] **12 D5 DoD**：验收全表逐条裁决留档 + 台账定稿 + 文档回写链（DESIGN/B5/CONTEXT/TODO 勾销）〔v3 C6〕

### 丙 · 横切纪律与测试面

- [X] **13 横切纪律五条沿用 v3**：test 全绿零破坏 / lintDebug + assembleDebug / 批内新增单测全绿 / 真机验证清单（mockwebserver 替代注明）/ 装机纪律（`--stop && clean` + verify_apk.sh + D2 后 dependencyInsight 复核）〔v3 L2 §3 + CLAUDE.md 坑 5〕
- [X] **14 mockwebserver 测试面扩展清单**：number 端点（成功 200 / wrong_number_code / rollcall_already_closed）+ qr 端点（成功 on_call / qr_code_expired / invalid_create_time_hash / rollcall_unknown_student）+ 探针三端点（各 200/302/500 分支）+ 兜底链提交复用同 mock；分型闸序与观察期计数独立单测 〔L1 §2.4–§2.6 + v3 AutoCheckInEngineTest 先例〕
- [X] **15 单测锚清单**：CourseTitleMatcher 用 R1 实证三对（「模式识别与机器学习 (一) (双语)」↔「…(24ZY1820.01)」精确命中 /「数电和模电（二）」全角括号规范化 / 英文课名不误命中）+ RollcallProbe 上限（第 4 次请求不发）+ 间隔两档 + 文案语义（Skipped/Failed 两族标题不混「失败」）〔R1 数据 + L1 §2.3/§2.6〕
- [X] **16 内部迭代号 v148 起**（当前 v147），批内连续编号；发布版本号不动（git tag v2.x 体系）〔项目两套版本号惯例〕
- [X] **17 真机验证窗口标注**：D1 装机即验（连接自检 + 模拟触发）；D3 需在场任意时点（手动触发不依赖真实点名）；D4 需真实数字/二维码点名（时序不可控，等课堂）；A4'' 失败测试在 A2'/A2'' 首验通过后〔L0 验收时序 + 用户课堂节奏〕

## 补充声明

<任何想补充的话……没有就留空。agent 处理时必读>


---

## 处理报告 · L2-build W00（2026-10-29，归档时追加）

### 摘要（落盘文件速览）

- L2 层文件：[harness/design/checkin-assist-v4/L2-build-checkin-assist-v4.md](../../design/checkin-assist-v4/L2-build-checkin-assist-v4.md)（新建，五批 D1–D5 + 横切纪律五条）
- 三层设计闭合：L0（2026-10-29）+ L1（2026-10-29）+ L2（2026-10-29）全链 W00/W01 齐备

### preview 统计

勾选采纳 17 / 留空不采纳 0 / 转正式题 0。全采纳率提示：本 feature 三波 W00（L0 18/18、L1 22/22、L2 17/17）连续全采纳——按预勾设防观测口径（连续 ≥3 波），**提示「可能疲劳顺勾，建议复核要点质量」**；但注记：三波均有实质补充输入（L0 补充声明两条转 W01、L1 期间 R1 真实事件驱动深挖、L2 前置闸门问题获确认），非纯顺勾形态，判定为高质量默认而非疲劳，提示留痕不改流程。

### 每题去向

- Q1–Q7（五批结构/D1 打包/D2 三步/D3 内容/D4 条件语义/D5 收官/依赖链）→ L2 §1 阶段表 + §2 各批设计
- Q8–Q12（各批 DoD）→ L2 §2 各批 DoD 段（硬约束）
- Q13–Q17（横切纪律/mockwebserver 面单测锚/v148 起迭代号/真机窗口标注）→ L2 §2 D1–D4 各段 + §3 横切纪律

### 异常 / 逃生舱

无；补充声明空。

### 下一波候选

无（本层动态盲点清零，骨架全覆盖：阶段拆分/详细设计/接口规格引用 L1/每批 DoD/依赖预估齐备）。

### 本阶段覆盖度

L2 骨架必含 ①阶段拆分（可独立交付 + 依赖链）②每阶段详细设计 ③接口规格（引用 L1 §2 不重复）④每阶段 DoD（含回归）⑤依赖与预估——5/5 全覆盖。
