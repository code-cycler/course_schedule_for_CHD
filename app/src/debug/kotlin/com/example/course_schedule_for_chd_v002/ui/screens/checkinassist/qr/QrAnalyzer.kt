package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * [v152] E1 识别栈实测闸门：可复用 QR 识别件（后续 E3 QrSubmitScreen 直接复用）。
 *
 * 职责边界：本件只管「帧/图 → QR 原文」识别，不做 payload 解析（QrPayloadParser 是 E2 的活）；
 * 「检出即停」由调用方负责（在回调里 imageAnalysis.clearAnalyzer()）。
 *
 * ML Kit 纪律：analyze 回调路径上 imageProxy 必须恰好 close 一次（漏 close = 流冻结，
 * 多 close = 崩溃）——用 addOnCompleteListener 兜底（等价 finally 语义），mediaImage 为空
 * 的早退分支也必须先 close 再 return。
 */
class CameraQrAnalyzer(
    private val onQrDetected: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
    )

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            // 相机侧偶发关闭/重建帧：无图像可分析，直接归还帧防止冻流
            imageProxy.close()
            return
        }
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue?.let(onQrDetected)
            }
            .addOnFailureListener { e ->
                // 单帧识别失败静默（下一帧重试），只记日志供闸门排查
                AppLogger.w(TAG, "[QR] 帧识别失败：${e.message}")
            }
            // finally 语义：无论成败，帧必须归还（ML Kit 官方纪律）
            .addOnCompleteListener { imageProxy.close() }
    }

    /** 释放扫描器 native 资源（调用方解绑相机/离开屏时调用；close 后本实例不可再用） */
    fun release() = scanner.close()
}

/**
 * 相册单图 QR 识别：uri → InputImage.fromFilePath 解码 → 同款 QR-only scanner →
 * 首个 QR rawValue 或 null（无码 / 图片不可读 / 识别失败一律 null，由调用方回填「未识别」）。
 */
suspend fun recognizeQrFromUri(context: Context, uri: Uri): String? {
    val inputImage = runCatching { InputImage.fromFilePath(context, uri) }
        .onFailure { AppLogger.w(TAG, "[QR] 相册图解码失败：${it.message}") }
        .getOrNull() ?: return null
    val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
    )
    return suspendCancellableCoroutine { cont ->
        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                cont.resume(barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue)
            }
            .addOnFailureListener { e ->
                AppLogger.w(TAG, "[QR] 相册识别失败：${e.message}")
                cont.resume(null)
            }
            .addOnCanceledListener { cont.resume(null) }
            // Complete 在 success/failure 之后执行（此时已 resume），完成后释放本次的局部 scanner
            .addOnCompleteListener { scanner.close() }
    }
}

private const val TAG = "QrAnalyzer"
