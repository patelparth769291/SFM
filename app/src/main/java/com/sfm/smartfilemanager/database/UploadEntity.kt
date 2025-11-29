package com.sfm.smartfilemanager.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "upload_queue")
data class UploadEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val fileId: String,
    val filePath: String,
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
    val addedTimestamp: Long,
    val status: String,
    val progress: Int = 0,
    val uploadedBytes: Long = 0,
    val uploadSpeed: String = "",
    val retryCount: Int = 0,
    val uploadId: String? = null,
    val offset: Long = 0,
    val checksum: String? = null,
    val encrypted: Boolean = false,
    val metadata: String? = null,  // ← Fixed: was 'meta'
    val lastModifiedTimestamp: Long = System.currentTimeMillis()
)