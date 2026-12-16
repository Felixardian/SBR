package io.nekohasekai.sfa.compose

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.squircle.squircleClip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen QR scanner: CameraX preview + image analysis feeding ML Kit.
 * [onResult] fires at most once, with the first non-blank QR payload; analysis
 * is stopped before the callback so the caller can navigate away immediately.
 */
@Composable
internal fun QrScannerPage(title: String, onBack: () -> Unit, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    val activity = remember(context) { context.findActivity() }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var bindAttempt by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }

    // Ask once on entry; afterwards the button below drives re-requests.
    LaunchedEffect(Unit) {
        if (!hasPermission) runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
    }

    // Pick up a grant made in system Settings when returning to the app.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (hasPermission) permissionDenied = false
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    ListScaffold(title, onBack) {
        Spacer(Modifier.height(12.dp))
        when {
            !hasPermission -> {
                // After a permanent denial the system dialog no longer shows;
                // send the user to the app settings page instead.
                val permanentlyDenied = permissionDenied && activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        activity, Manifest.permission.CAMERA,
                    )
                ScannerMessageCard(
                    heading = "需要相机权限",
                    body = "扫码需要使用相机识别二维码。授权后即可在此页扫描，画面不会被保存或上传。",
                    actionLabel = if (permanentlyDenied) "去设置授权" else "授权相机",
                    onAction = {
                        if (permanentlyDenied) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        } else {
                            runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
                        }
                    },
                )
            }
            cameraError != null -> ScannerMessageCard(
                heading = "相机启动失败",
                body = cameraError.orEmpty(),
                headingColor = StashColors.red,
                actionLabel = "重试",
                onAction = {
                    cameraError = null
                    bindAttempt++
                },
            )
            lifecycleOwner == null -> ScannerMessageCard(
                heading = "相机启动失败",
                body = "无法获取页面生命周期，相机无法绑定。",
                headingColor = StashColors.red,
                actionLabel = null,
                onAction = {},
            )
            else -> {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(3f / 4f)
                        .squircleClip(IosTokens.cardRadius).background(Color.Black),
                ) {
                    key(bindAttempt) {
                        CameraPreview(
                            lifecycleOwner = lifecycleOwner,
                            onResult = onResult,
                            onError = { cameraError = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        Modifier.align(Alignment.Center).size(220.dp)
                            .border(2.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(IosTokens.cardRadius)),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "将二维码放入框内，识别成功后自动返回。",
                    color = StashColors.secondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ScannerMessageCard(
    heading: String,
    body: String,
    actionLabel: String?,
    onAction: () -> Unit,
    headingColor: Color? = null,
) {
    StashCard {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                heading,
                color = headingColor ?: StashColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                color = StashColors.secondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null) {
                Spacer(Modifier.height(20.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(StashColors.blue)
                        .clickable { onAction() }
                        .padding(horizontal = 28.dp, vertical = 11.dp),
                ) {
                    Text(
                        actionLabel,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Holds the bound use cases so disposal can unbind exactly what we bound. */
private class CameraBinding {
    var provider: ProcessCameraProvider? = null
    var preview: Preview? = null
    var analysis: ImageAnalysis? = null
    val disposed = AtomicBoolean(false)
}

@Composable
private fun CameraPreview(
    lifecycleOwner: LifecycleOwner,
    onResult: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    val currentOnError by rememberUpdatedState(onError)
    val delivered = remember { AtomicBoolean(false) }
    val binding = remember { CameraBinding() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    // ML Kit client creation can throw when MlKit init failed or its
    // native library is unavailable; surface it as an error card instead
    // of crashing composition (compose.4 QR-entry flash crash).
    val scannerResult = remember {
        runCatching {
            BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build(),
            )
        }
    }
    val scanner = scannerResult.getOrNull()
    LaunchedEffect(scannerResult) {
        scannerResult.exceptionOrNull()?.let {
            Log.e("QrScanner", "scanner init", it)
            currentOnError("扫码组件初始化失败，请重试。")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            binding.disposed.set(true)
            binding.analysis?.clearAnalyzer()
            val provider = binding.provider
            val preview = binding.preview
            val analysis = binding.analysis
            if (provider != null && preview != null && analysis != null) {
                runCatching { provider.unbind(preview, analysis) }
            }
            runCatching { scanner?.close() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            if (scanner == null) return@AndroidView android.view.View(viewContext)
            runCatching {
            PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                // Bind after attach: binding a detached PreviewView can
                // leave the surface provider without a surface on some
                // devices and fail inside CameraX.
                val startBind = {
                    if (!binding.disposed.get()) bindCamera(
                    context = context,
                    previewView = this,
                    lifecycleOwner = lifecycleOwner,
                    binding = binding,
                    analyze = { imageProxy ->
                        analyzeFrame(imageProxy, scanner, delivered, binding) { text ->
                            currentOnResult(text)
                        }
                    },
                    analysisExecutor = analysisExecutor,
                        onError = { message -> currentOnError(message) },
                    )
                }
                if (isAttachedToWindow) {
                    startBind()
                } else {
                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view: View) {
                            removeOnAttachStateChangeListener(this)
                            startBind()
                        }
                        override fun onViewDetachedFromWindow(view: View) = Unit
                    })
                }
            }
            }.getOrElse { error ->
                Log.e("QrScanner", "preview create", error)
                currentOnError("相机预览创建失败，请重试。")
                android.view.View(viewContext)
            }
        },
    )
}

private fun bindCamera(
    context: Context,
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    binding: CameraBinding,
    analyze: ImageAnalysis.Analyzer,
    analysisExecutor: java.util.concurrent.ExecutorService,
    onError: (String) -> Unit,
) {
    val providerFuture = runCatching { ProcessCameraProvider.getInstance(context.applicationContext) }
        .getOrElse { error ->
            if (!binding.disposed.get()) {
                Log.e("QrScanner", "camera init", error)
                onError("相机初始化失败，请重试。")
            }
            return
        }
    runCatching {
    providerFuture.addListener(
        {
            if (binding.disposed.get()) return@addListener
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { it.setAnalyzer(analysisExecutor, analyze) }
                binding.provider = provider
                binding.preview = preview
                binding.analysis = analysis
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (e: Throwable) {
                if (!binding.disposed.get()) {
                    Log.e("QrScanner", "camera bind", e)
                    onError("相机启动失败，请确认相机未被其他应用占用后重试。")
                }
            }
        },
        ContextCompat.getMainExecutor(context),
    )
    }.onFailure { error ->
        if (!binding.disposed.get()) {
            Log.e("QrScanner", "camera init", error)
                onError("相机初始化失败，请重试。")
        }
    }
}

@OptIn(ExperimentalGetImage::class)
private fun analyzeFrame(
    imageProxy: ImageProxy,
    scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
    delivered: AtomicBoolean,
    binding: CameraBinding,
    onResult: (String) -> Unit,
) {
    if (delivered.get() || binding.disposed.get()) {
        imageProxy.close()
        return
    }
    val mediaImage = imageProxy.image
    if (mediaImage == null) {
        imageProxy.close()
        return
    }
    try {
        val input = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees,
        )
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                val text = barcodes.firstNotNullOfOrNull { barcode ->
                    barcode.rawValue?.takeIf { it.isNotBlank() }
                }
                // Only the first non-blank payload wins; stop analysis before
                // handing it over so no second callback can slip through.
                if (text != null && !binding.disposed.get() &&
                    delivered.compareAndSet(false, true)
                ) {
                    binding.analysis?.clearAnalyzer()
                    onResult(text)
                }
            }
            // A single unreadable frame is normal while aiming; keep scanning.
            .addOnCompleteListener { imageProxy.close() }
    } catch (e: Exception) {
        imageProxy.close()
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun Context.findLifecycleOwner(): LifecycleOwner? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is LifecycleOwner) return current
        current = current.baseContext
    }
    return current as? LifecycleOwner
}
