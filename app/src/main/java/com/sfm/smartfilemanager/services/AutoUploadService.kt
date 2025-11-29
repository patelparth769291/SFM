package com.sfm.smartfilemanager.services

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.models.UploadStatus
import com.sfm.smartfilemanager.network.UploadRepository
import kotlinx.coroutines.*
import java.io.File

class AutoUploadService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var repository: UploadRepository
    private lateinit var database: UploadDatabase
    private val fileWatchers = mutableListOf<FileWatcher>()
    private var isUploading = false
    private var networkAvailable = true

    companion object {
        private const val TAG = "AutoUploadService"
        const val CHANNEL_ID = "auto_upload_channel"
        const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, AutoUploadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AutoUploadService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")

        repository = UploadRepository(applicationContext)
        database = UploadDatabase.getInstance(applicationContext)

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification("Auto-upload service started"))

        setupFileWatchers()
        setupNetworkMonitoring()
        startUploadProcessor()
    }

    private fun setupFileWatchers() {
        val watchFolders = listOf(
            File(getExternalFilesDir(null), "DataCollection"),
            File(getExternalFilesDir(null), "Images"),
            File(getExternalFilesDir(null), "Audio"),
            File(getExternalFilesDir(null), "Database")
        )

        watchFolders.forEach { folder ->
            if (!folder.exists()) {
                folder.mkdirs()
                Log.d(TAG, "Created watch folder: ${folder.absolutePath}")
            }

            val watcher = FileWatcher(this, folder) { file ->
                serviceScope.launch {
                    addFileToQueue(file)
                }
            }
            fileWatchers.add(watcher)

            Log.d(TAG, "Watching folder: ${folder.absolutePath}")
        }
    }

    private fun setupNetworkMonitoring() {
        val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        // First check current network status
        val activeNetwork = connectivityManager.activeNetwork
        if (activeNetwork != null) {
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
            if (capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                Log.d(TAG, "Initial network check: Network available")
                networkAvailable = true
            }
        }

        val networkRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        connectivityManager.registerNetworkCallback(networkRequest, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d(TAG, "Network available - callback triggered")
                networkAvailable = true
                updateNotification("Network available - uploading...")
                serviceScope.launch { 
                    delay(1000)  // Small delay to ensure network is stable
                    processUploadQueue() 
                }
            }

            override fun onLost(network: Network) {
                Log.d(TAG, "Network lost - callback triggered")
                networkAvailable = false
                updateNotification("Network lost - waiting...")
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                val isCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                
                Log.d(TAG, "Network capabilities changed: WiFi=$isWifi, Cellular=$isCellular, Internet=$hasInternet")
                
                // Update network availability based on internet capability
                if (hasInternet && !networkAvailable) {
                    networkAvailable = true
                    Log.d(TAG, "Network became available (capability check)")
                    serviceScope.launch { processUploadQueue() }
                }
            }
        })
    }

    private suspend fun addFileToQueue(file: File) {
        try {
            Log.d(TAG, "New file detected: ${file.name}")

            val entity = com.sfm.smartfilemanager.database.UploadEntity(
                fileId = java.util.UUID.randomUUID().toString(),
                filePath = file.absolutePath,
                fileName = file.name,
                fileSize = file.length(),
                mimeType = getMimeType(file),
                addedTimestamp = System.currentTimeMillis(),
                status = "pending"
            )

            database.uploadDao().insert(entity)
            updateNotification("New file added: ${file.name}")

            processUploadQueue()

        } catch (e: Exception) {
            Log.e(TAG, "Error adding file to queue", e)
        }
    }

    private fun startUploadProcessor() {
        serviceScope.launch {
            while (isActive) {
                if (networkAvailable && !isUploading) {
                    processUploadQueue()
                }
                delay(10000) // Check every 10 seconds
            }
        }
    }

    private suspend fun processUploadQueue() {
        if (isUploading || !networkAvailable) return

        isUploading = true

        try {
            val pendingFiles = database.uploadDao().getPendingUploads()

            if (pendingFiles.isEmpty()) {
                updateNotification("No pending uploads")
                return
            }

            Log.d(TAG, "Processing ${pendingFiles.size} pending uploads")
            updateNotification("Uploading ${pendingFiles.size} file(s)")

            // Upload files concurrently (max 3 at a time)
            pendingFiles.chunked(3).forEach { batch ->
                coroutineScope {
                    batch.map { item ->
                        async {
                            uploadFile(item)
                        }
                    }.awaitAll()
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error processing upload queue", e)
        } finally {
            isUploading = false
        }
    }

    private suspend fun uploadFile(item: com.sfm.smartfilemanager.database.UploadEntity) {
        try {
            Log.d(TAG, "Uploading: ${item.fileName}")
            // Update status BEFORE attempting upload for UI sync
            database.uploadDao().updateStatus(item.fileId, "uploading")
            Log.d(TAG, "Status updated to uploading: ${item.fileName}")

            // Verify file path is not empty
            if (item.filePath.isEmpty()) {
                Log.e(TAG, "File path is empty for: ${item.fileName}")
                database.uploadDao().updateStatus(item.fileId, "failed")
                return
            }
            
            // Parse Uri from stored filePath (can be Uri string or file path)
            val uri = if (item.filePath.startsWith("content://") || item.filePath.startsWith("file://")) {
                // It's a Uri string
                try {
                    android.net.Uri.parse(item.filePath)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to parse Uri: ${item.filePath}", e)
                    database.uploadDao().updateStatus(item.fileId, "failed")
                    return
                }
            } else {
                // It's a file path
                val file = File(item.filePath)
                if (!file.exists()) {
                    Log.e(TAG, "File not found: ${item.filePath}")
                    database.uploadDao().updateStatus(item.fileId, "failed")
                    return
                }
                if (!file.canRead()) {
                    Log.e(TAG, "File not readable: ${item.filePath}")
                    database.uploadDao().updateStatus(item.fileId, "failed")
                    return
                }
                android.net.Uri.fromFile(file)
            }

            val uploadItem = UploadItem(
                id = item.fileId,
                uri = uri,
                fileName = item.fileName,
                fileSize = item.fileSize,
                status = UploadStatus.UPLOADING
            )

            repository.uploadFile(
                item = uploadItem,
                onProgress = { progress, uploaded, speed ->
                    serviceScope.launch {
                        database.uploadDao().updateProgress(
                            item.fileId,
                            progress,
                            uploaded,
                            speed
                        )
                        updateNotification("Uploading ${item.fileName}: $progress%")
                    }
                },
                onComplete = {
                    serviceScope.launch {
                        database.uploadDao().updateStatus(item.fileId, "completed")
                        Log.d(TAG, "Upload completed: ${item.fileName}")
                        updateNotification("${item.fileName} uploaded successfully")
                    }
                },
                onError = { error ->
                    serviceScope.launch {
                        database.uploadDao().incrementRetryCount(item.fileId)
                        database.uploadDao().updateStatus(item.fileId, "failed")
                        Log.e(TAG, "Upload failed: ${item.fileName} - $error")
                        updateNotification("Failed: ${item.fileName}")
                    }
                }
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error uploading file", e)
            database.uploadDao().updateStatus(item.fileId, "failed")
        }
    }

    private fun getMimeType(file: File): String {
        return when (file.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "db", "sqlite" -> "application/x-sqlite3"
            else -> "application/octet-stream"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Auto Upload Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Automatic file upload synchronization"
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Smart File Manager")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_upload)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, createNotification(text))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Service destroyed")
        fileWatchers.forEach { it.stop() }  // ← UPDATED: Changed from stopWatching() to stop()
        serviceScope.cancel()
    }
}