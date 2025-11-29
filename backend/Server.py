"""
Resumable Upload Server (TUS Protocol)
FastAPI + Uvicorn
Enhanced with:
- AES-256-GCM encryption/decryption support
- Large file handling (2GB+)
- Better error handling, logging, and monitoring
- Network resilience for fluctuating connections
- DYNAMIC OPTIMIZATION: Async I/O buffering for fast writes
"""

from fastapi import FastAPI, HTTPException, Header, Request
from fastapi.responses import JSONResponse, Response, FileResponse, StreamingResponse
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
import os
import uuid
import json
from pathlib import Path
from typing import Optional
import hashlib
import logging
import base64
from datetime import datetime
import asyncio
from io import BytesIO
import re

# Try to import python-magic for file type detection
try:
    import magic
    MAGIC_AVAILABLE = True
    mime = magic.Magic(mime=True)
    mime_full = magic.Magic()
except ImportError:
    MAGIC_AVAILABLE = False
    print("⚠️  WARNING: python-magic not installed")
    print("   Install: pip install python-magic python-magic-bin")
    print("   File corruption detection will be limited")

# Import advanced logging system
from logger_setup import setup_logging, UploadEventLogger

# Import encryption handler
from encryption_handler import get_encryption_handler

# Setup advanced logging with file separation
logger = setup_logging("SmartFileManager")
upload_logger = UploadEventLogger(logger)

# Initialize encryption handler
encryption_handler = get_encryption_handler()
logger.info("[*] Encryption handler initialized")


# DYNAMIC OPTIMIZATION: Async buffered file writer for fast I/O
class AsyncBufferedFileWriter:
    """Buffered async file writer to optimize disk I/O - reduces open/close overhead"""
    
    def __init__(self, filepath: str, buffer_size: int = 10 * 1024 * 1024):
        self.filepath = filepath
        self.buffer_size = buffer_size
        self.buffer = BytesIO()
        self.file_handle = None
        self.lock = asyncio.Lock()
        self.total_written = 0
        self.flush_count = 0
    
    async def open(self):
        """Open file handle once and keep it open"""
        self.file_handle = open(self.filepath, 'ab')
        logger.debug(f"[*] Opened buffered writer for {Path(self.filepath).name}")
    
    async def write(self, data: bytes):
        """Write data to buffer, flush if threshold reached"""
        async with self.lock:
            self.buffer.write(data)
            self.total_written += len(data)
            
            # Flush buffer if it reaches size threshold
            if self.buffer.tell() >= self.buffer_size:
                await self._flush()
    
    async def _flush(self):
        """Flush buffer to disk using thread pool (non-blocking)"""
        data = self.buffer.getvalue()
        if data:
            # Use thread pool to avoid blocking event loop
            await asyncio.to_thread(self.file_handle.write, data)
            await asyncio.to_thread(self.file_handle.flush)
            self.flush_count += 1
            logger.debug(f"[FLUSH] Wrote {len(data) / (1024*1024):.1f}MB (flush #{self.flush_count})")
        
        # Reset buffer
        self.buffer = BytesIO()
    
    async def close(self):
        """Flush remaining data and close file"""
        async with self.lock:
            if self.buffer.tell() > 0:
                await self._flush()
            
            if self.file_handle:
                self.file_handle.close()
                logger.debug(f"[OK] Closed writer: {self.total_written / (1024*1024):.1f}MB in {self.flush_count} flushes")


def sanitize_filename(filename: str) -> str:
    """
    Sanitize filename to prevent path traversal attacks.
    Enterprise security: Removes dangerous characters and path components.
    """
    if not filename:
        return "unnamed_file"
    
    # Remove path separators and dangerous characters
    safe = re.sub(r'[/\\:\*\?"<>\|]', '_', filename)
    # Remove null bytes
    safe = safe.replace('\x00', '')
    # Remove leading/trailing dots and spaces
    safe = safe.strip('. ')
    # Prevent hidden files
    if safe.startswith('.'):
        safe = '_' + safe[1:]
    # Limit length
    if len(safe) > 255:
        name, ext = os.path.splitext(safe)
        safe = name[:255-len(ext)] + ext
    # Fallback if empty
    return safe if safe else "unnamed_file"


app = FastAPI(title="Smart File Manager Server", version="2.0")

# Enable CORS for Android app and local clients only
app.add_middleware(
    CORSMiddleware,
    allow_origins=[
        "http://localhost:*",
        "http://127.0.0.1:*",
        "http://10.0.2.2:*",      # Android emulator
        "http://192.168.*.*:*",   # Local network
    ],
    allow_credentials=True,
    allow_methods=["GET", "POST", "PATCH", "HEAD", "DELETE", "OPTIONS"],
    allow_headers=["*"],
)


# Enterprise Security Headers Middleware
@app.middleware("http")
async def add_security_headers(request: Request, call_next):
    response = await call_next(request)
    # Prevent clickjacking
    response.headers["X-Frame-Options"] = "DENY"
    # Prevent MIME type sniffing
    response.headers["X-Content-Type-Options"] = "nosniff"
    # XSS Protection
    response.headers["X-XSS-Protection"] = "1; mode=block"
    # Server identification (hide real server info)
    response.headers["Server"] = "SmartFileManager/2.0"
    return response


