"""
AES-256 GCM Encryption/Decryption Handler for Server
Supports streaming decryption for large files (2GB+)
Compatible with Android app using SHARED KEY
"""

from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.backends import default_backend
import os
import logging

logger = logging.getLogger("SmartFileManager.Encryption")

# SHARED SECRET KEY - Must match Android app's SHARED_KEY_HEX
# This is a 256-bit (32 byte) key in hex format
SHARED_KEY_HEX = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"


class EncryptionHandler:
    """
    Server-side AES-256-GCM encryption/decryption handler
    Uses SHARED KEY that matches Android app for compatibility
    """
    
    # GCM parameters matching Android implementation
    GCM_IV_LENGTH = 12  # 96 bits
    GCM_TAG_LENGTH = 16  # 128 bits
    KEY_SIZE = 32  # 256 bits
    CHUNK_SIZE = 1024 * 1024  # 1MB chunks for streaming
    
    def __init__(self, key_path="encryption_key.bin"):
        """
        Initialize encryption handler with SHARED KEY
        
        Args:
            key_path: Path to store/load the encryption key (for backup)
        """
        self.key_path = key_path
        # Use SHARED KEY instead of loading/generating
        self.key = bytes.fromhex(SHARED_KEY_HEX)
        self.aesgcm = AESGCM(self.key)
        
        # Also save to file for reference
        if not os.path.exists(self.key_path):
            with open(self.key_path, 'wb') as f:
                f.write(self.key)
            logger.info(f"[+] Saved shared key to {self.key_path}")
        
        logger.info(f"[*] Encryption handler initialized with SHARED KEY (AES-256-GCM)")
    
    def _load_or_generate_key(self):
        """Load existing key or generate new one"""
        if os.path.exists(self.key_path):
            with open(self.key_path, 'rb') as f:
                key = f.read()
            logger.info(f"[OK] Loaded existing encryption key from {self.key_path}")
            return key
        else:
            # Generate new 256-bit key
            key = AESGCM.generate_key(bit_length=256)
            with open(self.key_path, 'wb') as f:
                f.write(key)
            logger.info(f"[+] Generated new encryption key: {self.key_path}")
            return key
    
    def encrypt_file(self, input_path, output_path):
        """
        Encrypt a file with AES-256-GCM
        
        Args:
            input_path: Path to plaintext file
            output_path: Path to write encrypted file
            
        Returns:
            dict: Encryption metadata (iv, size, etc.)
        """
        try:
            # Generate random IV
            iv = os.urandom(self.GCM_IV_LENGTH)
            
            original_size = os.path.getsize(input_path)
            
            with open(input_path, 'rb') as input_file:
                with open(output_path, 'wb') as output_file:
                    # Write IV first
                    output_file.write(iv)
                    
                    # Read and encrypt in chunks
                    plaintext = input_file.read()
                    
                    # Encrypt entire file (GCM authenticates entire message)
                    ciphertext = self.aesgcm.encrypt(iv, plaintext, None)
                    output_file.write(ciphertext)
            
            encrypted_size = os.path.getsize(output_path)
            
            logger.info(f"[OK] File encrypted: {os.path.basename(input_path)}")
            logger.info(f"  Original: {self._format_bytes(original_size)}")
            logger.info(f"  Encrypted: {self._format_bytes(encrypted_size)}")
            
            return {
                "algorithm": "AES-256-GCM",
                "key_size": 256,
                "iv": iv.hex(),
                "original_size": original_size,
                "encrypted_size": encrypted_size
            }
            
        except Exception as e:
            logger.error(f"[X] Encryption error: {e}")
            raise
    
    def decrypt_file(self, input_path, output_path):
        """
        Decrypt a file encrypted with AES-256-GCM
        Supports streaming for large files
        
        Args:
            input_path: Path to encrypted file
            output_path: Path to write decrypted file
            
        Returns:
            dict: Decryption metadata
        """
        try:
            encrypted_size = os.path.getsize(input_path)
            
            with open(input_path, 'rb') as input_file:
                # Read IV from beginning
                iv = input_file.read(self.GCM_IV_LENGTH)
                
                if len(iv) != self.GCM_IV_LENGTH:
                    raise ValueError(f"Invalid IV length: {len(iv)} (expected {self.GCM_IV_LENGTH})")
                
                # Read encrypted data
                ciphertext = input_file.read()
                
                # Decrypt
                plaintext = self.aesgcm.decrypt(iv, ciphertext, None)
                
                # Write decrypted data
                with open(output_path, 'wb') as output_file:
                    output_file.write(plaintext)
            
            decrypted_size = os.path.getsize(output_path)
            
            logger.info(f"[OK] File decrypted: {os.path.basename(output_path)}")
            logger.info(f"  Encrypted: {self._format_bytes(encrypted_size)}")
            logger.info(f"  Decrypted: {self._format_bytes(decrypted_size)}")
            
            return {
                "algorithm": "AES-256-GCM",
                "iv": iv.hex(),
                "encrypted_size": encrypted_size,
                "decrypted_size": decrypted_size
            }
            
        except Exception as e:
            logger.error(f"[X] Decryption error: {e}")
            raise
    
    def decrypt_file_streaming(self, input_path, output_path):
        """
        Decrypt large files using streaming to minimize memory usage
        This is a simplified version - GCM requires the full message for authentication
        For true streaming, would need to use chunk-based encryption with separate auth tags
        
        For now, this reads in larger chunks but still processes the full file
        """
        try:
            encrypted_size = os.path.getsize(input_path)
            
            logger.info(f"[*] Decrypting (streaming): {os.path.basename(input_path)}")
            logger.info(f"  Size: {self._format_bytes(encrypted_size)}")
            
            with open(input_path, 'rb') as input_file:
                # Read IV
                iv = input_file.read(self.GCM_IV_LENGTH)
                
                if len(iv) != self.GCM_IV_LENGTH:
                    raise ValueError(f"Invalid IV length: {len(iv)}")
                
                # For GCM, we need the entire ciphertext
                # Read in larger chunks to reduce memory pressure
                ciphertext_chunks = []
                total_read = 0
                
                while True:
                    chunk = input_file.read(self.CHUNK_SIZE * 10)  # 10MB chunks
                    if not chunk:
                        break
                    ciphertext_chunks.append(chunk)
                    total_read += len(chunk)
                    
                    # Log progress for very large files
                    if total_read % (100 * 1024 * 1024) == 0:
                        logger.debug(f"  Read {self._format_bytes(total_read)}...")
                
                # Combine all chunks
                ciphertext = b''.join(ciphertext_chunks)
                
                # Decrypt
                logger.debug(f"  Decrypting {self._format_bytes(len(ciphertext))}...")
                plaintext = self.aesgcm.decrypt(iv, ciphertext, None)
                
                # Write decrypted data
                with open(output_path, 'wb') as output_file:
                    output_file.write(plaintext)
            
            decrypted_size = os.path.getsize(output_path)
            
            logger.info(f"[OK] Decryption complete: {self._format_bytes(decrypted_size)}")
            
            return {
                "algorithm": "AES-256-GCM",
                "iv": iv.hex(),
                "encrypted_size": encrypted_size,
                "decrypted_size": decrypted_size
            }
            
        except Exception as e:
            logger.error(f"[X] Streaming decryption error: {e}")
            raise
    
    def encrypt_chunk(self, data, chunk_index):
        """
        Encrypt a single chunk of data
        Each chunk gets its own IV for independent decryption
        
        Args:
            data: Bytes to encrypt
            chunk_index: Index of this chunk
            
        Returns:
            dict: Encrypted chunk data and metadata
        """
        try:
            iv = os.urandom(self.GCM_IV_LENGTH)
            ciphertext = self.aesgcm.encrypt(iv, data, None)
            
            return {
                "data": ciphertext,
                "iv": iv,
                "chunk_index": chunk_index,
                "original_size": len(data),
                "encrypted_size": len(ciphertext)
            }
        except Exception as e:
            logger.error(f"[X] Chunk encryption error (chunk {chunk_index}): {e}")
            raise
    
    def decrypt_chunk(self, ciphertext, iv, tag=None):
        """
        Decrypt a single AES-GCM chunk. If tag is provided separately, append it
        to the ciphertext to satisfy AESGCM API requirements.

        Args:
            ciphertext: Encrypted data bytes
            iv: Initialization vector bytes (12 bytes)
            tag: Optional authentication tag bytes (16 bytes)

        Returns:
            bytes: Decrypted plaintext
        """
        try:
            if tag is not None:
                ct = ciphertext + tag
            else:
                ct = ciphertext
            plaintext = self.aesgcm.decrypt(iv, ct, None)
            return plaintext
        except Exception as e:
            error_type = type(e).__name__
            error_msg = str(e) if str(e) else "Invalid authentication tag (key mismatch?)"
            logger.error(f"[X] Chunk decryption error [{error_type}]: {error_msg}")
            logger.error(f"    IV Length: {len(iv)} bytes | Ciphertext Length: {len(ct)} bytes")
            logger.error(f"    Root Cause: Likely key mismatch - server key != client encryption key")
            raise
    
    def decrypt_bytes(self, encrypted_data):
        """
        Decrypt encrypted bytes directly (for use with in-memory data)
        
        Format expected: [IV (12 bytes)] + [Ciphertext + GCM Tag]
        
        Args:
            encrypted_data: Encrypted bytes with IV prepended
            
        Returns:
            bytes: Decrypted plaintext
        """
        try:
            # Extract IV (first 12 bytes)
            iv = encrypted_data[:self.GCM_IV_LENGTH]
            ciphertext = encrypted_data[self.GCM_IV_LENGTH:]
            
            if len(iv) != self.GCM_IV_LENGTH:
                raise ValueError(f"Invalid IV length: {len(iv)} (expected {self.GCM_IV_LENGTH})")
            
            # Decrypt
            plaintext = self.aesgcm.decrypt(iv, ciphertext, None)
            
            logger.info(f"[OK] Decrypted bytes: {len(encrypted_data)} -> {len(plaintext)} bytes")
            return plaintext
            
        except Exception as e:
            logger.error(f"[X] Bytes decryption error: {e}")
            raise
    
    def decrypt_chunked_file(self, encrypted_data, chunk_size=None):
        """
        Decrypt a file that was encrypted in chunks.
        
        File format: [IV1 (12 bytes)][EncChunk1][IV2 (12 bytes)][EncChunk2]...
        
        Each chunk was encrypted separately with its own IV, so we need to:
        1. Find chunk boundaries by trying to decrypt
        2. Concatenate all decrypted chunks
        
        Args:
            encrypted_data: Full encrypted file content
            chunk_size: Original chunk size (before encryption). If None, auto-detect.
            
        Returns:
            bytes: Full decrypted plaintext
        """
        try:
            # Try single-chunk decryption first (simple case)
            try:
                return self.decrypt_bytes(encrypted_data)
            except Exception as single_error:
                logger.info(f"[INFO] Single-chunk decryption failed, trying chunked decryption...")
            
            # The challenge: we don't know exact chunk sizes because:
            # - Different files might use different chunk sizes
            # - Last chunk might be smaller
            # 
            # Strategy: Try common chunk sizes (1MB, 2MB, etc.) based on Android app settings
            # Android uses CHUNK_BUFFER_SIZE = 1MB (1024 * 1024) for uploads
            
            # Calculate expected encrypted chunk size:
            # encrypted_size = IV (12) + plaintext + GCM_tag (16)
            # So for 1MB plaintext: 12 + 1MB + 16 = encrypted chunk
            
            decrypted_chunks = []
            position = 0
            chunk_num = 0
            
            # Common chunk sizes used by Android (in bytes) - try each
            # Android adaptive chunk sizes: 512KB, 1MB, 2MB, 4MB, 8MB
            common_plain_sizes = [
                512 * 1024,      # 512 KB
                1024 * 1024,     # 1 MB
                2 * 1024 * 1024, # 2 MB
                4 * 1024 * 1024, # 4 MB
                8 * 1024 * 1024, # 8 MB
            ]
            
            while position < len(encrypted_data):
                if len(encrypted_data) - position < self.GCM_IV_LENGTH + self.GCM_TAG_LENGTH:
                    logger.warning(f"[WARN] Remaining data too small at position {position}")
                    break
                
                # Extract IV for this chunk
                iv = encrypted_data[position:position + self.GCM_IV_LENGTH]
                remaining_after_iv = encrypted_data[position + self.GCM_IV_LENGTH:]
                
                # Try different chunk sizes to find the right boundary
                decrypted = None
                for plain_size in common_plain_sizes:
                    # Encrypted chunk = ciphertext (same as plaintext) + GCM tag (16 bytes)
                    encrypted_chunk_size = plain_size + self.GCM_TAG_LENGTH
                    
                    if len(remaining_after_iv) >= encrypted_chunk_size:
                        ciphertext = remaining_after_iv[:encrypted_chunk_size]
                        try:
                            decrypted = self.aesgcm.decrypt(iv, ciphertext, None)
                            position += self.GCM_IV_LENGTH + encrypted_chunk_size
                            break
                        except Exception:
                            continue
                
                # If no common size worked, try the remaining data (last chunk)
                if decrypted is None and len(remaining_after_iv) > self.GCM_TAG_LENGTH:
                    ciphertext = remaining_after_iv
                    try:
                        decrypted = self.aesgcm.decrypt(iv, ciphertext, None)
                        position = len(encrypted_data)  # Consumed everything
                    except Exception as e:
                        logger.error(f"[X] Failed to decrypt chunk {chunk_num} at position {position}: {e}")
                        raise
                
                if decrypted is not None:
                    decrypted_chunks.append(decrypted)
                    chunk_num += 1
                    logger.debug(f"[OK] Decrypted chunk {chunk_num}: {len(decrypted)} bytes")
                else:
                    raise ValueError(f"Could not decrypt chunk at position {position}")
            
            # Concatenate all decrypted chunks
            result = b''.join(decrypted_chunks)
            logger.info(f"[OK] Chunked decryption complete: {chunk_num} chunks, {len(result)} bytes total")
            return result
            
        except Exception as e:
            logger.error(f"[X] Chunked decryption error: {e}")
            raise
    
    def verify_encrypted_file(self, file_path):
        """
        Verify that a file appears to be properly encrypted
        
        Args:
            file_path: Path to encrypted file
            
        Returns:
            bool: True if file appears valid
        """
        try:
            file_size = os.path.getsize(file_path)
            
            # Must be at least IV + tag size
            min_size = self.GCM_IV_LENGTH + self.GCM_TAG_LENGTH
            if file_size < min_size:
                logger.warning(f"File too small to be encrypted: {file_size} bytes")
                return False
            
            # Check if IV can be read
            with open(file_path, 'rb') as f:
                iv = f.read(self.GCM_IV_LENGTH)
                if len(iv) != self.GCM_IV_LENGTH:
                    logger.warning(f"Invalid IV length: {len(iv)}")
                    return False
            
            return True
            
        except Exception as e:
            logger.error(f"[X] Verification error: {e}")
            return False
    
    @staticmethod
    def _format_bytes(bytes_value):
        """Format bytes to human readable format"""
        for unit in ['B', 'KB', 'MB', 'GB', 'TB']:
            if bytes_value < 1024.0:
                return f"{bytes_value:.2f} {unit}"
            bytes_value /= 1024.0
        return f"{bytes_value:.2f} PB"


