package app.litepdf.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.litepdf.compress.CompressionLogic
import app.litepdf.container
import app.litepdf.data.BookEntity
import app.litepdf.data.DocRef
import app.litepdf.data.FolderEntity
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onOpen: (Uri) -> Unit,
    onCompress: (List<Uri>) -> Unit,
    onJobs: () -> Unit,
    onTools: () -> Unit,
    onBenchmark: () -> Unit,
    onSettings: () -> Unit,
    onReflow: (DocRef) -> Unit,
) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val books by c.db.books().all().collectAsState(initial = emptyList())
    val folders by c.db.folders().all().collectAsState(initial = emptyList())
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf("") }
    var options by remember { mutableStateOf<BookEntity?>(null) }
    var newFolder by remember { mutableStateOf(false) }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onOpen) }
    val compressPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) onCompress(uris) }

    fun open(b: BookEntity) {
        val uri = Uri.parse(b.uri)
        if (!c.library.canRead(uri)) {
            Intents.toast(context, "LitePDF lost access to \"${b.name}\" (moved, deleted, or opened from a share). Open it again with Open file.")
            return
        }
        onOpen(uri)
    }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            Box(
                Modifier.fillMaxWidth()
                    .background(Brush.linearGradient(listOf(Indigo, Color(0xFF8A5BE0), Coral)))
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 22.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LitePDF", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White) }
                    }
                    Text("Heavy books, light on your phone.", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard("Open file", "PDF or EPUB", AppIcons.FileOpen, MaterialTheme.colorScheme.primaryContainer, Modifier.weight(1f)) {
                        openPicker.launch(arrayOf("application/pdf", "application/epub+zip"))
                    }
                    ActionCard("Compress", "Make books smaller", AppIcons.Compress, MaterialTheme.colorScheme.secondaryContainer, Modifier.weight(1f)) {
                        compressPicker.launch(arrayOf("application/pdf"))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard("PDF tools", "Split, merge, backup", AppIcons.Cut, MaterialTheme.colorScheme.tertiaryContainer, Modifier.weight(1f), onTools)
                    ActionCard("Jobs & speed", "Results, speed test", AppIcons.Speed, MaterialTheme.colorScheme.surfaceVariant, Modifier.weight(1f), onJobs)
                }
            }
        }
        item {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Recent") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Library (${books.size})") })
            }
        }
        if (tab == 1) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Search by name") }, leadingIcon = { Icon(Icons.Filled.Search, null) })
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(folder.isEmpty(), { folder = "" }, label = { Text("All") }) }
                        items(folders) { f ->
                            FilterChip(folder == f.name, { folder = if (folder == f.name) "" else f.name }, label = { Text(f.name) },
                                leadingIcon = { Icon(AppIcons.Folder, null, Modifier.size(16.dp)) })
                        }
                        item { FilterChip(false, { newFolder = true }, label = { Text("New folder") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) }) }
                    }
                    val tags = books.flatMap { it.tagList }.distinct().sorted()
                    if (tags.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(tags) { t ->
                                FilterChip(tag == t, { tag = if (tag == t) "" else t }, label = { Text("#$t") })
                            }
                        }
                    }
                }
            }
        }
        val shown = if (tab == 0) books.take(30) else books.filter { b ->
            (query.isBlank() || b.name.contains(query, true)) && (folder.isEmpty() || b.folder == folder) && (tag.isEmpty() || tag in b.tagList)
        }.sortedBy { it.name.lowercase() }
        if (shown.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("📚", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(8.dp))
                Text(if (books.isEmpty()) "Open a PDF to start. Big books are welcome." else "Nothing matches.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(shown, key = { it.key }) { b ->
            BookRow(b, onClick = { open(b) }, onLongClick = { options = b })
        }
    }

    options?.let { b ->
        BookOptionsSheet(
            b, folders,
            onDismiss = { options = null },
            onOpen = { options = null; open(b) },
            onReflow = { options = null; onReflow(DocRef(Uri.parse(b.uri), b.name, b.size, b.key, b.type == "epub")) },
            onCompress = { options = null; onCompress(listOf(Uri.parse(b.uri))) },
            onFolder = { f -> scope.launch { c.db.books().setFolder(b.key, f) }; options = null },
            onTags = { t -> scope.launch { c.db.books().setTags(b.key, t) }; options = null },
            onRemove = { scope.launch { c.db.books().remove(b.key) }; options = null },
        )
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text("New folder") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    scope.launch { c.db.folders().insert(FolderEntity(name.trim())) }
                    newFolder = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActionCard(title: String, subtitle: String, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier.height(92.dp), colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(14.dp)) {
            Icon(icon, null, Modifier.size(26.dp))
            Spacer(Modifier.weight(1f))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookRow(b: BookEntity, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(null, b.key) { value = context.container.diskThumbs.load(b.key, 0) }
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 54.dp, height = 72.dp).clip(RoundedCornerShape(8.dp))
                .background(if (b.type == "epub") MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            val t = thumb
            if (t != null) Image(t.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(if (b.type == "epub") "EPUB" else "PDF", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(b.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            val where = if (b.type == "epub") "Chapter ${b.lastPage + 1} of ${b.pageCount}" else "Page ${b.lastPage + 1} of ${b.pageCount}"
            Text(
                listOfNotNull(where, CompressionLogic.humanBytes(b.size).takeIf { b.size > 0 }, b.folder.takeIf { it.isNotEmpty() }).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { b.progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
            if (b.tagList.isNotEmpty()) Text(b.tagList.joinToString(" ") { "#$it" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookOptionsSheet(
    b: BookEntity, folders: List<FolderEntity>, onDismiss: () -> Unit, onOpen: () -> Unit, onReflow: () -> Unit,
    onCompress: () -> Unit, onFolder: (String) -> Unit, onTags: (String) -> Unit, onRemove: () -> Unit,
) {
    var pickFolder by remember { mutableStateOf(false) }
    var editTags by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(b.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp), maxLines = 2)
        Spacer(Modifier.height(8.dp))
        ListItem(headlineContent = { Text("Open") }, leadingContent = { Icon(AppIcons.Page, null) }, modifier = Modifier.combinedClickable(onClick = onOpen))
        ListItem(headlineContent = { Text("Reading mode") }, leadingContent = { Icon(AppIcons.Reflow, null) }, modifier = Modifier.combinedClickable(onClick = onReflow))
        if (b.type == "pdf") ListItem(headlineContent = { Text("Compress") }, leadingContent = { Icon(AppIcons.Compress, null) }, modifier = Modifier.combinedClickable(onClick = onCompress))
        ListItem(headlineContent = { Text("Move to folder") }, supportingContent = { Text(b.folder.ifEmpty { "No folder" }) },
            leadingContent = { Icon(AppIcons.Folder, null) }, modifier = Modifier.combinedClickable { pickFolder = true })
        ListItem(headlineContent = { Text("Tags") }, supportingContent = { Text(b.tags.ifEmpty { "None" }) },
            leadingContent = { Icon(AppIcons.Tag, null) }, modifier = Modifier.combinedClickable { editTags = true })
        ListItem(headlineContent = { Text("Remove from library") }, supportingContent = { Text("The file itself is not deleted") },
            leadingContent = { Icon(Icons.Filled.Delete, null) }, modifier = Modifier.combinedClickable(onClick = onRemove))
        Spacer(Modifier.height(24.dp))
    }
    if (pickFolder) AlertDialog(
        onDismissRequest = { pickFolder = false },
        title = { Text("Move to folder") },
        text = {
            Column {
                TextButton(onClick = { onFolder("") }) { Text("No folder") }
                folders.forEach { f -> TextButton(onClick = { onFolder(f.name) }) { Text(f.name) } }
                if (folders.isEmpty()) Text("Create folders from the Library tab first.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { pickFolder = false }) { Text("Close") } },
    )
    if (editTags) {
        var text by remember { mutableStateOf(b.tags) }
        AlertDialog(
            onDismissRequest = { editTags = false },
            title = { Text("Tags") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Comma separated, e.g. exam, physics") }) },
            confirmButton = { TextButton(onClick = { onTags(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editTags = false }) { Text("Cancel") } },
        )
    }
}
