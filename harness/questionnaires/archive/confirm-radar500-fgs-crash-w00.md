---
mode: feature
wave: 0
stage: confirm
created: 2026-11-02
status: archived
---
# 问卷 confirm W00 · 细节确认清单（雷达自动签到 500 + 轮询服务配额崩溃）

> **本波是细节确认清单**（独立 wave 0）：把 AI 对本次行动细节的理解逐条列出，人只做「对/不对」核对。
>
> **作答规则**：
>
> - 勾 `[x]` = **理解正确**（按该理解执行）
> - 留空 `[ ]` = **理解有误或要改** → 该要点转正式题深究（或小波直接问）
> - 本波**不用 🤔**（对/不对二选一，无中间态）；「大体对但要改一两处」→ 留空，转正式题时在深究题里给正确值
>
> 来源标注于〔〕：**〔推断〕= AI 填的，重点核对**；〔用户原话 / 代码 / 文档 / 设备实测〕= 有据。

## 细节确认清单

### 目标

- [X] **1 修两个问题**：A）`PollingService` 前台服务启动即崩（两份崩溃报告同根：10-30 06:05 与 11-01 14:36 `ForegroundServiceStartNotAllowedException: Time limit already exhausted for foreground service type dataSync`）；B）周五（10-30）实测雷达自动签到链路返回 500 未打通。〔用户原话 + 两份崩溃报告〕
- [X] **2 无功能扩张**：自动提交范围仍限 ADR-0008 已批的「GPS 雷达 + 自主签到」，强校验类（二维码/手势/人脸/验证码）继续排除，本次只修缺陷不扩边界。〔OPEN-DECISIONS.md 第 74 行（2026-10-27 三条件满足）+ ADR-0008〕

### 输入（取证事实，均已核实）

- [X] **3 崩溃机制全链**：轮询服务以 dataSync 前台服务运行且**窗外不自停**（设计上「窗外待命」，`pollingLoop` 仅在 disabled/token 失效/无课表时自停）→ Android 15+ dataSync 有 6h/24h 配额，触顶后系统杀服务（代码未覆写 `onTimeout`）→ 服务声明了 `START_STICKY` 被系统**自动重启** → `onCreate` 里 `startForeground(dataSync)` 抛异常**未捕获** → 进程崩 → 系统再重启 sticky 服务 → **崩溃循环**。〔崩溃堆栈 + `PollingService.kt:66,77` + 11-01 三份 767 字节「启动 44ms 内即崩、无任何用户操作痕迹」的会话日志——系统 sticky 重启特征〕
- [X] **4 服务此刻仍在烧配额**：取证时（深夜窗外）轮询服务从昨晚约 22:15 拉起后一直运行未停（进程 11091）。〔设备 `dumpsys activity services` 实测〕
- [X] **5 500 = 提交链路首次真实调用**：引擎的 PUT `/api/rollcall/{id}/answer?api_version=1.76` 此前只过过 MockWebServer 单测，B5 §6.3 原文警示「提交端点（PUT answer）鉴权尚未真机实证」。周五 500 是该端点第一份真实世界数据。〔B5-trpc-api-research.md §6.3 + AutoCheckInEngine.kt〕
- [X] **6 发现端点健康**：轮询发现端点 GET `/api/radar/rollcalls` 已实测可用（10-29 日志实录 `code=FOUND ids=[664449]`），cookie 鉴权通道无恙——500 特指 lite 预检或 answer 提交环节，不是鉴权通道整体故障。〔10-29 导出日志 + 10-29 `TEST_CONNECTION code=NO_ACTIVE`〕
- [X] **7 周五日志已丢失**：设备 session_logs 只保留最近 5 份，周五整场实测日志已被轮转掉——500 的直接日志不可考，只能靠用户记忆 + 代码分析定位。〔设备 `ls files/session_logs` 实测（现存 4 份全是 11-01 之后）+ AppLogger 保留策略〕
- [X] **8 首要嫌疑 = 提交请求缺 Content-Type**：当前 PUT 用 OkHttp `toRequestBody()` **不带任何 Content-Type 头**，而畅课 Web 客户端（axios）提交必带 `application/json`——服务端解析不了裸 body 时常见表现即 500。这是推断，但与「lite 预检（GET 无 body）一直正常、提交（PUT 有 body）首次就 500」的形态吻合。〔代码实锤缺头（AutoCheckInEngine.kt:161–168）；与 500 的因果为〔推断〕，修复后需真机复验〕

### 输出（修复方案）

