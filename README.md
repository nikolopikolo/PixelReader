# PixelReader

**A lightweight, fast PDF & Word document reader for Wear OS (Pixel Watch 3) and Android.**

Transfer PDF (`.pdf`) and Word (`.docx`, `.doc`) files wirelessly over local Wi-Fi from your Android phone to your Wear OS smartwatch, and read them offline with smooth gestures and rotary wheel scrolling.

## Features

**Wear OS Reader**
- **Native PDF Rendering**: Fast, crisp page rendering via Android's `PdfRenderer` with an `RGB_565` LRU bitmap cache and high-res zoom re-rendering.
- **Word Document Support**: Built-in streaming `.docx` XML parser (headings, bold, italic, underline, bullets, tables) + `.doc` text extraction.
- **Double-Tap & Pinch-to-Zoom**: Double-tap to zoom in/out (`2.2x`) or pinch-to-zoom (`1.0x`–`4.5x`) with smooth panning.
- **Watch Wheel / Crown Scrolling**: Smoothly scroll through PDF pages and Word documents using the rotating crown / watch wheel.
- **Always-Awake Reading Mode**: Keeps the screen awake and bright (`FLAG_KEEP_SCREEN_ON` + `keepScreenOn`) with no dimming and no clock overlay over the text.
- **Light & Dark Paper Modes**: Toggle between white paper and inverted dark mode for comfortable night reading.

**Android Phone Companion**
- Automatic Wear OS discovery over local Wi-Fi (NSD/mDNS) + manual IP:Port fallback.
- PIN-based pairing (`7493` default).
- Multi-file PDF & Word picker + Android Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) integration.
- Streaming HTTP upload with SHA-256 integrity verification and duplicate detection.
- Remote watch library management (view and delete documents on your watch).

## Compatibility

Designed for **Google Pixel Watch 3** (Wear OS 5+) and Android phones (Android 8.0+).

## License

MIT License