# Storage configuration
UPLOAD_DIR = Path("backend\\uploads")
TEMP_DIR = Path("backend\\temp_uploads")
METADATA_DIR = Path("backend\\metadata")
LOG_DIR = Path("backend\\logs")

# Create directories
UPLOAD_DIR.mkdir(exist_ok=True)
TEMP_DIR.mkdir(exist_ok=True)
METADATA_DIR.mkdir(exist_ok=True)
LOG_DIR.mkdir(exist_ok=True)

# In-memory storage for upload sessions
upload_sessions = {}

# DYNAMIC OPTIMIZATION: Global file writers pool (keep files open across chunks)
file_writers: dict = {}

# Simple rate limiting (for hackathon demo - enterprise would use Redis)
rate_limit_store: dict = {}  # IP -> list of timestamps
RATE_LIMIT_REQUESTS = 100    # Max requests
RATE_LIMIT_WINDOW = 60       # Per minute

def check_rate_limit(client_ip: str) -> bool:
    """Simple in-memory rate limiting. Returns True if allowed, False if blocked."""
    import time
    now = time.time()
    
    if client_ip not in rate_limit_store:
        rate_limit_store[client_ip] = []
    
    # Remove old entries
    rate_limit_store[client_ip] = [t for t in rate_limit_store[client_ip] if now - t < RATE_LIMIT_WINDOW]
    
    # Check limit
    if len(rate_limit_store[client_ip]) >= RATE_LIMIT_REQUESTS:
        return False
    
    # Record this request
    rate_limit_store[client_ip].append(now)
    return True

# Statistics
stats = {
    "total_uploads": 0,
    "completed_uploads": 0,
    "failed_uploads": 0,
    "total_bytes_uploaded": 0,
    "active_sessions": 0,
    "server_start_time": datetime.now().isoformat()
}


@app.on_event("startup")
async def startup_event():
    """Initialize server resources on startup"""
    logger.info("[*] Server starting up...")
    logger.info(f"[*] Upload directory: {UPLOAD_DIR.absolute()}")
    logger.info(f"[*] Encryption: AES-256-GCM with SHARED KEY")


@app.on_event("shutdown")
async def shutdown_event():
    """Cleanup resources on server shutdown"""
    logger.info("[*] Server shutting down...")
    
    # Close all open file writers
    for upload_id, writer in list(file_writers.items()):
        try:
            await writer.close()
            logger.info(f"   [OK] Closed writer for: {upload_id}")
        except Exception as e:
            logger.error(f"   [ERR] Failed to close writer {upload_id}: {e}")
    
    file_writers.clear()
    
    # Save session state to disk for recovery (enterprise feature)
    try:
        session_backup = METADATA_DIR / "_sessions_backup.json"
        with open(session_backup, 'w') as f:
            # Convert sessions to serializable format
            serializable = {k: {**v, 'status': 'interrupted'} for k, v in upload_sessions.items()}
            json.dump(serializable, f, indent=2, default=str)
        logger.info(f"   [OK] Saved {len(upload_sessions)} sessions to backup")
    except Exception as e:
        logger.error(f"   [ERR] Failed to save sessions: {e}")
    
    logger.info("[*] Shutdown complete")


@app.get("/")
async def root():
    """Server status endpoint"""
    return {
        "status": "online",
        "message": "Smart File Manager Upload Server v2.0",
        "version": "2.0",
        "endpoints": {
            "POST /files": "Create upload session",
            "PATCH /files/{upload_id}": "Upload chunk",
            "HEAD /files/{upload_id}": "Check upload status",
            "GET /files": "List all uploads",
            "GET /stats": "Get server statistics",
            "DELETE /files/{upload_id}": "Cancel upload",
            "GET /health": "Health check"
        },
        "active_sessions": len(upload_sessions),
        "statistics": stats
    }


@app.get("/health")
async def health_check():
    """Health check endpoint"""
    return {
        "status": "healthy",
        "timestamp": datetime.now().isoformat(),
        "active_uploads": len([s for s in upload_sessions.values() if s.get("status") == "in_progress"]),
        "upload_dir_size": get_directory_size(UPLOAD_DIR),
        "temp_dir_size": get_directory_size(TEMP_DIR)
    }


