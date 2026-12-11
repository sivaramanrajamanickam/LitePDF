package app.litepdf

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import app.litepdf.data.AppDb
import app.litepdf.data.Library
import app.litepdf.data.SettingsStore
import app.litepdf.pdf.DiskThumbCache
import app.litepdf.pdf.EngineFactory
import app.litepdf.pdf.MemoryPageCache
import app.litepdf.pdf.PdfEngine
import app.litepdf.pdf.TextIndex
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Manual dependency injection: one instance of each long-lived service. */
class AppContainer(val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDb by lazy { AppDb.build(app) }
    val settings = SettingsStore(app)
    val library: Library by lazy { Library(app, db) }
    val engine: PdfEngine by lazy { EngineFactory.create(app) }
    val textIndex: TextIndex by lazy { TextIndex(db) }

    /** Phones with little RAM (like 2-3 GB devices) get the low-memory profile automatically. */
    val deviceIsLowRam: Boolean by lazy {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        am.isLowRamDevice || info.totalMem < 3L * 1024 * 1024 * 1024 || Runtime.getRuntime().maxMemory() < 200L * 1024 * 1024
    }

    val lowMemory = settings.flow.map { it.lowMemoryMode.resolve(deviceIsLowRam) }
        .stateIn(scope, SharingStarted.Eagerly, deviceIsLowRam)

    val memoryCache: MemoryPageCache by lazy { MemoryPageCache { lowMemory.value } }
    val diskThumbs: DiskThumbCache by lazy { DiskThumbCache(app) }

    @Volatile private var pdfBoxReady = false
    fun ensurePdfBox() {
        if (!pdfBoxReady) synchronized(this) {
            if (!pdfBoxReady) { PDFBoxResourceLoader.init(app); pdfBoxReady = true }
        }
    }

    init {
        scope.launch {
            settings.flow.collect { s -> diskThumbs.maxBytes = s.cacheSizeMb.toLong() * 1024 * 1024 }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) memoryCache.trimToHalf()
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE) memoryCache.clear()
    }
}
