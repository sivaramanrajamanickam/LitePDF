package app.litepdf.compress

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Gives PdfBox a real file path for a picked document without copying it:
 * on Android, /proc/self/fd/N points at the open descriptor. Falls back to a temporary copy.
 */
class SourceFile private constructor(val file: File, private val pfd: ParcelFileDescriptor?, private val temp: Boolean) : Closeable {
    override fun close() {
        runCatching { pfd?.close() }
        if (temp) file.delete()
    }

    companion object {
        fun open(context: Context, uri: Uri): SourceFile {
            if (uri.scheme == "file") return SourceFile(File(uri.path!!), null, false)
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Can't read the file")
            val proc = File("/proc/self/fd/${pfd.fd}")
            val ok = runCatching { RandomAccessFile(proc, "r").use { it.length() > 0 } }.getOrDefault(false)
            if (ok) return SourceFile(proc, pfd, false)
            pfd.close()
            val tmp = File(context.cacheDir, "src_${System.nanoTime()}.pdf")
            context.contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 16) } }
            return SourceFile(tmp, null, true)
        }
    }
}
