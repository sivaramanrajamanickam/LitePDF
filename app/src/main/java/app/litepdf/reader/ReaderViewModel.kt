package app.litepdf.reader

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.litepdf.compress.SourceFile
import app.litepdf.container
import app.litepdf.data.AnnotationEntity
import app.litepdf.data.BookmarkEntity
import app.litepdf.data.DocRef
import app.litepdf.epub.EpubBook
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.PasswordRequiredException
import app.litepdf.pdf.TextIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class ReaderHit(val section: Int, val paragraph: Int, val snippet: String)

/**
 * Reading mode for both PDFs (page text, OCR for scanned pages) and EPUBs (chapters).
 * A "section" is a PDF page or an EPUB chapter.
 */
class ReaderViewModel(app: Application, val ref: DocRef, private val startPage: Int?) : AndroidViewModel(app) {
    private val c = app.container
    private val db = c.db

    sealed interface State {
        data object Loading : State
        data class Failed(val message: String) : State
        data class Ready(val sections: Int, val titles: List<String>) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state

    private var session: DocSession? = null
    private var epub: EpubBook? = null
    private val paragraphCache = ConcurrentHashMap<Int, List<ReflowText.Paragraph>>()
    private val _ocrBusy = MutableStateFlow<Set<Int>>(emptySet())
    val ocrBusy: StateFlow<Set<Int>> = _ocrBusy

    var initialSection = 0; private set
    var initialParagraph = 0; private set
    var toc: List<Pair<String, Int>> = emptyList(); private set

    val bookmarks: StateFlow<List<BookmarkEntity>> = db.bookmarks().forBook(ref.key).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val annotations: StateFlow<List<AnnotationEntity>> = db.annotations().forBook(ref.key).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val tts = TtsController(app)
    private var playingSection = -1
    private var userStopped = true

    private val _hits = MutableStateFlow<List<ReaderHit>>(emptyList())
    val hits: StateFlow<List<ReaderHit>> = _hits
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching
    private var searchJob: Job? = null
    var query = ""; private set

    init {
        viewModelScope.launch { open() }
        viewModelScope.launch {
            c.settings.flow.collect { s -> tts.configure(s.ttsSpeed, s.ttsVoice) }
        }
        // Continue reading aloud into the next section when one ends.
        viewModelScope.launch {
            combine(tts.speaking, tts.position) { sp, pos -> sp to pos }.collect { (sp, pos) ->
                if (!sp && pos == null && !userStopped && playingSection >= 0) {
                    val next = playingSection + 1
                    val st = _state.value
                    if (st is State.Ready && next < st.sections) play(next, 0) else userStopped = true
                }
            }
        }
    }

