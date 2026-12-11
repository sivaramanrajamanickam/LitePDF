package app.litepdf.pdf

import android.content.Context

object EngineFactory {
    fun create(context: Context): PdfEngine = PdfiumEngine(context)
}