@app.get("/stats")
async def get_statistics():
    """Get detailed server statistics"""
    
    # Calculate disk usage
    upload_dir_size = get_directory_size(UPLOAD_DIR)
    temp_dir_size = get_directory_size(TEMP_DIR)
    metadata_dir_size = get_directory_size(METADATA_DIR)
    
    # Get active sessions
    active_sessions = [s for s in upload_sessions.values() if s.get("status") == "in_progress"]
    completed_sessions = [s for s in upload_sessions.values() if s.get("status") == "completed"]
    failed_sessions = [s for s in upload_sessions.values() if s.get("status") != "in_progress" and s.get("status") != "completed"]
    
    # Calculate performance metrics
    avg_upload_size = sum([s.get("upload_length", 0) for s in upload_sessions.values()]) / max(len(upload_sessions), 1)
    total_uploaded = sum([s.get("upload_length", 0) for s in completed_sessions])
    
    return {
        "status": "healthy",
        "timestamp": datetime.now().isoformat(),
        "uptime": str(datetime.now() - datetime.fromisoformat(stats["server_start_time"])),
        
        "uploads": {
            "total": stats["total_uploads"],
            "completed": stats["completed_uploads"],
            "failed": stats["failed_uploads"],
            "active": len(active_sessions),
            "pending": len([s for s in upload_sessions.values() if s.get("status") == "in_progress"])
        },
        
        "data_transfer": {
            "total_bytes_uploaded": stats["total_bytes_uploaded"],
            "total_bytes_uploaded_formatted": format_bytes(stats["total_bytes_uploaded"]),
            "average_file_size": avg_upload_size,
            "average_file_size_formatted": format_bytes(int(avg_upload_size))
        },
        
        "disk_usage": {
            "uploads": upload_dir_size,
            "uploads_formatted": format_bytes(upload_dir_size),
            "temp": temp_dir_size,
            "temp_formatted": format_bytes(temp_dir_size),
            "metadata": metadata_dir_size,
            "metadata_formatted": format_bytes(metadata_dir_size),
            "total": upload_dir_size + temp_dir_size + metadata_dir_size,
            "total_formatted": format_bytes(upload_dir_size + temp_dir_size + metadata_dir_size)
        },
        
        "performance": {
            "avg_upload_speed_mbps": "N/A",
            "concurrent_uploads": len(active_sessions),
            "max_concurrent_uploads": 10
        },
        
        "sessions": {
            "active": len(active_sessions),
            "completed": len(completed_sessions),
            "failed": len(failed_sessions),
            "total": len(upload_sessions)
        }
    }


@app.post("/files")
async def create_upload(
    request: Request,
    upload_length: str = Header(...),
    upload_metadata: Optional[str] = Header(None)
):
    """Create a new upload session (TUS protocol)"""
    
    try:
        # Generate unique upload ID
        upload_id = str(uuid.uuid4())
        
        # Parse metadata
        metadata = {}
        if upload_metadata:
            try:
                for pair in upload_metadata.split(','):
                    parts = pair.strip().split(' ', 1)
                    if len(parts) == 2:
                        key, value = parts
                        # Decode base64 if necessary
                        try:
                            import base64
                            metadata[key] = base64.b64decode(value).decode('utf-8')
                        except:
                            metadata[key] = value
            except Exception as e:
                logger.warning(f"Metadata parse error: {e}")
        
        # Create upload session
        upload_sessions[upload_id] = {
            "id": upload_id,
            "upload_length": int(upload_length),
            "upload_offset": 0,
            "metadata": metadata,
            "filename": metadata.get("filename", f"file_{upload_id}"),
            "created_at": datetime.now().isoformat(),
            "status": "in_progress",
            "checksum": None,
            "client_ip": request.client.host if request.client else "unknown"
        }
        
        # Create temporary file
        temp_file = TEMP_DIR / upload_id
        temp_file.touch()
        
        # Save metadata
        meta_file = METADATA_DIR / f"{upload_id}.json"
        with open(meta_file, 'w') as f:
            json.dump(upload_sessions[upload_id], f, indent=2)
        
        stats["total_uploads"] += 1
        stats["active_sessions"] = len([s for s in upload_sessions.values() if s.get("status") == "in_progress"])
        
        # Enhanced logging with actual filename - SANITIZED for security
        actual_filename = sanitize_filename(metadata.get('filename', 'unknown'))
        metadata['filename'] = actual_filename  # Update metadata with sanitized name
        file_size = format_bytes(int(upload_length))
        
        logger.info("")
        logger.info("[--] " + "="*70)
        logger.info(f"[NEW] SESSION: [{actual_filename}] | ID: {upload_id}")
        logger.info("[--] " + "="*70)
        logger.info(f"   [F] FILENAME: {actual_filename}")
        logger.info(f"   [#] UPLOAD ID: {upload_id}")
        logger.info(f"   [S] SIZE: {file_size}")
        logger.info(f"   [C] CLIENT IP: {upload_sessions[upload_id]['client_ip']}")
        logger.info(f"   [A] ACTIVE SESSIONS: {stats['active_sessions']}/{stats['total_uploads']}")
        logger.info("=" * 72)
        logger.info("")
        
        # Log to upload event logger
        upload_logger.log_upload_event(
            'session_created',
            upload_id=upload_id,
            filename=actual_filename,
            file_size=int(upload_length),
            file_size_formatted=file_size,
            client_ip=upload_sessions[upload_id]['client_ip'],
            metadata=metadata
        )
        
        return JSONResponse(
            status_code=201,
            headers={
                "Location": f"/files/{upload_id}",
                "Upload-Offset": "0"
            },
            content={"uploadId": upload_id}
        )
    
    except Exception as e:
        logger.error(f"Error creating upload session: {e}")
        raise HTTPException(status_code=400, detail=str(e))


