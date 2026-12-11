package app.litepdf.ui.viewer

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.litepdf.container
import app.litepdf.data.DocRef
import app.litepdf.ui.AppIcons
import app.litepdf.ui.Intents
import app.litepdf.ui.isDark
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val InvertMatrix = ColorMatrix(
    floatArrayOf(
        -0.9f, 0f, 0f, 0f, 235f,
        0f, -0.9f, 0f, 0f, 235f,
        0f, 0f, -0.9f, 0f, 235f,
        0f, 0f, 0f, 1f, 0f,
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    ref: DocRef,
    onBack: () -> Unit,
    onReflow: (page: Int) -> Unit,
    onCompress: () -> Unit,
    onBenchmark: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val vm: ViewerViewModel = viewModel(key = "viewer-${ref.key}", factory = ViewerViewModel.factory(app, ref))
    val load by vm.load.collectAsState()
    val settings by context.container.settings.flow.collectAsState(initial = null)

    // Keep the screen on while reading, if the user wants that.
    DisposableEffect(settings?.keepScreenOn) {
        val window = (context as? Activity)?.window
        if (settings?.keepScreenOn == true) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    when (val l = load) {
        LoadState.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Opening ${ref.name}…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        is LoadState.NeedPassword -> PasswordPrompt(ref.name, l.wrong, onSubmit = { vm.open(it) }, onCancel = onBack)
        is LoadState.Failed -> ErrorView(l.message, onBack)
        LoadState.Ready -> ReadyViewer(vm, ref, settings?.let { s -> s.nightPages && isDark(s.theme) } ?: false, onBack, onReflow, onCompress, onBenchmark)
    }
}

@Composable
private fun ErrorView(message: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("😕", style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.height(12.dp))
            Text("Can't open this file", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            Button(onClick = onBack) { Text("Go back") }
        }
    }
}

@Composable
private fun PasswordPrompt(name: String, wrong: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Password needed") },
        text = {
            Column {
                Text("\"$name\" is protected. Enter its password to read it. LitePDF never saves the password.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    pw, { pw = it }, singleLine = true, label = { Text("Password") },
                    isError = wrong, supportingText = { if (wrong) Text("That password didn't work. Try again.") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) onSubmit(pw) }),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSubmit(pw) }, enabled = pw.isNotEmpty()) { Text("Open") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyViewer(
    vm: ViewerViewModel, ref: DocRef, nightPages: Boolean,
    onBack: () -> Unit, onReflow: (Int) -> Unit, onCompress: () -> Unit, onBenchmark: () -> Unit,
) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val lowMemory by c.lowMemory.collectAsState()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = vm.initialPage)
    val zoom = remember { ZoomState(listState) }
    val layoutVersion by vm.layoutVersion.collectAsState()
    val cropVersion by vm.cropVersion.collectAsState()
    val selection by vm.selection.collectAsState()
    val search by vm.search.collectAsState()
    val bookmarks by vm.bookmarks.collectAsState()
    val annotations by vm.annotations.collectAsState()
    val ocrProgress by vm.ocrProgress.collectAsState()
    val message by vm.message.collectAsState()

    var chrome by remember { mutableStateOf(true) }
    var searching by remember { mutableStateOf(false) }
    var showContents by remember { mutableStateOf(false) }
    var showCrop by remember { mutableStateOf(false) }
    var showJump by remember { mutableStateOf(false) }
    var noteFor by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val currentPage by remember { derivedPage(listState) }

    BackHandler(enabled = selection != null || searching || zoom.scale > 1f) {
        when {
            selection != null -> vm.clearSelection()
            searching -> { searching = false; vm.closeSearch() }
            else -> zoom.reset()
        }
    }

    LaunchedEffect(message) {
        message?.let { Intents.toast(context, it); vm.consumeMessage() }
    }

    // Remember last page.
    LaunchedEffect(Unit) {
        snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect { vm.onPageVisible(it) }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(if (nightPages) Color(0xFF0E0D12) else Color(0xFF5C5966))) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        zoom.width = widthPx; zoom.height = heightPx
        val baseWidth = (widthPx * if (lowMemory) 0.85f else 1f).roundToInt()
        val maxPixels = if (lowMemory) 2_500_000 else 6_000_000
        val renderWidth = ViewerViewModel.widthBucket(baseWidth, zoom.settled)

        // Prefetch in the scroll direction.
        LaunchedEffect(baseWidth) {
            var lastFirst = listState.firstVisibleItemIndex
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) } }
                .distinctUntilChanged()
                .collect { (first, last) ->
                    val forward = first >= lastFirst
                    lastFirst = first
                    vm.prefetch(first, last, forward, baseWidth, maxPixels, if (lowMemory) 1 else 2)
                }
        }

        Box(
            Modifier
                .fillMaxSize()
                .zoomable(zoom, scope)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (System.currentTimeMillis() - vm.lastLongPress > 700) { if (selection != null) vm.clearSelection() else chrome = !chrome } },
                        onDoubleTap = { p -> zoom.animateTo(scope, if (zoom.scale > 1.2f) 1f else 2.5f, p) },
                    )
                }
        ) {
            LazyColumn(
                state = listState,
                userScrollEnabled = zoom.scale <= 1.01f,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.scale; scaleY = zoom.scale
                        translationX = zoom.offsetX; translationY = zoom.offsetY
                        transformOrigin = TransformOrigin(0f, 0f)
                    },
            ) {
                items(count = vm.pageCount, key = { it }) { page ->
                    PageItem(
                        vm = vm, page = page, renderWidth = renderWidth, baseWidth = baseWidth, maxPixels = maxPixels,
                        layoutVersion = layoutVersion, cropVersion = cropVersion, nightPages = nightPages,
                        selection = selection?.takeIf { it.page == page },
                        query = if (searching) search.query else "",
                        annotations = annotations.filter { it.page == page && it.space == 0 },
                        bookmarked = bookmarks.any { it.page == page },
                    )
                }
            }
        }

        FastScrollbar(
            listState = listState, pageCount = vm.pageCount, visible = chrome || listState.isScrollInProgress,
            modifier = Modifier.align(Alignment.CenterEnd).padding(top = 72.dp, bottom = 24.dp),
        )

        // Top bar
        AnimatedVisibility(chrome && !searching, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), shadowElevation = 4.dp) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        Column(Modifier.weight(1f)) {
                            Text(ref.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text("Page ${currentPage + 1} of ${vm.pageCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search") }
                        IconButton(onClick = { onReflow(currentPage) }) { Icon(AppIcons.Reflow, "Reading mode") }
                        IconButton(onClick = { vm.toggleBookmark(currentPage) }) {
                            Icon(if (bookmarks.any { it.page == currentPage }) AppIcons.Bookmark else AppIcons.BookmarkBorder, "Bookmark",
                                tint = if (bookmarks.any { it.page == currentPage }) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Contents, bookmarks & notes") }, leadingIcon = { Icon(AppIcons.Toc, null) }, onClick = { menu = false; showContents = true })
                                DropdownMenuItem(text = { Text("Go to page…") }, leadingIcon = { Icon(AppIcons.Page, null) }, onClick = { menu = false; showJump = true })
                                DropdownMenuItem(text = { Text("Trim margins…") }, leadingIcon = { Icon(AppIcons.Crop, null) }, onClick = { menu = false; showCrop = true })
                                DropdownMenuItem(
                                    text = { Text(if (ocrProgress != null) "Stop text recognition" else "Recognize text (scanned book)") },
                                    leadingIcon = { Icon(AppIcons.Reflow, null) }, onClick = { menu = false; vm.ocrBook() },
                                )
                                DropdownMenuItem(text = { Text("Compress this PDF") }, leadingIcon = { Icon(AppIcons.Compress, null) }, onClick = { menu = false; onCompress() })
                                DropdownMenuItem(text = { Text("Speed test") }, leadingIcon = { Icon(AppIcons.Speed, null) }, onClick = { menu = false; onBenchmark() })
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { menu = false; Intents.sharePdf(context, ref.uri) })
                            }
                        }
                    }
                    ocrProgress?.let { (done, total) ->
                        LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Text("Recognizing text: page ${done + 1} of $total", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                }
            }
        }

        // Search bar
        if (searching) {
            SearchBar(
                state = search,
                onQuery = { vm.search(it) },
                onClose = { searching = false; vm.closeSearch() },
                onJump = { i ->
                    vm.setCurrentHit(i)
                    search.hits.getOrNull(i)?.let { h -> scope.launch { zoom.reset(); listState.scrollToItem(h.page) } }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // Selection actions
        selection?.let { sel ->
            SelectionBar(
                text = sel.text,
                onCopy = { Intents.copy(context, sel.text); vm.clearSelection() },
                onHighlight = { vm.annotate("HIGHLIGHT") },
                onUnderline = { vm.annotate("UNDERLINE", color = 0xFF5B4BDB) },
                onNote = { noteFor = true },
                onDefine = { Intents.define(context, sel.text) },
                onTranslate = { Intents.translate(context, sel.text) },
                onShare = { Intents.shareText(context, sel.text) },
                onClose = { vm.clearSelection() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showContents) ContentsSheet(vm, ref, currentPage, onDismiss = { showContents = false }) { page ->
        showContents = false
        scope.launch { zoom.reset(); listState.scrollToItem(page) }
    }
    if (showCrop) CropDialog(vm, onDismiss = { showCrop = false })
    if (showJump) JumpDialog(vm.pageCount, currentPage, onDismiss = { showJump = false }) { p ->
        showJump = false
        scope.launch { zoom.reset(); listState.scrollToItem(p) }
    }
    if (noteFor) NoteDialog(initial = "", onDismiss = { noteFor = false }) { note ->
        noteFor = false
        vm.annotate("NOTE", note = note, color = 0xFF7FDBA8)
    }
}

private fun derivedPage(listState: androidx.compose.foundation.lazy.LazyListState) =
    androidx.compose.runtime.derivedStateOf {
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo
        if (visible.isEmpty()) listState.firstVisibleItemIndex
        else {
            // The page covering the middle of the screen.
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            visible.firstOrNull { it.offset <= mid && it.offset + it.size >= mid }?.index ?: visible.first().index
        }
    }

@Composable
private fun PageItem(
    vm: ViewerViewModel, page: Int, renderWidth: Int, baseWidth: Int, maxPixels: Int,
    layoutVersion: Int, cropVersion: Int, nightPages: Boolean,
    selection: Selection?, query: String,
    annotations: List<app.litepdf.data.AnnotationEntity>, bookmarked: Boolean,
) {
    val aspect = remember(page, layoutVersion, cropVersion) { vm.aspect(page) }
    // Placeholder first (memory cache at any resolution, then disk thumbnail), then the sharp render.
    val bitmap by produceState<Bitmap?>(initialValue = vm.cached(page, renderWidth) ?: vm.cached(page, baseWidth), page, renderWidth, cropVersion) {
        if (value == null) value = vm.thumbnail(page)
        vm.render(page, renderWidth, maxPixels)?.let { value = it }
    }
    val hits by produceState(emptyList<android.graphics.RectF>(), page, query, cropVersion) {
        value = if (query.isBlank()) emptyList() else vm.hitRects(page, query)
    }
    val annotationRects = remember(annotations, cropVersion) { annotations.map { it to vm.annotationRects(it) } }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f / aspect)
            .background(if (nightPages) Color(0xFF16151B) else Color.White)
            .pointerInput(page) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        vm.lastLongPress = System.currentTimeMillis()
                        vm.selectAt(page, p.x / size.width, p.y / size.height)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        vm.extendTo(page, change.position.x / size.width, change.position.y / size.height)
                    },
                    onDragEnd = { vm.lastLongPress = System.currentTimeMillis() },
                )
            }
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = "Page ${page + 1}",
                contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize(),
                colorFilter = if (nightPages) ColorFilter.colorMatrix(InvertMatrix) else null,
            )
        } else {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("${page + 1}", style = MaterialTheme.typography.headlineMedium, color = Color(0x33000000))
            }
        }
        if (hits.isNotEmpty() || selection != null || annotationRects.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                for ((a, rects) in annotationRects) {
                    val color = Color(a.color.toInt())
                    for (r in rects) {
                        if (a.kind == "UNDERLINE") {
                            drawRect(color, Offset(r.left * size.width, r.bottom * size.height - 2f), Size((r.right - r.left) * size.width, 3f))
                        } else {
                            drawRect(color.copy(alpha = 0.38f), Offset(r.left * size.width, r.top * size.height), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height))
                        }
                    }
                }
                for (r in hits) {
                    drawRect(Color(0x66FF9800), Offset(r.left * size.width, r.top * size.height), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height))
                }
                selection?.rects?.forEach { r ->
                    drawRect(Color(0x553D7BFF), Offset(r.left * size.width, r.top * size.height), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height))
                }
            }
        }
        if (bookmarked) {
            Icon(AppIcons.Bookmark, "Bookmarked", tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 10.dp).size(28.dp))
        }
        if (annotations.any { it.kind == "NOTE" }) {
            Icon(AppIcons.Notes, "Has notes", tint = Color(0xFF2BB673),
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(20.dp))
        }
    }
}

