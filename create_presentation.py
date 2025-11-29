"""
Smart File Manager - Hackathon Presentation Generator
Creates a professional PowerPoint presentation
"""

from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE
from pptx.oxml.ns import nsmap
from pptx.oxml import parse_xml

# Create presentation
prs = Presentation()
prs.slide_width = Inches(13.333)
prs.slide_height = Inches(7.5)

# Color scheme
PRIMARY_COLOR = RGBColor(0, 112, 192)      # Blue
SECONDARY_COLOR = RGBColor(0, 176, 80)     # Green
ACCENT_COLOR = RGBColor(255, 192, 0)       # Orange
DARK_COLOR = RGBColor(32, 32, 32)          # Dark gray
WHITE = RGBColor(255, 255, 255)

def add_title_slide(title, subtitle):
    slide_layout = prs.slide_layouts[6]  # Blank
    slide = prs.slides.add_slide(slide_layout)
    
    # Background shape
    shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, prs.slide_height)
    shape.fill.solid()
    shape.fill.fore_color.rgb = PRIMARY_COLOR
    shape.line.fill.background()
    
    # Title
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(2.5), Inches(12.333), Inches(1.5))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = title
    p.font.size = Pt(54)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    # Subtitle
    sub_box = slide.shapes.add_textbox(Inches(0.5), Inches(4.2), Inches(12.333), Inches(1))
    tf = sub_box.text_frame
    p = tf.paragraphs[0]
    p.text = subtitle
    p.font.size = Pt(28)
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    return slide

def add_content_slide(title, bullets, highlight_color=None):
    slide_layout = prs.slide_layouts[6]  # Blank
    slide = prs.slides.add_slide(slide_layout)
    
    # Title bar
    title_shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, Inches(1.2))
    title_shape.fill.solid()
    title_shape.fill.fore_color.rgb = PRIMARY_COLOR
    title_shape.line.fill.background()
    
    # Title text
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(0.3), Inches(12), Inches(0.8))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = title
    p.font.size = Pt(36)
    p.font.bold = True
    p.font.color.rgb = WHITE
    
    # Content
    content_box = slide.shapes.add_textbox(Inches(0.7), Inches(1.6), Inches(12), Inches(5.5))
    tf = content_box.text_frame
    tf.word_wrap = True
    
    for i, bullet in enumerate(bullets):
        if i == 0:
            p = tf.paragraphs[0]
        else:
            p = tf.add_paragraph()
        
        p.text = "• " + bullet
        p.font.size = Pt(24)
        p.font.color.rgb = DARK_COLOR
        p.space_after = Pt(12)
        p.level = 0
    
    return slide

def add_two_column_slide(title, left_title, left_items, right_title, right_items):
    slide_layout = prs.slide_layouts[6]
    slide = prs.slides.add_slide(slide_layout)
    
    # Title bar
    title_shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, Inches(1.2))
    title_shape.fill.solid()
    title_shape.fill.fore_color.rgb = PRIMARY_COLOR
    title_shape.line.fill.background()
    
    # Title text
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(0.3), Inches(12), Inches(0.8))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = title
    p.font.size = Pt(36)
    p.font.bold = True
    p.font.color.rgb = WHITE
    
    # Left column header
    left_header = slide.shapes.add_textbox(Inches(0.5), Inches(1.5), Inches(5.5), Inches(0.5))
    tf = left_header.text_frame
    p = tf.paragraphs[0]
    p.text = left_title
    p.font.size = Pt(24)
    p.font.bold = True
    p.font.color.rgb = PRIMARY_COLOR
    
    # Left content
    left_box = slide.shapes.add_textbox(Inches(0.5), Inches(2.1), Inches(5.5), Inches(4.5))
    tf = left_box.text_frame
    tf.word_wrap = True
    for i, item in enumerate(left_items):
        if i == 0:
            p = tf.paragraphs[0]
        else:
            p = tf.add_paragraph()
        p.text = "• " + item
        p.font.size = Pt(20)
        p.font.color.rgb = DARK_COLOR
        p.space_after = Pt(8)
    
    # Right column header
    right_header = slide.shapes.add_textbox(Inches(6.8), Inches(1.5), Inches(5.5), Inches(0.5))
    tf = right_header.text_frame
    p = tf.paragraphs[0]
    p.text = right_title
    p.font.size = Pt(24)
    p.font.bold = True
    p.font.color.rgb = SECONDARY_COLOR
    
    # Right content
    right_box = slide.shapes.add_textbox(Inches(6.8), Inches(2.1), Inches(5.5), Inches(4.5))
    tf = right_box.text_frame
    tf.word_wrap = True
    for i, item in enumerate(right_items):
        if i == 0:
            p = tf.paragraphs[0]
        else:
            p = tf.add_paragraph()
        p.text = "• " + item
        p.font.size = Pt(20)
        p.font.color.rgb = DARK_COLOR
        p.space_after = Pt(8)
    
    return slide

