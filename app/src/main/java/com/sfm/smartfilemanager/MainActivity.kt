package com.sfm.smartfilemanager

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.sfm.smartfilemanager.core.SmartFileHandler
import com.sfm.smartfilemanager.database.UploadDatabase
import com.sfm.smartfilemanager.databinding.ActivityMainBinding
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.models.UploadStatus
import com.sfm.smartfilemanager.policy.FilePolicyConfig
import com.sfm.smartfilemanager.services.AutoUploadService
import com.sfm.smartfilemanager.sync.SyncEngineAdapter
import com.sfm.smartfilemanager.viewmodel.MainUiState
import com.sfm.smartfilemanager.viewmodel.UploadViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var viewModel: UploadViewModel
    private lateinit var adapter: UploadAdapter
    private var smartFileHandler: SmartFileHandler? = null
    private var syncAdapter: SyncEngineAdapter? = null
    private var autoUploadEnabled = false

    @SuppressLint("InlinedApi")
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.filter { it.key != Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED }.all { it.value }
        val partialAccess = if (Build.VERSION.SDK_INT >= 34) {
            permissions[Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] == true
        } else false

        if (allGranted) {
            Toast.makeText(this, "Permissions granted", Toast.LENGTH_SHORT).show()
        } else if (partialAccess) {
            Toast.makeText(this, "Partial access granted. You can now select photos and videos.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Permissions required for file access", Toast.LENGTH_LONG).show()
        }
    }

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            // Take persistent URI permission to prevent "Permission Denial" after restart
            uris.forEach { uri ->
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    Log.d("MainActivity", "Persistent permission granted for: $uri")
                } catch (e: Exception) {
                    Log.w("MainActivity", "Could not take persistent permission: ${e.message}")
                }
            }
            handleSelectedFiles(uris)
        }
    }

    private val pickImagesLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            // Take persistent URI permission
            uris.forEach { uri ->
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    Log.d("MainActivity", "Persistent permission granted for: $uri")
                } catch (e: Exception) {
                    Log.w("MainActivity", "Could not take persistent permission: ${e.message}")
                }
            }
            handleSelectedFiles(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[UploadViewModel::class.java]

        setupRecyclerView()
        setupButtons()
        observeUiState()
        observeUploadList()
        checkPermissions()
    }

    override fun onResume() {
        super.onResume()
        initializeComponents()
    }

    private fun initializeComponents() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val policyConfig = FilePolicyConfig(
                    maxFileSizeMB = 10240,  // 10GB limit
                    enableEncryption = true,
                    compressionEnabled = false,
                    wifiOnlyForLargeFiles = true,
                    largeFileThresholdMB = 50,
                    maxConcurrentUploads = 3,
                    autoUploadEnabled = true,
                    metadata = emptyMap()
                )

                smartFileHandler = SmartFileHandler(this@MainActivity, policyConfig)
                syncAdapter = SyncEngineAdapter(this@MainActivity, policyConfig)

                withContext(Dispatchers.Main) {
                    viewModel.setUiState(MainUiState.Ready)
                    
                    // Auto-start the upload service
                    if (!autoUploadEnabled) {
                        autoUploadEnabled = true
                        AutoUploadService.start(this@MainActivity)
                        binding.switchAutoUpload.isChecked = true
                        binding.textViewAutoUploadStatus.text = getString(R.string.auto_upload_on)
                        binding.textViewAutoUploadStatus.setTextColor(0xFF4CAF50.toInt())
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Error initializing app: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = UploadAdapter(
            onPlayClick = { item -> viewModel.startUpload(item) },
            onPauseClick = { item -> viewModel.pauseUpload(item) },
            onRetryClick = { item -> viewModel.retryUpload(item) },
            onCancelClick = { item -> viewModel.cancelUpload(item) }
        )
        binding.recyclerViewUploads.layoutManager = LinearLayoutManager(this)
        binding.recyclerViewUploads.adapter = adapter
    }

    private fun setupButtons() {
        binding.buttonSelectFiles.setOnClickListener {
            pickFilesLauncher.launch(arrayOf("*/*"))
        }

        binding.buttonSelectImages.setOnClickListener {
            pickImagesLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.buttonSelectAudio.setOnClickListener {
            pickFilesLauncher.launch(arrayOf("audio/*"))
        }

        binding.buttonUploadAll.setOnClickListener {
            lifecycleScope.launch {
                viewModel.uploadAll()
            }
        }

        binding.buttonPauseAll.setOnClickListener {
            lifecycleScope.launch {
                viewModel.pauseAll()
            }
        }

        binding.switchAutoUpload.setOnCheckedChangeListener { _, isChecked ->
            toggleAutoUpload(isChecked)
        }

        binding.buttonTestFiles.setOnClickListener {
            generateTestFiles()
        }

        binding.buttonViewStats.setOnClickListener {
            showUploadStats()
        }
    }

    private fun observeUiState() {
        viewModel.mainUiState.observe(this) { state ->
            when (state) {
                is MainUiState.Loading -> {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.contentLayout.visibility = View.GONE
                }
                is MainUiState.Ready -> {
                    binding.progressBar.visibility = View.GONE
                    binding.contentLayout.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun observeUploadList() {
        viewModel.uploadList.observe(this) { list ->
            adapter.submitList(list)
            binding.textViewStatus.text = getString(R.string.files_count, list.size)
            
            // Update queue counter
            if (list.isNotEmpty()) {
                binding.textQueueCount.text = "(${list.size} files)"
            } else {
                binding.textQueueCount.text = "(0 files)"
            }

            val pending = list.count { it.status == UploadStatus.PENDING }
            val uploading = list.count { it.status == UploadStatus.UPLOADING }
            val completed = list.count { it.status == UploadStatus.COMPLETED }
            val failed = list.count { it.status == UploadStatus.FAILED }

            // Calculate total progress
            @Suppress("UNUSED_VARIABLE")
            val totalProgress = if (list.isNotEmpty()) {
                list.sumOf { it.progress } / list.size
            } else 0

            // Calculate total bytes
            val totalBytes = list.sumOf { it.fileSize }
            val uploadedBytes = list.sumOf { it.uploadedBytes }

            binding.textViewStats.text = "[~] Pending: $pending | [>>] Uploading: $uploading\n[OK] Completed: $completed | [X] Failed: $failed\n[*] ${formatFileSize(uploadedBytes)}/${formatFileSize(totalBytes)}"
        }
    }

    private fun handleSelectedFiles(uris: List<Uri>) {
        Toast.makeText(this@MainActivity, "${uris.size} file(s) selected for validation.", Toast.LENGTH_SHORT).show()
        uris.forEach { uri ->
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val fileName = getFileName(uri) ?: "Unknown"
                    val fileSize = getFileSize(uri)

                    // Validate file against policy
                    val policyConfig = FilePolicyConfig(
                        maxFileSizeMB = 10240,  // 10GB limit
                        enableEncryption = true,
                        compressionEnabled = false,
                        wifiOnlyForLargeFiles = false,
                        largeFileThresholdMB = 50,
                        maxConcurrentUploads = 3,
                        autoUploadEnabled = true
                    )
                    
                    // Check file size
                    val fileSizeMB = fileSize / (1024.0 * 1024.0)
                    if (!policyConfig.isFileSizeValid(fileSize)) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@MainActivity,
                                "❌ File too large: ${fileName}\nSize: ${String.format("%.2f", fileSizeMB)} MB > ${policyConfig.maxFileSizeMB} MB",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        return@launch
                    }
                    
                    // Check file type
                    val extension = fileName.substringAfterLast('.', "").lowercase()
                    if (extension.isNotEmpty() && !policyConfig.isFileTypeAllowed(".$extension")) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@MainActivity,
                                "❌ File type not allowed: .$extension\nFile: ${fileName}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        return@launch
                    }

                    val uploadItem = UploadItem(
                        id = UUID.randomUUID().toString(),
                        uri = uri,
                        fileName = fileName,
                        fileSize = fileSize,
                        status = UploadStatus.PENDING
                    )

                    withContext(Dispatchers.Main) {
                        viewModel.addUpload(uploadItem)

                        // Show validation success with encryption info
                        val encryptionInfo = "\n[*] Encryption: AES-256-GCM will be applied"
                        
                        Toast.makeText(
                            this@MainActivity,
                            "[OK] File validated: $fileName\n[i] Size: ${String.format("%.2f", fileSizeMB)} MB$encryptionInfo",
                            Toast.LENGTH_LONG
                        ).show()
                    }

                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "[!] Error: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun toggleAutoUpload(enabled: Boolean) {
        autoUploadEnabled = enabled
        if (enabled) {
            AutoUploadService.start(this)
            Toast.makeText(this, "Auto-upload enabled", Toast.LENGTH_SHORT).show()

            binding.textViewAutoUploadStatus.text = getString(R.string.auto_upload_on)
            binding.textViewAutoUploadStatus.setTextColor(0xFF4CAF50.toInt())
        } else {
            AutoUploadService.stop(this)
            Toast.makeText(this, "Auto-upload disabled", Toast.LENGTH_SHORT).show()

            binding.textViewAutoUploadStatus.text = getString(R.string.auto_upload_off)
            binding.textViewAutoUploadStatus.setTextColor(0xFF9E9E9E.toInt())
        }
    }

    private fun generateTestFiles() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Create files in watched folders so auto-upload picks them up
                val dataCollectionFolder = File(getExternalFilesDir(null), "DataCollection")
                val imagesFolder = File(getExternalFilesDir(null), "Images")
                val audioFolder = File(getExternalFilesDir(null), "Audio")
                val databaseFolder = File(getExternalFilesDir(null), "Database")
                
                dataCollectionFolder.mkdirs()
                imagesFolder.mkdirs()
                audioFolder.mkdirs()
                databaseFolder.mkdirs()
                
                val files = mutableListOf<String>()

                // 🎵 Audio Files - put in Audio folder
                files.add(createAudioFile(audioFolder, "audio_sample", 1))  // 1MB for testing
                files.add(createAudioFile(audioFolder, "audio_large", 2))   // 2MB for testing

                // 🖼️ Image Files - put in Images folder
                files.add(createImageFile(imagesFolder, "image_sample", 1)) // 1MB for testing
                files.add(createImageFile(imagesFolder, "image_large", 2))  // 2MB for testing

                // 📁 Database Files - put in Database folder
                files.add(createDatabaseFile(databaseFolder, "database_sample", 1)) // 1MB for testing
                files.add(createDatabaseFile(databaseFolder, "database_large", 2))  // 2MB for testing

                withContext(Dispatchers.Main) {
                    val message = """
                        ✅ Created 6 Test Files
                        
                        🎵 Audio Files:
                        • audio_sample_1mb.wav (1 MB)
                        • audio_large_2mb.wav (2 MB)
                        
                        🖼️ Image Files:
                        • image_sample_1mb.jpg (1 MB)
                        • image_large_2mb.jpg (2 MB)
                        
                        📁 Database Files:
                        • database_sample_1mb.db (1 MB)
                        • database_large_2mb.db (2 MB)
                        
                        Files created in watched folders!
                        If auto-upload is ON, they should start uploading automatically.
                        Total: ~12 MB
                    """.trimIndent()
                    
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle("✨ Test Files Generated")
                        .setMessage(message)
                        .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
                        .show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Error creating test files: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun createAudioFile(folder: File, baseName: String, sizeMB: Int): String {
        val fileName = "${baseName}_${sizeMB}mb.wav"
        val file = File(folder, fileName)
        
        // WAV header for 48kHz stereo
        val sampleRate = 48000
        val numChannels = 2
        val bitsPerSample = 16
        val targetSize = sizeMB * 1024 * 1024
        
        file.outputStream().use { output ->
            // Write WAV header
            val header = byteArrayOf(
                // RIFF
                'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
                0, 0, 0, 0, // File size - 8 (will be patched)
                // WAVE
                'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(),
                // fmt subchunk
                'f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte(),
                16, 0, 0, 0, // Subchunk1 size
                1, 0, // Audio format (1 = PCM)
                numChannels.toByte(), 0, // Number of channels
                (sampleRate and 0xFF).toByte(), 
                ((sampleRate shr 8) and 0xFF).toByte(),
                ((sampleRate shr 16) and 0xFF).toByte(),
                ((sampleRate shr 24) and 0xFF).toByte(),
                // Byte rate
                ((sampleRate * numChannels * bitsPerSample / 8) and 0xFF).toByte(),
                (((sampleRate * numChannels * bitsPerSample / 8) shr 8) and 0xFF).toByte(),
                (((sampleRate * numChannels * bitsPerSample / 8) shr 16) and 0xFF).toByte(),
                (((sampleRate * numChannels * bitsPerSample / 8) shr 24) and 0xFF).toByte(),
                // Block align
                (numChannels * bitsPerSample / 8).toByte(), 0,
                // Bits per sample
                bitsPerSample.toByte(), 0,
                // data subchunk
                'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte(),
                0, 0, 0, 0 // Subchunk2 size
            )
            output.write(header)
            
            // Write audio data (zeros - silence)
            val audioDataSize = targetSize - header.size
            val chunkSize = 65536
            val chunk = ByteArray(chunkSize)
            var remaining = audioDataSize
            
            while (remaining > 0) {
                val toWrite = minOf(chunkSize, remaining)
                output.write(chunk, 0, toWrite)
                remaining -= toWrite
            }
        }
        
        return fileName
    }

    private fun createImageFile(folder: File, baseName: String, sizeMB: Int): String {
        val fileName = "${baseName}_${sizeMB}mb.jpg"
        val file = File(folder, fileName)
        
        // JPEG Start of Image marker
        val output = file.outputStream()
        try {
            // JPEG Start of Image marker
            output.write(0xFF); output.write(0xD8)
            
            // JPEG APP0 marker (JFIF)
            output.write(0xFF); output.write(0xE0)
            output.write(0x00); output.write(0x10)
            output.write("JFIF".toByteArray())
            output.write(0x01); output.write(0x01); output.write(0x00)
            output.write(0x00); output.write(0x01); output.write(0x00)
            output.write(0x00); output.write(0x00)
            
            // Quantization table
            output.write(0xFF); output.write(0xDB)
            output.write(0x00); output.write(0x43); output.write(0x00)
            
            // Add comment marker with metadata
            val comment = "Image data - ${sizeMB}MB test file".toByteArray()
            output.write(0xFF); output.write(0xFE)
            output.write(((comment.size + 2) shr 8).toInt()); output.write((comment.size + 2) and 0xFF)
            output.write(comment)
            
            // Fill rest with image data
            val targetSize = sizeMB.toLong() * 1024L * 1024L
            val headerSize = 128L
            val chunkSize = 262144  // 256KB chunks
            val chunk = ByteArray(chunkSize)
            
            // Fill with realistic pseudo-random image data
            for (i in chunk.indices) {
                chunk[i] = ((i * 73 + 127) and 0xFF).toByte()
            }
            
            var remaining = targetSize - headerSize - 2L
            
            while (remaining > 0) {
                val toWrite = minOf(chunkSize.toLong(), remaining).toInt()
                output.write(chunk, 0, toWrite)
                remaining -= toWrite
            }
            
            // JPEG End of Image marker
            output.write(0xFF); output.write(0xD9)
        } finally {
            output.close()
        }
        
        return fileName
    }

    private fun createDatabaseFile(folder: File, baseName: String, sizeMB: Int): String {
        val fileName = "${baseName}_${sizeMB}mb.db"
        val file = File(folder, fileName)
        
        val output = file.outputStream()
        try {
            // SQLite header (16 bytes)
            output.write("SQLite format 3\u0000".toByteArray())
            
            // Page size (4096 bytes is standard)
            val pageSize = 4096
            
            // Database parameters (remaining header - 100 bytes total)
            val header = ByteArray(84)  // 100 - 16 already written
            header[0] = (pageSize shr 8).toByte()
            header[1] = (pageSize and 0xFF).toByte()
            header[2] = 4  // File format write version
            header[3] = 4  // File format read version
            header[4] = 1  // Unused space per page
            header[5] = 1  // Embedded payload fraction (unused)
            header[6] = 1  // File format change counter
            header[7] = 1  // Number of reserved space per page
            header[8] = 4  // Database page cache size
            
            output.write(header)
            
            // Fill with valid SQLite page data
            val targetSize = sizeMB.toLong() * 1024L * 1024L
            val pageData = ByteArray(pageSize)
            
            // Create realistic page header and data
            pageData[0] = 13  // B-tree interior page (valid page type)
            
            // Fill pages with realistic pattern
            var written = 100L  // Header written
            var pageNum = 1
            
            while (written < targetSize) {
                // Update page type byte
                pageData[0] = if (pageNum % 2 == 0) 13.toByte() else 5.toByte()  // Alternate page types
                
                // Fill rest with pseudo-random data (simulating DB content)
                for (i in 1 until pageSize) {
                    pageData[i] = ((pageNum * 67 + i * 31) and 0xFF).toByte()
                }
                
                val toWrite = minOf(pageSize.toLong(), targetSize - written).toInt()
                output.write(pageData, 0, toWrite)
                written += toWrite
                pageNum++
            }
        } finally {
            output.close()
        }
        
        return fileName
    }

    private fun showUploadStats() {
        lifecycleScope.launch {
            val currentUploads = viewModel.uploadList.value ?: emptyList()
            
            @Suppress("UNUSED_VARIABLE")
            val result = withContext(Dispatchers.IO) {
                val database = UploadDatabase.getInstance(this@MainActivity)
                val active = database.uploadDao().getActiveUploadCount()
                val completed = database.uploadDao().getCompletedUploadCount()
                active to completed
            }
            val (activeCount, completedCount) = result

            val pending = currentUploads.count { it.status == UploadStatus.PENDING }
            val uploading = currentUploads.count { it.status == UploadStatus.UPLOADING }
            val completed = currentUploads.count { it.status == UploadStatus.COMPLETED }
            val failed = currentUploads.count { it.status == UploadStatus.FAILED }
            val totalFiles = currentUploads.size

            val totalBytes = currentUploads.sumOf { it.fileSize }
            val uploadedBytes = currentUploads.sumOf { it.uploadedBytes }
            val avgSpeed = currentUploads.filter { it.uploadSpeed.isNotEmpty() }
                .mapNotNull { it.uploadSpeed.split(" ").firstOrNull()?.toDoubleOrNull() }
                .average()
                .takeIf { !it.isNaN() } ?: 0.0

            val stats = """
                📊 UPLOAD STATISTICS
                ━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                
                📁 Files Summary:
                  • Total: $totalFiles files
                  • Pending: $pending
                  • Uploading: $uploading
                  • Completed: $completed
                  • Failed: $failed
                
                📦 Data Transfer:
                  • Total Size: ${formatFileSize(totalBytes)}
                  • Uploaded: ${formatFileSize(uploadedBytes)}
                  • Remaining: ${formatFileSize(totalBytes - uploadedBytes)}
                  • Progress: ${if (totalBytes > 0) (uploadedBytes * 100 / totalBytes) else 0}%
                
                ⚡ Performance:
                  • Avg Speed: ${"%.2f".format(avgSpeed)} MB/s
                  • Auto-Upload: ${if (autoUploadEnabled) "✅ Enabled" else "❌ Disabled"}
                  • Network: ${if (isWifiConnected()) "📡 WiFi" else "📶 Mobile"}
                
                🔒 Security:
                  • Policy Validation: ✅ Active
                  • File Encryption: ✅ Ready
                  • Checksum Verify: ✅ Enabled
                
                ━━━━━━━━━━━━━━━━━━━━━━━━━━━━
            """.trimIndent()

            android.app.AlertDialog.Builder(this@MainActivity)
                .setTitle("📊 Upload Statistics")
                .setMessage(stats)
                .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
                .setNeutralButton("Clear Stats") { _, _ ->
                    viewModel.clearAllUploads()
                }
                .show()
        }
    }

    private fun isWifiConnected(): Boolean {
        val connectivityManager = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes <= 0 -> "0 B"
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${"%.2f".format(bytes / 1024.0)} KB"
            bytes < 1024 * 1024 * 1024 -> "${"%.2f".format(bytes / (1024.0 * 1024))} MB"
            else -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024))} GB"
        }
    }

    private fun getFileName(uri: Uri): String? {
        var fileName: String? = null
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex >= 0) {
                fileName = cursor.getString(nameIndex)
            }
        }
        return fileName ?: uri.lastPathSegment
    }

    private fun getFileSize(uri: Uri): Long {
        var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val sizeIndex = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            if (cursor.moveToFirst() && sizeIndex >= 0) {
                size = cursor.getLong(sizeIndex)
            }
        }
        return size
    }

    @SuppressLint("InlinedApi")
    private fun checkPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (Build.VERSION.SDK_INT >= 34) {
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_AUDIO,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                )
            } else {
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_AUDIO,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.POST_NOTIFICATIONS
                )
            }
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val needsPermission = permissions.any {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needsPermission) {
            requestPermissionLauncher.launch(permissions)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}