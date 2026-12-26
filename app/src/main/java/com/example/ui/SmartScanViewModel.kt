package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SmartScanApp
import com.example.data.preferences.AppLanguage
import com.example.data.preferences.ThemeMode
import com.example.data.preferences.UserPreferences
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.BangladeshNidData
import com.example.domain.model.BarcodeFormatType
import com.example.domain.model.ScanHistoryItem
import com.example.domain.model.ScannedCodeResult
import com.example.domain.model.SmartContentType
import com.example.scanner.barcode.DetectedBarcodeInfo
import com.example.scanner.barcode.ScanMode
import com.example.scanner.barcode.UniversalBarcodeScanner
import com.example.scanner.nid.ImagePerspectiveProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

enum class HistoryFilter {
    ALL, FAVORITES, QR, BARCODE, NID
}

data class ScannerUiState(
    val scanMode: ScanMode = ScanMode.ALL,
    val activeResult: ScannedCodeResult? = null,
    val isActiveResultSaved: Boolean = false,
    val multiDetectedCodes: List<DetectedBarcodeInfo> = emptyList(),
    val isScanningGallery: Boolean = false,
    val galleryMessage: String? = null
)

data class NidUiState(
    val barcodeOnlyMode: Boolean = true,
    val sourceBitmap: Bitmap? = null,
    val cropQuad: ImagePerspectiveProcessor.CropQuad = ImagePerspectiveProcessor.CropQuad(),
    val enhanceEnabled: Boolean = true,
    val autoScanEnabled: Boolean = true,
    val isProcessing: Boolean = false,
    val isScanningBarcodeImage: Boolean = false,
    val barcodeScanError: String? = null,
    val nidData: BangladeshNidData? = null,
    val usedBengaliEngine: Boolean = false,
    val bengaliPackInstalled: Boolean = false,
    val isDownloadingPack: Boolean = false,
    val packDownloadProgress: Float = 0f,
    val packError: String? = null,
    val nidSavedNotice: Boolean = false,
    val preDecodedBarcodeText: String = "",
    val preDecodedBarcodeFormat: String = ""
)

class SmartScanViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SmartScanApp
    private val historyRepo = app.historyRepository
    private val prefsRepo = app.preferencesRepository
    private val barcodeScanner = app.barcodeScanner
    private val ocrEngine = app.bengaliOcrEngine
    private val feedbackManager = app.feedbackManager
    private val json = Json { ignoreUnknownKeys = true }

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _scannerState = MutableStateFlow(ScannerUiState())
    val scannerState: StateFlow<ScannerUiState> = _scannerState.asStateFlow()

    private val _nidState = MutableStateFlow(
        NidUiState(bengaliPackInstalled = ocrEngine.isBengaliPackInstalled())
    )
    val nidState: StateFlow<NidUiState> = _nidState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    val allHistory: StateFlow<List<ScanHistoryItem>> = historyRepo.historyItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredHistory: StateFlow<List<ScanHistoryItem>> = combine(
        allHistory,
        _searchQuery,
        _historyFilter
    ) { items, query, filter ->
        val q = query.trim().lowercase()
        items.filter { item ->
            val matchesFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.FAVORITES -> item.isFavorite
                HistoryFilter.QR -> item.format == BarcodeFormatType.QR_CODE
                HistoryFilter.BARCODE -> item.format != BarcodeFormatType.QR_CODE &&
                    item.format != BarcodeFormatType.NID_OCR
                HistoryFilter.NID -> item.contentType == SmartContentType.NID_SMART_CARD
            }
            val matchesQuery = q.isBlank() ||
                item.displayTitle.lowercase().contains(q) ||
                item.rawValue.lowercase().contains(q) ||
                item.format.displayName.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // --- Scanner actions ---

    fun setScanMode(mode: ScanMode) {
        _scannerState.update { it.copy(scanMode = mode) }
    }

    fun onLiveBarcodeDetected(result: ScannedCodeResult) {
        if (_scannerState.value.activeResult != null) return
        val prefs = preferences.value
        feedbackManager.triggerScanFeedback(prefs.vibrateOnScan, prefs.beepOnScan)

        val shouldAutoSave = prefs.autoSaveHistory && result.contentType != SmartContentType.NID_SMART_CARD
        _scannerState.update {
            it.copy(
                activeResult = result,
                isActiveResultSaved = shouldAutoSave
            )
        }
        if (shouldAutoSave) {
            viewModelScope.launch {
                historyRepo.saveScan(result, encryptPayload = prefs.encryptAllHistory)
            }
        }
    }

    fun scanGalleryImage(uri: Uri, mode: ScanMode = _scannerState.value.scanMode) {
        viewModelScope.launch {
            _scannerState.update { it.copy(isScanningGallery = true, galleryMessage = null) }
            try {
                val results = barcodeScanner.scanImageUri(app, uri, mode)
                when {
                    results.isEmpty() -> {
                        _scannerState.update {
                            it.copy(
                                isScanningGallery = false,
                                galleryMessage = "No barcode or QR code found in the selected image."
                            )
                        }
                    }
                    results.size == 1 -> {
                        val single = results.first().result
                        _scannerState.update { it.copy(isScanningGallery = false) }
                        onLiveBarcodeDetected(single)
                    }
                    else -> {
                        val prefs = preferences.value
                        feedbackManager.triggerScanFeedback(prefs.vibrateOnScan, prefs.beepOnScan)
                        _scannerState.update {
                            it.copy(
                                isScanningGallery = false,
                                multiDetectedCodes = results
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                _scannerState.update {
                    it.copy(
                        isScanningGallery = false,
                        galleryMessage = "Unable to decode the selected image."
                    )
                }
            }
        }
    }

    fun selectDetectedCodeFromMulti(info: DetectedBarcodeInfo) {
        _scannerState.update { it.copy(multiDetectedCodes = emptyList()) }
        onLiveBarcodeDetected(info.result)
    }

    fun dismissMultiCodes() {
        _scannerState.update { it.copy(multiDetectedCodes = emptyList()) }
    }

    fun dismissScanResult() {
        _scannerState.update { it.copy(activeResult = null, isActiveResultSaved = false) }
    }

    fun clearGalleryMessage() {
        _scannerState.update { it.copy(galleryMessage = null) }
    }

    fun saveActiveResultManually() {
        val result = _scannerState.value.activeResult ?: return
        if (_scannerState.value.isActiveResultSaved) return
        viewModelScope.launch {
            historyRepo.saveScan(result, encryptPayload = preferences.value.encryptAllHistory)
            _scannerState.update { it.copy(isActiveResultSaved = true) }
        }
    }

    fun openHistoryItem(item: ScanHistoryItem) {
        val reconstructed = if (item.contentType == SmartContentType.NID_SMART_CARD && item.detailsJson.isNotBlank()) {
            val nid = runCatching { json.decodeFromString<BangladeshNidData>(item.detailsJson) }.getOrNull()
            ScannedCodeResult(
                rawValue = item.rawValue,
                displayTitle = item.displayTitle,
                format = item.format,
                contentType = item.contentType,
                timestampMillis = item.timestampMillis,
                nidData = nid
            )
        } else {
            SmartContentClassifier.classify(item.rawValue, item.format).copy(
                timestampMillis = item.timestampMillis
            )
        }
        _scannerState.update { it.copy(activeResult = reconstructed, isActiveResultSaved = true) }
    }

    // --- NID Scanner actions ---

    fun loadNidFromUri(uri: Uri) {
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                UniversalBarcodeScanner.decodeOrientedBitmap(app, uri, maxDim = 2560)
            }
            if (bitmap != null) {
                setNidSourceBitmap(bitmap)
            }
        }
    }

    fun setNidSourceBitmap(
        bitmap: Bitmap,
        autoExtract: Boolean = false,
        preDecodedBarcodeText: String = "",
        preDecodedBarcodeFormat: String = ""
    ) {
        val initialQuad = if (autoExtract) {
            ImagePerspectiveProcessor.CropQuad(
                topLeft = PointF(0.0f, 0.0f),
                topRight = PointF(1.0f, 0.0f),
                bottomRight = PointF(1.0f, 1.0f),
                bottomLeft = PointF(0.0f, 1.0f)
            )
        } else {
            ImagePerspectiveProcessor.CropQuad()
        }
        _nidState.update {
            it.copy(
                sourceBitmap = bitmap,
                cropQuad = initialQuad,
                nidData = null,
                nidSavedNotice = false,
                preDecodedBarcodeText = preDecodedBarcodeText,
                preDecodedBarcodeFormat = preDecodedBarcodeFormat
            )
        }
        if (autoExtract) {
            runNidExtraction()
        }
    }

    fun toggleNidAutoScan() {
        _nidState.update { it.copy(autoScanEnabled = !it.autoScanEnabled) }
    }

    fun updateNidCropQuad(quad: ImagePerspectiveProcessor.CropQuad) {
        _nidState.update { it.copy(cropQuad = quad) }
    }

    fun resetNidCropQuad() {
        _nidState.update { it.copy(cropQuad = ImagePerspectiveProcessor.CropQuad()) }
    }

    fun rotateNidSource90() {
        val current = _nidState.value.sourceBitmap ?: return
        viewModelScope.launch {
            val rotated = withContext(Dispatchers.Default) {
                ImagePerspectiveProcessor.rotate90(current)
            }
            _nidState.update {
                it.copy(
                    sourceBitmap = rotated,
                    cropQuad = ImagePerspectiveProcessor.CropQuad()
                )
            }
        }
    }

    fun toggleNidEnhance() {
        _nidState.update { it.copy(enhanceEnabled = !it.enhanceEnabled) }
    }

    fun setNidBarcodeOnlyMode(enabled: Boolean) {
        _nidState.update { state ->
            val clearStaleBarcodeResult = !enabled && state.sourceBitmap == null && state.nidData != null
            state.copy(
                barcodeOnlyMode = enabled,
                barcodeScanError = null,
                nidData = if (clearStaleBarcodeResult) null else state.nidData,
                preDecodedBarcodeText = if (clearStaleBarcodeResult) "" else state.preDecodedBarcodeText,
                preDecodedBarcodeFormat = if (clearStaleBarcodeResult) "" else state.preDecodedBarcodeFormat
            )
        }
    }

    fun onNidBarcodeDetected(result: ScannedCodeResult) {
        if (_nidState.value.nidData != null && _nidState.value.barcodeOnlyMode) return
        val prefs = preferences.value
        feedbackManager.triggerScanFeedback(prefs.vibrateOnScan, prefs.beepOnScan)
        val parsed = result.nidData ?: com.example.scanner.nid.BangladeshNidParser.parse(
            ocrText = "",
            barcodeText = result.rawValue,
            barcodeFormat = result.format.displayName
        )
        _nidState.update {
            it.copy(
                nidData = parsed.copy(
                    rawBarcodeText = parsed.rawBarcodeText.ifBlank { result.rawValue },
                    barcodeFormat = parsed.barcodeFormat.ifBlank { result.format.displayName }
                ),
                usedBengaliEngine = false,
                isScanningBarcodeImage = false,
                barcodeScanError = null,
                nidSavedNotice = false,
                preDecodedBarcodeText = result.rawValue,
                preDecodedBarcodeFormat = result.format.displayName
            )
        }
    }

    fun scanNidBarcodeFromUri(uri: Uri, notFoundMessage: String) {
        viewModelScope.launch {
            _nidState.update { it.copy(isScanningBarcodeImage = true, barcodeScanError = null) }
            try {
                val results = barcodeScanner.scanImageUri(
                    context = app,
                    uri = uri,
                    mode = ScanMode.NID_BARCODE,
                    tryCardStrips = true
                )
                val first = results.firstOrNull()?.result
                if (first != null) {
                    onNidBarcodeDetected(first)
                } else {
                    _nidState.update {
                        it.copy(
                            isScanningBarcodeImage = false,
                            barcodeScanError = notFoundMessage
                        )
                    }
                }
            } catch (_: Exception) {
                _nidState.update {
                    it.copy(
                        isScanningBarcodeImage = false,
                        barcodeScanError = notFoundMessage
                    )
                }
            }
        }
    }

    fun clearNidBarcodeError() {
        _nidState.update { it.copy(barcodeScanError = null) }
    }

    fun clearNidSession() {
        _nidState.update {
            it.copy(
                sourceBitmap = null,
                nidData = null,
                nidSavedNotice = false,
                isScanningBarcodeImage = false,
                barcodeScanError = null,
                preDecodedBarcodeText = "",
                preDecodedBarcodeFormat = ""
            )
        }
    }

    fun runNidExtraction() {
        val state = _nidState.value
        val source = state.sourceBitmap ?: return
        val quad = state.cropQuad
        val enhance = state.enhanceEnabled
        val liveBarcode = state.preDecodedBarcodeText
        val liveBarcodeFormat = state.preDecodedBarcodeFormat

        viewModelScope.launch {
            _nidState.update { it.copy(isProcessing = true, nidSavedNotice = false) }
            try {
                val output = withContext(Dispatchers.Default) {
                    val warped = if (quad.isFullFrame()) {
                        source
                    } else {
                        ImagePerspectiveProcessor.warpPerspective(source, quad)
                    }
                    try {
                        // Pass clean un-enhanced bitmap so barcodes stay sharp & OCR enhances at most once
                        ocrEngine.analyzeNidCard(
                            rawCardBitmap = warped,
                            barcodeScanner = barcodeScanner,
                            enhanceForOcr = enhance,
                            preDecodedBarcodeText = liveBarcode,
                            preDecodedBarcodeFormat = liveBarcodeFormat
                        )
                    } finally {
                        if (warped !== source && !warped.isRecycled) warped.recycle()
                    }
                }
                val prefs = preferences.value
                feedbackManager.triggerScanFeedback(prefs.vibrateOnScan, prefs.beepOnScan)
                _nidState.update {
                    it.copy(
                        isProcessing = false,
                        nidData = output.nidData,
                        usedBengaliEngine = output.usedBengaliEngine,
                        bengaliPackInstalled = ocrEngine.isBengaliPackInstalled()
                    )
                }
            } catch (_: Exception) {
                _nidState.update {
                    it.copy(
                        isProcessing = false,
                        nidData = BangladeshNidData()
                    )
                }
            }
        }
    }

    fun updateNidField(transform: (BangladeshNidData) -> BangladeshNidData) {
        _nidState.update { state ->
            val current = state.nidData ?: BangladeshNidData()
            state.copy(nidData = transform(current), nidSavedNotice = false)
        }
    }

    fun saveNidEncrypted() {
        val data = _nidState.value.nidData ?: return
        viewModelScope.launch {
            historyRepo.saveNidRecord(data)
            _nidState.update { it.copy(nidSavedNotice = true) }
        }
    }

    fun downloadBengaliOcrPack() {
        if (_nidState.value.isDownloadingPack) return
        viewModelScope.launch {
            _nidState.update { it.copy(isDownloadingPack = true, packDownloadProgress = 0f, packError = null) }
            val result = ocrEngine.downloadLanguagePack { progress ->
                _nidState.update { it.copy(packDownloadProgress = progress) }
            }
            _nidState.update {
                it.copy(
                    isDownloadingPack = false,
                    bengaliPackInstalled = ocrEngine.isBengaliPackInstalled(),
                    packError = result.exceptionOrNull()?.localizedMessage
                )
            }
        }
    }

    // --- History actions ---

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun toggleFavorite(item: ScanHistoryItem) {
        viewModelScope.launch {
            historyRepo.toggleFavorite(item.id, item.isFavorite)
        }
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch {
            historyRepo.deleteById(id)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            historyRepo.clearAll()
        }
    }

    fun buildExportJson(): String = historyRepo.buildExportJson(allHistory.value)
    fun buildExportCsv(): String = historyRepo.buildExportCsv(allHistory.value)

    // --- Settings actions ---

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    fun setLanguage(language: AppLanguage) = viewModelScope.launch { prefsRepo.setLanguage(language) }
    fun setVibrate(enabled: Boolean) = viewModelScope.launch { prefsRepo.setVibrateOnScan(enabled) }
    fun setBeep(enabled: Boolean) = viewModelScope.launch { prefsRepo.setBeepOnScan(enabled) }
    fun setAutoZoom(enabled: Boolean) = viewModelScope.launch { prefsRepo.setAutoZoomEnabled(enabled) }
    fun setAutoSaveHistory(enabled: Boolean) = viewModelScope.launch { prefsRepo.setAutoSaveHistory(enabled) }
    fun setEncryptAllHistory(enabled: Boolean) = viewModelScope.launch { prefsRepo.setEncryptAllHistory(enabled) }

    fun deleteAllPersonalData() {
        viewModelScope.launch {
            historyRepo.clearAll()
            prefsRepo.resetAll()
            clearNidSession()
            // Clear temporary cache files (exports / captures)
            withContext(Dispatchers.IO) {
                app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
    }
}