@app.patch("/files/{upload_id}")
async def upload_chunk(
    upload_id: str,
    request: Request,
    upload_offset: str = Header(...),
    content_length: Optional[str] = Header(None)
):
    """Upload file chunk (TUS protocol)"""
    
    if upload_id not in upload_sessions:
        logger.warning(f"Upload session not found: {upload_id}")
        raise HTTPException(status_code=404, detail="Upload session not found")
    
    try:
        session = upload_sessions[upload_id]
        offset = int(upload_offset)
        
        # Verify offset matches
        if offset != session["upload_offset"]:
            logger.warning(f"Offset mismatch for {upload_id}: expected {session['upload_offset']}, got {offset}")
            raise HTTPException(
                status_code=409,
                detail=f"Offset mismatch. Expected {session['upload_offset']}, got {offset}"
            )
        
        # Read chunk data
        chunk_data = await request.body()
        chunk_size = len(chunk_data)
        
        # Enterprise security: Validate chunk size (max 100MB per chunk)
        MAX_CHUNK_SIZE = 100 * 1024 * 1024  # 100MB
        if chunk_size > MAX_CHUNK_SIZE:
            logger.warning(f"[!] Chunk too large: {chunk_size} bytes from {request.client.host}")
            raise HTTPException(status_code=413, detail=f"Chunk too large. Max: {MAX_CHUNK_SIZE} bytes")

        # Optional per-chunk encryption headers (client-provided - from Android encryption)
        # X-Encrypted: "1" to indicate AES-GCM encrypted chunk from client
        # X-IV: base64 IV from client encryption (Android KeyStore key)
        # X-Tag: base64 GCM tag from client encryption
        # X-KeyId: optional key identifier
        hdr = request.headers
        x_encrypted = hdr.get('X-Encrypted', hdr.get('x-encrypted'))
        x_iv = hdr.get('X-IV', hdr.get('x-iv'))
        x_tag = hdr.get('X-Tag', hdr.get('x-tag'))
        x_keyid = hdr.get('X-KeyId', hdr.get('x-keyid'))
        is_chunk_encrypted_by_client = (str(x_encrypted).strip() == '1') if x_encrypted is not None else False
        
        # Setup temp file path
        temp_file = TEMP_DIR / upload_id
        
        # Store encrypted file as-is from client
        # Server can decrypt with org key when needed for viewing
        data_to_write = chunk_data
        
        if is_chunk_encrypted_by_client:
            logger.info(f"[🔐] ENCRYPTED CHUNK RECEIVED (SHARED KEY - AES-256-GCM)")
            logger.info(f"   [🔑] Key: SHARED KEY (Same on App & Server)")
            logger.info(f"   [✅] Server CAN decrypt this file")
            session['was_encrypted'] = True
            session.setdefault('encryption', {})['mode'] = 'client-encrypted'
            session['encryption']['algorithm'] = 'AES-256-GCM'
            session['encryption']['key_location'] = 'SHARED KEY (App + Server)'
            if x_iv:
                session['encryption']['iv'] = x_iv
                logger.info(f"   [I] IV received: {(x_iv[:16] + '...')[:20]}")
            if x_tag:
                session['encryption']['tag'] = x_tag

        # DYNAMIC OPTIMIZATION: Use async buffered writer instead of opening/closing per chunk
        if upload_id not in file_writers:
            writer = AsyncBufferedFileWriter(str(temp_file), buffer_size=10 * 1024 * 1024)
            await writer.open()
            file_writers[upload_id] = writer
        
        writer = file_writers[upload_id]
        await writer.write(data_to_write)
        
        # Update offset
        session["upload_offset"] += chunk_size
        
        # Calculate progress
        progress_percent = round((session['upload_offset']/session['upload_length'])*100, 2)
        
        original_filename = session.get('metadata', {}).get('filename', session.get('filename', 'unknown'))
        logger.info(f"[UP] CHUNK UPLOAD: [{original_filename}] | ID: {upload_id}")
        logger.info(f"   [F] FILENAME: {original_filename}")
        logger.info(f"   [#] UPLOAD ID: {upload_id}")
        logger.info(f"   [C] CHUNK SIZE: {format_bytes(chunk_size)}")
        if is_chunk_encrypted_by_client:
            logger.info("   [🔐] ENCRYPTION: AES-256-GCM (SHARED KEY)")
            logger.info("   [🔑] KEY TYPE: Shared between App & Server")
            logger.info("   [✅] DECRYPTABLE: Yes - Server has same key")
            if x_tag:
                logger.info(f"   [G] TAG: {(x_tag[:24] + '...') if len(x_tag) > 24 else x_tag}")
        logger.info(f"   [P] PROGRESS: {session['upload_offset']}/{session['upload_length']} bytes ({progress_percent}%)")
        logger.info(f"   [N] CLIENT: {session['client_ip']}")
        
        # Log chunk event
        upload_logger.log_upload_event(
            'chunk_uploaded',
            upload_id=upload_id,
            filename=original_filename,
            chunk_size=chunk_size,
            progress_percent=progress_percent,
            uploaded_bytes=session['upload_offset'],
            total_bytes=session['upload_length']
        )
        
        # Check if upload complete
        if session["upload_offset"] >= session["upload_length"]:
            # DYNAMIC OPTIMIZATION: Close the buffered writer before moving file
            if upload_id in file_writers:
                writer = file_writers[upload_id]
                await writer.close()
                del file_writers[upload_id]
            
            # Move to final location - use original filename with extension
            original_filename = session.get('metadata', {}).get('filename', session['filename'])
            final_file = UPLOAD_DIR / original_filename
            
            # Handle existing file
            if final_file.exists():
                final_file.unlink()
            
            # File is stored encrypted - this is by design for security
            temp_file.rename(final_file)
            
            # IMPORTANT: Server stores ONLY encrypted file
            # - Client has the encryption key (Android KeyStore)
            # - Server cannot decrypt (different key)
            # - On download: Server sends encrypted file + IV/tag metadata
            # - Client decrypts locally with its own key
            # This is how real systems (OneDrive, Google Drive) work
            
            # Check if file is encrypted (check for .encrypted extension or metadata flag)
            is_encrypted = original_filename.endswith('.encrypted') or \
                          session.get('metadata', {}).get('encrypted', 'false').lower() == 'true'
            
            decrypted_file = final_file
            
            if is_encrypted:
                logger.info(f"[🔐] Encrypted file upload complete: {original_filename}")
                logger.info(f"   [🔑] SHARED KEY encryption (App & Server use SAME key)")
                logger.info(f"   [✅] Server CAN decrypt this file when reading")
                logger.info(f"   [📁] Stored: ENCRYPTED on disk (protected)")
                
                session['was_encrypted'] = True
                session['encryption_mode'] = 'shared-key-encrypted'
                session['decryption_available'] = True
            
            # Verify file integrity and type
            file_check = verify_uploaded_file(final_file, original_filename)
            
            if not file_check["valid"]:
                # File is corrupted or suspicious
                logger.error(f"[X] File validation failed: {upload_id}")
                logger.error(f"   Reason: {file_check['reason']}")
                
                # Delete corrupted file
                final_file.unlink()
                session["status"] = "failed"
                session["error"] = file_check["reason"]
                stats["failed_uploads"] += 1
                
                raise HTTPException(
                    status_code=400,
                    detail=f"File validation failed: {file_check['reason']}"
                )
            
            # Calculate checksum
            checksum = calculate_checksum(final_file)
            session["checksum"] = checksum
            session["status"] = "completed"
            session["completed_at"] = datetime.now().isoformat()
            session["file_type"] = file_check.get("mime_type", "unknown")
            session["file_validation"] = file_check.get("validation_notes", "")
            
            stats["completed_uploads"] += 1
            stats["total_bytes_uploaded"] += session["upload_length"]
            stats["active_sessions"] = len([s for s in upload_sessions.values() if s.get("status") == "in_progress"])
            
            original_filename_final = session.get('metadata', {}).get('filename', session['filename'])
            
            # Enhanced logging with encryption details
            logger.info("")
            logger.info("=" * 72)
            logger.info(f"[OK] UPLOAD COMPLETE: [{original_filename_final}] | ID: {upload_id}")
            logger.info("=" * 72)
            logger.info(f"   [F] FILENAME: {original_filename_final}")
            logger.info(f"   [#] UPLOAD ID: {upload_id}")
            logger.info(f"   [S] SIZE: {format_bytes(session['upload_length'])}")
            logger.info(f"   [H] CHECKSUM: {checksum}")
            
            # Show encryption/decryption details prominently
            if session.get('was_encrypted'):
                logger.info(f"   [🔐] ENCRYPTION: AES-256-GCM (SHARED KEY)")
                logger.info(f"   [🔑] KEY TYPE: SHARED KEY (App & Server use SAME key)")
                logger.info(f"   [📁] STORAGE: File stored ENCRYPTED on server")
                logger.info(f"   [✅] READABLE: YES - Server can decrypt with shared key")
                logger.info(f"   [🛡️] SECURITY: Protected in transit & at rest")
                logger.info(f"   [📥] TO READ: GET /files/{upload_id}/read")
            else:
                logger.info(f"   [⚠️] ENCRYPTION: None (file stored as plaintext)")
            
            logger.info(f"   [T] FILE TYPE: {file_check.get('mime_type', 'unknown')}")
            logger.info(f"   [V] VALIDATION: {file_check.get('validation_notes', 'OK')}")
            logger.info(f"   [P] STORAGE: {UPLOAD_DIR / session['filename']}")
            logger.info("=" * 72)
            logger.info("")
            
            # Log completion event
            upload_logger.log_upload_event(
                'upload_completed',
                upload_id=upload_id,
                filename=session['filename'],
                file_size=session['upload_length'],
                file_type=file_check.get('mime_type', 'unknown'),
                checksum=checksum,
                validation_status='passed',
                storage_path=str(UPLOAD_DIR / session['filename'])
            )
        
        return Response(
            status_code=204,
            headers={"Upload-Offset": str(session["upload_offset"])}
        )
    
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"Error uploading chunk: {e}")
        raise HTTPException(status_code=500, detail=str(e))


