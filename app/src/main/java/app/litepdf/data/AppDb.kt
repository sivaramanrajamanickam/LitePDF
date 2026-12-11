package app.litepdf.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One opened document. [key] is a content fingerprint, so the same book keeps its progress even if its path changes. */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val key: String,
    val uri: String,
    val name: String,
    val type: String, // "pdf" or "epub"
    val size: Long,
    val pageCount: Int = 0,
    val lastPage: Int = 0,
    /** Reflow/EPUB position: paragraph index. */
    val lastParagraph: Int = 0,
    val lastOpened: Long = System.currentTimeMillis(),
    val addedAt: Long = System.currentTimeMillis(),
    val folder: String = "",
    val tags: String = "",
    /** 0 off, 1 auto (whole document), 2 auto (each page), 3 manual */
    val cropMode: Int = 0,
    val cropL: Float = 0f, val cropT: Float = 0f, val cropR: Float = 0f, val cropB: Float = 0f,
    val inLibrary: Boolean = true,
) {
    val progress: Float get() = if (pageCount <= 1) 0f else (lastPage.toFloat() / (pageCount - 1)).coerceIn(0f, 1f)
    val tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "bookmarks", indices = [Index("bookKey")])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookKey: String,
    val page: Int,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * A highlight, underline or note. Stored only in LitePDF's database, never written into the PDF.
 * space = 0: PDF page coordinates (startChar/endChar are PDFium char indices, rects normalized 0..1).
 * space = 1: reflow/EPUB text (page = section, startChar = paragraph index).
 */
@Entity(tableName = "annotations", indices = [Index("bookKey")])
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookKey: String,
    val page: Int,
    val space: Int,
    val kind: String, // HIGHLIGHT, UNDERLINE, NOTE
    val color: Long = 0xFFFFE066,
    val startChar: Int,
    val endChar: Int,
    val text: String,
    val note: String = "",
    val rects: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

/** Extracted (source 0) or OCR (source 1) text of one page, cached so search and reflow are instant next time. */
@Entity(tableName = "page_text", primaryKeys = ["bookKey", "page"])
data class PageTextEntity(
    val bookKey: String,
    val page: Int,
    val source: Int,
    val text: String,
    /** OCR only: one line per text line, "l,t,r,b|text" with coordinates normalized to the page. */
    val lines: String = "",
)

@Entity(tableName = "folders")
data class FolderEntity(@PrimaryKey val name: String, val createdAt: Long = System.currentTimeMillis())

@Dao
interface BookDao {
    @Query("SELECT * FROM books WHERE inLibrary = 1 ORDER BY lastOpened DESC")
    fun all(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE inLibrary = 1 ORDER BY lastOpened DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE `key` = :key")
    suspend fun get(key: String): BookEntity?

    @Query("SELECT * FROM books WHERE `key` = :key")
    fun observe(key: String): Flow<BookEntity?>

    @Query("SELECT * FROM books")
    suspend fun everything(): List<BookEntity>

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Query("UPDATE books SET lastPage = :page, lastOpened = :now WHERE `key` = :key")
    suspend fun setLastPage(key: String, page: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE books SET lastParagraph = :p, lastOpened = :now WHERE `key` = :key")
    suspend fun setLastParagraph(key: String, p: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE books SET cropMode = :mode, cropL = :l, cropT = :t, cropR = :r, cropB = :b WHERE `key` = :key")
    suspend fun setCrop(key: String, mode: Int, l: Float, t: Float, r: Float, b: Float)

    @Query("UPDATE books SET folder = :folder WHERE `key` = :key")
    suspend fun setFolder(key: String, folder: String)

    @Query("UPDATE books SET tags = :tags WHERE `key` = :key")
    suspend fun setTags(key: String, tags: String)

    @Query("UPDATE books SET inLibrary = 0 WHERE `key` = :key")
    suspend fun remove(key: String)

    @Query("UPDATE books SET folder = '' WHERE folder = :folder")
    suspend fun clearFolder(folder: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookKey = :key ORDER BY page")
    fun forBook(key: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks")
    suspend fun everything(): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(b: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bookmarks WHERE bookKey = :key AND page = :page")
    suspend fun deleteAt(key: String, page: Int)
}

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations WHERE bookKey = :key ORDER BY page, startChar")
    fun forBook(key: String): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations WHERE bookKey = :key ORDER BY page, startChar")
    suspend fun listForBook(key: String): List<AnnotationEntity>

    @Query("SELECT * FROM annotations")
    suspend fun everything(): List<AnnotationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(a: AnnotationEntity): Long

    @Query("UPDATE annotations SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("DELETE FROM annotations WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PageTextDao {
    @Query("SELECT * FROM page_text WHERE bookKey = :key AND page = :page")
    suspend fun get(key: String, page: Int): PageTextEntity?

    @Query("SELECT page FROM page_text WHERE bookKey = :key")
    suspend fun pagesDone(key: String): List<Int>

    @Query("SELECT COUNT(*) FROM page_text WHERE bookKey = :key AND source = 1")
    fun ocrCount(key: String): Flow<Int>

    @Query("SELECT * FROM page_text WHERE bookKey = :key AND text LIKE '%' || :q || '%' ORDER BY page")
    suspend fun search(key: String, q: String): List<PageTextEntity>

    @Upsert
    suspend fun upsert(t: PageTextEntity)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name")
    fun all(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun everything(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(f: FolderEntity)

    @Query("DELETE FROM folders WHERE name = :name")
    suspend fun delete(name: String)
}

@Database(
    entities = [BookEntity::class, BookmarkEntity::class, AnnotationEntity::class, PageTextEntity::class, FolderEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDb : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun annotations(): AnnotationDao
    abstract fun pageText(): PageTextDao
    abstract fun folders(): FolderDao

    companion object {
        fun build(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, "litepdf.db")
                .fallbackToDestructiveMigration(dropAllTables = false)
                .build()
    }
}
