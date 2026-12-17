package com.example

import android.app.Application
import com.example.data.local.SmartScanDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.ScanHistoryRepository
import com.example.scanner.barcode.UniversalBarcodeScanner
import com.example.scanner.nid.BengaliOcrEngine
import com.example.util.FeedbackManager

class SmartScanApp : Application() {
    val database: SmartScanDatabase by lazy { SmartScanDatabase.getInstance(this) }
    val historyRepository: ScanHistoryRepository by lazy {
        ScanHistoryRepository(database.scanHistoryDao())
    }
    val preferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(this)
    }
    val barcodeScanner: UniversalBarcodeScanner by lazy { UniversalBarcodeScanner() }
    val bengaliOcrEngine: BengaliOcrEngine by lazy { BengaliOcrEngine(this) }
    val feedbackManager: FeedbackManager by lazy { FeedbackManager(this) }
}
