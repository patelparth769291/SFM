"""
Auto-Decrypt Service
Runs in parallel with the server to automatically decrypt uploaded files.

This script monitors the uploads directory for new encrypted files and
decrypts them using the SHARED KEY, placing decrypted files in a readable folder.

Usage:
    python auto_decrypt.py

The script will:
1. Monitor /uploads directory for new files
2. Detect encrypted files (check metadata)
3. Decrypt using SHARED KEY
4. Save decrypted file to /uploads/decrypted/
5. Keep original encrypted file for backup
"""

import os
import sys
import time
import json
import logging
from pathlib import Path
from watchdog.observers import Observer
from watchdog.events import FileSystemEventHandler
from datetime import datetime

# Fix Windows console encoding for Unicode
if sys.platform == 'win32':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    sys.stderr.reconfigure(encoding='utf-8', errors='replace')

# Import encryption handler
from encryption_handler import get_encryption_handler

# Setup logging with UTF-8 encoding
logging.basicConfig(
    level=logging.INFO,
    format='%(asctime)s - [AUTO-DECRYPT] - %(levelname)s - %(message)s',
    handlers=[
        logging.StreamHandler(stream=open(sys.stdout.fileno(), mode='w', encoding='utf-8', buffering=1)),
        logging.FileHandler('logs/auto_decrypt.log', encoding='utf-8')
    ]
)
logger = logging.getLogger(__name__)

# Get the directory where this script is located
SCRIPT_DIR = Path(__file__).parent.resolve()

# Directories - relative to script location
UPLOAD_DIR = SCRIPT_DIR / "uploads"
DECRYPTED_DIR = SCRIPT_DIR / "uploads" / "decrypted"
METADATA_DIR = SCRIPT_DIR / "metadata"

# Ensure directories exist
DECRYPTED_DIR.mkdir(parents=True, exist_ok=True)
(SCRIPT_DIR / "logs").mkdir(exist_ok=True)

# Initialize encryption handler with SHARED KEY
encryption_handler = get_encryption_handler()


def format_bytes(size):
    """Format bytes to human readable string"""
    for unit in ['B', 'KB', 'MB', 'GB', 'TB']:
        if size < 1024:
            return f"{size:.2f} {unit}"
        size /= 1024
    return f"{size:.2f} PB"


def find_metadata_for_file(filename):
    """Find metadata JSON for a given filename"""
    if not METADATA_DIR.exists():
        return None
    
    for meta_file in METADATA_DIR.glob("*.json"):
        try:
            with open(meta_file, 'r') as f:
                metadata = json.load(f)
                if metadata.get('filename') == filename:
                    return metadata
        except:
            continue
    return None


def is_file_encrypted(filepath, metadata=None):
    """Check if a file is encrypted based on metadata or file analysis"""
    filename = filepath.name
    
    # Skip certain files
    if filename == '.gitkeep' or filename.startswith('.'):
        return False
    
    # Check metadata first - only if was_encrypted is explicitly set
    if metadata and 'was_encrypted' in metadata:
        return metadata.get('was_encrypted', False)
    
    # Try to find metadata - only use if was_encrypted is explicitly set
    found_metadata = find_metadata_for_file(filename)
    if found_metadata and 'was_encrypted' in found_metadata:
        return found_metadata.get('was_encrypted', False)
    
    # ALL files uploaded from our app are encrypted with SHARED KEY
    # If no explicit metadata, check file content to determine
    
    try:
        with open(filepath, 'rb') as f:
            header = f.read(32)
            
            if len(header) < 12:
                return False  # Too small to be encrypted (need at least IV)
            
            # Check for CLEAR indicators of unencrypted files
            # These are definitive file signatures
            clear_signatures = [
                b'%PDF-',       # PDF (more specific)
                b'PK\x03\x04',  # ZIP/DOCX/XLSX (more specific)
                b'\x89PNG\r\n', # PNG (more specific)
                b'\xff\xd8\xff', # JPEG (more specific - 3 bytes)
                b'GIF87a',      # GIF87
                b'GIF89a',      # GIF89
                b'RIFF',        # WAV/AVI
                b'ID3',         # MP3 with ID3 tag
                b'\xff\xfb',    # MP3 without ID3
                b'<!DOCTYPE',   # HTML
                b'<html',       # HTML
                b'<?xml',       # XML
                b'{',           # JSON (but could be coincidence)
            ]
            
            for sig in clear_signatures:
                if header.startswith(sig):
                    logger.info(f"   [DETECT] File has known signature - NOT encrypted")
                    return False
            
            # If file has no known signature, assume it's encrypted
            # (All our app uploads are encrypted)
            logger.info(f"   [DETECT] No known file signature - assuming ENCRYPTED")
            return True
            
    except Exception as e:
        logger.error(f"   [DETECT] Error checking file: {e}")
        return False


