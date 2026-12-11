package app.litepdf.pdf

import app.litepdf.data.AppDb
import app.litepdf.data.PageTextEntity

data class SearchHit(val page: Int, val start: Int, val snippet: String, val fromOcr: Boolean)

/**
 * Page text for search and reflow. Native text comes from PDFium; scanned pages fall back to OCR.
 * Everything is cached in the database, so a second search of a 1000-page book is instant.
 */
class TextIndex(private val db: AppDb) {

    suspend fun cached(bookKey: String, page: Int): PageTextEntity? = db.pageText().get(bookKey, page)

    suspend fun text(session: DocSession, page: Int, allowOcr: Boolean, ocrWidth: Int = 1600): PageTextEntity {
        val dao = db.pageText()
        val have = dao.get(session.key, page)
        if (have != null && (have.text.isNotBlank() || have.source == 1 || !allowOcr)) return have
        val native = if (have == null) session.onEngine { it.pageText(page) } else have.text
        if (native.isNotBlank() || !allowOcr) {
            val e = PageTextEntity(session.key, page, 0, native)
            dao.upsert(e); return e
        }
        val bmp = session.render(page, ocrWidth, Margins.NONE, 5_000_000)
        val result = try { Ocr.recognize(bmp) } finally { bmp.recycle() }
        val e = PageTextEntity(session.key, page, 1, result.text, result.encodeLines())
        dao.upsert(e)
        return e
    }

    suspend fun saveOcr(bookKey: String, page: Int, result: OcrResult) {
        db.pageText().upsert(PageTextEntity(bookKey, page, 1, result.text, result.encodeLines()))
    }

    companion object {
        fun findAll(text: String, query: String): List<Int> {
            if (query.isBlank()) return emptyList()
            val out = ArrayList<Int>()
            var i = text.indexOf(query, 0, ignoreCase = true)
            while (i >= 0 && out.size < 500) { out += i; i = text.indexOf(query, i + query.length, ignoreCase = true) }
            return out
        }

        fun snippet(text: String, at: Int, len: Int, radius: Int = 40): String {
            val s = (at - radius).coerceAtLeast(0)
            val e = (at + len + radius).coerceAtMost(text.length)
            return (if (s > 0) "…" else "") + text.substring(s, e).replace(Regex("\\s+"), " ") + (if (e < text.length) "…" else "")
        }
    }
}
