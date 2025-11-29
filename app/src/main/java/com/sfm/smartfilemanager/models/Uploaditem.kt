package com.sfm.smartfilemanager.models

import android.net.Uri

data class UploadItem(
    val id: String,
    val uri: Uri,
    val fileName: String,
    val fileSize: Long,
    val status: UploadStatus = UploadStatus.PENDING,
    val progress: Int = 0,
    val uploadedBytes: Long = 0,
    val uploadSpeed: String = "",
    val uploadId: String? = null,
    val offset: Long = 0
)

enum class UploadStatus {
    PENDING,
    UPLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}