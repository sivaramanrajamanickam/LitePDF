package app.litepdf.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.litepdf.compress.CompressOptions
import app.litepdf.compress.CompressWorker
import app.litepdf.compress.CompressionLogic
import app.litepdf.compress.KeepTextCompressor
import app.litepdf.compress.Mode
import app.litepdf.compress.Preset
import app.litepdf.compress.Qpdf
import app.litepdf.compress.ScannedCompressor
import app.litepdf.compress.SourceFile
import app.litepdf.container
import app.litepdf.data.DocRef
import app.litepdf.pdf.DocSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class PickedFile(val ref: DocRef, val pages: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressScreen(
    initial: List<Uri>, jobsFirst: Boolean, onBack: () -> Unit,
    onOpenResult: (Uri) -> Unit, onBenchmark: (Uri?, Uri?) -> Unit,
) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val settings by c.settings.flow.collectAsState(initial = null)
    val files = remember { mutableStateListOf<PickedFile>() }
    var loadingFiles by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(Mode.KEEP_TEXT) }
    var preset by remember { mutableStateOf<Preset?>(null) }
    var dpi by remember { mutableStateOf(130f) }
    var quality by remember { mutableStateOf(70f) }
    var smart by remember { mutableStateOf(true) }
    var gray by remember { mutableStateOf(true) }
    var bw by remember { mutableStateOf(true) }
    var ocr by remember { mutableStateOf(false) }
    var useRange by remember { mutableStateOf(false) }
    var rangeText by remember { mutableStateOf("") }
    var optimize by remember { mutableStateOf(false) }
    var estimate by remember { mutableStateOf<String?>(null) }
    var estimating by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val listState = rememberLazyListState()

    // Default preset from settings.
    LaunchedEffect(settings?.defaultPreset) {
        val p = settings?.defaultPreset ?: return@LaunchedEffect
        if (preset == null) { preset = p; dpi = p.dpi.toFloat(); quality = p.quality.toFloat() }
    }

    suspend fun addUris(uris: List<Uri>) {
        loadingFiles = true
        for (u in uris) {
            runCatching {
                c.library.persist(u)
                val ref = c.library.resolve(u)
                if (ref.isEpub) error("EPUB files can't be compressed")
                if (files.any { it.ref.key == ref.key }) return@runCatching
                val pages = withContext(Dispatchers.IO) { runCatching { c.engine.open(context, u, null).use { it.pageCount } }.getOrDefault(0) }
                files += PickedFile(ref, pages)
            }.onFailure { Intents.toast(context, it.message ?: "Can't add that file") }
        }
        loadingFiles = false
        estimate = null
    }

    LaunchedEffect(Unit) { if (initial.isNotEmpty()) addUris(initial); if (jobsFirst) listState.scrollToItem(20) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> scope.launch { addUris(uris) } }

    val ranges = if (useRange && files.size == 1) CompressionLogic.parseRanges(rangeText, files[0].pages.coerceAtLeast(1)) else null
    val rangeError = useRange && files.size == 1 && (ranges == null || ranges.size != 1)
    fun options(): CompressOptions = CompressOptions(
        mode = mode, dpi = dpi.toInt(), quality = quality.toInt(), smart = smart, allowGray = gray, allowBw = bw,
        ocr = ocr && mode == Mode.SCANNED, range = ranges?.singleOrNull(), optimizeStructure = optimize && Qpdf.available,
    )

    val jobs by WorkManager.getInstance(context).getWorkInfosByTagFlow(CompressWorker.TAG).collectAsState(initial = emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart compressor") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Section("Files") {
                    if (files.isEmpty() && !loadingFiles) Text("Pick one or more PDFs. Several files are compressed one after another.", style = MaterialTheme.typography.bodySmall)
                    files.forEach { f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.ref.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text("${CompressionLogic.humanBytes(f.ref.size)} · ${f.pages} pages", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { files.remove(f); estimate = null }) { Icon(Icons.Filled.Close, "Remove") }
                        }
                    }
                    if (loadingFiles) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                        Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add PDFs")
                    }
                }
            }
            item {
                Section("Mode") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(mode == Mode.KEEP_TEXT, { mode = Mode.KEEP_TEXT; estimate = null }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Keep text") }
                        SegmentedButton(mode == Mode.SCANNED, { mode = Mode.SCANNED; estimate = null }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Scanned book") }
                    }
                    Text(
                        if (mode == Mode.KEEP_TEXT) "Shrinks the pictures inside the PDF and removes waste. Text stays sharp and selectable. Best for textbooks and e-books."
                        else "Re-draws every page as a light image (colour, gray or black & white). Best for scanned books and photos of pages. Add OCR to keep it searchable.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section("Quality") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Preset.entries.toList()) { p ->
                            FilterChip(preset == p, {
                                preset = p
                                if (p != Preset.CUSTOM) { dpi = p.dpi.toFloat(); quality = p.quality.toFloat() }
                                estimate = null
                            }, label = { Text(if (p == Preset.CUSTOM) p.label else "${p.label} · ${p.dpi} dpi") })
                        }
                    }
                    if (preset == Preset.CUSTOM) {
                        Text("Resolution ${dpi.toInt()} DPI", style = MaterialTheme.typography.labelLarge)
                        Slider(dpi, { dpi = it; estimate = null }, valueRange = 72f..300f)
                        Text("JPEG quality ${quality.toInt()}", style = MaterialTheme.typography.labelLarge)
                        Slider(quality, { quality = it; estimate = null }, valueRange = 30f..95f)
                    }
                    ToggleRow("Smart per-page decisions", "Keeps photos and diagrams sharper, squeezes plain text harder", smart) { smart = it; estimate = null }
                    if (mode == Mode.SCANNED) {
                        ToggleRow("Gray for pages without colour", null, gray) { gray = it; estimate = null }
                        ToggleRow("Black & white for plain text pages", "Smallest result for typed text", bw) { bw = it; estimate = null }
                        ToggleRow("Add searchable text (OCR)", "On-device text recognition, slower. Also powers search and reading mode.", ocr) { ocr = it }
                    }
                }
            }
            item {
                Section("Pages and extras") {
                    ToggleRow("Only some pages", if (files.size > 1) "Available when one file is selected" else "e.g. 40-120; other pages are kept as they are", useRange && files.size == 1) {
                        useRange = it; estimate = null
                    }
                    if (useRange && files.size == 1) {
                        OutlinedTextField(rangeText, { rangeText = it; estimate = null }, label = { Text("Page range (1–${files[0].pages})") },
                            isError = rangeError, supportingText = { if (rangeError) Text("Enter one range like 40-120") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), singleLine = true)
                    }
                    ToggleRow(
                        "Optimize structure (qpdf)",
                        if (Qpdf.available) "Linearizes and packs objects so the file opens faster" else "Not included in this build. See README.",
                        optimize && Qpdf.available, enabled = Qpdf.available,
                    ) { optimize = it }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Estimated result", style = MaterialTheme.typography.labelLarge)
                                Text(estimate ?: if (estimating) "Measuring…" else "Tap Estimate to preview the size", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(enabled = files.isNotEmpty() && !estimating && !rangeError, onClick = {
                                estimating = true
                                scope.launch {
                                    estimate = runCatching { estimateAll(context, files.map { it.ref }, options()) }.getOrElse { "Couldn't estimate: ${it.message}" }
                                    estimating = false
                                }
                            }) { Text("Estimate") }
                        }
                        if (estimating) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        preparing?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Button(
                            enabled = files.isNotEmpty() && !rangeError && preparing == null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val opts = options()
                                scope.launch {
                                    for (f in files.toList()) {
                                        preparing = "Preparing ${f.ref.name}…"
                                        val uri = runCatching { ensureReadableLater(context, f.ref) }.getOrElse {
                                            Intents.toast(context, "Can't read ${f.ref.name}: ${it.message}"); null
                                        } ?: continue
                                        CompressWorker.enqueue(context, uri, f.ref.name, opts, bookKey = f.ref.key)
                                    }
                                    preparing = null
                                    files.clear(); estimate = null
                                    listState.animateScrollToItem(5)
                                }
                            },
                        ) { Text(if (files.size > 1) "Compress ${files.size} files" else "Compress") }
                        Text("Saved as <name>_lite.pdf in Downloads/LitePDF. Your original is never changed.", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Jobs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (jobs.any { it.state.isFinished }) TextButton(onClick = { WorkManager.getInstance(context).pruneWork() }) { Text("Clear finished") }
                }
            }
            if (jobs.isEmpty()) item { Text("No compressions yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(jobs.sortedBy { if (it.state.isFinished) 1 else 0 }, key = { it.id }) { job ->
                JobCard(job, onOpen = onOpenResult, onBenchmark = onBenchmark, onPreview = { a, b -> preview = a to b })
            }
        }
    }

    preview?.let { (a, b) -> PreviewDialog(a, b) { preview = null } }
}

