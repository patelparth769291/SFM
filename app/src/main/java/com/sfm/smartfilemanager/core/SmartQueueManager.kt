package com.sfm.smartfilemanager.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.content.Intent
import android.content.IntentFilter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SmartQueueManager - Intelligent file queue management
 * - Recursive folder scanning
 * - Priority-based sorting (file size + network compatibility)
 * - Smart upload scheduling based on network type and battery
 */
class SmartQueueManager(private val context: Context) {
    
    data class FileQueueItem(
        val file: File,
        val priority: Int,  // 0-100, higher = upload first
        val networkType: String,  // "wifi", "cellular", "any"
        val estimatedUploadTime: Long  // ms
    )
    
    /**
     * Recursively scan folders and return sorted queue
     */
    suspend fun buildSmartQueue(rootFolders: List<File>): List<FileQueueItem> = withContext(Dispatchers.IO) {
        val allFiles = mutableListOf<File>()
        
        // Recursively scan all folders
        rootFolders.forEach { folder ->
            scanFolderRecursive(folder, allFiles)
        }
        
        // Convert to queue items with priority
        val queueItems = allFiles.map { file ->
            val priority = calculatePriority(file)
            val networkType = getRequiredNetworkType(file)
            val uploadTime = estimateUploadTime(file)
            
            FileQueueItem(
                file = file,
                priority = priority,
                networkType = networkType,
                estimatedUploadTime = uploadTime
            )
        }
        
        // Sort by priority (high to low) then by upload time (low to high)
        queueItems.sortedWith(compareBy({ -it.priority }, { it.estimatedUploadTime }))
    }
    
    /**
     * Recursively scan folder for files matching allowed types
     */
    private fun scanFolderRecursive(folder: File, results: MutableList<File>) {
        if (!folder.isDirectory || !folder.canRead()) {
            return
        }
        
        folder.listFiles()?.forEach { item ->
            when {
                item.isFile && isAllowedFileType(item) -> {
                    // Check file isn't already in results
                    if (item.absolutePath !in results.map { it.absolutePath }) {
                        results.add(item)
                    }
                }
                item.isDirectory && !isSystemFolder(item) -> {
                    // Recursively scan subfolder
                    scanFolderRecursive(item, results)
                }
            }
        }
    }
    
    /**
     * Calculate upload priority based on:
     * - File size (smaller files = higher priority for quick wins)
     * - File age (older files = higher priority)
     * - File type (database > image > audio > other)
     */
    private fun calculatePriority(file: File): Int {
        var priority = 50  // Base priority
        
        // File size impact (inversely proportional)
        val sizeMB = file.length() / (1024 * 1024)
        priority += when {
            sizeMB < 50 -> 30      // Small files get +30
            sizeMB < 200 -> 20     // Medium files get +20
            sizeMB < 500 -> 10     // Large files get +10
            else -> 0              // Very large files stay base
        }
        
        // File age impact
        val ageMs = System.currentTimeMillis() - file.lastModified()
        val ageDays = ageMs / (1000 * 60 * 60 * 24)
        priority += when {
            ageDays > 30 -> 20     // Old files get priority
            ageDays > 7 -> 10
            else -> 0
        }
        
        // File type impact
        val ext = file.extension.lowercase()
        priority += when {
            ext in listOf("db", "sqlite", "sqlite3", "realm") -> 25  // Database files highest
            ext in listOf("jpg", "jpeg", "png", "webp") -> 15        // Images medium
            ext in listOf("mp3", "wav", "aac") -> 10                 // Audio lower
            else -> 0
        }
        
        return priority.coerceIn(0, 100)
    }
    
    /**
     * Determine if file should upload over WiFi only
     */
    private fun getRequiredNetworkType(file: File): String {
        val sizeMB = file.length() / (1024 * 1024)
        
        return when {
            sizeMB > 500 -> "wifi"      // > 500MB requires WiFi
            sizeMB > 200 -> "wifi"      // > 200MB requires WiFi
            else -> "any"               // Smaller files can use any network
        }
    }
    
    /**
     * Estimate upload time based on file size and current network
     */
    private fun estimateUploadTime(file: File): Long {
        val sizeMB = file.length() / (1024 * 1024)
        
        // Estimated speed: 5 MB/s on WiFi, 2 MB/s on cellular
        val networkSpeed = if (isWifiConnected()) 5 else 2
        
        return (sizeMB / networkSpeed * 1000).toLong()  // in ms
    }
    
    /**
     * Check if file type is allowed
     */
    private fun isAllowedFileType(file: File): Boolean {
        val allowedExtensions = setOf(
            // Images
            "jpg", "jpeg", "png", "webp", "heic", "raw", "bmp",
            // Video
            "mp4", "mov", "avi", "mkv", "webm", "flv", "3gp",
            // Audio
            "mp3", "wav", "aac", "flac", "m4a", "ogg", "opus",
            // Database
            "db", "sqlite", "sqlite3", "mdb", "realm",
            // Documents
            "pdf", "doc", "docx", "txt", "xls", "xlsx", "csv"
        )
        
        return file.extension.lowercase() in allowedExtensions
    }
    
    /**
     * Skip system folders
     */
    private fun isSystemFolder(folder: File): Boolean {
        val systemFolders = setOf(
            ".git", ".svn", "node_modules", ".cache", ".tmp",
            "System Volume Information", "\$RECYCLE.BIN"
        )
        
        return folder.name in systemFolders
    }
    
    /**
     * Check WiFi connectivity
     */
    fun isWifiConnected(): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
    
    /**
     * Check cellular connectivity
     */
    fun isCellularConnected(): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }
    
    /**
     * Get current battery level
     */
    fun getBatteryLevel(): Int {
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: -1
    }
    
    /**
     * Check if device is charging
     */
    fun isDeviceCharging(): Boolean {
        val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val battery = context.registerReceiver(null, intentFilter)
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == BatteryManager.BATTERY_STATUS_CHARGING || 
               status == BatteryManager.BATTERY_STATUS_FULL
    }
    
    /**
     * Determine if upload is viable given current conditions
     */
    fun canUploadFile(@Suppress("UNUSED_PARAMETER") file: File, requireWifi: Boolean = false): Boolean {
        // Check network
        if (requireWifi && !isWifiConnected()) return false
        if (!isWifiConnected() && !isCellularConnected()) return false
        
        // Check battery (if low, require charging)
        val batteryLevel = getBatteryLevel()
        if (batteryLevel < 20 && !isDeviceCharging()) return false
        
        return true
    }
}
