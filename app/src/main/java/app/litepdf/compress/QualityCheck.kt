package app.litepdf.compress

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.Margins
import app.litepdf.pdf.PdfEngine
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Compares a few sample pages before and after compression (sharpness via Laplacian variance)
 * and saves a side-by-side preview crop of one page.
 */
object QualityCheck {
    class Result(
        val verdict: CompressionLogic.QualityVerdict,
        val worstRatio: Double,
        val samplePage: Int,
        val beforePreview: File?,
        val afterPreview: File?,
    )

    fun samplePages(range: IntRange): List<Int> {
        val n = range.count()
        return listOf(range.first + n / 5, range.first + n / 2, range.first + (n * 4) / 5).map { it.coerceIn(range) }.distinct()
    }

    suspend fun run(
        context: Context, engine: PdfEngine, original: Uri, password: String?, output: File,
        range: IntRange, previewDir: File, id: String, lowMemory: Boolean,
    ): Result {
        val a = DocSession(engine.open(context, original, password), "qa-a")
        val b = DocSession(engine.open(context, Uri.fromFile(output), null), "qa-b")
        try {
            val width = if (lowMemory) 700 else 1000
            var worst = 1.0
            var verdict = CompressionLogic.QualityVerdict.GOOD
            val samples = samplePages(range)
            for (p in samples) {
                if (p >= b.pageCount) continue
                val la = a.onEngine { a.lumaFull(p, width) }
                val lb = b.onEngine { b.lumaFull(p, width) }
                val va = CompressionLogic.laplacianVariance(la.first, la.second, la.third)
                val vb = CompressionLogic.laplacianVariance(lb.first, lb.second, lb.third)
                val v = CompressionLogic.judge(va, vb)
                if (va >= 20.0) worst = minOf(worst, vb / va)
                if (v.ordinal > verdict.ordinal) verdict = v
            }
            // Side-by-side preview: the centre of the middle sample page at reading zoom.
            val mid = samples[samples.size / 2]
            previewDir.mkdirs()
            val before = File(previewDir, "${id}_before.jpg")
            val after = File(previewDir, "${id}_after.jpg")
            val zoomW = if (lowMemory) 1100 else 1500
            a.onEngine { saveCenterCrop(a.renderBlocking(mid, zoomW, Margins.NONE, 3_000_000), before) }
            if (mid < b.pageCount) b.onEngine { saveCenterCrop(b.renderBlocking(mid, zoomW, Margins.NONE, 3_000_000), after) }
            return Result(verdict, worst, mid, before.takeIf { it.exists() }, after.takeIf { it.exists() })
        } finally {
            a.close(); b.close()
        }
    }

    private fun DocSession.lumaFull(page: Int, width: Int): Triple<IntArray, Int, Int> {
        val bmp = renderBlocking(page, width, Margins.NONE, 2_000_000)
        val l = BitmapStats.luma(bmp)
        val r = Triple(l, bmp.width, bmp.height)
        bmp.recycle()
        return r
    }

    private fun saveCenterCrop(bmp: Bitmap, file: File) {
        val cw = (bmp.width * 0.5f).roundToInt(); val ch = minOf(bmp.height, (cw * 1.2f).roundToInt())
        val crop = Bitmap.createBitmap(bmp, (bmp.width - cw) / 2, (bmp.height - ch) / 2, cw, ch)
        FileOutputStream(file).use { crop.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (crop !== bmp) crop.recycle()
        bmp.recycle()
    }
}
