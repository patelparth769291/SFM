package com.sfm.smartfilemanager.queue

import android.content.Context
import android.util.Log
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.database.UploadEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import java.util.UUID

/**
 * Offline Queue Manager
 * Handles queuing, retry logic, and smart scheduling for uploads
 */
class OfflineQueueManager(private val context: Context) {

    companion object {
        private const val TAG = "OfflineQueueManager"
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 2000L
    }

    private val database = UploadDatabase.getInstance(context)
    private val uploadDao = database.uploadDao()

    /**
     * Add file to offline queue
     */
    suspend fun addToQueue(
        filePath: String,
        fileName: String,
        fileSize: Long,
        mimeType: String,
        metadata: String? = null
    ): Result<String> {
        return try {
            val fileId = UUID.randomUUID().toString()
            val entity = UploadEntity(
                fileId = fileId,
                filePath = filePath,
                fileName = fileName,
                fileSize = fileSize,
                mimeType = mimeType,
                addedTimestamp = System.currentTimeMillis(),
                status = "pending",
                metadata = metadata,
                encrypted = false
            )

            uploadDao.insert(entity)
            Log.d(TAG, "File added to queue: $fileName (ID: $fileId)")
            Result.success(fileId)
        } catch (e: Exception) {
            Log.e(TAG, "Error adding file to queue", e)
            Result.failure(e)
        }
    }

    /**
     * Get next file to upload
     */
    suspend fun getNextFileToUpload(): UploadEntity? {
        return try {
            val pending = uploadDao.getPendingUploads()
            pending.firstOrNull()?.also {
                Log.d(TAG, "Next file to upload: ${it.fileName}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting next file", e)
            null
        }
    }

    /**
     * Mark file as uploading
     */
    suspend fun markAsUploading(fileId: String): Result<Unit> {
        return try {
            uploadDao.updateStatus(fileId, "uploading")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error marking file as uploading", e)
            Result.failure(e)
        }
    }

    /**
     * Mark file as completed
     */
    suspend fun markAsCompleted(fileId: String): Result<Unit> {
        return try {
            uploadDao.updateStatus(fileId, "completed")
            Log.d(TAG, "File marked as completed: $fileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error marking file as completed", e)
            Result.failure(e)
        }
    }

    /**
     * Mark file as failed and handle retry
     */
    suspend fun markAsFailed(fileId: String): Result<Boolean> {
        return try {
            val upload = uploadDao.getUploadByFileId(fileId)
            if (upload != null && upload.retryCount < MAX_RETRIES) {
                uploadDao.incrementRetryCount(fileId)
                uploadDao.updateStatus(fileId, "pending")
                Log.d(TAG, "File marked for retry: $fileId (attempt ${upload.retryCount + 1}/$MAX_RETRIES)")
                Result.success(true) // Should retry
            } else {
                uploadDao.updateStatus(fileId, "failed")
                Log.d(TAG, "File marked as failed (no more retries): $fileId")
                Result.success(false) // No retry
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error marking file as failed", e)
            Result.failure(e)
        }
    }

    /**
     * Mark file as paused
     */
    suspend fun markAsPaused(fileId: String): Result<Unit> {
        return try {
            uploadDao.updateStatus(fileId, "paused")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Update upload progress
     */
    suspend fun updateProgress(
        fileId: String,
        progress: Int,
        uploadedBytes: Long,
        speed: String
    ): Result<Unit> {
        return try {
            uploadDao.updateProgress(fileId, progress, uploadedBytes, speed)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating progress", e)
            Result.failure(e)
        }
    }

    /**
     * Update upload session info
     */
    suspend fun updateUploadSession(
        fileId: String,
        uploadId: String,
        offset: Long
    ): Result<Unit> {
        return try {
            uploadDao.updateUploadSession(fileId, uploadId, offset)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Get all pending uploads
     */
    suspend fun getPendingUploads(): List<UploadEntity> {
        return try {
            uploadDao.getPendingUploads()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting pending uploads", e)
            emptyList()
        }
    }

    /**
     * Get failed uploads eligible for retry
     */
    suspend fun getFailedUploads(): List<UploadEntity> {
        return try {
            uploadDao.getFailedUploads()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting failed uploads", e)
            emptyList()
        }
    }

    /**
     * Observe queue changes
     */
    fun observeQueue(): Flow<List<UploadEntity>> {
        return uploadDao.getAllUploads()
    }

    /**
     * Get queue statistics
     */
    suspend fun getQueueStats(): QueueStats {
        return try {
            val allUploads = getPendingUploads() + getFailedUploads()
            val completedList = try {
                database.uploadDao().getAllUploads().firstOrNull() ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }

            QueueStats(
                pendingCount = allUploads.count { it.status == "pending" },
                uploadingCount = allUploads.count { it.status == "uploading" },
                pausedCount = allUploads.count { it.status == "paused" },
                failedCount = allUploads.count { it.status == "failed" && it.retryCount >= MAX_RETRIES },
                completedCount = completedList.size,
                totalSize = allUploads.sumOf { it.fileSize },
                uploadedSize = allUploads.sumOf { it.uploadedBytes }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error getting queue stats", e)
            QueueStats()
        }
    }

    /**
     * Remove file from queue
     */
    suspend fun removeFromQueue(fileId: String): Result<Unit> {
        return try {
            uploadDao.deleteByFileId(fileId)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Clear completed uploads
     */
    suspend fun clearCompleted(): Result<Unit> {
        return try {
            uploadDao.deleteCompleted()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * Data class for queue statistics
 */
data class QueueStats(
    val pendingCount: Int = 0,
    val uploadingCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val completedCount: Int = 0,
    val totalSize: Long = 0L,
    val uploadedSize: Long = 0L
) {
    val overallProgress: Int
        get() = if (totalSize > 0) ((uploadedSize * 100) / totalSize).toInt() else 0

    val activeUploads: Int
        get() = pendingCount + uploadingCount

    val remainingSize: Long
        get() = totalSize - uploadedSize
}
