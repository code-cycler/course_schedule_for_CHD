package com.example.course_schedule_for_chd_v002.ui.screens.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** [v201] 动画演示舞台里的顶栏高亮目标 */
private enum class TopBarTarget {
    NONE, SETTINGS, VIEWS, EXPORT, BACK_TODAY, SYNC, ALL_NUMBERED
}

/**
 * [v201] 按页分发纯 Compose 原生循环动画（零新增依赖、深浅色自适应）。
 * 点击舞台卡片可立即切到下一帧步骤，方便用户反复细看。
 */
@Composable
fun OnboardingAnimationStage(
    pageIndex: Int,
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val stepCount = when (pageIndex) {
        5 -> 7 // 展开抽屉 + 依次高亮六项目录
        else -> 4
    }
    var step by remember(pageIndex) { mutableIntStateOf(0) }
    var tapNonce by remember(pageIndex) { mutableIntStateOf(0) }
    val stepDurationMs = if (pageIndex == 5) 1600L else 2200L

    LaunchedEffect(isActive, pageIndex, tapNonce) {
        if (!isActive) {
            step = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(stepDurationMs)
            step = (step + 1) % stepCount
        }
    }

    val caption = when (pageIndex) {
        0 -> when (step) {
            0 -> "点右上角「同步」自动开始"
            1 -> "统一账号加密只存本机"
            2 -> "自动拉取学生与班级课表"
            else -> "合并课表，顺带同步考试与畅课"
        }
        1 -> when (step) {
            0 -> "点列表图标打开视图菜单"
            1 -> "只看学生课表：隐藏「班」独有课"
            2 -> "只看班级课表：突出「班」课程"
            else -> "点卡片可标「这不是我的课」"
        }
        2 -> when (step) {
            0 -> "左右滑动切换上一周 / 下一周"
            1 -> "点「第 X 周」可输入数字直达"
            2 -> "点「回到第18周」一键跳回本周"
            else -> "点「周末」展开或收起周六日"
        }
        3 -> when (step) {
            0 -> "左上角进目录，列表图标切视图"
            1 -> "点分享图标捕获当前周课表"
            2 -> "生成带标题与「班」角的高清图"
            else -> "顶栏 5 个按键位置一览"
        }
        4 -> when (step) {
            0 -> "首页顶部高亮最近考试倒计时"
            1 -> "课表网格按准确时间画「考」卡片"
            2 -> "写入手机日历，和课程分开管理"
            else -> "考前提醒，24 小时内可设闹钟"
        }
        5 -> when (step) {
            0 -> "点左上角齿轮展开功能目录"
            1 -> "课表设置：学期、校区、账号与统计"
            2 -> "考试安排：倒计时、日历与考前提醒"
            3 -> "提醒与日历：日历同步与早课闹钟"
            4 -> "签到辅助：畅课雷达自动签到"
            5 -> "上手引导：随时回来重看动画"
            else -> "数据：运行记录、备份与清除"
        }
        else -> when (step) {
            0 -> "在「提醒与日历」打开同步到手机日历"
            1 -> "同步后，也可顺便给早课设时钟闹钟"
            2 -> "回到桌面长按空白处，打开小组件列表"
            else -> "添加「日历日程」小组件，桌面直看课程"
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                step = (step + 1) % stepCount
                tapNonce++
            },
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // 迷你手机界面框
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        RoundedCornerShape(18.dp),
                    ),
            ) {
                when (pageIndex) {
                    0 -> SyncDualTableAnimation(step = step)
                    1 -> ViewsAndSkipAnimation(step = step)
                    2 -> WeekControlAnimation(step = step)
                    3 -> TopBarAndExportAnimation(step = step)
                    4 -> ExamCardsAnimation(step = step)
                    5 -> DrawerEntriesAnimation(step = step)
                    else -> DesktopWidgetAnimation(step = step)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 底部实时步骤解说与进度小条
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AnimatedContent(
                    targetState = caption,
                    transitionSpec = {
                        (fadeIn(tween(240)) + slideInVertically { it / 2 }) togetherWith
                            (fadeOut(tween(180)) + slideOutVertically { -it / 2 })
                    },
                    label = "stage_caption",
                    modifier = Modifier.weight(1f),
                ) { text ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(stepCount) { idx ->
                        val active = idx == step
                        val width by animateDpAsState(
                            targetValue = if (active) 14.dp else 5.dp,
                            animationSpec = tween(220),
                            label = "step_dot_w",
                        )
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(width)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                        )
                    }
                }
            }
        }
    }
}

