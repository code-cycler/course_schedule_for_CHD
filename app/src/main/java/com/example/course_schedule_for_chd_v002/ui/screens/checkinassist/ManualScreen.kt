package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.util.BuildFlags

/**
 * [v152] E5 手册屏（L1 §6.3 契约）：静态数据结构 List<ManualSection> → ManualEntry
 * （控件名/干什么用/什么时候点/结果是什么 四字段），条目与签到辅助页重组后的实际控件
 * 一一对应（A4‴ 清单核对数据基础）；纯静态列表，不进 UiState/ViewModel，无搜索/收藏。
 *
 * 分节对齐签到辅助页 7 个可见分组（六分区 + 手动提交），手册自身入口不在手册内列条目。
 */

/** 手册条目：一个页面控件一条（what=干什么用 / whenToUse=什么时候点 / result=结果是什么） */
data class ManualEntry(
    val controlName: String,
    val what: String,
    val whenToUse: String,
    val result: String
)

/** 手册分节：对齐页面分区（title + 副文案与页面一致 + 条目列表） */
data class ManualSection(
    val title: String,
    val subtitle: String,
    val entries: List<ManualEntry>
)

/** 手册里与二维码有关的分节标题。整节 7 条，正式包不显示（契约层 §2.5） */
private const val QR_SECTION_TITLE = "手动提交（二维码）"

/** 手册里与二维码有关的第 8 条：开发者选项末尾的「QR 识别测试」按钮 */
private const val QR_TEST_ENTRY_CONTROL = "「QR 识别测试」按钮"

/** [v168] 手册里调试维护的条目：开发者选项末尾的换票链探测与维护动作，正式包不显示（构建层 S1 丙、丁）。[v177] 加「制造挂起现场」；[v178] 加「改坏畅课凭据」 */
private val MAINTENANCE_ENTRY_CONTROLS = listOf(
    "「换票链探测」按钮",
    "「清除教务登录态」按钮",
    "「清除畅课登录态」按钮",
    "「立即自检一次」按钮",
    "「制造挂起现场」按钮",
    "「改坏畅课凭据」按钮"
)

