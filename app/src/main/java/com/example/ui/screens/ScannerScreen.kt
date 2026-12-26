package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.model.ScannedCodeResult
import com.example.localization.LocalAppStrings
import com.example.scanner.barcode.ScanMode
import com.example.ui.ScannerUiState
import com.example.ui.components.CameraBarcodeScannerView
import com.example.ui.components.CameraControlHandle
import com.example.ui.components.FocusVisualState
import com.example.ui.components.FocusVisualStatus
import com.example.util.SmartActionHandler
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

@Composable
fun ScannerScreen(
    uiState: ScannerUiState,
    autoZoomEnabled: Boolean,
    isScreenActive: Boolean = true,
    onModeChange: (ScanMode) -> Unit,
    onBarcodeDetected: (ScannedCodeResult) -> Unit,
    onGalleryImagePicked: (Uri) -> Unit,
    onShowMessage: (String) -> Unit = {}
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

    // Re-check camera permission when returning from system Settings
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
    var useFrontCamera by remember { mutableStateOf(false) }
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

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onGalleryImagePicked(uri)
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "laser_anim")
    val laserFraction by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser"
    )

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPermission) {
            CameraBarcodeScannerView(
                modifier = Modifier.fillMaxSize(),
                scanMode = uiState.scanMode,
                useFrontCamera = useFrontCamera,
                torchEnabled = torchEnabled,
                autoZoomEnabled = autoZoomEnabled,
                isAnalysisPaused = uiState.activeResult != null || uiState.multiDetectedCodes.isNotEmpty(),
                isScreenActive = isScreenActive,
                usePerformanceMode = false,
                onResultDetected = onBarcodeDetected,
                onZoomRatioChanged = { zoomRatio = it },
                onFocusStateChanged = { focusState = it },
                onControlReady = { cameraControl = it },
                onCameraError = onShowMessage
            )

            val primaryColor = MaterialTheme.colorScheme.primary
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            ) {
                drawRect(Color.Black.copy(alpha = 0.45f))
                val boxWidth = if (uiState.scanMode == ScanMode.BARCODE_ONLY) {
                    size.width * 0.88f
                } else {
                    size.width * 0.74f
                }
                val boxHeight = if (uiState.scanMode == ScanMode.BARCODE_ONLY) {
                    boxWidth * 0.50f
                } else {
                    boxWidth
                }
                val left = (size.width - boxWidth) / 2f
                val top = (size.height - boxHeight) / 2f - 28.dp.toPx()

                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = Size(boxWidth, boxHeight),
                    cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                    blendMode = BlendMode.Clear
                )

                val right = left + boxWidth
                val bottom = top + boxHeight
                val cornerLen = 30.dp.toPx()
                val stroke = 4.dp.toPx()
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

                val laserY = top + 16.dp.toPx() + (boxHeight - 32.dp.toPx()) * laserFraction
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, primaryColor, Color.Transparent),
                        startX = left,
                        endX = right
                    ),
                    start = Offset(left + 12f, laserY),
                    end = Offset(right - 12f, laserY),
                    strokeWidth = 3.dp.toPx()
                )
            }

            // Animated Tap-to-Focus Ring with real AF lock color feedback
            AnimatedVisibility(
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
                    val radiusDp = when (state.status) {
                        FocusVisualStatus.FOCUSING -> 34.dp
                        FocusVisualStatus.LOCKED -> 26.dp
                        FocusVisualStatus.FAILED -> 30.dp
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = ringColor,
                            radius = radiusDp.toPx(),
                            center = state.offset,
                            style = Stroke(width = 2.8.dp.toPx())
                        )
                        drawCircle(
                            color = ringColor.copy(alpha = 0.7f),
                            radius = 3.dp.toPx(),
                            center = state.offset
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = strings.cameraPermissionTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = strings.cameraPermissionRationale,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier.testTag("scanner_grant_camera_button")
                ) {
                    Text(strings.grantCameraPermission)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { SmartActionHandler.openAppSettings(context) }) {
                        Text(strings.openAppSettings, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    ) {
                        Text(strings.pickFromGallery, color = Color.White)
                    }
                }
            }
        }

        // Top Controls Overlay
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (!useFrontCamera) torchEnabled = !torchEnabled },
                            enabled = !useFrontCamera && hasCameraPermission,
                            modifier = Modifier.testTag("scanner_torch_button")
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = if (torchEnabled) strings.torchOn else strings.torchOff,
                                tint = if (torchEnabled) MaterialTheme.colorScheme.primary else Color.White
                            )
                        }
                        IconButton(
                            onClick = { cameraControl.focusCenter() },
                            enabled = hasCameraPermission && cameraControl.isReady,
                            modifier = Modifier.testTag("scanner_refocus_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CenterFocusStrong,
                                contentDescription = strings.refocusButton,
                                tint = Color.White
                            )
                        }
                        IconButton(
                            onClick = {
                                useFrontCamera = !useFrontCamera
                                if (useFrontCamera) torchEnabled = false
                            },
                            enabled = hasCameraPermission,
                            modifier = Modifier.testTag("scanner_switch_camera_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cameraswitch,
                                contentDescription = strings.switchCamera,
                                tint = Color.White
                            )
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f)
                ) {
                    IconButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.testTag("scanner_gallery_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = strings.pickFromGallery,
                            tint = Color.White
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            ScanMode.ALL to strings.modeAll,
                            ScanMode.QR_ONLY to strings.modeQr,
                            ScanMode.BARCODE_ONLY to strings.modeBarcode
                        ).forEach { (mode, label) ->
                            val selected = uiState.scanMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onModeChange(mode) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White,
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                border = null
                            )
                        }
                    }
                }
            }
        }

        // Bottom Controls: Quick Zoom Pills + Focus Status Hint
        if (hasCameraPermission) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 20.dp, start = 20.dp, end = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.62f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(1.0f, 1.5f, 2.0f, 3.0f).forEach { preset ->
                            val isActive = abs(zoomRatio - preset) < 0.2f
                            TextButton(
                                onClick = { cameraControl.setZoomRatio(preset) },
                                modifier = Modifier.size(width = 52.dp, height = 48.dp)
                            ) {
                                Text(
                                    text = if (preset == 1.0f || preset == 2.0f || preset == 3.0f) {
                                        "${preset.toInt()}x"
                                    } else {
                                        String.format(Locale.US, "%.1fx", preset)
                                    },
                                    color = if (isActive) MaterialTheme.colorScheme.primary else Color.White,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }

                val hintText = when (focusState?.status) {
                    FocusVisualStatus.FOCUSING -> strings.focusingLabel
                    FocusVisualStatus.LOCKED -> strings.focusLockedLabel
                    FocusVisualStatus.FAILED -> strings.focusFailedHint
                    null -> strings.tapToFocusHint
                }
                val hintBg = when (focusState?.status) {
                    FocusVisualStatus.LOCKED -> Color(0xFF0A4733).copy(alpha = 0.90f)
                    FocusVisualStatus.FAILED -> Color(0xFF6B2020).copy(alpha = 0.90f)
                    else -> Color.Black.copy(alpha = 0.64f)
                }
                Surface(
                    shape = CircleShape,
                    color = hintBg
                ) {
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}
