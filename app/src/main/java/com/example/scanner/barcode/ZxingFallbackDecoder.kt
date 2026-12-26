package com.example.scanner.barcode

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.BarcodeFormatType
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.pdf417.PDF417Reader
import java.nio.charset.Charset
import java.util.EnumMap

/**
 * Pure-Java ZXing secondary decoder engine specializing in difficult, soft-focused,
 * slightly tilted, ink-bled, and shadowed PDF417 barcodes (such as laminated BD NID cards)
 * as well as standard 1D/2D barcodes when ML Kit misses a frame or gallery image.
 */
object ZxingFallbackDecoder {

    private val iso88591: Charset = Charset.forName("ISO-8859-1")

    fun mapFormat(format: BarcodeFormat): BarcodeFormatType = when (format) {
        BarcodeFormat.QR_CODE -> BarcodeFormatType.QR_CODE
        BarcodeFormat.EAN_13 -> BarcodeFormatType.EAN_13
        BarcodeFormat.EAN_8 -> BarcodeFormatType.EAN_8
        BarcodeFormat.UPC_A -> BarcodeFormatType.UPC_A
        BarcodeFormat.UPC_E -> BarcodeFormatType.UPC_E
        BarcodeFormat.CODE_128 -> BarcodeFormatType.CODE_128
        BarcodeFormat.CODE_39 -> BarcodeFormatType.CODE_39
        BarcodeFormat.CODE_93 -> BarcodeFormatType.CODE_93
        BarcodeFormat.ITF -> BarcodeFormatType.ITF
        BarcodeFormat.CODABAR -> BarcodeFormatType.CODABAR
        BarcodeFormat.PDF_417 -> BarcodeFormatType.PDF417
        BarcodeFormat.DATA_MATRIX -> BarcodeFormatType.DATA_MATRIX
        BarcodeFormat.AZTEC -> BarcodeFormatType.AZTEC
        else -> BarcodeFormatType.UNKNOWN
    }

    private fun formatsForMode(mode: ScanMode): List<BarcodeFormat> = when (mode) {
        ScanMode.QR_ONLY -> listOf(BarcodeFormat.QR_CODE)
        ScanMode.NID_BARCODE -> listOf(
            BarcodeFormat.PDF_417,
            BarcodeFormat.QR_CODE,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39
        )
        ScanMode.BARCODE_ONLY -> listOf(
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.CODE_93,
            BarcodeFormat.ITF,
            BarcodeFormat.CODABAR,
            BarcodeFormat.PDF_417,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC
        )
        ScanMode.ALL -> listOf(
            BarcodeFormat.PDF_417,
            BarcodeFormat.QR_CODE,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC,
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.CODE_93,
            BarcodeFormat.ITF,
            BarcodeFormat.CODABAR
        )
    }

    private fun buildHints(mode: ScanMode): Map<DecodeHintType, Any> {
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        hints[DecodeHintType.TRY_HARDER] = true
        hints[DecodeHintType.POSSIBLE_FORMATS] = formatsForMode(mode)
        hints[DecodeHintType.CHARACTER_SET] = "ISO-8859-1"
        return hints
    }

