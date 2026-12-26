package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.PointF
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.model.BangladeshNidData
import com.example.domain.model.ScannedCodeResult
import com.example.localization.LocalAppStrings
import com.example.scanner.barcode.ScanMode
import com.example.scanner.nid.BangladeshNidParser
import com.example.scanner.nid.ImagePerspectiveProcessor
import com.example.ui.NidUiState
import com.example.ui.components.CameraBarcodeScannerView
import com.example.ui.components.CameraControlHandle
import com.example.ui.components.FocusVisualState
import com.example.ui.components.FocusVisualStatus
import com.example.ui.components.NidCameraCaptureView
import com.example.ui.components.NidCaptureResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NotoSansBengaliFontFamily
import com.example.util.SmartActionHandler
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NidScannerScreen(
    uiState: NidUiState,
    isScreenActive: Boolean = true,
    onToggleBarcodeOnlyMode: (Boolean) -> Unit,
    onBarcodeDetected: (ScannedCodeResult) -> Unit,
    onPickBarcodeImageUri: (Uri) -> Unit,
    onClearBarcodeError: () -> Unit,
    onPickImageUri: (Uri) -> Unit,
    onCaptureResult: (NidCaptureResult) -> Unit,
    onToggleAutoScan: () -> Unit,
    onUpdateCropQuad: (ImagePerspectiveProcessor.CropQuad) -> Unit,
    onResetCrop: () -> Unit,
    onRotate90: () -> Unit,
    onToggleEnhance: () -> Unit,
    onRunExtraction: () -> Unit,
    onUpdateNidField: ((BangladeshNidData) -> BangladeshNidData) -> Unit,
    onSaveEncrypted: () -> Unit,
    onClearSession: () -> Unit,
    onDownloadBengaliPack: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var torchEnabled by remember { mutableStateOf(false) }
    var captureAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showSaveConsentDialog by remember { mutableStateOf(false) }
    var autoDetectHighlight by remember { mutableStateOf(false) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }
    var focusState by remember { mutableStateOf<FocusVisualState?>(null) }
    var cameraControl by remember { mutableStateOf(CameraControlHandle()) }

    LaunchedEffect(focusState?.sequence, focusState?.status) {
        val current = focusState ?: return@LaunchedEffect
        if (current.status != FocusVisualStatus.FOCUSING) {
            delay(if (current.status == FocusVisualStatus.LOCKED) 1050L else 1800L)
            if (focusState?.sequence == current.sequence) {
                focusState = null
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    var showFullRawBarcode by remember { mutableStateOf(false) }

    val barcodePhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onPickBarcodeImageUri(uri)
    }

    val laserTransition = rememberInfiniteTransition(label = "nid_barcode_laser")
    val laserProgress by laserTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "nid_laser"
    )

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onPickImageUri(uri)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Default.Badge,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp).size(26.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.nidTitle,
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = if (uiState.barcodeOnlyMode) strings.nidBarcodeModeSubtitle else strings.nidSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (uiState.sourceBitmap != null || uiState.nidData != null) {
                    IconButton(
                        onClick = {
                            showFullRawBarcode = false
                            onClearSession()
                        },
                        modifier = Modifier.testTag("nid_clear_session_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Reset card")
                    }
                }
            }

            // Instant Barcode vs Optional Card OCR Mode Switcher
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = uiState.barcodeOnlyMode,
                    onClick = {
                        onToggleBarcodeOnlyMode(true)
                        torchEnabled = false
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier.testTag("nid_mode_barcode_button")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.nidModeBarcode)
                }
                SegmentedButton(
                    selected = !uiState.barcodeOnlyMode,
                    onClick = {
                        onToggleBarcodeOnlyMode(false)
                        torchEnabled = false
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier.testTag("nid_mode_ocr_button")
                ) {
                    Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.nidModeOcr)
                }
            }

            if (uiState.barcodeOnlyMode) {
                // Status pill for instant barcode mode (no Bengali OCR pack download required!)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.nidBarcodeReadyBadge,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                // Live Instant Barcode Scanner Viewfinder (shown until a barcode is decoded)
                if (uiState.nidData == null) {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = Color.Black),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.18f)
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (hasCameraPermission && isScreenActive) {
                                CameraBarcodeScannerView(
                                    modifier = Modifier.fillMaxSize(),
                                    scanMode = ScanMode.NID_BARCODE,
                                    useFrontCamera = false,
                                    torchEnabled = torchEnabled,
                                    autoZoomEnabled = false,
                                    isAnalysisPaused = uiState.isScanningBarcodeImage || uiState.nidData != null,
                                    isScreenActive = isScreenActive,
                                    usePerformanceMode = false,
                                    onResultDetected = onBarcodeDetected,
                                    onZoomRatioChanged = { zoomRatio = it },
                                    onFocusStateChanged = { focusState = it },
                                    onControlReady = { cameraControl = it },
                                    onCameraError = onShowMessage
                                )

                                // Wide unobstructed PDF417 / QR Barcode guide frame
                                val primaryColor = MaterialTheme.colorScheme.primary
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val boxW = size.width * 0.90f
                                    val boxH = size.height * 0.48f
                                    val left = (size.width - boxW) / 2f
                                    val top = (size.height - boxH) / 2f
                                    val right = left + boxW
                                    val bottom = top + boxH
                                    val cornerLen = 26.dp.toPx()
                                    val stroke = 3.5.dp.toPx()

                                    listOf(
                                        Offset(left, top) to Offset(left + cornerLen, top),
                                        Offset(left, top) to Offset(left, top + cornerLen),
                                        Offset(right, top) to Offset(right - cornerLen, top),
                                        Offset(right, top) to Offset(right, top + cornerLen),
                                        Offset(left, bottom) to Offset(left + cornerLen, bottom),
                                        Offset(left, bottom) to Offset(left, bottom - cornerLen),
                                        Offset(right, bottom) to Offset(right - cornerLen, bottom),
                                        Offset(right, bottom) to Offset(right, bottom - cornerLen)
                                    ).forEach { (start, end) ->
                                        drawLine(
                                            color = primaryColor,
                                            start = start,
                                            end = end,
                                            strokeWidth = stroke,
                                            cap = StrokeCap.Round
                                        )
                                    }

                                    val laserY = top + 12.dp.toPx() + (boxH - 24.dp.toPx()) * laserProgress
                                    drawLine(
                                        brush = Brush.horizontalGradient(
                                            listOf(Color.Transparent, primaryColor, Color.Transparent),
                                            startX = left,
                                            endX = right
                                        ),
                                        start = Offset(left + 10f, laserY),
                                        end = Offset(right - 10f, laserY),
                                        strokeWidth = 2.5.dp.toPx()
                                    )
                                }

                                // Animated Tap-to-Focus Ring
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = focusState != null,
                                    enter = fadeIn(tween(110)),
                                    exit = fadeOut(tween(240))
                                ) {
                                    val state = focusState
                                    if (state != null) {
                                        val ringColor = when (state.status) {
                                            FocusVisualStatus.FOCUSING -> Color(0xFFFFD54F)
                                            FocusVisualStatus.LOCKED -> Color(0xFF2EE5A8)
                                            FocusVisualStatus.FAILED -> Color(0xFFFF6B6B)
                                        }
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            drawCircle(
                                                color = ringColor,
                                                radius = 28.dp.toPx(),
                                                center = state.offset,
                                                style = Stroke(width = 2.6.dp.toPx())
                                            )
                                            drawCircle(
                                                color = ringColor.copy(alpha = 0.7f),
                                                radius = 3.dp.toPx(),
                                                center = state.offset
                                            )
                                        }
                                    }
                                }

                                // Compact Focus + Torch buttons in top-right corner ONLY (never covering the barcode!)
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.58f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(10.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { cameraControl.focusCenter() },
                                            enabled = cameraControl.isReady,
                                            modifier = Modifier.testTag("nid_refocus_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CenterFocusStrong,
                                                contentDescription = strings.refocusButton,
                                                tint = Color.White
                                            )
                                        }
                                        IconButton(
                                            onClick = { torchEnabled = !torchEnabled },
                                            modifier = Modifier.testTag("nid_torch_button")
                                        ) {
                                            Icon(
                                                imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                                contentDescription = strings.torchOn,
                                                tint = if (torchEnabled) MaterialTheme.colorScheme.primary else Color.White
                                            )
                                        }
                                    }
                                }
                            } else if (!hasCameraPermission) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(20.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = strings.cameraPermissionTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                                    ) {
                                        Text(strings.grantCameraPermission)
                                    }
                                }
                            }

                            if (uiState.isScanningBarcodeImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.6f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(8.dp))
                                        Text(strings.scanningImageProgress, color = Color.White)
                                    }
                                }
                            }
                        }
                    }

                    // Zoom presets & Focus hint placed BELOW the viewfinder so they NEVER obscure the barcode!
                    if (hasCameraPermission) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    listOf(1.0f, 1.5f, 2.0f, 3.0f).forEach { preset ->
                                        val isActive = abs(zoomRatio - preset) < 0.2f
                                        TextButton(
                                            onClick = { cameraControl.setZoomRatio(preset) },
                                            modifier = Modifier.size(width = 52.dp, height = 48.dp)
                                        ) {
                                            Text(
                                                text = if (preset == 1.5f) "1.5x" else "${preset.toInt()}x",
                                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    }
                                }
                            }

                            val bannerText = when (focusState?.status) {
                                FocusVisualStatus.FOCUSING -> strings.focusingLabel
                                FocusVisualStatus.LOCKED -> strings.focusLockedLabel
                                FocusVisualStatus.FAILED -> strings.focusFailedHint
                                null -> strings.nidBarcodeAutoHint
                            }
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (focusState?.status == FocusVisualStatus.LOCKED) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    uiState.barcodeScanError?.let { err ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onClearBarcodeError) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    FilledTonalButton(
                        onClick = {
                            barcodePhotoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !uiState.isScanningBarcodeImage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("nid_pick_barcode_image_button"),
                        contentPadding = PaddingValues(vertical = 14.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.pickBarcodeImage)
                    }
                }
            } else {
                // Optional Card OCR Mode (Bengali + English text extraction)
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (uiState.bengaliPackInstalled) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (uiState.bengaliPackInstalled) Icons.Default.CheckCircle else Icons.Default.Translate,
                                contentDescription = null,
                                tint = if (uiState.bengaliPackInstalled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.secondary
                                }
                            )
                            Text(
                                text = if (uiState.bengaliPackInstalled) strings.bengaliPackReady else strings.bengaliPackMissing,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (!uiState.bengaliPackInstalled) {
                            if (uiState.isDownloadingPack) {
                                LinearProgressIndicator(
                                    progress = { uiState.packDownloadProgress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "${strings.downloadingPack} ${(uiState.packDownloadProgress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = onDownloadBengaliPack,
                                    modifier = Modifier.testTag("nid_download_bengali_pack")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(strings.downloadBengaliPack)
                                }
                            }
                            uiState.packError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                // Step A: Camera Capture or Gallery Picker (when no image is loaded)
                if (uiState.sourceBitmap == null) {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = Color.Black),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.28f)
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (hasCameraPermission && isScreenActive) {
                                NidCameraCaptureView(
                                    modifier = Modifier.fillMaxSize(),
                                    torchEnabled = torchEnabled,
                                    autoScanEnabled = uiState.autoScanEnabled,
                                    isScreenActive = isScreenActive,
                                    onCaptureReady = { captureAction = it },
                                    onControlReady = { cameraControl = it },
                                    onZoomRatioChanged = { zoomRatio = it },
                                    onFocusStateChanged = { focusState = it },
                                    onAutoDetectHighlight = { autoDetectHighlight = it },
                                    onImageCaptured = { capture ->
                                        autoDetectHighlight = false
                                        onCaptureResult(capture)
                                    },
                                    onCaptureError = {
                                        autoDetectHighlight = false
                                        onShowMessage(it)
                                    }
                                )
                                // ID-1 CR80 Card Alignment Frame
                                val frameColor = if (autoDetectHighlight) Color(0xFF2EE5A8) else MaterialTheme.colorScheme.primary
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val cardW = size.width * 0.88f
                                    val cardH = cardW / 1.56f
                                    val left = (size.width - cardW) / 2f
                                    val top = (size.height - cardH) / 2f
                                    drawRoundRect(
                                        color = frameColor,
                                        topLeft = Offset(left, top),
                                        size = Size(cardW, cardH),
                                        cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                                        style = Stroke(width = if (autoDetectHighlight) 4.5.dp.toPx() else 3.dp.toPx())
                                    )
                                }

                                // Animated Tap-to-Focus Ring
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = focusState != null,
                                    enter = fadeIn(tween(110)),
                                    exit = fadeOut(tween(240))
                                ) {
                                    val state = focusState
                                    if (state != null) {
                                        val ringColor = when (state.status) {
                                            FocusVisualStatus.FOCUSING -> Color(0xFFFFD54F)
                                            FocusVisualStatus.LOCKED -> Color(0xFF2EE5A8)
                                            FocusVisualStatus.FAILED -> Color(0xFFFF6B6B)
                                        }
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            drawCircle(
                                                color = ringColor,
                                                radius = 28.dp.toPx(),
                                                center = state.offset,
                                                style = Stroke(width = 2.6.dp.toPx())
                                            )
                                            drawCircle(
                                                color = ringColor.copy(alpha = 0.7f),
                                                radius = 3.dp.toPx(),
                                                center = state.offset
                                            )
                                        }
                                    }
                                }

                                // Top Auto-Scan toggle + Focus + Torch (cleanly tucked at top edges)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.TopCenter)
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilterChip(
                                        selected = uiState.autoScanEnabled,
                                        onClick = onToggleAutoScan,
                                        label = { Text(strings.nidAutoScanToggle) }
                                    )

                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.6f)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { cameraControl.focusCenter() },
                                                enabled = cameraControl.isReady,
                                                modifier = Modifier.testTag("nid_refocus_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.CenterFocusStrong,
                                                    contentDescription = strings.refocusButton,
                                                    tint = Color.White
                                                )
                                            }
                                            IconButton(
                                                onClick = { torchEnabled = !torchEnabled },
                                                modifier = Modifier.testTag("nid_torch_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                                    contentDescription = strings.torchOn,
                                                    tint = if (torchEnabled) MaterialTheme.colorScheme.primary else Color.White
                                                )
                                            }
                                        }
                                    }
                                }
                            } else if (!hasCameraPermission) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(20.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = strings.cameraPermissionTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                                    ) {
                                        Text(strings.grantCameraPermission)
                                    }
                                }
                            }
                        }
                    }

                    // Zoom pills & focus hint placed BELOW the camera preview card so they NEVER block the card barcode!
                    if (hasCameraPermission) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    listOf(1.0f, 1.5f, 2.0f).forEach { preset ->
                                        val isActive = abs(zoomRatio - preset) < 0.2f
                                        TextButton(
                                            onClick = { cameraControl.setZoomRatio(preset) },
                                            modifier = Modifier.size(width = 52.dp, height = 48.dp)
                                        ) {
                                            Text(
                                                text = if (preset == 1.5f) "1.5x" else "${preset.toInt()}x",
                                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    }
                                }
                            }

                            val bannerText = when {
                                autoDetectHighlight -> strings.nidAutoScanDetected
                                focusState?.status == FocusVisualStatus.FOCUSING -> strings.focusingLabel
                                focusState?.status == FocusVisualStatus.LOCKED -> strings.focusLockedLabel
                                focusState?.status == FocusVisualStatus.FAILED -> strings.focusFailedHint
                                else -> strings.tapToFocusNidHint
                            }
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (autoDetectHighlight || focusState?.status == FocusVisualStatus.LOCKED) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                if (hasCameraPermission) {
                                    val action = captureAction
                                    if (action != null) {
                                        action()
                                    } else {
                                        onShowMessage(strings.cameraInitializing)
                                    }
                                } else {
                                    permissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("nid_capture_button"),
                            contentPadding = PaddingValues(vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.captureNidPhoto)
                        }

                        FilledTonalButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("nid_pick_image_button"),
                            contentPadding = PaddingValues(vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.uploadNidImage)
                        }
                    }
                }
            }

            // Step B: Interactive Perspective Cropper (only shown in Card OCR mode when a photo is captured)
            if (!uiState.barcodeOnlyMode && uiState.sourceBitmap != null) {
                // Step B: Interactive Perspective Cropper, Rotation & Enhancement
                Text(
                    text = strings.cropAndEnhanceTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = strings.cropInstructions,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                PerspectiveCropCard(
                    bitmap = uiState.sourceBitmap,
                    quad = uiState.cropQuad,
                    onQuadChange = onUpdateCropQuad
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onRotate90,
                        modifier = Modifier.testTag("nid_rotate_button")
                    ) {
                        Icon(Icons.Default.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.rotate90)
                    }

                    FilterChip(
                        selected = uiState.enhanceEnabled,
                        onClick = onToggleEnhance,
                        leadingIcon = {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(strings.enhanceContrast) }
                    )

                    OutlinedButton(onClick = onResetCrop) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.resetCrop)
                    }

                    OutlinedButton(
                        onClick = {
                            onUpdateCropQuad(
                                ImagePerspectiveProcessor.CropQuad(
                                    topLeft = PointF(0f, 0f),
                                    topRight = PointF(1f, 0f),
                                    bottomRight = PointF(1f, 1f),
                                    bottomLeft = PointF(0f, 1f)
                                )
                            )
                        },
                        modifier = Modifier.testTag("nid_full_crop_button")
                    ) {
                        Text("Full Card")
                    }
                }

                Button(
                    onClick = onRunExtraction,
                    enabled = !uiState.isProcessing,
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nid_run_ocr_button")
                ) {
                    if (uiState.isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(strings.scanningNidProgress)
                    } else {
                        Icon(Icons.Default.Badge, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(strings.runOcrScan, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Step C: Extracted Editable NID Fields
            uiState.nidData?.let { nid ->
                if (nid.rawBarcodeText.isNotBlank()) {
                    val sanitizedPayload = remember(nid.rawBarcodeText) {
                        BangladeshNidParser.sanitizeReadableBarcode(nid.rawBarcodeText)
                    }
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "${strings.nidBarcodeDetected} (${nid.barcodeFormat})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text(
                                text = strings.rawBarcodeContentLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.78f)
                            )
                            Text(
                                text = if (showFullRawBarcode) nid.rawBarcodeText else sanitizedPayload,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                            )
                            if (sanitizedPayload != nid.rawBarcodeText) {
                                TextButton(
                                    onClick = { showFullRawBarcode = !showFullRawBarcode },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(if (showFullRawBarcode) strings.hideRawBarcode else strings.showRawBarcode)
                                }
                            }
                        }
                    }
                }

                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.nidFieldsTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = strings.nidEditHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        NidEditableField(
                            label = strings.fieldNameEn,
                            value = nid.nameEnglish,
                            notRecognizedHint = strings.fieldNotRecognized,
                            onValueChange = { v -> onUpdateNidField { it.copy(nameEnglish = v) } },
                            tag = "nid_field_name_en"
                        )
                        NidEditableField(
                            label = strings.fieldNameBn,
                            value = nid.nameBangla,
                            notRecognizedHint = strings.fieldNotRecognized,
                            isBengali = true,
                            onValueChange = { v -> onUpdateNidField { it.copy(nameBangla = v) } },
                            tag = "nid_field_name_bn"
                        )
                        NidEditableField(
                            label = strings.fieldNidNumber,
                            value = nid.nidNumber,
                            notRecognizedHint = strings.fieldNotRecognized,
                            isMono = true,
                            onValueChange = { v -> onUpdateNidField { it.copy(nidNumber = v) } },
                            tag = "nid_field_nid_number"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            NidEditableField(
                                label = strings.fieldDob,
                                value = nid.dateOfBirth,
                                notRecognizedHint = strings.fieldNotRecognized,
                                onValueChange = { v -> onUpdateNidField { it.copy(dateOfBirth = v) } },
                                modifier = Modifier.weight(1.3f),
                                tag = "nid_field_dob"
                            )
                            NidEditableField(
                                label = strings.fieldBloodGroup,
                                value = nid.bloodGroup,
                                notRecognizedHint = strings.fieldNotRecognized,
                                onValueChange = { v -> onUpdateNidField { it.copy(bloodGroup = v) } },
                                modifier = Modifier.weight(0.9f),
                                tag = "nid_field_blood"
                            )
                        }
                        NidEditableField(
                            label = strings.fieldFather,
                            value = nid.fatherName,
                            notRecognizedHint = strings.fieldNotRecognized,
                            isBengali = true,
                            onValueChange = { v -> onUpdateNidField { it.copy(fatherName = v) } },
                            tag = "nid_field_father"
                        )
                        NidEditableField(
                            label = strings.fieldMother,
                            value = nid.motherName,
                            notRecognizedHint = strings.fieldNotRecognized,
                            isBengali = true,
                            onValueChange = { v -> onUpdateNidField { it.copy(motherName = v) } },
                            tag = "nid_field_mother"
                        )
                        NidEditableField(
                            label = strings.fieldAddress,
                            value = nid.address,
                            notRecognizedHint = strings.fieldNotRecognized,
                            isBengali = true,
                            singleLine = false,
                            onValueChange = { v -> onUpdateNidField { it.copy(address = v) } },
                            tag = "nid_field_address"
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = { showSaveConsentDialog = true },
                                enabled = !uiState.nidSavedNotice,
                                modifier = Modifier.testTag("nid_save_encrypted_button")
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (uiState.nidSavedNotice) strings.savedToHistory else strings.saveNidEncrypted)
                            }

                            FilledTonalButton(
                                onClick = {
                                    SmartActionHandler.copyToClipboard(
                                        context,
                                        "Bangladesh NID Info",
                                        nid.toSummaryString()
                                    )
                                    onShowMessage(strings.copiedToClipboard)
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.copyAllNid)
                            }

                            OutlinedButton(
                                onClick = {
                                    SmartActionHandler.shareText(
                                        context,
                                        "NID Card Summary",
                                        nid.toSummaryString()
                                    )
                                }
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.share)
                            }

                            OutlinedButton(
                                onClick = onClearSession,
                                modifier = Modifier.testTag("nid_scan_another_button")
                            ) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.nidScanAnother)
                            }
                        }
                    }
                }
            }

            // Privacy & Disclaimer Footers
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.nidPrivacyBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.nidDisclaimer,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showSaveConsentDialog) {
        AlertDialog(
            onDismissRequest = { showSaveConsentDialog = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(strings.nidConsentTitle) },
            text = { Text(strings.nidConsentBody) },
            confirmButton = {
                Button(
                    onClick = {
                        showSaveConsentDialog = false
                        onSaveEncrypted()
                    }
                ) {
                    Text(strings.saveEncryptedConfirm)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveConsentDialog = false }) {
                    Text(strings.discard)
                }
            }
        )
    }
}