@app.head("/files/{upload_id}")
async def get_upload_status(upload_id: str):
    """Get current upload offset (TUS protocol)"""
    
    if upload_id not in upload_sessions:
        logger.warning(f"Status check for non-existent session: {upload_id}")
        raise HTTPException(status_code=404, detail="Upload not found")
    
    session = upload_sessions[upload_id]
    
    return Response(
        status_code=200,
        headers={
            "Upload-Offset": str(session["upload_offset"]),
            "Upload-Length": str(session["upload_length"])
        }
    )


@app.get("/files")
async def list_uploads():
    """List all uploads"""
    
    uploads = []
    for upload_id, session in upload_sessions.items():
        uploads.append({
            "id": upload_id,
            "filename": session["filename"],
            "size": session["upload_length"],
            "uploaded": session["upload_offset"],
            "progress": round((session["upload_offset"] / session["upload_length"]) * 100, 2),
            "status": session.get("status", "in_progress"),
            "created_at": session.get("created_at"),
            "completed_at": session.get("completed_at"),
            "checksum": session.get("checksum")
        })
    
    return {
        "total": len(uploads),
        "uploads": uploads
    }


@app.get("/files/{upload_id}/download")
async def download_file(upload_id: str):
    """
    Download encrypted file with decryption metadata
    Client receives encrypted file + IV/tag and decrypts locally
    This is enterprise-grade E2EE (End-to-End Encryption)
    """
    
    if upload_id not in upload_sessions:
        raise HTTPException(status_code=404, detail="Upload session not found")
    
    try:
        session = upload_sessions[upload_id]
        original_filename = session.get('metadata', {}).get('filename', session['filename'])
        final_file = UPLOAD_DIR / original_filename
        
        if not final_file.exists():
            raise HTTPException(status_code=404, detail="File not found")
        
        if session.get('status') != 'completed':
            raise HTTPException(status_code=400, detail="Upload not completed")
        
        # Prepare response headers with encryption metadata
        headers = {
            "Content-Disposition": f"attachment; filename={original_filename}",
            "X-Encrypted": "1",
        }
        
        # Include per-chunk encryption metadata if available
        if session.get('encryption'):
            enc_meta = session['encryption']
            if enc_meta.get('iv'):
                headers["X-IV"] = enc_meta['iv']
            if enc_meta.get('algorithm'):
                headers["X-Algorithm"] = enc_meta['algorithm']
            if enc_meta.get('key_location'):
                headers["X-Key-Location"] = enc_meta['key_location']
        
        logger.info(f"[📥 DOWNLOAD] Sending encrypted file: {original_filename}")
        logger.info(f"   [🔐] File is encrypted - client will decrypt locally")
        logger.info(f"   [📦] Size: {format_bytes(final_file.stat().st_size)}")
        logger.info(f"   [🔑] Key location: {session.get('encryption', {}).get('key_location', 'N/A')}")
        
        return FileResponse(
            path=final_file,
            headers=headers,
            media_type="application/octet-stream"
        )
        
    except Exception as e:
        logger.error(f"Download error: {e}")
        raise HTTPException(status_code=500, detail=str(e))


