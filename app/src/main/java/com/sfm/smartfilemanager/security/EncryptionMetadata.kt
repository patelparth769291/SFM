package com.sfm.smartfilemanager.security

data class EncryptionMetadata(
    val algorithm: String,
    val keySize: Int,
    val originalSize: Long,
    val encryptedSize: Long,
    val initializationVector: ByteArray,
    val keyAlias: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as EncryptionMetadata

        if (algorithm != other.algorithm) return false
        if (keySize != other.keySize) return false
        if (originalSize != other.originalSize) return false
        if (encryptedSize != other.encryptedSize) return false
        if (!initializationVector.contentEquals(other.initializationVector)) return false
        if (keyAlias != other.keyAlias) return false

        return true
    }

    override fun hashCode(): Int {
        var result = algorithm.hashCode()
        result = 31 * result + keySize
        result = 31 * result + originalSize.hashCode()
        result = 31 * result + encryptedSize.hashCode()
        result = 31 * result + initializationVector.contentHashCode()
        result = 31 * result + keyAlias.hashCode()
        return result
    }
}

/**
 * Represents an encrypted chunk of data for streaming uploads
 * Each chunk can be independently encrypted and decrypted
 */
data class EncryptedChunk(
    val data: ByteArray,
    val iv: ByteArray,
    val chunkIndex: Int,
    val originalSize: Int,
    val encryptedSize: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as EncryptedChunk

        if (!data.contentEquals(other.data)) return false
        if (!iv.contentEquals(other.iv)) return false
        if (chunkIndex != other.chunkIndex) return false
        if (originalSize != other.originalSize) return false
        if (encryptedSize != other.encryptedSize) return false

        return true
    }

    override fun hashCode(): Int {
        var result = data.contentHashCode()
        result = 31 * result + iv.contentHashCode()
        result = 31 * result + chunkIndex
        result = 31 * result + originalSize
        result = 31 * result + encryptedSize
        return result
    }
}