- [X] **9 崩溃止血三件套（无条件做）**：① `onCreate` 的 `startForeground` 包 try-catch（捕 `ForegroundServiceStartNotAllowedException` 等）→ 留痕 + `stopSelf()`；② `START_STICKY` 改 `START_NOT_STICKY`（配额被杀后不再自杀式重启，交给课前十分钟 OneTime 预热拉起）；③ 覆写 `Service.onTimeout`（API 35+）留痕配额触顶。〔AI 方案，机制证据支撑〕
- [X] **10 配额经济方案待选（正式题，见对话）**：specialUse 类型（无 6h 限制，改动小）/ 窗外自停（改「窗外待命」语义）/ 仅止血。〔AI 倾向 specialUse + 止血三件套，对话深究〕
- [X] **11 500 修复**：提交 PUT 补 `Content-Type: application/json`；提交失败时响应体前 200 字落日志（当前 `Rejected` 路径丢弃响应原文，下次再 500 就有证据）。〔代码实锤 + AI 方案〕
- [X] **12 观测补强**：session_logs 保留 5 → 20 份，避免再丢整场实测证据。〔AI 方案，本次调试吃了亏〕
- [X] **13 复验安排**：崩溃修复装机后现场观察（服务不崩、配额触顶时优雅降级留痕）；500 修复需等**下次真实课堂点名**自然触发验证（v148 探针三连会顺带积累 lite/detail/student 真实响应形态）。〔AI 方案——500 无法离线复现，教师端发起的 rollcall 不可造〕

### 约束

- [X] **14 构建纪律不变**：`./gradlew --stop && ./gradlew clean assembleDebug` + `scripts/verify_apk.sh` 三查通过才装机；单测全绿。〔CLAUDE.md 坑区第 5 条〕

### 边界

- [X] **15 不动的东西**：轮询发现端点与通知链不碰；UI 不改（至多设置页文案微调）；二维码/数字签到扩展不做（那是 ADR-0010 的 D4 范围）。〔AI 理解〕

### 依赖

- [X] **16 真机随时可用**：SER-AN00 已连，修复后可直接装机回归；周五实测细节（500 在哪看到的、什么场景发起）由用户在对话中补充。〔用户原话〕

## 小波直答记录（2026-11-02，逐字转写）

**Q1 周五那次 500 在哪看到的？**

> 「4 + 我当时是看到横幅通知，一眼看到500状态，要我去畅课app手动签到」

处理：横幅 = 全屏强通知在荣耀渠道降级后的形态（v143 对策），文案「要我去畅课 app 手动签到」对应引擎失败族通知（「点「进 App 手动处理」去签到」）→ **确认 500 走到了自动引擎失败通知**；但「HTTP_500（Rejected）」与「lite HTTP 500（Network）」两种形态都含 500 且用户未细分 → lite / answer 环节均保持候选，修复两头都盖（Content-Type + 两处失败响应体落日志）。

**Q2 周五实测怎么发起的？**

> 「真实课堂老师发起」

处理：真实 rollcall、其他同学正常可签 → 500 大概率是我方请求构造问题（Content-Type 缺失假设增强）。复验 = 下次真实课堂点名自然触发，无法离线复现。

**Q3 配额经济方案？**

> 「specialUse + 止血（推荐）」

处理：采用 specialUse 前台服务类型 + 止血三件套（try-catch / START_NOT_STICKY / onTimeout 留痕）。实现注意（AI 补充，随修复落地）：

- API 34+ 走 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`，API 29–33 仍 dataSync（无配额限制），API 28 两参重载——三段分支；
- manifest：service 声明 `dataSync|specialUse` 双类型 + `FOREGROUND_SERVICE_SPECIAL_USE` 权限 + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 属性；
- v129 L2 选型（dataSync）就此修订，随修复 commit 补 ADR/DESIGN 注记。

## 补充声明

（用户未填写）

---

## 处理摘要（agent，2026-11-02）

- **W00 结果**：16/16 确认正确、0 留空纠正；覆盖度：目标/输入/输出/约束/边界/依赖六要素全覆盖，动态盲点清零 → 无 W01 正式题波（三道开放题已按小波阈值对话直答并逐字转写上文）。
- **落盘去向**：FGS 类型修订 → `docs/adr/0011-polling-fgs-specialuse.md`；500 根因假设（复验触发 = 下次真实课堂点名）→ `docs/OPEN-DECISIONS.md` 新条目；500 首份真实数据 → `harness/design/checkin-assist-v2/B5-trpc-api-research.md` §6.3 补记；坑区 → `CLAUDE.md`「改代码前必知的坑」第 6 条。
- **执行结果摘要（[v149]）**：PollingService 三段 FGS 类型分支 + startForeground 容错 + START_NOT_STICKY + onTimeout；manifest specialUse 三件套（权限/双类型/subtype 属性）；AutoCheckInEngine 补 `Content-Type: application/json` + answer 非 2xx 响应体落 raw 日志；AppLogger session 保留 5→20；单测 320/320 全绿（新增 Content-Type 断言锚）；clean 构建 + verify_apk 三查过 + 装机（20261102_005118 包）；真机验证：manifest 二进制级三件套确认（类型掩码 0x40000001）、App 启动无崩溃循环、新会话日志干净。specialUse 运行时生效核验留待下次课前预热自然触发（窗外时段服务按设计不启动）。