    private suspend fun open() {
        try {
            val b = c.library.touch(ref, 0)
            if (ref.isEpub) {
                val book = withContext(Dispatchers.IO) {
                    SourceFile.open(getApplication(), ref.uri).use { EpubBook.open(it.file) }
                }
                epub = book
                book.chapters.forEachIndexed { i, ch -> paragraphCache[i] = ch.paragraphs }
                toc = book.chapters.mapIndexed { i, ch -> ch.title to i }
                db.books().upsert(b.copy(pageCount = book.chapters.size))
                initialSection = (startPage ?: b.lastPage).coerceIn(0, book.chapters.size - 1)
                initialParagraph = if (startPage == null) b.lastParagraph else 0
                _state.value = State.Ready(book.chapters.size, book.chapters.map { it.title })
            } else {
                val doc = withContext(Dispatchers.IO) { c.engine.open(getApplication(), ref.uri, null) }
                val s = DocSession(doc, "reader-${ref.key}") { c.memoryCache.clear() }
                session = s
                toc = s.onEngine { d -> d.toc().map { it.title to it.page } }
                initialSection = (startPage ?: b.lastPage).coerceIn(0, doc.pageCount - 1)
                _state.value = State.Ready(doc.pageCount, (1..doc.pageCount).map { "Page $it" })
            }
        } catch (e: PasswordRequiredException) {
            _state.value = State.Failed("This PDF is password-protected. Open it in the page view first.")
        } catch (e: Throwable) {
            _state.value = State.Failed("Can't open reading mode: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun cachedParagraphs(section: Int): List<ReflowText.Paragraph>? = paragraphCache[section]

    /** Paragraphs of a section; PDF pages without text are OCR'd first. */
    suspend fun paragraphs(section: Int): List<ReflowText.Paragraph> {
        paragraphCache[section]?.let { return it }
        val s = session ?: return emptyList()
        val cached = c.textIndex.cached(ref.key, section)
        val needsOcr = cached == null || (cached.text.isBlank() && cached.source == 0)
        if (needsOcr) _ocrBusy.value = _ocrBusy.value + section
        val t = try {
            c.textIndex.text(s, section, allowOcr = true, ocrWidth = if (c.lowMemory.value) 1200 else 1600)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        } finally {
            _ocrBusy.value = _ocrBusy.value - section
        }
        val list = ReflowText.paragraphs(t?.text.orEmpty())
        paragraphCache[section] = list
        return list
    }

    private var saveJob: Job? = null
    fun onPosition(section: Int, paragraph: Int) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(700)
            db.books().setLastPage(ref.key, section)
            db.books().setLastParagraph(ref.key, paragraph)
        }
    }

    // ---------- Text to speech ----------

    fun play(section: Int, paragraph: Int) {
        viewModelScope.launch {
            val list = paragraphs(section)
            if (list.isEmpty()) {
                val st = _state.value
                if (st is State.Ready && section + 1 < st.sections && !userStopped) { play(section + 1, 0) }
                return@launch
            }
            playingSection = section
            userStopped = false
            tts.play(list.map { it.text }, paragraph)
        }
    }

    fun pause() { userStopped = true; tts.pause() }
    fun resume() { userStopped = false; tts.resume() }
    fun stop() { userStopped = true; playingSection = -1; tts.stop() }
    val currentSpeakingSection get() = playingSection

    // ---------- Search ----------

    fun search(q: String) {
        searchJob?.cancel()
        query = q.trim()
        if (query.length < 2) { _hits.value = emptyList(); return }
        val st = _state.value as? State.Ready ?: return
        searchJob = viewModelScope.launch {
            _searching.value = true
            val out = ArrayList<ReaderHit>()
            for (sec in 0 until st.sections) {
                if (!isActive) break
                val paras = paragraphCache[sec] ?: session?.let { s ->
                    // Search uses text we already have (native or OCR); it doesn't OCR the whole book.
                    val t = c.textIndex.text(s, sec, allowOcr = false)
                    ReflowText.paragraphs(t.text).also { if (t.text.isNotBlank()) paragraphCache[sec] = it }
                } ?: emptyList()
                paras.forEachIndexed { pi, p ->
                    val i = p.text.indexOf(query, ignoreCase = true)
                    if (i >= 0) out += ReaderHit(sec, pi, TextIndex.snippet(p.text, i, query.length))
                }
                if (sec % 20 == 19) _hits.value = out.toList()
            }
            _hits.value = out.toList()
            _searching.value = false
        }
    }

    fun clearSearch() { searchJob?.cancel(); query = ""; _hits.value = emptyList(); _searching.value = false }

    // ---------- Notes ----------

    fun annotateParagraph(section: Int, paragraph: Int, kind: String, note: String = "", color: Long = 0xFFFFE066) = viewModelScope.launch {
        val text = paragraphCache[section]?.getOrNull(paragraph)?.text ?: return@launch
        db.annotations().insert(AnnotationEntity(
            bookKey = ref.key, page = section, space = 1, kind = kind, color = color,
            startChar = paragraph, endChar = paragraph, text = text.take(600), note = note,
        ))
    }

    fun deleteAnnotation(id: Long) = viewModelScope.launch { db.annotations().delete(id) }

    fun toggleBookmark(section: Int, title: String) = viewModelScope.launch {
        if (bookmarks.value.any { it.page == section }) db.bookmarks().deleteAt(ref.key, section)
        else db.bookmarks().insert(BookmarkEntity(bookKey = ref.key, page = section, title = title))
    }

    override fun onCleared() {
        tts.shutdown()
        session?.close()
        super.onCleared()
    }

    companion object {
        fun factory(app: Application, ref: DocRef, startPage: Int?) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ReaderViewModel(app, ref, startPage) as T
        }
    }
}
