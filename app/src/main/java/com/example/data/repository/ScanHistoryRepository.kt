package com.example.data.repository

import com.example.data.local.ScanHistoryDao
import com.example.data.local.ScanHistoryEntity
import com.example.data.security.CryptoManager
import com.example.domain.model.BangladeshNidData
import com.example.domain.model.BarcodeFormatType
import com.example.domain.model.ScanHistoryItem
import com.example.domain.model.ScannedCodeResult
import com.example.domain.model.SmartContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ScanHistoryRepository(private val dao: ScanHistoryDao) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    val historyItems: Flow<List<ScanHistoryItem>> = dao.observeAll().map { entities ->
        entities.map { entity ->
            val rawDecrypted = if (entity.isEncrypted) CryptoManager.decrypt(entity.rawContent) else entity.rawContent
            val titleDecrypted = if (entity.isEncrypted) CryptoManager.decrypt(entity.displayTitle) else entity.displayTitle
            val detailsDecrypted = if (entity.isEncrypted && entity.detailsJson.isNotBlank()) {
                CryptoManager.decrypt(entity.detailsJson)
            } else {
                entity.detailsJson
            }
            ScanHistoryItem(
                id = entity.id,
                rawValue = rawDecrypted,
                displayTitle = titleDecrypted,
                format = runCatching { BarcodeFormatType.valueOf(entity.formatName) }.getOrDefault(BarcodeFormatType.UNKNOWN),
                contentType = runCatching { SmartContentType.valueOf(entity.contentTypeName) }.getOrDefault(SmartContentType.PLAIN_TEXT),
                timestampMillis = entity.timestampMillis,
                isFavorite = entity.isFavorite,
                isEncrypted = entity.isEncrypted,
                detailsJson = detailsDecrypted
            )
        }
    }

    suspend fun saveScan(result: ScannedCodeResult, encryptPayload: Boolean): Long = withContext(Dispatchers.IO) {
        val shouldEncrypt = encryptPayload || result.contentType == SmartContentType.NID_SMART_CARD
        val detailsJson = result.nidData?.let { json.encodeToString(it) }.orEmpty()
        val storedRaw = if (shouldEncrypt) CryptoManager.encrypt(result.rawValue) else result.rawValue
        val storedTitle = if (shouldEncrypt) CryptoManager.encrypt(result.displayTitle) else result.displayTitle
        val storedDetails = if (shouldEncrypt && detailsJson.isNotBlank()) CryptoManager.encrypt(detailsJson) else detailsJson

        dao.insert(
            ScanHistoryEntity(
                rawContent = storedRaw,
                displayTitle = storedTitle,
                formatName = result.format.name,
                contentTypeName = result.contentType.name,
                timestampMillis = result.timestampMillis,
                isFavorite = false,
                isEncrypted = shouldEncrypt,
                detailsJson = storedDetails
            )
        )
    }

    suspend fun saveNidRecord(nidData: BangladeshNidData): Long = withContext(Dispatchers.IO) {
        val summary = nidData.toSummaryString().ifBlank { "Bangladesh NID Record" }
        val title = nidData.nameEnglish.ifBlank { nidData.nameBangla.ifBlank { nidData.nidNumber.ifBlank { "NID Card" } } }
        val details = json.encodeToString(nidData)

        dao.insert(
            ScanHistoryEntity(
                rawContent = CryptoManager.encrypt(summary),
                displayTitle = CryptoManager.encrypt(title),
                formatName = BarcodeFormatType.NID_OCR.name,
                contentTypeName = SmartContentType.NID_SMART_CARD.name,
                timestampMillis = System.currentTimeMillis(),
                isFavorite = false,
                isEncrypted = true,
                detailsJson = CryptoManager.encrypt(details)
            )
        )
    }

    suspend fun toggleFavorite(id: Long, currentFavorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(id, !currentFavorite)
    }

    suspend fun deleteById(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteById(id)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    fun buildExportJson(items: List<ScanHistoryItem>): String {
        val exportList = items.map { item ->
            ExportRecord(
                id = item.id,
                title = item.displayTitle,
                format = item.format.displayName,
                contentType = item.contentType.displayName,
                rawValue = item.rawValue,
                timestampMillis = item.timestampMillis,
                isFavorite = item.isFavorite,
                wasEncryptedAtRest = item.isEncrypted
            )
        }
        return json.encodeToString(exportList)
    }

    fun buildExportCsv(items: List<ScanHistoryItem>): String {
        val sb = StringBuilder()
        sb.appendLine("id,timestamp_ms,format,content_type,favorite,encrypted,title,raw_value")
        for (item in items) {
            sb.append(item.id).append(',')
                .append(item.timestampMillis).append(',')
                .append(csvEscape(item.format.displayName)).append(',')
                .append(csvEscape(item.contentType.displayName)).append(',')
                .append(item.isFavorite).append(',')
                .append(item.isEncrypted).append(',')
                .append(csvEscape(item.displayTitle)).append(',')
                .append(csvEscape(item.rawValue)).append('\n')
        }
        return sb.toString()
    }

    private fun csvEscape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    @kotlinx.serialization.Serializable
    private data class ExportRecord(
        val id: Long,
        val title: String,
        val format: String,
        val contentType: String,
        val rawValue: String,
        val timestampMillis: Long,
        val isFavorite: Boolean,
        val wasEncryptedAtRest: Boolean
    )
}
