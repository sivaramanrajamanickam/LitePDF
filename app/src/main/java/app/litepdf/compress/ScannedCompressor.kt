package app.litepdf.compress

import android.graphics.Bitmap
import android.graphics.Color
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.Margins
import app.litepdf.pdf.Ocr
import app.litepdf.pdf.OcrResult
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Mode B "Scanned book": every page in the range is rendered at the target DPI and rebuilt as
 * JPEG (colour or gray) or 1-bit images. Pages are rendered in horizontal strips, so even a huge
 * 600 DPI scan never needs a full-page bitmap in memory. Optional OCR adds an invisible text layer.
 */
class ScannedCompressor(
    private val options: CompressOptions,
    private val lowMemory: Boolean,
    private val progress: suspend (done: Int, total: Int, message: String) -> Unit,
    private val onOcr: suspend (page: Int, result: OcrResult) -> Unit = { _, _ -> },
) {
    class Strip(val bytes: ByteArray, val bilevel: Boolean, val width: Int, val height: Int, val y: Int)
    class EncodedPage(val strips: List<Strip>, val widthPx: Int, val heightPx: Int, val widthPt: Float, val heightPt: Float) {
        val bytes: Long get() = strips.sumOf { it.bytes.size.toLong() }
    }

    private val stripHeight = if (lowMemory) 384 else 1024
    private val maxPagePixels = if (lowMemory) 10_000_000L else 24_000_000L

    /** Renders and encodes one page; blocking, call on the session's dispatcher. */
    fun encodePage(session: DocSession, page: Int): EncodedPage {
        val doc = session.doc
        val size = doc.pageSize(page)
        // Decide from a small preview how hard this page can be squeezed.
        val preview = session.renderBlocking(page, 220, Margins.NONE, 200_000)
        val stats = BitmapStats.stats(preview, 1)
        preview.recycle()
        val kind = stats.kind
        val plan = CompressionLogic.plan(kind, options)
        val bilevel = plan.bilevel && options.mode == Mode.SCANNED
        val threshold = CompressionLogic.otsuThreshold(stats.histogram)

        var wPx = (size.width / 72f * plan.dpi).roundToInt().coerceAtLeast(16)
        var hPx = (size.height / 72f * plan.dpi).roundToInt().coerceAtLeast(16)
        if (wPx.toLong() * hPx > maxPagePixels) {
            val f = sqrt(maxPagePixels.toDouble() / (wPx.toLong() * hPx))
            wPx = (wPx * f).roundToInt(); hPx = (hPx * f).roundToInt()
        }
        val strips = ArrayList<Strip>()
        var y = 0
        var strip: Bitmap? = null
        try {
            while (y < hPx) {
                val sh = minOf(stripHeight, hPx - y)
                if (strip == null || strip.height != sh) {
                    strip?.recycle()
                    strip = Bitmap.createBitmap(wPx, sh, Bitmap.Config.ARGB_8888)
                }
                strip!!.eraseColor(Color.WHITE)
                doc.render(page, strip, wPx, hPx, 0, y)
                strips += if (bilevel) {
                    val luma = BitmapStats.luma(strip)
                    val packed = CompressionLogic.packBits(luma, wPx, sh, threshold)
                    Strip(deflate(packed), true, wPx, sh, y)
                } else {
                    if (plan.gray && stats.colorfulFraction < 0.02f) BitmapStats.toGrayInPlace(strip)
                    val bos = ByteArrayOutputStream()
                    strip.compress(Bitmap.CompressFormat.JPEG, plan.quality, bos)
                    Strip(bos.toByteArray(), false, wPx, sh, y)
                }
                y += sh
            }
        } finally {
            strip?.recycle()
        }
        return EncodedPage(strips, wPx, hPx, size.width, size.height)
    }

    suspend fun run(session: DocSession, source: File, out: File, password: String?) {
        val pd = KeepTextCompressor.load(source, password)
        pd.use { d ->
            if (d.isEncrypted) d.setAllSecurityToBeRemoved(true)
            if (d.numberOfPages != session.pageCount) error("The two PDF readers disagree on the page count; this file may be damaged.")
            val pages = options.pageIndices(d.numberOfPages)
            val total = pages.count()
            val font = PDType1Font.HELVETICA
            val encodable = HashMap<Char, Boolean>()
            var done = 0
            for (i in pages) {
                currentCoroutineContext().ensureActive()
                progress(done, total + 1, "Rebuilding page ${i + 1} of ${session.pageCount}")
                val encoded = withContext(session.dispatcher) { encodePage(session, i) }
                val ocr = if (options.ocr) runOcr(session, i) else null

                val page = d.getPage(i)
                page.resources = PDResources()
                page.rotation = 0
                page.mediaBox = PDRectangle(encoded.widthPt, encoded.heightPt)
                page.setCropBox(null)
                for (k in listOf("BleedBox", "TrimBox", "ArtBox", "Thumb", "PieceInfo")) page.cosObject.removeItem(COSName.getPDFName(k))

                PDPageContentStream(d, page, PDPageContentStream.AppendMode.OVERWRITE, true, false).use { cs ->
                    val ptPerPx = encoded.heightPt / encoded.heightPx
                    for (s in encoded.strips) {
                        val img = if (s.bilevel) {
                            PDImageXObject(d, ByteArrayInputStream(s.bytes), COSName.FLATE_DECODE, s.width, s.height, 1, PDDeviceGray.INSTANCE)
                        } else JPEGFactory.createFromByteArray(d, s.bytes)
                        val yTop = encoded.heightPt - s.y * ptPerPx
                        val h = s.height * ptPerPx
                        // A hair of overlap avoids visible seams between strips in some viewers.
                        cs.drawImage(img, 0f, yTop - h - 0.25f, encoded.widthPt, h + 0.25f)
                    }
                    if (ocr != null && ocr.lines.isNotEmpty()) {
                        for (line in ocr.lines) {
                            val text = line.text.filter { c -> encodable.getOrPut(c) { runCatching { font.encode(c.toString()); true }.getOrDefault(false) } }
                            if (text.isBlank()) continue
                            val boxW = (line.box.right - line.box.left) * encoded.widthPt
                            val boxH = (line.box.bottom - line.box.top) * encoded.heightPt
                            if (boxW <= 1f || boxH <= 1f) continue
                            val fontSize = (boxH * 0.85f).coerceIn(2f, 200f)
                            val tw = font.getStringWidth(text) / 1000f * fontSize
                            if (tw <= 0f) continue
                            cs.beginText()
                            cs.setFont(font, fontSize)
                            cs.setRenderingMode(RenderingMode.NEITHER)
                            cs.setHorizontalScaling((boxW / tw * 100f).coerceIn(10f, 1000f))
                            cs.newLineAtOffset(line.box.left * encoded.widthPt, encoded.heightPt - line.box.bottom * encoded.heightPt + boxH * 0.15f)
                            cs.showText(text)
                            cs.endText()
                        }
                    }
                }
                done++
            }
            progress(total, total + 1, "Writing file…")
            d.save(out)
        }
    }

    private suspend fun runOcr(session: DocSession, page: Int): OcrResult? = runCatching {
        val w = if (lowMemory) 1200 else 1700
        val bmp = session.render(page, w, Margins.NONE, if (lowMemory) 2_500_000 else 5_000_000)
        val r = try { Ocr.recognize(bmp) } finally { bmp.recycle() }
        onOcr(page, r)
        r
    }.getOrNull()

    /** Compresses a few sample pages in memory to predict the output size. */
    suspend fun estimate(session: DocSession, fileSize: Long): Long {
        val pages = options.pageIndices(session.pageCount)
        val count = pages.count()
        val samples = listOf(pages.first, pages.first + count / 2, pages.last).distinct()
        val sizes = samples.map { p ->
            currentCoroutineContext().ensureActive()
            withContext(session.dispatcher) { encodePage(session, p).bytes }
        }
        return CompressionLogic.extrapolate(fileSize, session.pageCount, count, sizes)
    }

    companion object {
        fun deflate(data: ByteArray): ByteArray {
            val bos = ByteArrayOutputStream(data.size / 4 + 64)
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            try {
                DeflaterOutputStream(bos, deflater).use { it.write(data) }
            } finally {
                deflater.end()
            }
            return bos.toByteArray()
        }
    }
}
