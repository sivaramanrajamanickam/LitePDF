# LitePDF

Open very heavy PDFs (textbooks, scanned books of 300–1000+ pages) smoothly on a phone, read them comfortably, and compress them to a phone-friendly size. Fully offline.

## What it does

**Fast viewer**
- Opens from the file picker (internal storage, SD card, Google Drive through the Storage Access Framework), "Open with", and "Share to LitePDF".
- Renders only what is on screen plus 1–2 neighbours, at screen resolution, on a dedicated background thread per document. Pages that scroll away are dropped from composition and their bitmaps are left in an LRU cache sized to 1/8 of the heap (1/16 in low-memory mode).
- Disk cache of page thumbnails, so a book you reopen shows every page instantly while the sharp version is drawn.
- Prefetches in the scroll direction, pinch-zoom, double-tap zoom (re-renders sharper after the gesture), draggable scrollbar with page bubble, go to page, dark mode with inverted pages, remembered last page.
- 1000+ page files: page sizes are read in small background batches; the document is never loaded into memory as a whole.
- Password-protected, damaged and huge files show a clear message instead of crashing; out-of-memory during a render retries smaller and then shows a placeholder.

**Reading**
- Search with highlighted matches and a results list (uses OCR text for scanned books, after "Recognize text").
- Table of contents from the PDF outline, plus your own bookmarks.
- Trim margins: auto for the whole document, auto page by page, or manual sliders.
- Long-press text to select (drag to extend), then highlight, underline, add a note, copy, define, translate or share. Notes live in LitePDF's database; the PDF is never modified. Export notes as Markdown.
- Reading mode (reflow): page text rebuilt into paragraphs with adjustable font, size and line spacing. Scanned pages are OCR'd on the fly.
- Text-to-speech in reading mode with play/pause, speed, voice choice and sentence highlighting that follows along.
- Define / Translate hand the words to installed apps (dictionary apps, Google Translate with offline languages) because LitePDF has no internet access.

**Smart compressor**
- Mode A "Keep text": downscales embedded images to the target DPI (default 130), re-encodes as JPEG (default quality 70), merges duplicate images, Flate-compresses uncompressed streams, drops embedded thumbnails and unused objects. Text stays selectable.
- Mode B "Scanned book": renders each page at the target DPI in horizontal strips (never a full 600 DPI bitmap in memory) and rebuilds it as colour JPEG, gray JPEG or 1-bit black & white. Optional ML Kit OCR adds an invisible text layer, and the recognized text also powers search and reading mode.
- Per-page smart decisions from a quick histogram: photos/diagrams are kept sharper, plain text is squeezed harder (1-bit in Mode B).
- Presets: High quality (170 DPI / q80), Balanced (130 / q70), Small (100 / q55), or custom sliders. Page range (e.g. 40–120). Batch of several files. Share sheet.
- Estimate before running, progress bar with cancel, before/after summary.
- Quality check: sharpness of three sample pages before vs after (Laplacian variance) with a warning when it looks blurry, and a side-by-side preview crop.
- Runs as a WorkManager job in a foreground service, one job at a time, so big books survive screen-off.
- Saves as `<name>_lite.pdf` in Downloads/LitePDF and offers to open it. Originals are never overwritten. If the result isn't smaller, nothing is saved.
- Optional "Optimize structure" with qpdf over JNI (see below).

**Also**: speed test (open and render time, original vs compressed), library with recent files, folders, tags, name search and progress bars, split/extract pages, merge, EPUB reading in reading mode, backup/restore of progress, bookmarks and notes, crash report screen.

## Build

Requirements: Android Studio (Ladybug or newer) or JDK 17 + Android SDK 36.

```bash
./gradlew assemblePdfiumDebug          # the normal app (PDFium engine)
./gradlew testPdfiumDebugUnitTest      # unit tests (compression maths, crop, reflow, sample PDF)
```

The APK lands in `app/build/outputs/apk/pdfium/debug/`. GitHub Actions builds it on every push (artifact `litepdf-debug-apk`).

Build flavors (dimension `engine`):

| Flavor | Engine | License impact |
| --- | --- | --- |
| `pdfium` (default) | PDFium via `io.legere:pdfiumandroid` | Permissive (BSD/Apache). Ship this one. |
| `mupdf` | MuPDF via `com.artifex.mupdf:fitz` | **AGPL-3.0.** Distributing this flavor means the whole app must be released under the AGPL, or you need a commercial license from Artifex. Text selection and outline are not wired up in this flavor. |

`./gradlew assembleMupdfDebug` builds the MuPDF flavor (it is only built in CI when the workflow is run manually, and it is not part of the regular test pass).

## Library choices and licenses

| Library | Used for | License |
| --- | --- | --- |
| PDFium (`io.legere:pdfiumandroid` 1.0.35) | Rendering, text, outline | BSD-3-Clause / Apache-2.0 |
| PdfBox-Android (`com.tom-roush:pdfbox-android` 2.0.27.0) | Compression rewrite, split, merge, OCR text layer | Apache-2.0 |
| Google ML Kit Text Recognition (bundled Latin model) | On-device OCR | ML Kit Terms of Service (free, closed-source model) |
| jsoup | EPUB parsing | MIT |
| AndroidX, Compose, Room, WorkManager, DataStore | App | Apache-2.0 |
| qpdf (optional) | Linearize + object streams | Apache-2.0 |
| MuPDF (optional flavor) | Alternative engine | AGPL-3.0 |

## qpdf "Optimize structure"

The Kotlin side (`compress/Qpdf.kt`) and the JNI bridge (`app/src/main/cpp/`) are included, but the native library is **not built by default**, because qpdf and its libjpeg dependency must first be cross-compiled for each Android ABI. When the library is missing, the switch is disabled with an explanation and compression works normally. To enable it, follow [docs/QPDF.md](docs/QPDF.md) and build with `-Plitepdf.qpdf=true`.

## Known limitations

- PdfBox 2 cannot subset fonts that are already embedded, so Mode A saves nothing on font-heavy PDFs. It also writes a classic cross-reference table, so a PDF that already used compressed object streams can come out larger; LitePDF then keeps nothing and tells you. qpdf (optional) fixes this.
- Mode A can't recompress JBIG2/CCITT black & white images (already efficient) or JPEG 2000 images that PdfBox can't decode; they are kept unchanged.
- Mode B turns pages into images: vector text becomes pixels (add OCR to keep it searchable). Links keep working, but form fields and page labels may not survive.
- "Gray" pages in Mode B are desaturated JPEGs (Android can't write single-channel JPEG), so they are a little larger than true grayscale.
- OCR uses the bundled Latin-script model (English, Malay, Indonesian, most European languages). Other scripts need extra ML Kit models.
- Reading mode rebuilds paragraphs heuristically; multi-column layouts and tables may read out of order.
- EPUB support is text-only (no images, CSS or fixed layouts) and is read in reading mode.
- Highlights are attached to text that PDFium can find; on scanned pages without OCR, selection works per recognized line.
- Define/Translate need a dictionary or translator app on the phone.
- The MuPDF flavor is minimal and not tested in CI by default.

## Docs

- [Privacy policy](docs/PRIVACY.md)
- [Low-end phone testing checklist](docs/TESTING.md)
- [Building qpdf for the optional optimize step](docs/QPDF.md)
