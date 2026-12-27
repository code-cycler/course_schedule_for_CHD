# TODO

> 来自 [docs/retro/checkin-assist_v1.md](docs/retro/checkin-assist_v1.md) 的行动项。格式：问题 → 行动 → 核验时机。

## 动画版上手引导优化（design 2026-12-28，新立 feature `onboarding-animation`）

- [ ] **用动画直观引导主要功能与次要按键**。用户反馈当前三页纯文字上手引导（`dual-table-drawer-onboarding` 首版）不够直观，新开 feature 改为带动画的交互式引导，覆盖主页主要功能与次要按键说明。——核验：先经对话内快核对齐表现形式、引导范围与是否保留跳过/重看，再实现并在模拟器与真机看图验收。

## 双课表、侧边栏精简与首次引导（design 2026-12-26，feature `dual-table-drawer-onboarding`，见 [L0](harness/design/dual-table-drawer-onboarding/L0-vision-dual-table-drawer-onboarding.md) · [L1](harness/design/dual-table-drawer-onboarding/L1-contract-dual-table-drawer-onboarding.md) · [L2](harness/design/dual-table-drawer-onboarding/L2-build-dual-table-drawer-onboarding.md) · [ADR-0018](docs/adr/0018-dual-timetable-merge.md)）

- [x] **目标层、契约层与构建层落盘**（2026-12-26）。轻量模式加小波直问：目标层四波十题，契约层与构建层各一波三题。决策记录 0018 与术语表三条已写。——核验：目标层验收 A1 至 C4 与回归 R1 至 R3 是后续唯一口径；契约层标 🔒 的条目与构建层的完成判定，是实现的硬约束。
- [x] **规划段落盘**（2026-12-26）。从构建层六个阶段反推出 16 条任务，编号 F052 至 F067，记在本地功能清单里（不入库）。没写实现代码，停在实现闸门。——核验：开工时按清单顺序做，F054 要人登录一次。
- [x] **往真机装新包之前，先用旧版导出留底**（2026-12-28 完成）。已用真机旧版 `2.5.1` 导出 `2026-2027-1` 课表（21 门，无 `source`），不卸载覆盖安装 `v2.6` 后同步前导出核对 21 条零丢失、逐字段全同、`source` 全为 `student`。——核验：留底文件在手，再去装机。
- [x] **实现第一步先验证班级课表请求**（2026-12-26 完成，见 [R2](harness/design/dual-table-drawer-onboarding/R2-class-table-request-verification.md)）。实测三样请求头都不是必需的，关键是 `ids` 必须用入口页内联脚本里的班级课表编号。——核验：三条相关假设已销账，真机网络库已实测成功取到班级课表。
- [ ] **文档修订与截图排在界面定稿之后**。侧边栏要改成目录，日历同步要挪进独立页，现在截图会作废。README 过时内容的修订同批做。——核验：实现收尾后启动，见下方「README 更新」一节。

## 借鉴 MyCHU 改进与签到收缩（design 2026-12-18，feature `mychu-lessons`，见 [L0](harness/design/mychu-lessons/L0-vision-mychu-lessons.md) · [ADR-0015](docs/adr/0015-checkin-scope-freeze.md) · [ADR-0016](docs/adr/0016-silent-relogin-launch.md)）

