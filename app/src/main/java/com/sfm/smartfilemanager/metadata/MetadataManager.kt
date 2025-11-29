package com.sfm.smartfilemanager.metadata

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import java.io.File
import java.security.MessageDigest

class MetadataManager(private val context: Context) {

    companion object {
        private const val TAG = "MetadataManager"
    }

    fun extractMetadata(file: File): FileMetadata {
        return FileMetadata(
            fileName = file.name,
            fileSize = file.length(),
            mimeType = getMimeType(file),
            extension = file.extension,
            createdTimestamp = file.lastModified(),
            modifiedTimestamp = file.lastModified(),
            checksum = calculateChecksum(file)
        )
    }

    fun extractMetadata(file: File, uri: Uri): FileMetadata {
        val baseMetadata = FileMetadata(
            fileName = file.name,
            fileSize = file.length(),
            mimeType = getMimeType(file),
            extension = file.extension,
            createdTimestamp = file.lastModified(),
            modifiedTimestamp = file.lastModified(),
            checksum = calculateChecksum(file)
        )

        // Extract media-specific metadata if URI is provided
        return when {
            isImageFile(file) -> extractImageMetadata(baseMetadata, uri)
            isVideoFile(file) -> extractVideoMetadata(baseMetadata, uri)
            isAudioFile(file) -> extractAudioMetadata(baseMetadata, uri)
            else -> baseMetadata
        }
    }

    private fun extractVideoMetadata(base: FileMetadata, uri: Uri): FileMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)

            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()

            val width = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull()

            val height = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull()

            val bitrate = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_BITRATE
            )?.toIntOrNull()

            val title = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_TITLE
            )

            base.copy(
                duration = duration,
                width = width,
                height = height,
                bitrate = bitrate,
                title = title
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting video metadata", e)
            base
        } finally {
            retriever.release()
        }
    }

    private fun extractAudioMetadata(base: FileMetadata, uri: Uri): FileMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)

            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()

            val bitrate = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_BITRATE
            )?.toIntOrNull()

            val artist = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_ARTIST
            )

            val album = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_ALBUM
            )

            val title = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_TITLE
            )

            base.copy(
                duration = duration,
                bitrate = bitrate,
                artist = artist,
                album = album,
                title = title
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting audio metadata", e)
            base
        } finally {
            retriever.release()
        }
    }

    private fun extractImageMetadata(base: FileMetadata, uri: Uri): FileMetadata {
        // For images, we could use ExifInterface to get more details
        // For now, returning base metadata
        return base
    }

    private fun getMimeType(file: File): String {
        return when (file.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "db", "sqlite" -> "application/x-sqlite3"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    private fun isImageFile(file: File) =
        file.extension.lowercase() in setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic")

    private fun isVideoFile(file: File) =
        file.extension.lowercase() in setOf("mp4", "avi", "mov", "mkv", "flv", "wmv", "m4v")

    private fun isAudioFile(file: File) =
        file.extension.lowercase() in setOf("mp3", "wav", "aac", "flac", "m4a", "ogg", "wma")

    private fun calculateChecksum(file: File): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    digest.update(buffer, 0, bytesRead)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Error calculating checksum", e)
            ""
        }
    }
}