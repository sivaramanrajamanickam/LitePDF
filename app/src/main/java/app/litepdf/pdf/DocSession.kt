package app.litepdf.pdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * An open document plus its own render thread. Every engine call goes through [onEngine],
 * so rendering never blocks the UI and requests run one at a time (cancelled ones never start).
 */
class DocSession(val doc: PdfDoc, val key: String, private val onOom: () -> Unit = {}) : Closeable {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pdf-$key").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    val dispatcher: ExecutorCoroutineDispatcher = executor.asCoroutineDispatcher()
    @Volatile var closed = false
        private set

    val pageCount get() = doc.pageCount

    suspend fun <T> onEngine(block: (PdfDoc) -> T): T = withContext(dispatcher) {
        check(!closed) { "Document closed" }
        block(doc)
    }

    /** Renders at [targetWidth] px wide (after cropping [margins]), capped at [maxPixels]. Blocking: call on [dispatcher]. */
    fun renderBlocking(page: Int, targetWidth: Int, margins: Margins = Margins.NONE, maxPixels: Int = 6_000_000): Bitmap {
        val size = doc.pageSize(page)
        val cropAspect = size.aspect * margins.heightFraction / margins.widthFraction
        var w = targetWidth.coerceAtLeast(16)
        var h = (w * cropAspect).roundToInt().coerceAtLeast(16)
        if (w.toLong() * h > maxPixels) {
            val f = sqrt(maxPixels.toDouble() / (w.toLong() * h))
            w = (w * f).roundToInt().coerceAtLeast(16); h = (h * f).roundToInt().coerceAtLeast(16)
        }
        var lastError: Throwable? = null
        repeat(3) {
            try {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                val fullW = (w / margins.widthFraction).roundToInt()
                val fullH = (fullW * size.aspect).roundToInt()
                doc.render(page, bmp, fullW, fullH, (margins.l * fullW).roundToInt(), (margins.t * fullH).roundToInt())
                return bmp
            } catch (e: OutOfMemoryError) {
                lastError = e
                onOom()
                System.gc()
                w = (w * 0.6f).roundToInt().coerceAtLeast(16); h = (h * 0.6f).roundToInt().coerceAtLeast(16)
            }
        }
        throw RenderFailedException("Not enough memory to draw page ${page + 1}", lastError)
    }

    suspend fun render(page: Int, targetWidth: Int, margins: Margins = Margins.NONE, maxPixels: Int = 6_000_000): Bitmap =
        withContext(dispatcher) { check(!closed); renderBlocking(page, targetWidth, margins, maxPixels) }

    /** Small grayscale render used for auto-crop and page classification. */
    fun lumaBlocking(page: Int, width: Int): Triple<IntArray, Int, Int> {
        val bmp = renderBlocking(page, width, Margins.NONE, 400_000)
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val w = bmp.width; val h = bmp.height
        bmp.recycle()
        for (i in px.indices) {
            val c = px[i]
            px[i] = ((c shr 16 and 0xff) * 299 + (c shr 8 and 0xff) * 587 + (c and 0xff) * 114) / 1000
        }
        return Triple(px, w, h)
    }

    override fun close() {
        if (closed) return
        closed = true
        executor.execute { runCatching { doc.close() } }
        executor.shutdown()
    }
}

class RenderFailedException(message: String, cause: Throwable?) : Exception(message, cause)