/** 静态手册数据，全量（随 E5 重组后的实际控件盘点编写；改页面控件须同步改这里） */
private val manualSectionsAll: List<ManualSection> = listOf(
    ManualSection(
        title = "状态总览",
        subtitle = "四项核心状态与健康度一览",
        entries = listOf(
            ManualEntry(
                controlName = "「畅课连接」芯片",
                what = "只读显示畅课账号是否已连接（token 在库）",
                whenToUse = "想一眼确认轮询/自动签到的前提是否就绪时",
                result = "纯状态展示；连接/断开操作在「畅课连接与轮询」区"
            ),
            ManualEntry(
                controlName = "「轮询通道」芯片",
                what = "只读显示课时有窗轮询开关的开/关状态",
                whenToUse = "怀疑上课时段没被自动查签到时",
                result = "纯状态展示；开关在「畅课连接与轮询」区"
            ),
            ManualEntry(
                controlName = "「自动签到」芯片",
                what = "只读显示 GPS 雷达自动提交开关的开/关状态",
                whenToUse = "确认签到会不会被自动处理时",
                result = "纯状态展示；开关在「畅课连接与轮询」区"
            ),
            ManualEntry(
                controlName = "「通知监听」芯片",
                what = "只读显示通知使用权（NLS）是否已授权",
                whenToUse = "畅课通知链路无反应、排查监听状态时",
                result = "未授权时到「畅课连接与轮询」区的前置权限行开启"
            ),
            ManualEntry(
                controlName = "NLS 警示条（验证监听 / 去设置）",
                what = "超过 24 小时无监听心跳时页面顶部出现警示；「验证监听」发探针通知实测回调，「去设置」跳系统通知使用权页",
                whenToUse = "看到「通知监听可能未生效」警示时（荣耀真机常见授权但未绑定）",
                result = "验证监听=3 秒内收到探针提示正常，否则提示重开开关；去设置=在系统页关掉再重开本应用的通知使用权"
            )
        )
    ),
    ManualSection(
        title = "手动提交（二维码）",
        subtitle = "检出未自动处理的签到，点按拍码补交",
        entries = listOf(
            ManualEntry(
                controlName = "手动提交条目卡",
                what = "列出近期检出、尚未成功提交的签到（进程内缓存 + 历史表近 2 小时兜底双源）",
                whenToUse = "二维码签到被检出后（自动链不代交 QR），或你想手动补交时",
                result = "点按进入拍码/相册/粘贴三入口提交页"
            ),
            ManualEntry(
                controlName = "「状态未知，可能已关闭」标注",
                what = "红色小字，表示该条目来自历史兜底源（非实时缓存）",
                whenToUse = "条目信息里出现该标注时",
                result = "提示签到可能已关闭；提交结果以服务端判定为准"
            ),
            ManualEntry(
                controlName = "拍码区（提交页）",
                what = "相机实时取景，对准现场二维码自动识别",
                whenToUse = "老师屏幕/现场有码、可以直接拍时",
                result = "检出即停止扫描并回填解析结果，确认后可提交"
            ),
            ManualEntry(
                controlName = "「从相册选二维码图识别」按钮（提交页）",
                what = "选一张相册图片做静态二维码识别",
                whenToUse = "拍码不便，或已有二维码截图时",
                result = "识别成功回填解析结果；失败提示重新选图"
            ),
            ManualEntry(
                controlName = "「粘贴二维码内容」输入框（提交页）",
                what = "粘贴二维码链接 / JSON / 紧凑串，输入即解析",
                whenToUse = "同学转发给你二维码内容文本时",
                result = "解析成功提示可提交；不是畅课二维码内容会即时报错"
            ),
            ManualEntry(
                controlName = "「提交二维码签到」按钮（提交页）",
                what = "以你的畅课身份代提交该二维码",
                whenToUse = "预览确认是本场签到后尽快点（二维码秒级时效）",
                result = "成功=已提交；过期=提示重拍重贴；网络错误=可重发同码；首次使用会弹一次性确认框"
            ),
            ManualEntry(
                controlName = "相机权限与降级（提交页）",
                what = "相机权限未授予时拍码区降级为提示卡",
                whenToUse = "提交页显示「相机权限未授予」时",
                result = "相册识别与粘贴全程可用不受影响；点「去设置」授权相机后重进恢复拍码"
            )
        )
    ),
    ManualSection(
        title = "签到历史",
        subtitle = "自动/手动签到记录与数据导出（已脱敏）",
        entries = listOf(
            ManualEntry(
                controlName = "历史条目卡",
                what = "每条显示签到类型 / 结果 / 时间 / 通道 / 课程提示",
                whenToUse = "回查某次签到的处理结果时",
                result = "只读展示；SUBMITTED=提交成功，其余为跳过/过期/失败等终态（含服务端错误码）"
            ),
            ManualEntry(
                controlName = "「查看全部 / 收起」按钮",
                what = "在最近 10 条与全量记录之间切换",
                whenToUse = "需要翻更早的签到记录时",
                result = "展开全量列表；再点「收起」回到最近 10 条"
            ),
            ManualEntry(
                controlName = "「导出（另存）」按钮",
                what = "把签到历史 + 探针样本 + 通知记录打包为 JSON 文件",
                whenToUse = "自查数据或向他人提供排查材料时",
                result = "弹出系统另存面板，选好位置后写入文件（坐标/设备号等已脱敏）"
            ),
            ManualEntry(
                controlName = "「分享」按钮",
                what = "同一份导出数据走系统分享面板",
                whenToUse = "要把数据发给他人协助排查时",
                result = "弹出分享选择器，选应用发送"
            )
        )
    ),
    ManualSection(
        title = "畅课连接与轮询",
        subtitle = "连接畅课、轮询与触发行为配置",
        entries = listOf(
            ManualEntry(
                controlName = "「连接畅课账号（轮询前置）」按钮",
                what = "打开畅课 WebView 登录页捕获 token",
                whenToUse = "第一次使用轮询/自动签到，或连接已断开时",
                result = "登录成功后本区显示「畅课已连接」，轮询开关可开启"
            ),
            ManualEntry(
                controlName = "「测试连接」按钮",
                what = "真实请求一次畅课接口验证连接活性",
                whenToUse = "怀疑 token 失效或域名不可达时",
                result = "显示本次测试结果（成功 / token 失效 / 网络错误）"
            ),
            ManualEntry(
                controlName = "「断开」按钮",
                what = "清除畅课连接并停止轮询与保活任务",
                whenToUse = "更换账号或不再使用轮询功能时",
                result = "回到未连接状态，轮询服务停止"
            ),
            ManualEntry(
                controlName = "「课时有窗轮询畅课签到」开关",
                what = "课时有窗时段主动查询畅课签到状态（第二监听通道）",
                whenToUse = "通知监听不稳定、需要兜底通道时开启",
                result = "开启后课前 5 分钟至课后 10 分钟自动查询；常态约 30 秒一次，检出进行中签到加密至 15 秒；无课时段不请求"
            ),
            ManualEntry(
                controlName = "「自动签到（GPS 雷达）」开关",
                what = "轮询发现 GPS 雷达签到后，用已保存位置自动提交",
                whenToUse = "希望 GPS 雷达签到无需手动处理时开启（需先连接畅课）",
                result = "命中即自动提交（坐标转 GCJ-02 并附匹配依据通知）；蓝牙雷达/超出范围/位置不唯一时不盲试，只提醒手动处理"
            ),
            ManualEntry(
                controlName = "轮询停滞警示",
                what = "课时窗口内轮询心跳缺失超过两拍时出现红色警示",
                whenToUse = "开关开着但怀疑轮询服务已被系统终止时",
                result = "按提示把轮询开关关再开，恢复服务"
            ),
            ManualEntry(
                controlName = "「去开启」（全屏降级警示）",
                what = "跳转系统渠道设置，修复被系统降级的全屏强提醒",
                whenToUse = "看到「全屏强提醒被系统降级」警示时（荣耀 MagicOS 常见）",
                result = "把「签到强提醒（全屏）」渠道设为紧急/高优先级后，息屏可点亮全屏"
            ),
            ManualEntry(
                controlName = "「收到签到触发后自动打开畅课」开关",
                what = "触发签到时自动拉起畅课应用",
                whenToUse = "需要现场在畅课里配合操作时开启",
                result = "触发后畅课被打开；需系统允许「关联启动」（见自启动权限行）"
            ),
            ManualEntry(
                controlName = "「虚拟定位保持时长」滑杆",
                what = "设置虚拟定位会话保持的分钟数（1–10 分钟）",
                whenToUse = "调整触发后虚拟定位的生效窗口时拖动",
                result = "松手后保存；到时虚拟定位自动停止"
            ),
            ManualEntry(
                controlName = "「签到通知关键字」输入框",
                what = "配置判定签到通知的关键字（逗号分隔）",
                whenToUse = "开学首次收到真实签到通知后，按实际文案校准时修改",
                result = "畅课通知命中任一关键字即触发签到流程"
            ),
            ManualEntry(
                controlName = "「前置权限」刷新按钮",
                what = "手动重新检测六行权限的实际状态",
                whenToUse = "刚在系统设置里改完权限回来时",
                result = "各行按系统实际状态重新显示正常/异常"
            ),
            ManualEntry(
                controlName = "「模拟位置应用」行",
                what = "检查本应用是否被选为模拟位置信息应用",
                whenToUse = "模拟触发报权限缺失时",
                result = "点击跳系统开发者选项，把模拟位置信息应用选为本应用"
            ),
            ManualEntry(
                controlName = "「定位权限」行",
                what = "检查精确定位权限是否已授予",
                whenToUse = "采集位置或虚拟定位失败时",
                result = "点击跳应用详情页，在「权限」中开启定位"
            ),
            ManualEntry(
                controlName = "「通知权限」行",
                what = "检查通知发送权限是否已授予",
                whenToUse = "完全收不到签到提醒通知时",
                result = "点击跳应用详情页开启通知"
            ),
            ManualEntry(
                controlName = "「通知使用权（监听签到）」行",
                what = "检查通知使用权（NLS）授权状态",
                whenToUse = "畅课通知链路完全无反应时",
                result = "点击跳系统「通知使用权」页开启本应用"
            ),
            ManualEntry(
                controlName = "「电池优化白名单」行",
                what = "检查是否已豁免电池优化",
                whenToUse = "后台监听频繁被系统杀掉时",
                result = "点击直申「忽略电池优化」系统对话框，降低被杀概率"
            ),
            ManualEntry(
                controlName = "「自启动/后台启动」行",
                what = "记录并引导配置厂商自启动/关联启动/后台运行设置",
                whenToUse = "重启手机后监听不恢复，或畅课拉不起来时",
                result = "点击直达厂商自启动设置；设置完回到本页会弹回报确认框记录状态"
            )
        )
    ),
    ManualSection(
        title = "签到位置",
        subtitle = "保存常用位置并一键选用触发",
        entries = listOf(
            ManualEntry(
                controlName = "「新增」按钮（列表右上角 +）",
                what = "打开位置编辑弹层新建签到位置",
                whenToUse = "第一次配置，或有新的常去地点时",
                result = "弹层内采集坐标、命名并保存后出现在位置列表"
            ),
            ManualEntry(
                controlName = "位置编辑弹层（采集当前位置 / 在地图上选点）",
                what = "采集 GPS 坐标或地图点选（坐标只来自这两条来路），并可命名、关联课程与教室",
                whenToUse = "新建或修改位置信息时",
                result = "保存后位置入列表；关联课程/教室用于触发时自动匹配该位置"
            ),
            ManualEntry(
                controlName = "位置选用下拉",
                what = "从已有位置中选一个待用",
                whenToUse = "准备立即触发或更换常用位置时",
                result = "选中项显示在框内，配合下方「使用该位置」按钮生效"
            ),
            ManualEntry(
                controlName = "「使用该位置（立即触发）」按钮",
                what = "对选中位置立即启动虚拟定位触发",
                whenToUse = "手动测试链路，或需要紧急补签时",
                result = "虚拟定位启动，并按开关设置可选打开畅课"
            ),
            ManualEntry(
                controlName = "位置卡「编辑」（铅笔图标）",
                what = "修改该位置的名称/坐标/关联课程教室",
                whenToUse = "位置信息发生变化时",
                result = "弹层回填现有值，保存即更新"
            ),
            ManualEntry(
                controlName = "位置卡「删除」（垃圾桶图标）",
                what = "删除该位置",
                whenToUse = "位置不再使用时",
                result = "弹确认框，确认后从列表移除"
            )
        )
    ),
    ManualSection(
        title = "开发者选项",
        subtitle = "装机核验与故障排查工具",
        entries = listOf(
            ManualEntry(
                controlName = "开发者选项折叠区标题",
                what = "展开或收起全部开发向工具（默认收起）",
                whenToUse = "装机后核验功能，或排查问题时展开",
                result = "展开后显示本节其余全部工具按钮"
            ),
            ManualEntry(
                controlName = "「端到端测试通知」按钮",
                what = "发一条测试通知，走真实「通知→匹配→触发」管线",
                whenToUse = "装机后验证通知链路全通时",
                result = "观察是否出现触发通知与虚拟定位启动"
            ),
            ManualEntry(
                controlName = "「验证监听绑定」按钮",
                what = "发探针通知，3 秒后检查监听是否收到",
                whenToUse = "怀疑通知使用权「已授权但未绑定」时（荣耀常见）",
                result = "收到探针=绑定正常；未收到=提示重开通知使用权开关"
            ),
            ManualEntry(
                controlName = "「模拟签到触发」按钮",
                what = "不经真实通知，直接触发一次签到流程",
                whenToUse = "验证定位与触发链路是否可用时",
                result = "按触发规则选择位置并启动虚拟定位"
            ),
            ManualEntry(
                controlName = "「停止虚拟定位」按钮",
                what = "手动结束进行中的虚拟定位会话",
                whenToUse = "虚拟定位激活且想立即停止时（仅激活时出现）",
                result = "虚拟定位立即关闭"
            ),
            ManualEntry(
                controlName = "「畅课通知记录（N）」按钮",
                what = "查看最近 50 条畅课通知原文（含未命中关键字的）",
                whenToUse = "校准关键字，或排查通知被系统吞掉时",
                result = "弹窗展示原文；长按单条可复制内容"
            ),
            ManualEntry(
                controlName = "「位置导出」按钮",
                what = "把全部位置数据另存为 JSON 文件",
                whenToUse = "换机/重装应用前备份时",
                result = "系统另存面板选好位置后写入文件"
            ),
            ManualEntry(
                controlName = "「位置导入（换机迁移）」按钮",
                what = "从导出的 JSON 文件恢复位置数据",
                whenToUse = "换机/重装应用后恢复数据时",
                result = "合并插入（不覆盖已有位置），提示导入数量"
            ),
            ManualEntry(
                controlName = "「导出日志（含触发管线事件）」按钮",
                what = "导出应用运行日志文件",
                whenToUse = "需要离线分析问题或把日志发给他人时",
                result = "提示导出的文件名与大小"
            ),
            ManualEntry(
                controlName = "「QR 识别测试」按钮",
                what = "打开 QR 拍码/相册识别回填的验证屏",
                whenToUse = "验证识别栈（ML Kit/CameraX）在本机可用时",
                result = "识别文本回填显示（闸门验证屏，非正式提交页）"
            ),
            // [v168] 调试维护四条（构建层 S1 丙、丁），正式包不显示
            ManualEntry(
                controlName = "「换票链探测」按钮",
                what = "带着现有登录态走一遍畅课的登录跳转，只观察、不保存",
                whenToUse = "验证「畅课登录态过期后能不能纯接口重连」时。手机要连校园网",
                result = "逐跳显示序号、域名、状态码，末行是终态。不记地址、参数、响应"
            ),
            ManualEntry(
                controlName = "「清除教务登录态」按钮",
                what = "清掉统一认证与教务两个域的登录态",
                whenToUse = "制造「登录过期」的现场时。密码、开关、已登录标记都不动",
                result = "提示清掉几个。之后同步会报登录过期"
            ),
            ManualEntry(
                controlName = "「清除畅课登录态」按钮",
                what = "清掉畅课域的登录态与已存的凭据，域名保留",
                whenToUse = "制造「畅课凭据失效」的现场时。轮询若在跑会自行停止",
                result = "提示清掉几个。到畅课连接页重新连接即可恢复"
            ),
            ManualEntry(
                controlName = "「立即自检一次」按钮",
                what = "用已存的凭据发一次畅课轮询请求",
                whenToUse = "想知道当前凭据还能不能用时",
                result = "显示自检结果：正常、发现签到、凭据失效、请求失败或响应异常"
            ),
            // [v177] 看课表页「登录已过期」轻提示用（构建层 S3a）
            ManualEntry(
                controlName = "「制造挂起现场」按钮",
                what = "给静默重登写上挂起标记，原因记「要验证码」",
                whenToUse = "想看课表页顶部的「登录已过期」轻提示时。密码、开关、已登录标记都不动",
                result = "提示已写上。回到课表页能看到轻提示；网页登录成功、保存密码或关开关都会清掉它"
            ),
            // [v178] 看「畅课登录已失效」提醒用（构建层 S3b）
            ManualEntry(
                controlName = "「改坏畅课凭据」按钮",
                what = "把保存的畅课凭据换成假的，域名保留",
                whenToUse = "想看「畅课登录已失效」的提醒时。要先连过畅课、有域名；轮询开关开着才看得到",
                result = "提示已改。课前自检或轮询下一拍判失效，提醒出现；到连接页重新连接即恢复"
            )
        )
    )
)

