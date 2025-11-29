package com.sfm.smartfilemanager.sync

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sfm.smartfilemanager.core.SmartFileHandler
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.network.UploadRepository
import com.sfm.smartfilemanager.policy.FilePolicyConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File

/**
 * Adapter to integrate SmartFileHandler with upload system
 * Implements observer pattern for sync status
 */
class SyncEngineAdapter(
    private val context: Context,
    policyConfig: FilePolicyConfig = FilePolicyConfig()
) : SyncEngine {

    companion object {
        private const val TAG = "SyncEngineAdapter"
    }

    private val fileHandler = SmartFileHandler(context, policyConfig)
    private val uploadRepository = UploadRepository(context)
    private val database = UploadDatabase.getInstance(context)

    override suspend fun addToSyncQueue(file: File) {
        try {
            Log.d(TAG, "Adding file to sync queue: ${file.name}")

            // Process file through smart handler
            fileHandler.processFile(file).onSuccess { processedFile ->
                Log.d(TAG, "File processed, ready for upload: ${file.name}")
                Log.d(TAG, processedFile.getSummary())
            }.onFailure { error ->
                Log.e(TAG, "Failed to process file: ${file.name}", error)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error adding file to sync queue", e)
        }
    }

    override fun observeSyncStatus(): Flow<SyncStatus> = flow {
        database.uploadDao().getAllUploads().collect { uploads ->
            uploads.forEach { upload ->
                val status = when (upload.status) {
                    "pending" -> SyncStatus.Queued(upload.fileId, upload.fileName)
                    "uploading" -> SyncStatus.Uploading(
                        upload.fileId,
                        upload.fileName,
                        upload.progress,
                        upload.uploadSpeed
                    )
                    "completed" -> SyncStatus.Completed(
                        upload.fileId,
                        upload.fileName,
                        upload.lastModifiedTimestamp
                    )
                    "failed" -> SyncStatus.Failed(
                        upload.fileId,
                        upload.fileName,
                        "Upload failed"
                    )
                    "paused" -> SyncStatus.Paused(upload.fileId, upload.fileName)
                    else -> SyncStatus.Queued(upload.fileId, upload.fileName)
                }
                emit(status)
            }
        }
    }

    override suspend fun pauseSync() {
        Log.d(TAG, "Pausing all uploads")
        val uploads = database.uploadDao().getPendingUploads()
        uploads.forEach { upload ->
            database.uploadDao().updateStatus(upload.fileId, "paused")
        }
    }

    override suspend fun resumeSync() {
        Log.d(TAG, "Resuming uploads")
        val uploads = database.uploadDao().getPendingUploads()
        uploads.forEach { upload ->
            database.uploadDao().updateStatus(upload.fileId, "pending")
        }
    }

    override suspend fun cancelSync(fileId: String) {
        Log.d(TAG, "Cancelling upload: $fileId")
        database.uploadDao().deleteByFileId(fileId)
    }
}