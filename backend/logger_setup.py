"""
Advanced Logging System for Smart File Manager Backend
- Console logging with color coding
- File logging (info, warning, error in separate files)
- Structured JSON logging for uploads
- Performance metrics tracking
"""

import logging
import sys
from pathlib import Path
from datetime import datetime
import json

LOG_DIR = Path("logs")
LOG_DIR.mkdir(exist_ok=True)

class ColoredFormatter(logging.Formatter):
    """Custom formatter with color support for console output"""
    
    COLORS = {
        'DEBUG': '\033[36m',      # Cyan
        'INFO': '\033[32m',       # Green
        'WARNING': '\033[33m',    # Yellow
        'ERROR': '\033[91m',      # Red
        'CRITICAL': '\033[35m',   # Magenta
    }
    RESET = '\033[0m'
    
    def format(self, record):
        log_color = self.COLORS.get(record.levelname, '')
        record.msg = f"{log_color}{record.msg}{self.RESET}"
        return super().format(record)


def setup_logging(app_name: str = "SmartFileManager") -> logging.Logger:
    """
    Setup comprehensive logging system
    Returns configured logger for the app
    """
    
    logger = logging.getLogger(app_name)
    logger.setLevel(logging.DEBUG)
    
    # Prevent duplicate handlers
    if logger.hasHandlers():
        return logger
    
    # ===== CONSOLE HANDLER (stdout) =====
    console_handler = logging.StreamHandler(sys.stdout)
    console_handler.setLevel(logging.INFO)
    console_formatter = ColoredFormatter(
        '%(asctime)s - %(name)s - [%(levelname)s] - %(message)s',
        datefmt='%Y-%m-%d %H:%M:%S'
    )
    console_handler.setFormatter(console_formatter)
    logger.addHandler(console_handler)
    
    # ===== INFO LOG FILE =====
    info_file = LOG_DIR / f"{app_name}_info_{datetime.now().strftime('%Y%m%d')}.log"
    info_handler = logging.FileHandler(info_file, encoding='utf-8')
    info_handler.setLevel(logging.INFO)
    info_handler.addFilter(lambda record: record.levelno in [logging.INFO, logging.DEBUG])
    info_formatter = logging.Formatter(
        '%(asctime)s - %(name)s - [%(levelname)s] - %(message)s',
        datefmt='%Y-%m-%d %H:%M:%S'
    )
    info_handler.setFormatter(info_formatter)
    logger.addHandler(info_handler)
    
    # ===== WARNING LOG FILE =====
    warning_file = LOG_DIR / f"{app_name}_warning_{datetime.now().strftime('%Y%m%d')}.log"
    warning_handler = logging.FileHandler(warning_file, encoding='utf-8')
    warning_handler.setLevel(logging.WARNING)
    warning_handler.addFilter(lambda record: record.levelno == logging.WARNING)
    warning_formatter = logging.Formatter(
        '%(asctime)s - %(name)s - [%(levelname)s] - %(message)s\n'
        'File: %(filename)s | Function: %(funcName)s | Line: %(lineno)d',
        datefmt='%Y-%m-%d %H:%M:%S'
    )
    warning_handler.setFormatter(warning_formatter)
    logger.addHandler(warning_handler)
    
    # ===== ERROR LOG FILE =====
    error_file = LOG_DIR / f"{app_name}_error_{datetime.now().strftime('%Y%m%d')}.log"
    error_handler = logging.FileHandler(error_file, encoding='utf-8')
    error_handler.setLevel(logging.ERROR)
    error_formatter = logging.Formatter(
        '%(asctime)s - %(name)s - [%(levelname)s] - %(message)s\n'
        'File: %(filename)s | Function: %(funcName)s | Line: %(lineno)d\n'
        'Exception: %(exc_info)s\n' + '='*80,
        datefmt='%Y-%m-%d %H:%M:%S'
    )
    error_handler.setFormatter(error_formatter)
    logger.addHandler(error_handler)
    
    return logger


class UploadEventLogger:
    """
    Specialized logger for upload events with JSON serialization
    """
    
    def __init__(self, logger: logging.Logger):
        self.logger = logger
        self.events_file = LOG_DIR / f"upload_events_{datetime.now().strftime('%Y%m%d')}.jsonl"
    
    def log_upload_event(self, event_type: str, **details):
        """
        Log upload event as JSON (JSONL format - one JSON per line)
        
        Args:
            event_type: session_created, chunk_uploaded, upload_completed, upload_failed, etc.
            **details: Any additional details (filename, file_size, checksum, etc.)
        """
        event = {
            'timestamp': datetime.now().isoformat(),
            'event_type': event_type,
            'details': details
        }
        
        # Write to JSONL file
        with open(self.events_file, 'a', encoding='utf-8') as f:
            f.write(json.dumps(event) + '\n')
        
        # Also log to console/file
        self.logger.info(f"📝 EVENT: {event_type} | {details}")


def get_logger(name: str = "SmartFileManager") -> logging.Logger:
    """Get or create logger with name"""
    return logging.getLogger(name)