/**
 * [v160] 按构建类型生成手册分节（契约层 §2.5「手册」）：与二维码有关的 8 条挂在构建类型常量后面，
 * 正式包不显示。开关做成参数，是为了让单测在两种构建下都能验证两种结果。
 * [v168] 调试维护的 4 条同理，挂在另一个构建类型常量后面。
 */
internal fun buildManualSections(
    qrUi: Boolean = BuildFlags.QR_UI,
    maintenance: Boolean = BuildFlags.MAINTENANCE_TOOLS
): List<ManualSection> {
    if (qrUi && maintenance) return manualSectionsAll
    return manualSectionsAll
        .filterNot { !qrUi && it.title == QR_SECTION_TITLE }
        .map { section ->
            var entries = section.entries
            if (!qrUi) entries = entries.filterNot { it.controlName == QR_TEST_ENTRY_CONTROL }
            if (!maintenance) entries = entries.filterNot { it.controlName in MAINTENANCE_ENTRY_CONTROLS }
            if (entries.size == section.entries.size) section else section.copy(entries = entries)
        }
}

/** 当前构建类型实际显示的手册分节（进程内只算一次） */
private val manualSections: List<ManualSection> = buildManualSections()

/**
 * [v152] E5 使用手册屏：分节静态列表；顶栏返回 + BackHandler 系统返回。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualScreen(onBack: () -> Unit) {
    // 系统返回手势/键与顶栏返回一致（NavHost 默认 popBackStack，这里显式接管保证一致）
    BackHandler { onBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("使用手册") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    "条目与本页「签到辅助」各分区控件一一对应；每个控件说明干什么用、什么时候点、结果是什么。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            manualSections.forEach { section ->
                item(key = section.title) {
                    Column {
                        Text(
                            section.title,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            section.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(
                    count = section.entries.size,
                    key = { idx -> "${section.title}#$idx" }
                ) { idx ->
                    ManualEntryCard(section.entries[idx])
                }
            }
        }
    }
}

/** 手册条目卡：控件名 + 用途 / 时机 / 结果 三行 */
@Composable
private fun ManualEntryCard(entry: ManualEntry) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(entry.controlName, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            ManualEntryField("用途", entry.what)
            ManualEntryField("时机", entry.whenToUse)
            ManualEntryField("结果", entry.result)
        }
    }
}

@Composable
private fun ManualEntryField(label: String, value: String) {
    Row(modifier = Modifier.padding(top = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(36.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