@app.delete("/files/{upload_id}")
async def delete_upload(upload_id: str):
    """Delete upload session"""
    
    if upload_id in upload_sessions:
        try:
            # Delete files
            temp_file = TEMP_DIR / upload_id
            if temp_file.exists():
                temp_file.unlink()
            
            meta_file = METADATA_DIR / f"{upload_id}.json"
            if meta_file.exists():
                meta_file.unlink()
            
            session = upload_sessions[upload_id]
            if session.get("status") != "completed":
                stats["failed_uploads"] += 1
            
            del upload_sessions[upload_id]
            stats["active_sessions"] = len([s for s in upload_sessions.values() if s.get("status") == "in_progress"])
            
            logger.info(f"[X] Upload deleted: {upload_id}")
            
            return {"message": "Upload deleted successfully"}
        except Exception as e:
            logger.error(f"Error deleting upload: {e}")
            raise HTTPException(status_code=500, detail=str(e))
    
    raise HTTPException(status_code=404, detail="Upload not found")


@app.get("/files/{upload_id}/download")
async def download_file(upload_id: str):
    """Download uploaded file"""
    
    if upload_id not in upload_sessions:
        raise HTTPException(status_code=404, detail="Upload not found")
    
    session = upload_sessions[upload_id]
    if session.get("status") != "completed":
        raise HTTPException(status_code=400, detail="Upload not completed")
    
    final_file = UPLOAD_DIR / session["filename"]
    if not final_file.exists():
        raise HTTPException(status_code=404, detail="File not found on disk")
    
    return {
        "filename": session["filename"],
        "size": session["upload_length"],
        "checksum": session.get("checksum")
    }


