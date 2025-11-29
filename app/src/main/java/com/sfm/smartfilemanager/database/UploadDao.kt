package com.sfm.smartfilemanager.database

import androidx.lifecycle.LiveData
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface UploadDao {

    @Query("SELECT * FROM upload_queue ORDER BY addedTimestamp DESC")
    fun getAllUploads(): Flow<List<UploadEntity>>

    @Query("SELECT * FROM upload_queue ORDER BY addedTimestamp DESC")
    fun getAllUploadsLiveData(): LiveData<List<UploadEntity>>

    @Query("SELECT * FROM upload_queue WHERE status IN ('pending', 'paused') ORDER BY addedTimestamp ASC")
    suspend fun getPendingUploads(): List<UploadEntity>

    @Query("SELECT * FROM upload_queue WHERE status = 'failed' AND retryCount < 3 ORDER BY addedTimestamp ASC")
    suspend fun getFailedUploads(): List<UploadEntity>

    @Query("SELECT * FROM upload_queue WHERE fileId = :fileId LIMIT 1")
    suspend fun getUploadByFileId(fileId: String): UploadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(upload: UploadEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(uploads: List<UploadEntity>)

    @Update
    suspend fun update(upload: UploadEntity)

    @Delete
    suspend fun delete(upload: UploadEntity)

    @Query("DELETE FROM upload_queue WHERE fileId = :fileId")
    suspend fun deleteByFileId(fileId: String)

    @Query("DELETE FROM upload_queue WHERE status = 'completed'")
    suspend fun deleteCompleted()

    @Query("DELETE FROM upload_queue")
    suspend fun deleteAll()

    @Query("UPDATE upload_queue SET status = :status WHERE fileId = :fileId")
    suspend fun updateStatus(fileId: String, status: String)

    @Query("UPDATE upload_queue SET progress = :progress, uploadedBytes = :uploadedBytes, uploadSpeed = :speed, lastModifiedTimestamp = :timestamp WHERE fileId = :fileId")
    suspend fun updateProgress(fileId: String, progress: Int, uploadedBytes: Long, speed: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE upload_queue SET retryCount = retryCount + 1 WHERE fileId = :fileId")
    suspend fun incrementRetryCount(fileId: String)

    @Query("UPDATE upload_queue SET uploadId = :uploadId, offset = :offset WHERE fileId = :fileId")
    suspend fun updateUploadSession(fileId: String, uploadId: String, offset: Long)

    @Query("SELECT COUNT(*) FROM upload_queue WHERE status = 'uploading'")
    suspend fun getActiveUploadCount(): Int

    @Query("SELECT COUNT(*) FROM upload_queue WHERE status = 'completed'")
    suspend fun getCompletedUploadCount(): Int
}