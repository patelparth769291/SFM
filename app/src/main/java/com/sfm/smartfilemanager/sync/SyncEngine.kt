package com.sfm.smartfilemanager.sync

import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Interface for sync engines to implement
 * Allows SmartFileHandler to integrate with any sync system
 */
interface SyncEngine {
    suspend fun addToSyncQueue(file: File)
    fun observeSyncStatus(): Flow<SyncStatus>
    suspend fun pauseSync()
    suspend fun resumeSync()
    suspend fun cancelSync(fileId: String)
}