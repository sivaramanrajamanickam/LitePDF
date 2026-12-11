package app.litepdf.ui

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.litepdf.BuildConfig
import app.litepdf.compress.CompressionLogic
import app.litepdf.compress.Preset
import app.litepdf.container
import app.litepdf.data.ReaderFont
import app.litepdf.data.Settings
import app.litepdf.data.ThemeMode
import app.litepdf.data.TriState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val s by c.settings.flow.collectAsState(initial = Settings())
    fun update(f: (Settings) -> Settings) = scope.launch { c.settings.update(f) }
    var cacheBytes by remember { mutableLongStateOf(-1L) }
    var showLicenses by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf<List<String>>(emptyList()) }
    var voicePicker by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) voices = runCatching { tts?.voices?.filter { !it.isNetworkConnectionRequired }?.map { it.name }?.sorted() }.getOrNull().orEmpty()
        }
        scope.launch { cacheBytes = withContext(Dispatchers.IO) { c.diskThumbs.totalBytes() } }
        onDispose { tts?.shutdown() }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Group("Look") {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Chips(ThemeMode.entries.map { it to it.name.lowercase().replaceFirstChar(Char::uppercase) }, s.theme) { v -> update { it.copy(theme = v) } }
                ToggleRow("Dark pages in dark theme", "Inverts page colours for night reading", s.nightPages) { v -> update { it.copy(nightPages = v) } }
                ToggleRow("Keep screen on while reading", null, s.keepScreenOn) { v -> update { it.copy(keepScreenOn = v) } }
            }
            Group("Performance") {
                Text("Low-memory mode", style = MaterialTheme.typography.labelLarge)
                Chips(listOf(TriState.AUTO to "Auto", TriState.ON to "On", TriState.OFF to "Off"), s.lowMemoryMode) { v -> update { it.copy(lowMemoryMode = v) } }
                Text(
                    "Smaller page cache, lower render resolution and smaller work chunks. " +
                        "This phone looks like a ${if (c.deviceIsLowRam) "low-memory" else "normal"} device, so Auto means ${if (c.deviceIsLowRam) "On" else "Off"}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Thumbnail cache limit: ${s.cacheSizeMb} MB", style = MaterialTheme.typography.labelLarge)
                var cache by remember(s.cacheSizeMb) { mutableStateOf(s.cacheSizeMb.toFloat()) }
                Slider(cache, { cache = it }, onValueChangeFinished = { update { it.copy(cacheSizeMb = (cache / 25).toInt() * 25) } }, valueRange = 25f..1000f)
                Row {
                    Text("In use: ${if (cacheBytes < 0) "…" else CompressionLogic.humanBytes(cacheBytes)} · memory cache ${c.memoryCache.maxBytes / 1048576} MB",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { c.diskThumbs.clearAll() }
                            c.memoryCache.clear(); cacheBytes = 0
                        }
                    }) { Text("Clear") }
                }
            }
            Group("Compression") {
                Text("Default preset", style = MaterialTheme.typography.labelLarge)
                Chips(Preset.entries.filter { it != Preset.CUSTOM }.map { it to it.label }, s.defaultPreset) { v -> update { it.copy(defaultPreset = v) } }
            }
            Group("Reading mode") {
                Chips(ReaderFont.entries.map { it to it.label }, s.readerFont) { v -> update { it.copy(readerFont = v) } }
                Text("Font size ${s.readerFontSize.toInt()}", style = MaterialTheme.typography.labelLarge)
                var size by remember(s.readerFontSize) { mutableStateOf(s.readerFontSize) }
                Slider(size, { size = it }, onValueChangeFinished = { update { it.copy(readerFontSize = size) } }, valueRange = 12f..34f)
                Text("Line spacing ${"%.1f".format(s.readerLineSpacing)}", style = MaterialTheme.typography.labelLarge)
                var ls by remember(s.readerLineSpacing) { mutableStateOf(s.readerLineSpacing) }
                Slider(ls, { ls = it }, onValueChangeFinished = { update { it.copy(readerLineSpacing = ls) } }, valueRange = 1.1f..2.2f)
            }
            Group("Read aloud") {
                Text("Speed ${"%.1f".format(s.ttsSpeed)}×", style = MaterialTheme.typography.labelLarge)
                var sp by remember(s.ttsSpeed) { mutableStateOf(s.ttsSpeed) }
                Slider(sp, { sp = it }, onValueChangeFinished = { update { it.copy(ttsSpeed = (sp * 10).toInt() / 10f) } }, valueRange = 0.5f..2.5f)
                Row(Modifier.fillMaxWidth().clickable { voicePicker = true }.padding(vertical = 6.dp)) {
                    Text("Voice", Modifier.weight(1f))
                    Text(s.ttsVoice.ifEmpty { "System default" }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
            }
            Group("About") {
                Text("LitePDF ${BuildConfig.VERSION_NAME} · engine: ${c.engine.name}", style = MaterialTheme.typography.bodyMedium)
                Text("Works fully offline. No internet permission, no tracking, nothing collected.", style = MaterialTheme.typography.bodySmall)
                Row {
                    OutlinedButton(onClick = { showPrivacy = true }) { Text("Privacy") }
                    TextButton(onClick = { showLicenses = true }) { Text("Open-source licenses") }
                }
            }
        }
    }

    if (voicePicker) AlertDialog(
        onDismissRequest = { voicePicker = false },
        title = { Text("Voice") },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                item { Text("System default", Modifier.fillMaxWidth().clickable { update { it.copy(ttsVoice = "") }; voicePicker = false }.padding(10.dp)) }
                items(voices) { v -> Text(v, Modifier.fillMaxWidth().clickable { update { it.copy(ttsVoice = v) }; voicePicker = false }.padding(10.dp), style = MaterialTheme.typography.bodySmall) }
                if (voices.isEmpty()) item { Text("No offline voices found. Install a text-to-speech engine and voice data in Android settings.", style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { voicePicker = false }) { Text("Close") } },
    )
    if (showPrivacy) InfoDialog("Privacy", PRIVACY) { showPrivacy = false }
    if (showLicenses) InfoDialog("Open-source licenses", LICENSES) { showLicenses = false }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun <T> Chips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(label) }) }
    }
}

@Composable
private fun InfoDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(text, style = MaterialTheme.typography.bodySmall) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private const val PRIVACY = """LitePDF works entirely on your phone.

• No internet: the app does not even request the internet permission.
• No accounts, ads, analytics or tracking.
• Your files are only read when you open them, and originals are never changed. Compressed copies, split parts and merged files are saved as new files in Downloads/LitePDF.
• Reading progress, bookmarks, highlights, notes and recognized text are stored in the app's private storage. A backup file is only created when you ask for one, and it goes where you choose.
• Text recognition (OCR) runs on the device with Google ML Kit's bundled model.
• "Define" and "Translate" hand the selected words to another app you pick, such as a dictionary or Google Translate. That app's own privacy policy applies.
• Uninstalling LitePDF deletes all of its private data."""

private const val LICENSES = """PDFium (via io.legere:pdfiumandroid): BSD-3-Clause / Apache-2.0
PdfBox-Android (com.tom-roush): Apache-2.0
Google ML Kit Text Recognition: ML Kit Terms of Service
jsoup: MIT
AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines: Apache-2.0
qpdf (optional build): Apache-2.0
MuPDF (optional "mupdf" build flavor only): AGPL-3.0. The standard LitePDF build does not contain MuPDF."""