@Composable
private fun PerspectiveCropCard(
    bitmap: android.graphics.Bitmap,
    quad: ImagePerspectiveProcessor.CropQuad,
    onQuadChange: (ImagePerspectiveProcessor.CropQuad) -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    var activeHandle by remember { mutableIntStateOf(-1) }
    val aspect = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.6f, 2.0f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(MaterialTheme.shapes.large)
            .background(Color.Black)
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Captured NID card",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(quad) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val handles = listOf(
                                Offset(quad.topLeft.x * w, quad.topLeft.y * h),
                                Offset(quad.topRight.x * w, quad.topRight.y * h),
                                Offset(quad.bottomRight.x * w, quad.bottomRight.y * h),
                                Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)
                            )
                            val nearest = handles.withIndex().minByOrNull { (_, pt) ->
                                hypot(pt.x - offset.x, pt.y - offset.y)
                            }
                            activeHandle = if (nearest != null && hypot(nearest.value.x - offset.x, nearest.value.y - offset.y) < 96f) {
                                nearest.index
                            } else {
                                -1
                            }
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                        onDrag = { change, dragAmount ->
                            if (activeHandle != -1) {
                                change.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val dx = dragAmount.x / w
                                val dy = dragAmount.y / h
                                val next = when (activeHandle) {
                                    0 -> quad.copy(
                                        topLeft = PointF(
                                            (quad.topLeft.x + dx).coerceIn(0f, 0.85f),
                                            (quad.topLeft.y + dy).coerceIn(0f, 0.85f)
                                        )
                                    )
                                    1 -> quad.copy(
                                        topRight = PointF(
                                            (quad.topRight.x + dx).coerceIn(0.15f, 1f),
                                            (quad.topRight.y + dy).coerceIn(0f, 0.85f)
                                        )
                                    )
                                    2 -> quad.copy(
                                        bottomRight = PointF(
                                            (quad.bottomRight.x + dx).coerceIn(0.15f, 1f),
                                            (quad.bottomRight.y + dy).coerceIn(0.15f, 1f)
                                        )
                                    )
                                    3 -> quad.copy(
                                        bottomLeft = PointF(
                                            (quad.bottomLeft.x + dx).coerceIn(0f, 0.85f),
                                            (quad.bottomLeft.y + dy).coerceIn(0.15f, 1f)
                                        )
                                    )
                                    else -> quad
                                }
                                onQuadChange(next)
                            }
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val tl = Offset(quad.topLeft.x * w, quad.topLeft.y * h)
            val tr = Offset(quad.topRight.x * w, quad.topRight.y * h)
            val br = Offset(quad.bottomRight.x * w, quad.bottomRight.y * h)
            val bl = Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)

            val path = Path().apply {
                moveTo(tl.x, tl.y)
                lineTo(tr.x, tr.y)
                lineTo(br.x, br.y)
                lineTo(bl.x, bl.y)
                close()
            }
            drawPath(path, color = primary.copy(alpha = 0.14f))
            drawPath(path, color = primary, style = Stroke(width = 2.5.dp.toPx()))

            listOf(tl, tr, br, bl).forEach { pt ->
                drawCircle(color = Color.White, radius = 11.dp.toPx(), center = pt)
                drawCircle(color = primary, radius = 7.dp.toPx(), center = pt)
            }
        }
    }
}

@Composable
private fun NidEditableField(
    label: String,
    value: String,
    notRecognizedHint: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isBengali: Boolean = false,
    isMono: Boolean = false,
    singleLine: Boolean = true,
    tag: String = ""
) {
    val textStyle = when {
        isMono -> MaterialTheme.typography.bodyLarge.copy(fontFamily = JetBrainsMonoFontFamily)
        isBengali -> MaterialTheme.typography.bodyLarge.copy(fontFamily = NotoSansBengaliFontFamily)
        else -> MaterialTheme.typography.bodyLarge
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        textStyle = textStyle,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        supportingText = if (value.isBlank()) {
            {
                Text(
                    text = notRecognizedHint,
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        } else null,
        modifier = modifier
            .fillMaxWidth()
            .then(if (tag.isNotBlank()) Modifier.testTag(tag) else Modifier)
    )
}