/** Share-sheet uris may stop working once the sharing app is closed, so keep a private copy for the background job. */
private suspend fun ensureReadableLater(context: android.content.Context, ref: DocRef): Uri = withContext(Dispatchers.IO) {
    if (ref.uri.scheme == "file" || context.container.library.persist(ref.uri)) return@withContext ref.uri
    val persisted = context.contentResolver.persistedUriPermissions.any { it.uri == ref.uri && it.isReadPermission }
    if (persisted) return@withContext ref.uri
    val dir = File(context.filesDir, "incoming").apply { mkdirs() }
    val dest = File(dir, "${ref.key}.pdf")
    if (!dest.exists() || dest.length() != ref.size) {
        context.contentResolver.openInputStream(ref.uri)!!.use { input -> dest.outputStream().use { input.copyTo(it, 1 shl 16) } }
    }
    Uri.fromFile(dest)
}

private suspend fun estimateAll(context: android.content.Context, refs: List<DocRef>, o: CompressOptions): String = withContext(Dispatchers.IO) {
    val c = context.container
    c.ensurePdfBox()
    var before = 0L; var after = 0L
    for (r in refs) {
        before += r.size
        after += when (o.mode) {
            Mode.KEEP_TEXT -> SourceFile.open(context, r.uri).use { KeepTextCompressor.estimate(it.file, null, o) }
            Mode.SCANNED -> {
                val s = DocSession(c.engine.open(context, r.uri, null), "est")
                try { ScannedCompressor(o, c.lowMemory.value, { _, _, _ -> }).estimate(s, r.size) } finally { s.close() }
            }
        }
    }
    after = minOf(after, before)
    "≈ ${CompressionLogic.humanBytes(before)} → ${CompressionLogic.humanBytes(after)} (−${CompressionLogic.savedPercent(before, after)}%)"
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            subtitle?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
private fun JobCard(job: WorkInfo, onOpen: (Uri) -> Unit, onBenchmark: (Uri?, Uri?) -> Unit, onPreview: (String, String) -> Unit) {
    val context = LocalContext.current
    val out = job.outputData
    val prog = job.progress
    val name = out.getString(CompressWorker.K_NAME) ?: prog.getString(CompressWorker.K_NAME) ?: "PDF"
    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when (job.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                    Text("Waiting…", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { WorkManager.getInstance(context).cancelWorkById(job.id) }) { Text("Cancel") }
                }
                WorkInfo.State.RUNNING -> {
                    val pct = prog.getInt(CompressWorker.P_PCT, 0)
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$pct% · ${prog.getString(CompressWorker.P_MSG) ?: "Working…"}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { WorkManager.getInstance(context).cancelWorkById(job.id) }) { Text("Cancel") }
                    }
                }
                WorkInfo.State.SUCCEEDED -> {
                    val before = out.getLong(CompressWorker.R_BEFORE, 0); val after = out.getLong(CompressWorker.R_AFTER, 0)
                    if (out.getBoolean(CompressWorker.R_ALREADY_SMALL, false)) {
                        Text(out.getString(CompressWorker.R_NOTES) ?: "", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${CompressionLogic.humanBytes(before)} → ${CompressionLogic.humanBytes(after)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Mint).padding(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("−${CompressionLogic.savedPercent(before, after)}%", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        val verdict = out.getString(CompressWorker.R_VERDICT).orEmpty()
                        when (verdict) {
                            "TOO_BLURRY" -> Warn("Quality check: some pages look noticeably blurry. Try the High quality preset or a higher DPI.")
                            "SOFTER" -> Warn("Quality check: pages are a bit softer than the original. Compare the preview to decide.", mild = true)
                            "GOOD" -> Text("✓ Quality check passed", color = Mint, style = MaterialTheme.typography.labelLarge)
                        }
                        out.getString(CompressWorker.R_NOTES)?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        val outUri = out.getString(CompressWorker.R_OUT_URI)?.let(Uri::parse)
                        Text("Saved to Downloads/LitePDF/${out.getString(CompressWorker.R_OUT_NAME) ?: ""}", style = MaterialTheme.typography.labelSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (outUri != null) {
                                item { AssistChip(onClick = { onOpen(outUri) }, label = { Text("Open") }) }
                                item { AssistChip(onClick = { Intents.sharePdf(context, outUri) }, label = { Text("Share") }) }
                            }
                            val a = out.getString(CompressWorker.R_PREVIEW_BEFORE); val b = out.getString(CompressWorker.R_PREVIEW_AFTER)
                            if (a != null && b != null) item { AssistChip(onClick = { onPreview(a, b) }, label = { Text("Compare page") }) }
                            if (outUri != null) item { AssistChip(onClick = { onBenchmark(null, outUri) }, label = { Text("Speed test") }) }
                        }
                    }
                }
                WorkInfo.State.FAILED -> Warn(out.getString(CompressWorker.R_ERROR) ?: "Compression failed")
                WorkInfo.State.CANCELLED -> Text("Cancelled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Warn(text: String, mild: Boolean = false) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Warning, null, tint = if (mild) Amber else MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PreviewDialog(before: String, after: String, onDismiss: () -> Unit) {
    var showAfter by remember { mutableStateOf(true) }
    val a by produceState<android.graphics.Bitmap?>(null, before) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(before) } }
    val b by produceState<android.graphics.Bitmap?>(null, after) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(after) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Before and after") },
        text = {
            Column {
                Text("Centre of a sample page at reading zoom. Tap the picture to switch.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Original" to a, "Compressed" to b).forEach { (label, bmp) ->
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            bmp?.let { Image(it.asImageBitmap(), label, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clickable { showAfter = !showAfter }) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Large view: ${if (showAfter) "Compressed" else "Original"}", style = MaterialTheme.typography.labelMedium)
                (if (showAfter) b else a)?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clickable { showAfter = !showAfter }) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
