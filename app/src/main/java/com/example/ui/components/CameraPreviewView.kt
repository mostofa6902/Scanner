package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.ScannedCodeResult
import com.example.scanner.barcode.BarcodeImageEnhancer
import com.example.scanner.barcode.ScanDeduplicator
import com.example.scanner.barcode.ScanMode
import com.example.scanner.barcode.UniversalBarcodeScanner
import com.example.scanner.barcode.ZxingFallbackDecoder
import com.example.scanner.nid.BangladeshNidParser
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val TAG = "SmartScanCamera"

enum class FocusVisualStatus {
    FOCUSING,
    LOCKED,
    FAILED
}

data class FocusVisualState(
    val offset: Offset,
    val status: FocusVisualStatus,
    val sequence: Long = SystemClock.elapsedRealtime()
)

data class CameraControlHandle(
    val focusCenter: () -> Unit = {},
    val setZoomRatio: (Float) -> Unit = {},
    val isReady: Boolean = false
)

data class NidCaptureResult(
    val bitmap: Bitmap,
    val isAutoCapture: Boolean,
    val preDecodedBarcodeText: String = "",
    val preDecodedBarcodeFormat: String = ""
)

/**
 * Coordinates single-owner camera binding across NavHost screens so a departing screen's
 * delayed onDispose never unbinds the newly active screen's camera.
 */
private object CameraSessionCoordinator {
    private var activeOwnerId: String? = null
    private var activeUseCases: List<UseCase> = emptyList()

    @Synchronized
    fun claimAndUnbindPrevious(provider: ProcessCameraProvider, ownerId: String) {
        if (activeOwnerId != null && activeOwnerId != ownerId && activeUseCases.isNotEmpty()) {
            runCatching { provider.unbind(*activeUseCases.toTypedArray()) }
            activeUseCases = emptyList()
        }
        activeOwnerId = ownerId
    }

    @Synchronized
    fun registerBoundUseCases(ownerId: String, useCases: List<UseCase>) {
        if (activeOwnerId == ownerId) {
            activeUseCases = useCases
        }
    }

    @Synchronized
    fun releaseIfOwner(provider: ProcessCameraProvider, ownerId: String, ownUseCases: List<UseCase>) {
        if (ownUseCases.isNotEmpty()) {
            runCatching { provider.unbind(*ownUseCases.toTypedArray()) }
        }
        if (activeOwnerId == ownerId) {
            activeOwnerId = null
            activeUseCases = emptyList()
        }
    }
}

private fun resolutionSelectorFor(size: Size): ResolutionSelector =
    ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
        )
        .build()

/**
 * Binds CameraX use cases with multi-tier 4:3 & 16:9 resolution fallback
 * (1920x1440 -> 1920x1080 -> 1280x960 -> 1280x720 -> default).
 * Uses 4:3 first when supported because 4:3 yields full vertical sensor resolution for dense PDF417 barcodes.
 */
private fun bindWithFallback(
    cameraProvider: ProcessCameraProvider,
    lifecycleOwner: LifecycleOwner,
    selector: CameraSelector,
    ownerId: String,
    buildUseCases: (ResolutionSelector?) -> List<UseCase>
): Pair<Camera, List<UseCase>> {
    val tiers = listOf<ResolutionSelector?>(
        resolutionSelectorFor(Size(1920, 1440)),
        resolutionSelectorFor(Size(1920, 1080)),
        resolutionSelectorFor(Size(1280, 960)),
        resolutionSelectorFor(Size(1280, 720)),
        null
    )
    var lastError: Throwable? = null
    for (tier in tiers) {
        val useCases = buildUseCases(tier)
        try {
            CameraSessionCoordinator.claimAndUnbindPrevious(cameraProvider, ownerId)
            val bound = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                selector,
                *useCases.toTypedArray()
            )
            CameraSessionCoordinator.registerBoundUseCases(ownerId, useCases)
            return bound to useCases
        } catch (t: Throwable) {
            lastError = t
            Log.w(TAG, "bindToLifecycle failed for tier=${tier != null}, retrying fallback", t)
            runCatching { cameraProvider.unbind(*useCases.toTypedArray()) }
        }
    }
    throw lastError ?: IllegalStateException("Camera bind failed on all resolution tiers")
}

private fun triggerFocusAtPoint(
    camera: Camera,
    previewView: PreviewView,
    x: Float,
    y: Float,
    mainExecutor: Executor,
    onStateChanged: (FocusVisualState) -> Unit,
    autoCancelSeconds: Long = 2L,
    isFocusingRef: AtomicBoolean? = null,
    showVisual: Boolean = true,
    onCompleted: ((Boolean) -> Unit)? = null
) {
    val offset = Offset(x, y)
    val point = previewView.meteringPointFactory.createPoint(x, y)
    val action = FocusMeteringAction.Builder(
        point,
        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
    )
        .setAutoCancelDuration(autoCancelSeconds, TimeUnit.SECONDS)
        .build()

    if (showVisual) {
        onStateChanged(FocusVisualState(offset, FocusVisualStatus.FOCUSING))
    }

    val supported = runCatching { camera.cameraInfo.isFocusMeteringSupported(action) }.getOrDefault(true)
    if (!supported) {
        isFocusingRef?.set(false)
        if (showVisual) onStateChanged(FocusVisualState(offset, FocusVisualStatus.FAILED))
        onCompleted?.invoke(false)
        return
    }

    isFocusingRef?.set(true)
    val future = runCatching { camera.cameraControl.startFocusAndMetering(action) }.getOrNull()
    if (future == null) {
        isFocusingRef?.set(false)
        if (showVisual) onStateChanged(FocusVisualState(offset, FocusVisualStatus.FAILED))
        onCompleted?.invoke(false)
        return
    }

    future.addListener({
        isFocusingRef?.set(false)
        val success = runCatching { future.get().isFocusSuccessful }.getOrDefault(false)
        if (showVisual) {
            onStateChanged(
                FocusVisualState(
                    offset = offset,
                    status = if (success) FocusVisualStatus.LOCKED else FocusVisualStatus.FAILED
                )
            )
        }
        onCompleted?.invoke(success)
    }, mainExecutor)
}

