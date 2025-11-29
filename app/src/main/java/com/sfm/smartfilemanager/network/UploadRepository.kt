package com.sfm.smartfilemanager.network

import android.content.Context
import android.net.Uri
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.utils.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.selects.select
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import kotlin.math.min
import android.util.Base64
import android.util.Log
import com.sfm.smartfilemanager.security.EncryptionManager

class UploadRepository(private val context: Context) {

    companion object {
        private const val TAG = "UploadRepository"
        // Use 10.0.2.2 for Android emulator to connect to host machine
        // For real device, change to your machine IP (e.g., 192.168.1.100:1080)
        private const val SERVER_URL = "http://10.0.2.2:1080"
        
        // REQUIREMENT 2: Adaptive chunk sizing for large media files (700MB-1GB)
        private const val DEFAULT_CHUNK_SIZE = 5 * 1024 * 1024  // 5MB - better for fluctuating networks
        private const val LARGE_FILE_CHUNK_SIZE = 20 * 1024 * 1024  // 20MB for files > 1GB
        private const val VERY_LARGE_FILE_THRESHOLD = 1024L * 1024 * 1024  // 1GB
        
        private const val TUS_VERSION = "1.0.0"
        
        // REQUIREMENT 3: Enhanced retry for offline-first (more retries for large files)
        private const val MAX_RETRIES = 20  // Aggressive retry for network fluctuations
        private const val INITIAL_RETRY_DELAY = 1000L  // 1 second base delay
        private const val MAX_RETRY_DELAY = 30000L  // 30 second max delay
        
        // Support for large files - NO SIZE LIMIT (10GB+)
        
        // DYNAMIC OPTIMIZATION: Parallel uploads and bandwidth detection
        private const val MIN_CHUNK_SIZE = 1024L * 1024  // 1MB minimum
        private const val MAX_CHUNK_SIZE = 100L * 1024 * 1024  // 100MB maximum
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)  // Reduced for faster failure detection
        .readTimeout(300, java.util.concurrent.TimeUnit.SECONDS)   // 5 minutes for large chunks
        .writeTimeout(300, java.util.concurrent.TimeUnit.SECONDS)  // 5 minutes for large chunks
        .retryOnConnectionFailure(true)  // Enable automatic retry
        .connectionPool(okhttp3.ConnectionPool(5, 5, java.util.concurrent.TimeUnit.MINUTES))  // Connection pooling
        .build()

    private val sessionManager = SessionManager(context)
    private val activeCancellations = mutableSetOf<String>()
    private val upload_sessions = mutableMapOf<String, String>()  // uploadId -> itemId
    private val activeCalls = mutableMapOf<String, Call>()  // itemId -> active OkHttp Call
    private val encryptionManager = EncryptionManager()
    
    // DYNAMIC OPTIMIZATION: Bandwidth tracking
    private val bandwidthHistory = mutableListOf<Float>()  // Moving average of bandwidth
    private var dynamicChunkSize: Long = DEFAULT_CHUNK_SIZE.toLong()
    private var dynamicParallelCount = 2  // Start with 2 parallel, adapt based on bandwidth
    
    init {
        // Clean up any old temp files from previous sessions
        cleanupTempFiles()
    }
    
