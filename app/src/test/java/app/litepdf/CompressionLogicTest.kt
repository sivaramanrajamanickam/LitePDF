package app.litepdf

import app.litepdf.compress.CompressOptions
import app.litepdf.compress.CompressionLogic
import app.litepdf.compress.ContentKind
import app.litepdf.compress.Mode
import app.litepdf.compress.Preset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionLogicTest {

    @Test fun presetsMatchSpec() {
        assertEquals(170, Preset.HIGH.dpi); assertEquals(80, Preset.HIGH.quality)
        assertEquals(130, Preset.BALANCED.dpi); assertEquals(70, Preset.BALANCED.quality)
        assertEquals(100, Preset.SMALL.dpi); assertEquals(55, Preset.SMALL.quality)
        val o = CompressOptions.fromPreset(Preset.SMALL, Mode.SCANNED)
        assertEquals(100, o.dpi); assertEquals(55, o.quality); assertEquals(Mode.SCANNED, o.mode)
    }

    @Test fun effectiveDpiOfFullPageScan() {
        // A4 at 600 DPI is 4960 x 7016 pixels on an 8.27 x 11.69 inch page.
        val dpi = CompressionLogic.effectiveDpi(4960, 7016, 8.27f, 11.69f)
        assertEquals(600f, dpi, 2f)
    }

    @Test fun scaleNeverUpscales() {
        assertEquals(1f, CompressionLogic.scaleFor(100f, 130), 0f)
        assertEquals(130f / 600f, CompressionLogic.scaleFor(600f, 130), 1e-4f)
    }

    @Test fun subsamplingKeepsDecodeSmall() {
        // 600 -> 130 DPI: scale 0.2167, so decode every 4th pixel (still >= target size).
        val sub = CompressionLogic.decodeSubsampling(4960, 7016, 130f / 600f, 14_000_000)
        assertEquals(4, sub)
        // Pixel budget forces more subsampling even without downscaling.
        val forced = CompressionLogic.decodeSubsampling(10000, 10000, 1f, 6_000_000)
        assertTrue(10000L / forced * (10000L / forced) <= 6_000_000)
    }

    @Test fun classifyTextPhotoAndBlank() {
        val text = IntArray(256).also { it[255] = 9000; it[10] = 900; it[128] = 100 }
        assertEquals(ContentKind.BW_TEXT, CompressionLogic.classify(text, 0f))
        val photo = IntArray(256) { 40 }
        assertEquals(ContentKind.GRAY_PHOTO, CompressionLogic.classify(photo, 0f))
        assertEquals(ContentKind.COLOR, CompressionLogic.classify(photo, 0.3f))
        val blank = IntArray(256).also { it[250] = 10000 }
        assertEquals(ContentKind.BLANK, CompressionLogic.classify(blank, 0f))
    }

    @Test fun smartPlanKeepsPhotosSharperAndTextSmaller() {
        val o = CompressOptions(mode = Mode.SCANNED, dpi = 130, quality = 70)
        val photo = CompressionLogic.plan(ContentKind.COLOR, o)
        val text = CompressionLogic.plan(ContentKind.GRAY_TEXT, o)
        assertTrue(photo.dpi > text.dpi || photo.quality > text.quality)
        assertTrue(text.quality < o.quality)
        val bw = CompressionLogic.plan(ContentKind.BW_TEXT, o)
        assertTrue(bw.bilevel)
        // Without smart mode the user's settings are used as-is.
        val plain = CompressionLogic.plan(ContentKind.COLOR, o.copy(smart = false))
        assertEquals(130, plain.dpi); assertEquals(70, plain.quality)
    }

    @Test fun keepTextModeNeverUsesBilevel() {
        val o = CompressOptions(mode = Mode.KEEP_TEXT)
        assertTrue(!CompressionLogic.plan(ContentKind.BW_TEXT, o).bilevel)
    }

    @Test fun estimateKeepTextShrinksBigScans() {
        val images = List(100) { CompressionLogic.ImageStat(2_000_000, 4960, 7016, 8.27f, 11.69f, gray = false) }
        val size = 100 * 2_000_000L + 500_000
        val est = CompressionLogic.estimateKeepText(size, images, CompressOptions(dpi = 130, quality = 70))
        assertTrue("estimate $est should be far below $size", est < size / 4)
        assertTrue(est > 500_000)
    }

    @Test fun estimateNeverGrowsSmallImages() {
        val images = listOf(CompressionLogic.ImageStat(1_000, 2000, 2000, 8f, 11f, gray = false))
        val est = CompressionLogic.estimateKeepText(10_000, images, CompressOptions())
        assertTrue(est <= 10_000)
    }

    @Test fun extrapolateFromSamples() {
        val est = CompressionLogic.extrapolate(fileSize = 100_000_000, pageCount = 500, rangePages = 500, sampleBytes = listOf(50_000, 60_000, 70_000))
        assertEquals(500 * 60_000L + 2_000 + 400 * 500, est)
        // Half the book: untouched half keeps its share of the original size.
        val half = CompressionLogic.extrapolate(100_000_000, 500, 250, listOf(60_000))
        assertTrue(half > 50_000_000)
    }

    @Test fun pageRangeIndices() {
        val o = CompressOptions(range = 40..120)
        assertEquals(39..119, o.pageIndices(1000))
        assertEquals(39..99, o.pageIndices(100))
        assertEquals(0..9, CompressOptions().pageIndices(10))
    }

    @Test fun parseRanges() {
        assertEquals(listOf(40..120), CompressionLogic.parseRanges("40-120", 500))
        assertEquals(listOf(1..3, 8..8, 10..12), CompressionLogic.parseRanges("10-12, 1-3, 8", 50))
        assertEquals(listOf(1..5), CompressionLogic.parseRanges("1-3,2-5", 50))
        assertEquals(listOf(5..9), CompressionLogic.parseRanges("9-5", 50))
        assertEquals(listOf(95..100), CompressionLogic.parseRanges("95-200", 100))
        assertNull(CompressionLogic.parseRanges("abc", 10))
        assertNull(CompressionLogic.parseRanges("0-3", 10))
        assertNull(CompressionLogic.parseRanges("", 10))
    }

    @Test fun splitEvery() {
        assertEquals(listOf(1..10, 11..20, 21..25), CompressionLogic.splitEvery(25, 10))
    }

    @Test fun otsuSplitsInkFromPaper() {
        val h = IntArray(256).also { for (i in 20..40) it[i] = 100; for (i in 220..240) it[i] = 1000 }
        val t = CompressionLogic.otsuThreshold(h)
        assertTrue("threshold $t", t in 41..219)
    }

    @Test fun packBitsWhiteIsOne() {
        val luma = intArrayOf(255, 0, 255, 0, 255, 0, 255, 0, 255)
        val packed = CompressionLogic.packBits(luma, 9, 1, 128)
        assertEquals(2, packed.size)
        assertEquals(0b10101010.toByte(), packed[0])
        assertEquals(0b10000000.toByte(), packed[1])
    }

    @Test fun blurLowersLaplacianVariance() {
        val w = 32; val h = 32
        val sharp = IntArray(w * h) { i -> if ((i % w) / 4 % 2 == 0) 0 else 255 }
        val blurred = IntArray(w * h) { i -> 128 + ((sharp[i] - 128) / 4) }
        val vs = CompressionLogic.laplacianVariance(sharp, w, h)
        val vb = CompressionLogic.laplacianVariance(blurred, w, h)
        assertTrue(vb < vs)
        assertEquals(CompressionLogic.QualityVerdict.TOO_BLURRY, CompressionLogic.judge(vs, vs * 0.1))
        assertEquals(CompressionLogic.QualityVerdict.GOOD, CompressionLogic.judge(vs, vs * 0.9))
        assertEquals(CompressionLogic.QualityVerdict.GOOD, CompressionLogic.judge(5.0, 0.0))
    }

    @Test fun humanBytesAndSaved() {
        assertEquals("512 B", CompressionLogic.humanBytes(512))
        assertEquals("2 KB", CompressionLogic.humanBytes(2048))
        assertEquals("1.5 MB", CompressionLogic.humanBytes(1_572_864))
        assertEquals("120 MB", CompressionLogic.humanBytes(120L * 1024 * 1024))
        assertEquals(75, CompressionLogic.savedPercent(400, 100))
    }
}
