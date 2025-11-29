package com.sfm.smartfilemanager.sync

sealed class SyncStatus {
    data class Queued(val fileId: String, val fileName: String) : SyncStatus()
    data class Processing(val fileId: String, val fileName: String, val progress: Int) : SyncStatus()
    data class Uploading(val fileId: String, val fileName: String, val progress: Int, val speed: String) : SyncStatus()
    data class Completed(val fileId: String, val fileName: String, val timestamp: Long) : SyncStatus()
    data class Failed(val fileId: String, val fileName: String, val error: String) : SyncStatus()
    data class Paused(val fileId: String, val fileName: String) : SyncStatus()
}