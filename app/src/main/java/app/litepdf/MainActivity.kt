package app.litepdf

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import app.litepdf.data.DocRef
import app.litepdf.data.Settings
import app.litepdf.reader.ReaderScreen
import app.litepdf.ui.BenchmarkScreen
import app.litepdf.ui.CompressScreen
import app.litepdf.ui.CrashScreen
import app.litepdf.ui.HomeScreen
import app.litepdf.ui.Intents
import app.litepdf.ui.LitePdfTheme
import app.litepdf.ui.SettingsScreen
import app.litepdf.ui.ToolsScreen
import app.litepdf.ui.viewer.ViewerScreen
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Viewer(val ref: DocRef) : Screen
    data class Reader(val ref: DocRef, val page: Int?) : Screen
    data class Compress(val uris: List<Uri>, val showJobs: Boolean = false) : Screen
    data object Tools : Screen
    data class Benchmark(val original: Uri?, val compressed: Uri?) : Screen
    data object Settings : Screen
    data class Crash(val report: String) : Screen
}

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Screen>(Screen.Home)
    private var shareChoice by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val crash = LitePdfApp.crashFile(this)
        if (crash.exists()) {
            val report = runCatching { crash.readText() }.getOrDefault("")
            crash.delete()
            if (report.isNotBlank()) stack.add(Screen.Crash(report))
        }
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val settings by container.settings.flow.collectAsState(initial = Settings())
            LitePdfTheme(settings.theme) {
                Root()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else finish() }

    @Composable
    private fun Root() {
        val top = stack.last()
        BackHandler(enabled = stack.size > 1) { pop() }
        when (top) {
            Screen.Home -> HomeScreen(
                onOpen = { uri -> openDocument(uri) },
                onCompress = { push(Screen.Compress(it)) },
                onJobs = { push(Screen.Compress(emptyList(), showJobs = true)) },
                onTools = { push(Screen.Tools) },
                onBenchmark = { push(Screen.Benchmark(null, null)) },
                onSettings = { push(Screen.Settings) },
                onReflow = { ref -> push(Screen.Reader(ref, null)) },
            )
            is Screen.Viewer -> ViewerScreen(
                ref = top.ref, onBack = { pop() },
                onReflow = { page -> push(Screen.Reader(top.ref, page)) },
                onCompress = { push(Screen.Compress(listOf(top.ref.uri))) },
                onBenchmark = { push(Screen.Benchmark(top.ref.uri, null)) },
            )
            is Screen.Reader -> ReaderScreen(
                ref = top.ref, startPage = top.page, onBack = { pop() },
                onOpenPages = if (top.ref.isEpub) null else { page ->
                    // Return to the page view if we came from it; otherwise open it.
                    val prev = stack.getOrNull(stack.lastIndex - 1)
                    if (prev is Screen.Viewer && prev.ref.key == top.ref.key) {
                        lifecycleScope.launch { container.db.books().setLastPage(top.ref.key, page) }
                        pop()
                    } else push(Screen.Viewer(top.ref))
                },
            )
            is Screen.Compress -> CompressScreen(
                initial = top.uris, jobsFirst = top.showJobs, onBack = { pop() },
                onOpenResult = { uri -> openDocument(uri) },
                onBenchmark = { a, b -> push(Screen.Benchmark(a, b)) },
            )
            Screen.Tools -> ToolsScreen(onBack = { pop() }, onOpen = { openDocument(it) })
            is Screen.Benchmark -> BenchmarkScreen(top.original, top.compressed, onBack = { pop() })
            Screen.Settings -> SettingsScreen(onBack = { pop() })
            is Screen.Crash -> CrashScreen(top.report, onClose = { pop() })
        }

        shareChoice?.let { uri ->
            AlertDialog(
                onDismissRequest = { shareChoice = null },
                title = { Text("Shared PDF") },
                text = { Text("What would you like to do with it?") },
                confirmButton = { TextButton(onClick = { shareChoice = null; openDocument(uri) }) { Text("Read") } },
                dismissButton = { TextButton(onClick = { shareChoice = null; push(Screen.Compress(listOf(uri))) }) { Text("Compress") } },
            )
        }
    }

    fun openDocument(uri: Uri) {
        lifecycleScope.launch {
            try {
                container.library.persist(uri)
                val ref = container.library.resolve(uri)
                push(if (ref.isEpub) Screen.Reader(ref, null) else Screen.Viewer(ref))
            } catch (e: Exception) {
                Intents.toast(this@MainActivity, "Can't open this file: ${e.message ?: "it may have been moved or deleted"}")
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_JOBS, false)) {
            push(Screen.Compress(emptyList(), showJobs = true)); return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { openDocument(it) }
            Intent.ACTION_SEND -> {
                val uri = intent.streamUri() ?: return
                val type = intent.type ?: contentResolver.getType(uri)
                if (type == "application/epub+zip") openDocument(uri) else shareChoice = uri
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = intent.streamUris()
                if (uris.isNotEmpty()) push(Screen.Compress(uris))
            }
        }
        askNotificationPermission()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.streamUri(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun Intent.streamUris(): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else getParcelableArrayListExtra(Intent.EXTRA_STREAM))
            ?.toList().orEmpty()

    companion object {
        const val EXTRA_OPEN_JOBS = "open_jobs"
    }
}
