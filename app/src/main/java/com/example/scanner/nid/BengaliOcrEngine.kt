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

            // Reset warm Tess instance so next scan initializes with newly downloaded pack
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

    suspend fun analyzeNidCard(
        croppedBitmap: Bitmap,
        barcodeScanner: UniversalBarcodeScanner
    ): NidScanOutput = coroutineScope {
        val upscaled = ensureMinWidthForOcr(croppedBitmap, minWidth = 1280)
        val enhanced = ImagePerspectiveProcessor.enhanceForOcr(upscaled)

        val barcodeDeferred = async(Dispatchers.IO) {
            runCatching {
                val originalCodes = barcodeScanner.scanBitmapWithFallback(upscaled)
                if (originalCodes.isNotEmpty()) originalCodes
                else barcodeScanner.scanBitmapWithFallback(enhanced)
            }.getOrDefault(emptyList())
        }

        val mlKitTextDeferred = async(Dispatchers.IO) {
            runCatching {
                val t1 = recognizeLatinFast(InputImage.fromBitmap(upscaled, 0))
                val t2 = recognizeLatinFast(InputImage.fromBitmap(enhanced, 0))
                if (t2.length > t1.length) "$t2\n$t1" else "$t1\n$t2"
            }.getOrDefault("")
        }

        val tesseractDeferred = async(Dispatchers.IO) {
            if (isBengaliPackInstalled()) {
                runCatching { recognizeWithTesseract(enhanced) }.getOrDefault("")
            } else {
                ""
            }
        }

        val barcodes = barcodeDeferred.await()
        val mlKitText = mlKitTextDeferred.await()
        val tesseractText = tesseractDeferred.await()

        if (!enhanced.isRecycled && enhanced !== upscaled) {
            enhanced.recycle()
        }
        if (!upscaled.isRecycled && upscaled !== croppedBitmap) {
            upscaled.recycle()
        }

        val primaryBarcode = barcodes.firstOrNull()
        val combinedOcr = buildString {
            if (tesseractText.isNotBlank()) appendLine(tesseractText)
            if (mlKitText.isNotBlank()) appendLine(mlKitText)
        }.trim()

        val parsed = BangladeshNidParser.parse(
            ocrText = combinedOcr,
            barcodeText = primaryBarcode?.result?.rawValue.orEmpty(),
            barcodeFormat = primaryBarcode?.result?.format?.displayName.orEmpty()
        )

        NidScanOutput(
            nidData = parsed,
            usedBengaliEngine = tesseractText.isNotBlank()
        )
    }

    private fun ensureMinWidthForOcr(source: Bitmap, minWidth: Int): Bitmap {
        if (source.width >= minWidth) return source
        val scale = minWidth.toFloat() / source.width.coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, minWidth, targetH, true)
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