/** 模拟手指点击波纹（高亮圈 + 扩散环） */
@Composable
private fun TapRipple(
    active: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 36.dp,
) {
    if (!active) return
    val transition = rememberInfiniteTransition(label = "tap_ripple")
    val radiusFraction by transition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ripple_r",
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ripple_a",
    )
    Canvas(modifier = Modifier.size(size)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val maxR = this.size.minDimension / 2f
        drawCircle(
            color = color.copy(alpha = ringAlpha * 0.16f),
            radius = maxR * radiusFraction,
            center = center,
        )
        drawCircle(
            color = color.copy(alpha = ringAlpha * 0.9f),
            radius = maxR * radiusFraction,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

@Composable
private fun MiniTopBar(
    title: String = "第18周",
    subtitle: String? = null,
    highlight: TopBarTarget = TopBarTarget.NONE,
    showBackToday: Boolean = false,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiniTopBarIcon(
                icon = Icons.Filled.Settings,
                highlighted = highlight == TopBarTarget.SETTINGS,
                badgeNumber = if (highlight == TopBarTarget.ALL_NUMBERED) "1" else null,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MiniTopBarIcon(
                icon = Icons.AutoMirrored.Filled.List,
                highlighted = highlight == TopBarTarget.VIEWS,
                badgeNumber = if (highlight == TopBarTarget.ALL_NUMBERED) "2" else null,
            )
            if (highlight == TopBarTarget.ALL_NUMBERED) Spacer(modifier = Modifier.width(4.dp))
            MiniTopBarIcon(
                icon = Icons.Filled.Share,
                highlighted = highlight == TopBarTarget.EXPORT,
                badgeNumber = if (highlight == TopBarTarget.ALL_NUMBERED) "3" else null,
            )
            if (showBackToday || highlight == TopBarTarget.ALL_NUMBERED) {
                if (highlight == TopBarTarget.ALL_NUMBERED) Spacer(modifier = Modifier.width(4.dp))
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (highlight == TopBarTarget.BACK_TODAY)
                            MaterialTheme.colorScheme.primaryContainer
                        else Color.Transparent,
                        border = if (highlight == TopBarTarget.BACK_TODAY || highlight == TopBarTarget.ALL_NUMBERED)
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        else null,
                    ) {
                        Text(
                            text = "回到18周",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                    TapRipple(active = highlight == TopBarTarget.BACK_TODAY, size = 34.dp)
                    if (highlight == TopBarTarget.ALL_NUMBERED) {
                        MiniNumberDot("4", modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-5).dp))
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            } else {
                Spacer(modifier = Modifier.width(2.dp))
            }
            Box(contentAlignment = Alignment.Center) {
                val active = highlight == TopBarTarget.SYNC
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    border = if (active || highlight == TopBarTarget.ALL_NUMBERED)
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f))
                    else null,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = "同步",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                TapRipple(active = active, size = 38.dp)
                if (highlight == TopBarTarget.ALL_NUMBERED) {
                    MiniNumberDot("5", modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-5).dp))
                }
            }
        }
    }
}

@Composable
private fun MiniTopBarIcon(
    icon: ImageVector,
    highlighted: Boolean,
    badgeNumber: String? = null,
) {
    Box(
        modifier = Modifier.size(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (highlighted || badgeNumber != null) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(
                        if (highlighted) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f), CircleShape)
            )
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        TapRipple(active = highlighted, size = 34.dp)
        if (badgeNumber != null) {
            MiniNumberDot(
                number = badgeNumber,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp),
            )
        }
    }
}

