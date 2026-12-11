package app.litepdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPasswordException
import io.legere.pdfiumandroid.PdfiumCore

/** PDFium engine (BSD/Apache licensed) via io.legere:pdfiumandroid. */
class PdfiumEngine(context: Context) : PdfEngine {
    override val name = "PDFium"
    private val core by lazy { PdfiumCore(context.applicationContext) }

    override fun open(context: Context, uri: Uri, password: String?): PdfDoc {
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            throw BrokenFileException("LitePDF can't read this file. It may have been moved or deleted.", e)
        } ?: throw BrokenFileException("LitePDF can't read this file.")
        try {
            val doc = core.newDocument(pfd, password)
            val count = doc.getPageCount()
            if (count <= 0) {
                doc.close()
                throw BrokenFileException("This PDF has no pages, or it is damaged.")
            }
            return PdfiumDoc(doc, count)
        } catch (e: PdfPasswordException) {
            runCatching { pfd.close() }
            throw PasswordRequiredException(wrongPassword = password != null)
        } catch (e: BrokenFileException) {
            runCatching { pfd.close() }
            throw e
        } catch (e: OutOfMemoryError) {
            runCatching { pfd.close() }
            throw BrokenFileException("Not enough memory to open this file. Close other apps and try again.", e)
        } catch (e: Throwable) {
            runCatching { pfd.close() }
            val msg = e.message.orEmpty()
            if (msg.contains("password", true)) throw PasswordRequiredException(password != null)
            throw BrokenFileException("This file is damaged or is not a PDF.", e)
        }
    }
}

private class PdfiumDoc(private val doc: PdfDocument, override val pageCount: Int) : PdfDoc {
    private val sizes = arrayOfNulls<SizeF>(pageCount)

    override fun pageSize(index: Int): SizeF {
        sizes[index]?.let { return it }
        val s = doc.openPage(index).use { p ->
            SizeF(p.getPageWidthPoint().toFloat().coerceAtLeast(1f), p.getPageHeightPoint().toFloat().coerceAtLeast(1f))
        }
        sizes[index] = s
        return s
    }

    override fun render(index: Int, bitmap: Bitmap, fullWidth: Int, fullHeight: Int, offsetX: Int, offsetY: Int) {
        doc.openPage(index).use { p ->
            p.renderPageBitmap(
                bitmap, -offsetX, -offsetY, fullWidth, fullHeight,
                renderAnnot = true, textMask = false,
                canvasColor = 0xFFFFFFFF.toInt(), pageBackgroundColor = 0xFFFFFFFF.toInt(),
            )
        }
    }

    override fun pageText(index: Int): String = runCatching {
        doc.openPage(index).use { p ->
            p.openTextPage().use { t ->
                val n = t.textPageCountChars()
                if (n <= 0) "" else t.textPageGetText(0, n).orEmpty()
            }
        }
    }.getOrDefault("")

    override fun charRects(index: Int, start: Int, count: Int): List<RectF> = runCatching {
        doc.openPage(index).use { p ->
            p.openTextPage().use { t ->
                val n = t.textPageCountRects(start, count)
                (0 until n.coerceAtLeast(0)).mapNotNull { i ->
                    t.textPageGetRect(i)?.let { r ->
                        val d: Rect = p.mapRectToDevice(0, 0, SCALE, SCALE, 0, r)
                        RectF(
                            minOf(d.left, d.right) / SCALE.toFloat(), minOf(d.top, d.bottom) / SCALE.toFloat(),
                            maxOf(d.left, d.right) / SCALE.toFloat(), maxOf(d.top, d.bottom) / SCALE.toFloat(),
                        )
                    }
                }
            }
        }
    }.getOrDefault(emptyList())

    override fun charIndexAt(index: Int, x: Float, y: Float): Int = runCatching {
        doc.openPage(index).use { p ->
            val pt = p.mapDeviceCoordsToPage(0, 0, SCALE, SCALE, 0, (x * SCALE).toInt(), (y * SCALE).toInt())
            p.openTextPage().use { t -> t.textPageGetCharIndexAtPos(pt.x.toDouble(), pt.y.toDouble(), 12.0, 12.0) }
        }
    }.getOrDefault(-1)

    override fun toc(): List<TocEntry> = runCatching {
        val out = ArrayList<TocEntry>()
        fun walk(list: List<PdfDocument.Bookmark>, depth: Int) {
            for (b in list) {
                out += TocEntry(b.title?.trim().orEmpty().ifEmpty { "Untitled" }, b.pageIdx.toInt().coerceIn(0, pageCount - 1), depth)
                if (depth < 6) walk(b.children, depth + 1)
            }
        }
        walk(doc.getTableOfContents(), 0)
        out
    }.getOrDefault(emptyList())

    override fun close() { runCatching { doc.close() } }

    companion object { const val SCALE = 10000 }
}
