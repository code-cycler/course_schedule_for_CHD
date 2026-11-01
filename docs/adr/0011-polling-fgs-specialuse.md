# ADR 0011：轮询前台服务 API 34+ 换 specialUse 类型（修 dataSync 配额耗尽崩溃循环），修订 v129 L2 选型

**状态：** Accepted（2026-11-02；action-questionnaire `confirm-radar500-fgs-crash` W00 16/16 确认 + 三题用户裁决）

## 背景

v129 L2 选型把 `PollingService` 定为 **dataSync** 前台服务（理由：绕开 location 类型与 Mock 服务的权限耦合）。2026-10-30 06:05 与 2026-11-01 14:36 两份崩溃报告 + 11-01 三份「启动 44ms 即崩、无任何用户操作痕迹」会话日志，实锤了完整机制链：

服务「窗外待命」永不自停（pollingLoop 仅在 disabled / token 失效 / 无课表时自停，深夜窗外照样烧配额）→ **Android 15+（targetSdk 35+）对 dataSync 类型有 6h/24h 配额** → 触顶系统杀服务（未覆写 `onTimeout`）→ `START_STICKY` 使系统**自动重启**服务 → `onCreate` 里 `startForeground(dataSync)` 抛 `ForegroundServiceStartNotAllowedException: Time limit already exhausted` **未捕获** → 进程崩 → 系统再重启 sticky 服务 → **崩溃循环**（WorkManager 15 分钟保活、用户每次开 App 也撞上同一堵墙）。

原选型理由（与 location 类型解耦）不受影响——崩的是配额，不是类型耦合。

## 决策

1. **API 34+ 换 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`**（无 6h/24h 配额）；29–33 仍 dataSync（配额限制仅 targetSdk 35+ 生效，该段无风险）；28 两参重载——三段分支集中在 `onCreate`。本应用为个人侧载，无 Play 审核顾虑，specialUse 的政策成本为零。
2. **止血三件套**（与类型选择正交，防御性常驻）：
   - `onCreate` 的 `startForeground` 包 `runCatching` → 失败留痕 `event=FGS_START_FAILED` + `stopSelf()`，绝不冒泡成进程崩溃；
   - `START_STICKY` → **`START_NOT_STICKY`**：配额/系统被杀后不再自杀式重启，拉起职责交 KeepAlive 课前十分钟 OneTime 预热 + 15 分钟 Periodic 兜底；
   - 覆写 `Service.onTimeout(startId)`（API 35+）：配额触顶留痕 + 主动自停（specialUse 路径理论不触发，纯防御）。
3. manifest 配套：service 声明 `dataSync|specialUse` 双类型 + `FOREGROUND_SERVICE_SPECIAL_USE` 权限 + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE = checkin_polling` 属性。

## 后果

### 正面

- 满课日（课时窗合计 >6h）不再触顶停摆；配额耗尽崩溃循环根除（任何路径重启都不再可能把进程带崩）。
- 改动集中（PollingService.onCreate / onStartCommand / manifest），轮询循环逻辑零改动。

### 负面 / 已知限制

- 荣耀 MagicOS 对 specialUse 的后台管控策略未单独实证（装机后回归观察；与既有 KeepAlive/通知链无已知冲突）。
- 特殊用途类型在系统设置里对用户的可读性略差（显示为「特殊用途」前台服务）。

## 备选方案

| 方案 | 结果 |
|------|------|
| 窗外自停（dataSync 保留） | **否**——改「窗外待命」语义、服务生命周期状态机改动面大，且满课日（课时窗 >6h）仍会触顶停摆（用户裁决弃） |
| 仅止血三件套 | **否**——崩溃消失但触顶当天轮询实质停摆到 24h 窗口滚动释放（用户裁决弃） |

## 关联

- 同批 [v149] 修复的另一独立问题：雷达自动签到 answer 提交 500（缺 Content-Type 假设）——见 OPEN-DECISIONS 对应复验条目与 B5-trpc-api-research.md §6.3 补记。
