package app.litepdf.compress

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap

/**
 * Mode A "Keep text": downscales embedded images to the target DPI, re-encodes them as JPEG,
 * de-duplicates identical images, compresses uncompressed streams, drops embedded page thumbnails,
 * and lets PdfBox drop unreachable objects on save. Text, links and outline stay untouched.
 */
class KeepTextCompressor(
    private val options: CompressOptions,
    private val lowMemory: Boolean,
    private val progress: suspend (done: Int, total: Int, message: String) -> Unit,
) {
    class Report(val imagesSeen: Int, val imagesRecompressed: Int, val duplicatesMerged: Int, val streamsCompressed: Int)

    private val maxDecodePixels: Long = if (lowMemory) 6_000_000 else 14_000_000
    private val handled = IdentityHashMap<COSStream, PDImageXObject>()
    private val byHash = HashMap<String, PDImageXObject>()
    private val visitedForms = IdentityHashMap<COSStream, Boolean>()
    private var seen = 0; private var recompressed = 0; private var dupes = 0

    suspend fun run(source: File, out: File, password: String?): Report {
        val doc = load(source, password)
        doc.use { d ->
            if (d.isEncrypted) d.setAllSecurityToBeRemoved(true)
            val pages = options.pageIndices(d.numberOfPages)
            val total = pages.count()
            var done = 0
            for (i in pages) {
                currentCoroutineContext().ensureActive()
                val page = d.getPage(i)
                val box = page.mediaBox
                val wIn = box.width / 72f; val hIn = box.height / 72f
                page.cosObject.removeItem(COSName.getPDFName("Thumb"))
                page.resources?.let { processResources(d, it, wIn, hIn, 0) }
                done++
                progress(done, total + 1, "Optimizing images: page ${i + 1}")
            }
            progress(total, total + 1, "Compressing structure…")
            val streams = compressRawStreams(d)
            progress(total, total + 1, "Writing file…")
            d.save(out)
            return Report(seen, recompressed, dupes, streams)
        }
    }

    private suspend fun processResources(doc: PDDocument, res: PDResources, wIn: Float, hIn: Float, depth: Int) {
        if (depth > 8) return
        val names = runCatching { res.xObjectNames.toList() }.getOrDefault(emptyList())
        for (name in names) {
            currentCoroutineContext().ensureActive()
            val xo = runCatching { res.getXObject(name) }.getOrNull() ?: continue
            when (xo) {
                is PDFormXObject -> {
                    val cos = xo.cosObject
                    if (visitedForms.put(cos, true) == null) xo.resources?.let { processResources(doc, it, wIn, hIn, depth + 1) }
                }
                is PDImageXObject -> {
                    val replacement = processImage(doc, xo, wIn, hIn)
                    if (replacement !== xo) res.put(name, replacement)
                }
            }
        }
    }

    private fun processImage(doc: PDDocument, img: PDImageXObject, wIn: Float, hIn: Float): PDImageXObject {
        val cos = img.cosObject
        handled[cos]?.let { return it }
        seen++
        // Identical image bytes stored as separate objects: keep one.
        val hash = runCatching { hashOf(cos) }.getOrNull()
        if (hash != null) {
            byHash[hash]?.let { dupes++; handled[cos] = it; return it }
        }
        val result = runCatching { recompress(doc, img, wIn, hIn) }.getOrNull() ?: img
        handled[cos] = result
        if (hash != null) byHash[hash] = result
        return result
    }

    private fun recompress(doc: PDDocument, img: PDImageXObject, wIn: Float, hIn: Float): PDImageXObject {
        val w = img.width; val h = img.height
        if (w * h < 96 * 96) return img
        if (img.isStencil || img.bitsPerComponent == 1) return img
        val filters = img.cosObject.filters?.toString().orEmpty()
        if ("JBIG2" in filters || "CCITT" in filters) return img // already efficient black & white
        if (img.colorKeyMask != null) return img
        val oldBytes = img.cosObject.length

        val dpi = CompressionLogic.effectiveDpi(w, h, wIn, hIn)
        val scale = CompressionLogic.scaleFor(dpi, options.dpi)
        val alreadyJpeg = "DCT" in filters
        // A JPEG that is already near the target size gains little from another lossy pass.
        if (alreadyJpeg && scale > 0.9f && oldBytes < w.toLong() * h * CompressionLogic.jpegBitsPerPixel(options.quality, false) / 8 * 1.3) return img

        val sub = CompressionLogic.decodeSubsampling(w, h, scale, maxDecodePixels)
        val decoded: Bitmap = try { img.getImage(null, sub) } catch (e: OutOfMemoryError) { System.gc(); return img } ?: return img
        val (tw, th) = CompressionLogic.scaledSize(w, h, scale)
        val scaled = try {
            if (decoded.width == tw && decoded.height == th) decoded
            else Bitmap.createScaledBitmap(decoded, tw.coerceAtMost(decoded.width), th.coerceAtMost(decoded.height), true)
        } catch (e: OutOfMemoryError) { decoded.recycle(); System.gc(); return img }
        if (scaled !== decoded) decoded.recycle()

        try {
            val stats = BitmapStats.stats(scaled, 3)
            val plan = CompressionLogic.plan(stats.kind, options)
            val grayish = stats.colorfulFraction < 0.01f
            val working = if (plan.gray && grayish && !scaled.isMutable) scaled.copy(Bitmap.Config.ARGB_8888, true).also { scaled.recycle() } else scaled
            if (plan.gray && grayish) BitmapStats.toGrayInPlace(working)
            val bos = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, plan.quality, bos)
            working.recycle()
            val bytes = bos.toByteArray()
            if (bytes.size >= oldBytes * 0.9) return img // not worth it: keep the original image
            val replacement = JPEGFactory.createFromByteArray(doc, bytes)
            // Keep transparency: re-attach the original soft mask.
            img.cosObject.getDictionaryObject(COSName.SMASK)?.let { replacement.cosObject.setItem(COSName.SMASK, it) }
            img.cosObject.getDictionaryObject(COSName.INTERPOLATE)?.let { replacement.cosObject.setItem(COSName.INTERPOLATE, it) }
            recompressed++
            return replacement
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
    }

    private fun hashOf(cos: COSStream): String {
        val md = MessageDigest.getInstance("MD5")
        cos.createRawInputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        md.update("${cos.getInt(COSName.WIDTH)}x${cos.getInt(COSName.HEIGHT)}".toByteArray())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Flate-compresses streams that were stored without any filter (common in badly made PDFs). */
    private suspend fun compressRawStreams(doc: PDDocument): Int {
        var count = 0
        val objects = runCatching { doc.document.objects.toList() }.getOrDefault(emptyList())
        for (o in objects) {
            currentCoroutineContext().ensureActive()
            val s = o.`object` as? COSStream ?: continue
            if (s.filters != null) continue
            val len = s.length
            if (len < 2048 || len > 32L * 1024 * 1024) continue
            if (s.getCOSName(COSName.SUBTYPE) == COSName.IMAGE) continue
            if (s.getCOSName(COSName.TYPE) == COSName.XREF || s.getCOSName(COSName.TYPE) == COSName.METADATA) continue
            runCatching {
                val data = s.createInputStream().use { it.readBytes() }
                s.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
                count++
            }
        }
        return count
    }

    companion object {
        fun load(source: File, password: String?): PDDocument = try {
            PDDocument.load(source, password ?: "", MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            throw app.litepdf.pdf.PasswordRequiredException(password != null)
        }

        /** Size estimate without changing anything. */
        fun estimate(source: File, password: String?, options: CompressOptions): Long {
            load(source, password).use { d ->
                val pages = options.pageIndices(d.numberOfPages)
                val seen = IdentityHashMap<COSStream, Boolean>()
                val stats = ArrayList<CompressionLogic.ImageStat>()
                fun walk(res: PDResources, wIn: Float, hIn: Float, depth: Int) {
                    if (depth > 8) return
                    for (n in runCatching { res.xObjectNames.toList() }.getOrDefault(emptyList())) {
                        val xo = runCatching { res.getXObject(n) }.getOrNull() ?: continue
                        if (seen.put(xo.cosObject, true) != null) continue
                        when (xo) {
                            is PDFormXObject -> xo.resources?.let { walk(it, wIn, hIn, depth + 1) }
                            is PDImageXObject -> if (!xo.isStencil && xo.bitsPerComponent > 1) {
                                val gray = runCatching { xo.colorSpace.numberOfComponents == 1 }.getOrDefault(false)
                                stats += CompressionLogic.ImageStat(xo.cosObject.length, xo.width, xo.height, wIn, hIn, gray)
                            }
                        }
                    }
                }
                for (i in pages) {
                    val p = d.getPage(i)
                    p.resources?.let { walk(it, p.mediaBox.width / 72f, p.mediaBox.height / 72f, 0) }
                }
                return CompressionLogic.estimateKeepText(source.length(), stats, options)
            }
        }
    }
}
