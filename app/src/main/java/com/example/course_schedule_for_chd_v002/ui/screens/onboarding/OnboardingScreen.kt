package com.example.course_schedule_for_chd_v002.ui.screens.onboarding

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** [v201] 引导页单页内容（配纯 Compose 动画舞台与简洁要点文案） */
data class OnboardingPage(
    val title: String,
    val body: List<String>,
)

/** [v214] 七页动画引导内容：覆盖免网页同步与账号、三视图、周次控制、顶栏与导出、考试与提醒、六项目录、桌面小组件与早课闹钟 */
val ONBOARDING_PAGES: List<OnboardingPage> = listOf(
    OnboardingPage(
        title = "免网页自动同步",
        body = listOf(
            "首次打开可加密记住学校统一账号，教务和畅课共用一套，密码只存在本机。",
            "之后点右上角「同步」自动拉取双课表、考试和畅课；遇到验证码才转网页登录。",
        ),
    ),
    OnboardingPage(
        title = "三视图与「班」标记",
        body = listOf(
            "默认合并视图：双方都有的课只显示一次，班级独有课程右上角带「班」字。",
            "点顶栏列表图标可切单表；点课程详情标「这不是我的课」可在合并视图隐藏。",
        ),
    ),
    OnboardingPage(
        title = "周次控制与周末开关",
        body = listOf(
            "左右滑动翻周，点「第 X 周」可输入数字直达，不在本周时可点「回到第X周」。",
            "右侧「周末」按钮展开或收起周六日，小圆点提示当周哪天有课。",
        ),
    ),
    OnboardingPage(
        title = "导出图片与顶栏按键",
        body = listOf(
            "点顶栏分享图标即可把当前周课表生成高清图片并分享，单表视图会标出视图名。",
            "点击上方演示框可快速切换步骤，记住顶栏 5 个按键的位置。",
        ),
    ),
    OnboardingPage(
        title = "考试安排与考前提醒",
        body = listOf(
            "同步后首页顶部会亮出最近一场考试倒计时，课表里也会按准确时间标出「考」卡片。",
            "进「考试安排」可设考前提醒并同步到手机日历；开考前 24 小时内可一键设闹钟。",
        ),
    ),
    OnboardingPage(
        title = "目录里的六项功能",
        body = listOf(
            "点左上角齿轮展开目录：课表设置、考试安排、提醒与日历、签到辅助、上手引导、数据。",
            "学校账号可在「课表设置」里随时添加、修改或清除；忘了怎么用可随时回来重看引导。",
        ),
    ),
    OnboardingPage(
        title = "桌面小组件与早课闹钟",
        body = listOf(
            "在「提醒与日历」开启同步到手机日历，回到桌面添加「日历日程」小组件，免开后台就能看课。",
            "同一页还能把早课加进手机自带时钟，可选只加明天、下一周或本学期全部早课。",
        ),
    ),
)

/** [v197] 引导页操作配置：供单测验证首次引导与重看模式的按钮差异 */
data class OnboardingModeConfig(
    val showSkipButton: Boolean,
    val nextLabel: String,
    val finishLabel: String,
)

fun onboardingModeConfig(isReview: Boolean): OnboardingModeConfig = OnboardingModeConfig(
    showSkipButton = !isReview,
    nextLabel = "下一步",
    finishLabel = "完成",
)

/**
 * [v214] 七页动画引导屏（首次引导、老用户升级重弹、目录「上手引导」重看共用）
 *
 * @param isReview true = 重看模式（无「跳过」，不动已看过标记）；false = 自动触发引导（有「跳过」）
 * @param onFinish 完成或跳过后的回调
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    isReview: Boolean,
    onFinish: () -> Unit,
) {
    val config = onboardingModeConfig(isReview)
    val pagerState = rememberPagerState(pageCount = { ONBOARDING_PAGES.size })
    val scope = rememberCoroutineScope()
    val isFirstPage = pagerState.currentPage == 0
    val isLastPage = pagerState.currentPage == ONBOARDING_PAGES.lastIndex

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isReview) {
                            "上手引导 · ${pagerState.currentPage + 1}/${ONBOARDING_PAGES.size}"
                        } else {
                            "${pagerState.currentPage + 1} / ${ONBOARDING_PAGES.size}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                actions = {
                    if (config.showSkipButton) {
                        TextButton(onClick = onFinish) {
                            Text("跳过")
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { index ->
                val page = ONBOARDING_PAGES[index]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    OnboardingAnimationStage(
                        pageIndex = index,
                        isActive = pagerState.currentPage == index,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(312.dp),
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = page.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    page.body.forEachIndexed { lineIndex, paragraph ->
                        if (lineIndex > 0) Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 展开式圆点页码指示器
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(ONBOARDING_PAGES.size) { index ->
                    val selected = index == pagerState.currentPage
                    val dotWidth by animateDpAsState(
                        targetValue = if (selected) 24.dp else 8.dp,
                        animationSpec = tween(240),
                        label = "pager_dot_w",
                    )
                    Box(
                        modifier = Modifier
                            .height(8.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!isFirstPage) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("上一步")
                    }
                }
                Button(
                    onClick = {
                        if (isLastPage) {
                            onFinish()
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    },
                    modifier = Modifier.weight(if (isFirstPage) 1f else 1.5f),
                ) {
                    Text(if (isLastPage) config.finishLabel else config.nextLabel)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
