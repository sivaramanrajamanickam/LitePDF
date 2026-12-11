# Testing checklist for low-end phones

The lag problem is worst on 2–3 GB RAM phones (for example an Oppo A71k on Android 13) with 1000-page scans. Run through this list on such a phone with a release-like build.

## Test files to prepare

- [ ] `samples/sample.pdf` (3 pages, outline, image) for quick smoke tests
- [ ] A 300–500 page text textbook (selectable text, outline)
- [ ] A 1000+ page scanned book, 300–600 DPI images (no text layer)
- [ ] A PDF with heavy vector diagrams (maps, CAD drawings)
- [ ] A password-protected PDF (user password) and an owner-password-only PDF
- [ ] A damaged PDF (truncate a file with a hex editor or `head -c 200000 good.pdf > broken.pdf`)
- [ ] A non-PDF renamed to `.pdf`
- [ ] An EPUB (EPUB 2 and EPUB 3 if possible)
- [ ] A PDF on the SD card and one in Google Drive

## Viewer

- [ ] Cold start to first page of the 1000-page scan: under ~2 s; a placeholder appears immediately
- [ ] Fling from page 1 to page 1000 with the scrollbar: no freeze, page number bubble follows
- [ ] Scroll continuously for 2 minutes: no crash, memory stays flat (Android Studio profiler or `adb shell dumpsys meminfo app.litepdf`)
- [ ] Late pages (900+) render, not stuck on placeholders
- [ ] Reopen the same book: thumbnails show instantly, last page restored
- [ ] Pinch-zoom to 3–5×, pan, then wait: page sharpens; double-tap toggles zoom
- [ ] Rotate the phone: no crash, position kept
- [ ] Dark theme with "Dark pages" on: pages inverted, readable
- [ ] Low-memory mode On vs Off: both smooth; On uses visibly less memory
- [ ] Password PDF asks for the password; wrong password shows an error; owner-only PDF opens directly
- [ ] Damaged and fake PDFs show a friendly message, no crash
- [ ] Open via file manager "Open with", via Share from another app, and from Google Drive

## Reading features

- [ ] Search a word in the textbook: results stream in with a progress bar, list jumps to pages, matches highlighted
- [ ] Search in the scan returns nothing until "Recognize text" has run, then works
- [ ] Contents (outline) jumps correctly; bookmarks add/remove/jump
- [ ] Trim margins: auto document, auto per page, manual sliders, cancel restores
- [ ] Long-press a word, drag to extend, highlight/underline/note; reopen book: still there
- [ ] Export notes to Markdown
- [ ] Reading mode on a text PDF and a scanned PDF (OCR spinner then text); font, size, spacing changes
- [ ] Read aloud: play, pause, resume, stop, speed; sentence highlight follows; continues to next page
- [ ] Define and Translate open another app (and explain when none is installed)

## Compressor

- [ ] Mode A on the textbook (Balanced): text still selectable, size smaller, quality check passes
- [ ] Mode B on the scan (Balanced, B&W on): big size reduction; quality check result and side-by-side preview make sense
- [ ] Mode B with OCR: output is searchable in LitePDF and in another viewer
- [ ] Page range 40–120: only those pages change
- [ ] Estimate is within roughly ±30% of the real result
- [ ] Batch of 3 files: runs one after another; cancel one, the others continue
- [ ] Turn the screen off during a 1000-page job: it keeps going (notification shows progress) and finishes
- [ ] Result opens from the job card; file is in Downloads/LitePDF; original untouched
- [ ] An already optimized PDF reports "already well optimized" and saves nothing
- [ ] Speed test original vs compressed shows the difference

## Library and tools

- [ ] Recent list, library search, folders, tags, remove from library
- [ ] Split by ranges, separate files, every N pages; merge 3 files in a custom order
- [ ] Backup, clear app data, restore: progress, bookmarks and notes come back
- [ ] EPUB opens in reading mode with chapters, search, bookmarks, TTS

## Stability

- [ ] Force a crash (e.g. kill during a render) and reopen: crash report screen appears with copy/share
- [ ] Leave the app in the background for an hour with a book open, return: no crash
- [ ] Storage almost full: compression fails with a message, no partial files left in Downloads
