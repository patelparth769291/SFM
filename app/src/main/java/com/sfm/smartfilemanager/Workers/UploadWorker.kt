package com.sfm.smartfilemanager.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.models.UploadStatus
import com.sfm.smartfilemanager.network.UploadRepository

/**
 * WorkManager worker for reliable background uploads
 * Survives app restarts and process death
 */
class UploadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "UploadWorker"
        const val KEY_FILE_ID = "file_id"
    }

    private val database = UploadDatabase.getInstance(applicationContext)
    private val repository = UploadRepository(applicationContext)

    override suspend fun doWork(): Result {
        val fileId = inputData.getString(KEY_FILE_ID) ?: return Result.failure()

        Log.d(TAG, "Starting upload work for file: $fileId")

        return try {
            val uploadEntity = database.uploadDao().getUploadByFileId(fileId)
                ?: return Result.failure()

            if (uploadEntity.status == "completed") {
                Log.d(TAG, "File already uploaded: $fileId")
                return Result.success()
            }

            // Update status to uploading
            database.uploadDao().updateStatus(fileId, "uploading")

            val uploadItem = UploadItem(
                id = uploadEntity.fileId,
                uri = android.net.Uri.parse(uploadEntity.filePath),
                fileName = uploadEntity.fileName,
                fileSize = uploadEntity.fileSize,
                status = UploadStatus.UPLOADING,
                uploadId = uploadEntity.uploadId,
                offset = uploadEntity.offset
            )

            var uploadSuccess = false

            repository.uploadFile(
                item = uploadItem,
                onProgress = { progress, uploaded, speed ->
                    // Update progress in database
                    kotlinx.coroutines.runBlocking {
                        database.uploadDao().updateProgress(
                            fileId,
                            progress,
                            uploaded,
                            speed
                        )
                    }
                },
                onComplete = {
                    uploadSuccess = true
                    Log.d(TAG, "Upload completed: $fileId")
                },
                onError = { error ->
                    Log.e(TAG, "Upload failed: $fileId - $error")
                }
            )

            if (uploadSuccess) {
                database.uploadDao().updateStatus(fileId, "completed")
                Result.success()
            } else {
                database.uploadDao().incrementRetryCount(fileId)
                database.uploadDao().updateStatus(fileId, "failed")
                Result.retry()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in upload worker", e)
            Result.retry()
        }
    }
}