def add_architecture_slide():
    slide_layout = prs.slide_layouts[6]
    slide = prs.slides.add_slide(slide_layout)
    
    # Title bar
    title_shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, Inches(1.2))
    title_shape.fill.solid()
    title_shape.fill.fore_color.rgb = PRIMARY_COLOR
    title_shape.line.fill.background()
    
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(0.3), Inches(12), Inches(0.8))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = "System Architecture"
    p.font.size = Pt(36)
    p.font.bold = True
    p.font.color.rgb = WHITE
    
    # Android App Box
    app_box = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(1), Inches(2), Inches(3), Inches(2))
    app_box.fill.solid()
    app_box.fill.fore_color.rgb = SECONDARY_COLOR
    app_box.line.color.rgb = DARK_COLOR
    
    app_text = slide.shapes.add_textbox(Inches(1.2), Inches(2.3), Inches(2.6), Inches(1.5))
    tf = app_text.text_frame
    p = tf.paragraphs[0]
    p.text = "Android App"
    p.font.size = Pt(20)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    p = tf.add_paragraph()
    p.text = "• File Selection"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    p = tf.add_paragraph()
    p.text = "• AES-256 Encryption"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    p = tf.add_paragraph()
    p.text = "• Chunked Upload"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    
    # Arrow 1
    arrow1 = slide.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, Inches(4.2), Inches(2.8), Inches(1.5), Inches(0.5))
    arrow1.fill.solid()
    arrow1.fill.fore_color.rgb = ACCENT_COLOR
    
    arrow_text = slide.shapes.add_textbox(Inches(4.2), Inches(2.3), Inches(1.5), Inches(0.4))
    tf = arrow_text.text_frame
    p = tf.paragraphs[0]
    p.text = "Encrypted"
    p.font.size = Pt(12)
    p.font.bold = True
    p.alignment = PP_ALIGN.CENTER
    
    # Server Box
    server_box = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(5.9), Inches(2), Inches(3), Inches(2))
    server_box.fill.solid()
    server_box.fill.fore_color.rgb = PRIMARY_COLOR
    server_box.line.color.rgb = DARK_COLOR
    
    server_text = slide.shapes.add_textbox(Inches(6.1), Inches(2.3), Inches(2.6), Inches(1.5))
    tf = server_text.text_frame
    p = tf.paragraphs[0]
    p.text = "Python Server"
    p.font.size = Pt(20)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    p = tf.add_paragraph()
    p.text = "• TUS Protocol"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    p = tf.add_paragraph()
    p.text = "• Resumable Uploads"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    p = tf.add_paragraph()
    p.text = "• Encrypted Storage"
    p.font.size = Pt(14)
    p.font.color.rgb = WHITE
    
    # Arrow 2
    arrow2 = slide.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, Inches(9.1), Inches(2.8), Inches(1.5), Inches(0.5))
    arrow2.fill.solid()
    arrow2.fill.fore_color.rgb = ACCENT_COLOR
    
    arrow_text2 = slide.shapes.add_textbox(Inches(9.1), Inches(2.3), Inches(1.5), Inches(0.4))
    tf = arrow_text2.text_frame
    p = tf.paragraphs[0]
    p.text = "Auto-Decrypt"
    p.font.size = Pt(12)
    p.font.bold = True
    p.alignment = PP_ALIGN.CENTER
    
    # Decrypted Storage Box
    storage_box = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(10.8), Inches(2), Inches(2), Inches(2))
    storage_box.fill.solid()
    storage_box.fill.fore_color.rgb = RGBColor(192, 0, 0)
    storage_box.line.color.rgb = DARK_COLOR
    
    storage_text = slide.shapes.add_textbox(Inches(10.9), Inches(2.5), Inches(1.8), Inches(1))
    tf = storage_text.text_frame
    p = tf.paragraphs[0]
    p.text = "Readable"
    p.font.size = Pt(18)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    p = tf.add_paragraph()
    p.text = "Files"
    p.font.size = Pt(18)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    # Security note at bottom
    note_box = slide.shapes.add_textbox(Inches(0.5), Inches(5), Inches(12), Inches(1.5))
    tf = note_box.text_frame
    p = tf.paragraphs[0]
    p.text = "Security Flow:"
    p.font.size = Pt(18)
    p.font.bold = True
    p.font.color.rgb = PRIMARY_COLOR
    p = tf.add_paragraph()
    p.text = "1. User selects file → 2. App encrypts with AES-256-GCM → 3. Encrypted chunks sent to server"
    p.font.size = Pt(16)
    p = tf.add_paragraph()
    p.text = "4. Server stores encrypted → 5. Auto-decrypt service decrypts for authorized access"
    p.font.size = Pt(16)
    
    return slide

