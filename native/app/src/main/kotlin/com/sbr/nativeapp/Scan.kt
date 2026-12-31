package com.sbr.nativeapp

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.*
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun decodeQr(source: LuminanceSource): String? {
    val reader = QRCodeReader()
    for (image in listOf(source, source.invert())) {
        try {
            return reader.decode(BinaryBitmap(HybridBinarizer(image)),
                mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8"))
                .text?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: ReaderException) { /* Wait for the next frame. */ }
    }
    return null
}

private fun MainActivity.readQr(uri: Uri): String {
    require(uri.scheme == "content")
    val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opt) }
    require(opt.outWidth in 1..32768 && opt.outHeight in 1..32768)
    while (maxOf(opt.outWidth, opt.outHeight) / opt.inSampleSize.coerceAtLeast(1) > 2048)
        opt.inSampleSize = opt.inSampleSize.coerceAtLeast(1) * 2
    opt.inJustDecodeBounds = false
    val bitmap = checkNotNull(contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opt) })
    try {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return requireNotNull(decodeQr(RGBLuminanceSource(w, h, pixels)))
    } finally { bitmap.recycle() }
}

@Composable private fun CameraReader(a: MainActivity, unavailable: () -> Unit, result: (String) -> Unit) {
    val view = remember { PreviewView(a).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val onCode by rememberUpdatedState(result)
    val onFailure by rememberUpdatedState(unavailable)
    AndroidView({ view }, Modifier.fillMaxSize())
    DisposableEffect(view) {
        val main = ContextCompat.getMainExecutor(a)
        val executor = Executors.newSingleThreadExecutor()
        val active = AtomicBoolean(true)
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val preview = Preview.Builder().build()
        val analyzer = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analyzer.setAnalyzer(executor) { frame ->
            try {
                if (!active.get()) return@setAnalyzer
                val plane = frame.planes.first()
                val buffer = plane.buffer
                val w = frame.width
                val h = frame.height
                val stride = plane.rowStride
                val bytes = ByteArray(w * h)
                val start = buffer.position()
                for (y in 0 until h) {
                    buffer.position(start + y * stride)
                    buffer.get(bytes, y * w, w)
                }
                val code = decodeQr(PlanarYUVLuminanceSource(bytes, w, h, 0, 0, w, h, false))
                if (code != null && active.compareAndSet(true, false)) main.execute {
                    if (!disposed) onCode(code)
                }
            } catch (_: Exception) {
                if (active.compareAndSet(true, false)) main.execute { if (!disposed) onFailure() }
            } finally { frame.close() }
        }
        val future = ProcessCameraProvider.getInstance(a)
        future.addListener({
            if (!disposed) runCatching {
                val camera = future.get()
                provider = camera
                preview.surfaceProvider = view.surfaceProvider
                val selector = if (camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                    CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                camera.bindToLifecycle(a, selector, preview, analyzer)
            }.onFailure { onFailure() }
        }, main)
        onDispose {
            disposed = true
            active.set(false)
            analyzer.clearAnalyzer()
            provider?.unbind(preview, analyzer)
            executor.shutdown()
        }
    }
}

@Composable internal fun ScanPage(a: MainActivity) {
    val scope = rememberCoroutineScope()
    val append = a.parentPage == Page.NODES
    fun granted() = a.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(granted()) }
    var unavailable by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<URL?>(null) }
    var draft by remember { mutableStateOf<PreparedImport?>(null) }
    var error by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    DisposableEffect(a) {
        val listener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = granted()
        }
        a.lifecycle.addObserver(listener)
        onDispose { a.lifecycle.removeObserver(listener) }
    }
    fun process(download: Boolean = false, read: () -> String) {
        if (reading || a.loading) return
        reading = true
        val target = if (append) a.profile else null
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { read() }
                val url = if (download) null else subscriptionAddress(text)
                if (url != null) remote = url else {
                    remote = null
                    if (append) checkNotNull(target)
                    draft = a.prepareScan(text, target)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                remote = null
                error = if (download) "下载或解析失败，请检查订阅和网络。" else "无法识别有效配置或新节点，请检查二维码。"
            } finally { reading = false }
        }
    }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) process { a.readQr(uri) }
    }
    Column {
        Header(a, "扫码导入")
        ScrollBody {
            val url = remote
            val document = draft
            Caption(if (append) "添加到本地节点" else "新建配置")
            when {
                reading || a.loading -> Group { FormRow(if (reading) "正在读取…" else "正在校验…", icon = Glyph.REFRESH, arrow = false) }
                error.isNotBlank() -> Group {
                    Column(Modifier.padding(16.dp)) {
                        Label(error, 16, lines = 4)
                        TextAction("重新扫描") { error = "" }
                    }
                }
                url != null -> Group {
                    Column(Modifier.padding(16.dp)) {
                        Label("下载 HTTPS 订阅", 18)
                        Gap(12)
                        Label(url.authority, 16, palette.primary, lines = 5)
                        Hint("确认后才会连接此服务器。不会保存订阅地址。")
                        Row {
                            TextAction("取消") { remote = null }
                            TextAction("下载并检查") { process(true) { downloadText(url) } }
                        }
                    }
                }
                document != null -> Group {
                    Column(Modifier.padding(16.dp)) {
                        Label(if (document.isConfig) "sing-box 配置" else "识别到 ${document.added} 个节点", 18)
                        if (document.skipped > 0) Hint("已跳过 ${document.skipped} 项重复或不支持的内容。")
                        Hint(if (append) "追加到当前配置，保留原有策略组。请按需将节点加入组中。"
                            else "仅导入可信内容。通过校验后新建并选中配置，不会自动连接。")
                        Row {
                            TextAction("重新扫描") { draft = null }
                            TextAction(if (append) "添加节点" else "导入配置") { a.acceptScan(document) }
                        }
                    }
                }
                else -> {
                    Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(1f)
                        .clip(RoundedCornerShape(25.dp)).background(Color(0xff102642)), Alignment.Center) {
                        if (allowed && !unavailable) {
                            CameraReader(a, { unavailable = true }) { code -> process { code } }
                            Box(Modifier.fillMaxSize(.73f)) {
                                val tint = Color(0xff74f7d8)
                                for (corner in listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd)) {
                                    Spacer(Modifier.align(corner).size(32.dp, 4.dp).background(tint))
                                    Spacer(Modifier.align(corner).size(4.dp, 32.dp).background(tint))
                                }
                            }
                        } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Mark(Glyph.QR, 62, Color(0xff74f7d8))
                            Gap(20)
                            Label(if (unavailable) "相机不可用，可从图片识别" else "允许使用相机后即可扫码", 16, Color.White)
                        }
                    }
                    Gap(16)
                    Group {
                        if (!allowed || unavailable) {
                            FormRow(if (allowed) "重试相机" else "允许使用相机", icon = Glyph.QR) {
                                if (allowed) unavailable = false else permission.launch(Manifest.permission.CAMERA)
                            }
                            Rule()
                        }
                        FormRow("从图片识别", icon = Glyph.DOC, tint = Tint.teal) { image.launch("image/*") }
                    }
                    Hint("对准分享链接、订阅或配置的二维码。识别在本机完成，不保存相机画面。")
                }
            }
        }
    }
}