def decrypt_file(encrypted_path, decrypted_path):
    """Decrypt a file and save to decrypted path"""
    try:
        logger.info(f"")
        logger.info(f"{'='*60}")
        logger.info(f"[DECRYPT] DECRYPTING: {encrypted_path.name}")
        logger.info(f"{'='*60}")
        
        # Read encrypted file
        with open(encrypted_path, 'rb') as f:
            encrypted_data = f.read()
        
        encrypted_size = len(encrypted_data)
        logger.info(f"   [SIZE] Encrypted size: {format_bytes(encrypted_size)}")
        logger.info(f"   [KEY] Using SHARED KEY for decryption...")
        
        # Decrypt using chunked decryption (handles both single-chunk and multi-chunk files)
        plaintext = encryption_handler.decrypt_chunked_file(encrypted_data)
        
        decrypted_size = len(plaintext)
        logger.info(f"   [SIZE] Decrypted size: {format_bytes(decrypted_size)}")
        
        # Save decrypted file
        with open(decrypted_path, 'wb') as f:
            f.write(plaintext)
        
        logger.info(f"")
        logger.info(f"[OK] DECRYPTION SUCCESSFUL!")
        logger.info(f"   [FILE] Saved to: {decrypted_path}")
        logger.info(f"   [ORIG] Original encrypted file: {encrypted_path}")
        logger.info(f"{'='*60}")
        logger.info(f"")
        
        return True
        
    except Exception as e:
        logger.error(f"")
        logger.error(f"[FAIL] DECRYPTION FAILED: {encrypted_path.name}")
        logger.error(f"   [ERR] Error: {e}")
        logger.error(f"   [?] File may not be encrypted or uses different key")
        logger.error(f"")
        return False


def process_existing_files():
    """Process any existing encrypted files in uploads directory"""
    logger.info(f"")
    logger.info(f"[SCAN] Scanning for existing encrypted files...")
    
    if not UPLOAD_DIR.exists():
        logger.warning(f"   [!] Upload directory does not exist: {UPLOAD_DIR}")
        return
    
    processed = 0
    skipped = 0
    failed = 0
    
    for filepath in UPLOAD_DIR.iterdir():
        if filepath.is_file() and filepath.name != '.gitkeep':
            # Skip if already in decrypted folder
            if 'decrypted' in str(filepath):
                continue
            
            # Check if decrypted version already exists
            decrypted_path = DECRYPTED_DIR / filepath.name
            if decrypted_path.exists():
                logger.info(f"   [SKIP] Already decrypted: {filepath.name}")
                skipped += 1
                continue
            
            # Check if file is encrypted
            if is_file_encrypted(filepath):
                logger.info(f"   [ENC] Found encrypted file: {filepath.name}")
                if decrypt_file(filepath, decrypted_path):
                    processed += 1
                else:
                    failed += 1
            else:
                # Copy unencrypted file to decrypted folder
                logger.info(f"   [COPY] Unencrypted file: {filepath.name} (copying to decrypted/)")
                try:
                    import shutil
                    shutil.copy2(filepath, decrypted_path)
                    processed += 1
                except Exception as e:
                    logger.error(f"   [ERR] Failed to copy: {e}")
                    failed += 1
    
    logger.info(f"")
    logger.info(f"[DONE] Initial scan complete:")
    logger.info(f"   [OK] Processed: {processed}")
    logger.info(f"   [SKIP] Skipped (already done): {skipped}")
    logger.info(f"   [FAIL] Failed: {failed}")
    logger.info(f"")


