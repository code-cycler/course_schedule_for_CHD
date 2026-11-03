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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [v152] E1 识别栈实测闸门屏：ML Kit 17.3.0 + CameraX 1.6.2 三步闸门的 UI 落点。
 *
 * 验证目标（L2 E1 DoD）：① 编译 + dependencyInsight 复核 ② 真机拍码识别回填原文
 * ③ 相册选图识别回填原文。这是闸门验证屏，不是最终 QrSubmitScreen（E3 的活）——
 * 只回填识别原文，不解析 payload（QrPayloadParser 是 E2 的活）。
 *
 * 契约对齐（L1 §4）：CAMERA 运行时权限进入即申请；denied → 拍码区降级卡
 * 「相机权限未授予」+「去设置」深链，相册入口全程可用；检出即停（clearAnalyzer），
 * 「重新扫描」验证停后可重启。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScanTestScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // ===== 闸门屏状态 =====
    var hasCameraPermission by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var resultSource by remember { mutableStateOf<String?>(null) }   // "拍码" / "相册"
    var galleryBusy by remember { mutableStateOf(false) }
    // 「重新扫描」代际号：+1 触发相机重绑（新 analyzer 重挂，验证检出即停后可重启）
    var scanGeneration by remember { mutableIntStateOf(0) }

    // 相机绑定持物（解绑/释放用）；previewView 由 AndroidView factory 回填
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var activeAnalyzer by remember { mutableStateOf<CameraQrAnalyzer?>(null) }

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
                    resultText = raw
                    resultSource = "拍码"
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
            AppLogger.w("QrScanTestScreen", "[QR] 相机绑定失败：${e.message}")
        }
    }

    // 生命周期纪律：离开屏回收相机与扫描器（绑定走 bindToLifecycle 随 owner 暂停，这里兜底解绑释放）
    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProvider?.unbindAll() }
            runCatching { activeAnalyzer?.release() }
        }
    }

    // ===== 相册入口：PickVisualMedia 单选图 → 静态识别回填 =====
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                galleryBusy = true
                val raw = recognizeQrFromUri(context, uri)
                galleryBusy = false
                resultText = raw
                resultSource = "相册"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("QR 识别测试（闸门）") },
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
            Text(
                "验证 ML Kit + CameraX 识别栈：拍码或选相册二维码图，识别原文回填下方（不解析内容）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            // ===== 拍码区（视觉优先；denied → 降级卡） =====
            if (hasCameraPermission) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).also { previewView = it }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                )
            } else {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("相机权限未授予", fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "拍码识别不可用；相册识别仍可使用。授予相机权限后重进本页。",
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

            Spacer(Modifier.height(12.dp))

            // ===== 相册入口 =====
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !galleryBusy,
                    modifier = Modifier.weight(1f)
                ) { Text("从相册识别") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        resultText = null
                        resultSource = null
                        scanGeneration++
                    },
                    enabled = hasCameraPermission,
                    modifier = Modifier.weight(1f)
                ) { Text("重新扫描") }
            }
            if (galleryBusy) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "相册识别中…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ===== 结果区：识别原文完整显示 + 来源标记 =====
            Text(
                "识别结果${resultSource?.let { "（来源：$it）" } ?: ""}",
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))
            if (resultText != null) {
                SelectionContainer {
                    Text(
                        resultText ?: "",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "未识别",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * ProcessCameraProvider.getInstance 是 ListenableFuture：用 addListener 回调包装成
 * suspend 调用（future 完成后 .get() 不阻塞，主线程禁止裸 .get() 等 future）。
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
