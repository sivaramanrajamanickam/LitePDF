package app.litepdf.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/** Backup/restore of reading progress, bookmarks, annotations and folders as one JSON file. */
object Backup {
    private const val VERSION = 1

    suspend fun export(db: AppDb, out: OutputStream): Int {
        val books = db.books().everything()
        val root = JSONObject()
        root.put("app", "LitePDF"); root.put("version", VERSION); root.put("exportedAt", System.currentTimeMillis())
        root.put("books", JSONArray().apply {
            books.forEach { b ->
                put(JSONObject().apply {
                    put("key", b.key); put("uri", b.uri); put("name", b.name); put("type", b.type); put("size", b.size)
                    put("pageCount", b.pageCount); put("lastPage", b.lastPage); put("lastParagraph", b.lastParagraph)
                    put("lastOpened", b.lastOpened); put("addedAt", b.addedAt); put("folder", b.folder); put("tags", b.tags)
                    put("cropMode", b.cropMode); put("cropL", b.cropL.toDouble()); put("cropT", b.cropT.toDouble())
                    put("cropR", b.cropR.toDouble()); put("cropB", b.cropB.toDouble()); put("inLibrary", b.inLibrary)
                })
            }
        })
        root.put("bookmarks", JSONArray().apply {
            db.bookmarks().everything().forEach { m ->
                put(JSONObject().apply { put("bookKey", m.bookKey); put("page", m.page); put("title", m.title); put("createdAt", m.createdAt) })
            }
        })
        root.put("annotations", JSONArray().apply {
            db.annotations().everything().forEach { a ->
                put(JSONObject().apply {
                    put("bookKey", a.bookKey); put("page", a.page); put("space", a.space); put("kind", a.kind); put("color", a.color)
                    put("startChar", a.startChar); put("endChar", a.endChar); put("text", a.text); put("note", a.note)
                    put("rects", a.rects); put("createdAt", a.createdAt)
                })
            }
        })
        root.put("folders", JSONArray().apply { db.folders().everything().forEach { put(it.name) } })
        out.write(root.toString(1).toByteArray())
        return books.size
    }

    /** Merges a backup into the database. Existing progress is replaced by the backup's; nothing is deleted. */
    suspend fun import(db: AppDb, input: InputStream): Int {
        val root = JSONObject(String(input.readBytes()))
        require(root.optString("app") == "LitePDF") { "This isn't a LitePDF backup file" }
        val books = root.optJSONArray("books") ?: JSONArray()
        for (i in 0 until books.length()) {
            val o = books.getJSONObject(i)
            db.books().upsert(BookEntity(
                key = o.getString("key"), uri = o.optString("uri"), name = o.optString("name"), type = o.optString("type", "pdf"),
                size = o.optLong("size"), pageCount = o.optInt("pageCount"), lastPage = o.optInt("lastPage"),
                lastParagraph = o.optInt("lastParagraph"), lastOpened = o.optLong("lastOpened"), addedAt = o.optLong("addedAt"),
                folder = o.optString("folder"), tags = o.optString("tags"), cropMode = o.optInt("cropMode"),
                cropL = o.optDouble("cropL", 0.0).toFloat(), cropT = o.optDouble("cropT", 0.0).toFloat(),
                cropR = o.optDouble("cropR", 0.0).toFloat(), cropB = o.optDouble("cropB", 0.0).toFloat(),
                inLibrary = o.optBoolean("inLibrary", true),
            ))
        }
        val existingMarks = db.bookmarks().everything().map { it.bookKey to it.page }.toSet()
        root.optJSONArray("bookmarks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if ((o.getString("bookKey") to o.getInt("page")) in existingMarks) continue
                db.bookmarks().insert(BookmarkEntity(bookKey = o.getString("bookKey"), page = o.getInt("page"), title = o.optString("title"), createdAt = o.optLong("createdAt")))
            }
        }
        val existingNotes = db.annotations().everything().map { Triple(it.bookKey, it.page, it.startChar to it.kind) }.toSet()
        root.optJSONArray("annotations")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sig = Triple(o.getString("bookKey"), o.getInt("page"), o.getInt("startChar") to o.getString("kind"))
                if (sig in existingNotes) continue
                db.annotations().insert(AnnotationEntity(
                    bookKey = o.getString("bookKey"), page = o.getInt("page"), space = o.optInt("space"), kind = o.getString("kind"),
                    color = o.optLong("color", 0xFFFFE066), startChar = o.getInt("startChar"), endChar = o.getInt("endChar"),
                    text = o.optString("text"), note = o.optString("note"), rects = o.optString("rects"), createdAt = o.optLong("createdAt"),
                ))
            }
        }
        root.optJSONArray("folders")?.let { arr -> for (i in 0 until arr.length()) db.folders().insert(FolderEntity(arr.getString(i))) }
        return books.length()
    }

    /** Human-readable export of one book's highlights and notes. */
    fun annotationsMarkdown(bookName: String, items: List<AnnotationEntity>, bookmarks: List<BookmarkEntity>): String = buildString {
        appendLine("# $bookName")
        appendLine()
        appendLine("_Exported from LitePDF_")
        appendLine()
        if (bookmarks.isNotEmpty()) {
            appendLine("## Bookmarks"); appendLine()
            bookmarks.forEach { appendLine("- Page ${it.page + 1}: ${it.title}") }
            appendLine()
        }
        appendLine("## Highlights and notes"); appendLine()
        if (items.isEmpty()) appendLine("_None yet._")
        items.forEach { a ->
            val where = if (a.space == 0) "Page ${a.page + 1}" else "Section ${a.page + 1}"
            appendLine("**$where** (${a.kind.lowercase()})")
            if (a.text.isNotBlank()) appendLine("> ${a.text.replace("\n", " ")}")
            if (a.note.isNotBlank()) appendLine("\nNote: ${a.note}")
            appendLine()
        }
    }
}
