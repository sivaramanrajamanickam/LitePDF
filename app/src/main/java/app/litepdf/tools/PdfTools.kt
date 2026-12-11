package app.litepdf.tools

import android.content.Context
import android.net.Uri
import app.litepdf.compress.KeepTextCompressor
import app.litepdf.compress.OutputStore
import app.litepdf.compress.SourceFile
import app.litepdf.container
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Split / extract and merge with PdfBox, streaming through temp files so big books don't fill RAM. */
object PdfTools {

    /** Extracts each range (1-based) to its own file, or all ranges into one file when [single] is true. */
    suspend fun extract(context: Context, uri: Uri, name: String, ranges: List<IntRange>, single: Boolean, onProgress: (String) -> Unit): List<Uri> =
        withContext(Dispatchers.IO) {
            context.container.ensurePdfBox()
            val base = name.substringBeforeLast('.')
            val outputs = ArrayList<Uri>()
            SourceFile.open(context, uri).use { src ->
                KeepTextCompressor.load(src.file, null).use { source ->
                    if (source.isEncrypted) source.setAllSecurityToBeRemoved(true)
                    val groups = if (single) listOf(ranges) else ranges.map { listOf(it) }
                    for ((gi, group) in groups.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        onProgress("Writing part ${gi + 1} of ${groups.size}…")
                        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { out ->
                            for (r in group) for (p in r) {
                                if (p - 1 < source.numberOfPages) out.importPage(source.getPage(p - 1))
                            }
                            val tmp = OutputStore.tempFile(context, "part.pdf")
                            out.save(tmp)
                            val label = group.joinToString("_") { if (it.first == it.last) "p${it.first}" else "p${it.first}-${it.last}" }
                            outputs += OutputStore.publish(context, tmp, "${base}_$label.pdf")
                            tmp.delete()
                        }
                    }
                }
            }
            outputs
        }

    suspend fun merge(context: Context, inputs: List<Uri>, outName: String, onProgress: (String) -> Unit): Uri = withContext(Dispatchers.IO) {
        context.container.ensurePdfBox()
        val tmp = OutputStore.tempFile(context, "merged.pdf")
        val sources = inputs.map { SourceFile.open(context, it) }
        try {
            onProgress("Merging ${inputs.size} files…")
            val util = PDFMergerUtility()
            sources.forEach { util.addSource(it.file) }
            util.destinationFileName = tmp.path
            util.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            onProgress("Saving…")
            val uri = OutputStore.publish(context, tmp, if (outName.endsWith(".pdf", true)) outName else "$outName.pdf")
            uri
        } finally {
            sources.forEach { it.close() }
            tmp.delete()
        }
    }
}
