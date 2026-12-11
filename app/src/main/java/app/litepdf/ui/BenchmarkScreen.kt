package app.litepdf.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.litepdf.compress.CompressionLogic
import app.litepdf.container
import app.litepdf.tools.Benchmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchmarkScreen(original: Uri?, compressed: Uri?, onBack: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var a by remember { mutableStateOf(original) }
    var b by remember { mutableStateOf(compressed) }
    var ra by remember { mutableStateOf<Benchmark.Result?>(null) }
    var rb by remember { mutableStateOf<Benchmark.Result?>(null) }
    var step by remember { mutableStateOf<String?>(null) }
    val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }.toInt()
    val pickA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> a = u; ra = null } }
    val pickB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> b = u; rb = null } }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Speed test") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Measures how long each file takes to open and to draw pages at your screen size, the way the reader does it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilePickRow("Original", a) { pickA.launch(arrayOf("application/pdf")) }
            FilePickRow("Compressed", b) { pickB.launch(arrayOf("application/pdf")) }
            Button(enabled = (a != null || b != null) && step == null, modifier = Modifier.fillMaxWidth(), onClick = {
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.Default) {
                            a?.let { u -> ra = Benchmark.measure(context, c.engine, u, width) { step = "Original: $it" } }
                            b?.let { u -> rb = Benchmark.measure(context, c.engine, u, width) { step = "Compressed: $it" } }
                        }
                    }.onFailure { Intents.toast(context, "Test failed: ${it.message}") }
                    step = null
                }
            }) { Text("Run test") }
            step?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }

            val x = ra; val y = rb
            if (x != null || y != null) {
                Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (x != null && y != null) {
                            val speed = Benchmark.speedup(x.avgPageMs + x.openMs / 4, y.avgPageMs + y.openMs / 4)
                            Text(
                                if (speed >= 1.05) "Compressed file is %.1f× faster".format(speed) else if (speed <= 0.95) "Compressed file is %.1f× slower".format(1 / speed) else "About the same speed",
                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (speed >= 1.05) Mint else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Metric("File size", x?.sizeBytes?.let(CompressionLogic::humanBytes), y?.sizeBytes?.let(CompressionLogic::humanBytes), x?.sizeBytes, y?.sizeBytes)
                        Metric("Open time", x?.let { "${it.openMs} ms" }, y?.let { "${it.openMs} ms" }, x?.openMs, y?.openMs)
                        Metric("First page", x?.let { "${it.firstPageMs} ms" }, y?.let { "${it.firstPageMs} ms" }, x?.firstPageMs, y?.firstPageMs)
                        Metric("Average page", x?.let { "${it.avgPageMs} ms" }, y?.let { "${it.avgPageMs} ms" }, x?.avgPageMs, y?.avgPageMs)
                        Metric("Slowest page", x?.let { "${it.worstPageMs} ms" }, y?.let { "${it.worstPageMs} ms" }, x?.worstPageMs, y?.worstPageMs)
                        Text("Pages tested: ${(x ?: y)!!.pagesTested} (start, quarters and end of the book)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilePickRow(label: String, uri: Uri?, onPick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(uri?.lastPathSegment?.substringAfterLast('/') ?: "Not chosen", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = onPick) { Text(if (uri == null) "Choose" else "Change") }
    }
}

@Composable
private fun Metric(label: String, a: String?, b: String?, va: Long?, vb: Long?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        val max = maxOf(va ?: 0, vb ?: 0).coerceAtLeast(1)
        Bar("Original", a, (va ?: 0).toFloat() / max, Coral)
        Bar("Compressed", b, (vb ?: 0).toFloat() / max, Mint)
    }
}

@Composable
private fun Bar(label: String, value: String?, fraction: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(78.dp))
        Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (value != null) Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(14.dp).clip(RoundedCornerShape(7.dp)).background(color))
        }
        Text(value ?: "–", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(70.dp).padding(start = 6.dp))
    }
}