# Singleton instance
_encryption_handler = None

def get_encryption_handler():
    """Get singleton encryption handler instance"""
    global _encryption_handler
    if _encryption_handler is None:
        _encryption_handler = EncryptionHandler()
    return _encryption_handler


if __name__ == "__main__":
    # Test the encryption handler
    import sys
    
    logging.basicConfig(
        level=logging.DEBUG,
        format='%(asctime)s - %(name)s - %(levelname)s - %(message)s'
    )
    
    handler = get_encryption_handler()
    
    print("=" * 70)
    print("[*] AES-256-GCM Encryption Handler Test")
    print("=" * 70)
    print(f"Key Size: {handler.KEY_SIZE * 8} bits")
    print(f"Algorithm: AES-256-GCM")
    print(f"IV Length: {handler.GCM_IV_LENGTH} bytes")
    print(f"Tag Length: {handler.GCM_TAG_LENGTH} bytes")
    print("=" * 70)
    
    if len(sys.argv) > 2:
        operation = sys.argv[1]
        input_file = sys.argv[2]
        
        if operation == "encrypt":
            output_file = input_file + ".encrypted"
            metadata = handler.encrypt_file(input_file, output_file)
            print(f"\n[OK] Encrypted: {output_file}")
            print(f"  Metadata: {metadata}")
        
        elif operation == "decrypt":
            output_file = input_file.replace(".encrypted", ".decrypted")
            metadata = handler.decrypt_file_streaming(input_file, output_file)
            print(f"\n[OK] Decrypted: {output_file}")
            print(f"  Metadata: {metadata}")
        
        else:
            print(f"Unknown operation: {operation}")
            print("Usage: python encryption_handler.py [encrypt|decrypt] <file>")
    else:
        print("\nUsage: python encryption_handler.py [encrypt|decrypt] <file>")
        print("\nExample:")
        print("  python encryption_handler.py encrypt myfile.pdf")
        print("  python encryption_handler.py decrypt myfile.pdf.encrypted")
