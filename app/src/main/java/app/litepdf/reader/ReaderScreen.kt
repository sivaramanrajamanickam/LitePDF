package app.litepdf.reader

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.viewmodel.compose.viewModel
import app.litepdf.container
import app.litepdf.data.ReaderFont
import app.litepdf.data.Settings
import app.litepdf.ui.AppIcons
import app.litepdf.ui.Intents
import app.litepdf.ui.viewer.NoteDialog
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private data class ParaRef(val section: Int, val paragraph: Int, val text: String, val word: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(ref: app.litepdf.data.DocRef, startPage: Int?, onBack: () -> Unit, onOpenPages: ((Int) -> Unit)?) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val vm: ReaderViewModel = viewModel(key = "reader-${ref.key}-$startPage", factory = ReaderViewModel.factory(app, ref, startPage))
    val state by vm.state.collectAsState()
    val settings by context.container.settings.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()

    var showToc by remember { mutableStateOf(false) }
    var showText by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf<ParaRef?>(null) }
    var noteFor by remember { mutableStateOf<ParaRef?>(null) }
    val listState = rememberLazyListState()
    val speaking by vm.tts.speaking.collectAsState()
    val ttsPos by vm.tts.position.collectAsState()
    val ttsReady by vm.tts.ready.collectAsState()
    val annotations by vm.annotations.collectAsState()
    val bookmarks by vm.bookmarks.collectAsState()
    val hits by vm.hits.collectAsState()
    val isSearching by vm.searching.collectAsState()
    val ocrBusy by vm.ocrBusy.collectAsState()

    BackHandler(enabled = searching) { searching = false; vm.clearSearch() }

    val ready = state as? ReaderViewModel.State.Ready
    LaunchedEffect(ready != null) {
        if (ready != null) {
            listState.scrollToItem(vm.initialSection)
            snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect { vm.onPosition(it, 0) }
        }
    }
    // Follow the sentence being read aloud.
    LaunchedEffect(ttsPos?.paragraph, vm.currentSpeakingSection) {
        val sec = vm.currentSpeakingSection
        if (speaking && sec >= 0 && listState.firstVisibleItemIndex != sec) listState.animateScrollToItem(sec)
    }

    val currentSection = listState.firstVisibleItemIndex
    val title = ready?.titles?.getOrNull(currentSection) ?: ""

    Scaffold(
        topBar = {
            if (searching) {
                Surface(shadowElevation = 4.dp) {
                    Column(Modifier.statusBarsPadding().padding(8.dp)) {
                        var q by remember { mutableStateOf(vm.query) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Search text") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.search(q) }))
                            IconButton(onClick = { searching = false; vm.clearSearch() }) { Icon(Icons.Filled.Close, "Close") }
                        }
                        if (isSearching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        if (hits.isNotEmpty() || (vm.query.isNotEmpty() && !isSearching)) {
                            Text(if (hits.isEmpty()) "No matches" else "${hits.size} matches", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(8.dp))
                            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                                items(hits) { h ->
                                    Column(Modifier.fillMaxWidth().clickable { scope.launch { listState.scrollToItem(h.section) } }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                        Text(ready?.titles?.getOrNull(h.section) ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(h.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(ref.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text("Reading mode · $title", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search") }
                        IconButton(onClick = { showToc = true }) { Icon(AppIcons.Toc, "Contents") }
                        IconButton(onClick = { vm.toggleBookmark(currentSection, title) }) {
                            Icon(if (bookmarks.any { it.page == currentSection }) AppIcons.Bookmark else AppIcons.BookmarkBorder, "Bookmark")
                        }
                        IconButton(onClick = { showText = true }) { Text("Aa", fontWeight = FontWeight.Bold) }
                    },
                )
            }
        },
        bottomBar = {
            if (ready != null) TtsBar(
                speaking = speaking, ttsReady = ttsReady, speed = settings.ttsSpeed,
                onPlay = { if (ttsPos != null && !speaking && vm.currentSpeakingSection >= 0) vm.resume() else vm.play(currentSection, 0) },
                onPause = { vm.pause() }, onStop = { vm.stop() },
                onSpeed = { v -> scope.launch { context.container.settings.update { it.copy(ttsSpeed = v) } } },
            )
        },
    ) { padding ->
        when (val s = state) {
            ReaderViewModel.State.Loading -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { CircularProgressIndicator() }
            is ReaderViewModel.State.Failed -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), Alignment.Center) { Text(s.message) }
            is ReaderViewModel.State.Ready -> {
                val family = when (settings.readerFont) { ReaderFont.SERIF -> FontFamily.Serif; ReaderFont.SANS -> FontFamily.SansSerif; ReaderFont.MONO -> FontFamily.Monospace }
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                    items(count = s.sections, key = { it }) { section ->
                        val paragraphs by produceState(vm.cachedParagraphs(section), section) { value = vm.paragraphs(section) }
                        Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.titles[section], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                if (onOpenPages != null) Text("Show page", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.clickable { onOpenPages(section) }.padding(6.dp))
                            }
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            val list = paragraphs
                            when {
                                list == null || section in ocrBusy -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 20.dp)) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(if (section in ocrBusy) "Recognizing text on this scanned page…" else "Loading…", style = MaterialTheme.typography.bodySmall)
                                }
                                list.isEmpty() -> Text("(No text on this page)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> list.forEachIndexed { pi, p ->
                                    val noted = annotations.firstOrNull { it.space == 1 && it.page == section && it.startChar == pi }
                                    val sentence = ttsPos?.takeIf { vm.currentSpeakingSection == section && it.paragraph == pi }?.sentence
                                    Paragraph(
                                        text = p.text, heading = p.heading, family = family,
                                        fontSize = settings.readerFontSize, lineSpacing = settings.readerLineSpacing,
                                        highlight = noted?.let { Color(it.color.toInt()).copy(alpha = if (it.kind == "UNDERLINE") 0f else 0.35f) },
                                        underline = noted?.kind == "UNDERLINE", sentence = sentence, query = vm.query,
                                        onTap = { word -> action = ParaRef(section, pi, p.text, word) },
                                    )
                                    if (noted != null && noted.note.isNotBlank()) {
                                        Text("📝 ${noted.note}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(bottom = 8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    action?.let { a ->
        ParagraphActions(
            a, onDismiss = { action = null },
            onHighlight = { vm.annotateParagraph(a.section, a.paragraph, "HIGHLIGHT"); action = null },
            onUnderline = { vm.annotateParagraph(a.section, a.paragraph, "UNDERLINE", color = 0xFF5B4BDB); action = null },
            onNote = { noteFor = a; action = null },
            onRead = { vm.play(a.section, a.paragraph); action = null },
            onRemove = annotations.firstOrNull { it.space == 1 && it.page == a.section && it.startChar == a.paragraph }?.let { n -> { vm.deleteAnnotation(n.id); action = null } },
        )
    }
    noteFor?.let { n ->
        NoteDialog("", onDismiss = { noteFor = null }) { note -> vm.annotateParagraph(n.section, n.paragraph, "NOTE", note, 0xFF7FDBA8); noteFor = null }
    }
    if (showToc) TocSheet(vm, ready, onDismiss = { showToc = false }) { sec -> showToc = false; scope.launch { listState.scrollToItem(sec) } }
    if (showText) TextSettingsSheet(settings, vm, onDismiss = { showText = false })
}

@Composable
private fun Paragraph(
    text: String, heading: Boolean, family: FontFamily, fontSize: Float, lineSpacing: Float,
    highlight: Color?, underline: Boolean, sentence: IntRange?, query: String, onTap: (String?) -> Unit,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val annotated: AnnotatedString = remember(text, sentence, query, highlight, underline) {
        buildAnnotatedString {
            append(text)
            if (highlight != null && highlight.alpha > 0f) addStyle(SpanStyle(background = highlight), 0, text.length)
            if (underline) addStyle(SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline, color = Color(0xFF5B4BDB)), 0, text.length)
            if (sentence != null && sentence.last < text.length) addStyle(SpanStyle(background = Color(0x553D7BFF)), sentence.first, sentence.last + 1)
            if (query.length >= 2) {
                var i = text.indexOf(query, 0, true)
                while (i >= 0) { addStyle(SpanStyle(background = Color(0x88FF9800)), i, i + query.length); i = text.indexOf(query, i + query.length, true) }
            }
        }
    }
    Text(
        annotated,
        fontFamily = family,
        fontSize = (if (heading) fontSize * 1.25f else fontSize).sp,
        lineHeight = (fontSize * lineSpacing * (if (heading) 1.25f else 1f)).sp,
        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal,
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = (fontSize * 0.7f).dp)
            .pointerInputTap { pos ->
                val word = layout?.let { l -> ReflowText.wordAt(text, l.getOffsetForPosition(pos))?.let { text.substring(it.first, it.last + 1) } }
                onTap(word)
            },
    )
}

private fun Modifier.pointerInputTap(onTap: (androidx.compose.ui.geometry.Offset) -> Unit) =
    this.then(Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = onTap, onTap = onTap) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParagraphActions(
    a: ParaRef, onDismiss: () -> Unit, onHighlight: () -> Unit, onUnderline: () -> Unit,
    onNote: () -> Unit, onRead: () -> Unit, onRemove: (() -> Unit)?,
) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(a.text.take(160) + if (a.text.length > 160) "…" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
        if (a.word != null) {
            ListItem(headlineContent = { Text("Define \"${a.word}\"") }, leadingContent = { Icon(AppIcons.Book, null) },
                modifier = Modifier.clickable { Intents.define(context, a.word); onDismiss() })
            ListItem(headlineContent = { Text("Translate \"${a.word}\"") }, leadingContent = { Icon(AppIcons.Translate, null) },
                modifier = Modifier.clickable { Intents.translate(context, a.word); onDismiss() })
        }
        ListItem(headlineContent = { Text("Read aloud from here") }, leadingContent = { Icon(AppIcons.Headphones, null) }, modifier = Modifier.clickable(onClick = onRead))
        ListItem(headlineContent = { Text("Highlight paragraph") }, leadingContent = { Icon(AppIcons.Highlight, null) }, modifier = Modifier.clickable(onClick = onHighlight))
        ListItem(headlineContent = { Text("Underline paragraph") }, leadingContent = { Icon(AppIcons.Underline, null) }, modifier = Modifier.clickable(onClick = onUnderline))
        ListItem(headlineContent = { Text("Add a note") }, leadingContent = { Icon(AppIcons.Notes, null) }, modifier = Modifier.clickable(onClick = onNote))
        ListItem(headlineContent = { Text("Translate paragraph") }, leadingContent = { Icon(AppIcons.Translate, null) },
            modifier = Modifier.clickable { Intents.translate(context, a.text); onDismiss() })
        ListItem(headlineContent = { Text("Copy paragraph") }, leadingContent = { Icon(AppIcons.Copy, null) },
            modifier = Modifier.clickable { Intents.copy(context, a.text); onDismiss() })
        ListItem(headlineContent = { Text("Share") }, leadingContent = { Icon(Icons.Filled.Share, null) },
            modifier = Modifier.clickable { Intents.shareText(context, a.text); onDismiss() })
        if (onRemove != null) ListItem(headlineContent = { Text("Remove highlight / note") }, leadingContent = { Icon(Icons.Filled.Close, null) }, modifier = Modifier.clickable(onClick = onRemove))
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun TtsBar(speaking: Boolean, ttsReady: Boolean?, speed: Float, onPlay: () -> Unit, onPause: () -> Unit, onStop: () -> Unit, onSpeed: (Float) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ttsReady == false) {
                Text("Text-to-speech isn't available. Install a TTS engine (e.g. Speech Services by Google).", style = MaterialTheme.typography.bodySmall)
                return@Row
            }
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
                IconButton(onClick = if (speaking) onPause else onPlay) {
                    Icon(if (speaking) AppIcons.Pause else Icons.Filled.PlayArrow, if (speaking) "Pause" else "Read aloud", tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
            IconButton(onClick = onStop) { Icon(Icons.Filled.Close, "Stop reading") }
            Text("${"%.1f".format(speed)}×", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(44.dp))
            var local by remember(speed) { mutableStateOf(speed) }
            Slider(local, { local = it }, onValueChangeFinished = { onSpeed((local * 10).toInt() / 10f) }, valueRange = 0.5f..2.5f, modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TocSheet(vm: ReaderViewModel, ready: ReaderViewModel.State.Ready?, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    val bookmarks by vm.bookmarks.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.heightIn(max = 560.dp)) {
            if (bookmarks.isNotEmpty()) {
                item { Text("Bookmarks", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp)) }
                items(bookmarks) { b -> ListItem(headlineContent = { Text(b.title) }, modifier = Modifier.clickable { onGo(b.page) }) }
            }
            item { Text("Contents", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp)) }
            if (vm.toc.isEmpty()) item { Text("No table of contents in this file.", Modifier.padding(horizontal = 16.dp)) }
            items(vm.toc) { (t, sec) ->
                ListItem(headlineContent = { Text(t, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { if (ready != null && !vm.ref.isEpub) Text("${sec + 1}") },
                    modifier = Modifier.clickable { onGo(sec) })
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextSettingsSheet(settings: Settings, vm: ReaderViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun update(change: (Settings) -> Settings) = scope.launch { context.container.settings.update(change) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Text", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderFont.entries.forEach { f ->
                    FilterChip(selected = settings.readerFont == f, onClick = { update { it.copy(readerFont = f) } }, label = { Text(f.label) })
                }
            }
            Text("Size ${settings.readerFontSize.toInt()}", style = MaterialTheme.typography.labelLarge)
            var size by remember { mutableStateOf(settings.readerFontSize) }
            Slider(size, { size = it }, onValueChangeFinished = { update { it.copy(readerFontSize = size) } }, valueRange = 12f..34f)
            Text("Line spacing ${"%.1f".format(settings.readerLineSpacing)}", style = MaterialTheme.typography.labelLarge)
            var ls by remember { mutableStateOf(settings.readerLineSpacing) }
            Slider(ls, { ls = it }, onValueChangeFinished = { update { it.copy(readerLineSpacing = ls) } }, valueRange = 1.1f..2.2f)
            val voices = remember { vm.tts.voices() }
            if (voices.isNotEmpty()) {
                Text("Voice", style = MaterialTheme.typography.labelLarge)
                var open by remember { mutableStateOf(false) }
                Text(settings.ttsVoice.ifEmpty { "System default" }, Modifier.clickable { open = !open }.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.primary)
                if (open) LazyColumn(Modifier.heightIn(max = 220.dp).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))) {
                    item { Text("System default", Modifier.fillMaxWidth().clickable { update { it.copy(ttsVoice = "") }; open = false }.padding(10.dp)) }
                    items(voices) { v ->
                        Text("${v.locale.displayName} · ${v.name}", Modifier.fillMaxWidth().clickable { update { it.copy(ttsVoice = v.name) }; open = false }.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
