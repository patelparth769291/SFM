package com.sfm.smartfilemanager.core

import com.sfm.smartfilemanager.metadata.FileMetadata
import java.io.File
import java.util.Locale

/**
 * Represents a file that has been processed through the SmartFileHandler pipeline
 * Contains both original and processed file references along with metadata
 */
data class ProcessedFile(
    val originalFile: File,
    val processedFile: File,
    val metadata: FileMetadata,
    val operations: List<String>
) {
    /**
     * Get human-readable summary of file processing
     */
    fun getSummary(): String {
        return buildString {
            appendLine("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━")
            appendLine("📄 File Processing Summary")
            appendLine("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━")
            appendLine()
            appendLine("📌 Basic Info:")
            appendLine("   File: ${metadata.fileName}")
            appendLine("   Size: ${metadata.getFormattedFileSize()}")
            appendLine("   Type: ${metadata.mimeType}")
            appendLine("   Category: ${metadata.getFileCategory()}")
            appendLine()

            if (metadata.isMediaFile()) {
                appendLine("🎬 Media Info:")
                metadata.duration?.let {
                    appendLine("   Duration: ${metadata.getFormattedDuration()}")
                }
                if (metadata.width != null && metadata.height != null) {
                    appendLine("   Resolution: ${metadata.width}x${metadata.height}")
                }
                metadata.bitrate?.let {
                    appendLine("   Bitrate: ${it / 1000} kbps")
                }
                metadata.artist?.let { appendLine("   Artist: $it") }
                metadata.album?.let { appendLine("   Album: $it") }
                metadata.title?.let { appendLine("   Title: $it") }
                appendLine()
            }

            appendLine("🔒 Security:")
            appendLine("   Encrypted: ${if (metadata.encrypted) "✅ Yes" else "❌ No"}")
            metadata.checksum?.let {
                appendLine("   Checksum: ${it.take(16)}...")
            }
            appendLine()

            appendLine("⚙️ Processing Pipeline:")
            operations.forEachIndexed { index, operation ->
                appendLine("   ${index + 1}. ${operation.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }}")
            }
            appendLine()

            appendLine("📊 File Paths:")
            appendLine("   Original: ${originalFile.absolutePath}")
            appendLine("   Processed: ${processedFile.absolutePath}")
            appendLine()

            if (metadata.encrypted && metadata.encryptionMetadata != null) {
                val encMeta = metadata.encryptionMetadata
                appendLine("🔐 Encryption Details:")
                appendLine("   Algorithm: ${encMeta.algorithm}")
                appendLine("   Key Size: ${encMeta.keySize} bits")
                appendLine("   Original Size: ${formatBytes(encMeta.originalSize)}")
                appendLine("   Encrypted Size: ${formatBytes(encMeta.encryptedSize)}")
                val overhead = ((encMeta.encryptedSize - encMeta.originalSize) * 100.0 / encMeta.originalSize)
                appendLine("   Overhead: ${String.format(Locale.US, "%.2f", overhead)}%")
                appendLine()
            }

            appendLine("✅ Processing Status: Complete")
            appendLine("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━")
        }
    }

    /**
     * Get concise single-line summary
     */
    fun getShortSummary(): String {
        return "${metadata.fileName} (${metadata.getFormattedFileSize()}) - ${operations.joinToString(" → ")}"
    }

    /**
     * Check if file was modified during processing
     */
    fun wasModified(): Boolean {
        return originalFile.absolutePath != processedFile.absolutePath
    }

    /**
     * Get size reduction if compression was applied
     */
    fun getSizeReduction(): Double? {
        return if (wasModified() && processedFile.length() < originalFile.length()) {
            ((originalFile.length() - processedFile.length()) * 100.0 / originalFile.length())
        } else {
            null
        }
    }

    /**
     * Get upload readiness check
     */
    fun isReadyForUpload(): Boolean {
        return processedFile.exists() &&
                processedFile.canRead() &&
                processedFile.length() > 0
    }

    /**
     * Get detailed processing report for logging
     */
    fun getProcessingReport(): ProcessingReport {
        return ProcessingReport(
            fileName = metadata.fileName,
            originalSize = originalFile.length(),
            processedSize = processedFile.length(),
            operations = operations,
            encrypted = metadata.encrypted,
            compressed = operations.contains("compressed"),
            validated = operations.contains("validated"),
            sizeReduction = getSizeReduction(),
            processingTime = System.currentTimeMillis() - metadata.createdTimestamp,
            ready = isReadyForUpload()
        )
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}

/**
 * Detailed processing report data class
 */
data class ProcessingReport(
    val fileName: String,
    val originalSize: Long,
    val processedSize: Long,
    val operations: List<String>,
    val encrypted: Boolean,
    val compressed: Boolean,
    val validated: Boolean,
    val sizeReduction: Double?,
    val processingTime: Long,
    val ready: Boolean
) {
    override fun toString(): String {
        return "ProcessingReport(file='$fileName', size: $originalSize → $processedSize bytes, operations: ${operations.joinToString(" → ")}, encrypted: $encrypted, compressed: $compressed, validated: $validated, sizeReduction: ${sizeReduction?.let { String.format(Locale.US, "%.2f%%", it) } ?: "N/A"}, processingTime: ${processingTime}ms, ready: $ready)"
    }
}
