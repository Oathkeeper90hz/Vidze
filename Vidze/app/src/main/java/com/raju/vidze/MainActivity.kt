package com.raju.vidze

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) { App() }
                }
            }
        }
    }
}

private fun hasAccess(context: Context) =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

@Composable
private fun App() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasAccess(context)) }
    var folder by rememberSaveable { mutableStateOf("/storage/emulated/0/Download") }
    var sorting by rememberSaveable { mutableStateOf(false) }
    var summary by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasAccess(context) }

    when {
        !granted -> Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Allow file access so videos can be read and moved.")
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= 30) context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                ) else launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }) { Text("Grant access") }
        }
        sorting -> SorterScreen(File(folder)) { summary = it; sorting = false }
        else -> SetupScreen(folder, { folder = it }) { sorting = true }
    }
    summary?.let {
        AlertDialog(
            onDismissRequest = { summary = null },
            confirmButton = { TextButton({ summary = null }) { Text("OK") } },
            title = { Text("Move complete") },
            text = { Text(it) }
        )
    }
}

@Composable
private fun SetupScreen(folder: String, onFolder: (String) -> Unit, onSort: () -> Unit) {
    val scope = rememberCoroutineScope()
    var browsing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    val status = remember { mutableStateListOf<String>() }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Vidze", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(folder, onFolder, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Folder path") })
        OutlinedButton({ browsing = true }, enabled = !busy) { Text("Browse folders") }
        Button(
            onClick = {
                busy = true
                status.clear()
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val dir = File(folder)
                            require(dir.isDirectory) { "Folder not found" }
                            VideoEngine.divide(dir) { d, t, message ->
                                done = d
                                total = t
                                status.add(0, message)
                            }
                        }
                    } catch (e: Exception) {
                        status.add(0, "Error: ${e.message}")
                    } finally {
                        busy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(), enabled = !busy
        ) { Text("Auto-Divide Videos") }
        Button(onSort, Modifier.fillMaxWidth(), enabled = !busy) { Text("Start Sorting") }
        if (total > 0) {
            val progress by animateFloatAsState(done.toFloat() / total, label = "divide")
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("Processed $done / $total")
        }
        LazyColumn(Modifier.weight(1f)) {
            items(status) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (browsing) FolderDialog(folder, { onFolder(it); browsing = false }) { browsing = false }
}

@Composable
private fun FolderDialog(start: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // First entry is internal storage, any others are SD cards
    val roots = remember {
        context.getExternalFilesDirs(null).filterNotNull().map { File(it.path.substringBefore("/Android/")) }
    }
    val root = roots.firstOrNull() ?: Environment.getExternalStorageDirectory()
    var dir by remember { mutableStateOf(File(start)) }
    var children by remember { mutableStateOf(emptyList<File>()) }
    LaunchedEffect(dir) {
        val result = withContext(Dispatchers.IO) {
            if (!dir.isDirectory) null
            else dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() }.orEmpty()
        }
        if (result == null) dir = root else children = result
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onPick(dir.absolutePath) }) { Text("Use this folder") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        title = { Text(dir.absolutePath, style = MaterialTheme.typography.titleSmall) },
        text = {
            Column {
            Row {
                roots.forEachIndexed { i, volume ->
                    TextButton({ dir = volume }) {
                        Text(if (i == 0) "Internal" else if (roots.size == 2) "SD card" else "SD card $i")
                    }
                }
            }
            LazyColumn(Modifier.height(320.dp)) {
                if (dir !in roots) item {
                    Text(".. (up)", Modifier.fillMaxWidth().clickable { dir = dir.parentFile ?: root }.padding(12.dp))
                }
                items(children) { child ->
                    Text(child.name, Modifier.fillMaxWidth().clickable { dir = child }.padding(12.dp))
                }
            }
            }
        }
    )
}

@Composable
private fun SorterScreen(dir: File, onExit: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var queue by remember { mutableStateOf(emptyList<File>()) }
    var decided by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf<String?>(null) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }

    // Runs one file operation at a time, so double taps cannot record twice
    fun io(block: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                error = null
            } catch (e: Exception) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) { runCatching { VideoEngine.load(dir) } }
        result.onSuccess {
            queue = it.pending
            decided = it.done
            if (it.pending.isEmpty() && it.done > 0) moving = true
        }.onFailure { error = it.message }
        loading = false
    }
    LaunchedEffect(moving) {
        if (moving) {
            val result = withContext(Dispatchers.IO) {
                runCatching { VideoEngine.execute(dir) { d, t -> moved = d to t } }
            }
            onExit(result.getOrElse { "Move failed: ${it.message}" })
        }
    }
    BackHandler { if (!moving && !busy) onExit(null) }

    if (moving) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Moving files") },
            text = { Text("${moved.first} / ${moved.second}") }
        )
        return
    }

    val current = queue.firstOrNull()
    val info by produceState("", current) {
        value = ""
        current?.let { f ->
            value = withContext(Dispatchers.IO) {
                val kbps = VideoEngine.readMeta(f)?.let { it.bps / 1000 } ?: "?"
                "%.1f MB, %s kbps".format(f.length() / 1048576.0, kbps)
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Text(current?.name ?: "", maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (current != null) Text("$info, ${decided + 1} / ${decided + queue.size}")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    io {
                        val previous = VideoEngine.undo(dir)
                        if (previous != null) {
                            queue = listOf(previous) + queue
                            decided--
                        }
                    }
                },
                enabled = decided > 0
            ) { Text("Undo") }
            Button({ if (!busy) moving = true }, enabled = !loading) { Text("Stop & Move") }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                current != null -> VideoPlayer(current, speed)
                loading -> CircularProgressIndicator()
                else -> Text("No videos to sort here.")
            }
        }
        TextButton(
            onClick = { speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f } },
            modifier = Modifier.align(Alignment.End)
        ) { Text("Speed ${speed.toString().removeSuffix(".0")}x") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "cut" to Color(0xFFB45309),
                "keep" to Color(0xFF15803D),
                "dlt" to Color(0xFFB91C1C)
            ).forEach { (target, color) ->
                Button(
                    onClick = {
                        val file = current ?: return@Button
                        io {
                            VideoEngine.record(dir, file, target)
                            queue = queue.drop(1)
                            decided++
                            if (queue.isEmpty()) moving = true
                        }
                    },
                    modifier = Modifier.weight(1f).height(80.dp),
                    enabled = current != null,
                    colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)
                ) { Text(target.uppercase(), style = MaterialTheme.typography.titleLarge) }
            }
        }
    }
}

@Composable
private fun VideoPlayer(file: File, speed: Float) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(file) {
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        player.playWhenReady = true
    }
    LaunchedEffect(speed) { player.setPlaybackSpeed(speed) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    var seekLabel by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = player
                    keepScreenOn = true
                    enableSwipeSeek(player) { text -> seekLabel = text }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        seekLabel?.let {
            Surface(color = Color.Black.copy(alpha = 0.7f), shape = RoundedCornerShape(12.dp)) {
                Text(it, Modifier.padding(16.dp, 10.dp), color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}
