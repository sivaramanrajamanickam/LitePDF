package app.litepdf.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.litepdf.container
import app.litepdf.data.AnnotationEntity
import app.litepdf.data.BookEntity
import app.litepdf.data.BookmarkEntity
import app.litepdf.data.DocRef
import app.litepdf.pdf.BrokenFileException
import app.litepdf.pdf.CropMath
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.Margins
import app.litepdf.pdf.OcrResult
import app.litepdf.pdf.PasswordRequiredException
import app.litepdf.pdf.SearchHit
import app.litepdf.pdf.TextIndex
import app.litepdf.pdf.TocEntry
import app.litepdf.reader.ReflowText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

sealed interface LoadState {
    data object Loading : LoadState
    data class NeedPassword(val wrong: Boolean) : LoadState
    data class Failed(val message: String) : LoadState
    data object Ready : LoadState
}

/** A text selection on one page. Rects are normalized to the displayed (cropped) page. */
data class Selection(val page: Int, val anchor: Int, val start: Int, val end: Int, val text: String, val rects: List<RectF>, val ocr: Boolean)

data class SearchState(
    val query: String = "",
    val running: Boolean = false,
    val scanned: Int = 0,
    val hits: List<SearchHit> = emptyList(),
    val current: Int = -1,
)

class ViewerViewModel(app: Application, val ref: DocRef) : AndroidViewModel(app) {
    private val c = app.container
    private val db = c.db

    private val _load = MutableStateFlow<LoadState>(LoadState.Loading)
    val load: StateFlow<LoadState> = _load.asStateFlow()

    var session: DocSession? = null
        private set
    var pageCount = 0
        private set
    private var password: String? = null

    /** Page aspect ratios (height / width); filled in the background so layout is stable early. */
    private var aspects = FloatArray(0)
    private val _layoutVersion = MutableStateFlow(0)
    val layoutVersion: StateFlow<Int> = _layoutVersion

    val book: StateFlow<BookEntity?> = db.books().observe(ref.key).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val bookmarks: StateFlow<List<BookmarkEntity>> = db.bookmarks().forBook(ref.key).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val annotations: StateFlow<List<AnnotationEntity>> = db.annotations().forBook(ref.key).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _toc = MutableStateFlow<List<TocEntry>>(emptyList())
    val toc: StateFlow<List<TocEntry>> = _toc

    private val _selection = MutableStateFlow<Selection?>(null)
    val selection: StateFlow<Selection?> = _selection

    private val _search = MutableStateFlow(SearchState())
    val search: StateFlow<SearchState> = _search
    private var searchJob: Job? = null

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun consumeMessage() { _message.value = null }

    /** Crop: document-level margins, or per-page auto margins computed lazily. */
    private val _crop = MutableStateFlow(Pair(0, Margins.NONE))
    val crop: StateFlow<Pair<Int, Margins>> = _crop
    private val pageMargins = ConcurrentHashMap<Int, Margins>()
    private val _cropVersion = MutableStateFlow(0)
    val cropVersion: StateFlow<Int> = _cropVersion

    var initialPage = 0
        private set
    var lastLongPress = 0L

    init { open(null) }

