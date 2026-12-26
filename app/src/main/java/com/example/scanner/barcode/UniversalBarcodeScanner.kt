package com.example.scanner.barcode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.ScannedCodeResult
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
        tryCardStrips: Boolean = mode == ScanMode.NID_BARCODE || mode == ScanMode.BARCODE_ONLY || mode == ScanMode.ALL
    ): List<DetectedBarcodeInfo> =
        withContext(Dispatchers.IO) {
            val bitmap = decodeOrientedBitmap(context, uri, maxDim = 2400)
                ?: return@withContext emptyList()
            try {
                scanBitmapWithFallback(bitmap, mode, tryCardStrips = tryCardStrips)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

    /**
     * Multi-stage barcode/QR decoder for gallery images, damaged/blurred codes,
     * rotated photos, and dense laminated PDF417 barcodes on Bangladesh NID cards.
     */
    suspend fun scanBitmapWithFallback(
        bitmap: Bitmap,
        mode: ScanMode = ScanMode.ALL,
        tryCardStrips: Boolean = false
    ): List<DetectedBarcodeInfo> {
        val scanner = createClient(mode)
        return try {
            // Pass 1: Original image
            val pass1 = processImage(scanner, InputImage.fromBitmap(bitmap, 0))
            if (pass1.isNotEmpty()) return pass1

            // Pass 2: Grayscale contrast boost (recovers low-contrast / glared laminated codes)
            val highContrast = createHighContrastBitmap(bitmap, contrast = 1.65f, brightness = 6f)
            try {
                val pass2 = processImage(scanner, InputImage.fromBitmap(highContrast, 0))
                if (pass2.isNotEmpty()) return pass2
            } finally {
                if (!highContrast.isRecycled) highContrast.recycle()
            }

            // Pass 3: Upscale small images (helps dense PDF417 & tiny 1D bars)
            if (bitmap.width < 1600 && bitmap.height < 1600) {
                val scale = (1800f / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)).coerceIn(1.3f, 2.4f)
                val scaled = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                try {
                    val pass3 = processImage(scanner, InputImage.fromBitmap(scaled, 0))
                    if (pass3.isNotEmpty()) return pass3
                } finally {
                    if (!scaled.isRecycled && scaled !== bitmap) scaled.recycle()
                }
            }

            // Pass 4: Targeted horizontal strips for dense NID back PDF417 barcodes
            if (tryCardStrips && bitmap.height >= 200) {
                val stripResults = scanHorizontalStrips(scanner, bitmap)
                if (stripResults.isNotEmpty()) return stripResults
            }

            // Pass 5: Local adaptive threshold (eliminates uneven glare/shadows across laminated PDF417)
            val adaptive = createAdaptiveThresholdBitmap(bitmap)
            try {
                val pass5 = processImage(scanner, InputImage.fromBitmap(adaptive, 0))
                if (pass5.isNotEmpty()) return pass5
            } finally {
                if (!adaptive.isRecycled) adaptive.recycle()
            }

            // Pass 6: Global glare-resilient threshold
            val crisp = createCrispThresholdBitmap(bitmap)
            try {
                val pass6 = processImage(scanner, InputImage.fromBitmap(crisp, 0))
                if (pass6.isNotEmpty()) return pass6
            } finally {
                if (!crisp.isRecycled) crisp.recycle()
            }

            // Pass 7: Inverted colors for white-on-black QR codes and dark-surface barcodes
            val inverted = createInvertedBitmap(bitmap)
            try {
                val pass7 = processImage(scanner, InputImage.fromBitmap(inverted, 0))
                if (pass7.isNotEmpty()) return pass7
            } finally {
                if (!inverted.isRecycled) inverted.recycle()
            }

            // Pass 8: Center-zoomed crop for small or distant codes in large photos
            if (bitmap.width >= 500 && bitmap.height >= 500) {
                val centerZoom = createCenterZoomBitmap(bitmap, fraction = 0.62f)
                try {
                    val pass8 = processImage(scanner, InputImage.fromBitmap(centerZoom, 0))
                    if (pass8.isNotEmpty()) return pass8
                } finally {
                    if (!centerZoom.isRecycled && centerZoom !== bitmap) centerZoom.recycle()
                }
            }

            // Pass 9: Rotated retries (90°, 180°, 270°) for sideways/upside-down captures
            for (angle in listOf(90f, 180f, 270f)) {
                val rotated = rotateBitmap(bitmap, angle)
                try {
                    val rotatedRes = processImage(scanner, InputImage.fromBitmap(rotated, 0))
                    if (rotatedRes.isNotEmpty()) return rotatedRes
                    if (tryCardStrips) {
                        val stripHit = scanHorizontalStrips(scanner, rotated)
                        if (stripHit.isNotEmpty()) return stripHit
                    }
                } finally {
                    if (!rotated.isRecycled && rotated !== bitmap) rotated.recycle()
                }
            }

            emptyList()
        } finally {
            scanner.close()
        }
    }

    /**
     * Fast synchronous helper called from ImageAnalysis on a background thread when the normal
     * full-frame YUV pass misses a dense laminated PDF417 or glared barcode.
     */
    fun decodeLiveBarcodeRoiFallbackSync(
        frameBitmap: Bitmap,
        scanner: BarcodeScanner,
        isNidMode: Boolean
    ): List<DetectedBarcodeInfo> {
        val w = frameBitmap.width
        val h = frameBitmap.height
        if (w < 160 || h < 160) return emptyList()

        // Ordered by likelihood: center viewfinder strip -> lower card band (BD NID PDF417) -> center box
        val regions = if (isNidMode) {
            listOf(
                Rect(0, (h * 0.28f).toInt(), w, (h * 0.78f).toInt()),
                Rect(0, (h * 0.48f).toInt(), w, (h * 0.96f).toInt()),
                Rect((w * 0.04f).toInt(), (h * 0.20f).toInt(), (w * 0.96f).toInt(), (h * 0.85f).toInt())
            )
        } else {
            listOf(
                Rect((w * 0.06f).toInt(), (h * 0.25f).toInt(), (w * 0.94f).toInt(), (h * 0.75f).toInt()),
                Rect((w * 0.14f).toInt(), (h * 0.18f).toInt(), (w * 0.86f).toInt(), (h * 0.82f).toInt())
            )
        }

        for (rect in regions) {
            val cropW = (rect.right - rect.left).coerceAtLeast(1)
            val cropH = (rect.bottom - rect.top).coerceAtLeast(1)
            if (rect.left + cropW > w || rect.top + cropH > h) continue
            val strip = Bitmap.createBitmap(frameBitmap, rect.left, rect.top, cropW, cropH)
            val prepared = if (strip.width < 1400) {
                val factor = (1600f / strip.width.coerceAtLeast(1)).coerceIn(1.2f, 2.0f)
                Bitmap.createScaledBitmap(
                    strip,
                    (strip.width * factor).toInt().coerceAtLeast(1),
                    (strip.height * factor).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                strip
            }
            try {
                // 1) Clean upscaled ROI
                val rawHit = processImageBlocking(scanner, prepared)
                if (rawHit.isNotEmpty()) return rawHit

                // 2) High-contrast grayscale ROI (cuts plastic lamination haze)
                val contrast = createHighContrastBitmap(prepared, contrast = 1.75f, brightness = 8f)
                try {
                    val contrastHit = processImageBlocking(scanner, contrast)
                    if (contrastHit.isNotEmpty()) return contrastHit
                } finally {
                    if (!contrast.isRecycled) contrast.recycle()
                }

                // 3) Local adaptive threshold (removes uneven glare/shadow across dense PDF417 bars)
                val adaptive = createAdaptiveThresholdBitmap(prepared)
                try {
                    val adaptiveHit = processImageBlocking(scanner, adaptive)
                    if (adaptiveHit.isNotEmpty()) return adaptiveHit
                } finally {
                    if (!adaptive.isRecycled) adaptive.recycle()
                }
            } finally {
                if (!prepared.isRecycled && prepared !== strip) prepared.recycle()
                if (!strip.isRecycled) strip.recycle()
            }
        }
        return emptyList()
    }

    private fun processImageBlocking(scanner: BarcodeScanner, bitmap: Bitmap): List<DetectedBarcodeInfo> {
        return try {
            val task = scanner.process(InputImage.fromBitmap(bitmap, 0))
            val barcodes = com.google.android.gms.tasks.Tasks.await(
                task,
                1400L,
                java.util.concurrent.TimeUnit.MILLISECONDS
            )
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

    private suspend fun scanHorizontalStrips(
        scanner: BarcodeScanner,
        bitmap: Bitmap
    ): List<DetectedBarcodeInfo> {
        val h = bitmap.height
        val w = bitmap.width
        // Back of BD NID typically places the dense PDF417 barcode in the bottom 45% (or middle/top when inverted)
        val regions = listOf(
            Rect(0, (h * 0.50f).toInt(), w, (h * 0.99f).toInt().coerceAtLeast(1)),
            Rect(0, (h * 0.30f).toInt(), w, (h * 0.80f).toInt().coerceAtLeast(1)),
            Rect(0, 0, w, (h * 0.52f).toInt().coerceAtLeast(1))
        )
        for (rect in regions) {
            val cropH = (rect.bottom - rect.top).coerceAtLeast(1)
            val strip = Bitmap.createBitmap(bitmap, rect.left, rect.top, w, cropH)
            val upscaled = if (strip.width < 1700) {
                val factor = (1900f / strip.width.coerceAtLeast(1)).coerceIn(1.2f, 2.2f)
                Bitmap.createScaledBitmap(
                    strip,
                    (strip.width * factor).toInt().coerceAtLeast(1),
                    (strip.height * factor).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                strip
            }
            try {
                val hit = processImage(scanner, InputImage.fromBitmap(upscaled, 0))
                if (hit.isNotEmpty()) return hit

                val contrast = createHighContrastBitmap(upscaled, contrast = 1.75f, brightness = 8f)
                try {
                    val hit2 = processImage(scanner, InputImage.fromBitmap(contrast, 0))
                    if (hit2.isNotEmpty()) return hit2
                } finally {
                    if (!contrast.isRecycled) contrast.recycle()
                }

                val adaptive = createAdaptiveThresholdBitmap(upscaled)
                try {
                    val hit3 = processImage(scanner, InputImage.fromBitmap(adaptive, 0))
                    if (hit3.isNotEmpty()) return hit3
                } finally {
                    if (!adaptive.isRecycled) adaptive.recycle()
                }
            } finally {
                if (!upscaled.isRecycled && upscaled !== strip) upscaled.recycle()
                if (!strip.isRecycled) strip.recycle()
            }
        }
        return emptyList()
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

        fun decodeOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 2200): Bitmap? {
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

            val rotationDegrees = resolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f

            if (rotationDegrees == 0f) return rawBitmap
            val rotated = rotateBitmap(rawBitmap, rotationDegrees)
            if (rotated != rawBitmap && !rawBitmap.isRecycled) rawBitmap.recycle()
            return rotated
        }

        fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
            if (degrees % 360f == 0f) return source
            val matrix = Matrix().apply { postRotate(degrees) }
            return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        }

        fun createHighContrastBitmap(src: Bitmap, contrast: Float = 1.65f, brightness: Float = 0f): Bitmap {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val translate = (-0.5f * contrast + 0.5f) * 255f + brightness
            val grayscale = ColorMatrix().apply { setSaturation(0f) }
            val contrastMatrix = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            grayscale.postConcat(contrastMatrix)
            paint.colorFilter = ColorMatrixColorFilter(grayscale)
            canvas.drawBitmap(src, 0f, 0f, paint)
            return out
        }

        /**
         * Bradley-Roth integral-image local adaptive threshold (O(W*H)).
         * Eliminates uneven glare, shadow, and plastic lamination reflections across dense PDF417 barcodes.
         */
        fun createAdaptiveThresholdBitmap(src: Bitmap, tPercent: Int = 12): Bitmap {
            val w = src.width
            val h = src.height
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)

            val gray = IntArray(w * h)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                gray[i] = (r * 299 + g * 587 + b * 114) / 1000
            }

            val integral = LongArray(w * h)
            for (y in 0 until h) {
                var rowSum = 0L
                val rowOffset = y * w
                for (x in 0 until w) {
                    rowSum += gray[rowOffset + x]
                    integral[rowOffset + x] = if (y == 0) rowSum else integral[rowOffset - w + x] + rowSum
                }
            }

            val radius = (minOf(w, h) / 18).coerceIn(8, 28)
            val factor = 100 - tPercent
            for (y in 0 until h) {
                val y1 = (y - radius).coerceAtLeast(0)
                val y2 = (y + radius).coerceAtMost(h - 1)
                val rowOffset = y * w
                for (x in 0 until w) {
                    val x1 = (x - radius).coerceAtLeast(0)
                    val x2 = (x + radius).coerceAtMost(w - 1)
                    val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toLong()
                    var sum = integral[y2 * w + x2]
                    if (y1 > 0) sum -= integral[(y1 - 1) * w + x2]
                    if (x1 > 0) sum -= integral[y2 * w + (x1 - 1)]
                    if (y1 > 0 && x1 > 0) sum += integral[(y1 - 1) * w + (x1 - 1)]
                    pixels[rowOffset + x] = if (gray[rowOffset + x] * count * 100L <= sum * factor) {
                        0xFF000000.toInt()
                    } else {
                        0xFFFFFFFF.toInt()
                    }
                }
            }

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        }

        fun createCrispThresholdBitmap(src: Bitmap): Bitmap {
            // Compute average luminance on a downsampled pass for glare-resilient thresholding
            val sampleW = src.width.coerceAtMost(120)
            val sampleH = src.height.coerceAtMost(120)
            val small = Bitmap.createScaledBitmap(src, sampleW, sampleH, false)
            val samplePixels = IntArray(sampleW * sampleH)
            small.getPixels(samplePixels, 0, sampleW, 0, 0, sampleW, sampleH)
            if (!small.isRecycled && small !== src) small.recycle()

            var lumSum = 0L
            for (p in samplePixels) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                lumSum += (r * 299 + g * 587 + b * 114) / 1000
            }
            val avgLum = (lumSum / samplePixels.size.coerceAtLeast(1)).toInt().coerceIn(85, 185)
            val threshold = avgLum - 12

            val w = src.width
            val h = src.height
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                pixels[i] = if (lum > threshold) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        }

        fun createInvertedBitmap(src: Bitmap): Bitmap {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val invertMatrix = ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            paint.colorFilter = ColorMatrixColorFilter(invertMatrix)
            canvas.drawBitmap(src, 0f, 0f, paint)
            return out
        }

        fun createCenterZoomBitmap(src: Bitmap, fraction: Float = 0.62f): Bitmap {
            val cropW = (src.width * fraction).toInt().coerceIn(100, src.width)
            val cropH = (src.height * fraction).toInt().coerceIn(100, src.height)
            val left = ((src.width - cropW) / 2).coerceIn(0, src.width - cropW)
            val top = ((src.height - cropH) / 2).coerceIn(0, src.height - cropH)
            val cropped = Bitmap.createBitmap(src, left, top, cropW, cropH)
            val targetW = maxOf(cropW, 1280).coerceAtMost(2048)
            val scale = targetW.toFloat() / cropW.coerceAtLeast(1)
            val targetH = (cropH * scale).toInt().coerceAtLeast(1)
            if (targetW == cropW) return cropped
            val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
            if (!cropped.isRecycled && cropped !== scaled) cropped.recycle()
            return scaled
        }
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
