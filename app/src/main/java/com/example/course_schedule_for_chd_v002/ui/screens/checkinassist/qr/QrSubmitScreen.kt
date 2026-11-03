package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrCodeSubmitter
import com.example.course_schedule_for_chd_v002.service.checkin.qr.notificationText
import com.example.course_schedule_for_chd_v002.service.checkin.qr.notificationTitle
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrSubmitViewModel.Companion.SOURCE_GALLERY
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrSubmitViewModel.Companion.SOURCE_SCAN
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [v152] E3 二维码代提交屏（L1 §4 三区契约 + §3 首次确认）：
 * - 拍码区：CameraX Preview + ML Kit 流式帧（复用 [CameraQrAnalyzer]），检出即停；
 *   CAMERA 运行时权限进入即申请，denied → 降级卡「去设置」，相册/粘贴全程可用；
 *   **亮背景叠加按钮带半透明底衬**（E1 交接注记）；
 * - 相册入口：PickVisualMedia + recognizeQrFromUri 静态识别；
 * - 粘贴入口：TextField 输入即时解析反馈；
 * - 解析成功 → 预览卡（rollcallId + data 前 8 位脱敏 + 时效提示）；深链 id ≠ 解析值 →
 *   一致性警示（允许提交）；提交 → 首次确认对话框（确认动作 = 提交动作）→ 结果态
 *   （QrExpired → 引导重拍不自动重试；Network → 重发同码）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrSubmitScreen(
    deepLinkRollcallId: String?,
    courseHint: String?,
    onBack: () -> Unit,
    viewModel: QrSubmitViewModel = koinViewModel {
        parametersOf(deepLinkRollcallId.orEmpty(), courseHint.orEmpty())
    }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // ===== 相机区状态（QrScanTestScreen 同构提炼；scanGeneration 驱动重扫重绑）=====
    var hasCameraPermission by remember { mutableStateOf(false) }
    var scanGeneration by remember { mutableIntStateOf(0) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var activeAnalyzer by remember { mutableStateOf<CameraQrAnalyzer?>(null) }
    var galleryBusy by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }

    // ===== CAMERA 运行时权限：进入即申请 =====
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }
    LaunchedEffect(Unit) {
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            hasCameraPermission = true
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 权限被永久拒绝时运行时申请器不再弹窗，统一跳应用详情设置页
    val openAppDetailsSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // ===== 相机绑定：授权后 + 每次「重新扫描」（scanGeneration 变化）重绑 =====
    LaunchedEffect(hasCameraPermission, scanGeneration, previewView) {
        val pv = previewView ?: return@LaunchedEffect
        if (!hasCameraPermission) return@LaunchedEffect
        val provider = context.cameraProvider()
        cameraProvider = provider
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(pv.surfaceProvider)
        }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { imageAnalysis ->
                // 重扫重绑时先释放上一代 analyzer 的扫描器，再挂新一代
                runCatching { activeAnalyzer?.release() }
                val analyzer = CameraQrAnalyzer { raw ->
                    // 检出即停：先摘分析器再回填，避免重复回调
                    imageAnalysis.clearAnalyzer()
                    viewModel.onRawRecognized(raw, SOURCE_SCAN)
                }
                activeAnalyzer = analyzer
                imageAnalysis.setAnalyzer(ContextCompat.getMainExecutor(context), analyzer)
            }
        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis
            )
        }.onFailure { e ->
            AppLogger.w("QrSubmitScreen", "[QR] 相机绑定失败：${e.message}")
        }
    }

    // 生命周期纪律：离开屏回收相机与扫描器（scanner release 纪律，QrScanTestScreen 同构）
    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProvider?.unbindAll() }
            runCatching { activeAnalyzer?.release() }
        }
    }

    // ===== 相册入口：PickVisualMedia 单选图 → 静态识别回填解析 =====
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                galleryBusy = true
                val raw = recognizeQrFromUri(context, uri)
                galleryBusy = false
                if (raw != null) viewModel.onRawRecognized(raw, SOURCE_GALLERY)
                else viewModel.onRawRecognized(null, SOURCE_GALLERY) // 无码/不可读 → 走 Invalid 报错
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("二维码签到提交") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // ===== [v152] E5 视觉修复①：屏头签到上下文条（courseHint + rollcallId，
            //      深链或手动入口带入时展示；原来只显示 courseHint 漏了签到号）=====
            if (state.courseHint != null || state.deepLinkRollcallId != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        state.courseHint?.let {
                            Text(
                                "本场签到：$it",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        state.deepLinkRollcallId?.let {
                            Text(
                                "签到号 $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            // ===== ① 拍码区（视觉优先；denied → 降级卡）=====
            // [v152] E5 视觉修复②：预览高度 240→220 + 下方间距 12→16，消除相册按钮/
            // 粘贴输入框对预览区的压边侵入
            if (hasCameraPermission) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).also { previewView = it }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    // 亮背景叠加控制条：半透明底衬（E1 交接注记——按钮叠亮背景必须垫底衬）
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(8.dp)
                            .background(
                                Color.Black.copy(alpha = 0.45f),
                                RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (state.parsed != null || state.parseInvalidReason != null) {
                                "已识别（已停止扫描）"
                            } else {
                                "对准现场二维码…"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(
                            onClick = {
                                // 重扫：清解析态 + 代际 +1 重绑相机（新 analyzer 重挂）
                                viewModel.onRescanRequested()
                                scanGeneration++
                            }
                        ) {
                            Text("重新扫描", color = Color.White)
                        }
                    }
                }
            } else {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("相机权限未授予", fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "拍码识别不可用；相册识别与粘贴全程可用。授予相机权限后重进本页。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = openAppDetailsSettings) {
                            Text("去设置")
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ===== ② 相册入口 =====
            OutlinedButton(
                onClick = {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                enabled = !galleryBusy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (galleryBusy) "相册识别中…" else "从相册选二维码图识别") }

            Spacer(Modifier.height(16.dp))

            // ===== ③ 粘贴入口：输入即时解析反馈 =====
            OutlinedTextField(
                value = pasteInput,
                onValueChange = {
                    pasteInput = it
                    viewModel.onPasteTextChanged(it)
                },
                label = { Text("粘贴二维码内容（URL / JSON / 紧凑串）") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2
            )
            if (state.rawSource == QrSubmitViewModel.SOURCE_PASTE) {
                ParseFeedbackText(state)
            }

            Spacer(Modifier.height(16.dp))

            // ===== 解析预览卡（三入口共用单源；拍码/相册来源也在此反馈）=====
            if (state.rawSource != QrSubmitViewModel.SOURCE_PASTE) {
                ParseFeedbackText(state)
            }
            state.parsed?.let { parsed ->
                Spacer(Modifier.height(8.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "识别成功（来源：${state.rawSource ?: "未知"}）",
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "rollcallId：${parsed.rollcallId}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "二维码口令：${parsed.data.take(8)}…（已脱敏）",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "⚠ 二维码有时效（秒级），请尽快提交",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            // rollcallId 一致性警示（L1 §3）：深链 id ≠ 解析值 → 警示但允许提交（用户自行判断）
            if (state.idMismatch && state.parsed != null) {
                Spacer(Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "⚠ 二维码属于另一场签到",
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            "深链签到 ${state.deepLinkRollcallId} ≠ 识别签到 ${state.parsed?.rollcallId}，" +
                                "请自行确认后决定是否提交",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ===== 提交按钮（确认态直发 / 未确认先弹首次确认对话框）=====
            Button(
                onClick = viewModel::onSubmitClicked,
                enabled = state.parsed != null && !state.submitting &&
                    state.result !is QrCodeSubmitter.Result.Submitted,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    when {
                        state.submitting -> "提交中…"
                        state.result is QrCodeSubmitter.Result.Submitted -> "已提交"
                        else -> "提交二维码签到"
                    }
                )
            }

            // ===== 结果态卡（文案族 + 按错误类型的重试入口）=====
            state.result?.let { result ->
                Spacer(Modifier.height(12.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            result.notificationTitle(),
                            fontWeight = FontWeight.Medium,
                            color = if (result is QrCodeSubmitter.Result.Submitted) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            result.notificationText(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        when (result) {
                            // QrExpired → 引导重拍重贴（不自动重试，L1 §3）
                            is QrCodeSubmitter.Result.QrExpired -> {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        viewModel.onRescanRequested()
                                        scanGeneration++
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("重新识别新码") }
                            }
                            // Network → 重发同码允许（同码仍有时效，用户显式重试）
                            is QrCodeSubmitter.Result.Network -> {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = viewModel::onRetrySamePayload,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("重发同码") }
                            }
                            else -> Unit
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    // ===== 首次确认对话框（L1 §3 grill Q1：确认动作 = 提交动作，无二次点击）=====
    if (state.showConfirmDialog) {
        AlertDialog(
            onDismissRequest = viewModel::onConfirmDialogDismissed,
            title = { Text("首次二维码代提交") },
            text = {
                Text("确认后 App 将以你的畅课身份代提交该二维码，误签风险自担；本提示仅出现一次。")
            },
            confirmButton = {
                TextButton(onClick = viewModel::onConfirmAndSubmit) {
                    Text("确认并提交", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onConfirmDialogDismissed) { Text("取消") }
            }
        )
    }
}

/** 三入口解析反馈单源：Invalid 报「不是畅课二维码内容（reason）」；成功提示可提交 */
@Composable
private fun ParseFeedbackText(state: QrSubmitUiState) {
    when {
        state.parseInvalidReason != null -> Text(
            "不是畅课二维码内容（${state.parseInvalidReason}）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        state.parsed != null -> Text(
            "✓ 已解析出可提交的二维码内容",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
        else -> Unit
    }
}

/**
 * ProcessCameraProvider.getInstance 是 ListenableFuture：用 addListener 回调包装成
 * suspend 调用（主线程禁止裸 .get() 等 future；QrScanTestScreen 同构提炼）。
 */
private suspend fun android.content.Context.cameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    cont.resume(future.get())
                } catch (t: Throwable) {
                    cont.resumeWithException(t)
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }
