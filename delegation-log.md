# 决策下放日志（可审计队列）

> 每例 AI 自主决策一条，立即写入；只增不改；人随时可查，任务结束或复盘时汇总回顾。
> 治理文件见 [delegation.md](delegation.md)；该文件不存在或 `enabled: false` 时本日志不应新增条目。

| 日期时间 | 决策类 | 决定 | 依据 | 可逆性 | 备注（收回或误判） |
|----------|--------|------|------|--------|------------------|
| 2026-12-18 13:49 | D4 条目化 | 在 `TODO.md` 新增条目「注入脚本瘦身」，并把「课表抓取对照实验」一条勾为完成 | 用户答复「纳入本 feature」；目标层文档已新增乙-6 与验收 B7–B10 | 可逆，删改两行即可 | 无 |
| 2026-12-18 14:11 | D1 文件命名 | 契约层第一批问卷取名为 `harness/questionnaires/feature-mychu-lessons-L1-contract-w00.md`，影子卷同名加 `-shadow`；层文档取名 `harness/design/mychu-lessons/L1-contract-mychu-lessons.md` | 入口校准答复「整包启用」白名单包确认；沿用目标层那批问卷的命名惯例 | 可逆，改名即可 | 无 |
| 2026-12-18 14:11 | D7 只读实测的执行方式 | 出题前的事实核实用三个只读子代理加主会话只读检索完成。只读查看日常应用的会话日志时，对凭据打码并限制输出量 | 同上。没有构建、不装真机、不动 git | 无需收回 | 无 |
| 2026-12-18 15:20 | D1 文件命名 | 新决策记录取名 `docs/adr/0017-course-table-direct-read.md` | 编号顺延现有（最新 0016），命名沿用既有「编号-英文短名」惯例；落盘去向表经用户确认 | 可逆，改名即可 | 无 |
| 2026-12-18 15:20 | D3 格式排版 | 契约层文档沿用目标层文档的版式；决策记录沿用既有分节；问卷处理报告追加在问卷尾部 | 入口校准答复「整包启用」，问卷白名单包 W2 | 可逆，改版式即可 | 无 |
| 2026-12-18 15:20 | D4 条目化 | 在 `TODO.md` 本 feature 节新增 5 条（契约层处理完成、构建层三项真机验证、旧解析代码删除、第二台设备、畅课自动重连），并在 7 条既有条目末尾补记契约层口径 | 用户在落盘前确认面板答复「可以写入」，落盘去向表列明行动项写入 `TODO.md` | 可逆，删改条目即可 | 无 |
| 2026-12-18 15:32 | D1 文件命名 | 畅课自动重连的正式题波取名 `harness/questionnaires/feature-mychu-lessons-L1-contract-w01.md`，影子卷同名加 `-shadow` | 补充声明带出新需求，按规程转正式题波；命名沿用上一波的惯例 | 可逆，改名即可 | 无 |
| 2026-12-19 04:40 | D4 条目化 | 在 `TODO.md` 更新「畅课自动重连」条目的口径，新增「换票链探测」与「复测隔一段时间再连」两条，并在失效通知条目里改一句指向 | 用户在 W01 落盘前确认面板答复「可以写入」，落盘去向表列明待办更新 | 可逆，删改条目即可 | 无 |
| 2026-12-19 04:40 | D3 格式排版 | W01 处理报告追加在问卷尾部；契约层文档的回改沿用原版式 | 沿用既有惯例 | 可逆，改版式即可 | 无 |
| 2026-12-19 04:44 | D5 归档移动 | 把契约层的两份问卷与两份影子卷移入 `harness/questionnaires/archive/mychu-lessons/`，状态改为 archived，在两份问卷顶部加归档摘要，并登记归档索引 | 层闸门面板答复「现在归档」 | 可逆，移回即可 | 无 |
| 2026-12-19 04:44 | D7 只读实测的执行方式 | 清理 `/tmp/chd_spike` 之前，把仓库复现材料里缺的 14 个文件补进 `devfiles/shrink_spike/`：各步构建的原始输出、`run_spike.sh`、探针实验补丁。补之前逐个检查不含凭据与课表字段 | 用户同意清理临时副本；实测记录 §12 的复现说明依赖 `run_spike.sh` | 可逆，删掉即可 | 无 |
| 2026-12-19 05:40 | D1 文件命名 | 构建层新类与包位置、七个偏好键、密钥别名、留痕目录名、实现分支名，按问卷批量区 B9 的拟名落盘 | 构建层预答问卷批量区整包采纳（B9 白名单包确认） | 可逆，改名即可 | 无 |
| 2026-12-19 05:40 | D4 条目化 | 待办本功能节：13 条补记构建层口径，新增 3 条（开工两步 git 操作、阶段 S0 的骨架、验收用的正式包补签），新增 1 条完成记录 | 处理报告列明「待办改口径与新增」，落盘前确认「可以写入」 | 可逆，删行即可 | 无 |
| 2026-12-19 05:40 | D3 格式排版 | 构建层文档沿用层级骨架的节次与现有版式；契约层修订处用〔日期 构建层修订〕标注，修订记录加两行 | 沿用既有惯例 | 可逆 | 无 |
| 2026-12-19 05:50 | D5 归档移动 | 把构建层的问卷与影子卷移入 `harness/questionnaires/archive/mychu-lessons/`，状态改为 archived，在问卷顶部加归档摘要，并登记归档索引 | 构建层层闸门面板答复「现在归档」 | 可逆，移回即可 | 无 |
| 2026-12-19 08:36 | D1 文件命名 | F028 新增的接口层网络测试类取名为 `EamsApiSemesterOptionsTest.kt`，与既有 `EamsApiTest` 同目录。既有类只测纯函数，新类用假服务器测 `getSemesterOptions` | 构建层 S0.2「接口测试增补：没有学期列表返回过期类型」；沿用「被测类加被测方法」的既有取名惯例 | 可逆，改名即可 | 无 |
| 2026-12-19 08:58 | D2 提交信息措辞 | 构建配置提交与 F028 提交的措辞：构建配置写成 `build: …` 且不带迭代号，与以往的构建配置类提交一致；F028 沿用「类型(范围): F0xx 标题——要点/要点 [迭代号]」的惯例，迭代号取人在构建层问卷定的起点 [v158]，代码注释同号 | 人答复「照拟定信息提交」；提交信息先在人面前过目 | 可逆，改提交信息即可 | 无 |
| 2026-12-19 09:10 | D1 文件命名 | F029 新增的两个测试类取名：`SyncTraceStoreTest.kt`（与被测类同包）与 `LogExporterTraceSectionTest.kt`（被测的是 `LogExporter` 里的导出一节，既有 `util` 测试目录下没有 LogExporter 的测试类） | 构建层 S0.3 与 §4「留痕与日志红线的三层证明」；沿用「被测类（加被测部分）加 Test」的既有取名惯例 | 可逆，改名即可 | 无 |
| 2026-12-19 09:42 | D1 文件命名 | F030 新增文件取名：通知分流 `DetectedCheckInNotice.kt`（放 `service/checkin/`，与被分流的两个通知类同包）；构建类型常量与页面注册函数按构建层定的名字 `BuildFlags.kt`、`QrRoutes.kt` 各两份，分别在 `app/src/debug/kotlin/` 与 `app/src/release/kotlin/`；两个变体专属测试放 `app/src/testDebug/kotlin/` 与 `app/src/testRelease/kotlin/`（构建工具的标准源集名）；测试类 `DetectedCheckInNoticeTest.kt`、`ManualSectionsTest.kt`、`BuildFlagsDebugTest.kt`、`BuildFlagsReleaseTest.kt` | 构建层 S0.4 与实测补丁的命名；测试类沿用「被测类加 Test」惯例，变体专属的加变体名区分 | 可逆，改名即可 | 无 |
| 2026-12-19 10:34 | D2 本地提交 | 第一次按放权后的 D2 自主拟写提交信息并本地提交：放权治理变更一笔，含 `delegation.md`、`delegation-log.md` 与构建层文档修订两处，不带迭代号 | 人发起清单变更（指令「放权本地commit信息拟写与提交」）并答复范围与迭代号两问；提交前敏感信息自查零命中；文档类提交沿用 `docs(范围): 标题——要点` 的既有惯例 | 可逆，未推送，软回退即可 | 无 |
| 2026-12-19 11:06 | D1 文件命名 | F033 新增文件与符号取名：`CasLoginFlow.kt`（预判 → 取登录页 → 加密 → 提交 → 教务确认的流程类）；`SilentReloginEnrollment.kt`（保存前校验、成功才保存的采集流程）；`CredentialStore.kt` 里的 `CredentialPreferences` 接口、`AndroidKeystoreKeyProvider`、`AesGcm`、`CredentialStoreException`；`CredentialPromptDialog.kt` 与界面状态 `CredentialPrompt`；专用客户端属性 `EamsClient.credentialClient`；常量 `CREDENTIAL_CONNECT_TIMEOUT`、`CREDENTIAL_READ_TIMEOUT`；异常 `CasPageChangedException`、`CasHttpStatusException`、`CasAlreadySignedInException`；测试类 `CasPasswordEncryptorTest`、`CasLoginFlowTest`、`CredentialStoreTest`、`EamsClientCredentialClientTest`、`SilentReloginEnrollmentTest` | 构建层 S1 乙与接口规格给了 `CasApi`、`CasPasswordEncryptor`、`CredentialStore`、`CasLoginOutcome`、密钥别名、偏好键的名字，照用；其余按「做什么就叫什么」与既有取名惯例（测试类是「被测类加 Test」） | 可逆，改名即可 | 无 |
| 2026-12-19 11:14 | D2 本地提交 | 按放权后的 D2 自主拟写提交信息并本地提交 F033 静默重登采集切片（24 个路径），迭代号顺延取 [v162] | 人逐行审查通过（面板答复「审查通过，照此提交」）；收尾五步全过；提交前敏感信息自查零命中；功能提交沿用「类型(范围): F0xx 标题——要点 [迭代号]」的既有惯例 | 可逆，未推送，软回退即可 | 无 |
