# L2-build-checkin-assist-v3.md · 签到辅助 v3 构建层

> **导览**
> ① 本层位置与职责：L2 构建层——分几步建、每步做什么、何时算完。
> ② 覆盖：六批 C1–C6 阶段拆分、每批详细设计与 DoD、开工前置、横切纪律。
> ③ 上下游依赖：受 [L1-contract](./L1-contract-checkin-assist-v3.md) §1–§5 硬约束（偏离走回退协议）；验收对齐 [L0](./L0-vision-checkin-assist-v3.md) A1'–A7'。
> ④ **契约项声明**：§2 每批 DoD = 验收硬约束；§1 开工前置与依赖链 = 实施顺序硬约束。
>
> 决策来源：L2 W00 问卷（2026-10-27，14/14 全采纳，补充声明空）；入口校准确认六批框架。出题依据见 [归档问卷](../../questionnaires/archive/feature-checkin-assist-v3-L2-build-w00.md)。实现迭代号 **v136 起**。

## 1 阶段拆分

| 批 | 内容 | 依赖 | 预估 |
|---|---|---|---|
| **C1 发现链修复** | token 捕获多信号 + 测试连接自检 + 轮询留痕 | 无（最优先） | 小（0.5–1 天） |
| **C2 窗口与保活** | 校区参数化 + 窗口合并 + 30s 间隔 + WorkManager 任务族 | C1（服务先活） | 中（1–2 天） |
| **C3 地图选点** | OSMDroid 实测闸门 + MapPickerScreen + 校区按钮 | 无（可与 C1/C2 并行） | 中（含闸门风险） |
| **C4 自动签到** | CoordinateConverter + AutoCheckInEngine + 接线 + mockwebserver 全链单测 | C1 + 转换器（C4 自带；若 C3 走 GCJ-02 瓦片则转换器已提前实现） | 大（2–3 天 + 等真机 A2' 窗口） |
| **C5 全屏强通知** | postFullScreen + 全屏 Activity + NLS 接线（先恒真后联动） | 弱依赖 C4（去重联动可后接） | 小（0.5–1 天） |
| **C6 统一真机验收** | A1'–A7' 全表 + 鉴权头收敛回写 + 假设 G/H 定稿 + DESIGN.md 补记 | 全部 | 验收等待期 |

**开工前置（硬约束）**：先提交工作区遗留的 v135 修复（前后台判定 + startForeground 兜底，与本轮独立，混批污染基线）。

## 2 每批详细设计与 DoD

### C1 · 发现链修复

设计：**第 0 步 = 根因诊断探针**（grill Q2，用户裁决 A：临时调试用）——连接页加临时探针（dump `localStorage` 全部键 + cookie + 当前 URL 到可复制日志），真机走一遍 identity 登录链，看清 token 真实落点后再写修复（若落点不是 `localStorage["token"]`，三信号契约按实际落点改写，本批设计随根因修订）。然后：① `TronClassConnectScreen` 多信号 token 捕获（L1 §2.5：页面跳变侦测 / token 轮询探测 / 手动「我已登录，尝试读取」兜底），落库后自动执行测试连接自检并在连接页显示结果；② `PollingService` 每拍留痕（时间戳 + 结果码 + 发现延迟对账字段）+ token 失效 / 无课表 / 开关关自停事件留痕；③ 签到辅助页「测试连接」按钮（手动 `pollOnce` + 结果显示）。

**DoD**：`./gradlew test` 全绿零破坏 + `lintDebug` + `assembleDebug` 过 + **真机走完连接流程**（token 落库可查 + 自检通过）——直接裁决 L0 假设 C 追加故障的修复；次日任意课时窗口观察轮询留痕出现。真机窗口：本批必须连真机（identity OAuth 流程模拟器不可覆盖）。

### C2 · 窗口与保活

设计：① `ClassWindowScheduler` 校区参数化（渭水现状值不变、本部回退渭水）+ 课时有窗合并（连堂合并 / 间隙 ≤ 20 分钟合并）——**先补窗口计算单测锚再动实现**（回归锚纪律）；② 间隔 60s→30s + 窗口参数「上课前 5 分钟至下课后 10 分钟」；③ **窗口数据源本地化**（grill Q1）：`ensureScheduleCache` 改为「Room 本地课表 + DataStore 周次可用即算窗」，教务网络刷新从轮询链路剥离（本地空时自停留痕提示先同步课表）；④ WorkManager 任务族（课前 10 分钟 OneTime 确保在位 + 窗内 15 分钟 Periodic 兜底 + `KeepAlive` 留痕）+ 轮询服务课时有窗内自检心跳（超阈值 App 内警示，grill Q6）。

