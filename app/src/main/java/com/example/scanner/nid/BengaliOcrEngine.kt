package com.example.scanner.nid

import android.content.Context
import android.graphics.Bitmap
import com.example.domain.model.BangladeshNidData
import com.example.scanner.barcode.UniversalBarcodeScanner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class NidScanOutput(
    val nidData: BangladeshNidData,
    val usedBengaliEngine: Boolean
)

class BengaliOcrEngine(private val context: Context) {

    private val tessDir: File = File(context.filesDir, "tessdata")
    private val benFile: File = File(tessDir, "ben.traineddata")
    private val engFile: File = File(tessDir, "eng.traineddata")

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val tessLock = Any()
    private var warmTess: TessBaseAPI? = null
    private var warmTessInitialized = false

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun isBengaliPackInstalled(): Boolean {
        return benFile.exists() && benFile.length() > 300_000L &&
            engFile.exists() && engFile.length() > 500_000L
    }

    suspend fun downloadLanguagePack(onProgress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!tessDir.exists()) tessDir.mkdirs()

            val filesToDownload = listOf(
                "https://github.com/tesseract-ocr/tessdata_fast/raw/main/ben.traineddata" to benFile,
                "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata" to engFile
            )

            filesToDownload.forEachIndexed { index, (url, target) ->
                if (!target.exists() || target.length() < 300_000L) {
                    val tempFile = File(tessDir, "${target.name}.tmp")
                    val request = Request.Builder().url(url).build()
                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            error("Download failed with HTTP ${response.code}")
                        }
                        val body = response.body ?: error("Empty response body")
                        val totalBytes = body.contentLength().coerceAtLeast(1L)
                        var downloaded = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    val fileFraction = (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
                                    val overall = (index + fileFraction) / filesToDownload.size.toFloat()
                                    onProgress(overall.coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                    if (!tempFile.renameTo(target)) {
                        tempFile.copyTo(target, overwrite = true)
                        tempFile.delete()
                    }
                }
                onProgress(((index + 1).toFloat() / filesToDownload.size).coerceIn(0f, 1f))
            }

            synchronized(tessLock) {
                runCatching { warmTess?.recycle() }
                warmTess = null
                warmTessInitialized = false
            }
        }
    }

    suspend fun recognizeLatinFast(inputImage: InputImage): String =
        suspendCancellableCoroutine { cont ->
            latinRecognizer.process(inputImage)
                .addOnSuccessListener { result -> cont.resume(result.text) }
                .addOnFailureListener { e -> cont.resumeWithException(e) }
        }

    /**
     * Analyzes a CLEAN (un-enhanced) warped card bitmap so barcode decoding always sees crisp raw
     * bars and OCR runs at most a SINGLE enhancement pass (eliminating the double-enhance bug).
     */
    suspend fun analyzeNidCard(
        rawCardBitmap: Bitmap,
        barcodeScanner: UniversalBarcodeScanner,
        enhanceForOcr: Boolean = true,
        preDecodedBarcodeText: String = "",
        preDecodedBarcodeFormat: String = ""
    ): NidScanOutput = coroutineScope {
        val upscaled = ensureMinWidthForOcr(rawCardBitmap, minWidth = 1600)
        val ocrEnhanced = if (enhanceForOcr) {
            ImagePerspectiveProcessor.enhanceForOcr(upscaled)
        } else {
            null
        }

        // Always run barcode detection on the CLEAN un-enhanced image first, with NID strip zooming
        val barcodeDeferred = async(Dispatchers.IO) {
            runCatching {
                barcodeScanner.scanBitmapWithFallback(
                    bitmap = upscaled,
                    tryCardStrips = true
                )
            }.getOrDefault(emptyList())
        }

        val mlKitTextDeferred = async(Dispatchers.IO) {
            runCatching {
                val tClean = recognizeLatinFast(InputImage.fromBitmap(upscaled, 0))
                val tEnh = if (ocrEnhanced != null) {
                    recognizeLatinFast(InputImage.fromBitmap(ocrEnhanced, 0))
                } else ""
                val bestPrimary = if (tEnh.length > tClean.length) "$tEnh\n$tClean" else "$tClean\n$tEnh"

                // If image seems upside down or rotated, run a quick 180° fallback check
                if (!BangladeshNidParser.looksLikeBangladeshNid(bestPrimary)) {
                    val rotated180 = UniversalBarcodeScanner.rotateBitmap(upscaled, 180f)
                    try {
                        val t180 = recognizeLatinFast(InputImage.fromBitmap(rotated180, 0))
                        if (BangladeshNidParser.looksLikeBangladeshNid(t180) || t180.length > bestPrimary.length + 25) {
                            "$t180\n$bestPrimary"
                        } else {
                            bestPrimary
                        }
                    } finally {
                        if (!rotated180.isRecycled && rotated180 !== upscaled) rotated180.recycle()
                    }
                } else {
                    bestPrimary
                }
            }.getOrDefault("")
        }

        val tesseractDeferred = async(Dispatchers.IO) {
            if (isBengaliPackInstalled()) {
                val targetForTess = ocrEnhanced ?: upscaled
                runCatching { recognizeWithTesseract(targetForTess) }.getOrDefault("")
            } else {
                ""
            }
        }

        val barcodes = barcodeDeferred.await()
        val mlKitText = mlKitTextDeferred.await()
        val tesseractText = tesseractDeferred.await()

        if (ocrEnhanced != null && !ocrEnhanced.isRecycled && ocrEnhanced !== upscaled) {
            ocrEnhanced.recycle()
        }
        if (!upscaled.isRecycled && upscaled !== rawCardBitmap) {
            upscaled.recycle()
        }

        val imageBarcode = barcodes.firstOrNull()
        val resolvedBarcodeText = imageBarcode?.result?.rawValue?.takeIf { it.isNotBlank() }
            ?: preDecodedBarcodeText
        val resolvedBarcodeFormat = if (imageBarcode != null) {
            imageBarcode.result.format.displayName
        } else if (preDecodedBarcodeText.isNotBlank()) {
            preDecodedBarcodeFormat.ifBlank { "Barcode" }
        } else {
            ""
        }

        val combinedOcr = buildString {
            if (tesseractText.isNotBlank()) appendLine(tesseractText)
            if (mlKitText.isNotBlank()) appendLine(mlKitText)
        }.trim()

        val parsed = BangladeshNidParser.parse(
            ocrText = combinedOcr,
            barcodeText = resolvedBarcodeText,
            barcodeFormat = resolvedBarcodeFormat
        )

        NidScanOutput(
            nidData = parsed,
            usedBengaliEngine = tesseractText.isNotBlank()
        )
    }

    private fun ensureMinWidthForOcr(source: Bitmap, minWidth: Int): Bitmap {
        if (source.width >= minWidth) return source
        val scale = (minWidth.toFloat() / source.width.coerceAtLeast(1)).coerceAtMost(2.5f)
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun recognizeWithTesseract(bitmap: Bitmap): String = synchronized(tessLock) {
        if (!warmTessInitialized) {
            val tess = TessBaseAPI()
            val ok = tess.init(context.filesDir.absolutePath, "ben+eng")
            if (!ok) {
                runCatching { tess.recycle() }
                return ""
            }
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            runCatching { tess.setVariable("preserve_interword_spaces", "1") }
            warmTess = tess
            warmTessInitialized = true
        }
        val tess = warmTess ?: return ""
        return try {
            tess.setImage(bitmap)
            tess.utF8Text.orEmpty()
        } catch (_: Exception) {
            runCatching { tess.recycle() }
            warmTess = null
            warmTessInitialized = false
            ""
        }
    }

    fun deleteLanguagePacks() {
        synchronized(tessLock) {
            runCatching { warmTess?.recycle() }
            warmTess = null
            warmTessInitialized = false
        }
        runCatching {
            if (tessDir.exists()) tessDir.deleteRecursively()
        }
    }
}
