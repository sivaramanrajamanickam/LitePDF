package app.litepdf.compress

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Saves results to Downloads/LitePDF. Originals are never touched. */
object OutputStore {
    const val FOLDER = "LitePDF"

    fun tempFile(context: Context, name: String): File =
        File(File(context.cacheDir, "work").apply { mkdirs() }, "${System.nanoTime()}_$name")

    fun liteName(original: String): String {
        val base = original.substringBeforeLast('.', original).ifBlank { "document" }
        return "${base}_lite.pdf"
    }

    /** Copies [file] into Downloads/LitePDF/[displayName] and returns a uri other apps can open. */
    fun publish(context: Context, file: File, displayName: String, mime: String = "application/pdf"): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create the file in Downloads")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null); throw e
            }
            return uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER).apply { mkdirs() }
            var target = File(dir, displayName)
            var n = 1
            while (target.exists()) { target = File(dir, displayName.substringBeforeLast('.') + " ($n)." + displayName.substringAfterLast('.')); n++ }
            file.copyTo(target)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime), null)
            return Uri.fromFile(target)
        }
    }

    fun shareableUri(context: Context, uri: Uri): Uri =
        if (uri.scheme == "file") FileProvider.getUriForFile(context, context.packageName + ".files", File(uri.path!!)) else uri
}
