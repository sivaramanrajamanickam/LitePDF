package app.litepdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import java.io.Closeable

/** Thrown when a document needs a password (or the given one was wrong). */
class PasswordRequiredException(val wrongPassword: Boolean) : Exception("Password required")

/** Thrown when the file is not a readable PDF. */
class BrokenFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class TocEntry(val title: String, val page: Int, val depth: Int)

/**
 * The rendering engine. PDFium is the default (pdfium flavor); MuPDF is an optional AGPL flavor.
 * Implementations must be safe to call from any thread; callers still serialize heavy work.
 */
interface PdfEngine {
    val name: String
    /** @throws PasswordRequiredException, BrokenFileException */
    fun open(context: Context, uri: Uri, password: String? = null): PdfDoc
}

interface PdfDoc : Closeable {
    val pageCount: Int

    /** Page size in PDF points (1/72 inch), as displayed (rotation applied). */
    fun pageSize(index: Int): SizeF

    /**
     * Renders page [index] scaled to [fullWidth] x [fullHeight] pixels, shifted by ([offsetX], [offsetY]),
     * into [bitmap]. Only the bitmap's own pixels are produced, so a small bitmap with an offset renders one tile.
     */
    fun render(index: Int, bitmap: Bitmap, fullWidth: Int, fullHeight: Int, offsetX: Int = 0, offsetY: Int = 0)

    /** Plain text of a page ("" for scanned pages). Indices line up with [charRects]/[charIndexAt]. */
    fun pageText(index: Int): String

    /** Rectangles covering characters [start, start+count), normalized to 0..1 with the origin top-left. */
    fun charRects(index: Int, start: Int, count: Int): List<RectF>

    /** Index of the character at normalized point (x, y), or -1. */
    fun charIndexAt(index: Int, x: Float, y: Float): Int

    fun toc(): List<TocEntry>
}

data class SizeF(val width: Float, val height: Float) {
    val aspect: Float get() = if (width <= 0f) 1.414f else height / width
}
