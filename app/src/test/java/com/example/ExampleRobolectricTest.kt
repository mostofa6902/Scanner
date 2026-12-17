package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SmartScanDatabase
import com.example.data.repository.ScanHistoryRepository
import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.BangladeshNidData
import com.example.domain.model.BarcodeFormatType
import com.example.localization.EnglishStrings
import com.example.localization.LocalAppStrings
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.SmartScanTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Smart Scan", appName)
    }

    @Test
    fun `room repository saves and reads scan and nid records`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SmartScanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ScanHistoryRepository(db.scanHistoryDao())
            val qrResult = SmartContentClassifier.classify("https://example.org", BarcodeFormatType.QR_CODE)
            repo.saveScan(qrResult, encryptPayload = false)

            val nidData = BangladeshNidData(
                nameEnglish = "NADIA ISLAM",
                nidNumber = "123 456 7890",
                dateOfBirth = "01 Jan 1998"
            )
            repo.saveNidRecord(nidData)

            val items = repo.historyItems.first()
            assertEquals(2, items.size)
            assertTrue(items.any { it.displayTitle == "NADIA ISLAM" && it.isEncrypted })
            assertTrue(items.any { it.rawValue == "https://example.org" })
        } finally {
            db.close()
        }
    }

    @Test
    fun `home screen renders core scanning actions`() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides EnglishStrings) {
                SmartScanTheme {
                    HomeScreen(
                        recentHistory = emptyList(),
                        autoZoomEnabled = true,
                        isResultOpen = false,
                        onOpenScanner = {},
                        onOpenNidScanner = {},
                        onOpenHistory = {},
                        onOpenSettings = {},
                        onGalleryImagePicked = {},
                        onLivePreviewDetected = {},
                        onHistoryItemClick = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_big_scan_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_nid_card_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_list").performScrollToNode(hasTestTag("home_qr_scanner_button"))
        composeTestRule.onNodeWithTag("home_qr_scanner_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_barcode_scanner_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_list").performScrollToNode(hasTestTag("home_gallery_scanner_button"))
        composeTestRule.onNodeWithTag("home_gallery_scanner_button").assertIsDisplayed()
    }
}
