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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ScanMode {
    ALL,
    QR_ONLY,
    BARCODE_ONLY
}

data class DetectedBarcodeInfo(
    val result: ScannedCodeResult,
    val boundingBox: Rect?
)

class UniversalBarcodeScanner {

    fun createClient(
        mode: ScanMode,
        maxZoomRatio: Float = 4f,
        onZoomSuggested: ((Float) -> Boolean)? = null
    ): BarcodeScanner {
        val builder = when (mode) {
            ScanMode.QR_ONLY -> BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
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
                .setBarcodeFormats(
                    Barcode.FORMAT_QR_CODE,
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
        }

        if (onZoomSuggested != null) {
            val zoomOptions = ZoomSuggestionOptions.Builder { suggestedRatio ->
                onZoomSuggested(suggestedRatio)
            }
                .setMaxSupportedZoomRatio(maxZoomRatio.coerceAtLeast(1f))
                .build()
            builder.setZoomSuggestionOptions(zoomOptions)
        }

        return BarcodeScanning.getClient(builder.build())
    }

    suspend fun scanImageUri(context: Context, uri: Uri, mode: ScanMode = ScanMode.ALL): List<DetectedBarcodeInfo> =
        withContext(Dispatchers.IO) {
            val bitmap = decodeOrientedBitmap(context, uri, maxDim = 2048)
                ?: return@withContext emptyList()
            try {
                scanBitmapWithFallback(bitmap, mode)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

    suspend fun scanBitmapWithFallback(bitmap: Bitmap, mode: ScanMode = ScanMode.ALL): List<DetectedBarcodeInfo> {
        val scanner = createClient(mode)
        return try {
            val firstPass = processImage(scanner, InputImage.fromBitmap(bitmap, 0))
            if (firstPass.isNotEmpty()) {
                firstPass
            } else {
                // Retry with high-contrast grayscale enhancement for slightly blurred/damaged codes
                val enhanced = createHighContrastBitmap(bitmap)
                try {
                    processImage(scanner, InputImage.fromBitmap(enhanced, 0))
                } finally {
                    if (!enhanced.isRecycled) enhanced.recycle()
                }
            }
        } finally {
            scanner.close()
        }
    }

    private suspend fun processImage(scanner: BarcodeScanner, inputImage: InputImage): List<DetectedBarcodeInfo> =
        suspendCancellableCoroutine { cont ->
            scanner.process(inputImage)
                .addOnSuccessListener { barcodes ->
                    val mapped = barcodes.mapNotNull { barcode ->
                        val raw = barcode.rawValue ?: barcode.displayValue ?: return@mapNotNull null
                        if (raw.isBlank()) return@mapNotNull null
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
        fun decodeOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap? {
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
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            if (rotated != rawBitmap && !rawBitmap.isRecycled) rawBitmap.recycle()
            return rotated
        }

        fun createHighContrastBitmap(src: Bitmap): Bitmap {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint()
            val contrast = 1.65f
            val translate = (-0.5f * contrast + 0.5f) * 255f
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
