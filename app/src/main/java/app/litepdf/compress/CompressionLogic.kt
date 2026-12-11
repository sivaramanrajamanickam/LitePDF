package app.litepdf.compress

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Pure compression maths: no Android types, so it is covered by JVM unit tests. */

enum class Preset(val label: String, val dpi: Int, val quality: Int) {
    HIGH("High quality", 170, 80),
    BALANCED("Balanced", 130, 70),
    SMALL("Small", 100, 55),
    CUSTOM("Custom", 130, 70);
}

enum class Mode { KEEP_TEXT, SCANNED }

data class CompressOptions(
    val mode: Mode = Mode.KEEP_TEXT,
    val dpi: Int = Preset.BALANCED.dpi,
    val quality: Int = Preset.BALANCED.quality,
    /** Per-page/per-image smart decisions (keep photos sharper, squeeze plain text harder). */
    val smart: Boolean = true,
    /** Mode B: allow grayscale for pages without colour. */
    val allowGray: Boolean = true,
    /** Mode B: allow 1-bit black & white for plain text pages. */
    val allowBw: Boolean = true,
    /** Mode B: add an invisible OCR text layer so the result stays searchable. */
    val ocr: Boolean = false,
    /** 1-based inclusive page range; null = whole document. */
    val range: IntRange? = null,
    /** Run qpdf linearize + object streams afterwards, when available. */
    val optimizeStructure: Boolean = false,
) {
    init {
        require(dpi in 36..600) { "DPI must be 36..600" }
        require(quality in 10..100) { "Quality must be 10..100" }
    }

    fun pageIndices(pageCount: Int): IntRange {
        val r = range ?: return 0 until pageCount
        val s = (r.first - 1).coerceIn(0, max(0, pageCount - 1))
        val e = (r.last - 1).coerceIn(s, max(0, pageCount - 1))
        return s..e
    }

    companion object {
        fun fromPreset(p: Preset, mode: Mode) = CompressOptions(mode = mode, dpi = p.dpi, quality = p.quality)
    }
}

/** What kind of content a page or image holds. Decides how hard it can be squeezed. */
enum class ContentKind { BLANK, BW_TEXT, GRAY_TEXT, GRAY_PHOTO, COLOR }

/** A plan for one page (Mode B) or one image (Mode A). */
data class EncodePlan(val dpi: Int, val quality: Int, val gray: Boolean, val bilevel: Boolean)

object CompressionLogic {

    /** Effective resolution of an image of [pixelsW]x[pixelsH] drawn on a page of [pageWIn]x[pageHIn] inches (assumes at most full page). */
    fun effectiveDpi(pixelsW: Int, pixelsH: Int, pageWIn: Float, pageHIn: Float): Float {
        if (pageWIn <= 0f || pageHIn <= 0f) return 72f
        return max(pixelsW / pageWIn, pixelsH / pageHIn)
    }

    /** Factor (0..1] to scale an image so it lands at [targetDpi]. Never upscales. */
    fun scaleFor(currentDpi: Float, targetDpi: Int): Float =
        if (currentDpi <= targetDpi) 1f else (targetDpi / currentDpi).coerceIn(0.01f, 1f)

    /**
     * Power-of-two-free integer subsampling to use while decoding, so a 600 DPI scan is never decoded at full size.
     * Picks the largest step that still leaves at least the target size, and also respects a pixel budget.
     */
    fun decodeSubsampling(width: Int, height: Int, scale: Float, maxDecodePixels: Long): Int {
        var sub = max(1, floor(1.0 / scale).toInt())
        while (width.toLong() / sub * (height.toLong() / sub) > maxDecodePixels) sub++
        return sub
    }

