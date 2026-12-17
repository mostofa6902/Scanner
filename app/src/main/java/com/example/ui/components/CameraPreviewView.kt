package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Size
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.ScannedCodeResult
import com.example.scanner.barcode.ScanDeduplicator
import com.example.scanner.barcode.ScanMode
import com.example.scanner.barcode.UniversalBarcodeScanner
import com.example.scanner.nid.BangladeshNidParser
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility", "UnsafeOptInUsageError")
@Composable
fun CameraBarcodeScannerView(
    modifier: Modifier = Modifier,
    scanMode: ScanMode,
    useFrontCamera: Boolean,
    torchEnabled: Boolean,
    autoZoomEnabled: Boolean,
    isAnalysisPaused: Boolean,
    isScreenActive: Boolean = true,
    usePerformanceMode: Boolean = true,
    onResultDetected: (ScannedCodeResult) -> Unit,
    onZoomRatioChanged: (Float) -> Unit = {},
    onFocusTapped: (Offset) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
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
    val deduplicator = remember { ScanDeduplicator() }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScannerHelper = remember { UniversalBarcodeScanner() }

    val latestPaused by rememberUpdatedState(isAnalysisPaused)
    val latestOnDetected by rememberUpdatedState(onResultDetected)
    val latestOnZoom by rememberUpdatedState(onZoomRatioChanged)
    val latestOnFocusTap by rememberUpdatedState(onFocusTapped)

    // Atomic scanner client reference allows 0ms mode switching with zero camera rebind flicker
    val scannerRef = remember { AtomicReference<BarcodeScanner?>(null) }

    LaunchedEffect(scanMode, autoZoomEnabled, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        val old = scannerRef.getAndSet(
            barcodeScannerHelper.createClient(
                mode = scanMode,
                maxZoomRatio = 8f,
                onZoomSuggested = if (autoZoomEnabled) {
                    { suggestedRatio ->
                        val cam = camera
                        if (cam != null && !latestPaused) {
                            val zoomState = cam.cameraInfo.zoomState.value
                            val clamped = suggestedRatio.coerceIn(
                                zoomState?.minZoomRatio ?: 1f,
                                zoomState?.maxZoomRatio ?: 8f
                            )
                            cam.cameraControl.setZoomRatio(clamped)
                            latestOnZoom(clamped)
                            true
                        } else {
                            false
                        }
                    }
                } else null
            )
        )
        runCatching { old?.close() }
    }

    LaunchedEffect(torchEnabled, camera, useFrontCamera, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        camera?.let { cam ->
            if (cam.cameraInfo.hasFlashUnit() && !useFrontCamera) {
                cam.cameraControl.enableTorch(torchEnabled)
            }
        }
    }

    LaunchedEffect(isAnalysisPaused) {
        if (!isAnalysisPaused) {
            deduplicator.reset()
        }
    }

    // Periodic center autofocus lock when camera is active and scanning
    LaunchedEffect(camera, isScreenActive, isAnalysisPaused) {
        if (!isScreenActive || isAnalysisPaused) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(1800L)
            val cam = camera ?: continue
            if (previewView.width > 0 && previewView.height > 0) {
                val centerPoint = previewView.meteringPointFactory.createPoint(
                    previewView.width / 2f,
                    previewView.height / 2f
                )
                val action = FocusMeteringAction.Builder(
                    centerPoint,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                )
                    .setAutoCancelDuration(2, TimeUnit.SECONDS)
                    .build()
                runCatching { cam.cameraControl.startFocusAndMetering(action) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { scannerRef.getAndSet(null)?.close() }
            analyzerExecutor.shutdown()
        }
    }

    DisposableEffect(lifecycleOwner, useFrontCamera, isScreenActive) {
        if (!isScreenActive) {
            onDispose { }
        } else {
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

            val listener = Runnable {
                val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val preview = Preview.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                    val client = scannerRef.get()
                    if (latestPaused || client == null) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                    client.process(inputImage)
                        .addOnSuccessListener { barcodes ->
                            val first = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }
                            if (first != null) {
                                val raw = first.rawValue ?: return@addOnSuccessListener
                                val format = SmartContentClassifier.mapMlKitFormat(first.format)
                                val key = "${format.name}:$raw"
                                if (deduplicator.shouldEmit(key)) {
                                    val classified = SmartContentClassifier.classify(raw, format)
                                    ContextCompat.getMainExecutor(context).execute {
                                        latestOnDetected(classified)
                                    }
                                }
                            }
                        }
                        .addOnCompleteListener {
                            imageProxy.close()
                        }
                }

                runCatching {
                    cameraProvider.unbindAll()
                    val bound = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        imageAnalysis
                    )
                    camera = bound
                    if (bound.cameraInfo.hasFlashUnit() && !useFrontCamera) {
                        bound.cameraControl.enableTorch(torchEnabled)
                    }

                    val scaleDetector = ScaleGestureDetector(
                        context,
                        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                val zoomState = bound.cameraInfo.zoomState.value ?: return false
                                val nextZoom = (zoomState.zoomRatio * detector.scaleFactor)
                                    .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                bound.cameraControl.setZoomRatio(nextZoom)
                                latestOnZoom(nextZoom)
                                return true
                            }
                        }
                    )

                    previewView.setOnTouchListener { _, event ->
                        scaleDetector.onTouchEvent(event)
                        if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                            latestOnFocusTap(Offset(event.x, event.y))
                            val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                            val action = FocusMeteringAction.Builder(
                                point,
                                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                            )
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            bound.cameraControl.startFocusAndMetering(action)
                        }
                        true
                    }
                }
            }

            cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))

            onDispose {
                camera = null
                runCatching {
                    if (cameraProviderFuture.isDone) {
                        cameraProviderFuture.get().unbindAll()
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

@SuppressLint("UnsafeOptInUsageError")
@Composable
fun NidCameraCaptureView(
    modifier: Modifier = Modifier,
    torchEnabled: Boolean,
    autoScanEnabled: Boolean,
    isScreenActive: Boolean = true,
    onCaptureReady: ((() -> Unit) -> Unit),
    onAutoDetectHighlight: (Boolean) -> Unit,
    onImageCaptured: (Bitmap, Boolean) -> Unit,
    onCaptureError: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    var camera by remember { mutableStateOf<Camera?>(null) }
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val latestAutoScan by rememberUpdatedState(autoScanEnabled)
    val latestOnHighlight by rememberUpdatedState(onAutoDetectHighlight)
    val latestOnCaptured by rememberUpdatedState(onImageCaptured)
    val latestOnError by rememberUpdatedState(onCaptureError)

    val latinDetector = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    val barcodeDetector = remember { UniversalBarcodeScanner().createClient(ScanMode.ALL) }
    val lastAnalysisMs = remember { AtomicLong(0L) }
    val autoTriggered = remember { AtomicBoolean(false) }

    LaunchedEffect(torchEnabled, camera, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        camera?.let { cam ->
            if (cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(torchEnabled)
            }
        }
    }

    // Continuous center autofocus for sharp card OCR
    LaunchedEffect(camera, isScreenActive) {
        if (!isScreenActive) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(1600L)
            val cam = camera ?: continue
            if (previewView.width > 0 && previewView.height > 0) {
                val center = previewView.meteringPointFactory.createPoint(
                    previewView.width / 2f,
                    previewView.height / 2f
                )
                val action = FocusMeteringAction.Builder(
                    center,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                )
                    .setAutoCancelDuration(2, TimeUnit.SECONDS)
                    .build()
                runCatching { cam.cameraControl.startFocusAndMetering(action) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { latinDetector.close() }
            runCatching { barcodeDetector.close() }
            captureExecutor.shutdown()
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(lifecycleOwner, isScreenActive) {
        if (!isScreenActive) {
            onDispose { }
        } else {
            autoTriggered.set(false)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            val listener = Runnable {
                val cameraProvider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@Runnable
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()

                val capturePhoto: (Boolean) -> Unit = { isAuto ->
                    imageCapture.takePicture(
                        captureExecutor,
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                try {
                                    val fullBitmap = imageProxyToRotatedBitmap(image)
                                    val finalBitmap = if (fullBitmap != null && isAuto) {
                                        cropToCenterCardGuide(fullBitmap).also { cropped ->
                                            if (cropped !== fullBitmap && !fullBitmap.isRecycled) {
                                                fullBitmap.recycle()
                                            }
                                        }
                                    } else {
                                        fullBitmap
                                    }
                                    ContextCompat.getMainExecutor(context).execute {
                                        if (finalBitmap != null) {
                                            latestOnCaptured(finalBitmap, isAuto)
                                        } else {
                                            autoTriggered.set(false)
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
                                ContextCompat.getMainExecutor(context).execute {
                                    latestOnHighlight(false)
                                    latestOnError(exception.localizedMessage ?: "Camera capture failed")
                                }
                            }
                        }
                    )
                }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    val now = SystemClock.elapsedRealtime()
                    if (!latestAutoScan || autoTriggered.get() || now - lastAnalysisMs.get() < 320L) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    lastAnalysisMs.set(now)
                    val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

                    val textTask = latinDetector.process(inputImage)
                    val barcodeTask = barcodeDetector.process(inputImage)

                    com.google.android.gms.tasks.Tasks.whenAllComplete(textTask, barcodeTask)
                        .addOnCompleteListener {
                            try {
                                val ocrText = if (textTask.isSuccessful) textTask.result?.text.orEmpty() else ""
                                val barcodeText = if (barcodeTask.isSuccessful) {
                                    barcodeTask.result?.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue.orEmpty()
                                } else ""

                                val detected = BangladeshNidParser.looksLikeBangladeshNid(ocrText, barcodeText)
                                if (detected && autoTriggered.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(context).execute {
                                        latestOnHighlight(true)
                                        capturePhoto(true)
                                    }
                                }
                            } finally {
                                imageProxy.close()
                            }
                        }
                }

                runCatching {
                    cameraProvider.unbindAll()
                    val bound = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageCapture,
                        imageAnalysis
                    )
                    camera = bound
                    if (bound.cameraInfo.hasFlashUnit()) {
                        bound.cameraControl.enableTorch(torchEnabled)
                    }
                    onCaptureReady { capturePhoto(false) }
                }
            }
            cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))
            onDispose {
                camera = null
                runCatching {
                    if (cameraProviderFuture.isDone) {
                        cameraProviderFuture.get().unbindAll()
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

private fun cropToCenterCardGuide(source: Bitmap): Bitmap {
    val w = source.width
    val h = source.height
    val cropW = (w * 0.90f).roundToInt().coerceIn(100, w)
    val cropH = (cropW / 1.54f).roundToInt().coerceIn(100, h)
    val left = ((w - cropW) / 2f).roundToInt().coerceIn(0, w - cropW)
    val top = ((h - cropH) / 2f).roundToInt().coerceIn(0, h - cropH)
    return Bitmap.createBitmap(source, left, top, cropW, cropH)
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