def add_demo_slide():
    slide_layout = prs.slide_layouts[6]
    slide = prs.slides.add_slide(slide_layout)
    
    # Background
    bg = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, prs.slide_height)
    bg.fill.solid()
    bg.fill.fore_color.rgb = SECONDARY_COLOR
    bg.line.fill.background()
    
    # Title
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(2.8), Inches(12.333), Inches(1.5))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = "LIVE DEMO"
    p.font.size = Pt(72)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    # Subtitle
    sub_box = slide.shapes.add_textbox(Inches(0.5), Inches(4.5), Inches(12.333), Inches(1))
    tf = sub_box.text_frame
    p = tf.paragraphs[0]
    p.text = "Secure File Upload & Auto-Decryption"
    p.font.size = Pt(32)
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    return slide

def add_thank_you_slide():
    slide_layout = prs.slide_layouts[6]
    slide = prs.slides.add_slide(slide_layout)
    
    # Background
    bg = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, prs.slide_width, prs.slide_height)
    bg.fill.solid()
    bg.fill.fore_color.rgb = PRIMARY_COLOR
    bg.line.fill.background()
    
    # Title
    title_box = slide.shapes.add_textbox(Inches(0.5), Inches(2.5), Inches(12.333), Inches(1.5))
    tf = title_box.text_frame
    p = tf.paragraphs[0]
    p.text = "Thank You!"
    p.font.size = Pt(72)
    p.font.bold = True
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    # Questions
    q_box = slide.shapes.add_textbox(Inches(0.5), Inches(4.3), Inches(12.333), Inches(1))
    tf = q_box.text_frame
    p = tf.paragraphs[0]
    p.text = "Questions?"
    p.font.size = Pt(36)
    p.font.color.rgb = WHITE
    p.alignment = PP_ALIGN.CENTER
    
    return slide


# ============== CREATE SLIDES ==============

# Slide 1: Title
add_title_slide(
    "Smart File Manager",
    "Enterprise-Grade Secure File Upload System\nHackathon 2025"
)

