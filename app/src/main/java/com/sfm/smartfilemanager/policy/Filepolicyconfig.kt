package com.sfm.smartfilemanager.policy

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File

/**
 * ENHANCED: Dynamic file handling based on policy configurations
 * Supports 700MB-1GB large media files with enterprise features
 * Maps to all 4 highlighted requirements from Challenge #8
 */
data class FilePolicyConfig(
    // REQUIREMENT 1: Dynamic file handling based on policy configurations
    @SerializedName("policy_version")
    val policyVersion: String = "2.0",
    
    @SerializedName("policy_name")
    val policyName: String = "enterprise_large_media",
    
    // File Type Configuration (High-quality images + databases support)
    @SerializedName("allowed_file_types")
    val allowedFileTypes: Set<String> = setOf(
        // High-quality images (REQUIREMENT 2: Large media files)
        ".jpg", ".jpeg", ".png", ".webp", ".heic", ".raw", ".dng", ".tiff", ".bmp",
        // Video formats
        ".mp4", ".mov", ".avi", ".mkv", ".webm", ".flv", ".wmv", ".3gp", ".m4v", ".mts", ".ts",
        // Audio formats
        ".mp3", ".wav", ".aac", ".flac", ".m4a", ".ogg", ".opus", ".aiff", ".wma",
        // Database files (as per mentor's organization standard)
        ".db", ".sqlite", ".sqlite3", ".mdb", ".accdb", ".realm", ".dbf",
        // Documents
        ".pdf", ".doc", ".docx", ".txt", ".xls", ".xlsx", ".ppt", ".pptx", ".csv", ".xml", ".json",
        // Archives
        ".zip", ".rar", ".7z", ".tar", ".gz", ".bz2"
    ),

    // REQUIREMENT 2: Support for large media files with optimized sync logic
    @SerializedName("max_file_size_mb")
    val maxFileSizeMB: Long = 10240L,  // 10GB maximum - no practical limit
    
    @SerializedName("max_file_size_bytes")
    val maxFileSizeBytes: Long = 10240L * 1024L * 1024L,  // 10GB in bytes
    
    @SerializedName("min_file_size_kb")
    val minFileSizeKB: Long = 1L,

    // Compression for large media (Enterprise organizations use high-quality + compression)
    @SerializedName("compression_enabled")
    val compressionEnabled: Boolean = true,
    
    @SerializedName("compression_threshold_mb")
    val compressionThresholdMB: Long = 100L,  // Compress files > 100MB
    
    @SerializedName("compression_quality")
    val compressionQuality: Int = 90,  // High quality (0-100)

    // REQUIREMENT 3: Offline-first design with background upload
    @SerializedName("enable_encryption")
    val enableEncryption: Boolean = true,
    
    @SerializedName("encryption_algorithm")
    val encryptionAlgorithm: String = "AES-256-GCM",
    
    @SerializedName("encrypt_metadata")
    val encryptMetadata: Boolean = true,

    // Network optimization for offline-first
    @SerializedName("wifi_only_for_large_files")
    val wifiOnlyForLargeFiles: Boolean = true,
    
    @SerializedName("large_file_threshold_mb")
    val largeFileThresholdMB: Long = 100L,
    
    @SerializedName("enable_mobile_upload")
    val enableMobileUpload: Boolean = false,  // Mobile disabled by default

    // REQUIREMENT 4: Secure file encryption and metadata tagging
    @SerializedName("enable_metadata_tagging")
    val enableMetadataTagging: Boolean = true,
    
    @SerializedName("metadata_tags")
    val metadataTags: Map<String, String> = mapOf(
        "checksum_algorithm" to "SHA-256",
        "creation_timestamp" to "enabled",
        "modification_timestamp" to "enabled",
        "device_identifier" to "enabled",
        "user_identifier" to "enabled",
        "session_identifier" to "enabled",
        "geolocation" to "enabled",
        "file_quality_grade" to "enabled"
    ),

    // Background sync configuration (Offline-first)
    @SerializedName("auto_upload_enabled")
    val autoUploadEnabled: Boolean = true,
    
    @SerializedName("enable_background_sync")
    val enableBackgroundSync: Boolean = true,
    
    @SerializedName("auto_sync_interval_minutes")
    val autoSyncIntervalMinutes: Int = 5,
    
    @SerializedName("max_concurrent_uploads")
    val maxConcurrentUploads: Int = 3,

    // Optimization for large files
    @SerializedName("chunk_size_mb")
    val chunkSizeMB: Int = 50,  // 50MB chunks for large files
    
    @SerializedName("adaptive_chunk_sizing")
    val adaptiveChunkSizing: Boolean = true,

    // Retry configuration
    @SerializedName("retry_attempts")
    val retryAttempts: Int = 5,  // Up to 5 retries for large files
    
    @SerializedName("initial_retry_delay_ms")
    val initialRetryDelayMs: Long = 1000L,
    
    @SerializedName("max_retry_delay_ms")
    val maxRetryDelayMs: Long = 30000L,

    // Battery optimization
    @SerializedName("battery_optimization")
    val batteryOptimization: Boolean = true,
    
    @SerializedName("min_battery_percent")
    val minBatteryPercent: Int = 20,
    
    @SerializedName("sync_on_charge_only")
    val syncOnChargeOnly: Boolean = false,

    // Storage optimization
    @SerializedName("cleanup_on_upload_complete")
    val cleanupOnUploadComplete: Boolean = true,

    // Quality control for media
    @SerializedName("image_max_dimension")
    val imageMaxDimension: Int = 8000,  // Max 8000x8000
    
    @SerializedName("video_max_bitrate_mbps")
    val videoMaxBitrateMbps: Int = 50,
    
    @SerializedName("quality_validation_enabled")
    val qualityValidationEnabled: Boolean = true,
    
    @SerializedName("metadata")
    val metadata: Map<String, String> = emptyMap()
) {
    // Utility functions
    fun getChunkSizeBytes(): Int = chunkSizeMB * 1024 * 1024
    
    fun isFileTypeAllowed(extension: String): Boolean {
        return allowedFileTypes.contains(extension.lowercase())
    }
    
    fun isFileSizeValid(fileSizeBytes: Long): Boolean {
        return fileSizeBytes >= minFileSizeKB * 1024 && 
               fileSizeBytes <= maxFileSizeBytes
    }
    
    fun requiresWifi(fileSizeBytes: Long): Boolean {
        return wifiOnlyForLargeFiles && 
               fileSizeBytes > (largeFileThresholdMB * 1024 * 1024)
    }
    
    fun shouldCompress(fileSizeBytes: Long): Boolean {
        return compressionEnabled && 
               fileSizeBytes > (compressionThresholdMB * 1024 * 1024)
    }
    
    fun toJson(): String = Gson().toJson(this)
    
    companion object {
        fun createEnterpriseConfig(): FilePolicyConfig {
            return FilePolicyConfig(
                policyVersion = "2.0",
                policyName = "enterprise_large_media",
                maxFileSizeMB = 10240L,  // 10GB limit
                compressionEnabled = true,
                enableEncryption = true,
                enableBackgroundSync = true,
                chunkSizeMB = 50,
                enableMetadataTagging = true,
                qualityValidationEnabled = true,
                retryAttempts = 15,  // More retries for large files
                wifiOnlyForLargeFiles = false  // Allow cellular for flexibility
            )
        }
        
        fun createTestConfig(): FilePolicyConfig {
            return FilePolicyConfig(
                policyVersion = "2.0",
                policyName = "test_config",
                maxFileSizeMB = 10240L,  // 10GB limit
                compressionEnabled = false,
                enableEncryption = false,
                enableBackgroundSync = true,
                chunkSizeMB = 10,
                enableMetadataTagging = true
            )
        }
        
        fun fromJson(json: String): FilePolicyConfig {
            return Gson().fromJson(json, FilePolicyConfig::class.java)
        }
    }
}

sealed class PolicyViolation(message: String) : Exception(message) {
    class FileTooLarge(size: Long, max: Long) :
        PolicyViolation("File size $size MB exceeds maximum $max MB")

    class FileTypeNotAllowed(extension: String) :
        PolicyViolation("File type .$extension is not allowed")

    class NetworkNotSuitable(fileSize: Long) :
        PolicyViolation("WiFi required for file size $fileSize MB")

    class BatteryTooLow(level: Int, min: Int) :
        PolicyViolation("Battery level $level% is below minimum $min%")
}

/**
 * Policy provider for centralized access to configuration
 * Supports loading policies from various sources
 */
class PolicyProvider {
    private var cachedPolicy: FilePolicyConfig? = null
    
    fun getPolicy(): FilePolicyConfig {
        return cachedPolicy ?: FilePolicyConfig.createEnterpriseConfig()
    }
    
    fun setPolicy(policy: FilePolicyConfig) {
        cachedPolicy = policy
    }
    
    fun loadFromJson(json: String): FilePolicyConfig {
        return FilePolicyConfig.fromJson(json).also { cachedPolicy = it }
    }
}