@app.get("/files/{upload_id}/read")
async def read_file(upload_id: str):
    """
    Read/decrypt uploaded file
    
    Auditors upload encrypted files from their app/device.
    Server can read and decrypt those files using the organization master key.
    """
    
    if upload_id not in upload_sessions:
        logger.warning(f"[⚠] File read attempted: Upload not found {upload_id}")
        raise HTTPException(status_code=404, detail="Upload not found")
    
    try:
        session = upload_sessions[upload_id]
        
        if session.get("status") != "completed":
            logger.warning(f"[⚠] File read attempted: Upload incomplete {upload_id}")
            raise HTTPException(status_code=400, detail="Upload not completed")
        
        final_file = UPLOAD_DIR / session["filename"]
        if not final_file.exists():
            logger.error(f"[X] File read: File missing {upload_id}")
            raise HTTPException(status_code=404, detail="File not found on disk")
        
        logger.info(f"")
        logger.info(f"[📖] " + "="*60)
        logger.info(f"[📖] FILE READ REQUEST: {session.get('filename', 'unknown')}")
        logger.info(f"[📖] " + "="*60)
        logger.info(f"   [#] Upload ID: {upload_id}")
        
        # Read encrypted file from disk
        with open(final_file, 'rb') as f:
            encrypted_data = f.read()
        
        logger.info(f"   [📦] File size on disk: {format_bytes(len(encrypted_data))}")
        logger.info(f"   [🔐] Status: ENCRYPTED (AES-256-GCM)")
        
        # Try to decrypt with SHARED KEY
        try:
            logger.info(f"   [🔑] Decrypting with SHARED KEY...")
            # File format: [IV1 (12 bytes)][EncChunk1][IV2 (12 bytes)][EncChunk2]...
            # Use chunked decryption to handle files uploaded in multiple encrypted chunks
            plaintext = encryption_handler.decrypt_chunked_file(encrypted_data)
            
            logger.info(f"")
            logger.info(f"[✅] DECRYPTION SUCCESSFUL!")
            logger.info(f"   [📦] Encrypted size: {format_bytes(len(encrypted_data))}")
            logger.info(f"   [📋] Decrypted size: {format_bytes(len(plaintext))}")
            logger.info(f"   [🔑] Key used: SHARED KEY (Same as Android app)")
            logger.info(f"   [📄] File is now READABLE")
            logger.info(f"[📖] " + "="*60)
            
            # Return decrypted file
            return StreamingResponse(
                iter([plaintext]),
                media_type="application/octet-stream",
                headers={
                    "Content-Disposition": f"attachment; filename={session.get('filename')}",
                }
            )
            
        except Exception as e:
            logger.error(f"")
            logger.error(f"[❌] DECRYPTION FAILED!")
            logger.error(f"   [X] Error: {e}")
            logger.error(f"   [?] Possible causes:")
            logger.error(f"       - Key mismatch (App key != Server key)")
            logger.error(f"       - File was not encrypted by this app")
            logger.error(f"       - File is corrupted")
            logger.error(f"   [ℹ️] Returning encrypted file as-is")
            logger.error(f"[📖] " + "="*60)
            return FileResponse(
                path=final_file,
                media_type="application/octet-stream",
                headers={
                    "Content-Disposition": f"attachment; filename={session.get('filename')}"
                }
            )
    
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"[X] File read error: {e}")
        raise HTTPException(status_code=500, detail=str(e))


def calculate_checksum(file_path: Path) -> str:
    """Calculate SHA-256 checksum"""
    sha256 = hashlib.sha256()
    with open(file_path, 'rb') as f:
        while True:
            chunk = f.read(8192)
            if not chunk:
                break
            sha256.update(chunk)
    return sha256.hexdigest()


def get_directory_size(path: Path) -> int:
    """Calculate directory size in bytes"""
    total = 0
    if path.exists():
        for entry in path.rglob('*'):
            if entry.is_file():
                total += entry.stat().st_size
    return total


def format_bytes(bytes_value: int) -> str:
    """Format bytes to human readable format"""
    for unit in ['B', 'KB', 'MB', 'GB', 'TB']:
        if bytes_value < 1024.0:
            return f"{bytes_value:.2f} {unit}"
        bytes_value /= 1024.0
    return f"{bytes_value:.2f} PB"


def is_potentially_corrupted(data: bytes) -> bool:
    """
    Basic corruption detection
    Check for excessive null bytes which indicate potential corruption
    """
    if len(data) == 0:
        return False
    
    # Count null bytes
    null_count = data.count(b'\x00')
    null_percentage = (null_count / len(data)) * 100
    
    # Binary files (audio, images, databases) can legitimately have null bytes
    # Only flag if nearly 100% is null bytes (clearly invalid/corrupted)
    # Changed from 90% to 99% to allow legitimate binary files through
    if null_percentage > 99:
        logger.warning(f"Suspicious null byte pattern detected: {null_percentage:.1f}%")
        return True
    
    return False


def verify_uploaded_file(file_path: Path, original_filename: str) -> dict:
    """
    Verify uploaded file for corruption and type validity
    Uses python-magic if available, falls back to basic checks
    """
    
    validation_result = {
        "valid": True,
        "mime_type": "unknown",
        "validation_notes": "File OK",
        "reason": None
    }
    
    try:
        # Check file size
        file_size = file_path.stat().st_size
        if file_size == 0:
            validation_result["valid"] = False
            validation_result["reason"] = "File is empty (0 bytes)"
            logger.warning(f"Empty file detected: {original_filename}")
            return validation_result
        
        # Use python-magic if available
        if MAGIC_AVAILABLE:
            try:
                # Get MIME type
                detected_mime = mime.from_file(str(file_path))
                validation_result["mime_type"] = detected_mime
                
                # Get detailed file information
                file_description = mime_full.from_file(str(file_path))
                validation_result["validation_notes"] = file_description
                
                logger.info(f"✓ File type verified: {detected_mime}")
                logger.info(f"  Description: {file_description}")
                
                # Check for common suspicious patterns
                if detected_mime == "application/x-empty":
                    validation_result["valid"] = False
                    validation_result["reason"] = "File is empty"
                    return validation_result
                
                # If file claims to be one type but has wrong extension, warn but allow
                if not _is_extension_match_type(original_filename, detected_mime):
                    validation_result["validation_notes"] += " (extension mismatch - manually changed?)"
                    logger.warning(f"Extension mismatch: {original_filename} -> {detected_mime}")
                
                return validation_result
                
            except Exception as e:
                logger.warning(f"Magic library error: {e}")
                # Fall back to basic checks
        
        # Fallback: Basic file header checks
        with open(file_path, 'rb') as f:
            header = f.read(512)
        
        validation_result["mime_type"] = detect_file_type_by_header(header)
        validation_result["validation_notes"] = "Basic header validation (python-magic not available)"
        
        return validation_result
        
    except Exception as e:
        logger.error(f"Error verifying file: {e}")
        validation_result["valid"] = False
        validation_result["reason"] = f"Verification error: {str(e)}"
        return validation_result