    private fun cleanupTempFiles() {
        try {
            context.cacheDir.listFiles()?.filter { it.name.startsWith("upload") && it.name.endsWith("tmp") }?.forEach {
                if (it.delete()) {
                    Log.d(TAG, "Cleaned up old temp file: ${it.name}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cleanup temp files: ${e.message}")
        }
    }

    suspend fun uploadFile(
        item: UploadItem,
        onProgress: (progress: Int, uploadedBytes: Long, speed: String) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ): Unit = withContext(Dispatchers.IO) {
        var uploadId: String? = null
        var offset: Long = 0L
        
        try {
            Log.d(TAG, "Starting upload for: ${item.fileName} (Size: ${item.fileSize} bytes)")
            
            // Validate Uri before attempting upload
            if (item.uri == Uri.EMPTY) {
                Log.e(TAG, "Cannot upload ${item.fileName}: Uri is EMPTY")
                onError("Invalid file Uri - Uri.EMPTY")
                return@withContext
            }
            
            // Try to resume from saved session first
            val (savedUploadId, savedOffset) = sessionManager.getSession(item.id)
            uploadId = if (savedUploadId != null && savedOffset > 0) {
                Log.d(TAG, "Resuming upload from saved session: $savedUploadId at offset $savedOffset")
                savedUploadId
            } else {
                item.uploadId ?: createSession(item)
            }
            
            Log.d(TAG, "Upload session ID: $uploadId")
            
            // Track session mapping
            upload_sessions[uploadId] = item.id
            
            // Get current offset from server (or use saved if server fails)
            offset = try {
                val serverOffset = getOffset(uploadId)
                Log.d(TAG, "Server offset: $serverOffset bytes")
                serverOffset
            } catch (e: Exception) {
                Log.w(TAG, "Failed to get server offset, using saved: $savedOffset")
                savedOffset
            }
            
            // Stream directly from URI - no temp file needed
            val fileSize = item.fileSize
            var lastTime = System.currentTimeMillis()
            var lastBytes = offset
            var retryCount = 0

            // REQUIREMENT 2: Use adaptive chunk size for large media files
            val chunkSizeBytes = getAdaptiveChunkSize(fileSize)
            Log.d(TAG, "Chunk size: ${chunkSizeBytes / (1024 * 1024)} MB for ${fileSize / (1024 * 1024)} MB file")

            // Open input stream directly from content URI
            val inputStream = try {
                context.contentResolver.openInputStream(item.uri)
            } catch (_: SecurityException) {
                throw Exception("File access denied. Please re-select the file from picker.")
            } catch (_: Exception) {
                throw Exception("Cannot open file")
            }
            
            if (inputStream == null) {
                throw Exception("Cannot open file - input stream is null")
            }
            
            inputStream.use { stream ->
                stream.skip(offset)

                while (offset < fileSize) {
                    // Check if paused/cancelled before processing chunk
                    if (activeCancellations.contains(item.id)) {
                        Log.w(TAG, "Upload paused/cancelled: ${item.fileName}")
                        sessionManager.saveSession(item.id, uploadId, offset)
                        onError("Upload paused")
                        return@withContext
                    }
                    
                    val chunkSize = min(chunkSizeBytes.toLong(), fileSize - offset).toInt()
                    val chunk = ByteArray(chunkSize)
                    val bytesRead = stream.read(chunk, 0, chunkSize)
                    
                    if (bytesRead == -1) {
                        throw Exception("Unexpected end of stream at offset $offset")
                    }

                    var dataToSend = chunk
                    var ivBase64: String? = null
                    if (true) {
                        // Encrypt per chunk; Java GCM appends tag to ciphertext
                        val enc = encryptionManager.encryptChunk(chunk.copyOf(bytesRead), (offset / chunkSizeBytes).toInt())
                        // IMPORTANT: Prepend IV to encrypted data so server can decrypt
                        // Format: [IV (12 bytes)][EncryptedData + GCM Tag]
                        dataToSend = enc.iv + enc.data  // Kotlin ByteArray concatenation
                        ivBase64 = Base64.encodeToString(enc.iv, Base64.NO_WRAP)  // Also send in header for logging
                    } else {
                        // Use exact bytes read to avoid trailing zeros
                        dataToSend = chunk.copyOf(bytesRead)
                    }

                    val checksum = calculateSHA256(dataToSend)
                    val checksumBase64 = Base64.encodeToString(checksum, Base64.NO_WRAP)

                    try {
                        offset = patchChunk(uploadId, dataToSend, offset, checksumBase64, ivBase64)
                        retryCount = 0  // Reset retry count on success

                        val currentTime = System.currentTimeMillis()
                        val timeDiff = (currentTime - lastTime) / 1000.0
                        val bytesDiff = offset - lastBytes
                        val speed = if (timeDiff > 0) {
                            String.format("%.1f MB/s", bytesDiff / (1024.0 * 1024.0 * timeDiff))
                        } else {
                            "Calculating..."
                        }

                        lastTime = currentTime
                        lastBytes = offset
                        
                        // DYNAMIC OPTIMIZATION: Update bandwidth tracking
                        if (timeDiff > 0) {
                            updateBandwidth(bytesDiff, (timeDiff * 1000).toLong())
                        }

                        val progress = ((offset * 100) / fileSize).toInt()
                        onProgress(progress, offset, speed)

                        sessionManager.saveSession(item.id, uploadId, offset)

                    } catch (e: Exception) {
                        Log.e(TAG, "Error uploading chunk at offset $offset: ${e.message}", e)
                        
                        // Check if this is a pause request
                        if (e.message?.contains("paused", ignoreCase = true) == true) {
                            Log.w(TAG, "Upload paused by user")
                            sessionManager.saveSession(item.id, uploadId, offset)
                            onError("Upload paused")
                            return@withContext
                        }
                        
                        // Save current offset before handling network error
                        sessionManager.saveSession(item.id, uploadId, offset)
                        
                        // Enhanced error handling for network fluctuations
                        val isNetworkError = e is java.net.SocketException || 
                                           e is java.io.IOException || 
                                           e is java.net.SocketTimeoutException || 
                                           e is java.net.ConnectException ||
                                           e is java.net.UnknownHostException ||
                                           e is javax.net.ssl.SSLException
                        
                        if (isNetworkError && retryCount < MAX_RETRIES) {
                            
                            retryCount++
                            val errorType = when {
                                e is java.net.SocketTimeoutException -> "Timeout"
                                e is java.net.ConnectException -> "Connection Failed"
                                e is java.net.UnknownHostException -> "Server Unreachable"
                                e is javax.net.ssl.SSLException -> "SSL Error"
                                else -> "Network Error"
                            }
                            
                            Log.w(TAG, "[$errorType] Retry $retryCount/$MAX_RETRIES after error: ${e.javaClass.simpleName}")
                            Log.w(TAG, "Will resume from offset: $offset bytes")
                            
                            // REQUIREMENT 3: Enhanced exponential backoff for offline-first design
                            val delayMs = calculateBackoffDelay(retryCount - 1)
                            Log.d(TAG, "Waiting ${delayMs}ms before retry...")
                            delay(delayMs)
                            
                            // Verify current offset before retrying
                            offset = try {
                                val currentOffset = getOffset(uploadId)
                                Log.d(TAG, "Verified offset: $currentOffset bytes")
                                currentOffset
                            } catch (ex: Exception) {
                                Log.w(TAG, "Failed to get offset, will retry from last known position")
                                if (retryCount >= MAX_RETRIES / 2) {
                                    // After half retries, try creating new session
                                    Log.w(TAG, "Creating new session after offset verification failure")
                                    createSession(item)
                                    0L
                                } else {
                                    offset  // Keep current offset
                                }
                            }
                            
                            inputStream.close()

                            val updatedItem = item.copy(
                                uploadId = uploadId,
                                offset = offset
                            )

                            return@withContext uploadFile(
                                item = updatedItem,
                                onProgress = onProgress,
                                onComplete = onComplete,
                                onError = onError
                            )
                        } else {
                            throw e
                        }
                    }
                }
            }

            if (offset >= fileSize) {
                activeCancellations.remove(item.id)  // Clear cancellation flag
                uploadId?.let { upload_sessions.remove(it) }  // Clear session mapping
                sessionManager.clearSession(item.id)
                Log.d(TAG, "Upload completed: ${item.fileName}")
                onComplete()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Upload failed: ${e.message}", e)
            // Save offset even on final failure for manual retry
            uploadId?.let { sessionManager.saveSession(item.id, it, offset) }
            // Don't clear cancellation on error - might be intentional pause
            if (!activeCancellations.contains(item.id)) {
                uploadId?.let { upload_sessions.remove(it) }  // Clean up mapping
                onError("Upload failed: ${e.javaClass.simpleName} - ${e.message}")
            }
        } finally {
            uploadId?.let { upload_sessions.remove(it) }  // Always clean up mapping
        }
    }

    /**
     * DYNAMIC OPTIMIZATION: Enhanced upload with parallel chunk processing
     * Adapts to network conditions in real-time
     */
    suspend fun uploadFileOptimized(
        item: UploadItem,
        onProgress: (progress: Int, uploadedBytes: Long, speed: String) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ): Unit = withContext(Dispatchers.IO) {
        var uploadId: String? = null
        var globalOffset = 0L
        
        try {
            Log.d(TAG, "⚡ Starting OPTIMIZED upload: ${item.fileName}")
            
            uploadId = createSession(item)
            upload_sessions[uploadId] = item.id
            
            val fileSize = item.fileSize
            val inputStream = context.contentResolver.openInputStream(item.uri)
                ?: throw Exception("Cannot open file")
            
            val startTime = System.currentTimeMillis()
            var lastReportTime = startTime
            var lastReportedBytes = 0L
            
            inputStream.use { stream ->
                // Prepare chunk queue
                val chunkQueue = mutableListOf<Pair<Long, ByteArray>>()  // offset -> data
                val uploadJobs = mutableListOf<kotlinx.coroutines.Deferred<Long>>()
                
                // Initial buffer fill
                var queueOffset = 0L
                while (queueOffset < fileSize && chunkQueue.size < dynamicParallelCount * 2) {
                    val chunkSize = getAdaptiveChunkSize(fileSize).toInt().coerceAtMost(Int.MAX_VALUE)
                    val chunkData = ByteArray(chunkSize)
                    val bytesRead = stream.read(chunkData)
                    
                    if (bytesRead > 0) {
                        val actualChunk = if (bytesRead < chunkSize) {
                            chunkData.sliceArray(0 until bytesRead)
                        } else {
                            chunkData
                        }
                        chunkQueue.add(Pair(queueOffset, actualChunk))
                        queueOffset += bytesRead
                    } else {
                        break
                    }
                }
                
                // Process queue with parallel uploads
                var currentQueueIndex = 0
                while (globalOffset < fileSize || uploadJobs.isNotEmpty()) {
                    // Keep dynamic count of parallel uploads active
                    while (uploadJobs.size < dynamicParallelCount && currentQueueIndex < chunkQueue.size) {
                        val (chunkOffset, chunkData) = chunkQueue[currentQueueIndex]
                        
                        val job = async(Dispatchers.IO) {
                            val encrypted = if (true) {
                                val enc = encryptionManager.encryptChunk(chunkData, (chunkOffset / getAdaptiveChunkSize(fileSize)).toInt())
                                // IMPORTANT: Prepend IV to encrypted data so server can decrypt
                                // Format: [IV (12 bytes)][EncryptedData + GCM Tag]
                                Pair(enc.iv + enc.data, Base64.encodeToString(enc.iv, Base64.NO_WRAP))
                            } else {
                                Pair(chunkData, null)
                            }
                            
                            try {
                                patchChunk(uploadId!!, encrypted.first, chunkOffset, "", encrypted.second)
                                chunkOffset + chunkData.size
                            } catch (e: Exception) {
                                Log.e(TAG, "Chunk failed at $chunkOffset: ${e.message}")
                                throw e
                            }
                        }
                        
                        uploadJobs.add(job)
                        currentQueueIndex++
                    }
                    
                    // Wait for fastest job to complete
                    if (uploadJobs.isEmpty()) break
                    
                    try {
                        if (uploadJobs.isEmpty()) break
                        
                        val completedIndex = withTimeoutOrNull(300000) {
                            select<Int> {
                                uploadJobs.withIndex().forEach { (idx, job) ->
                                    job.onAwait { idx }
                                }
                            }
                        } ?: return@withContext
                        
                        if (completedIndex >= 0 && completedIndex < uploadJobs.size) {
                            globalOffset = uploadJobs[completedIndex].await()
                            uploadJobs.removeAt(completedIndex)
                        }
                        
                        // Load next chunk if available
                        if (queueOffset < fileSize && currentQueueIndex >= chunkQueue.size) {
                            val chunkSize = getAdaptiveChunkSize(fileSize).toInt().coerceAtMost(Int.MAX_VALUE)
                            val chunkData = ByteArray(chunkSize)
                            val bytesRead = stream.read(chunkData)
                            
                            if (bytesRead > 0) {
                                val actualChunk = if (bytesRead < chunkSize) {
                                    chunkData.sliceArray(0 until bytesRead)
                                } else {
                                    chunkData
                                }
                                chunkQueue.add(Pair(queueOffset, actualChunk))
                                queueOffset += bytesRead
                            }
                        }
                        
                        // Report progress
                        val now = System.currentTimeMillis()
                        val elapsed = (now - lastReportTime) / 1000.0
                        if (elapsed > 0.5) {  // Report every 0.5 seconds
                            val bytesDiff = globalOffset - lastReportedBytes
                            val speed = String.format("%.1f MB/s", bytesDiff / (1024.0 * 1024.0 * elapsed))
                            val progress = ((globalOffset * 100) / fileSize).toInt()
                            onProgress(progress, globalOffset, "⚡ $speed")
                            lastReportTime = now
                            lastReportedBytes = globalOffset
                            sessionManager.saveSession(item.id, uploadId, globalOffset)
                        }
                        
                    } catch (e: Exception) {
                        Log.e(TAG, "Parallel upload error: ${e.message}")
                        throw e
                    }
                }
            }
            
            activeCancellations.remove(item.id)
            uploadId?.let { upload_sessions.remove(it) }
            sessionManager.clearSession(item.id)
            Log.d(TAG, "⚡ Optimized upload completed: ${item.fileName}")
            onComplete()
            
        } catch (e: Exception) {
            Log.e(TAG, "Optimized upload failed: ${e.message}", e)
            uploadId?.let { sessionManager.saveSession(item.id, it, globalOffset) }
            if (!activeCancellations.contains(item.id)) {
                onError("Upload failed: ${e.message}")
            }
        } finally {
            uploadId?.let { upload_sessions.remove(it) }
        }
    }

    private suspend fun createSession(item: UploadItem): String = withContext(Dispatchers.IO) {
        val fileNameBase64 = Base64.encodeToString(item.fileName.toByteArray(), Base64.NO_WRAP)
        val encryptedFlag = if (true) Base64.encodeToString("true".toByteArray(), Base64.NO_WRAP) else null

        val request = Request.Builder()
            .url("$SERVER_URL/files")
            .post(ByteArray(0).toRequestBody(null))
            .addHeader("Tus-Resumable", TUS_VERSION)
            .addHeader("Upload-Length", item.fileSize.toString())
            .addHeader("Upload-Metadata", buildString {
                append("filename $fileNameBase64")
                if (encryptedFlag != null) {
                    append(", encrypted $encryptedFlag")
                }
            })
            .build()

        val response = client.newCall(request).execute()
        return@withContext try {
            if (!response.isSuccessful) {
                throw Exception("Failed to create session: ${response.code}")
            }

            val location = response.header("Location")
                ?: throw Exception("No Location header in response")

            location.substringAfterLast("/")
        } finally {
            response.close()
        }
    }

    private suspend fun getOffset(uploadId: String): Long = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$SERVER_URL/files/$uploadId")
            .head()
            .addHeader("Tus-Resumable", TUS_VERSION)
            .build()

        val response = client.newCall(request).execute()
        return@withContext try {
            if (!response.isSuccessful) {
                throw Exception("Failed to get offset: ${response.code}")
            }
            response.header("Upload-Offset")?.toLongOrNull() ?: 0L
        } finally {
            response.close()
        }
    }

    private suspend fun patchChunk(
        uploadId: String,
        chunk: ByteArray,
        offset: Long,
        checksum: String,
        ivBase64: String?
    ): Long = withContext(Dispatchers.IO) {
        // Check cancellation before making request
        val itemId = upload_sessions.get(uploadId)
        if (itemId != null && activeCancellations.contains(itemId)) {
            throw Exception("Upload paused")
        }
        
        val requestBody = chunk.toRequestBody("application/offset+octet-stream".toMediaType())

        val request = Request.Builder()
            .url("$SERVER_URL/files/$uploadId")
            .patch(requestBody)
            .addHeader("Tus-Resumable", TUS_VERSION)
            .addHeader("Upload-Offset", offset.toString())
            .addHeader("Content-Type", "application/offset+octet-stream")
            .addHeader("Upload-Checksum", "sha256 $checksum")
            .apply {
                // ENTERPRISE TWO-LAYER ENCRYPTION:
                // Layer 1: Client (Android) encrypts with Android KeyStore key
                // Layer 2: Server encrypts with Organization Master Key
                // Result: File is doubly encrypted for maximum security
                // - Organization can decrypt for audit purposes
                // - User has additional privacy with personal key
                if (true) {
                    addHeader("X-Encrypted", "1")  // Indicates client-encrypted
                    ivBase64?.let { addHeader("X-IV", it) }  // Client's IV from Android KeyStore encryption
                }
            }
            .build()

        val call = client.newCall(request)
        
        // Track this call for potential cancellation
        if (itemId != null) {
            activeCalls[itemId] = call
        }
        
        val response = try {
            call.execute()
        } finally {
            // Remove from active calls when done
            if (itemId != null) {
                activeCalls.remove(itemId)
            }
        }
        
        return@withContext try {
            if (!response.isSuccessful) {
                throw Exception("Failed to upload chunk: ${response.code}")
            }
            response.header("Upload-Offset")?.toLongOrNull() ?: offset
        } finally {
            response.close()
        }
    }

    private fun calculateSHA256(data: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(data)
    }

    private fun getAdaptiveChunkSize(fileSize: Long): Long {
        // DYNAMIC OPTIMIZATION: Return dynamic chunk size if already calculated
        // Otherwise use default calculation based on file size
        return if (dynamicChunkSize > 0L) {
            dynamicChunkSize  // Use bandwidth-adaptive size
        } else if (fileSize > VERY_LARGE_FILE_THRESHOLD) {
            LARGE_FILE_CHUNK_SIZE.toLong()  // 20MB for files > 1GB
        } else {
            DEFAULT_CHUNK_SIZE.toLong()  // 5MB for smaller files
        }
    }

    fun pauseUpload(uploadId: String) {
        Log.d(TAG, "Pausing upload: $uploadId")
        activeCancellations.add(uploadId)
        
        // Cancel any active network call immediately
        activeCalls[uploadId]?.let { call ->
            if (!call.isCanceled()) {
                Log.d(TAG, "Cancelling active network call for: $uploadId")
                call.cancel()
            }
        }
    }
    
    fun resumeUpload(uploadId: String) {
        Log.d(TAG, "Resuming upload: $uploadId")
        activeCancellations.remove(uploadId)
    }

    fun cancelUpload(uploadId: String) {
        Log.d(TAG, "Cancelling upload: $uploadId")
        activeCancellations.add(uploadId)
        sessionManager.clearSession(uploadId)
    }

    /**
     * Check if server is reachable
     */
    suspend fun isServerReachable(): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val request = Request.Builder()
                .url("$SERVER_URL/")
                .get()
                .build()
            // Use a temporary client with short timeouts for the reachability check
            val tempClient = client.newBuilder()
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .build()

            val response = tempClient.newCall(request).execute()
            try {
                response.isSuccessful
            } finally {
                response.close()
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Get server information
     */
    suspend fun getServerInfo(): Result<ServerInfo> = withContext(Dispatchers.IO) {
        return@withContext try {
            val request = Request.Builder()
                .url("$SERVER_URL/")
                .get()
                .build()

            val response = client.newCall(request).execute()
            try {
                if (response.isSuccessful) {
                    Result.success(ServerInfo(
                        status = "online",
                        version = "1.0",
                        uploadDir = "/uploads"
                    ))
                } else {
                    Result.failure(Exception("Server returned ${response.code}"))
                }
            } finally {
                response.close()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * Calculate exponential backoff delay with maximum cap
     * Prevents overwhelming the server with retry requests
     */
    private fun calculateBackoffDelay(retryCount: Int): Long {
        val exponentialDelay = INITIAL_RETRY_DELAY * (1 shl retryCount)  // 2^retryCount
        return minOf(exponentialDelay, MAX_RETRY_DELAY)
    }
    
    /**
     * DYNAMIC OPTIMIZATION: Calculate bandwidth in real-time
     * Called after each chunk upload to detect network changes
     */
    private fun updateBandwidth(bytesUploaded: Long, durationMs: Long) {
        if (durationMs <= 0) return
        
        val speedMbps = (bytesUploaded.toFloat() * 8) / (durationMs / 1000.0f) / (1024 * 1024)
        
        // Keep last 10 measurements
        bandwidthHistory.add(speedMbps)
        if (bandwidthHistory.size > 10) bandwidthHistory.removeAt(0)
        
        // Calculate moving average
        val avgBandwidth = bandwidthHistory.average()
        
        // Adapt chunk size based on average bandwidth
        dynamicChunkSize = calculateDynamicChunkSize(avgBandwidth)
        
        // Adapt parallel count based on bandwidth
        dynamicParallelCount = calculateDynamicParallelCount(avgBandwidth)
        
        Log.d(TAG, "📊 Bandwidth: $speedMbps Mbps (Avg: ${String.format("%.1f", avgBandwidth)} Mbps) | Chunk: ${dynamicChunkSize/(1024*1024)}MB | Parallel: $dynamicParallelCount")
    }
    
    /**
     * DYNAMIC OPTIMIZATION: Calculate optimal chunk size based on bandwidth
     * Wider range: 1MB to 100MB
     */
    private fun calculateDynamicChunkSize(bandwidthMbps: Double): Long {
        return when {
            bandwidthMbps >= 100 -> 100L * 1024 * 1024   // 100MB for fiber/gigabit
            bandwidthMbps >= 50 -> 50L * 1024 * 1024     // 50MB for excellent WiFi
            bandwidthMbps >= 20 -> 30L * 1024 * 1024     // 30MB for good WiFi
            bandwidthMbps >= 10 -> 15L * 1024 * 1024     // 15MB for decent WiFi
            bandwidthMbps >= 5 -> 10L * 1024 * 1024      // 10MB for good mobile
            bandwidthMbps >= 2 -> 5L * 1024 * 1024       // 5MB for mobile
            bandwidthMbps >= 1 -> 2L * 1024 * 1024       // 2MB for poor mobile
            else -> 1L * 1024 * 1024                      // 1MB for very poor
        }.coerceIn(MIN_CHUNK_SIZE, MAX_CHUNK_SIZE)
    }
    
    /**
     * DYNAMIC OPTIMIZATION: Calculate parallel uploads based on bandwidth
     * Better to upload many small chunks in parallel than few large chunks
     */
    private fun calculateDynamicParallelCount(bandwidthMbps: Double): Int {
        return when {
            bandwidthMbps >= 50 -> 5    // Excellent: 5 parallel
            bandwidthMbps >= 20 -> 4    // Good: 4 parallel
            bandwidthMbps >= 10 -> 3    // Decent: 3 parallel
            bandwidthMbps >= 5 -> 2     // Average: 2 parallel
            else -> 1                   // Poor: 1 parallel (fall back to sequential)
        }
    }
}

data class ServerInfo(
    val status: String,
    val version: String,
    val uploadDir: String
)