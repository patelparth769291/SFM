package com.sfm.smartfilemanager.metadata

import com.sfm.smartfilemanager.security.EncryptionMetadata

data class FileMetadata(
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
    val extension: String,
    val createdTimestamp: Long,
    val modifiedTimestamp: Long,
    val checksum: String? = null,

    // Media-specific metadata
    val duration: Long? = null,          // Duration in milliseconds (audio/video)
    val width: Int? = null,              // Width in pixels (images/video)
    val height: Int? = null,             // Height in pixels (images/video)
    val bitrate: Int? = null,            // Bitrate in bps (audio/video)
    val artist: String? = null,          // Artist name (audio)
    val album: String? = null,           // Album name (audio)
    val title: String? = null,           // Title (audio/video)

    // Custom tags
    val tags: Map<String, String> = emptyMap(),

    // Encryption info
    val encrypted: Boolean = false,
    val encryptionMetadata: EncryptionMetadata? = null,

    // Upload tracking
    val uploadAttempts: Int = 0,
    val lastUploadAttempt: Long? = null,
    val uploadStatus: String = "pending"
) {
    /**
     * Convert metadata to JSON string for storage
     */
    fun toJson(): String {
        return """
            {
                "fileName": "$fileName",
                "fileSize": $fileSize,
                "mimeType": "$mimeType",
                "extension": "$extension",
                "createdTimestamp": $createdTimestamp,
                "modifiedTimestamp": $modifiedTimestamp,
                "checksum": ${checksum?.let { "\"$it\"" } ?: "null"},
                "duration": $duration,
                "width": $width,
                "height": $height,
                "bitrate": $bitrate,
                "artist": ${artist?.let { "\"$it\"" } ?: "null"},
                "album": ${album?.let { "\"$it\"" } ?: "null"},
                "title": ${title?.let { "\"$it\"" } ?: "null"},
                "encrypted": $encrypted,
                "uploadAttempts": $uploadAttempts,
                "uploadStatus": "$uploadStatus"
            }
        """.trimIndent()
    }

    /**
     * Get human-readable file size
     */
    fun getFormattedFileSize(): String {
        return when {
            fileSize < 1024 -> "$fileSize B"
            fileSize < 1024 * 1024 -> String.format("%.2f KB", fileSize / 1024.0)
            fileSize < 1024 * 1024 * 1024 -> String.format("%.2f MB", fileSize / (1024.0 * 1024.0))
            else -> String.format("%.2f GB", fileSize / (1024.0 * 1024.0 * 1024.0))
        }
    }

    /**
     * Get formatted duration for audio/video files
     */
    fun getFormattedDuration(): String? {
        duration?.let {
            val seconds = (it / 1000) % 60
            val minutes = (it / (1000 * 60)) % 60
            val hours = (it / (1000 * 60 * 60))

            return if (hours > 0) {
                String.format("%02d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format("%02d:%02d", minutes, seconds)
            }
        }
        return null
    }

    /**
     * Get file type category
     */
    fun getFileCategory(): FileCategory {
        return when (extension.lowercase()) {
            in listOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic") -> FileCategory.IMAGE
            in listOf("mp4", "avi", "mov", "mkv", "flv", "wmv", "m4v") -> FileCategory.VIDEO
            in listOf("mp3", "wav", "aac", "flac", "m4a", "ogg", "wma") -> FileCategory.AUDIO
            in listOf("db", "sqlite", "sqlite3", "realm") -> FileCategory.DATABASE
            in listOf("pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx") -> FileCategory.DOCUMENT
            in listOf("zip", "rar", "7z", "tar", "gz") -> FileCategory.ARCHIVE
            else -> FileCategory.OTHER
        }
    }

    /**
     * Check if file is a media file (image, audio, or video)
     */
    fun isMediaFile(): Boolean {
        return getFileCategory() in listOf(FileCategory.IMAGE, FileCategory.AUDIO, FileCategory.VIDEO)
    }

    companion object {
        /**
         * Parse JSON string back to FileMetadata
         * (Basic implementation - in production use Gson or kotlinx.serialization)
         */
        fun fromJson(json: String): FileMetadata? {
            return try {
                val fileName = json.substringAfter("\"fileName\": \"").substringBefore("\"")
                val fileSize = json.substringAfter("\"fileSize\": ").substringBefore(",").toLong()
                val mimeType = json.substringAfter("\"mimeType\": \"").substringBefore("\"")
                val extension = json.substringAfter("\"extension\": \"").substringBefore("\"")
                val createdTimestamp = json.substringAfter("\"createdTimestamp\": ").substringBefore(",").toLong()
                val modifiedTimestamp = json.substringAfter("\"modifiedTimestamp\": ").substringBefore(",").toLong()

                FileMetadata(
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mimeType,
                    extension = extension,
                    createdTimestamp = createdTimestamp,
                    modifiedTimestamp = modifiedTimestamp
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * File category enum for classification
 */
enum class FileCategory {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    DATABASE,
    ARCHIVE,
    OTHER
}