- [x] **目标层问卷处理与落盘**（2026-12-18）。主清单 10 条全采纳，批量区 7 条整包采纳。影子意见改采 7 处，盲点纳入 3 处。静默重登经裁决面板定为「做，默认开启」。已落盘：目标层文档、两份决策记录、未决清单、术语表。——核验：L0 验收 A1–C5 作为后续唯一口径。
- [x] **契约层问卷处理与落盘**（2026-12-18）。主清单 18 条全采纳，批量区 8 条整包采纳。影子意见改采 11 处，盲点纳入 3 处。落盘前复核了四条单向门，并定了旧解析器「对拍通过后删除」。已落盘：契约层文档、决策记录 ADR-0017、三份旧记录补条、未决清单、术语表。——核验：[契约层文档](harness/design/mychu-lessons/L1-contract-mychu-lessons.md) §2 是构建层的硬约束。
- [x] **构建层问卷处理与落盘**（2026-12-19）。主清单 22 条全采纳，六条单向门显式确认。批量区 8 条整包采纳。影子意见改采 6 项，盲点纳入 8 项。落盘前确认三事：只前置确定用得上的骨架；契约层执行位置改为应用级执行器；接线拆三小段。已落盘：构建层文档、契约层两处修订、待办、下放日志。——核验：[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md) 的阶段完成判定是实现期的依据。
- [x] **构建层第一步的三项真机验证**。① 完全不拦截能读到首页教学周与课表。② 静默重登的真账号校验：登录、告知、输入、保存时校验。③ 同一会话取一对样本并对拍通过。——核验：三项都过才往下做。见[契约层文档](harness/design/mychu-lessons/L1-contract-mychu-lessons.md) §4。 2026-12-19 构建层：并入阶段 S1 的一个验证包，加上换票链探测共四项。验证之前只写确定用得上的骨架（S0）。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-19 真机：②③ 通过；① 完全不拦截不成立，按契约层 §2.4 的退路通过。三项的结论与证据见构建层文档 S1「四项验证的结论」。
- [x] **旧解析代码删除**。对拍通过后，删文本解析前半段、无人调用的旧转换路径及其单测。动手前向用户确认。——核验：单测全绿，期望输出已冻结成测试样本。 2026-12-19 构建层：阶段 S2，甲切片通过并冻结样本对之后。范围按引用扫描定，新入口要用的位图解析与课程类型判定保留。注入两文件与拦截层同批删。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-19：对拍已通过，样本对与期望文件已冻结入库（提交 a26c54c）。动手时间与文件清单待确认。 2026-12-21：引用扫描发现解析页面脚本文本的主路径还有三条在用链路（静默同步、按编号取学期、登录后追加抓取）。范围改为只删「渲染后单元格」分支、旧转换路径、三个无调用方的仓库入口及其单测，主路径保留（方案甲，人选定）。契约层 §2.4 与决策记录 0017 已加订正。 2026-12-21：收尾。文本解析按方案甲只删没人用的部分，主路径保留（F037，提交 26c4b5c）；注入两文件已删（F038，提交 ca74950）；拦截层按退路保留，不删。调试包登录同步一次正常待设备验证。
- [ ] **第二台设备验证课表同步**。用电脑上的安卓模拟器，构建层由 AI 启动并装包，登录由用户操作。——核验：L0 验收 B10。 2026-12-19 构建层：阶段 S2。本机已有两个现成模拟器，直接用。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-19 补记：届时顺带验证一个候选方案——不恢复拦截，改让页面自己跳转。页面发起的同源请求，新版网页控件不带 `X-Requested-With` 请求头（请求里自报身份的一行标记）。它能否成立取决于各家网页控件的实现，目前尚未在任何设备上验证。背景见[实测记录](harness/design/mychu-lessons/R2-spike-shrink-and-noinject.md) §9.1 的补记。 2026-12-21 加注：人决定跳过，未验。调试包已装到模拟器；登录页空白已查明是模拟器系统时间停在了 2026-10-02，改对后页面正常。登录这一步没做，条目保留。
- [x] **畅课自动重连**。2026-12-19 契约层定为做：纯接口换票，独立的应用级执行器（2026-12-19 构建层修订，原口径是一次性后台任务），轮询主路径与课前自检两处触发，串联静默重登，成功弹吐司。纯接口走不通时退回后台网页控件并在轮询服务里跑。——核验：L0 验收 B11。真机清掉畅课登录态后看自动重连、吐司与轮询恢复。见[契约层 §2.7](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：换票逐跳手写，禁自动跟随，下一跳限定域名；总超时 60 秒。阶段 S3c。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 加注：代码已提交 297ff98 [v180]，待真机 B11。 2026-12-24 勾销：真机两条路都自动重连成功并恢复轮询，见构建层 S3c 实现注记。吐司没有人眼确认，记进下次连手机的清单。
- [x] **换票链探测**（与三项真机验证同属构建层第一步）。先只读分析畅课登录页的公开脚本找换票接口，不用账号。再在调试包里加探测入口，由用户触发做一次受控实测。——核验：探测通过才按纯接口实现；走不通按契约层 §2.7 的退路。 2026-12-19：只读分析已做，未登录的 4 跳全是标准跳转，记录在 `devfiles/l2_probe/public_login_probe_v1.md`。受控实测在阶段 S1 的丙切片。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：受控实测通过（2026-12-20 01:21 七跳走完，终态到达畅课），按纯接口实现。
- [x] **复测「隔一段时间再连」**（现在就做）。先同步一次课表，隔几小时或第二天不同步，直接进连接页。记下三件事：有没有要求输密码，地址有没有经过统一认证的域名，有没有出现「畅课已连接」。——核验：R2 §9.2 第 4 步有结论。静默重登落地后构建层再验一次。 2026-12-19 构建层：排进阶段 S1 的隔天一轮。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：2026-12-21 21:38 验证通过，前提见构建层「四项验证的结论」。
- [x] **课表抓取对照实验**。真机连校园网，不注入假环境，直接打开课表页和首页。读页面里的课表数据对象。——核验：实验结论记档（L0 验收 A6）。2026-12-18 真机实测两遍，结论是「读得到」：免注入下首页和课表页都正常渲染，课表数据对象 1.5 秒生成，周位图同为 53 位。结论见 [R2 §9.1](harness/design/mychu-lessons/R2-spike-shrink-and-noinject.md)。后续由下一条承接。
- [x] **注入脚本瘦身**。原定「读得到就另立专项」，2026-12-18 用户裁决纳入本 feature。抓课表改为直接读教务页面生成的课表数据对象，不再注入模拟环境。`ScriptInjector.kt` 与无人调用的 `JsCompatibilityPolyfill.kt` 下线。读取失败怎么办，在契约层裁决。——核验：L0 验收 B7–B10。2026-12-18 契约层：目标形态定为完全不拦截，读不到先重载一次，转换复用解析器后半段。见[契约层 §2.4](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：读取切片在 S1，收尾与删除在 S2。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：两份脚本已删（ca74950 [v172]）。B7 至 B9 过；B10 未验，见本节「第二台设备验证课表同步」条。
- [x] **静默重登，默认开启**。首次登录弹告知，确认后保存密码。密码用系统密钥库加密。过期后后台重登，守卫三条：验证码即放弃、失败冷却、同账号单飞。现存 `CasApi` 改造为底子，对应测试重写。仓库层无人调用的 `login` 删除。密码采集方式在契约层裁决。——核验：L0 验收 A1–A4、A7。密码链路需人逐行审查。2026-12-18 契约层：采集方式定为登录成功后弹原生输入框再输一次，保存时真实登录一次校验；存储用系统密钥库自写封装；三类不可重试失败挂起到手动登录，网络类冷却。见[契约层 §2.1](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：采集与校验的最小切片在 S1，接线在 S3a。重登链路用派生的专用客户端，不带请求体日志，超时为连接 10 秒、读取 15 秒。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-19 真机：采集与保存时校验通过，系统密钥库在这台手机上可用；接线（S3a）未做。 2026-12-22 勾销：A1 至 A4、A7 逐条有证据，见构建层 S4 的核对记录；S3a 真机 2026-12-21 通过。
- [x] **静默同步命中率留痕**。每次尝试记录结果：成功、登录态过期、网络异常。——核验：导出日志可读（L0 验收 A5）。2027-01-18 前后回看，再定要不要做续期。2026-12-18 契约层：留痕只记五样，独立小文件，按天数保留不少于 35 天，随日志导出。见[契约层 §2.2](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：阶段 S0。保留 35 天，导出日志时在末尾并入一节。原因档用固定枚举，不抄异常文字。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 加注：留痕记录在真机上多次读到；导出日志里的留痕一节待真机导出一次看。 2026-12-24 勾销：真机导出一次日志，留痕一节可读（验收 A5）。
- [ ] **轮询路径失效通知 + 课前连接自检**。轮询遇登录态失效时补一条引导通知。课前预热时自检一次畅课连接。后台自动重连是条件候选：先实测前提，通过后由契约层裁决。——核验：L0 验收 B3、B4。真机清掉畅课登录态后看通知与提醒。2026-12-18：自动重连的前提，真机实测步骤见 [R2 §9.2](harness/design/mychu-lessons/R2-spike-shrink-and-noinject.md)。同日用户答复连接页能免输入连上；隔一段时间的复测待做。同日契约层：提醒用通用强提醒、点开直达连接页、重连后立即恢复轮询；课前自检先自检再决定拉不拉起轮询。自动重连已于 2026-12-19 定为做，见本节「畅课自动重连」条。见[契约层 §2.3 与 §2.7](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：阶段 S3b。自检只在原本要拉起轮询的时刻做；畅课域名未配置要先分出去，不算没网。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 加注：代码已提交 caf18fa [v178]，待真机 B3、B4。 2026-12-24 加注：提醒与自检在新包上验过大半，见构建层 S3b 实现注记；点开到连接页的缺陷已改（[v183]），待真机复验；手机重启后的场景没验。 2026-12-24 再注：模拟器上点提醒到连接页复验通过，真机待复验。 2026-12-26 再注：失效提醒点开到连接页的四条路在真机上通过（验收 B3 勾销）。课前自检的「手机重启后照常触发」仍没验，等下学期有课时窗时做。
- [x] **正式包剔除二维码与数字码，折中口径**。入口收起。相机权限与扫码依赖只在调试包。其余不可达代码交混淆裁剪。红线：两种包的数据库结构一致。契约层先做最小编译验证，不过则升级全量拆。——核验：L0 验收 B1、B2。查清单、依赖与包内容，再做两种包交替安装。2026-12-18：本机实测已做。入口隔开后正式包可构建、裁剪成立，调试包完整，单元测试 474 个全过，见 [R2](harness/design/mychu-lessons/R2-spike-shrink-and-noinject.md)。留给契约层的六个问题在 R2 §8。2026-12-18 契约层：六个问题已裁，见[契约层 §2.5](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：接缝在 S0 落地，装机检查加第五、六查。交替安装在 S4，验收用的正式包用调试密钥补签。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-19 目标层订正：二维码与数字码不再支持，手动也不做，只做自动雷达签到。调试包里现有手动提交代码的删除排在本功能靠后单列一段，动手前逐项确认；见[目标层](harness/design/mychu-lessons/L0-vision-mychu-lessons.md)乙-2 的注记。 2026-12-22 加注：B1 过；手动提交代码已在两种包里删除（3f1c8e3 [v181]）；B2 的交替安装待做，见「验收用的正式包补签」条。 2026-12-24 勾销：交替安装也过了，见构建层 S4 核对记录 12-24 续记。
- [x] **版本号对齐 + 打包前检查**。`CLAUDE.md`、README、`versionName` 统一到 v2.5.1。`scripts/verify_apk.sh` 加一查：tag 与版本名不一致就报错。——核验：L0 验收 C1、C2。2026-12-18 契约层：对齐范围、`versionCode` 不动、检查并入装机前脚本并扩到六查。见[契约层 §2.6](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。 2026-12-19 构建层：第五、六查在 S0；版本号与第四查都在 S4。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：a6698e4 [v182]。
- [x] **文档与代码对账**。`CLAUDE.md` 技术版本行对齐 `libs.versions.toml`。README 增隐私说明一节。实现静默重登时同步改两处：`CLAUDE.md` 的「登录只走 WebView」条，`docs/DESIGN.md` 第一节的非目标。本文件里 12 处旧链接多了 `../` 前缀，点击会跳出仓库，一并改正。——核验：L0 验收 C3–C5。2026-12-18 契约层：对账清单见[契约层 §4](harness/design/mychu-lessons/L1-contract-mychu-lessons.md)。验收 C5 在目标层落盘时已订正，待勾掉。 2026-12-19 构建层：阶段 S4。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：e522ebf、025385f；本文件 14 处旧链接一并改正。
- [x] **开工两步 git 操作**（2026-12-19 完成：设计产出以 a482752 提交到 `master`，共 78 个文件；实现分支 `feature/mychu-lessons` 已开）。构建层层闸门通过后：先把设计产出提交到 `master`，提交前文件清单给用户过目；再开实现分支 `feature/mychu-lessons`。此后每次提交、合并、推送都先问人。——核验：分支存在，工作树干净。
- [x] **阶段 S0 的骨架**。只写确定用得上的：过期类型与五处透传、留痕存储、两种包接缝、数据库结构导出、装机检查第五与第六查。静默重登相关的代码等验证过了再写。——核验：两种构建的单测全绿，从零构建，五查通过。见[构建层文档](harness/design/mychu-lessons/L2-build-mychu-lessons.md)。 2026-12-22 勾销：3729575、f943589、636f754、683f7d4。
- [x] **验收用的正式包补签**。仓库里没有签名配置，命令行构建的正式包没有签名。验收时用 `apksigner` 拿调试密钥补签，不改构建脚本。对外分发的签名方式另行决定。——核验：两种包交替安装，数据不丢（L0 验收 B2）。 2026-12-24 勾销：补签与交替安装都做过，见构建层 S4 核对记录 12-24 续记。
- [ ] **雷达链三条验收**。① 第二次真实课堂自动签到成功（现为 1/2）。② 在场故意用超范围坐标，看降级提醒。③ 本部校区锚点校准。——核验：L0 验收 B6。下次真实课堂。 2026-12-26 加注：人告知本学期往后没有签到了，等下学期有签到时验。

## ux-perf-export 四批实现收尾（2026-09-13 代码全绿：149 测试 + lintDebug + assembleDebug；同日真机验证通过）

- [x] **C/D 批真机冒烟**（2026-09-13 用户确认真机验证通过；A 批此前已单独验证）。
- [x] **B 批 PerfLog 数据留档**（关闭）：打点与迁移同批落地、迁移前基线无法回溯，行为等价以 4 个锚单测（迁移前后全绿）为最终证据；打点已就位，后续任何真机会话 `adb logcat -s PerfLog` 可随时取数。
- [x] **API 28 模拟器核验**（关闭，降为可选）：导出用固定两套配色不依赖 Material You，API 28 与 31+ 走同一份导出代码路径；真机（API 31+）验证已通过，风险极低。若未来收到 API 28 用户反馈再回补。
- [ ] **JDK 固定**（仍开放）：Gradle daemon 若被系统 JDK 26 拉起，mockk（Byte Buddy 1.14.6）不支持会致单测挂——命令行构建前 `export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home`，或在 `~/.gradle/gradle.properties`（用户级，不入库）固定 `org.gradle.java.home`。——核验：下次命令行跑 test 前。
- [x] **DESIGN.md 补记**（2026-09-13 完成，commit b8f7a4d）：§6¾ ux-perf-export 专区（导出配色/性能迁移/UI 修缮/静默同步 + 迭代号映射）+ §6 三条新坑（JDK26 mockk/成员初始化顺序/diff 忽略 id）。

## ux-perf-export 压测修订（design 2026-09-13，grill-W01 全 7 题已逐题裁决，2026-09-13 用户授权后已全部落地工件）

- [x] **R1（Q1）**：L2 D-1 的 `fetchRemoteCoursesOnly` 实现基准由「从 fetchRemoteSchedule 抽」改为「`getRemoteSemesterOptions()` 解析当前学期 remoteId → `getCourseTableHtml(remoteId)`」（在用验证路径）；L1 模块边界表与接口规格同步补 remoteId 解析步骤。——核验通过：grep「从 fetchRemoteSchedule 抽」零命中。
- [x] **R2（Q2）**：L0 风险节补「静默同步更新检测覆盖率取决于 cookie 存活窗口（CAS session 时效），冷启动多为静默 no-op」；L2 D-5 开关文案加「需近期登录过教务系统后生效」。——核验通过：两文件关键词命中。
- [x] **R3（Q3）**：L2 D-4 确认对话框加明示「确认后将以教务数据替换本地全部课程（含你手动添加/编辑的 N 门）」+ 差异清单「本地独有」打标；L0 验收 D2–D3 补该警示要求。——核验通过：L0/L2 各命中。
- [x] **R4（Q4）**：L2 D 新增第 7 点「手动同步导航（onNavigateToLogin）前重置 silentSyncState 为 Idle」，防过期 diff 二次覆盖。——核验通过：设计含互斥条款。
- [x] **R5（Q5）**：L2 D-1 补两边界——`getCurrentSemester()` 为 null 时静默跳过；拉取前 `cookieManager.syncFromWebView` 兜底（对齐 fetchSpecifiedSemester）。——核验通过：syncFromWebView 命中。
- [x] **R6（Q6）**：L1 契约第 8 条 + L2 接口规格表：`lastSilentSyncAt` 由 Long 键改 `stringPreferencesKey` 存 epoch millis 字符串（项目范式一致性）。——核验通过：「Long, 0」零残留。
- [x] **R7（Q7）**：L2 B 批阶段表与详细设计前插「先补 `onWeekSelected`/`coursesByWeek` 派生行为单测作迁移前回归锚」；B 批 DoD「行为目视不变」降级为补充冒烟。——核验通过：回归锚 3 处命中。

## 桌面小部件（design 2026-09-13，ux-perf-export W01 Q1-E 用户勾选但明确「放 TODO」）

- [ ] **今日课程桌面小部件**：Glance/AppWidget 新链路（体量大），从 ux-perf-export 批拆出为独立 feature 后再走设计。——触发：ux-perf-export 批（A/B/C 交付）完成后启动。

## minSdk 28（Android 9）兼容（design 2026-09-01，轻量模式）

- [x] **实现**（2026-09-01）：minSdk 31→28；清理 8 处 ObsoleteSdkInt 恒真守卫；补 2 条 values-en 水课翻译；README/AGENTS.md/CLAUDE.md 版本行同步。`test + lintDebug + assembleDebug` 全绿，APK minSdkVersion=28。
- [x] **API 28 模拟器实测**（2026-09-01 通过，api28-test AVD）：A4 安装/启动/课表 UI（静态色 fallback）；A5 签到辅助页 + 位置 CRUD（Room 2.7.0-alpha 运行时正常 + 持久化）；A6 Mock 定位触发全链路（**addTestProvider 反射旧签名在 API 28 成功** + 前台服务 + 通知 + 停止 Action）；A7 日志导出（私有目录回退路径按设计工作）。
- [ ] **Android 9 真机验收**（用户执行，需校园网/VPN + 教务账号）：WebView 登录教务系统 → 课表抓取渲染（脚本注入链路在真实 WebView 内核上的表现，模拟器无法覆盖）。——触发：拿到 Android 9 真机时。若旧 WebView 内核白屏，先引导用户更新 Android System WebView 再复测。

## README 更新（design 2026-09-01，轻量模式）

- [ ] **补「快速上手」章节截图**：README 中 6 处「📷 截图待补」占位（登录页 / 课表主界面 / 课程详情与编辑面板 / 学期选择器与新学期横幅 / 设置抽屉日历同步区 / 章首总占位），真机截图后替换占位标记。——核验：README 中 grep 不到「截图待补」。〔2026-12-26 加注：排在「双课表、侧边栏与首次引导」界面定稿之后。侧边栏要改成目录，日历同步要挪进独立页，现在截图会作废。见[目标层文档](harness/design/dual-table-drawer-onboarding/L0-vision-dual-table-drawer-onboarding.md)的「明确不做」。README 过时内容的修订也排在那之后〕

## 签到辅助

- [x] **验证假设 D：`requestRebind` 程序化重绑在荣耀上的有效性**（checkin-assist-v2 grill W01 Q1，2026-10-14 真机裁决）：**无效**——冷启动调用成功但未触发系统重绑（onListenerConnected 不出现）；`cmd notification allow_listener`（=手动重开开关）有效。已按设计降级纯引导（警示条 + 去设置，装机场景实证有效）；requestRebind 代码保留无害。L0 假设台账已更新。
- [x] **真机统一验证清单**（2026-10-14，荣耀 SER-AN00）：迁移 v2→v3 ✅（备份文件生成可解析 + user_version=3 + 位置数据保留且管线正常消费）；端到端自测通知管线 ✅（发送→白名单→识别→courseHint→触发 Mock）；A5 会话去重 ✅（16 秒后二次命中跳过）；NLS 心跳 ✅（重绑后 onListenerConnected 落盘）；A6/测试按钮组/位置导出 ✅（UI dump 全元素在位 + 导出 JSON 生成）。**两项新发现**：①开机 BOOT_COMPLETED 被荣耀 BootProxy 扣留（don't meet cpuload，自启动管控，L0 假设 E）②mock channel 曾被降级（mOriginalImp=4→mImportance=3，A9 降级引导有现实意义）。——遗留：位置导出→清数据→导入回环（用户 2 分钟自测，导出已验）+ 真实签到（F007）。
- [x] **grill W01 压测修订执行**（2026-10-13，用户授权 8/8 全部执行）：①假设 D 进 L0 风险台账 + TODO（本节上一条）②L1 契约 2 + L2 B2 加「当前节次课表推断」courseHint 兜底 ③L2 B1 加迁移前 JSON 备份 + DoD 验证项 ④L2 B3 加冷启动无条件 requestRebind + 心跳超阈值低优先级通知 ⑤L2 B4 加位置数据导出/导入入口（与 B1 备份共用序列化器）⑥L1 契约 7 + L2 B5 加无课数据默认行为与状态显示 ⑦CONTEXT 三处术语修订（畅课 ≠ 学习通、自动签到边界悬置加注、v2 选位置规则）⑧L0 验收 A9 具体化为三步验证。——核验：grep「grill W01」在 L0/L1/L2 三份层文件命中。
- [x] **checkin-assist-v2 收尾衔接**（design 2026-10-13 收尾面板裁决，压测已完成 2026-10-13）：由 long-running-agent 从 L2 的 B1–B5 阶段表反推 feature_list，**单线程**顺序开工（B1–B4 可立即开工，B5 挂假设 B/C 闸门）。——已完成（2026-10-14 至 2026-10-15）：F002–F006 = B1–B5 全部交付置 true（见 feature_list）。

- [x] **App 内加「停止虚拟定位」入口**（2026-07-28 实现）：签到辅助页「模拟签到触发」下方加了「停止虚拟定位」按钮，`MockLocationService.isRunning` 标志控制其仅在会话激活时显示，点击调 `MockLocationController.stop`。代码已编译通过，待真机重连验证。
- [ ] **验证假设 A：签到通知可达性 + 关键字校准**（checkin-assist-v2 L0 W00 要点 16，合并原「开学后校准签到关键字」遗留项）：**2026-10-27 部分裁决（v3 假设台账）**——同日两次雷达点名，10:26 推送到达（NLS 收到且记录）、17:02 **零推送**（畅课点名记录存在而本 App 通知记录无条目、NLS 当天活跃）→ 假设修正为「通知投递不稳定」，轮询升主通道有实证。原 A1 强杀畅课场景验证**降为可选**。关键字校准已实证：雷达点名通知标题「雷达点名」含用户配置关键字「点名」，10:26 那条若管线活着可命中。——触发：下次真实签到（可选，优先级低）。
- [x] **v3 前置：畅课连接 token 捕获链路真机复盘**（2026-10-27 实证，v3 L0 风险节假设 C 追加；**2026-10-28 F008 完成**）：真机 DataStore 全量键扫描无 `checkin_tronclass_token` 键——token 从未落库。复盘结论四层根因闭环（[v137]）：①鉴权实锤为 httpOnly session cookie（非 localStorage Bearer token）②localStorage 本就无 token 键 ③readToken 跨线程读 WebView.url 静默死 ④302 跟随污染成 400。修复后 CookieManager 全串 319 字符落库 + 测试连接自检 200（A1' 前置达成）。

## 签到辅助 v4（design 2026-10-29 三层闭合，见 [harness/design/checkin-assist-v4/](harness/design/checkin-assist-v4/)）

- [x] **三层设计闭合**（2026-10-29）：L0（W00 18/18 + W01 两题：自适应间隔/失败测试纪律）/ L1（W00 22/22 + W01 匹配规则：规范化+剥尾缀；R1 四项缺口契约化）/ L2（W00 17/17：五批 D1–D5 + 横切纪律五条，v148 起）；层闸门全过；[ADR-0010](docs/adr/0010-qr-number-checkin-expansion.md) + [R1 事件复盘](harness/design/checkin-assist-v4/R1-radar-skip-ambiguous-incident.md) 落盘。收尾面板裁决（2026-10-29 用户追加约束）：**单线程开工 + 先 grill 压测后 long-running，但两者启动均由用户显式发起**（agent 不自动衔接，本条为待办锚点）。
- [x] **规划段完成**（2026-10-29，long-running-agent 规划段）：从 L2 D1–D5 反推 feature_list **F014–F018**（passes=false，含每 feature 详细验证 steps + 依赖注记）落盘；claude-progress.txt SESSION 18 记录。**实现启动由用户显式发起**（用户约束「只出计划，暂不实现」）——发起时按 F014（P0）→ F015 → F016 → F017（挂 A1'' 数据）→ F018 单线程顺序。
- [x] **L0 W00 处理**（2026-10-29，18/18 全采纳含单向门 5/11/14 显式勾选）：L0 层文件落盘 + [ADR-0010](docs/adr/0010-qr-number-checkin-expansion.md)（修订 ADR-0008 决策 2/6，数字/二维码条件解除）+ CONTEXT 四节修订（签到辅助范围 / 无人值守 / 监听探针 / 在场兜底）+ 假设台账 J/K/L/M 开账。畅课 2.16.1 静态校验证据存归档问卷出题依据（四端点健在 / 数字 4 格码 / QR 内容 JSON / Rollcall 模型含 number_code+lat/lng / 错误码全表）。
- [x] **grill W01 压测修订执行**（2026-10-29 压测 10/10 裁决，用户授权后 10/10 全部落地）：①Q1 CourseTitleMatcher 收编 CourseHintExtractor（单源匹配器，轮询+通知双链）→ L1 §2.3 扩展 ②Q2 引擎对 number/qr 同步拉详情作预检（与雷达 lite 同构），探针保持纯观察 → L1 §2.1/§2.4 ③Q3 回落按类型分流（number/qr 跳过 Mock 直达兜底深链）→ L0 范围·丙 + L1 §2.4 ④Q4 新增假设 O（lite 对 number/qr 响应形态）入 L0 台账 + A1'' 观察面扩项 ⑤Q5 探针生命周期一轮（rollcallId 去重表）→ L1 §2.1 ⑥Q6 兜底链首次使用一次性风险确认（⚠ ADR-0010 补款，逐条确认）→ L1 §2.8 + ADR-0010 ⑦Q7 新增假设 P（签到后列表形态）→ L0 台账 ⑧Q8 探针错误纯留痕不分类（SessionExpired 唯一来源=轮询主端点）→ L1 §2.1 ⑨Q9 logRaw 专用通道（仅响应原文行 4KB）→ L2 D1 ⑩Q10 D1 DoD 改链路可见性口径（Auto(wh) 降期望注记）→ L2 D1。——核验通过（2026-10-29）：「grill W01」L0×4 / L1×8 / L2×3 锚点命中；假设 O/P 两行在 L0 台账；logRaw 在 L1/L2；ADR-0010 决策 3 补款 + L1 §2.8 首次确认条款落地。
- [ ] **courseHint 匹配桥 P0**（R1 事件实锤，2026-10-29 14:00 雷达点名 SKIP_AMBIGUOUS(n=3) 复盘：节次边界推断无果 + 签到自带 course_title 未使用）：`CourseTitleMatcher`（规范化+剥尾缀，规则见 [L1 §2.3](harness/design/checkin-assist-v4/L1-contract-checkin-assist-v4.md)，R1 三对实证名单测锚）+ PollingService 接线（course_title 优先、节次推断降兜底）+ 引擎位置闸留痕加密度 + 通知文案语义区分（未能自动签到 vs 提交失败）+ AppLogger 行长放宽 ≥4KB。——核验（grill W01 Q10 改链路可见性口径）：下次任意真实点名日志可回答「effectiveHint / course_title 匹配与两级匹配各命中多少 / 终态为何」；同场景（wh 挂课 tag）应 Auto(wh) 降为期望注记而非 DoD 本体。｜**2026-10-30 [v148] 代码完成**（F014 D1：Matcher+收编通知链+接线+selectTraced 留痕加密度+文案语义+logRaw 通道；单测含 R1 三对锚全绿）——余真机链路可见性核验。
- [ ] **探针批实现**（L0 范围·甲）：轮询响应全量落日志 + 新 rollcall 追发只读探针（lite/详情/变体，每 rollcall ≤ 3 次，发现即追发）+ 类型解析接线（`type`/`isRadar`/`isNumber`）+ 脱敏与 4KB 截断 + **自适应间隔**（无签到 30s / rollcall 存续期 15s，W01 Q1 定稿，修订 v3 L1 §2.4——v3 侧注记已加）。实现后装机脱机独立监听。——核验：下次真实签到导出日志回答假设 J/K（A1''）+ 拍点间隔两档可区分（A6''）。｜**2026-10-30 [v148] 代码完成 + 真机回归全过**（F014 D1：RollcallProbe 三连生命周期一轮 + 类型解析 + logRaw + adaptiveTickMs；320/320 单测绿；装机后测试连接自检 200 / 模拟触发管线 + 位置闸日志首秀 / 端到端通知全链 / 拍点 30.4s 基档全 ✓）——余：脱机独立监听，下次真实点名（周四 11/5 14:00 = R1 同场景）导出日志核验链路可见性 + 采 J/K/O/P 数据。附：轮询区「每 30 秒查一次」文案过时，随 F015 装机批顺带修。
- [ ] **A4'' 必然失败场景测试**（W00 补充声明新增）：在场故意超范围错误坐标提交 → 验证 `radar_out_of_rollcall_scope` 真实路径 + 降级强通知 + 事后补签；错误尝试每场景 ≤ 1 次。——触发：探针批装机后，第一次在场的真实雷达点名。
- [ ] **畅课版本漂移轻流程**：畅课升级（2.16.1 → 更新）后重拉 APK 静态校验四端点。——触发：探针/自动链异常排查时，或发现畅课版本号变化时。

## QR 签到自动化 + 数据导出 + 页面优化（实现完成 2026-11-04 [v152–v157]，feature-qr-checkin-export-ui，见 [L0](harness/design/qr-checkin-export-ui/L0-qr-checkin-export-ui.md) + [ADR-0014](docs/adr/0014-qr-checkin-launch-export-governance.md)）

- [x] **L0 W00 处理**（2026-11-03，21/21 全采纳含单向门 3/11 显式勾选 + 小波 3 题：App 内手册屏 / 藏不删·开发者区折叠 / 手册集中+分区副文案）：L0 层文件 + ADR-0014（QR 链启动 + 脱敏红线 + AGPL 隔离）+ OD 假设 K 条目改写（兜底链不等 K）+ CONTEXT 两新术语（签到历史 / 脱敏导出）落盘。THU 调研证据（data 服务器生成 / 时效 1–4s / QR 内容 URL 两编码）与 CHD bundle 实证（source="qr" 静态证据）存归档问卷出题依据。
- [x] **L1 契约层**（2026-11-03，W00 25/25 全采纳）：[L1 层文件](harness/design/qr-checkin-export-ui/L1-qr-checkin-export-ui.md) 落盘——模块边界表 14 行 + §1–§8 契约（判型/解析器/提交器/UI/数据体系/页面六分区/手册/测试/选型复核 5×200）；层闸门通过。
- [x] **L2 构建层**（2026-11-03，W00 20/20 全采纳）：[L2 层文件](harness/design/qr-checkin-export-ui/L2-build-qr-checkin-export-ui.md) 落盘——六批 E1–E6（识别栈闸门→后端→UI 接线→导出→重组手册→统一验收）+ 横切纪律七条 + A2‴ 等待期挂起策略；层闸门通过。三层设计闭合。
- [x] **收尾面板裁决**（2026-11-03）：**单线程开工** + **接受压测**（grill-questionnaire 对三层设计 8 维度压测，压测完成后再提议 long-running 规划段衔接——Q4 条件题误答已按规则忽略）。三波 W00 全采纳零取消（预勾退化边缘警告已提示）。
- [x] **grill 压测完成**（2026-11-03，W01 10 题全作答：9 推荐采纳 + Q5 单向门用户勾 A「课程名/位置名/老师名/rollcallId 不脱敏」→ ADR-0014 决策 4 补款）：9 条工件修订经授权全部落地（L0 四处 / L1 五处 / L2 两处——含**执行主体定案：子代理写码全批 + 主 agent 审查门 + 任务包模板**）；OD 新增 Tab 化备选条目。问卷归档。
- [x] **long-running 规划段完成**（2026-11-03，用户确认衔接）：feature_list 追加 **F021–F026**（= L2 E1–E6：识别栈闸门/后端先行/UI 接线合批/导出链/重组手册/统一验收；每 feature 详细验证 steps + 依赖注记 + 子代理任务包要点）；progress SESSION 22 落盘。**实现停点裁决 = 压缩后继续**——用户执行 /compact 后发「开始实现 F021」，实现期从落盘文件（feature_list + 三层文档 + ADR-0014）重建上下文（long-running §5.3 机制）。
- [x] **实现启动**（2026-11-03 压缩后继续，用户发「[$long-running-agent] 开始实现」）：设计轮工件治理 commit `b736579` 后按落盘文件重建上下文开工（单线程 E1→E6，子代理写码 + 主 agent 审查门）。
- [x] **F021 识别栈闸门（E1）**：ML Kit 17.3.0 + CameraX 1.6.2 五依赖入 toml + QrAnalyzer（可复用识别件：流式帧 close 纪律 + 相册静态识别）+ QrScanTestScreen 闸门屏（CAMERA 运行时权限/denied 降级卡/检出即停 clearAnalyzer/重扫代际/生命周期解绑释放）+ 「测试与调试」区入口按钮。——**三步闸门全过**：①编译+dependencyInsight（CameraX 全族单一 1.6.2、compose 家族仍 BOM 1.7.0 无拉高）②真机拍码（Mac 屏大图 A1 → 回填 175 字符与造码原文逐字符一致，来源「拍码」）③相册识别（Photo Picker 选图 → A1 回填逐字符一致，来源「相册」）。clean+lint（Manifest 补 uses-feature camera required=false）+ verify_apk 三查（621 条目）+ 装机 v2.4_20261103_233234 + NLS Live 在列；350 单测零破坏。zxing 备选链未触发。E3 交接注记：闸门屏按钮叠亮背景对比度低（正式屏加底衬）；测试图存 `/sdcard/Pictures/qr_gate_test/`（6 形态）。
- [x] **F022 后端先行（E2，纯 JVM 无真机窗口）**：QrPayloadParser（四形态容错集 + 紧凑格式自研解码「先分段后转义还原」+ data 42 字符前置闸 + '+' 字面保护）/ QrCodeSubmitter（单发不重试 + sealed Result 全错误族 + v149 Content-Type 教训）/ ProbeSampleStore（JSONL 环形 cap 100 + 完整响应 4KB 截断）/ checkin_history 表九列双索引 + MIGRATION_4_5（迁移前备份对齐既有纪律 + buildMigrations 接线）+ Repository record 单一写入口 / RollcallKind.QR 判型纯增量插行（number 安全侧不变）+ Skipped.QrDetected 引导族终态 / UserPreferences key + Koin。——421/421 单测全绿（350 零破坏 + 71 新增）；lint 0 Error；**AGPL 隔离自检过**（10-gram shingle vs THU 副本：43 命中全为协议事实字符串，零逻辑文本段相同）。取舍：迁移测试退 SQL 形态锚（无 room-testing 先例，真机验证随 E3）；Probe 采集点接线留 E3。
- [x] **F023 UI 与接线合批（E3）**：QrSubmitScreen 三区（拍码复用 QrAnalyzer/相册/粘贴即时解析）+ 深链 `qr_submit/{id}?courseHint=`（MainActivity extras 归一）+ 首次确认 AlertDialog（**确认即提交** grill Q1）+ 手动入口组双兜底（RecentRollcall 进程缓存 cap10 → 历史近 2h 无 Submitted 兜底「状态未知」红字）+ 引擎 QR 分流（number 同位零请求 markSession）+ PollingService QrDetected 引导通知（老渠道/同 id 覆盖/不回落 Mock）+ 历史写入四处接线（recordOnce 去重）+ Probe 采集点。——455/455 单测（+34）；**真机验收全段**：迁移 4→5 实证（v4 备份文件生成）；A2‴ 可控段全链（深链→相册识别→预览卡（脱敏+时效）→确认框四要素→真实提交→**404 拒绝态**「服务端拒绝（HTTP_404），本次未签上」+ 按错误类型重试）；一致性警示红卡（警示但允许提交）；手动入口历史兜底数据流闭环。装机 v2.4_20261104_004740 + NLS Live 在列。A1‴ 端到端模拟挂 E5 冒烟⑥；视觉两记录项留 E5（courseHint 屏头/布局轻微侵入）。
- [x] **F024 导出链（E4）**：CheckInDataExporter（`chd-checkin-export/1` 三节 schema 纯函数组装 + 脱敏函数族——坐标 >3 位小数一律截断至 3 位【审查门修正，原 ≥5 位触发漏 4 位 ≈11m】/deviceId 前 8 位/凭据形态串 REDACTED/digest 256 上限；组装层零凭据接触红线 grep 自查过）+ SAF 另存与 FileProvider 分享（对齐 LogExporter 范式）+ 「签到历史」卡片区（最近 10 条 + 查看全部同页展开 + 导出/分享 + 导出中禁用态）。——474/474 单测（+19：脱敏矩阵 + schema 序列化 MiniJson 取舍）；**A5‴ 真机闭环全过**：SAF 另存落盘 `Download/chd_checkin_export_20261104_012658.json`（3.3KB）+ 分享 Sheet 文件附件形态 + 导出文件核验（凭据 7 项零命中/坐标零残留/rollcallId 与课程名原样/三节齐全）。装机 012526 + NLS 荣耀坑 1 触发已 adb 恢复。
- [x] **F025 页面重组 + 手册（E5，一批两步）**：六分区破坏式重组（状态总览四只读芯片/手动提交/签到历史/使用手册/畅课连接与轮询合并/签到位置/开发者选项**默认折叠** 9 工具藏不删）+ 分区副文案 + 权限行归并 + 真删清单（自适应间隔文案对齐 adaptiveTickMs 两档/旧三分区标题合并/无死入口）；ManualScreen 6 节 49 条四字段手册 + 独立路由；E3 两视觉记录项修复（上下文卡/间距）。——474/474 全绿；**A3‴ 视觉时点 2 十项 10/10**；**A4‴ 手册 49 条代码级核对全对应**；冒烟⑤测试连接 PASS + ②位置立即触发 PASS（FGS logcat 实锤+条件渲染反证+副作用清零）；①链路等价/③④留 E6/⑥裁决不加注入钩子（A1‴ 端到端维持自然观察）。审查门 viewModel 双重调用点守恒。装机 014446。
- [x] **F026 统一验收（E6）**：A1‴–A6‴ 全表核对完成（A3‴/A4‴/A5‴/A6‴ 即过；A1‴ 终验/A2‴ 自然段挂起自然观察=假设 K/Q/R 裁决窗口）；冒烟收口（②⑤③④真机 PASS，①链路等价，⑥维持自然观察不加注入钩子）；**行为零改动终审过**（引擎 +9 零删行、NumberCode* 服务层零 diff、雷达链纯增量）；DESIGN.md 补记 §7⅞。挂起项清单：A2‴ 自然段/假设 K 探针/A1‴ 终验（=假设 R）/假设 Q——下次真实 QR 签到一次收齐。

## 数字签到链 v151 动工 + 边界探索收口（design 2026-11-03 feature-number-checkin-boundary，见 [B6](harness/design/checkin-assist-v2/B6-number-checkin-boundary-research.md) + [ADR-0013](docs/adr/0013-number-checkin-remoteinput.md)）

- [x] **F2 分型分发（feature_list F019）**：`source`/`is_number` 判型 → number 类型不打雷达 answer（404 根除）+ 横幅改「检测到数字签到」引导文案。——核验：数字签到场景日志无 404、无误导性「提交失败」横幅；单测覆盖判型分发。**[v151] 代码完成**（判型单源 `RollcallKind`（source+is_number+is_radar，type 恒 "another" 弃用）+ 引擎 number 分流（零请求 + markSession 防重拍重引导）+ 引导通知不回落旧管线；单测 335/335 全绿（+11）；装机 v2.4_20261103_193201，NLS Live 绑定正常）。余真机自然核验：下次真实数字签到日志无 404 + 引导通知一次不重发。｜**2026-12-18 范围冻结（[ADR-0015](docs/adr/0015-checkin-scope-freeze.md)）**：余真机核验项关闭，功能保留在调试包、不进正式包。｜**2026-12-24 收口**：判型与「检出数字签到只提醒、不代签」在两种包里都保留（手动提交代码已于 2026-12-21 删除，F051）；真机核验项已随范围冻结关闭，单测覆盖判型分发。勾销。
- [ ] **F3 RemoteInput 代提交链（feature_list F020，依赖 F019）**：通知 RemoteInput 直输 4 位码 → `PUT answer_number_rollcall {deviceId, numberCode}`（cookie 通道 + Content-Type，v149 教训沿用）→ 结果通知；`wrong_number_code` 绝不自动重试（**10 次额度保护**，ADR-0013 决策 4）+ 首错附额度提示；首次使用一次性风险确认（ADR-0010 决策 3，文案补额度机制）。——核验：mockwebserver 全错误族单测 + 真机 RemoteInput 交互（荣耀 MagicOS 通知直输回执）。**[v151] 代码完成**（NumberCodeSubmitter 单发不重试 + RemoteInput 通知挂 v114 老渠道避荣耀降级 + Receiver 收码链（normalize 全半角容错 → 确认闸 → goAsync 8s 提交）+ NumberConfirmActivity 首次确认续传码一键提交 + DataStore 确认态；单测 350/350 全绿（+15）；装机 v2.4_20261103_194241，装机后 NLS 失绑已 adb disallow/allow_listener 恢复）。余真机自然核验：①下次数字签到通知直输端到端（A3''）②RemoteInput 键盘回执交互 ③A2'' 数字计数 0/2 起算。｜**2026-12-18 范围冻结（[ADR-0015](docs/adr/0015-checkin-scope-freeze.md)）**：余真机核验项与数字计数关闭，功能保留在调试包、不进正式包。｜**2026-12-24 记为作废**：手动提交代码已于 2026-12-21 随 F051 从两种包删除（通知直输、确认页、接收器都在内）。上面「保留在调试包」是 2026-12-18 的口径，已不成立。原文保留。
- [ ] **广播机制设计连接**（用户构想，悬置——OD 同源条目）：在场同学经本 App 上报本课数字码 → 通信同步到其他 App 实例代提交；**具体方案后续再考虑**（通信载体/隐私/滥用/可靠性全未设计）。——触发：用户发起设计时。｜**2026-12-19 记为不做**：与「数字码签到不再支持」冲突（[目标层](harness/design/mychu-lessons/L0-vision-mychu-lessons.md)乙-2 的订正）。构想原文保留。
- [ ] **api_version 降级旁路观测**：下次真实数字签到窗口内，探针对 `student_rollcalls` 附旧 `api_version` 参数 GET 一次（只读、≤3 次纪律内）；预期大概率仍 null，结果回填 B6。——触发：下次数字签到。

## 签到辅助 v3（design 2026-10-27 进行中，见 [harness/design/checkin-assist-v3/L0-vision-checkin-assist-v3.md](harness/design/checkin-assist-v3/L0-vision-checkin-assist-v3.md))

- [x] **L0 W00 处理 + 假设 F 裁决**（2026-10-27）：17:02 漏检双断点实证（通知零推送 + token 未落库轮询未运行）；ADR-0008（自动签到启动）、ADR-0009（地图选点回归）落盘；OPEN-DECISIONS 自动签订单向门解除；CONTEXT 签到辅助 / 畅课 / 签到位置 / 虚拟定位四节修订。
- [x] **双保活边界裁决落 L0**（W00 要点 18 留空转 W01；2026-10-27 W01 提问波裁决）：保本 App = WorkManager 周期兜底按课时有窗调度（课前确保服务在位 + 窗内检查拉起 + 校区差异化，假设 I）；不保畅课（轮询/代签直连服务器不依赖其进程）；黑科技级维持排除。已回填 L0 范围第 5 项（戊·双保活）与边界第 4 条。
- [x] **L1-contract W00 + L2-build W00 处理**（2026-10-27）：L1 15/15 全采纳（补充声明「监听到签到消息就强通知」并入 L1 §2.8 + L0 丁块）；L2 14/14 全采纳（六批 C1–C6 + 横切纪律五条）；三层设计闭合（L0/L1/L2 全链 W00 齐备）。
- [x] **grill 压测 W01 + 9 条修订执行**（2026-10-27，用户授权全部执行）：Q1 窗口数据只认本地（教务网络从轮询链路剥离）→ L1 §2.4 + L2 C2；Q2 C1 第 0 步根因诊断探针 → L2 C1；Q3 A2' 连续两次 + 观察期文案 → L0 + L2 C6；Q4 Submitted 附位置名/坐标/匹配依据 → L1 §2.2；Q5 A3' 确定性口径（最坏 40s 提交、≥50s 窗口可完成）+ 发现延迟对账字段 → L0 + L1 §2.9；Q6 课中短窗口兜不住已知限制 + 轮询自检心跳 → L0 风险节 + L1 §2.6；Q7 三链能力矩阵（自动链前后台皆可/Mock 链仅前台）→ L0 S1'/S2'；Q8 通知 id 绑 rollcallId + NLS 让位条件 → L1 §2.8；Q9 课时有窗 vs 签到窗口术语 → CONTEXT.md（已落）+ L0/L1 用词统一。8/8 维度全覆盖，压测终止。
- [x] **checkin-assist-v3 收尾衔接**（2026-10-27 收尾面板裁决，压测已完成；**已发生**）：进 long-running-agent 从 L2 C1–C6 反推 feature_list 单线程开工（F008–F013 = C1–C6）。截至 2026-10-29：C1–C5 全交付（F008–F010/F012 true），C4 尾项 A2'（连续两次真实课堂自动提交）与 C6 统一验收（F011/F013）等真实课堂触发。
- [x] **验证假设 B/C：畅课签到 API 与登录态来源**（checkin-assist-v2 L0 W00 要点 3；2026-10-15 完成，静态分析替代抓包——畅课为 Capacitor 混合应用业务逻辑全在 JS 明文，见 [B5-trpc-api-research.md](harness/design/checkin-assist-v2/B5-trpc-api-research.md)）：B 通过（`GET /api/radar/rollcalls` 进行中列表）；C 有条件通过（学校 CAS 登录 + Bearer token 存畅课 Web localStorage）。**B5 轮询闸门已过**，运行时校准点（token 有效期/CHD 域名）由 B5 实现消化。

## 跨学期自动检测与切换（design 2026-08-31，见 [harness/design/cross-semester/L0-cross-semester.md](harness/design/cross-semester/L0-cross-semester.md)）

- [x] **实现**（2026-08-31，[v115]）：日期规则 2/15、8/15（含当日）+ ON_RESUME 过期检测 + 可关闭横幅 + 点击免登录获取/直接切换 + 同步自动追加 + `promoteCurrentSemester` 升级规则。`./gradlew test` 全绿（SemesterInferenceTest 9 / ScheduleViewModelTest 7 / LoginViewModelTest 6 / CourseRepositoryImplTest 8）。
- [x] **真机回归**（2026-08-31 通过）：横幅出现/关闭/次日重现；横幅点击获取（Cookie 有效与失效两分支）；顶栏同步自动追加；本地切换学期、「获取其它学期」、非当前学期表头降级不破坏。
- [ ] **开学后实测教务边界行为**（真实账号）：①教务首页「本周为第X教学周」在 8/15–开学间的显示；②`dataQuery.action` 的 `semesterId` 何时切新学期；③新学期课表发布时点（0 门降级路径频率）。→ 校准「同步自动追加」与降级文案。——核验：开学首次同步时。

## 流程 / 规范（跨功能复用）

- [x] **DoD 模板加两条前置**（2026-10-27 checkin-assist-v3 L2 落实）：①「真机验证窗口」（C1/C5 批 DoD 已含真机必连要求）；②「无真实数据时如何验证」（mockwebserver 模拟三端点 + 模拟通知替代并注明）。见 [L2-build-checkin-assist-v3.md](harness/design/checkin-assist-v3/L2-build-checkin-assist-v3.md) §3。——核验：下个功能设计时沿用此模板。
- [ ] **grilling 第一波前置硬约束**：涉及第三方 SDK/外部依赖的功能，把免Key/室内精度/依赖体积/坐标转换等作为必答项，避免方案反转。——核验：下次做此类功能时。
- [x] **荣耀机型坑汇总到 `CLAUDE.md`**（2026-10-29 完成）：新增「⚠ 荣耀真机坑速查」节（NLS 重装不重绑/HIGH 渠道自动降级/requestRebind 无效/BOOT_COMPLETED 扣留/增量残包/uiautomator dump 不稳/OSM 瓦片丢包，各附验证 adb 命令）。——核验：连真机前先查该节。
- [ ] **编码规范（反射/系统 API）**：反射必须解包 `InvocationTargetException`；系统 API 方法名用 `javap -classpath android.jar` 查 jar 不信网传；能编译期直接调用就不反射。——核验：写反射代码时。
- [ ] **权限设计覆盖两类**：运行时申请 + 外部设置页（含回到前台刷新机制）。——核验：下次做权限功能时。

## 同步不再打回旧学期（design 2026-09-01，轻量模式，见 [harness/design/cross-semester/L0-sync-preserve-semester.md](harness/design/cross-semester/L0-sync-preserve-semester.md) + [ADR-0005](docs/adr/0005-sync-current-semester-monotonic.md)）

- [x] **实现 D1–D6**（2026-09-01，[v118]）：`onCasLoginSuccess` 只升不降 + 解析失败中止 + Step3.5/0 门 toast；`parseHtmlToCourses`:348 / `fetchCourseTableWithOkHttp`:219 / `fetchRemoteSchedule`:406 移除 `saveCurrentSemester`；`AppNavigation`:114/141/169 回退改「当前学期→最近入库学期→日期推断」；`LoginUiState`:20 默认置空；删除表单登录死代码（login/onWebViewLoginSuccess/onFetchCourseTable/fetchCourseTableAndNavigate 等 8 方法 + LoginScreen.kt）。——核验：`./gradlew test` 134/0 失败 + assembleDebug + lintDebug 全绿；LoginViewModelTest 9 用例含只升不降三场景。
- [x] **静态清点**：`grep -rn "2024-2025-1" app/src/main/java` 仅剩注释/语义说明，无活动路径。——核验：grep 时。 2026-12-24 核对：主代码里 18 处全在注释与文档注释里，没有活动路径。
- [ ] **真机验证跨期窗口同步**（真实账号，校园网/VPN）：过渡期点「同步」不踢回旧学期、toast 正确；教务已切新学期时同步自动升级。——核验：下一个跨期窗口首次同步时。
