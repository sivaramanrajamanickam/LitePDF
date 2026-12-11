package app.litepdf.pdf

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrLine(val box: RectF, val text: String)
data class OcrResult(val text: String, val lines: List<OcrLine>) {
    /** Serialized as "l,t,r,b|text" lines for the database. */
    fun encodeLines(): String = lines.joinToString("\n") { l ->
        "%.4f,%.4f,%.4f,%.4f|%s".format(java.util.Locale.ROOT, l.box.left, l.box.top, l.box.right, l.box.bottom, l.text.replace('\n', ' '))
    }

    companion object {
        fun decodeLines(s: String): List<OcrLine> = s.lineSequence().mapNotNull { line ->
            val bar = line.indexOf('|'); if (bar < 0) return@mapNotNull null
            val n = line.substring(0, bar).split(',').mapNotNull { it.toFloatOrNull() }
            if (n.size != 4) null else OcrLine(RectF(n[0], n[1], n[2], n[3]), line.substring(bar + 1))
        }.toList()
    }
}

/** On-device OCR with ML Kit (bundled Latin model, works offline). */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(bitmap: Bitmap): OcrResult {
        val text: Text = suspendCancellableCoroutine { cont ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        val w = bitmap.width.toFloat(); val h = bitmap.height.toFloat()
        val lines = ArrayList<OcrLine>()
        val sb = StringBuilder()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val b = line.boundingBox ?: continue
                lines += OcrLine(RectF(b.left / w, b.top / h, b.right / w, b.bottom / h), line.text)
                sb.append(line.text).append('\n')
            }
            sb.append('\n')
        }
        return OcrResult(sb.toString().trim(), lines)
    }
}
