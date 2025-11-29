package com.sfm.smartfilemanager.policy

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import java.io.File

/**
 * Policy Manager - Load and manage file policies from configuration
 * Supports JSON-based policy configurations
 */
class PolicyManager(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "file_policy_prefs"
        private const val POLICY_KEY = "current_policy_config"
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    /**
     * Get current policy configuration
     */
    fun getCurrentPolicy(): FilePolicyConfig {
        val savedPolicy = prefs.getString(POLICY_KEY, null)
        return if (savedPolicy != null) {
            try {
                gson.fromJson(savedPolicy, FilePolicyConfig::class.java)
            } catch (e: Exception) {
                getDefaultPolicy()
            }
        } else {
            getDefaultPolicy()
        }
    }

    /**
     * Save custom policy configuration
     */
    fun savePolicy(policy: FilePolicyConfig) {
        val json = gson.toJson(policy)
        prefs.edit().putString(POLICY_KEY, json).apply()
    }

    /**
     * Get default policy configuration
     */
    private fun getDefaultPolicy(): FilePolicyConfig {
        return FilePolicyConfig(
            maxFileSizeMB = 500,
            enableEncryption = true,
            compressionEnabled = true,
            compressionThresholdMB = 10,
            wifiOnlyForLargeFiles = true,
            largeFileThresholdMB = 50,
            maxConcurrentUploads = 3,
            chunkSizeMB = 10,
            retryAttempts = 3,
            autoUploadEnabled = true,
            batteryOptimization = true,
            minBatteryPercent = 20
        )
    }

    /**
     * Load policy from JSON file
     */
    fun loadPolicyFromFile(filePath: String): Result<FilePolicyConfig> {
        return try {
            val file = File(filePath)
            if (!file.exists()) {
                return Result.failure(Exception("Policy file not found"))
            }
            val json = file.readText()
            val policy = gson.fromJson(json, FilePolicyConfig::class.java)
            Result.success(policy)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Export current policy to JSON file
     */
    fun exportPolicyToFile(filePath: String): Result<Unit> {
        return try {
            val policy = getCurrentPolicy()
            val json = gson.toJson(policy)
            val file = File(filePath)
            file.writeText(json)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Reset to default policy
     */
    fun resetToDefault() {
        savePolicy(getDefaultPolicy())
    }
}