@SuppressLint("ClickableViewAccessibility", "UnsafeOptInUsageError")
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraBarcodeScannerView(
    modifier: Modifier = Modifier,
    scanMode: ScanMode,
    useFrontCamera: Boolean,
    torchEnabled: Boolean,
    autoZoomEnabled: Boolean,
    isAnalysisPaused: Boolean,
    isScreenActive: Boolean = true,
    usePerformanceMode: Boolean = false,
    onResultDetected: (ScannedCodeResult) -> Unit,
    onZoomRatioChanged: (Float) -> Unit = {},
    onFocusStateChanged: (FocusVisualState) -> Unit = {},
    onControlReady: (CameraControlHandle) -> Unit = {},
    onCameraError: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val ownerId = remember { UUID.randomUUID().toString() }

    val previewView = remember(usePerformanceMode) {
        PreviewView(context).apply {
            implementationMode = if (usePerformanceMode) {
                PreviewView.ImplementationMode.PERFORMANCE
            } else {
                PreviewView.ImplementationMode.COMPATIBLE
            }
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    val cameraRef = remember { AtomicReference<Camera?>(null) }
    val deduplicator = remember { ScanDeduplicator() }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScannerHelper = remember { UniversalBarcodeScanner() }
    val activeAnalysisRef = remember { AtomicReference<ImageAnalysis?>(null) }

    val latestPaused by rememberUpdatedState(isAnalysisPaused)
    val latestAutoZoom by rememberUpdatedState(autoZoomEnabled)
    val latestScreenActive by rememberUpdatedState(isScreenActive)
    val latestOnDetected by rememberUpdatedState(onResultDetected)
    val latestOnZoom by rememberUpdatedState(onZoomRatioChanged)
    val latestOnFocusState by rememberUpdatedState(onFocusStateChanged)
    val latestOnControlReady by rememberUpdatedState(onControlReady)
    val latestOnError by rememberUpdatedState(onCameraError)

    val scannerCache = remember { mutableMapOf<ScanMode, BarcodeScanner>() }
    val activeScannerRef = remember { AtomicReference<BarcodeScanner?>(null) }
    val latestScanMode by rememberUpdatedState(scanMode)
    val lastUserInteractionMs = remember { AtomicLong(0L) }
    val lastAutoZoomMs = remember { AtomicLong(0L) }
    val bindTimeMs = remember { AtomicLong(0L) }
    val lastRoiFallbackMs = remember { AtomicLong(0L) }
    val lastSilentRefocusMs = remember { AtomicLong(0L) }
    val lastDecodedMs = remember { AtomicLong(0L) }
    val isFocusing = remember { AtomicBoolean(false) }
    val liveFallbackPass = remember { AtomicInteger(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val getOrCreateScanner: (ScanMode) -> BarcodeScanner = remember {
        { mode ->
            synchronized(scannerCache) {
                scannerCache.getOrPut(mode) {
                    barcodeScannerHelper.createClient(
                        mode = mode,
                        maxZoomRatio = 2.0f,
                        onZoomSuggested = { suggestedRatio ->
                            val cam = cameraRef.get()
                            val now = SystemClock.elapsedRealtime()
                            val recentlyInteracted = now - lastUserInteractionMs.get() < 5000L
                            val warmingUp = now - bindTimeMs.get() < 1500L
                            val coolingDown = now - lastAutoZoomMs.get() < 1200L
                            if (cam != null && latestAutoZoom && !latestPaused &&
                                !recentlyInteracted && !warmingUp && !coolingDown &&
                                mode != ScanMode.NID_BARCODE
                            ) {
                                val zoomState = cam.cameraInfo.zoomState.value
                                val currentZoom = zoomState?.zoomRatio ?: 1f
                                val clamped = suggestedRatio.coerceIn(
                                    zoomState?.minZoomRatio ?: 1f,
                                    minOf(zoomState?.maxZoomRatio ?: 2.0f, 2.0f)
                                )
                                // Avoid small zoom jitter that causes focus hunting on Xiaomi/MIUI/budget HALs
                                if (abs(clamped - currentZoom) >= 0.25f) {
                                    lastAutoZoomMs.set(now)
                                    mainExecutor.execute {
                                        runCatching {
                                            cam.cameraControl.setZoomRatio(clamped)
                                            latestOnZoom(clamped)
                                        }
                                    }
                                    true
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        }
                    )
                }
            }
        }
    }

    LaunchedEffect(scanMode, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        activeScannerRef.set(getOrCreateScanner(scanMode))
        deduplicator.reset()
        liveFallbackPass.set(0)
    }

    LaunchedEffect(torchEnabled, camera, useFrontCamera, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        camera?.let { cam ->
            if (cam.cameraInfo.hasFlashUnit() && !useFrontCamera) {
                runCatching { cam.cameraControl.enableTorch(torchEnabled) }
            }
        }
    }

    LaunchedEffect(isAnalysisPaused) {
        if (!isAnalysisPaused) {
            deduplicator.reset()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
            activeScannerRef.set(null)
            analyzerExecutor.shutdown()
            synchronized(scannerCache) {
                scannerCache.values.forEach { client -> runCatching { client.close() } }
                scannerCache.clear()
            }
        }
    }

    DisposableEffect(lifecycleOwner, useFrontCamera, isScreenActive) {
        if (!isScreenActive) {
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
            cameraRef.set(null)
            camera = null
            latestOnControlReady(CameraControlHandle(isReady = false))
            onDispose { }
        } else {
            val isDisposed = AtomicBoolean(false)
            val boundUseCasesRef = AtomicReference<List<UseCase>>(emptyList())
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

            val listener = Runnable {
                if (isDisposed.get() || !latestScreenActive) return@Runnable
                val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
                if (isDisposed.get() || !latestScreenActive) return@Runnable

                val hasFront = runCatching { cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
                val usingFront = useFrontCamera && hasFront
                val selector = if (usingFront) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                if (activeScannerRef.get() == null) {
                    activeScannerRef.set(getOrCreateScanner(scanMode))
                }

                val analyzer = ImageAnalysis.Analyzer { imageProxy ->
                    val client = activeScannerRef.get()
                    if (isDisposed.get() || latestPaused || client == null) {
                        imageProxy.close()
                        return@Analyzer
                    }
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        return@Analyzer
                    }
                    val mode = latestScanMode
                    val rotationDeg = imageProxy.imageInfo.rotationDegrees
                    val inputImage = try {
                        InputImage.fromMediaImage(mediaImage, rotationDeg)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to build InputImage", e)
                        imageProxy.close()
                        return@Analyzer
                    }

                    try {
                        // 1) Fast synchronous ML Kit YUV pass
                        val fastBarcodes = runCatching {
                            Tasks.await(client.process(inputImage), 650L, TimeUnit.MILLISECONDS)
                        }.getOrDefault(emptyList())

                        var emitted = false
                        for (barcode in fastBarcodes) {
                            val raw = UniversalBarcodeScanner.extractBarcodePayload(barcode) ?: continue
                            val format = SmartContentClassifier.mapMlKitFormat(barcode.format)
                            val key = "${format.name}:$raw"
                            if (deduplicator.shouldEmit(key)) {
                                lastDecodedMs.set(SystemClock.elapsedRealtime())
                                val classified = SmartContentClassifier.classify(raw, format)
                                mainExecutor.execute {
                                    if (!isDisposed.get() && !latestPaused) {
                                        latestOnDetected(classified)
                                    }
                                }
                                emitted = true
                                break
                            }
                        }

                        // 2) Zero-bitmap Y-plane extraction for instant ZXing decode + blur-aware autofocus
                        val now = SystemClock.elapsedRealtime()
                        val yPlaneData = if (!emitted && !isDisposed.get() && !latestPaused) {
                            extractTightYPlane(imageProxy)
                        } else {
                            null
                        }

                        if (!emitted && yPlaneData != null) {
                            // Fast zero-bitmap ZXing PDF417/1D/2D check on raw luminance plane
                            val yW = yPlaneData.width
                            val yH = yPlaneData.height
                            val zxingHits = if (mode == ScanMode.NID_BARCODE || mode == ScanMode.BARCODE_ONLY || mode == ScanMode.ALL) {
                                runCatching {
                                    ZxingFallbackDecoder.decodeYuvStrip(
                                        yBytes = yPlaneData.bytes,
                                        dataWidth = yW,
                                        dataHeight = yH,
                                        left = (yW * 0.04f).toInt(),
                                        top = (yH * 0.06f).toInt(),
                                        width = (yW * 0.92f).toInt(),
                                        height = (yH * 0.88f).toInt(),
                                        mode = mode,
                                        includeInverted = false
                                    )
                                }.getOrDefault(emptyList())
                            } else {
                                emptyList()
                            }
                            val zxingFirst = zxingHits.firstOrNull()?.result
                            if (zxingFirst != null && !isDisposed.get() && !latestPaused) {
                                val key = "${zxingFirst.format.name}:${zxingFirst.rawValue}"
                                if (deduplicator.shouldEmit(key)) {
                                    lastDecodedMs.set(now)
                                    mainExecutor.execute {
                                        if (!isDisposed.get() && !latestPaused) {
                                            latestOnDetected(zxingFirst)
                                        }
                                    }
                                    emitted = true
                                }
                            }

                            // Blur-aware silent continuous refocus (never interrupts an active AF sweep or recent tap)
                            if (!emitted && !usingFront && !isFocusing.get()) {
                                val cam = cameraRef.get()
                                val sharpness = BarcodeImageEnhancer.computeSharpnessScore(
                                    yPlaneData.bytes,
                                    yW,
                                    yH
                                )
                                val isBlurry = sharpness < 185f
                                val idleTooLong = now - maxOf(bindTimeMs.get(), lastDecodedMs.get()) > 2300L
                                val userRecentlyInteracted = now - lastUserInteractionMs.get() < 2800L
                                val silentCooldown = now - lastSilentRefocusMs.get() < 2000L
                                if (cam != null && (isBlurry || idleTooLong) && !userRecentlyInteracted && !silentCooldown) {
                                    lastSilentRefocusMs.set(now)
                                    mainHandler.post {
                                        val activeCam = cameraRef.get()
                                        if (!isDisposed.get() && latestScreenActive && activeCam != null &&
                                            !isFocusing.get() && previewView.width > 0 && previewView.height > 0
                                        ) {
                                            triggerFocusAtPoint(
                                                camera = activeCam,
                                                previewView = previewView,
                                                x = previewView.width / 2f,
                                                y = previewView.height / 2f,
                                                mainExecutor = mainExecutor,
                                                onStateChanged = { latestOnFocusState(it) },
                                                autoCancelSeconds = 2L,
                                                isFocusingRef = isFocusing,
                                                showVisual = false
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 3) Lightweight 1-pass-per-frame enhanced ROI fallback (shadow normalization / sharpen / adaptive / deskew)
                        val shouldRunRoi = !emitted &&
                            !isDisposed.get() &&
                            !latestPaused &&
                            (mode == ScanMode.NID_BARCODE || mode == ScanMode.BARCODE_ONLY || mode == ScanMode.ALL) &&
                            now - lastRoiFallbackMs.get() >= (if (mode == ScanMode.NID_BARCODE) 220L else 420L)

                        if (shouldRunRoi) {
                            lastRoiFallbackMs.set(now)
                            val passIdx = liveFallbackPass.getAndIncrement()
                            val upright = imageProxyToUprightBitmap(imageProxy, rotationDeg)
                            if (upright != null) {
                                try {
                                    val fallbackHits = barcodeScannerHelper.decodeLiveBarcodeFrameStepSync(
                                        frameBitmap = upright,
                                        scanner = client,
                                        mode = mode,
                                        passIndex = passIdx
                                    )
                                    val first = fallbackHits.firstOrNull()?.result
                                    if (first != null && !isDisposed.get() && !latestPaused) {
                                        val key = "${first.format.name}:${first.rawValue}"
                                        if (deduplicator.shouldEmit(key)) {
                                            lastDecodedMs.set(now)
                                            mainExecutor.execute {
                                                if (!isDisposed.get() && !latestPaused) {
                                                    latestOnDetected(first)
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    if (!upright.isRecycled) upright.recycle()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Live barcode analyzer error", e)
                    } finally {
                        imageProxy.close()
                    }
                }

                runCatching {
                    val (bound, useCases) = bindWithFallback(
                        cameraProvider = cameraProvider,
                        lifecycleOwner = lifecycleOwner,
                        selector = selector,
                        ownerId = ownerId
                    ) { tierSelector ->
                        val previewBuilder = Preview.Builder()
                        if (tierSelector != null) previewBuilder.setResolutionSelector(tierSelector)
                        val preview = previewBuilder.build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val analysisBuilder = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        if (tierSelector != null) analysisBuilder.setResolutionSelector(tierSelector)
                        val analysis = analysisBuilder.build()
                        if (!analyzerExecutor.isShutdown) {
                            analysis.setAnalyzer(analyzerExecutor, analyzer)
                        }
                        activeAnalysisRef.set(analysis)
                        listOf(preview, analysis)
                    }

                    boundUseCasesRef.set(useCases)
                    cameraRef.set(bound)
                    camera = bound
                    val boundNow = SystemClock.elapsedRealtime()
                    bindTimeMs.set(boundNow)
                    lastDecodedMs.set(boundNow)
                    isFocusing.set(false)

                    if (bound.cameraInfo.hasFlashUnit() && !usingFront) {
                        runCatching { bound.cameraControl.enableTorch(torchEnabled) }
                    }

                    val scheduleCenterRefocus: (Long, Boolean) -> Unit = { delayMs, showRing ->
                        if (!usingFront) {
                            mainHandler.postDelayed({
                                val cam = cameraRef.get()
                                if (!isDisposed.get() && latestScreenActive && cam != null &&
                                    previewView.width > 0 && previewView.height > 0
                                ) {
                                    triggerFocusAtPoint(
                                        camera = cam,
                                        previewView = previewView,
                                        x = previewView.width / 2f,
                                        y = previewView.height / 2f,
                                        mainExecutor = mainExecutor,
                                        onStateChanged = { latestOnFocusState(it) },
                                        autoCancelSeconds = 2L,
                                        isFocusingRef = isFocusing,
                                        showVisual = showRing
                                    )
                                }
                            }, delayMs)
                        }
                    }

                    // Immediate fast AF/AE lock shortly after opening camera
                    scheduleCenterRefocus(220L, true)

                    latestOnControlReady(
                        CameraControlHandle(
                            focusCenter = {
                                val cam = cameraRef.get() ?: return@CameraControlHandle
                                if (previewView.width > 0 && previewView.height > 0) {
                                    lastUserInteractionMs.set(SystemClock.elapsedRealtime())
                                    triggerFocusAtPoint(
                                        camera = cam,
                                        previewView = previewView,
                                        x = previewView.width / 2f,
                                        y = previewView.height / 2f,
                                        mainExecutor = mainExecutor,
                                        onStateChanged = { latestOnFocusState(it) },
                                        autoCancelSeconds = 3L,
                                        isFocusingRef = isFocusing,
                                        showVisual = true
                                    )
                                }
                            },
                            setZoomRatio = { ratio ->
                                val cam = cameraRef.get() ?: return@CameraControlHandle
                                val zs = cam.cameraInfo.zoomState.value
                                val clamped = ratio.coerceIn(zs?.minZoomRatio ?: 1f, zs?.maxZoomRatio ?: 8f)
                                lastUserInteractionMs.set(SystemClock.elapsedRealtime())
                                runCatching {
                                    cam.cameraControl.setZoomRatio(clamped)
                                    latestOnZoom(clamped)
                                }
                                // Refocus smoothly at the new zoom level
                                scheduleCenterRefocus(150L, false)
                            },
                            isReady = true
                        )
                    )

                    val scaleDetector = ScaleGestureDetector(
                        context,
                        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                val zoomState = bound.cameraInfo.zoomState.value ?: return false
                                val nextZoom = (zoomState.zoomRatio * detector.scaleFactor)
                                    .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                lastUserInteractionMs.set(SystemClock.elapsedRealtime())
                                runCatching { bound.cameraControl.setZoomRatio(nextZoom) }
                                latestOnZoom(nextZoom)
                                return true
                            }

                            override fun onScaleEnd(detector: ScaleGestureDetector) {
                                scheduleCenterRefocus(140L, false)
                            }
                        }
                    )

                    var downX = 0f
                    var downY = 0f
                    var movedTooFar = false

                    previewView.setOnTouchListener { _, event ->
                        scaleDetector.onTouchEvent(event)
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                downX = event.x
                                downY = event.y
                                movedTooFar = false
                            }
                            MotionEvent.ACTION_MOVE -> {
                                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                                    movedTooFar = true
                                }
                            }
                            MotionEvent.ACTION_UP -> {
                                if (!scaleDetector.isInProgress && !movedTooFar) {
                                    lastUserInteractionMs.set(SystemClock.elapsedRealtime())
                                    triggerFocusAtPoint(
                                        camera = bound,
                                        previewView = previewView,
                                        x = event.x,
                                        y = event.y,
                                        mainExecutor = mainExecutor,
                                        onStateChanged = { latestOnFocusState(it) },
                                        autoCancelSeconds = 3L,
                                        isFocusingRef = isFocusing,
                                        showVisual = true
                                    )
                                }
                            }
                        }
                        true
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Failed to bind barcode camera on all tiers", e)
                    latestOnError(e.localizedMessage ?: "Camera unavailable on this device")
                }
            }

            cameraProviderFuture.addListener(listener, mainExecutor)

            onDispose {
                isDisposed.set(true)
                mainHandler.removeCallbacksAndMessages(null)
                runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
                cameraRef.set(null)
                camera = null
                latestOnControlReady(CameraControlHandle(isReady = false))
                val ownUseCases = boundUseCasesRef.getAndSet(emptyList())
                runCatching {
                    if (cameraProviderFuture.isDone) {
                        CameraSessionCoordinator.releaseIfOwner(
                            cameraProviderFuture.get(),
                            ownerId,
                            ownUseCases
                        )
                    }
                }
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@SuppressLint("ClickableViewAccessibility", "UnsafeOptInUsageError")
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun NidCameraCaptureView(
    modifier: Modifier = Modifier,
    torchEnabled: Boolean,
    autoScanEnabled: Boolean,
    isScreenActive: Boolean = true,
    onCaptureReady: ((() -> Unit) -> Unit),
    onControlReady: (CameraControlHandle) -> Unit = {},
    onZoomRatioChanged: (Float) -> Unit = {},
    onFocusStateChanged: (FocusVisualState) -> Unit = {},
    onAutoDetectHighlight: (Boolean) -> Unit,
    onImageCaptured: (NidCaptureResult) -> Unit,
    onCaptureError: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val ownerId = remember { UUID.randomUUID().toString() }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    val cameraRef = remember { AtomicReference<Camera?>(null) }
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val activeAnalysisRef = remember { AtomicReference<ImageAnalysis?>(null) }

    val latestAutoScan by rememberUpdatedState(autoScanEnabled)
    val latestScreenActive by rememberUpdatedState(isScreenActive)
    val latestOnHighlight by rememberUpdatedState(onAutoDetectHighlight)
    val latestOnCaptured by rememberUpdatedState(onImageCaptured)
    val latestOnError by rememberUpdatedState(onCaptureError)
    val latestOnFocusState by rememberUpdatedState(onFocusStateChanged)
    val latestOnZoom by rememberUpdatedState(onZoomRatioChanged)
    val latestOnControlReady by rememberUpdatedState(onControlReady)

    val latinDetector = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    val barcodeDetector = remember { UniversalBarcodeScanner().createClient(ScanMode.ALL) }
    val lastAnalysisMs = remember { AtomicLong(0L) }
    val autoTriggered = remember { AtomicBoolean(false) }
    val consecutiveNidHits = remember { AtomicInteger(0) }
    val latestLiveBarcodeText = remember { AtomicReference("") }
    val latestLiveBarcodeFormat = remember { AtomicReference("") }
    val isFocusing = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    LaunchedEffect(torchEnabled, camera, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        camera?.let { cam ->
            if (cam.cameraInfo.hasFlashUnit()) {
                runCatching { cam.cameraControl.enableTorch(torchEnabled) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
            runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
            captureExecutor.shutdown()
            analysisExecutor.shutdown()
            runCatching { latinDetector.close() }
            runCatching { barcodeDetector.close() }
        }
    }

    DisposableEffect(lifecycleOwner, isScreenActive) {
        if (!isScreenActive) {
            runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
            cameraRef.set(null)
            camera = null
            latestOnControlReady(CameraControlHandle(isReady = false))
            onDispose { }
        } else {
            val isDisposed = AtomicBoolean(false)
            val boundUseCasesRef = AtomicReference<List<UseCase>>(emptyList())
            autoTriggered.set(false)
            consecutiveNidHits.set(0)
            latestLiveBarcodeText.set("")
            latestLiveBarcodeFormat.set("")

            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

            val listener = Runnable {
                if (isDisposed.get() || !latestScreenActive) return@Runnable
                val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
                if (isDisposed.get() || !latestScreenActive) return@Runnable

                val captureHolder = AtomicReference<ImageCapture?>(null)

                val executeTakePicture: (Boolean, String, String) -> Unit = { isAuto, liveCode, liveFormat ->
                    val imgCap = captureHolder.get()
                    if (imgCap != null && !captureExecutor.isShutdown) {
                        imgCap.takePicture(
                            captureExecutor,
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    try {
                                        val fullBitmap = imageProxyToRotatedBitmap(image)
                                        val finalBitmap = if (fullBitmap != null && isAuto) {
                                            cropGenerousCardRegion(fullBitmap).also { cropped ->
                                                if (cropped !== fullBitmap && !fullBitmap.isRecycled) {
                                                    fullBitmap.recycle()
                                                }
                                            }
                                        } else {
                                            fullBitmap
                                        }
                                        mainExecutor.execute {
                                            if (finalBitmap != null && !isDisposed.get()) {
                                                latestOnCaptured(
                                                    NidCaptureResult(
                                                        bitmap = finalBitmap,
                                                        isAutoCapture = isAuto,
                                                        preDecodedBarcodeText = liveCode,
                                                        preDecodedBarcodeFormat = liveFormat
                                                    )
                                                )
                                            } else if (!isDisposed.get()) {
                                                autoTriggered.set(false)
                                                consecutiveNidHits.set(0)
                                                latestOnHighlight(false)
                                                latestOnError("Failed to decode captured card frame.")
                                            }
                                        }
                                    } finally {
                                        image.close()
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    autoTriggered.set(false)
                                    consecutiveNidHits.set(0)
                                    mainExecutor.execute {
                                        if (!isDisposed.get()) {
                                            latestOnHighlight(false)
                                            latestOnError(exception.localizedMessage ?: "Camera capture failed")
                                        }
                                    }
                                }
                            }
                        )
                    }
                }

                val capturePhotoWithFocus: (Boolean, String, String) -> Unit = { isAuto, liveCode, liveFormat ->
                    val cam = cameraRef.get()
                    if (cam != null && previewView.width > 0 && previewView.height > 0 && isAuto) {
                        val fired = AtomicBoolean(false)
                        val fireOnce = {
                            if (fired.compareAndSet(false, true) && !isDisposed.get()) {
                                executeTakePicture(true, liveCode, liveFormat)
                            }
                        }
                        triggerFocusAtPoint(
                            camera = cam,
                            previewView = previewView,
                            x = previewView.width / 2f,
                            y = previewView.height / 2f,
                            mainExecutor = mainExecutor,
                            onStateChanged = { latestOnFocusState(it) },
                            onCompleted = { fireOnce() }
                        )
                        previewView.postDelayed({ fireOnce() }, 550L)
                    } else {
                        executeTakePicture(isAuto, liveCode, liveFormat)
                    }
                }

                val analyzer = ImageAnalysis.Analyzer { imageProxy ->
                    val now = SystemClock.elapsedRealtime()
                    if (isDisposed.get() || !latestAutoScan || autoTriggered.get() || now - lastAnalysisMs.get() < 280L) {
                        imageProxy.close()
                        return@Analyzer
                    }
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        return@Analyzer
                    }
                    lastAnalysisMs.set(now)
                    val inputImage = try {
                        InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                    } catch (_: Exception) {
                        imageProxy.close()
                        return@Analyzer
                    }

                    val textTask = latinDetector.process(inputImage)
                    val barcodeTask = barcodeDetector.process(inputImage)

                    Tasks.whenAllComplete(textTask, barcodeTask)
                        .addOnCompleteListener {
                            try {
                                if (isDisposed.get() || autoTriggered.get()) return@addOnCompleteListener
                                val ocrText = if (textTask.isSuccessful) textTask.result?.text.orEmpty() else ""
                                val detectedBarcode = if (barcodeTask.isSuccessful) {
                                    barcodeTask.result?.firstOrNull {
                                        UniversalBarcodeScanner.extractBarcodePayload(it) != null
                                    }
                                } else null

                                val barcodeText = detectedBarcode?.let {
                                    UniversalBarcodeScanner.extractBarcodePayload(it)
                                }.orEmpty()
                                val barcodeFormat = detectedBarcode?.let {
                                    SmartContentClassifier.mapMlKitFormat(it.format).displayName
                                }.orEmpty()

                                if (barcodeText.isNotBlank()) {
                                    latestLiveBarcodeText.set(barcodeText)
                                    latestLiveBarcodeFormat.set(barcodeFormat)
                                }

                                val looksLikeCard = BangladeshNidParser.looksLikeBangladeshNid(ocrText, barcodeText)
                                val hasStrongBarcode = barcodeText.isNotBlank() &&
                                    (barcodeFormat.equals("PDF417", ignoreCase = true) ||
                                        BangladeshNidParser.looksLikeBangladeshNid("", barcodeText))

                                if (looksLikeCard || hasStrongBarcode) {
                                    val hits = consecutiveNidHits.incrementAndGet()
                                    if (hasStrongBarcode || hits >= 2) {
                                        if (autoTriggered.compareAndSet(false, true)) {
                                            val savedCode = latestLiveBarcodeText.get()
                                            val savedFmt = latestLiveBarcodeFormat.get()
                                            mainExecutor.execute {
                                                if (!isDisposed.get()) {
                                                    latestOnHighlight(true)
                                                    capturePhotoWithFocus(true, savedCode, savedFmt)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    consecutiveNidHits.set(0)
                                }
                            } finally {
                                imageProxy.close()
                            }
                        }
                }

                runCatching {
                    val (bound, useCases) = bindWithFallback(
                        cameraProvider = cameraProvider,
                        lifecycleOwner = lifecycleOwner,
                        selector = CameraSelector.DEFAULT_BACK_CAMERA,
                        ownerId = ownerId
                    ) { tierSelector ->
                        val previewBuilder = Preview.Builder()
                        if (tierSelector != null) previewBuilder.setResolutionSelector(tierSelector)
                        val preview = previewBuilder.build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        val captureBuilder = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        if (tierSelector != null) captureBuilder.setResolutionSelector(tierSelector)
                        val imageCapture = captureBuilder.build()
                        captureHolder.set(imageCapture)

                        val analysisBuilder = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        if (tierSelector != null) analysisBuilder.setResolutionSelector(tierSelector)
                        val analysis = analysisBuilder.build()
                        if (!analysisExecutor.isShutdown) {
                            analysis.setAnalyzer(analysisExecutor, analyzer)
                        }
                        activeAnalysisRef.set(analysis)

                        listOf(preview, imageCapture, analysis)
                    }

                    boundUseCasesRef.set(useCases)
                    cameraRef.set(bound)
                    camera = bound
                    if (bound.cameraInfo.hasFlashUnit()) {
                        runCatching { bound.cameraControl.enableTorch(torchEnabled) }
                    }

                    val scheduleNidRefocus: (Long, Boolean) -> Unit = { delayMs, showRing ->
                        mainHandler.postDelayed({
                            val cam = cameraRef.get()
                            if (!isDisposed.get() && latestScreenActive && cam != null &&
                                previewView.width > 0 && previewView.height > 0
                            ) {
                                triggerFocusAtPoint(
                                    camera = cam,
                                    previewView = previewView,
                                    x = previewView.width / 2f,
                                    y = previewView.height / 2f,
                                    mainExecutor = mainExecutor,
                                    onStateChanged = { latestOnFocusState(it) },
                                    autoCancelSeconds = 2L,
                                    isFocusingRef = isFocusing,
                                    showVisual = showRing
                                )
                            }
                        }, delayMs)
                    }

                    // Immediate fast AF/AE lock on opening NID Card OCR camera
                    scheduleNidRefocus(240L, true)

                    onCaptureReady {
                        val savedCode = latestLiveBarcodeText.get()
                        val savedFmt = latestLiveBarcodeFormat.get()
                        capturePhotoWithFocus(false, savedCode, savedFmt)
                    }

                    latestOnControlReady(
                        CameraControlHandle(
                            focusCenter = {
                                val cam = cameraRef.get() ?: return@CameraControlHandle
                                if (previewView.width > 0 && previewView.height > 0) {
                                    triggerFocusAtPoint(
                                        camera = cam,
                                        previewView = previewView,
                                        x = previewView.width / 2f,
                                        y = previewView.height / 2f,
                                        mainExecutor = mainExecutor,
                                        onStateChanged = { latestOnFocusState(it) },
                                        autoCancelSeconds = 3L,
                                        isFocusingRef = isFocusing,
                                        showVisual = true
                                    )
                                }
                            },
                            setZoomRatio = { ratio ->
                                val cam = cameraRef.get() ?: return@CameraControlHandle
                                val zs = cam.cameraInfo.zoomState.value
                                val clamped = ratio.coerceIn(zs?.minZoomRatio ?: 1f, zs?.maxZoomRatio ?: 6f)
                                runCatching {
                                    cam.cameraControl.setZoomRatio(clamped)
                                    latestOnZoom(clamped)
                                }
                                scheduleNidRefocus(150L, false)
                            },
                            isReady = true
                        )
                    )

                    val scaleDetector = ScaleGestureDetector(
                        context,
                        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                val zoomState = bound.cameraInfo.zoomState.value ?: return false
                                val nextZoom = (zoomState.zoomRatio * detector.scaleFactor)
                                    .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                runCatching { bound.cameraControl.setZoomRatio(nextZoom) }
                                latestOnZoom(nextZoom)
                                return true
                            }

                            override fun onScaleEnd(detector: ScaleGestureDetector) {
                                scheduleNidRefocus(140L, false)
                            }
                        }
                    )

                    var downX = 0f
                    var downY = 0f
                    var movedTooFar = false

                    previewView.setOnTouchListener { _, event ->
                        scaleDetector.onTouchEvent(event)
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                downX = event.x
                                downY = event.y
                                movedTooFar = false
                            }
                            MotionEvent.ACTION_MOVE -> {
                                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                                    movedTooFar = true
                                }
                            }
                            MotionEvent.ACTION_UP -> {
                                if (!scaleDetector.isInProgress && !movedTooFar) {
                                    triggerFocusAtPoint(
                                        camera = bound,
                                        previewView = previewView,
                                        x = event.x,
                                        y = event.y,
                                        mainExecutor = mainExecutor,
                                        onStateChanged = { latestOnFocusState(it) },
                                        autoCancelSeconds = 3L,
                                        isFocusingRef = isFocusing,
                                        showVisual = true
                                    )
                                }
                            }
                        }
                        true
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Failed to bind NID camera on all tiers", e)
                    latestOnError(e.localizedMessage ?: "Camera unavailable on this device")
                }
            }

            cameraProviderFuture.addListener(listener, mainExecutor)

            onDispose {
                isDisposed.set(true)
                mainHandler.removeCallbacksAndMessages(null)
                runCatching { activeAnalysisRef.getAndSet(null)?.clearAnalyzer() }
                cameraRef.set(null)
                camera = null
                latestOnControlReady(CameraControlHandle(isReady = false))
                val ownUseCases = boundUseCasesRef.getAndSet(emptyList())
                runCatching {
                    if (cameraProviderFuture.isDone) {
                        CameraSessionCoordinator.releaseIfOwner(
                            cameraProviderFuture.get(),
                            ownerId,
                            ownUseCases
                        )
                    }
                }
            }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

private fun cropGenerousCardRegion(source: Bitmap): Bitmap {
    val w = source.width
    val h = source.height
    return if (h > w) {
        val cropW = (w * 0.96f).roundToInt().coerceIn(100, w)
        val cropH = (cropW / 1.18f).roundToInt().coerceIn(100, h)
        val left = ((w - cropW) / 2f).roundToInt().coerceIn(0, w - cropW)
        val top = ((h - cropH) / 2f).roundToInt().coerceIn(0, h - cropH)
        Bitmap.createBitmap(source, left, top, cropW, cropH)
    } else {
        val cropH = (h * 0.88f).roundToInt().coerceIn(100, h)
        val cropW = (cropH * 1.65f).roundToInt().coerceIn(100, w)
        val left = ((w - cropW) / 2f).roundToInt().coerceIn(0, w - cropW)
        val top = ((h - cropH) / 2f).roundToInt().coerceIn(0, h - cropH)
        Bitmap.createBitmap(source, left, top, cropW, cropH)
    }
}

private fun imageProxyToUprightBitmap(image: ImageProxy, rotationDegrees: Int): Bitmap? {
    val raw = runCatching { image.toBitmap() }.getOrNull() ?: return null
    if (rotationDegrees % 360 == 0) return raw
    val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
    return try {
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw && !raw.isRecycled) raw.recycle()
        rotated
    } catch (_: Exception) {
        raw
    }
}

private data class YPlaneData(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
)

/**
 * Extracts a tightly-packed, UPRIGHT grayscale Y-plane buffer directly from CameraX ImageProxy
 * (respecting rowStride, pixelStride, and sensor rotationDegrees) for zero-bitmap ZXing decoding
 * and fast Laplacian sharpness scoring.
 */
private fun extractTightYPlane(image: ImageProxy): YPlaneData? {
    val plane = image.planes.firstOrNull() ?: return null
    val srcW = image.width
    val srcH = image.height
    if (srcW < 64 || srcH < 64) return null

    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val buffer = plane.buffer.duplicate()
    buffer.rewind()

    val tight = ByteArray(srcW * srcH)
    if (pixelStride == 1 && rowStride == srcW && buffer.remaining() >= tight.size) {
        buffer.get(tight)
    } else {
        val rowBytes = ByteArray(rowStride)
        val totalRemaining = buffer.remaining()
        for (y in 0 until srcH) {
            val offset = y * rowStride
            if (offset >= totalRemaining) break
            buffer.position(offset)
            val toRead = minOf(rowStride, buffer.remaining())
            buffer.get(rowBytes, 0, toRead)
            val dstRow = y * srcW
            var x = 0
            while (x < srcW) {
                val srcIdx = x * pixelStride
                tight[dstRow + x] = if (srcIdx < toRead) rowBytes[srcIdx] else 0
                x++
            }
        }
    }

    val rot = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
    if (rot == 0) return YPlaneData(tight, srcW, srcH)

    return when (rot) {
        90 -> {
            val dst = ByteArray(srcW * srcH)
            for (y in 0 until srcH) {
                val srcRow = y * srcW
                val dstX = srcH - 1 - y
                for (x in 0 until srcW) {
                    dst[x * srcH + dstX] = tight[srcRow + x]
                }
            }
            YPlaneData(dst, srcH, srcW)
        }
        180 -> {
            val dst = ByteArray(srcW * srcH)
            val last = dst.size - 1
            for (i in tight.indices) {
                dst[last - i] = tight[i]
            }
            YPlaneData(dst, srcW, srcH)
        }
        270 -> {
            val dst = ByteArray(srcW * srcH)
            for (y in 0 until srcH) {
                val srcRow = y * srcW
                for (x in 0 until srcW) {
                    val dstY = srcW - 1 - x
                    dst[dstY * srcH + y] = tight[srcRow + x]
                }
            }
            YPlaneData(dst, srcH, srcW)
        }
        else -> YPlaneData(tight, srcW, srcH)
    }
}

private fun imageProxyToRotatedBitmap(image: ImageProxy): Bitmap? {
    val buffer = image.planes.firstOrNull()?.buffer ?: return null
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val rotation = image.imageInfo.rotationDegrees.toFloat()
    if (rotation == 0f) return raw
    val matrix = Matrix().apply { postRotate(rotation) }
    val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (rotated != raw && !raw.isRecycled) raw.recycle()
    return rotated
}
