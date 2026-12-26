package com.example.scanner.barcode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.ScannedCodeResult
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.ZoomSuggestionOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ScanMode {
    ALL,
    QR_ONLY,
    BARCODE_ONLY,
    NID_BARCODE
}

data class DetectedBarcodeInfo(
    val result: ScannedCodeResult,
    val boundingBox: Rect?
)

class UniversalBarcodeScanner {

    fun createClient(
        mode: ScanMode,
        maxZoomRatio: Float = 2.0f,
        onZoomSuggested: ((Float) -> Boolean)? = null
    ): BarcodeScanner {
        val builder = when (mode) {
            ScanMode.QR_ONLY -> BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            ScanMode.NID_BARCODE -> BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_PDF417,
                    Barcode.FORMAT_QR_CODE,
                    Barcode.FORMAT_DATA_MATRIX,
                    Barcode.FORMAT_AZTEC,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_CODE_39
                )
            ScanMode.BARCODE_ONLY -> BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_CODE_39,
                    Barcode.FORMAT_CODE_93,
                    Barcode.FORMAT_ITF,
                    Barcode.FORMAT_CODABAR,
                    Barcode.FORMAT_PDF417,
                    Barcode.FORMAT_DATA_MATRIX,
                    Barcode.FORMAT_AZTEC
                )
            ScanMode.ALL -> BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        }

        if (onZoomSuggested != null) {
            val zoomOptions = ZoomSuggestionOptions.Builder { suggestedRatio ->
                onZoomSuggested(suggestedRatio)
            }
                .setMaxSupportedZoomRatio(maxZoomRatio.coerceIn(1f, 3.0f))
                .build()
            builder.setZoomSuggestionOptions(zoomOptions)
        }

        return BarcodeScanning.getClient(builder.build())
    }

    suspend fun scanImageUri(
        context: Context,
        uri: Uri,
        mode: ScanMode = ScanMode.ALL,
        tryCardStrips: Boolean = true
    ): List<DetectedBarcodeInfo> =
        withContext(Dispatchers.IO) {
            val bitmap = decodeOrientedBitmap(context, uri, maxDim = 3000)
                ?: return@withContext emptyList()
            try {
                val primaryHits = scanBitmapWithFallback(bitmap, mode, tryCardStrips = tryCardStrips)
                if (primaryHits.isNotEmpty()) return@withContext primaryHits

                // Last-resort full native sensor resolution strip pass via BitmapRegionDecoder
                // so even 12MP–50MP photos keep razor-sharp PDF417 bars without OOM!
                if (tryCardStrips) {
                    return@withContext scanUriFullResBarcodeBands(context, uri, bitmap, mode)
                }
                emptyList()
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

    /**
     * Multi-engine (ML Kit + ZXing PDF417Reader/MultiFormatReader) barcode decoder with
     * automatic barcode-band detection, Retinex shadow removal, unsharp-mask sharpening,
     * small-angle deskew, quiet-zone white borders, and rotated retries.
     */
    suspend fun scanBitmapWithFallback(
        bitmap: Bitmap,
        mode: ScanMode = ScanMode.ALL,
        tryCardStrips: Boolean = false
    ): List<DetectedBarcodeInfo> {
        val scanner = createClient(mode)
        return try {
            // Stage 1: Raw full image (ML Kit then ZXing)
            decodeBothEngines(scanner, bitmap, mode, includeInverted = false).let {
                if (it.isNotEmpty()) return it
            }

            // Stage 2: High-contrast + unsharp mask (fast fix for soft/laminated photos)
            val sharpContrast = withRestoredBitmap(bitmap, contrast = 1.65f, brightness = 6f, sharpen = true)
            try {
                decodeBothEngines(scanner, sharpContrast, mode).let { if (it.isNotEmpty()) return it }
            } finally {
                recycleIfDistinct(sharpContrast, bitmap)
            }

            // Stage 3: Auto-detected dense barcode bands (pinpoints PDF417 inside full card photos!)
            if (tryCardStrips && bitmap.height >= 160) {
                val bands = BarcodeImageEnhancer.detectBarcodeBands(bitmap, maxBands = 3)
                for (band in bands) {
                    val hit = scanStripExhaustive(scanner, bitmap, band, mode, includeDeskew = true)
                    if (hit.isNotEmpty()) return hit
                }
            }

            // Stage 4: Illumination-normalized full image (removes diagonal shadows/glare)
            val normalized = BarcodeImageEnhancer.createIlluminationNormalizedBitmap(bitmap, contrastBoost = 1.5f)
            try {
                decodeBothEngines(scanner, normalized, mode).let { if (it.isNotEmpty()) return it }

                val normSharp = BarcodeImageEnhancer.createUnsharpMaskBitmap(normalized, amount = 1.55f)
                try {
                    decodeBothEngines(scanner, normSharp, mode).let { if (it.isNotEmpty()) return it }
                } finally {
                    recycleIfDistinct(normSharp, normalized)
                }
            } finally {
                recycleIfDistinct(normalized, bitmap)
            }

            // Stage 5: Overlapping horizontal strips (covers any PDF417/1D position even if peak detector missed)
            if (tryCardStrips && bitmap.height >= 200) {
                val h = bitmap.height
                val w = bitmap.width
                val fixedRegions = listOf(
                    Rect(0, (h * 0.42f).toInt(), w, (h * 0.78f).toInt()),
                    Rect(0, (h * 0.50f).toInt(), w, (h * 0.99f).toInt()),
                    Rect(0, (h * 0.24f).toInt(), w, (h * 0.66f).toInt()),
                    Rect(0, 0, w, (h * 0.46f).toInt())
                )
                for (rect in fixedRegions) {
                    val hit = scanStripExhaustive(scanner, bitmap, rect, mode, includeDeskew = true)
                    if (hit.isNotEmpty()) return hit
                }
            }

            // Stage 6: Adaptive threshold (gentle t=7 for ink bleed, balanced t=13), crisp global, inverted, zoom
            for (t in listOf(7, 13)) {
                val adaptive = BarcodeImageEnhancer.createAdaptiveThresholdBitmap(bitmap, tPercent = t)
                try {
                    decodeBothEngines(scanner, adaptive, mode).let { if (it.isNotEmpty()) return it }
                } finally {
                    recycleIfDistinct(adaptive, bitmap)
                }
            }

            val crisp = BarcodeImageEnhancer.createCrispThresholdBitmap(bitmap)
            try {
                decodeBothEngines(scanner, crisp, mode).let { if (it.isNotEmpty()) return it }
            } finally {
                recycleIfDistinct(crisp, bitmap)
            }

            val inverted = BarcodeImageEnhancer.createInvertedBitmap(bitmap)
            try {
                decodeBothEngines(scanner, inverted, mode, includeInverted = true).let {
                    if (it.isNotEmpty()) return it
                }
            } finally {
                recycleIfDistinct(inverted, bitmap)
            }

            if (bitmap.width >= 500 && bitmap.height >= 500) {
                val centerZoom = BarcodeImageEnhancer.createCenterZoomBitmap(bitmap, fraction = 0.62f)
                try {
                    decodeBothEngines(scanner, centerZoom, mode).let { if (it.isNotEmpty()) return it }
                } finally {
                    recycleIfDistinct(centerZoom, bitmap)
                }
            }

            // Stage 7: Rotated retries (90°, 180°, 270°) with band detection
            for (angle in listOf(90f, 180f, 270f)) {
                val rotated = BarcodeImageEnhancer.rotateBitmap(bitmap, angle)
                try {
                    decodeBothEngines(scanner, rotated, mode).let { if (it.isNotEmpty()) return it }
                    if (tryCardStrips) {
                        val bands = BarcodeImageEnhancer.detectBarcodeBands(rotated, maxBands = 2)
                        for (band in bands) {
                            val hit = scanStripExhaustive(scanner, rotated, band, mode, includeDeskew = true)
                            if (hit.isNotEmpty()) return hit
                        }
                    }
                } finally {
                    recycleIfDistinct(rotated, bitmap)
                }
            }

            emptyList()
        } finally {
            scanner.close()
        }
    }

    /**
     * Ultra-fast, non-blocking single-pass-per-frame helper for live CameraX ImageAnalysis.
     * Cycles lightweight enhancement strategies across consecutive frames instead of stalling the
     * analyzer thread with 9 blocking calls in one frame.
     */
    fun decodeLiveBarcodeFrameStepSync(
        frameBitmap: Bitmap,
        scanner: BarcodeScanner,
        mode: ScanMode,
        passIndex: Int
    ): List<DetectedBarcodeInfo> {
        val w = frameBitmap.width
        val h = frameBitmap.height
        if (w < 120 || h < 120) return emptyList()

        val isNid = mode == ScanMode.NID_BARCODE
        val rect = when (passIndex % 5) {
            0 -> Rect(0, (h * (if (isNid) 0.28f else 0.22f)).toInt(), w, (h * (if (isNid) 0.74f else 0.78f)).toInt())
            1 -> Rect(0, (h * (if (isNid) 0.42f else 0.30f)).toInt(), w, (h * (if (isNid) 0.88f else 0.70f)).toInt())
            2 -> Rect(0, (h * 0.26f).toInt(), w, (h * 0.76f).toInt())
            3 -> Rect(0, (h * 0.48f).toInt(), w, (h * 0.96f).toInt())
            else -> Rect((w * 0.04f).toInt(), (h * 0.24f).toInt(), (w * 0.96f).toInt(), (h * 0.76f).toInt())
        }

        val safeTop = rect.top.coerceIn(0, h - 1)
        val safeLeft = rect.left.coerceIn(0, w - 1)
        val cropW = (rect.right - safeLeft).coerceIn(1, w - safeLeft)
        val cropH = (rect.bottom - safeTop).coerceIn(1, h - safeTop)
        val rawStrip = Bitmap.createBitmap(frameBitmap, safeLeft, safeTop, cropW, cropH)

        // Cap width at 1360px for live speed while upscaling tiny crops
        val scaled = if (rawStrip.width < 1100) {
            val scale = (1320f / rawStrip.width.coerceAtLeast(1)).coerceIn(1.2f, 1.85f)
            Bitmap.createScaledBitmap(
                rawStrip,
                (rawStrip.width * scale).toInt().coerceAtLeast(1),
                (rawStrip.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else if (rawStrip.width > 1480) {
            val scale = 1360f / rawStrip.width
            Bitmap.createScaledBitmap(
                rawStrip,
                1360,
                (rawStrip.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            rawStrip
        }
        val padded = BarcodeImageEnhancer.addQuietZonePadding(scaled, padXFraction = 0.04f, padYFraction = 0.10f)

        try {
            return when (passIndex % 5) {
                0 -> {
                    // Clean quiet-zone ROI -> ML Kit fast
                    processImageBlocking(scanner, padded, timeoutMs = 420L)
                        .ifEmpty { ZxingFallbackDecoder.decodeBitmap(padded, mode) }
                }
                1 -> {
                    // Illumination-normalized (kills diagonal shadows/glare!) -> ZXing + ML Kit
                    val norm = BarcodeImageEnhancer.createIlluminationNormalizedBitmap(padded, contrastBoost = 1.5f)
                    try {
                        ZxingFallbackDecoder.decodeBitmap(norm, mode)
                            .ifEmpty { processImageBlocking(scanner, norm, timeoutMs = 420L) }
                    } finally {
                        recycleIfDistinct(norm, padded)
                    }
                }
                2 -> {
                    // High-contrast + unsharp mask (pops open soft/ink-bled bars!) -> ML Kit + ZXing
                    val sharp = withRestoredBitmap(padded, contrast = 1.6f, brightness = 6f, sharpen = true)
                    try {
                        processImageBlocking(scanner, sharp, timeoutMs = 420L)
                            .ifEmpty { ZxingFallbackDecoder.decodeBitmap(sharp, mode) }
                    } finally {
                        recycleIfDistinct(sharp, padded)
                    }
                }
                3 -> {
                    // Gentle adaptive threshold (t=7 preserves narrow white spaces on laminated NID)
                    val adaptive = BarcodeImageEnhancer.createAdaptiveThresholdBitmap(padded, tPercent = 7)
                    try {
                        processImageBlocking(scanner, adaptive, timeoutMs = 420L)
                            .ifEmpty { ZxingFallbackDecoder.decodeBitmap(adaptive, mode) }
                    } finally {
                        recycleIfDistinct(adaptive, padded)
                    }
                }
                else -> {
                    // Subtle deskew (-2° or +2° alternating) on normalized strip -> ZXing PDF417Reader
                    val angle = if ((passIndex / 5) % 2 == 0) -2.0f else 2.0f
                    val norm = BarcodeImageEnhancer.createIlluminationNormalizedBitmap(padded, contrastBoost = 1.5f)
                    val deskewed = BarcodeImageEnhancer.createDeskewedBitmap(norm, angle)
                    try {
                        ZxingFallbackDecoder.decodeBitmap(deskewed, mode)
                            .ifEmpty { processImageBlocking(scanner, deskewed, timeoutMs = 420L) }
                    } finally {
                        recycleIfDistinct(deskewed, norm)
                        recycleIfDistinct(norm, padded)
                    }
                }
            }
        } finally {
            recycleIfDistinct(padded, scaled)
            recycleIfDistinct(scaled, rawStrip)
            if (!rawStrip.isRecycled) rawStrip.recycle()
        }
    }

    private suspend fun scanUriFullResBarcodeBands(
        context: Context,
        uri: Uri,
        orientedPreview: Bitmap,
        mode: ScanMode
    ): List<DetectedBarcodeInfo> {
        val rotation = readExifRotationDegrees(context, uri)
        val rawBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, rawBounds)
        } ?: return emptyList()

        val rawW = rawBounds.outWidth
        val rawH = rawBounds.outHeight
        if (rawW < 600 || rawH < 600) return emptyList()

        // Only worth full-res decoding if native image is meaningfully larger than the preview
        if (maxOf(rawW, rawH) <= maxOf(orientedPreview.width, orientedPreview.height) * 1.15f) {
            return emptyList()
        }

        val bands = BarcodeImageEnhancer.detectBarcodeBands(orientedPreview, maxBands = 2)
        if (bands.isEmpty()) return emptyList()

        val decoder = context.contentResolver.openInputStream(uri)?.use { stream ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(stream)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(stream, false)
            }
        } ?: return emptyList()

        val scanner = createClient(mode)
        return try {
            for (band in bands) {
                // Map normalized oriented band back to raw sensor coordinates
                val normTop = band.top.toFloat() / orientedPreview.height.coerceAtLeast(1)
                val normBottom = band.bottom.toFloat() / orientedPreview.height.coerceAtLeast(1)
                val rawRect = mapNormalizedBandToRawRect(normTop, normBottom, rawW, rawH, rotation)

                val regionW = rawRect.width().coerceAtLeast(1)
                val regionH = rawRect.height().coerceAtLeast(1)
                var sample = 1
                while (maxOf(regionW, regionH) / sample > 2600) sample *= 2

                val decoded = runCatching {
                    decoder.decodeRegion(
                        rawRect,
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                    )
                }.getOrNull() ?: continue

                val upright = if (rotation != 0f) {
                    BarcodeImageEnhancer.rotateBitmap(decoded, rotation).also {
                        recycleIfDistinct(decoded, it)
                    }
                } else {
                    decoded
                }
                try {
                    val fullBandRect = Rect(0, 0, upright.width, upright.height)
                    val hit = scanStripExhaustive(scanner, upright, fullBandRect, mode, includeDeskew = true)
                    if (hit.isNotEmpty()) return hit
                } finally {
                    if (!upright.isRecycled) upright.recycle()
                }
            }
            emptyList()
        } finally {
            runCatching { decoder.recycle() }
            scanner.close()
        }
    }

    private suspend fun scanStripExhaustive(
        scanner: BarcodeScanner,
        source: Bitmap,
        rect: Rect,
        mode: ScanMode,
        includeDeskew: Boolean
    ): List<DetectedBarcodeInfo> {
        val left = rect.left.coerceIn(0, source.width - 1)
        val top = rect.top.coerceIn(0, source.height - 1)
        val cropW = (rect.right - left).coerceIn(1, source.width - left)
        val cropH = (rect.bottom - top).coerceIn(1, source.height - top)
        if (cropW < 80 || cropH < 32) return emptyList()

        val rawStrip = Bitmap.createBitmap(source, left, top, cropW, cropH)
        val scaled = if (rawStrip.width < 1900) {
            val factor = (2100f / rawStrip.width.coerceAtLeast(1)).coerceIn(1.15f, 2.5f)
            Bitmap.createScaledBitmap(
                rawStrip,
                (rawStrip.width * factor).toInt().coerceAtLeast(1),
                (rawStrip.height * factor).toInt().coerceAtLeast(1),
                true
            )
        } else if (rawStrip.width > 2450) {
            val factor = 2250f / rawStrip.width
            Bitmap.createScaledBitmap(
                rawStrip,
                2250,
                (rawStrip.height * factor).toInt().coerceAtLeast(1),
                true
            )
        } else {
            rawStrip
        }
        val padded = BarcodeImageEnhancer.addQuietZonePadding(scaled)

        try {
            // 1) Clean quiet-zone padded strip (ML Kit + ZXing)
            decodeBothEngines(scanner, padded, mode).let { if (it.isNotEmpty()) return it }

            // 2) Retinex illumination normalization (removes diagonal shadows/glare on laminated NID!)
            val norm = BarcodeImageEnhancer.createIlluminationNormalizedBitmap(padded, contrastBoost = 1.5f)
            try {
                decodeBothEngines(scanner, norm, mode).let { if (it.isNotEmpty()) return it }

                // 3) Sharpened normalized strip (pops open thin white gaps on soft/ink-bled PDF417!)
                val normSharp = BarcodeImageEnhancer.createUnsharpMaskBitmap(norm, amount = 1.75f)
                try {
                    decodeBothEngines(scanner, normSharp, mode).let { if (it.isNotEmpty()) return it }

                    // 4) Vertical stretch (helps low-row-height PDF417)
                    val stretched = BarcodeImageEnhancer.stretchVertically(normSharp, factor = 1.38f)
                    try {
                        decodeBothEngines(scanner, stretched, mode).let { if (it.isNotEmpty()) return it }
                    } finally {
                        recycleIfDistinct(stretched, normSharp)
                    }

                    // 5) Small-angle deskew retries on normalized+sharpened strip (±1.5°, ±3°, ±5°)
                    if (includeDeskew) {
                        for (angle in listOf(-1.5f, 1.5f, -3.0f, 3.0f, -5.0f, 5.0f)) {
                            val deskewed = BarcodeImageEnhancer.createDeskewedBitmap(normSharp, angle)
                            try {
                                decodeBothEngines(scanner, deskewed, mode).let { if (it.isNotEmpty()) return it }
                            } finally {
                                recycleIfDistinct(deskewed, normSharp)
                            }
                        }
                    }

                    // 6) Adaptive threshold tuned for ink bleed (t=6), balanced (t=12), and faint prints (t=19)
                    for (t in listOf(6, 12, 19)) {
                        val adaptive = BarcodeImageEnhancer.createAdaptiveThresholdBitmap(normSharp, tPercent = t)
                        try {
                            decodeBothEngines(scanner, adaptive, mode).let { if (it.isNotEmpty()) return it }
                            if (includeDeskew && t == 6) {
                                for (angle in listOf(-2.0f, 2.0f)) {
                                    val dAdapt = BarcodeImageEnhancer.createDeskewedBitmap(adaptive, angle)
                                    try {
                                        decodeBothEngines(scanner, dAdapt, mode).let { if (it.isNotEmpty()) return it }
                                    } finally {
                                        recycleIfDistinct(dAdapt, adaptive)
                                    }
                                }
                            }
                        } finally {
                            recycleIfDistinct(adaptive, normSharp)
                        }
                    }
                } finally {
                    recycleIfDistinct(normSharp, norm)
                }
            } finally {
                recycleIfDistinct(norm, padded)
            }

            // 7) Raw high-contrast grayscale + adaptive fallback
            val highContrast = BarcodeImageEnhancer.createHighContrastBitmap(padded, contrast = 1.75f, brightness = 8f)
            try {
                decodeBothEngines(scanner, highContrast, mode).let { if (it.isNotEmpty()) return it }
            } finally {
                recycleIfDistinct(highContrast, padded)
            }

            return emptyList()
        } finally {
            recycleIfDistinct(padded, scaled)
            recycleIfDistinct(scaled, rawStrip)
            recycleIfDistinct(rawStrip, source)
        }
    }

    private suspend fun decodeBothEngines(
        scanner: BarcodeScanner,
        bitmap: Bitmap,
        mode: ScanMode,
        includeInverted: Boolean = false
    ): List<DetectedBarcodeInfo> {
        val mlKitHits = runCatching { processImage(scanner, InputImage.fromBitmap(bitmap, 0)) }
            .getOrDefault(emptyList())
        if (mlKitHits.isNotEmpty()) return mlKitHits

        return runCatching { ZxingFallbackDecoder.decodeBitmap(bitmap, mode, includeInverted) }
            .getOrDefault(emptyList())
    }

    private fun withRestoredBitmap(
        src: Bitmap,
        contrast: Float,
        brightness: Float,
        sharpen: Boolean
    ): Bitmap {
        val contrasted = BarcodeImageEnhancer.createHighContrastBitmap(src, contrast, brightness)
        if (!sharpen) return contrasted
        return BarcodeImageEnhancer.createUnsharpMaskBitmap(contrasted, amount = 1.5f).also {
            recycleIfDistinct(contrasted, it)
        }
    }

    private fun processImageBlocking(
        scanner: BarcodeScanner,
        bitmap: Bitmap,
        timeoutMs: Long = 900L
    ): List<DetectedBarcodeInfo> {
        return try {
            val task = scanner.process(InputImage.fromBitmap(bitmap, 0))
            val barcodes = Tasks.await(task, timeoutMs, TimeUnit.MILLISECONDS)
            barcodes.mapNotNull { barcode ->
                val raw = extractBarcodePayload(barcode) ?: return@mapNotNull null
                val format = SmartContentClassifier.mapMlKitFormat(barcode.format)
                DetectedBarcodeInfo(
                    result = SmartContentClassifier.classify(raw, format),
                    boundingBox = barcode.boundingBox
                )
            }.distinctBy { "${it.result.format}:${it.result.rawValue}" }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun processImage(scanner: BarcodeScanner, inputImage: InputImage): List<DetectedBarcodeInfo> =
        suspendCancellableCoroutine { cont ->
            scanner.process(inputImage)
                .addOnSuccessListener { barcodes ->
                    val mapped = barcodes.mapNotNull { barcode ->
                        val raw = extractBarcodePayload(barcode) ?: return@mapNotNull null
                        val format = SmartContentClassifier.mapMlKitFormat(barcode.format)
                        DetectedBarcodeInfo(
                            result = SmartContentClassifier.classify(raw, format),
                            boundingBox = barcode.boundingBox
                        )
                    }.distinctBy { "${it.result.format}:${it.result.rawValue}" }
                    cont.resume(mapped)
                }
                .addOnFailureListener { e ->
                    cont.resumeWithException(e)
                }
        }

    private fun mapNormalizedBandToRawRect(
        normTop: Float,
        normBottom: Float,
        rawW: Int,
        rawH: Int,
        exifRotation: Float
    ): Rect {
        return when (exifRotation.toInt()) {
            90 -> Rect(
                ((1f - normBottom) * rawW).toInt().coerceIn(0, rawW - 1),
                0,
                ((1f - normTop) * rawW).toInt().coerceIn(1, rawW),
                rawH
            )
            180 -> Rect(
                0,
                ((1f - normBottom) * rawH).toInt().coerceIn(0, rawH - 1),
                rawW,
                ((1f - normTop) * rawH).toInt().coerceIn(1, rawH)
            )
            270 -> Rect(
                (normTop * rawW).toInt().coerceIn(0, rawW - 1),
                0,
                (normBottom * rawW).toInt().coerceIn(1, rawW),
                rawH
            )
            else -> Rect(
                0,
                (normTop * rawH).toInt().coerceIn(0, rawH - 1),
                rawW,
                (normBottom * rawH).toInt().coerceIn(1, rawH)
            )
        }
    }

    private fun recycleIfDistinct(target: Bitmap, keep: Bitmap) {
        if (target !== keep && !target.isRecycled) target.recycle()
    }

    companion object {
        /**
         * Safely extracts text from an ML Kit Barcode, falling back to displayValue and rawBytes
         * so older/binary PDF417 barcodes (such as legacy Bangladesh NID cards) are never silently dropped
         * or corrupted by replacement characters inside embedded <FP>/<ds> binary sections.
         */
        fun extractBarcodePayload(barcode: Barcode): String? {
            val rawVal = barcode.rawValue?.takeIf { it.isNotBlank() }
            val hasCorruption = rawVal != null && rawVal.count { it == '\uFFFD' } > 4
            if (rawVal != null && !hasCorruption) return rawVal

            val bytes = barcode.rawBytes
            if (bytes != null && bytes.isNotEmpty()) {
                val utf8 = String(bytes, Charsets.UTF_8)
                val utf8Valid = utf8.count { it == '\uFFFD' } <= bytes.size / 14
                val decoded = if (utf8Valid) {
                    utf8
                } else {
                    String(bytes, Charset.forName("ISO-8859-1"))
                }
                val cleaned = decoded
                    .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
                    .trim()
                if (cleaned.isNotBlank()) return cleaned
            }

            if (rawVal != null) return rawVal
            return barcode.displayValue?.takeIf { it.isNotBlank() }
        }

        fun readExifRotationDegrees(context: Context, uri: Uri): Float {
            return context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }

        fun decodeOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 2600): Bitmap? {
            val resolver = context.contentResolver
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            } ?: return null

            var sampleSize = 1
            val maxSide = maxOf(boundsOptions.outWidth, boundsOptions.outHeight)
            while (maxSide / sampleSize > maxDim) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return null

            val rotationDegrees = readExifRotationDegrees(context, uri)
            if (rotationDegrees == 0f) return rawBitmap
            val rotated = rotateBitmap(rawBitmap, rotationDegrees)
            if (rotated != rawBitmap && !rawBitmap.isRecycled) rawBitmap.recycle()
            return rotated
        }

        fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap =
            BarcodeImageEnhancer.rotateBitmap(source, degrees)

        fun createHighContrastBitmap(src: Bitmap, contrast: Float = 1.65f, brightness: Float = 0f): Bitmap =
            BarcodeImageEnhancer.createHighContrastBitmap(src, contrast, brightness)

        fun createAdaptiveThresholdBitmap(src: Bitmap, tPercent: Int = 12): Bitmap =
            BarcodeImageEnhancer.createAdaptiveThresholdBitmap(src, tPercent)

        fun createCrispThresholdBitmap(src: Bitmap): Bitmap =
            BarcodeImageEnhancer.createCrispThresholdBitmap(src)

        fun createInvertedBitmap(src: Bitmap): Bitmap =
            BarcodeImageEnhancer.createInvertedBitmap(src)

        fun createCenterZoomBitmap(src: Bitmap, fraction: Float = 0.62f): Bitmap =
            BarcodeImageEnhancer.createCenterZoomBitmap(src, fraction)
    }
}

class ScanDeduplicator(private val cooldownMillis: Long = 2200L) {
    private var lastKey: String? = null
    private var lastTimestamp: Long = 0L

    @Synchronized
    fun shouldEmit(key: String, now: Long = System.currentTimeMillis()): Boolean {
        if (key == lastKey && now - lastTimestamp < cooldownMillis) {
            return false
        }
        lastKey = key
        lastTimestamp = now
        return true
    }

    @Synchronized
    fun reset() {
        lastKey = null
        lastTimestamp = 0L
    }
}