    fun open(pw: String?) {
        _load.value = LoadState.Loading
        viewModelScope.launch {
            try {
                val doc = withContext(Dispatchers.IO) { c.engine.open(getApplication(), ref.uri, pw) }
                password = pw
                val s = DocSession(doc, ref.key) { c.memoryCache.clear() }
                session = s
                pageCount = doc.pageCount
                aspects = FloatArray(pageCount) { 0f }
                val first = s.onEngine { it.pageSize(0).aspect }
                aspects.fill(first)
                val b = c.library.touch(ref, pageCount)
                initialPage = b.lastPage.coerceIn(0, pageCount - 1)
                _crop.value = b.cropMode to Margins(b.cropL, b.cropT, b.cropR, b.cropB)
                _load.value = LoadState.Ready
                launch { _toc.value = s.onEngine { it.toc() } }
                launch { loadAspects(s) }
            } catch (e: PasswordRequiredException) {
                _load.value = LoadState.NeedPassword(e.wrongPassword)
            } catch (e: BrokenFileException) {
                _load.value = LoadState.Failed(e.message ?: "Can't open this file")
            } catch (e: OutOfMemoryError) {
                c.memoryCache.clear()
                _load.value = LoadState.Failed("Not enough memory to open this file. Turn on Low-memory mode in Settings and try again.")
            } catch (e: Exception) {
                _load.value = LoadState.Failed("Can't open this file: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Reads every page size around the visible area first, then the rest, in small batches. */
    private suspend fun loadAspects(s: DocSession) {
        val order = (initialPage until pageCount) + (0 until initialPage)
        var changed = 0
        for (chunk in order.chunked(25)) {
            if (!viewModelScope.isActive || s.closed) return
            val values = s.onEngine { d -> chunk.map { it to runCatching { d.pageSize(it).aspect }.getOrDefault(aspects[it]) } }
            for ((p, a) in values) if (kotlin.math.abs(aspects[p] - a) > 0.001f) { aspects[p] = a; changed++ }
            if (changed > 0) { _layoutVersion.value++; changed = 0 }
        }
    }

    fun marginsFor(page: Int): Margins {
        val (mode, m) = _crop.value
        return when (mode) {
            1, 3 -> m
            2 -> pageMargins[page] ?: Margins.NONE
            else -> Margins.NONE
        }
    }

    /** Displayed aspect (height/width) after cropping. */
    fun aspect(page: Int): Float {
        if (page !in aspects.indices) return 1.414f
        val m = marginsFor(page)
        return aspects[page] * m.heightFraction / m.widthFraction
    }

    private fun cacheKey(page: Int, width: Int) = "${ref.key}:$page:$width:${_cropVersion.value}"

    fun cached(page: Int, width: Int): Bitmap? = c.memoryCache.get(cacheKey(page, width))

    suspend fun thumbnail(page: Int): Bitmap? = if (_crop.value.first == 0) c.diskThumbs.load(ref.key, page) else null

    private suspend fun ensurePageMargins(s: DocSession, page: Int) {
        if (_crop.value.first != 2 || pageMargins.containsKey(page)) return
        val m = s.onEngine {
            val (l, w, h) = s.lumaBlocking(page, 160)
            CropMath.contentMargins(l, w, h) ?: Margins.NONE
        }
        pageMargins[page] = m
        _layoutVersion.value++
    }

    /** Renders a page at [width] px; returns null if the document is gone or rendering failed. */
    suspend fun render(page: Int, width: Int, maxPixels: Int): Bitmap? {
        val s = session ?: return null
        if (s.closed) return null
        ensurePageMargins(s, page)
        val key = cacheKey(page, width)
        c.memoryCache.get(key)?.let { return it }
        return try {
            val bmp = s.render(page, width, marginsFor(page), maxPixels)
            c.memoryCache.put(key, bmp)
            if (_crop.value.first == 0 && !c.diskThumbs.has(ref.key, page)) {
                viewModelScope.launch { c.diskThumbs.save(ref.key, page, bmp, (width / 3).coerceIn(120, 360)) }
            }
            bmp
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

    private var prefetchJob: Job? = null
    /** Renders the next pages in the scroll direction into the memory cache. */
    fun prefetch(first: Int, last: Int, forward: Boolean, width: Int, maxPixels: Int, count: Int) {
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            delay(120)
            val pages = if (forward) (last + 1..last + count) else (first - 1 downTo first - count)
            for (p in pages) {
                if (p !in 0 until pageCount) continue
                if (cached(p, width) == null) render(p, width, maxPixels)
            }
        }
    }

    private var saveJob: Job? = null
    fun onPageVisible(page: Int) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(600)
            db.books().setLastPage(ref.key, page)
        }
    }

    // ---------- Bookmarks ----------

    fun toggleBookmark(page: Int) = viewModelScope.launch {
        if (bookmarks.value.any { it.page == page }) db.bookmarks().deleteAt(ref.key, page)
        else {
            val title = _toc.value.lastOrNull { it.page <= page }?.title?.let { "$it · p. ${page + 1}" } ?: "Page ${page + 1}"
            db.bookmarks().insert(BookmarkEntity(bookKey = ref.key, page = page, title = title))
        }
    }

    fun deleteBookmark(id: Long) = viewModelScope.launch { db.bookmarks().delete(id) }

    // ---------- Crop ----------

    fun setCrop(mode: Int, manual: Margins = Margins.NONE) {
        viewModelScope.launch {
            val s = session ?: return@launch
            val m = when (mode) {
                1 -> s.onEngine {
                    val n = pageCount
                    val samples = listOf(0, 1, 2, n / 5, n / 3, n / 2, (2 * n) / 3, (4 * n) / 5, n - 1).filter { it in 0 until n }.distinct()
                    CropMath.documentMargins(samples.map { p -> val (l, w, h) = s.lumaBlocking(p, 160); CropMath.contentMargins(l, w, h) })
                }
                3 -> manual
                else -> Margins.NONE
            }
            pageMargins.clear()
            _crop.value = mode to m
            _cropVersion.value++
            _layoutVersion.value++
            db.books().setCrop(ref.key, mode, m.l, m.t, m.r, m.b)
            if (mode == 1 && m.isZero) _message.value = "These pages have no blank margins to trim."
        }
    }

    /** Live preview while dragging manual sliders (not saved until [setCrop]). */
    fun previewManual(m: Margins) {
        _crop.value = 3 to m
        _cropVersion.value++
        _layoutVersion.value++
    }

    // ---------- Text selection ----------

    private fun toPage(page: Int, x: Float, y: Float): Pair<Float, Float> {
        val m = marginsFor(page)
        return (m.l + x * m.widthFraction) to (m.t + y * m.heightFraction)
    }

    private fun toDisplay(page: Int, r: RectF): RectF {
        val m = marginsFor(page)
        return RectF((r.left - m.l) / m.widthFraction, (r.top - m.t) / m.heightFraction, (r.right - m.l) / m.widthFraction, (r.bottom - m.t) / m.heightFraction)
    }

    private val textCache = ConcurrentHashMap<Int, String>()
    private suspend fun nativeText(s: DocSession, page: Int): String =
        textCache[page] ?: s.onEngine { it.pageText(page) }.also { textCache[page] = it }

    /** Long-press: selects the word under the finger (or the OCR line on scanned pages). */
    fun selectAt(page: Int, x: Float, y: Float) = viewModelScope.launch {
        val s = session ?: return@launch
        val (px, py) = toPage(page, x, y)
        val idx = s.onEngine { it.charIndexAt(page, px, py) }
        if (idx >= 0) {
            val text = nativeText(s, page)
            val w = ReflowText.wordAt(text, idx) ?: (idx..idx)
            updateSelection(s, page, idx, w.first, w.last + 1, text)
            return@launch
        }
        // Scanned page: use OCR lines if we have them (or make them now).
        val t = runCatching { c.textIndex.text(s, page, allowOcr = true, ocrWidth = if (c.lowMemory.value) 1200 else 1600) }.getOrNull()
        val line = t?.takeIf { it.source == 1 }?.let { OcrResult.decodeLines(it.lines) }?.firstOrNull { it.box.contains(px, py) }
        if (line != null) {
            _selection.value = Selection(page, 0, 0, line.text.length, line.text, listOf(toDisplay(page, line.box)), ocr = true)
        } else {
            _message.value = if (t?.text.isNullOrBlank()) "No text found on this page." else "No text under your finger. Try reading mode for scanned pages."
        }
    }

    /** Drag after long-press: extends the selection to the character under the finger. */
    fun extendTo(page: Int, x: Float, y: Float) = viewModelScope.launch {
        val s = session ?: return@launch
        val sel = _selection.value ?: return@launch
        if (sel.page != page || sel.ocr) return@launch
        val (px, py) = toPage(page, x, y)
        val idx = s.onEngine { it.charIndexAt(page, px, py) }
        if (idx < 0) return@launch
        val text = nativeText(s, page)
        val a = sel.anchor
        val (st, en) = if (idx >= a) (ReflowText.wordAt(text, a)?.first ?: a) to ((ReflowText.wordAt(text, idx)?.last ?: idx) + 1)
        else (ReflowText.wordAt(text, idx)?.first ?: idx) to ((ReflowText.wordAt(text, a)?.last ?: a) + 1)
        updateSelection(s, page, a, st, en, text)
    }

    private suspend fun updateSelection(s: DocSession, page: Int, anchor: Int, start: Int, end: Int, text: String) {
        val e = end.coerceAtMost(text.length)
        if (e <= start) return
        val rects = s.onEngine { it.charRects(page, start, e - start) }.map { toDisplay(page, it) }
        _selection.value = Selection(page, anchor, start, e, text.substring(start, e).replace(Regex("\\s+"), " ").trim(), rects, ocr = false)
    }

    fun clearSelection() { _selection.value = null }

    fun annotate(kind: String, note: String = "", color: Long = 0xFFFFE066) = viewModelScope.launch {
        val sel = _selection.value ?: return@launch
        val m = marginsFor(sel.page)
        // Store rects in full-page coordinates so they survive crop changes.
        val pageRects = sel.rects.map { r ->
            RectF(m.l + r.left * m.widthFraction, m.t + r.top * m.heightFraction, m.l + r.right * m.widthFraction, m.t + r.bottom * m.heightFraction)
        }
        db.annotations().insert(AnnotationEntity(
            bookKey = ref.key, page = sel.page, space = 0, kind = kind, color = color,
            startChar = sel.start, endChar = sel.end, text = sel.text, note = note, rects = encodeRects(pageRects),
        ))
        _selection.value = null
    }

    fun deleteAnnotation(id: Long) = viewModelScope.launch { db.annotations().delete(id) }
    fun editNote(id: Long, note: String) = viewModelScope.launch { db.annotations().setNote(id, note) }

    fun annotationRects(a: AnnotationEntity): List<RectF> = decodeRects(a.rects).map { toDisplay(a.page, it) }

    // ---------- Search ----------

    fun search(query: String) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.length < 2) { _search.value = SearchState(query = query); return }
        val s = session ?: return
        _search.value = SearchState(query = query, running = true)
        searchJob = viewModelScope.launch {
            val hits = ArrayList<SearchHit>()
            for (p in 0 until pageCount) {
                if (!isActive) return@launch
                val t = c.textIndex.text(s, p, allowOcr = false)
                val text = t.text
                for (i in TextIndex.findAll(text, q)) {
                    hits += SearchHit(p, i, TextIndex.snippet(text, i, q.length), t.source == 1)
                }
                if (p % 10 == 9 || p == pageCount - 1) {
                    _search.value = _search.value.copy(scanned = p + 1, hits = hits.toList(), current = if (hits.isEmpty()) -1 else _search.value.current.coerceAtLeast(0))
                }
            }
            _search.value = _search.value.copy(running = false, scanned = pageCount)
        }
    }

    fun setCurrentHit(i: Int) { _search.value = _search.value.copy(current = i) }
    fun closeSearch() { searchJob?.cancel(); _search.value = SearchState() }

    /** Rectangles of search matches on [page], normalized to the displayed page. */
    suspend fun hitRects(page: Int, query: String): List<RectF> {
        val s = session ?: return emptyList()
        val q = query.trim(); if (q.length < 2) return emptyList()
        val t = c.textIndex.cached(ref.key, page) ?: return emptyList()
        if (t.source == 1) {
            return OcrResult.decodeLines(t.lines).filter { it.text.contains(q, true) }.map { toDisplay(page, it.box) }
        }
        val text = nativeText(s, page)
        val idx = TextIndex.findAll(text, q).take(60)
        if (idx.isEmpty()) return emptyList()
        return s.onEngine { d -> idx.flatMap { d.charRects(page, it, q.length) } }.map { toDisplay(page, it) }
    }

    // ---------- OCR of the whole book (powers search and reflow on scans) ----------

    private val _ocrProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val ocrProgress: StateFlow<Pair<Int, Int>?> = _ocrProgress
    private var ocrJob: Job? = null

    fun ocrBook() {
        if (ocrJob?.isActive == true) { ocrJob?.cancel(); _ocrProgress.value = null; return }
        val s = session ?: return
        ocrJob = viewModelScope.launch {
            val w = if (c.lowMemory.value) 1200 else 1600
            for (p in 0 until pageCount) {
                if (!isActive) break
                _ocrProgress.value = p to pageCount
                runCatching { c.textIndex.text(s, p, allowOcr = true, ocrWidth = w) }
            }
            _ocrProgress.value = null
            _message.value = "Text recognition finished. Search and reading mode now work on this book."
        }
    }

    override fun onCleared() {
        searchJob?.cancel(); ocrJob?.cancel(); prefetchJob?.cancel()
        session?.close()
        super.onCleared()
    }

    companion object {
        fun factory(app: Application, ref: DocRef) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ViewerViewModel(app, ref) as T
        }

        fun encodeRects(rects: List<RectF>) = rects.joinToString(";") { r ->
            "%.4f,%.4f,%.4f,%.4f".format(java.util.Locale.ROOT, r.left, r.top, r.right, r.bottom)
        }

        fun decodeRects(s: String): List<RectF> = s.split(';').mapNotNull { part ->
            val n = part.split(',').mapNotNull { it.toFloatOrNull() }
            if (n.size == 4) RectF(n[0], n[1], n[2], n[3]) else null
        }

        fun widthBucket(base: Int, zoom: Float): Int {
            val z = when {
                zoom < 1.25f -> 1f; zoom < 1.9f -> 1.6f; zoom < 2.8f -> 2.4f; else -> 3.5f
            }
            return (base * z).roundToInt()
        }
    }
}
