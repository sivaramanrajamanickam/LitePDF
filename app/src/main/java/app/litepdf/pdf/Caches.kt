package app.litepdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * In-memory cache of rendered pages, sized to a fraction of the app's heap
 * (1/8 normally, 1/16 in low-memory mode). Pages that scroll away are evicted
 * and left to the garbage collector: we never call recycle() on a bitmap that
 * Compose might still be drawing.
 */
class MemoryPageCache(private val lowMemory: () -> Boolean) {
    private fun budget(): Int {
        val max = Runtime.getRuntime().maxMemory()
        return (max / if (lowMemory()) 16 else 8).coerceIn(8L * 1024 * 1024, 96L * 1024 * 1024).toInt()
    }

    private var cache = newCache(budget())
    private var builtForLow = lowMemory()

    private fun newCache(bytes: Int) = object : LruCache<String, Bitmap>(bytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    @Synchronized private fun current(): LruCache<String, Bitmap> {
        val low = lowMemory()
        if (low != builtForLow) { cache.evictAll(); cache = newCache(budget()); builtForLow = low }
        return cache
    }

    fun get(key: String): Bitmap? = current().get(key)
    fun put(key: String, bmp: Bitmap) { current().put(key, bmp) }
    fun clear() = current().evictAll()
    fun trimToHalf() { val c = current(); c.trimToSize(c.maxSize() / 2) }
    val sizeBytes: Int get() = current().size()
    val maxBytes: Int get() = current().maxSize()
}

/**
 * Persistent thumbnails (about 1/3 screen width, JPEG) so reopening a book shows every page instantly
 * while the sharp render is made. Trimmed oldest-first to [maxBytes].
 */
class DiskThumbCache(context: Context) {
    private val root = File(context.cacheDir, "thumbs").apply { mkdirs() }
    @Volatile var maxBytes: Long = 150L * 1024 * 1024
    private var writesSinceTrim = 0

    private fun file(bookKey: String, page: Int) = File(File(root, bookKey), "$page.jpg")

    suspend fun load(bookKey: String, page: Int): Bitmap? = withContext(Dispatchers.IO) {
        val f = file(bookKey, page)
        if (!f.exists()) null else runCatching {
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        }.getOrNull()
    }

    fun has(bookKey: String, page: Int) = file(bookKey, page).exists()

    suspend fun save(bookKey: String, page: Int, source: Bitmap, width: Int) = withContext(Dispatchers.IO) {
        val f = file(bookKey, page)
        if (f.exists()) return@withContext
        runCatching {
            f.parentFile?.mkdirs()
            val h = (source.height.toLong() * width / source.width).toInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(source, width, h, true)
            val tmp = File(f.path + ".tmp")
            FileOutputStream(tmp).use { small.compress(Bitmap.CompressFormat.JPEG, 72, it) }
            if (small !== source) small.recycle()
            tmp.renameTo(f)
            File(f.parentFile, ".touch").setLastModified(System.currentTimeMillis())
        }
        if (++writesSinceTrim > 40) { writesSinceTrim = 0; trim() }
    }

    fun totalBytes(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    fun trim() {
        var total = totalBytes()
        if (total <= maxBytes) return
        val books = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.lastModifiedOrTouch() } ?: return
        for (dir in books) {
            if (total <= maxBytes * 0.8) break
            val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            dir.deleteRecursively()
            total -= size
        }
    }

    fun clearAll() { root.deleteRecursively(); root.mkdirs() }

    private fun File.lastModifiedOrTouch(): Long = File(this, ".touch").takeIf { it.exists() }?.lastModified() ?: lastModified()
}
