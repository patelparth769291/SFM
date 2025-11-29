package com.sfm.smartfilemanager.viewmodel

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.models.UploadStatus
import com.sfm.smartfilemanager.network.UploadRepository
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class MainUiState {
    object Loading : MainUiState()
    object Ready : MainUiState()
}

class UploadViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = UploadRepository(application)
    private val database = UploadDatabase.getInstance(application)

    private val _uploadList = MutableLiveData<List<UploadItem>>(emptyList())
    val uploadList: LiveData<List<UploadItem>> = _uploadList

    private val _mainUiState = MutableLiveData<MainUiState>(MainUiState.Loading)
    val mainUiState: LiveData<MainUiState> = _mainUiState

    init {
        // Load uploads from database and sync with UI
        loadUploadsFromDatabase()
    }

    private fun loadUploadsFromDatabase() {
        viewModelScope.launch {
            try {
                // Collect from Flow continuously - updates UI whenever database changes
                database.uploadDao().getAllUploads().collect { entities ->
                    android.util.Log.d("UploadViewModel", "Database updated: ${entities.size} files")
                    val items = entities.map { entity ->
                        // Reconstruct Uri from stored filePath (which contains the Uri string)
                        val uri = try {
                            Uri.parse(entity.filePath)
                        } catch (e: Exception) {
                            Uri.EMPTY
                        }
                        
                        UploadItem(
                            id = entity.fileId,
                            uri = uri,  // Use reconstructed Uri
                            fileName = entity.fileName,
                            fileSize = entity.fileSize,
                            progress = entity.progress,
                            uploadedBytes = entity.uploadedBytes,
                            uploadSpeed = entity.uploadSpeed ?: "",
                            status = when (entity.status) {
                                "completed" -> UploadStatus.COMPLETED
                                "uploading" -> UploadStatus.UPLOADING
                                "paused" -> UploadStatus.PAUSED
                                "failed" -> UploadStatus.FAILED
                                else -> UploadStatus.PENDING
                            }
                        )
                    }
                    _uploadList.postValue(items)
                }
            } catch (e: Exception) {
                // Fallback to empty list if database error
                android.util.Log.e("UploadViewModel", "Database error: ${e.message}")
                _uploadList.postValue(emptyList())
            }
        }
    }

    fun setUiState(state: MainUiState) {
        _mainUiState.postValue(state)
    }

    fun addUpload(item: UploadItem) {
        viewModelScope.launch {
            try {
                // Store the Uri string for later retrieval during upload
                val uriString = item.uri.toString()
                
                // Save to database for persistence
                val entity = com.sfm.smartfilemanager.database.UploadEntity(
                    fileId = item.id,
                    filePath = uriString,  // Store Uri string, not file path
                    fileName = item.fileName,
                    fileSize = item.fileSize,
                    mimeType = getMimeType(item.fileName),
                    addedTimestamp = System.currentTimeMillis(),
                    status = "pending",
                    progress = 0,
                    uploadedBytes = 0
                )
                database.uploadDao().insert(entity)
                android.util.Log.d("UploadViewModel", "Added to database: ${item.fileName} (Uri: $uriString)")
                // Note: UI will be updated automatically by Flow collection
            } catch (e: Exception) {
                android.util.Log.e("UploadViewModel", "Error adding upload: ${e.message}")
            }
        }
    }
    
    private fun getMimeType(fileName: String): String {
        return when {
            fileName.endsWith(".jpg") || fileName.endsWith(".jpeg") -> "image/jpeg"
            fileName.endsWith(".png") -> "image/png"
            fileName.endsWith(".mp4") -> "video/mp4"
            fileName.endsWith(".mp3") -> "audio/mpeg"
            fileName.endsWith(".wav") -> "audio/wav"
            fileName.endsWith(".db") -> "application/octet-stream"
            else -> "application/octet-stream"
        }
    }

    fun startUpload(item: UploadItem) {
        viewModelScope.launch {
            updateItemStatus(item.id, UploadStatus.UPLOADING)
            
            // Show encryption notification on main thread
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    getApplication(),
                    "[*] Encrypting: ${item.fileName}\nAlgorithm: AES-256-GCM",
                    Toast.LENGTH_SHORT
                ).show()
            }

            repository.uploadFile(
                item = item.copy(status = UploadStatus.UPLOADING),
                onProgress = { progress, uploaded, speed ->
                    updateItemProgress(item.id, progress, uploaded, speed)
                },
                onComplete = {
                    updateItemStatus(item.id, UploadStatus.COMPLETED)
                    cleanupTempFile(item.uri)
                    // Show completion notification
                    viewModelScope.launch(Dispatchers.Main) {
                        Toast.makeText(
                            getApplication(),
                            "[OK] Upload complete: ${item.fileName}\n[*] Encryption applied: AES-256-GCM",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onError = { error ->
                    android.util.Log.e("UploadViewModel", "Upload error: $error")
                    
                    // Handle different error types
                    if (error.contains("paused", ignoreCase = true)) {
                        // Don't mark as failed, keep as paused
                        updateItemStatus(item.id, UploadStatus.PAUSED)
                    } else if (error.contains("re-select", ignoreCase = true) || error.contains("Permission Denial", ignoreCase = true)) {
                        // File access lost - need user action
                        updateItemStatus(item.id, UploadStatus.FAILED)
                        viewModelScope.launch(Dispatchers.Main) {
                            Toast.makeText(
                                getApplication(),
                                "[X] File access lost: ${item.fileName}\nPlease remove and re-select this file from picker",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } else if (error.contains("storage", ignoreCase = true) || error.contains("ENOSPC", ignoreCase = true)) {
                        // Storage issue
                        updateItemStatus(item.id, UploadStatus.FAILED)
                        viewModelScope.launch(Dispatchers.Main) {
                            Toast.makeText(
                                getApplication(),
                                "[X] Insufficient storage space\nFree up device space and retry",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } else {
                        // Network or other resumable error
                        updateItemStatus(item.id, UploadStatus.FAILED)
                        viewModelScope.launch(Dispatchers.Main) {
                            Toast.makeText(
                                getApplication(),
                                "[!] Upload interrupted: ${item.fileName}\nTap retry to resume from ${item.progress}%",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            )
        }
    }

    fun pauseUpload(item: UploadItem) {
        android.util.Log.d("UploadViewModel", "Pausing upload: ${item.fileName}")
        repository.pauseUpload(item.id)
        // Update status after pause is confirmed
        viewModelScope.launch {
            kotlinx.coroutines.delay(500)  // Small delay to ensure pause is registered
            updateItemStatus(item.id, UploadStatus.PAUSED)
        }
    }

    fun retryUpload(item: UploadItem) {
        android.util.Log.d("UploadViewModel", "Retrying upload: ${item.fileName}")
        viewModelScope.launch {
            // Clear pause/cancel flag first
            repository.resumeUpload(item.id)
            // Update status to UPLOADING immediately for UI sync
            updateItemStatus(item.id, UploadStatus.UPLOADING)
            // Small delay to ensure status is updated
            kotlinx.coroutines.delay(200)
            // Then start upload
            startUpload(item)
        }
    }

    fun cancelUpload(item: UploadItem) {
        repository.cancelUpload(item.id)
        viewModelScope.launch {
            database.uploadDao().deleteByFileId(item.id)
        }
    }

    fun clearAllUploads() {
        viewModelScope.launch {
            database.uploadDao().deleteAll()
        }
    }

    fun uploadAll() {
        _uploadList.value?.filter { it.status == UploadStatus.PENDING }?.forEach { item ->
            startUpload(item)
        }
    }

    fun pauseAll() {
        _uploadList.value?.filter { it.status == UploadStatus.UPLOADING }?.forEach { item ->
            pauseUpload(item)
        }
    }

    private fun updateItemStatus(itemId: String, status: UploadStatus) {
        viewModelScope.launch {
            database.uploadDao().updateStatus(itemId, status.name.lowercase())
        }
    }

    private fun updateItemProgress(itemId: String, progress: Int, uploaded: Long, speed: String) {
        viewModelScope.launch {
            database.uploadDao().updateProgress(itemId, progress, uploaded, speed)
        }
    }

    private fun cleanupTempFile(uri: android.net.Uri?) {
        // Cleanup temp files from cache
        if (uri != null) {
            viewModelScope.launch {
                try {
                    val context = getApplication<android.app.Application>()
                    val cacheDir = context.cacheDir
                    cacheDir.listFiles()?.forEach { file ->
                        if (file.name.startsWith("upload") && file.name.endsWith("tmp")) {
                            file.delete()
                        }
                    }
                } catch (e: Exception) {
                    // Silently ignore cleanup errors
                }
            }
        }
    }
}