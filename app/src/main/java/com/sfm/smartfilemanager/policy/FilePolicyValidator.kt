package com.sfm.smartfilemanager.policy

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.io.File

class FilePolicyValidator(
    private val context: Context,
    private val config: FilePolicyConfig
) {

    fun validate(file: File): Result<Unit> {
        // Check file size
        val fileSizeMB = file.length() / (1024 * 1024)
        if (fileSizeMB > config.maxFileSizeMB) {
            return Result.failure(
                Exception(PolicyViolation.FileTooLarge(fileSizeMB, config.maxFileSizeMB).message)
            )
        }

        // Check file type - handle files without extensions
        val extension = file.extension.lowercase()
        if (extension.isNotEmpty() && extension !in config.allowedFileTypes) {
            return Result.failure(
                Exception(PolicyViolation.FileTypeNotAllowed(extension).message)
            )
        }
        
        // If file has no extension, warn but allow (user manually selected)
        if (extension.isEmpty()) {
            android.util.Log.w("FilePolicyValidator", "File '${file.name}' has no extension, but allowing due to manual selection")
        }

        // Check network requirement for large files
        if (config.wifiOnlyForLargeFiles && fileSizeMB > config.largeFileThresholdMB) {
            if (!isWifiConnected()) {
                return Result.failure(
                    Exception(PolicyViolation.NetworkNotSuitable(fileSizeMB).message)
                )
            }
        }

        // Check battery level if optimization enabled
        if (config.batteryOptimization) {
            val batteryLevel = getBatteryLevel()
            if (batteryLevel < config.minBatteryPercent) {
                return Result.failure(
                    Exception(PolicyViolation.BatteryTooLow(batteryLevel, config.minBatteryPercent).message)
                )
            }
        }

        return Result.success(Unit)
    }

    private fun isWifiConnected(): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun getBatteryLevel(): Int {
        val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
            context.registerReceiver(null, filter)
        }
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) {
            (level * 100 / scale.toFloat()).toInt()
        } else {
            100 // Assume full battery if cannot determine
        }
    }
}