class UploadHandler(FileSystemEventHandler):
    """Watch for new files in uploads directory"""
    
    def __init__(self):
        self.processing = set()  # Track files being processed
    
    def on_created(self, event):
        """Handle new file created"""
        if event.is_directory:
            return
        
        filepath = Path(event.src_path)
        
        # Skip decrypted folder and hidden files
        if 'decrypted' in str(filepath) or filepath.name.startswith('.'):
            return
        
        # Skip if already processing
        if str(filepath) in self.processing:
            return
        
        self.processing.add(str(filepath))
        
        # Wait a moment for file to be fully written
        time.sleep(1)
        
        try:
            self._process_new_file(filepath)
        finally:
            self.processing.discard(str(filepath))
    
    def on_modified(self, event):
        """Handle file modified (upload complete)"""
        if event.is_directory:
            return
        
        filepath = Path(event.src_path)
        
        # Skip decrypted folder and hidden files
        if 'decrypted' in str(filepath) or filepath.name.startswith('.'):
            return
        
        # Skip if already processing
        if str(filepath) in self.processing:
            return
        
        # Check if decrypted version exists
        decrypted_path = DECRYPTED_DIR / filepath.name
        if decrypted_path.exists():
            return
        
        self.processing.add(str(filepath))
        
        # Wait for file to stabilize
        time.sleep(2)
        
        try:
            self._process_new_file(filepath)
        finally:
            self.processing.discard(str(filepath))
    
    def _process_new_file(self, filepath):
        """Process a new or modified file"""
        if not filepath.exists():
            return
        
        logger.info(f"")
        logger.info(f"[NEW] New file detected: {filepath.name}")
        
        decrypted_path = DECRYPTED_DIR / filepath.name
        
        # Check if file is encrypted
        if is_file_encrypted(filepath):
            logger.info(f"   [ENC] File is encrypted - starting decryption...")
            decrypt_file(filepath, decrypted_path)
        else:
            logger.info(f"   [PLAIN] File is not encrypted - copying to decrypted/")
            try:
                import shutil
                shutil.copy2(filepath, decrypted_path)
                logger.info(f"   [OK] Copied to: {decrypted_path}")
            except Exception as e:
                logger.error(f"   [ERR] Copy failed: {e}")


def main():
    """Main entry point"""
    print("")
    print("=" * 70)
    print("[AUTO-DECRYPT SERVICE]")
    print("=" * 70)
    print(f"   [DIR] Monitoring: {UPLOAD_DIR.absolute()}")
    print(f"   [OUT] Decrypted files: {DECRYPTED_DIR.absolute()}")
    print(f"   [KEY] Using: SHARED KEY (same as Android app)")
    print(f"   [ALG] Algorithm: AES-256-GCM")
    print("=" * 70)
    print("")
    
    # Process existing files first
    process_existing_files()
    
    # Start watching for new files
    logger.info(f"[WATCH] Starting file watcher...")
    logger.info(f"   [DIR] Watching: {UPLOAD_DIR.absolute()}")
    logger.info(f"")
    
    event_handler = UploadHandler()
    observer = Observer()
    observer.schedule(event_handler, str(UPLOAD_DIR), recursive=False)
    observer.start()
    
    logger.info(f"[OK] Auto-decrypt service is running!")
    logger.info(f"   [INFO] Press Ctrl+C to stop")
    logger.info(f"")
    
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        logger.info(f"")
        logger.info(f"[STOP] Stopping auto-decrypt service...")
        observer.stop()
    
    observer.join()
    logger.info(f"[OK] Service stopped")


if __name__ == "__main__":
    main()
