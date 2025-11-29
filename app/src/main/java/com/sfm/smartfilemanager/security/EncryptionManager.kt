package com.sfm.smartfilemanager.security

import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.SecureRandom

/**
 * Encryption Manager using SHARED KEY for client-server compatibility
 * 
 * IMPORTANT: Both Android app and Server use the SAME key so that:
 * 1. App encrypts files before upload
 * 2. Server can decrypt and read files
 * 3. Files are protected in transit (hacker cannot read)
 */
class EncryptionManager {

    companion object {
        private const val TAG = "EncryptionManager"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val CHUNK_BUFFER_SIZE = 1024 * 1024  // 1MB buffer for streaming
        
        // SHARED SECRET KEY - Must match server's encryption_key.bin
        // This is a 256-bit (32 byte) key in hex format
        // IMPORTANT: In production, this should be securely distributed, not hardcoded
        private const val SHARED_KEY_HEX = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }

    private val secretKey: SecretKeySpec
    
    init {
        // Convert hex string to byte array
        val keyBytes = SHARED_KEY_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        secretKey = SecretKeySpec(keyBytes, "AES")
        Log.d(TAG, "EncryptionManager initialized with shared key")
    }

    /**
     * Enhanced encryption for large files with optimized buffering
     * Supports files of any size with streaming encryption
     */
    fun encryptFile(inputFile: File, outputFile: File): EncryptionMetadata {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            
            // Generate random IV
            val iv = ByteArray(GCM_IV_LENGTH)
            SecureRandom().nextBytes(iv)
            val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)

            val startTime = System.currentTimeMillis()

            FileInputStream(inputFile).use { input ->
                FileOutputStream(outputFile).use { output ->
                    // Write IV to output file first
                    output.write(iv)

                    // Use larger buffer for better performance on large files
                    val buffer = ByteArray(CHUNK_BUFFER_SIZE)
                    var bytesRead: Int
                    var totalProcessed = 0L

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        val encrypted = cipher.update(buffer, 0, bytesRead)
                        encrypted?.let { 
                            output.write(it)
                            totalProcessed += it.size
                        }
                        
                        // Log progress for large files every 100MB
                        if (totalProcessed % (100 * 1024 * 1024) == 0L && totalProcessed > 0) {
                            Log.d(TAG, "Encrypted ${totalProcessed / (1024 * 1024)} MB...")
                        }
                    }

                    val finalBytes = cipher.doFinal()
                    finalBytes?.let { output.write(it) }
                }
            }

            val duration = System.currentTimeMillis() - startTime
            val sizeMB = inputFile.length() / (1024.0 * 1024.0)
            val speedMBps = if (duration > 0) sizeMB / (duration / 1000.0) else 0.0
            
            Log.d(TAG, "File encrypted successfully: ${inputFile.name}")
            Log.d(TAG, "  Size: %.2f MB, Time: %.2f sec, Speed: %.2f MB/s".format(sizeMB, duration / 1000.0, speedMBps))

            return EncryptionMetadata(
                algorithm = TRANSFORMATION,
                keySize = 256,
                originalSize = inputFile.length(),
                encryptedSize = outputFile.length(),
                initializationVector = iv,
                keyAlias = "SharedKey"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error encrypting file", e)
            throw e
        }
    }
    
    /**
     * Encrypt a chunk of data for streaming uploads
     * Each chunk gets its own IV for security
     */
    fun encryptChunk(data: ByteArray, chunkIndex: Int): EncryptedChunk {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            
            // Generate random IV for this chunk
            val iv = ByteArray(GCM_IV_LENGTH)
            SecureRandom().nextBytes(iv)
            val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)
            
            val encrypted = cipher.doFinal(data)
            
            return EncryptedChunk(
                data = encrypted,
                iv = iv,
                chunkIndex = chunkIndex,
                originalSize = data.size,
                encryptedSize = encrypted.size
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error encrypting chunk $chunkIndex", e)
            throw e
        }
    }

    fun decryptFile(inputFile: File, outputFile: File): Boolean {
        return try {
            FileInputStream(inputFile).use { input ->
                // Read IV from file
                val iv = ByteArray(GCM_IV_LENGTH)
                input.read(iv)

                val cipher = Cipher.getInstance(TRANSFORMATION)
                val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)

                FileOutputStream(outputFile).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        val decrypted = cipher.update(buffer, 0, bytesRead)
                        decrypted?.let { output.write(it) }
                    }

                    val finalBytes = cipher.doFinal()
                    finalBytes?.let { output.write(it) }
                }
            }

            Log.d(TAG, "File decrypted successfully: ${inputFile.name}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error decrypting file", e)
            false
        }
    }

    fun encryptBytes(data: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        
        // Generate random IV
        val iv = ByteArray(GCM_IV_LENGTH)
        SecureRandom().nextBytes(iv)
        val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)

        val encrypted = cipher.doFinal(data)

        return Pair(encrypted, iv)
    }

    fun decryptBytes(encryptedData: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)

        return cipher.doFinal(encryptedData)
    }
}
