package com.sfm.smartfilemanager.services

import android.content.Context
import android.os.FileObserver
import android.util.Log
import java.io.File

/**
 * Monitors a directory for new files
 * Compatible with API 24+
 */
@Suppress("DEPRECATION")  // FileObserver API deprecated in API 29, but needed for API 24 support
class FileWatcher(
    @Suppress("UNUSED_PARAMETER") private val context: Context,  // Kept for future use
    private val watchPath: File,
    private val onNewFile: (File) -> Unit
) : FileObserver(watchPath.absolutePath) {

    companion object {
        private const val TAG = "FileWatcher"
    }

    init {
        startWatching()  // Start monitoring immediately
        Log.d(TAG, "Started watching: ${watchPath.absolutePath}")
    }

    /**
     * Called when file system events occur
     */
    override fun onEvent(event: Int, path: String?) {
        // Only respond to file creation or file moved events
        if (event == CREATE || event == MOVED_TO) {
            path?.let {
                val file = File(watchPath, it)
                if (file.exists() && file.isFile && file.canRead()) {
                    Log.d(TAG, "New file detected: ${file.name} (${file.length()} bytes)")
                    onNewFile(file)
                }
            }
        }
    }

    /**
     * Stop monitoring the directory
     * IMPORTANT: Don't name this stopWatching() as it conflicts with parent class
     */
    fun stop() {
        stopWatching()  // Call parent class method
        Log.d(TAG, "Stopped watching: ${watchPath.absolutePath}")
    }
}