    fun decodeBitmap(
        bitmap: Bitmap,
        mode: ScanMode,
        includeInverted: Boolean = false
    ): List<DetectedBarcodeInfo> {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 24 || h < 24) return emptyList()
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        return decodeLuminance(source, mode, includeInverted)
    }

    fun decodeYuvStrip(
        yBytes: ByteArray,
        dataWidth: Int,
        dataHeight: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        mode: ScanMode,
        includeInverted: Boolean = false
    ): List<DetectedBarcodeInfo> {
        if (width < 24 || height < 24) return emptyList()
        val safeLeft = left.coerceIn(0, (dataWidth - 24).coerceAtLeast(0))
        val safeTop = top.coerceIn(0, (dataHeight - 24).coerceAtLeast(0))
        val safeW = width.coerceAtMost(dataWidth - safeLeft)
        val safeH = height.coerceAtMost(dataHeight - safeTop)
        if (safeW < 24 || safeH < 24) return emptyList()
        val source = PlanarYUVLuminanceSource(
            yBytes,
            dataWidth,
            dataHeight,
            safeLeft,
            safeTop,
            safeW,
            safeH,
            false
        )
        return decodeLuminance(source, mode, includeInverted)
    }

    fun decodeLuminance(
        source: LuminanceSource,
        mode: ScanMode,
        includeInverted: Boolean = false
    ): List<DetectedBarcodeInfo> {
        val hints = buildHints(mode)
        val tryPdf417First = mode != ScanMode.QR_ONLY

        // Try upright source with HybridBinarizer (best for shadows/glare) and GlobalHistogramBinarizer (best for soft focus)
        decodeSingleSource(source, hints, tryPdf417First)?.let { return listOf(it) }

        if (includeInverted && source.isCropSupported) {
            runCatching {
                decodeSingleSource(source.invert(), hints, tryPdf417First)
            }.getOrNull()?.let { return listOf(it) }
        }
        return emptyList()
    }

    private fun decodeSingleSource(
        source: LuminanceSource,
        hints: Map<DecodeHintType, Any>,
        tryPdf417First: Boolean
    ): DetectedBarcodeInfo? {
        val binarizers = listOf(
            HybridBinarizer(source),
            GlobalHistogramBinarizer(source)
        )

        if (tryPdf417First) {
            val pdfReader = PDF417Reader()
            for (binarizer in binarizers) {
                val res = tryDecodePdf417(pdfReader, BinaryBitmap(binarizer), hints)
                if (res != null) return toDetectedInfo(res)
            }
        }

        val multiReader = MultiFormatReader()
        multiReader.setHints(hints)
        for (binarizer in binarizers) {
            val res = try {
                multiReader.decodeWithState(BinaryBitmap(binarizer))
            } catch (_: Exception) {
                null
            } finally {
                multiReader.reset()
            }
            if (res != null) return toDetectedInfo(res)
        }
        return null
    }

    private fun tryDecodePdf417(
        reader: PDF417Reader,
        binaryBitmap: BinaryBitmap,
        hints: Map<DecodeHintType, Any>
    ): Result? {
        return try {
            reader.decode(binaryBitmap, hints)
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun toDetectedInfo(result: Result): DetectedBarcodeInfo? {
        val payload = extractPayload(result) ?: return null
        val format = mapFormat(result.barcodeFormat)
        val rect = computeBoundingRect(result)
        return DetectedBarcodeInfo(
            result = SmartContentClassifier.classify(payload, format),
            boundingBox = rect
        )
    }

    private fun extractPayload(result: Result): String? {
        val rawText = result.text?.takeIf { it.isNotBlank() }
        val byteSegments = result.resultMetadata?.get(ResultMetadataType.BYTE_SEGMENTS) as? List<*>
        val rawBytes = if (byteSegments != null && byteSegments.isNotEmpty()) {
            val chunks = byteSegments.filterIsInstance<ByteArray>()
            if (chunks.isNotEmpty()) {
                val total = chunks.sumOf { it.size }
                ByteArray(total).also { out ->
                    var offset = 0
                    for (chunk in chunks) {
                        System.arraycopy(chunk, 0, out, offset, chunk.size)
                        offset += chunk.size
                    }
                }
            } else {
                result.rawBytes
            }
        } else {
            result.rawBytes
        }

        val hasGarbage = rawText != null && rawText.count { it == '\uFFFD' } > 4
        if (rawText != null && !hasGarbage) {
            return rawText
                .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
                .trim()
                .takeIf { it.isNotBlank() }
        }

        if (rawBytes != null && rawBytes.isNotEmpty()) {
            val utf8 = String(rawBytes, Charsets.UTF_8)
            val decoded = if (utf8.count { it == '\uFFFD' } <= rawBytes.size / 14) {
                utf8
            } else {
                String(rawBytes, iso88591)
            }
            return decoded
                .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
                .trim()
                .takeIf { it.isNotBlank() }
        }

        return rawText
    }

    private fun computeBoundingRect(result: Result): Rect? {
        val pts = result.resultPoints ?: return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE
        var maxY = Float.MIN_VALUE
        var count = 0
        for (p in pts) {
            if (p != null) {
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
                count++
            }
        }
        return if (count >= 2 && maxX > minX && maxY > minY) {
            Rect(minX.toInt(), minY.toInt(), maxX.toInt(), maxY.toInt())
        } else {
            null
        }
    }
}