    /** Output size of a scaled image, at least 1x1. */
    fun scaledSize(width: Int, height: Int, scale: Float): Pair<Int, Int> =
        max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())

    /**
     * Classifies content from a luminance histogram (256 bins) and the share of strongly coloured pixels.
     * Plain text pages are bimodal: lots of near-white paper, some near-black ink, few mid-tones.
     */
    fun classify(histogram: IntArray, colorfulFraction: Float): ContentKind {
        val total = histogram.sum().toFloat()
        if (total <= 0f) return ContentKind.BLANK
        var dark = 0; var light = 0; var mid = 0
        for (i in 0 until 256) {
            when {
                i < 80 -> dark += histogram[i]
                i > 190 -> light += histogram[i]
                else -> mid += histogram[i]
            }
        }
        val darkF = dark / total; val midF = mid / total; val lightF = light / total
        if (darkF < 0.002f && midF < 0.01f) return ContentKind.BLANK
        if (colorfulFraction > 0.04f) return ContentKind.COLOR
        return when {
            midF < 0.06f && lightF > 0.6f -> ContentKind.BW_TEXT
            midF < 0.18f && lightF > 0.45f -> ContentKind.GRAY_TEXT
            else -> ContentKind.GRAY_PHOTO
        }
    }

    /** Per-page/per-image decision from the user's base settings. */
    fun plan(kind: ContentKind, o: CompressOptions): EncodePlan {
        if (!o.smart) return EncodePlan(o.dpi, o.quality, gray = false, bilevel = false)
        return when (kind) {
            ContentKind.BLANK -> EncodePlan(max(50, o.dpi / 2), max(20, o.quality - 25), gray = o.allowGray, bilevel = o.allowBw)
            // Text survives harder compression; 1-bit needs a bit more resolution to keep letters crisp.
            ContentKind.BW_TEXT -> if (o.mode == Mode.SCANNED && o.allowBw)
                EncodePlan(min(300, (o.dpi * 1.5f).roundToInt()), o.quality, gray = true, bilevel = true)
            else EncodePlan(o.dpi, max(25, o.quality - 15), gray = o.allowGray, bilevel = false)
            ContentKind.GRAY_TEXT -> EncodePlan(o.dpi, max(25, o.quality - 10), gray = o.allowGray, bilevel = false)
            // Photos and diagrams are kept sharper.
            ContentKind.GRAY_PHOTO -> EncodePlan(min(600, (o.dpi * 1.2f).roundToInt()), min(95, o.quality + 8), gray = o.allowGray, bilevel = false)
            ContentKind.COLOR -> EncodePlan(min(600, (o.dpi * 1.2f).roundToInt()), min(95, o.quality + 8), gray = false, bilevel = false)
        }
    }

    /** Rough JPEG bits per pixel at a quality setting (calibrated on scanned book pages). */
    fun jpegBitsPerPixel(quality: Int, gray: Boolean): Double {
        val q = quality.coerceIn(10, 100)
        val color = 0.35 + 0.025 * q + if (q > 85) (q - 85) * 0.12 else 0.0
        return if (gray) color * 0.62 else color
    }

    /** Otsu's threshold for a 256-bin histogram (used for 1-bit pages). */
    fun otsuThreshold(histogram: IntArray): Int {
        val total = histogram.sum().toDouble()
        if (total == 0.0) return 128
        var sum = 0.0
        for (i in 0 until 256) sum += i * histogram[i].toDouble()
        var sumB = 0.0; var wB = 0.0; var best = 0.0; var threshold = 128
        for (t in 0 until 256) {
            wB += histogram[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * histogram[t].toDouble()
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; threshold = t }
        }
        // Lean a little towards paper so faint strokes survive.
        return (threshold + 8).coerceIn(60, 220)
    }

    /** Packs luminance into 1-bit rows (MSB first, 1 = white), as PDF DeviceGray 1 bpc expects. */
    fun packBits(luma: IntArray, width: Int, height: Int, threshold: Int): ByteArray {
        val rowBytes = (width + 7) / 8
        val out = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            val base = y * width
            val ob = y * rowBytes
            for (x in 0 until width) {
                if (luma[base + x] >= threshold) {
                    val idx = ob + (x shr 3)
                    out[idx] = (out[idx].toInt() or (0x80 ushr (x and 7))).toByte()
                }
            }
        }
        return out
    }

    /** Sharpness: variance of the 4-neighbour Laplacian over a grayscale image. */
    fun laplacianVariance(luma: IntArray, width: Int, height: Int): Double {
        if (width < 3 || height < 3) return 0.0
        var sum = 0.0; var sumSq = 0.0; var n = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val i = row + x
                val l = 4 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - width] - luma[i + width]
                sum += l; sumSq += l.toDouble() * l; n++
            }
        }
        val mean = sum / n
        return sumSq / n - mean * mean
    }

    enum class QualityVerdict { GOOD, SOFTER, TOO_BLURRY }

    /** Compares sharpness after/before. Pages without much detail (blank-ish) are not judged. */
    fun judge(before: Double, after: Double): QualityVerdict {
        if (before < 20.0) return QualityVerdict.GOOD
        val ratio = after / before
        return when {
            ratio >= 0.6 -> QualityVerdict.GOOD
            ratio >= 0.35 -> QualityVerdict.SOFTER
            else -> QualityVerdict.TOO_BLURRY
        }
    }

    // ---------- Size estimation ----------

    data class ImageStat(val encodedBytes: Long, val width: Int, val height: Int, val pageWIn: Float, val pageHIn: Float, val gray: Boolean)

    /**
     * Mode A estimate: non-image bytes stay, each image is predicted from its pixel count after downscaling.
     * An image is never predicted to grow (we keep the original when re-encoding doesn't help).
     */
    fun estimateKeepText(fileSize: Long, images: List<ImageStat>, o: CompressOptions): Long {
        val imageBytes = images.sumOf { it.encodedBytes }
        var predicted = 0L
        for (im in images) {
            val dpi = effectiveDpi(im.width, im.height, im.pageWIn, im.pageHIn)
            val s = scaleFor(dpi, o.dpi)
            val px = (im.width * s).toDouble() * (im.height * s)
            val bytes = (px * jpegBitsPerPixel(o.quality, im.gray) / 8.0).roundToLong()
            predicted += min(im.encodedBytes, bytes)
        }
        val other = max(0L, fileSize - imageBytes)
        // Rewriting with compressed streams usually trims ~3% of structure as well.
        return (other * 0.97).roundToLong() + predicted
    }

    /** Mode B estimate from a few compressed sample pages, extrapolated to the chosen range. */
    fun extrapolate(fileSize: Long, pageCount: Int, rangePages: Int, sampleBytes: List<Long>): Long {
        if (sampleBytes.isEmpty() || pageCount <= 0) return fileSize
        val avg = sampleBytes.average()
        val untouched = fileSize.toDouble() * (pageCount - rangePages).coerceAtLeast(0) / pageCount
        val overhead = 2_000.0 + 400.0 * rangePages
        return (avg * rangePages + untouched + overhead).roundToLong()
    }

    // ---------- Page ranges ----------

    /**
     * Parses "40-120", "5", "1-3, 8, 10-12" (1-based) into sorted, merged ranges within 1..pageCount.
     * Returns null when the text is not a valid range.
     */
    fun parseRanges(text: String, pageCount: Int): List<IntRange>? {
        val parts = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val ranges = ArrayList<IntRange>()
        for (p in parts) {
            val m = Regex("^(\\d+)\\s*(?:[-–to]+\\s*(\\d+))?$").find(p) ?: return null
            val a = m.groupValues[1].toIntOrNull() ?: return null
            val b = m.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: a
            val lo = min(a, b); val hi = max(a, b)
            if (lo < 1 || lo > pageCount) return null
            ranges += lo..min(hi, pageCount)
        }
        ranges.sortBy { it.first }
        val merged = ArrayList<IntRange>()
        for (r in ranges) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.size - 1] = last.first..max(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** Pages per part when splitting every [n] pages. */
    fun splitEvery(pageCount: Int, n: Int): List<IntRange> {
        require(n > 0)
        return (1..pageCount step n).map { it..min(pageCount, it + n - 1) }
    }

    fun humanBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "${kb.roundToInt()} KB"
        val mb = kb / 1024.0
        return if (mb < 10) "%.1f MB".format(java.util.Locale.ROOT, mb) else "${mb.roundToInt()} MB"
    }

    fun savedPercent(before: Long, after: Long): Int =
        if (before <= 0) 0 else ceil((before - after) * 100.0 / before).toInt().coerceIn(-999, 100)
}
