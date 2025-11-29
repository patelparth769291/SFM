package com.sfm.smartfilemanager.core

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.database.UploadEntity
import com.sfm.smartfilemanager.metadata.FileMetadata
import com.sfm.smartfilemanager.metadata.MetadataManager
import com.sfm.smartfilemanager.policy.FilePolicyConfig
import com.sfm.smartfilemanager.policy.FilePolicyValidator
import com.sfm.smartfilemanager.security.EncryptionManager
import java.io.File
import java.util.UUID

/**
 * Main modular, plug-and-play file management component
 * Integrates with Data Acquisition app's sync engine
 */
class SmartFileHandler(
    private val context: Context,
    private val policyConfig: FilePolicyConfig = FilePolicyConfig()
) {

    companion object {
        private const val TAG = "SmartFileHandler"
    }

    private val policyValidator = FilePolicyValidator(context, policyConfig)
    private val encryptionManager = EncryptionManager()
    private val metadataManager = MetadataManager(context)
    private val database = UploadDatabase.getInstance(context)

    /**
     * Process file for upload with all policies applied
     */
    suspend fun processFile(
        file: File,
        uri: Uri? = null
    ): Result<ProcessedFile> {
        return try {
            Log.d(TAG, "Processing file: ${file.name}")

            // Step 1: Validate against policies
            policyValidator.validate(file).getOrElse { error ->
                Log.e(TAG, "Policy validation failed: ${error.message}")
                return Result.failure(error)
            }

            // Step 2: Extract metadata (uri is optional, use file-based extraction if not provided)
            val metadata = if (uri != null) {
                metadataManager.extractMetadata(file, uri)
            } else {
                // Fallback to file-only metadata extraction
                metadataManager.extractMetadata(file)
            }
            Log.d(TAG, "Metadata extracted: ${metadata.fileName}")

            // Step 3: Apply compression if needed
            val compressedFile = if (shouldCompress(file)) {
                Log.d(TAG, "Compressing file: ${file.name}")
                compressFile(file)
            } else {
                file
            }

            // Step 4: Encrypt if policy requires
            val processedFile = if (policyConfig.enableEncryption) {
                val encryptedFile = File(context.cacheDir, "${file.name}.encrypted")
                val encryptionMeta = encryptionManager.encryptFile(compressedFile, encryptedFile)

                Log.d(TAG, "File encrypted: ${file.name}")

                ProcessedFile(
                    originalFile = file,
                    processedFile = encryptedFile,
                    metadata = metadata.copy(
                        encrypted = true,
                        encryptionMetadata = encryptionMeta
                    ),
                    operations = buildList {
                        add("validated")
                        if (compressedFile != file) add("compressed")
                        add("encrypted")
                    }
                )
            } else {
                ProcessedFile(
                    originalFile = file,
                    processedFile = compressedFile,
                    metadata = metadata,
                    operations = buildList {
                        add("validated")
                        if (compressedFile != file) add("compressed")
                    }
                )
            }

            // Step 5: Add to database queue
            addToQueue(processedFile)

            Log.d(TAG, "File processed successfully: ${file.name}")
            Result.success(processedFile)

        } catch (e: Exception) {
            Log.e(TAG, "Error processing file", e)
            Result.failure(e)
        }
    }

    private suspend fun addToQueue(processedFile: ProcessedFile) {
        val entity = UploadEntity(
            fileId = UUID.randomUUID().toString(),
            filePath = processedFile.processedFile.absolutePath,
            fileName = processedFile.metadata.fileName,
            fileSize = processedFile.metadata.fileSize,
            mimeType = processedFile.metadata.mimeType,
            addedTimestamp = System.currentTimeMillis(),
            status = "pending",
            checksum = processedFile.metadata.checksum,
            encrypted = processedFile.metadata.encrypted,
            metadata = processedFile.metadata.toJson()
        )

        database.uploadDao().insert(entity)
        Log.d(TAG, "Added to upload queue: ${processedFile.metadata.fileName}")
    }

    private fun shouldCompress(file: File): Boolean {
        val sizeMB = file.length() / (1024 * 1024)
        return policyConfig.compressionEnabled &&
                sizeMB > policyConfig.compressionThresholdMB &&
                isCompressible(file)
    }

    private fun isCompressible(file: File): Boolean {
        // Don't compress already compressed formats
        val nonCompressible = setOf("jpg", "jpeg", "png", "mp4", "mp3", "zip", "gz", "7z")
        return file.extension.lowercase() !in nonCompressible
    }

    private fun compressFile(file: File): File {
        // Simple compression implementation
        // In production, use proper compression libraries
        try {
            val compressedFile = File(context.cacheDir, "${file.name}.gz")

            java.util.zip.GZIPOutputStream(compressedFile.outputStream()).use { gzip ->
                file.inputStream().use { input ->
                    input.copyTo(gzip)
                }
            }

            Log.d(TAG, "Compression: ${file.length()} -> ${compressedFile.length()}")
            return compressedFile

        } catch (e: Exception) {
            Log.e(TAG, "Compression failed, using original", e)
            return file
        }
    }
}