# Slide 2: Problem Statement
add_content_slide(
    "The Problem",
    [
        "Enterprise data needs protection during transfer and storage",
        "Traditional uploads are vulnerable to man-in-the-middle attacks",
        "Large files (2GB+) fail due to network interruptions",
        "No visibility into upload progress or resumption capability",
        "Auditors need access to files but data must stay encrypted"
    ]
)

# Slide 3: Our Solution
add_content_slide(
    "Our Solution: Smart File Manager",
    [
        "End-to-End Encryption: AES-256-GCM military-grade encryption",
        "Resumable Uploads: TUS protocol handles network interruptions",
        "Large File Support: Handles files up to 2GB+ with chunking",
        "Auto-Decryption: Server-side service for authorized access",
        "Real-time Progress: Live upload status and speed monitoring"
    ]
)

# Slide 4: Architecture
add_architecture_slide()

# Slide 5: Key Features - Two Column
add_two_column_slide(
    "Key Features",
    "Android App",
    [
        "Modern Kotlin + Jetpack Compose",
        "AES-256-GCM encryption",
        "Adaptive chunk sizing",
        "Background upload service",
        "Automatic retry on failure",
        "Progress tracking"
    ],
    "Python Server",
    [
        "FastAPI + Uvicorn (async)",
        "TUS protocol support",
        "Encrypted file storage",
        "Auto-decrypt service",
        "Rate limiting & security",
        "Graceful shutdown"
    ]
)

# Slide 6: Security Features
add_content_slide(
    "Enterprise Security Features",
    [
        "AES-256-GCM Encryption - Same algorithm used by governments",
        "Shared Key Architecture - App & server use same key for decryption",
        "Path Traversal Protection - Filename sanitization prevents attacks",
        "Rate Limiting - Prevents DoS attacks (100 req/min per IP)",
        "Security Headers - X-Frame-Options, X-XSS-Protection enabled",
        "Input Validation - All user inputs validated and sanitized"
    ]
)

# Slide 7: Technical Highlights
add_content_slide(
    "Technical Highlights",
    [
        "Chunked Upload: Files split into optimal chunks (512KB - 8MB)",
        "IV Prepending: Each chunk has unique initialization vector",
        "Async I/O: Non-blocking file operations for high throughput",
        "Session Recovery: Upload sessions saved on server shutdown",
        "File Watcher: Auto-decrypt service monitors for new uploads",
        "CORS Protected: Only local/authorized origins allowed"
    ]
)

# Slide 8: Technology Stack
add_two_column_slide(
    "Technology Stack",
    "Frontend (Android)",
    [
        "Kotlin 1.9+",
        "Jetpack Compose UI",
        "Room Database",
        "OkHttp for networking",
        "Coroutines & Flow",
        "WorkManager"
    ],
    "Backend (Python)",
    [
        "Python 3.12",
        "FastAPI framework",
        "Uvicorn ASGI server",
        "Cryptography library",
        "Watchdog (file monitor)",
        "python-magic (file type)"
    ]
)

# Slide 9: Use Cases
add_content_slide(
    "Enterprise Use Cases",
    [
        "Healthcare: Secure patient records transfer (HIPAA compliant)",
        "Finance: Encrypted financial documents upload",
        "Legal: Confidential case files with audit trail",
        "Government: Classified document handling",
        "Enterprise: Large dataset transfers between offices"
    ]
)

# Slide 10: Demo Slide
add_demo_slide()

# Slide 11: Future Roadmap
add_content_slide(
    "Future Roadmap",
    [
        "HTTPS/TLS: SSL certificate for production deployment",
        "JWT Authentication: User login and access control",
        "Cloud Storage: AWS S3 / Azure Blob integration",
        "Key Management: HSM / KMS integration for enterprise keys",
        "Multi-tenant: Organization-based file isolation",
        "Mobile: iOS version using Swift"
    ]
)

# Slide 12: Thank You
add_thank_you_slide()


# Save presentation
output_path = "SmartFileManager_Presentation.pptx"
prs.save(output_path)
print(f"Presentation saved to: {output_path}")
print(f"Total slides: {len(prs.slides)}")
