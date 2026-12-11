package app.litepdf.ui.viewer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.litepdf.data.AnnotationEntity
import app.litepdf.data.Backup
import app.litepdf.data.DocRef
import app.litepdf.pdf.Margins
import app.litepdf.ui.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsSheet(vm: ViewerViewModel, ref: DocRef, currentPage: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    val toc by vm.toc.collectAsState()
    val bookmarks by vm.bookmarks.collectAsState()
    val notes by vm.annotations.collectAsState()
    var tab by remember { mutableIntStateOf(if (toc.isEmpty()) 1 else 0) }
    var editing by remember { mutableStateOf<AnnotationEntity?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)!!.use {
                        it.write(Backup.annotationsMarkdown(ref.name, notes, bookmarks).toByteArray())
                    }
                }
            }.onSuccess { Intents.toast(context, "Notes exported") }
                .onFailure { Intents.toast(context, "Couldn't export: ${it.message}") }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        TabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Contents") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Bookmarks (${bookmarks.size})") })
            Tab(tab == 2, { tab = 2 }, text = { Text("Notes (${notes.size})") })
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 560.dp)) {
            when (tab) {
                0 -> if (toc.isEmpty()) Empty("This PDF has no table of contents. Use bookmarks to mark chapters yourself.")
                else LazyColumn {
                    items(toc) { e ->
                        val here = e.page <= currentPage && (toc.firstOrNull { it.page > e.page }?.page ?: Int.MAX_VALUE) > currentPage
                        Row(
                            Modifier.fillMaxWidth().clickable { onGo(e.page) }
                                .padding(start = (16 + e.depth * 16).dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(e.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (e.depth == 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text("${e.page + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                1 -> if (bookmarks.isEmpty()) Empty("No bookmarks yet. Tap the bookmark icon at the top to save a page.")
                else LazyColumn {
                    items(bookmarks, key = { it.id }) { b ->
                        Row(Modifier.fillMaxWidth().clickable { onGo(b.page) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(b.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Page ${b.page + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { vm.deleteBookmark(b.id) }) { Icon(Icons.Filled.Delete, "Delete bookmark") }
                        }
                    }
                }
                else -> Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { exporter.launch(ref.name.substringBeforeLast('.') + " - notes.md") }) { Text("Export notes") }
                    }
                    if (notes.isEmpty()) Empty("Long-press text on a page to highlight, underline or add a note. Notes are kept in LitePDF, the PDF itself is never changed.")
                    else LazyColumn {
                        items(notes, key = { it.id }) { a ->
                            Row(Modifier.fillMaxWidth().clickable { onGo(a.page) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.padding(end = 10.dp).heightIn(min = 36.dp).padding(2.dp)) {
                                    Text("▍", color = Color(a.color.toInt()), style = MaterialTheme.typography.headlineSmall)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text((if (a.space == 0) "Page " else "Reading mode · section ") + "${a.page + 1} · ${a.kind.lowercase()}",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(a.text, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    if (a.note.isNotBlank()) Text("📝 ${a.note}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { editing = a }) { Icon(Icons.Filled.Edit, "Edit note") }
                                IconButton(onClick = { vm.deleteAnnotation(a.id) }) { Icon(Icons.Filled.Delete, "Delete") }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { a ->
        NoteDialog(a.note, onDismiss = { editing = null }) { vm.editNote(a.id, it); editing = null }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun CropDialog(vm: ViewerViewModel, onDismiss: () -> Unit) {
    val crop by vm.crop.collectAsState()
    val original = remember { crop }
    var mode by remember { mutableIntStateOf(crop.first) }
    var m by remember { mutableStateOf(if (crop.first == 3) crop.second else Margins(0.05f, 0.05f, 0.05f, 0.05f)) }
    AlertDialog(
        onDismissRequest = { vm.setCrop(original.first, original.second); onDismiss() },
        title = { Text("Trim margins") },
        text = {
            Column {
                listOf(0 to "Off", 1 to "Auto, same for every page", 2 to "Auto, page by page", 3 to "Manual").forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clickable { mode = v; if (v == 3) vm.previewManual(m) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mode == v, { mode = v; if (v == 3) vm.previewManual(m) })
                        Text(label)
                    }
                }
                if (mode == 3) {
                    Spacer(Modifier.height(8.dp))
                    MarginSlider("Left", m.l) { m = m.copy(l = it); vm.previewManual(m) }
                    MarginSlider("Right", m.r) { m = m.copy(r = it); vm.previewManual(m) }
                    MarginSlider("Top", m.t) { m = m.copy(t = it); vm.previewManual(m) }
                    MarginSlider("Bottom", m.b) { m = m.copy(b = it); vm.previewManual(m) }
                }
                if (mode == 2) Text("Each page is measured when it is first shown, so page heights may adjust as you scroll.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.setCrop(mode, m); onDismiss() }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = { vm.setCrop(original.first, original.second); onDismiss() }) { Text("Cancel") } },
    )
}

@Composable
private fun MarginSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ${(value * 100).toInt()}%", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value, onChange, valueRange = 0f..0.3f, modifier = Modifier.weight(1f))
    }
}

@Composable
fun FilterRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(o) }) }
    }
}