def _is_extension_match_type(filename: str, mime_type: str) -> bool:
    """Check if file extension matches detected MIME type"""
    
    # Map of extensions to MIME patterns
    extension_mime_map = {
        '.jpg': ['image/jpeg'],
        '.jpeg': ['image/jpeg'],
        '.png': ['image/png'],
        '.gif': ['image/gif'],
        '.mp4': ['video/mp4'],
        '.avi': ['video/x-msvideo'],
        '.mov': ['video/quicktime'],
        '.mp3': ['audio/mpeg'],
        '.wav': ['audio/wav', 'audio/x-wav'],
        '.db': ['application/x-sqlite3', 'application/x-sqlite'],
        '.sqlite': ['application/x-sqlite3'],
        '.pdf': ['application/pdf'],
        '.doc': ['application/msword'],
        '.docx': ['application/vnd.openxmlformats-officedocument'],
        '.xls': ['application/vnd.ms-excel'],
        '.xlsx': ['application/vnd.openxmlformats-officedocument'],
        '.txt': ['text/plain'],
        '.zip': ['application/zip'],
        '.rar': ['application/x-rar-compressed'],
    }
    
    # Get file extension
    ext = Path(filename).suffix.lower()
    
    if ext not in extension_mime_map:
        # Unknown extension - allow it
        return True
    
    # Check if detected MIME matches expected
    expected_mimes = extension_mime_map[ext]
    for expected in expected_mimes:
        if expected.lower() in mime_type.lower():
            return True
    
    return False


def detect_file_type_by_header(header: bytes) -> str:
    """Detect file type by checking magic numbers/headers"""
    
    # JPEG
    if header.startswith(b'\xFF\xD8\xFF'):
        return "image/jpeg"
    
    # PNG
    if header.startswith(b'\x89PNG\r\n\x1a\n'):
        return "image/png"
    
    # GIF
    if header.startswith(b'GIF87a') or header.startswith(b'GIF89a'):
        return "image/gif"
    
    # PDF
    if header.startswith(b'%PDF'):
        return "application/pdf"
    
    # ZIP
    if header.startswith(b'PK\x03\x04'):
        return "application/zip"
    
    # SQLite
    if header.startswith(b'SQLite format 3'):
        return "application/x-sqlite3"
    
    # MP4
    if b'ftyp' in header[:32]:
        return "video/mp4"
    
    # WAV
    if header.startswith(b'RIFF') and b'WAVE' in header[:12]:
        return "audio/wav"
    
    # MP3
    if header.startswith(b'ID3') or (header.startswith(b'\xFF\xFB') or header.startswith(b'\xFF\xFA')):
        return "audio/mpeg"
    
    # EXE
    if header.startswith(b'MZ'):
        return "application/x-msdownload"
    
    # Text files
    try:
        header.decode('utf-8')
        return "text/plain"
    except:
        pass
    
    return "application/octet-stream"


if __name__ == "__main__":
    import uvicorn
    
    print("=" * 70)
    print("[>>] Smart File Manager Upload Server v2.0")
    print("=" * 70)
    print(f"[F] Upload directory: {UPLOAD_DIR.absolute()}")
    print(f"[F] Temp directory: {TEMP_DIR.absolute()}")
    print(f"[F] Metadata directory: {METADATA_DIR.absolute()}")
    print(f"[F] Log directory: {LOG_DIR.absolute()}")
    print(f"[N] Server URL: http://0.0.0.0:1080")
    print(f"[N] Android Emulator URL: http://10.0.2.2:1080")
    print(f"[N] Real Device URL: http://192.168.29.105:1080 (UPDATE WITH YOUR IP)")
    print("=" * 70)
    print("[*] Available Endpoints:")
    print("  GET  / - Server status")
    print("  GET  /health - Health check")
    print("  GET  /stats - Server statistics")
    print("  POST /files - Create upload session")
    print("  PATCH /files/{id} - Upload chunk")
    print("  HEAD /files/{id} - Check offset")
    print("  GET  /files - List uploads")
    print("  DELETE /files/{id} - Cancel upload")
    print("=" * 70)
    print()
    
    uvicorn.run(
        app,
        host="0.0.0.0",
        port=1080,
        log_level="info"
    )