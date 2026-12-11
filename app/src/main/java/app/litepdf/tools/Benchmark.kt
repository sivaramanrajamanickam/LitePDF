package app.litepdf.tools

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.PdfEngine

/** Measures how fast a file opens and renders, the way the viewer does it. */
object Benchmark {
    data class Result(
        val openMs: Long,
        val firstPageMs: Long,
        val avgPageMs: Long,
        val worstPageMs: Long,
        val pagesTested: Int,
        val sizeBytes: Long,
    )

    suspend fun measure(context: Context, engine: PdfEngine, uri: Uri, width: Int, password: String? = null, onStep: (String) -> Unit = {}): Result {
        val size = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1L
        onStep("Opening…")
        val t0 = SystemClock.elapsedRealtime()
        val doc = engine.open(context, uri, password)
        val count = doc.pageCount
        val openMs = SystemClock.elapsedRealtime() - t0
        val session = DocSession(doc, "bench")
        try {
            val pages = listOf(0, 1, 2, count / 4, count / 2, (count * 3) / 4, count - 1).filter { it in 0 until count }.distinct()
            val times = ArrayList<Long>()
            for ((n, p) in pages.withIndex()) {
                onStep("Rendering page ${p + 1} (${n + 1}/${pages.size})")
                val ms = session.onEngine {
                    val s = SystemClock.elapsedRealtime()
                    val b = session.renderBlocking(p, width)
                    b.recycle()
                    SystemClock.elapsedRealtime() - s
                }
                times += ms
            }
            return Result(openMs, times.first(), times.average().toLong(), times.max(), times.size, size)
        } finally {
            session.close()
        }
    }

    fun speedup(before: Long, after: Long): Double = if (after <= 0) 1.0 else before.toDouble() / after
}
