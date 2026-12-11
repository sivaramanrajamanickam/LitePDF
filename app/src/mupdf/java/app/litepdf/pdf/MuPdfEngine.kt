package app.litepdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import java.io.File

/**
 * Optional MuPDF engine. MuPDF is licensed under the AGPL-3.0: distributing this flavor
 * means the whole app must be AGPL (or you need a commercial license from Artifex).
 * Text selection and outline are kept minimal here; the PDFium flavor is the reference build.
 */
class MuPdfEngine : PdfEngine {
    override val name = "MuPDF (AGPL)"

    override fun open(context: Context, uri: Uri, password: String?): PdfDoc {
        // MuPDF opens by path; /proc/self/fd gives a path for a content:// descriptor without copying.
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: throw BrokenFileException("Can't read this file.")
        try {
            val path = if (uri.scheme == "file") uri.path!! else "/proc/self/fd/${pfd.fd}"
            val doc = Document.openDocument(path)
            if (doc.needsPassword()) {
                if (password == null || !doc.authenticatePassword(password)) {
                    doc.destroy(); pfd.close()
                    throw PasswordRequiredException(password != null)
                }
            }
            return MuDoc(doc, pfd)
        } catch (e: PasswordRequiredException) {
            throw e
        } catch (e: Throwable) {
            runCatching { pfd.close() }
            throw BrokenFileException("This file is damaged or is not a PDF.", e)
        }
    }
}

private class MuDoc(private val doc: Document, private val pfd: android.os.ParcelFileDescriptor) : PdfDoc {
    override val pageCount: Int = doc.countPages()
    private val lock = Any()

    override fun pageSize(index: Int): SizeF = synchronized(lock) {
        val page = doc.loadPage(index)
        try {
            val b = page.bounds
            SizeF(b.x1 - b.x0, b.y1 - b.y0)
        } finally { page.destroy() }
    }

    override fun render(index: Int, bitmap: Bitmap, fullWidth: Int, fullHeight: Int, offsetX: Int, offsetY: Int) = synchronized(lock) {
        val page = doc.loadPage(index)
        try {
            val b = page.bounds
            val sx = fullWidth / (b.x1 - b.x0)
            val sy = fullHeight / (b.y1 - b.y0)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            val dev = AndroidDrawDevice(bitmap, offsetX, offsetY)
            val m = Matrix(sx, 0f, 0f, sy, -b.x0 * sx, -b.y0 * sy)
            page.run(dev, m, null)
            dev.close(); dev.destroy()
        } finally { page.destroy() }
    }

    override fun pageText(index: Int): String = ""
    override fun charRects(index: Int, start: Int, count: Int): List<RectF> = emptyList()
    override fun charIndexAt(index: Int, x: Float, y: Float): Int = -1
    override fun toc(): List<TocEntry> = emptyList()

    override fun close() {
        synchronized(lock) { runCatching { doc.destroy() } }
        runCatching { pfd.close() }
    }
}
