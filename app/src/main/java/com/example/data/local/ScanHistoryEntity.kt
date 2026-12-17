package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "scan_history")
data class ScanHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rawContent: String,
    val displayTitle: String,
    val formatName: String,
    val contentTypeName: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val isEncrypted: Boolean = false,
    val detailsJson: String = ""
)