@Composable
private fun MiniNumberDot(number: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(13.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number,
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun MiniCourseBlock(
    title: String,
    subtitle: String,
    containerColor: Color,
    contentColor: Color,
    showClassBadge: Boolean = false,
    dimmed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = if (dimmed) 0.25f else 1f,
        animationSpec = tween(260),
        label = "course_alpha",
    )
    Surface(
        modifier = modifier.alpha(alpha),
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(5.dp)) {
            if (showClassBadge) {
                Surface(
                    shape = RoundedCornerShape(3.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Text(
                        text = "班",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
            }
            Column(modifier = Modifier.align(Alignment.TopStart).padding(end = if (showClassBadge) 14.dp else 0.dp)) {
                Text(
                    text = title,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 2,
                    lineHeight = 12.sp,
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        fontSize = 8.sp,
                        color = contentColor.copy(alpha = 0.78f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 第 1 页：同步与离线双课表合并动画 */
@Composable
private fun SyncDualTableAnimation(step: Int) {
    Column(modifier = Modifier.fillMaxSize()) {
        MiniTopBar(
            highlight = if (step == 0) TopBarTarget.SYNC else TopBarTarget.NONE,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(220)) },
                label = "sync_step",
            ) { s ->
                when (s) {
                    0 -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp),
                            )
                            Text(
                                text = "初次使用暂无课表",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "点击右上角「同步」开始导入",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    1 -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = "学校统一账号 · 仅存本机",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "免开网页直连 · 遇验证码再转网页",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    2 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 学生课表
                            Surface(
                                modifier = Modifier.weight(1f).height(142.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("学生课表", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    MiniCourseBlock(
                                        title = "课程 A",
                                        subtitle = "双方都有",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                    )
                                    MiniCourseBlock(
                                        title = "选修课",
                                        subtitle = "仅学生表",
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                    )
                                }
                            }
                            Text("+", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            // 班级课表
                            Surface(
                                modifier = Modifier.weight(1f).height(142.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("班级课表", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                                    MiniCourseBlock(
                                        title = "课程 A",
                                        subtitle = "双方都有",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                    )
                                    MiniCourseBlock(
                                        title = "班级课",
                                        subtitle = "仅班级表",
                                        showClassBadge = true,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("已合并去重 · 考试与畅课同步更新", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MiniCourseBlock(
                                    title = "课程 A",
                                    subtitle = "仅显示一次",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f).height(62.dp),
                                )
                                MiniCourseBlock(
                                    title = "选修课",
                                    subtitle = "学生独有",
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f).height(62.dp),
                                )
                                MiniCourseBlock(
                                    title = "班级课",
                                    subtitle = "角标区分",
                                    showClassBadge = true,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f).height(62.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 第 2 页：三种视图切换、「班」字角标与「这不是我的课」 */
@Composable
private fun ViewsAndSkipAnimation(step: Int) {
    val activeViewLabel = when (step) {
        1 -> "学生课表"
        2 -> "班级课表"
        else -> null
    }
    val showStudentOnly = step != 2
    val showClassOnly = step != 1
    val classSkipped = step == 3

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MiniTopBar(
                subtitle = activeViewLabel,
                highlight = if (step == 0) TopBarTarget.VIEWS else TopBarTarget.NONE,
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiniCourseBlock(
                    title = "共同课",
                    subtitle = "合并保留",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f).height(78.dp),
                )
                Box(modifier = Modifier.weight(1f).height(78.dp)) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showStudentOnly,
                        enter = fadeIn(tween(240)),
                        exit = fadeOut(tween(240)),
                    ) {
                        MiniCourseBlock(
                            title = "选修课",
                            subtitle = "仅学生表",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).height(78.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showClassOnly,
                        enter = fadeIn(tween(240)),
                        exit = fadeOut(tween(240)),
                    ) {
                        MiniCourseBlock(
                            title = "班级课",
                            subtitle = if (classSkipped) "已隐藏" else "仅班级表",
                            showClassBadge = true,
                            dimmed = classSkipped,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    TapRipple(active = step == 3, size = 44.dp)
                }
            }
        }

        // 第 0–2 步底部弹出视图选择器示意
        AnimatedVisibility(
            visible = step in 0..2,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("合并", "只看学生", "只看班级").forEachIndexed { idx, label ->
                        val selected = idx == step
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        ) {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // 第 3 步底部弹出「这不是我的课」芯片示意
        AnimatedVisibility(
            visible = step == 3,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                    Text(
                        text = "已标「这不是我的课」· 仅合并视图隐藏",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

/** 第 3 页：周次控制（左右滑、点击跳转、回到本周、周末开关） */
@Composable
private fun WeekControlAnimation(step: Int) {
    val weekNum = when (step) {
        0 -> 16
        1 -> 16
        else -> 18
    }
    val weekendOpen = step == 3

    Column(modifier = Modifier.fillMaxSize()) {
        MiniTopBar(
            subtitle = if (weekNum != 18) "查看第${weekNum}周" else null,
            showBackToday = weekNum != 18,
            highlight = if (step == 2) TopBarTarget.BACK_TODAY else TopBarTarget.NONE,
        )
        // 周次控制行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (step == 1) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        border = if (step == 1) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("第 $weekNum 周 / 18 周", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text("点击跳转", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TapRipple(active = step == 1, size = 40.dp)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
            }

            Box(contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (weekendOpen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, if (weekendOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text("周末", fontSize = 10.sp, color = if (weekendOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.size(5.dp).clip(RoundedCornerShape(1.dp)).background(MaterialTheme.colorScheme.primary))
                        Box(Modifier.size(5.dp).clip(RoundedCornerShape(1.dp)).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                TapRipple(active = step == 3, size = 38.dp)
            }
        }

        // 迷你网格（左右滑切换周 + 周末列展开动画）
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            AnimatedContent(
                targetState = weekNum,
                transitionSpec = {
                    if (targetState < initialState) {
                        (slideInHorizontally { -it } + fadeIn()) togetherWith (slideOutHorizontally { it } + fadeOut())
                    } else {
                        (slideInHorizontally { it } + fadeIn()) togetherWith (slideOutHorizontally { -it } + fadeOut())
                    }
                },
                label = "week_slide",
            ) { w ->
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("一", "二", "三", "四", "五").forEachIndexed { idx, day ->
                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (w == 18 && idx == 0) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = day,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (w == 18 && idx == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 2.dp, horizontal = 6.dp),
                                )
                            }
                            if ((w == 16 && idx in listOf(1, 3)) || (w == 18 && idx in listOf(1, 3))) {
                                MiniCourseBlock(
                                    title = "第${w}周课",
                                    subtitle = "",
                                    showClassBadge = idx == 3 && w == 18,
                                    containerColor = if (idx == 1) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = if (idx == 1) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.fillMaxWidth().height(42.dp),
                                )
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = weekendOpen,
                        enter = expandHorizontally(tween(280)) + fadeIn(),
                        exit = shrinkHorizontally(tween(220)) + fadeOut(),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.width(64.dp).fillMaxHeight(),
                        ) {
                            listOf("六", "日").forEachIndexed { idx, day ->
                                Column(
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = day,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(vertical = 2.dp, horizontal = 6.dp),
                                        )
                                    }
                                    if (idx == 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(32.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 第 1 步跳转弹框小示意
            androidx.compose.animation.AnimatedVisibility(
                visible = step == 1,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("跳转到第", fontSize = 11.sp)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        ) {
                            Text("18", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                        Text("周", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/** 第 4 页：导出图片与顶栏按键一览 */
@Composable
private fun TopBarAndExportAnimation(step: Int) {
    val highlight = when (step) {
        0 -> TopBarTarget.SETTINGS
        1 -> TopBarTarget.EXPORT
        3 -> TopBarTarget.ALL_NUMBERED
        else -> TopBarTarget.NONE
    }
    val previewScale by animateFloatAsState(
        targetValue = if (step == 2) 0.9f else 1f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "export_scale",
    )
    val previewTilt by animateFloatAsState(
        targetValue = if (step == 2) -3f else 0f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "export_tilt",
    )

    Column(modifier = Modifier.fillMaxSize()) {
        MiniTopBar(
            highlight = highlight,
            showBackToday = step == 3,
        )
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (step == 3) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "1 目录" to "打开六项功能目录",
                        "2 视图" to "切换合并 / 学生 / 班级课表",
                        "3 导出" to "生成当前周课表高清图片",
                        "4 回到本周" to "不在当前周时出现，一键跳回",
                        "5 同步" to "联网重新拉取两张课表",
                    ).forEach { (key, desc) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = key,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = desc,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.86f)
                        .height(108.dp)
                        .scale(previewScale)
                        .rotate(previewTilt),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = if (step == 2) 1.5.dp else 1.dp,
                        color = if (step == 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    shadowElevation = if (step == 2) 6.dp else 0.dp,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "2026-2027 第1学期 第18周 · 渭水校区",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MiniCourseBlock(
                                    title = "共同课",
                                    subtitle = "无角标",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                MiniCourseBlock(
                                    title = "班级课",
                                    subtitle = "带角标",
                                    showClassBadge = true,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }

                        // 第 1 步扫光捕获动效
                        if (step == 1) {
                            val inf = rememberInfiniteTransition(label = "scan_line")
                            val scanProgress by inf.animateFloat(
                                initialValue = 0f,
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(900, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart,
                                ),
                                label = "scan_y",
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colorStops = arrayOf(
                                                (scanProgress - 0.15f).coerceIn(0f, 1f) to Color.Transparent,
                                                scanProgress to MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                                (scanProgress + 0.15f).coerceIn(0f, 1f) to Color.Transparent,
                                            )
                                        )
                                    )
                            )
                        }

                        if (step == 2) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                            ) {
                                Text(
                                    text = "已生成高清图片 · 分享",
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class MiniDrawerItem(
    val icon: ImageVector,
    val title: String,
    val summary: String,
)

/** [v214] 第 5 页：考试倒计时卡片、课表时间刻度「考」卡片、独立日历同步与考前提醒 */
@Composable
private fun ExamCardsAnimation(step: Int) {
    Column(modifier = Modifier.fillMaxSize()) {
        MiniTopBar(title = if (step >= 2) "考试安排" else "第18周")
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) },
                label = "exam_step",
            ) { s ->
                when (s) {
                    0 -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "还剩 1 天 · 共 3 场待考",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        Text(
                                            text = "高等数学（上）",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        Text(
                                            text = "14:30–16:30 · 教学楼",
                                            fontSize = 9.sp,
                                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.error,
                                    ) {
                                        Text(
                                            text = "设闹钟",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onError,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "临考 7 天 / 24 小时自动高亮，点卡片看全部考试",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    1 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(126.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxHeight().width(36.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.End,
                            ) {
                                Text("14:00", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("14:30", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                Text("16:30", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                Text("17:00", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 22.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFFFFE4D9),
                                    border = BorderStroke(1.2.dp, Color(0xFFE0522A)),
                                ) {
                                    Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(3.dp),
                                            color = Color(0xFFE0522A),
                                            modifier = Modifier.align(Alignment.TopEnd),
                                        ) {
                                            Text(
                                                text = "考",
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("高等数学（上）", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7D2209))
                                            Text("14:30–16:30", fontSize = 9.sp, color = Color(0xFF7D2209).copy(alpha = 0.85f))
                                            Text("自动扩展周次到考完", fontSize = 8.sp, color = Color(0xFF7D2209).copy(alpha = 0.72f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text("手机日历 · 独立分类", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "【考试】高等数学（上）",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                                Text(
                                    text = "同步普通课程时，不会误删【考试】日程",
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("提前 1 天", "提前 2 小时").forEach { chip ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                                            Text(chip, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                        }
                                    }
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = "临考 24 小时内，可一键往手机时钟加一次闹钟",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [v214] 第 6 页：侧边栏滑入并逐项高亮六项功能 */
@Composable
private fun DrawerEntriesAnimation(step: Int) {
    val items = remember {
        listOf(
            MiniDrawerItem(Icons.Filled.Settings, "课表设置", "切换学期与校区\n添加、修改或清除学校账号\n自动检查与课程统计"),
            MiniDrawerItem(Icons.Filled.DateRange, "考试安排", "同步教务考试信息\n手动补录考试与考点\n考前提醒与一键设闹钟"),
            MiniDrawerItem(Icons.Filled.DateRange, "提醒与日历", "把课程写入手机日历\n按精确日期加早课闹钟\n支持明天 / 下一周 / 本学期"),
            MiniDrawerItem(Icons.Filled.LocationOn, "签到辅助", "配置畅课雷达自动签到\n位置管理与使用手册"),
            MiniDrawerItem(Icons.Filled.Info, "上手引导", "随时重新打开本页\n查看所有功能动画说明"),
            MiniDrawerItem(Icons.Filled.Info, "数据", "分享运行记录方便排查\n备份全部课程数据\n清除所有课表数据"),
        )
    }
    val activeIdx = (step - 1).coerceIn(0, items.lastIndex)

    Column(modifier = Modifier.fillMaxSize()) {
        MiniTopBar(
            highlight = if (step == 0) TopBarTarget.SETTINGS else TopBarTarget.NONE,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // 收起态提示（step == 0）
            androidx.compose.animation.AnimatedVisibility(
                visible = step == 0,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = "点左上角齿轮展开功能目录",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "六项功能都在这里",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 右侧详情摘要卡片（抽屉展开后随选中项切换）
            androidx.compose.animation.AnimatedVisibility(
                visible = step >= 1,
                enter = fadeIn(tween(240)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(0.52f)
                    .padding(end = 10.dp),
            ) {
                AnimatedContent(
                    targetState = items[activeIdx],
                    transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
                    label = "drawer_detail",
                ) { item ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(item.icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(item.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                text = item.summary,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 左侧迷你目录抽屉滑入
            androidx.compose.animation.AnimatedVisibility(
                visible = step >= 1,
                enter = slideInHorizontally { -it } + fadeIn(),
                exit = slideOutHorizontally { -it },
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight(),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(0.45f).fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(vertical = 4.dp, horizontal = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items.forEachIndexed { idx, item ->
                            val selected = step > 0 && idx == activeIdx
                            val rowColor by animateColorAsState(
                                targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                animationSpec = tween(220),
                                label = "drawer_row_bg",
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(rowColor)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = item.title,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [v203] 第 6 页：借用系统日历日程小组件在桌面显示课程（四步循环演示） */
@Composable
private fun DesktopWidgetAnimation(step: Int) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部状态栏模拟
        Surface(
            color = if (step <= 1) MaterialTheme.colorScheme.surfaceContainer
            else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (step <= 1) "提醒与日历" else "手机桌面",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (step <= 1) "第 ${step + 1}/2 步" else "第 ${step - 1}/2 步",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) },
                label = "widget_step",
            ) { s ->
                when (s) {
                    0 -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DateRange,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column {
                                        Text("同步到系统日历", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            "把课程放进手机自带日历",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Box(contentAlignment = Alignment.Center) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
                                            Text("已开启", fontSize = 9.sp, color = MaterialTheme.colorScheme.onPrimary)
                                        }
                                    }
                                    TapRipple(active = true, size = 40.dp)
                                }
                            }
                        }
                    }
                    1 -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                                }
                            }
                            Text("已同步至手机日历", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "早课还能按精确日期加入手机自带时钟",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    2 -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                repeat(4) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        modifier = Modifier.size(34.dp),
                                    ) {}
                                }
                            }
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                ) {
                                    Text(
                                        text = "长按空白处 → 添加「日历日程」小组件",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                                TapRipple(active = true, size = 46.dp)
                            }
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 模拟桌面日历日程小组件
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("今日课程 · 日历小组件", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                        Text("免后台保活", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        MiniCourseBlock(
                                            title = "08:30 高等数学",
                                            subtitle = "WH1201",
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.weight(1f).height(46.dp),
                                        )
                                        MiniCourseBlock(
                                            title = "10:25 大学英语",
                                            subtitle = "WM2305",
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.weight(1f).height(46.dp),
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                repeat(4) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        modifier = Modifier.size(30.dp),
                                    ) {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
