package app.litepdf.compress

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Android-side helpers that feed [CompressionLogic] with numbers from bitmaps. */
object BitmapStats {
    class Stats(val histogram: IntArray, val colorfulFraction: Float) {
        val kind: ContentKind get() = CompressionLogic.classify(histogram, colorfulFraction)
    }

    /** Luminance histogram and share of clearly coloured pixels, sampled (every [step]th pixel) to stay fast. */
    fun stats(bmp: Bitmap, step: Int = 2): Stats {
        val hist = IntArray(256)
        var colorful = 0; var n = 0
        val w = bmp.width
        val row = IntArray(w)
        var y = 0
        while (y < bmp.height) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val c = row[x]
                val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
                hist[(r * 299 + g * 587 + b * 114) / 1000]++
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                if (chroma > 40) colorful++
                n++
                x += step
            }
            y += step
        }
        return Stats(hist, if (n == 0) 0f else colorful.toFloat() / n)
    }

    fun luma(bmp: Bitmap): IntArray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        for (i in px.indices) {
            val c = px[i]
            px[i] = ((c shr 16 and 0xff) * 299 + (c shr 8 and 0xff) * 587 + (c and 0xff) * 114) / 1000
        }
        return px
    }

    /** Converts a mutable bitmap to gray in place, row by row (no second full-size copy). */
    fun toGrayInPlace(bmp: Bitmap) {
        val w = bmp.width
        val row = IntArray(w)
        for (y in 0 until bmp.height) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                val l = ((c shr 16 and 0xff) * 299 + (c shr 8 and 0xff) * 587 + (c and 0xff) * 114) / 1000
                row[x] = (0xff shl 24) or (l shl 16) or (l shl 8) or l
            }
            bmp.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    fun isMostlyGray(bmp: Bitmap): Boolean = stats(bmp, 4).colorfulFraction < 0.01f

    /** Mean absolute difference between two same-size grayscale arrays (0..255). */
    fun meanAbsDiff(a: IntArray, b: IntArray): Double {
        val n = min(a.size, b.size); if (n == 0) return 0.0
        var s = 0L
        for (i in 0 until n) s += abs(a[i] - b[i])
        return s.toDouble() / n
    }
}
