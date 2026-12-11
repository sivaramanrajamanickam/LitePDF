package app.litepdf.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.litepdf.compress.CompressionLogic
import app.litepdf.container
import app.litepdf.data.Backup
import app.litepdf.data.DocRef
import app.litepdf.tools.PdfTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(onBack: () -> Unit, onOpen: (Uri) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateListOf<Uri>() }

    // Split / extract
    var splitFile by remember { mutableStateOf<Pair<DocRef, Int>?>(null) }
    var splitMode by remember { mutableIntStateOf(0) } // 0 one file, 1 separate files, 2 every N pages
    var rangeText by remember { mutableStateOf("") }
    var everyN by remember { mutableStateOf("10") }
    val splitPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val ref = c.library.resolve(uri)
                val pages = withContext(Dispatchers.IO) { c.engine.open(context, uri, null).use { it.pageCount } }
                splitFile = ref to pages
            }.onFailure { Intents.toast(context, "Can't open: ${it.message}") }
        }
    }

    // Merge
    val mergeList = remember { mutableStateListOf<DocRef>() }
    var mergeName by remember { mutableStateOf("merged_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(Date())) }
    val mergePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch { uris.forEach { u -> runCatching { mergeList += c.library.resolve(u) } } }
    }

    // Backup
    val backupOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { Backup.export(c.db, it) } } }
                .onSuccess { n -> Intents.toast(context, "Backup saved ($n books)") }
                .onFailure { Intents.toast(context, "Backup failed: ${it.message}") }
        }
    }
    val backupIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { Backup.import(c.db, it) } } }
                .onSuccess { n -> Intents.toast(context, "Restored $n books with their progress, bookmarks and notes") }
                .onFailure { Intents.toast(context, "Restore failed: ${it.message}") }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("PDF tools") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            busy?.let { msg -> item { Column { Text(msg); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) } } }
            if (results.isNotEmpty()) item {
                ToolCard("Done", "Saved to Downloads/LitePDF") {
                    results.forEach { u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(u.lastPathSegment ?: u.toString(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { onOpen(u) }) { Text("Open") }
                            TextButton(onClick = { Intents.sharePdf(context, u) }) { Text("Share") }
                        }
                    }
                    TextButton(onClick = { results.clear() }) { Text("Clear") }
                }
            }
            item {
                ToolCard("Split or extract pages", "Take chapters out of a big book, or cut it into parts") {
                    val f = splitFile
                    if (f == null) OutlinedButton(onClick = { splitPicker.launch(arrayOf("application/pdf")) }) { Text("Choose PDF") }
                    else {
                        Text("${f.first.name} · ${f.second} pages", style = MaterialTheme.typography.bodyMedium)
                        listOf("Selected pages into one file", "Each range as its own file", "Every N pages").forEachIndexed { i, label ->
                            Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(splitMode == i, { splitMode = i }); Text(label) }
                        }
                        if (splitMode == 2) OutlinedTextField(everyN, { everyN = it.filter(Char::isDigit).take(4) }, label = { Text("Pages per part") }, singleLine = true)
                        else OutlinedTextField(rangeText, { rangeText = it }, label = { Text("Pages, e.g. 1-12, 40-55, 80") }, singleLine = true)
                        val ranges = when (splitMode) {
                            2 -> everyN.toIntOrNull()?.takeIf { it > 0 }?.let { CompressionLogic.splitEvery(f.second, it) }
                            else -> CompressionLogic.parseRanges(rangeText, f.second)
                        }
                        Row {
                            Button(enabled = ranges != null && busy == null, onClick = {
                                scope.launch {
                                    busy = "Splitting…"
                                    runCatching { PdfTools.extract(context, f.first.uri, f.first.name, ranges!!, single = splitMode == 0) { busy = it } }
                                        .onSuccess { results.addAll(it) }
                                        .onFailure { Intents.toast(context, "Split failed: ${it.message}") }
                                    busy = null
                                }
                            }) { Text(if (splitMode == 2 && ranges != null) "Make ${ranges.size} parts" else "Extract") }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { splitFile = null }) { Text("Change file") }
                        }
                    }
                }
            }
            item {
                ToolCard("Merge PDFs", "Join several files in the order shown") {
                    mergeList.forEachIndexed { i, r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}. ${r.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { if (i > 0) { mergeList.add(i - 1, mergeList.removeAt(i)) } }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.KeyboardArrowUp, "Up") }
                            IconButton(onClick = { if (i < mergeList.size - 1) { mergeList.add(i + 1, mergeList.removeAt(i)) } }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.KeyboardArrowDown, "Down") }
                            IconButton(onClick = { mergeList.removeAt(i) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.Close, "Remove") }
                        }
                    }
                    OutlinedButton(onClick = { mergePicker.launch(arrayOf("application/pdf")) }) { Text("Add PDFs") }
                    if (mergeList.size >= 2) {
                        OutlinedTextField(mergeName, { mergeName = it }, label = { Text("New file name") }, singleLine = true)
                        Button(enabled = busy == null, onClick = {
                            scope.launch {
                                busy = "Merging…"
                                runCatching { PdfTools.merge(context, mergeList.map { it.uri }, mergeName.ifBlank { "merged" }) { busy = it } }
                                    .onSuccess { results += it; mergeList.clear() }
                                    .onFailure { Intents.toast(context, "Merge failed: ${it.message}") }
                                busy = null
                            }
                        }) { Text("Merge ${mergeList.size} files") }
                    }
                }
            }
            item {
                ToolCard("Backup and restore", "Reading progress, bookmarks, highlights, notes and folders in one small file") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { backupOut.launch("LitePDF-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date()) + ".json") }) { Text("Back up") }
                        OutlinedButton(onClick = { backupIn.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) { Text("Restore") }
                    }
                    Text("Tip: save the backup to Google Drive from the file picker to keep it safe.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun ToolCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
