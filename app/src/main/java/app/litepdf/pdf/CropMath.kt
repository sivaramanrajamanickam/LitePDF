package app.litepdf.pdf

/** Margins as fractions of the page (0..1) that are cut away. */
data class Margins(val l: Float = 0f, val t: Float = 0f, val r: Float = 0f, val b: Float = 0f) {
    val isZero get() = l == 0f && t == 0f && r == 0f && b == 0f
    val widthFraction get() = (1f - l - r).coerceAtLeast(0.1f)
    val heightFraction get() = (1f - t - b).coerceAtLeast(0.1f)

    fun union(o: Margins) = Margins(minOf(l, o.l), minOf(t, o.t), minOf(r, o.r), minOf(b, o.b))

    companion object { val NONE = Margins() }
}

object CropMath {
    /**
     * Finds the content box of a page from a small grayscale render.
     * [luma] holds 0..255 values row-major. Pixels darker than [threshold] count as ink.
     * A row/column needs at least [minInk] of its pixels inked to count (ignores specks and scan noise).
     * Returns null for blank pages. A [padding] (fraction) is kept around the content.
     */
    fun contentMargins(
        luma: IntArray, width: Int, height: Int,
        threshold: Int = 200, minInk: Float = 0.004f, padding: Float = 0.015f,
    ): Margins? {
        if (width <= 0 || height <= 0 || luma.size < width * height) return null
        val colInk = IntArray(width)
        val rowInk = IntArray(height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (luma[row + x] < threshold) { colInk[x]++; rowInk[y]++ }
            }
        }
        val minCol = (height * minInk).toInt().coerceAtLeast(1)
        val minRow = (width * minInk).toInt().coerceAtLeast(1)
        val left = colInk.indexOfFirst { it >= minCol }
        val right = colInk.indexOfLast { it >= minCol }
        val top = rowInk.indexOfFirst { it >= minRow }
        val bottom = rowInk.indexOfLast { it >= minRow }
        if (left < 0 || top < 0 || right <= left || bottom <= top) return null
        val l = (left.toFloat() / width - padding).coerceIn(0f, 0.4f)
        val t = (top.toFloat() / height - padding).coerceIn(0f, 0.4f)
        val r = (1f - (right + 1).toFloat() / width - padding).coerceIn(0f, 0.4f)
        val b = (1f - (bottom + 1).toFloat() / height - padding).coerceIn(0f, 0.4f)
        return Margins(l, t, r, b)
    }

    /** Combines per-page margins into one document crop that never cuts content on any sampled page. */
    fun documentMargins(pages: List<Margins?>): Margins {
        val real = pages.filterNotNull()
        if (real.isEmpty()) return Margins.NONE
        return real.reduce { a, b -> a.union(b) }
    }
}
