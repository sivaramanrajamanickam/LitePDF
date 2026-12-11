package app.litepdf.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Everything we know about a file the user picked, before opening it. */
data class DocRef(
    val uri: Uri,
    val name: String,
    val size: Long,
    val key: String,
    val isEpub: Boolean,
)

class Library(private val context: Context, private val db: AppDb) {

    /** Reads name and size and computes a stable fingerprint (size + first and last 64 KB). Never reads the whole file. */
    suspend fun resolve(uri: Uri): DocRef = withContext(Dispatchers.IO) {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
        var size = -1L
        if (uri.scheme == "file") {
            val f = File(uri.path!!)
            name = f.name; size = f.length()
        } else runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val epub = mime == "application/epub+zip" || name.endsWith(".epub", true)
        val (key, realSize) = fingerprint(uri, size)
        DocRef(uri, name, realSize, key, epub)
    }

    private fun fingerprint(uri: Uri, knownSize: Long): Pair<String, Long> {
        val md = MessageDigest.getInstance("SHA-1")
        val chunk = 64 * 1024
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open file")
        pfd.use {
            FileInputStream(it.fileDescriptor).use { input ->
                val ch = input.channel
                val size = runCatching { ch.size() }.getOrDefault(knownSize)
                md.update(size.toString().toByteArray())
                val buf = java.nio.ByteBuffer.allocate(chunk)
                ch.position(0); ch.read(buf); md.update(buf.array(), 0, buf.position())
                if (size > chunk * 2) {
                    buf.clear(); ch.position(size - chunk); ch.read(buf); md.update(buf.array(), 0, buf.position())
                }
                val hex = md.digest().joinToString("") { b -> "%02x".format(b) }
                return hex.take(20) to size
            }
        }
    }

    /** Keeps read access to picked files across restarts (works for files from the system picker, not always for shares). */
    fun persist(uri: Uri): Boolean = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrDefault(false)

    suspend fun touch(ref: DocRef, pageCount: Int): BookEntity {
        val dao = db.books()
        val existing = dao.get(ref.key)
        val book = existing?.copy(
            uri = ref.uri.toString(), name = ref.name, size = ref.size,
            pageCount = if (pageCount > 0) pageCount else existing.pageCount,
            lastOpened = System.currentTimeMillis(), inLibrary = true,
        ) ?: BookEntity(
            key = ref.key, uri = ref.uri.toString(), name = ref.name,
            type = if (ref.isEpub) "epub" else "pdf", size = ref.size, pageCount = pageCount,
        )
        dao.upsert(book)
        return book
    }

    /** Checks the stored uri is still readable (files may be moved or the permission lost). */
    fun canRead(uri: Uri): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.close(); true
    }.getOrDefault(false)
}
