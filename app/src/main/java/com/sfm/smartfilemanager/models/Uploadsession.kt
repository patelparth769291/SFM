package com.sfm.smartfilemanager.models

data class UploadSession(
    val uploadId: String,
    val fileName: String,
    val fileSize: Long,
    val offset: Long,
    val serverUploadId: String,
    val timestamp: Long = System.currentTimeMillis()
)