@Composable
private fun SearchBar(state: SearchState, onQuery: (String) -> Unit, onClose: () -> Unit, onJump: (Int) -> Unit, modifier: Modifier) {
    var text by remember { mutableStateOf(state.query) }
    var showList by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
        Column(Modifier.statusBarsPadding().padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("Search in book") }, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onQuery(text); showList = true }),
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                )
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close search") }
            }
            if (state.query.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    val status = when {
                        state.running -> "${state.hits.size} found · searching page ${state.scanned} of …"
                        state.hits.isEmpty() -> "No matches. Scanned books need \"Recognize text\" first."
                        else -> "${state.current + 1} of ${state.hits.size}"
                    }
                    Text(status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    TextButton(onClick = { showList = !showList }, enabled = state.hits.isNotEmpty()) { Text(if (showList) "Hide list" else "List") }
                    IconButton(onClick = { if (state.hits.isNotEmpty()) onJump((state.current - 1 + state.hits.size) % state.hits.size) }) { Icon(Icons.Filled.KeyboardArrowUp, "Previous") }
                    IconButton(onClick = { if (state.hits.isNotEmpty()) onJump((state.current + 1) % state.hits.size) }) { Icon(Icons.Filled.KeyboardArrowDown, "Next") }
                }
                if (state.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (showList && state.hits.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().height(260.dp)) {
                        itemsIndexed(state.hits) { i, h ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(if (i == state.current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                    .pointerInput(i) { detectTapGestures { onJump(i); showList = false } }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text("Page ${h.page + 1}" + if (h.fromOcr) " · OCR" else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                                Text(h.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(
    text: String, onCopy: () -> Unit, onHighlight: () -> Unit, onUnderline: () -> Unit, onNote: () -> Unit,
    onDefine: () -> Unit, onTranslate: () -> Unit, onShare: () -> Unit, onClose: () -> Unit, modifier: Modifier,
) {
    Surface(
        modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(8.dp)) {
            Text("\"" + text.take(120) + if (text.length > 120) "…\"" else "\"", style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            Text("Drag after long-press to select more", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                ActionIcon(AppIcons.Highlight, "Highlight", onHighlight)
                ActionIcon(AppIcons.Underline, "Underline", onUnderline)
                ActionIcon(AppIcons.Notes, "Note", onNote)
                ActionIcon(AppIcons.Copy, "Copy", onCopy)
                ActionIcon(AppIcons.Book, "Define", onDefine)
                ActionIcon(AppIcons.Translate, "Translate", onTranslate)
                ActionIcon(Icons.Filled.Share, "Share", onShare)
                ActionIcon(Icons.Filled.Close, "Close", onClose)
            }
        }
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(44.dp)) {
        IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) { Icon(icon, label) }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun FastScrollbar(listState: androidx.compose.foundation.lazy.LazyListState, pageCount: Int, visible: Boolean, modifier: Modifier) {
    if (pageCount < 2) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var dragPage by remember { mutableStateOf(0) }
    var trackHeight by remember { mutableStateOf(1f) }
    val first = listState.firstVisibleItemIndex
    val fraction = if (dragging) dragPage / (pageCount - 1f) else first / (pageCount - 1f).coerceAtLeast(1f)
    AnimatedVisibility(visible || dragging, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .width(44.dp)
                .fillMaxHeight()
                .onSizeChanged { trackHeight = it.height.toFloat() }
                .pointerInput(pageCount) {
                    detectVerticalDragGestures(
                        onDragStart = { o -> dragging = true; dragPage = ((o.y / trackHeight) * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1) },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        dragPage = ((change.position.y / trackHeight) * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
                        scope.launch { listState.scrollToItem(dragPage) }
                    }
                }
        ) {
            val density = LocalDensity.current
            val thumbH = 44.dp
            val y = with(density) { ((trackHeight - thumbH.toPx()) * fraction.coerceIn(0f, 1f)).toDp() }
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = y, end = 4.dp).size(width = 10.dp, height = thumbH)
                    .clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = if (dragging) 1f else 0.75f))
            )
            if (dragging) {
                Surface(
                    Modifier.align(Alignment.TopEnd).padding(top = y, end = 20.dp),
                    shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary, shadowElevation = 4.dp,
                ) {
                    Text("${dragPage + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
    }
}

private fun Modifier.fillMaxHeight() = this.then(Modifier.fillMaxSize())

@Composable
private fun JumpDialog(pageCount: Int, current: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by remember { mutableStateOf("${current + 1}") }
    val n = text.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to page") },
        text = {
            OutlinedTextField(
                text, { text = it.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("Page (1–$pageCount)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (n != null && n in 1..pageCount) onGo(n - 1) }),
                isError = n == null || n !in 1..pageCount,
            )
        },
        confirmButton = { TextButton(enabled = n != null && n in 1..pageCount, onClick = { onGo(n!! - 1) }) { Text("Go") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NoteDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note") },
        text = { OutlinedTextField(text, { text = it }, minLines = 3, label = { Text("Your note") }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
