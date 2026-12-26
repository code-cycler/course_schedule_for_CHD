package com.example.course_schedule_for_chd_v002.ui.screens.onboarding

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** [v197] 引导页单页内容（首版只用文字，不配简图；文案待人审阅，对应 F065） */
data class OnboardingPage(
    val title: String,
    val body: List<String>,
)

/** 三页引导文案初稿（契约层 §2.8；F065 由人审阅后可原地微调） */
val ONBOARDING_PAGES: List<OnboardingPage> = listOf(
    OnboardingPage(
        title = "同步你的课表",
        body = listOf(
            "点主页右上角的「同步」，登录学校统一身份认证即可导入课表。",
            "应用会同时拉取学生课表和班级课表，同步完成后可离线查看。",
            "首次同步需要连接校园网或学校 VPN。",
        ),
    ),
    OnboardingPage(
        title = "三种视图怎么看",
        body = listOf(
            "主页默认显示合并视图，两张表都有的课只显示一次，班级独有的课程右上角标有「班」字。",
            "点顶栏的列表图标可切换到「只看学生课表」或「只看班级课表」。",
            "点任意课程卡片可查看详情；不需要的安排可标为「这不是我的课」，它会在合并视图中隐藏。",
        ),
    ),
    OnboardingPage(
        title = "功能入口在哪",
        body = listOf(
            "点主页左上角齿轮图标打开目录，共五项入口：",
            "课表设置（学期、校区、自动更新与统计）、提醒与日历（系统日历同步与提醒）、签到辅助、上手引导、数据（导出与清除）。",
            "以后想再看一遍，直接从目录里的「上手引导」进来即可。",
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
 * [v197] 三页引导屏（首次引导与目录「上手引导」重看共用）
 *
 * @param isReview true = 重看模式（无「跳过」，不动已看过标记）；false = 首次引导（有「跳过」）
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
    val isLastPage = pagerState.currentPage == ONBOARDING_PAGES.lastIndex

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isReview) "上手引导" else "") },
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
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { index ->
                val page = ONBOARDING_PAGES[index]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = page.title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    page.body.forEachIndexed { lineIndex, paragraph ->
                        if (lineIndex > 0) Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = paragraph,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // 页码圆点指示器
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(ONBOARDING_PAGES.size) { index ->
                    val selected = index == pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .size(if (selected) 10.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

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
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isLastPage) config.finishLabel else config.nextLabel)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