**DoD**：编译三件套 + 窗口合并 / 校区回退 / 本地窗口计算单测全绿 + 真机次日课前 KeepAlive 唤醒与服务在位日志。本部节次表数据（假设 I）**不阻塞开工**：按渭水回退实现留 TODO，数据到位即接。

### C3 · 地图选点

设计：**批内第一件事 = OSMDroid 实测闸门三步**——① 加依赖 `osmdroid-android 6.1.20` 编译过 ② 真机渲染瓦片（校园中心视野）③ 点选 / 长按回传坐标到 Compose 层；三步全过才继续，任一不过 → 停批、按 ADR-0009 备选链（WebView → Intent）重估并轻量修订 ADR-0009。MapPicker = 浏览 + 置点 + 坐标预览 + 保存回调 + 校区切换按钮（本部中心坐标同假设 I）。**瓦片源**：默认 OSM 国内可能慢，备选高德瓦片 URL 直配（用瓦片不装 SDK 不破免 Key 约束；高德瓦片 GCJ-02 → 回传时 `gcj02ToWgs84` 转换，此时 C4 转换器提前到 C3）；以真机体验为准记批处理注记。

**DoD**：闸门三步过 + 真机选一个点保存为签到位置 + 该位置在触发管线可被选中。

### C4 · 自动签到

设计：① `CoordinateConverter` 先行（纯函数 + 已知点对单测锚，误差 ≤ 5 m 量级断言）；② `AutoCheckInEngine`（L1 §2.1 顺序 + 30s 全链超时 + 不重试提交）+ `AutoCheckInResult` 全态；③ deviceId 生成落库；④ `PollingService` 接线（`FoundCheckIn` → 引擎 → `Submitted` 只发结果通知 / 其余回落旧管线）；⑤ mockwebserver 模拟三端点（rollcalls / lite / answer）全链单测（useBeacon 分叉、OutOfScope、SessionExpired 错误码分支全覆盖）。

**DoD**：编译三件套 + 引擎状态机 / 转换器单测全绿 + mockwebserver 全链单测绿 + **真机 A2'**（真实雷达点名自动提交成功、你在场核对畅课端「点名记录」已签到）——A2' 窗口不可控（等真实课堂），先出批后补验。A2' 同时执行**鉴权头收敛**：按日志定 `x-session-id` / `Bearer` 单发、回写 B5 §6.3、删冗余头。

### C5 · 全屏强通知

设计：① `CheckInGuidance.postFullScreen` + channel `checkin_assist_fullscreen_channel` + 全屏 Activity（进 App / 本次忽略两按钮）+ `USE_FULL_SCREEN_INTENT` + 降级回退横幅；② NLS 命中签到关键字 → 会话去重 → 全屏（C4 未上线前判定恒真，上线后改「未被自动完成才全屏」联动）。

**DoD**：编译三件套 + 真机**息屏**触发测试通知目视全屏弹出（A5' 三步：channel importance 核查 + 目视全屏 + 降级路径）；被 MagicOS 降级 → 设置引导进警示条（假设 G 裁决）。

### C6 · 统一真机验收

| 验收 | 裁决方式 |
|---|---|
| A1' 轮询端到端 | C1 后持续观察，C6 正式裁决（含鉴权头收敛结论） |
| A2' 自动签到 | **连续两次**真实课堂成功（grill Q3）：首验用户在场（手动兜底）+ 观察期文案，第二次通过后去除——两次通过才信任无人值守 |
| A3' 短窗口 | 确定性口径（grill Q5）：最坏 40s 内提交发出、签到窗口 ≥ 50s 可完成；用每拍日志发现延迟对账字段以真实数据回归 |
| A4' 三录入一致 | 转换器锚单测 + 触发选位行为对比 |
| A5' 全屏 | C5 DoD 复核 |
| A6' 静默留痕 | 模拟 token 失效 / 无课表 / 窗外三场景导出日志 |
| A7' 回归 | `./gradlew test` 全绿零破坏 |

收尾动作：假设 G/H 台账定稿 + DESIGN.md §7¾ 签到辅助专区补记 v3。

## 3 横切纪律（每批硬 DoD）

1. `./gradlew test` 全绿且现有用例零破坏；
2. `lintDebug` + `assembleDebug` 过；
3. 批内新增单测全绿；
4. 真机验证清单执行——无真机数据的场景用 mockwebserver / 模拟通知替代并注明（落实 TODO 流程遗留「DoD 模板两条前置」）；
5. 装机纪律：`./gradlew --stop && ./gradlew clean assembleDebug` + `bash scripts/verify_apk.sh` 三查；本轮 compose BOM 零改动，C3 加 osmdroid 后跑 `dependencyInsight` 复核依赖树。
