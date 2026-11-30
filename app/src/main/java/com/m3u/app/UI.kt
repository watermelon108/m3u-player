package com.m3u.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF8AB4F8),
            onPrimary = Color(0xFF0F1115),
            secondary = Color(0xFFF28B82),
            background = Color(0xFF0F1115),
            surface = Color(0xFF1A1D23),
            surfaceVariant = Color(0xFF262A33),
            onBackground = Color.White,
            onSurface = Color.White,
            onSurfaceVariant = Color(0xFFB8BDC7)
        ),
        content = content
    )
}

enum class LibFilter(val label: String) {
    ALL("Sab"),
    FAV("★ Favourite"),
    LIKE("♥ Liked"),
    PLAN("Plan to watch"),
    WATCH("Watching"),
    DONE("Completed")
}

@Composable
fun AppRoot(vm: AppViewModel) {
    val sources by vm.sources.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<Item?>(null) }

    val allItems = sources.flatMap { it.items }
    val detail = allItems.find { it.id == detailId }
    val openSource = sources.find { it.id == openSourceId }

    val now = playing
    if (now != null) {
        PlayerScreen(now) { playing = null }
        return
    }

    BackHandler(enabled = openSource != null) { openSourceId = null }

    Scaffold(
        bottomBar = {
            NavigationBar {
                val tabs = listOf(
                    "Sources" to "📚",
                    "Library" to "⭐",
                    "Downloads" to "⬇",
                    "Settings" to "⚙"
                )
                tabs.forEachIndexed { i, (label, emoji) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = {
                            tab = i
                            openSourceId = null
                        },
                        icon = { Text(emoji) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { pv ->
        Box(Modifier.fillMaxSize().padding(pv)) {
            when (tab) {
                0 -> if (openSource == null) {
                    SourcesTab(vm, sources) { openSourceId = it.id }
                } else {
                    SourceItemsScreen(
                        source = openSource,
                        vm = vm,
                        onBack = { openSourceId = null },
                        onItem = { detailId = it.id }
                    )
                }
                1 -> LibraryTab(sources) { detailId = it.id }
                2 -> DownloadsTab(vm)
                else -> SettingsTab(vm)
            }
        }
    }

    if (detail != null) {
        ItemSheet(
            item = detail,
            vm = vm,
            onPlay = {
                playing = detail
                detailId = null
            },
            onDismiss = { detailId = null }
        )
    }
}

@Composable
fun SourcesTab(vm: AppViewModel, sources: List<Source>, onOpen: (Source) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    val checking by vm.checking.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Sources", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "M3U playlist, HLS (.m3u8), ya MKV/MP4 link add karo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            singleLine = true,
            label = { Text("Link paste karo") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                vm.addSource(link)
                link = ""
            },
            enabled = !checking && link.isNotBlank()
        ) {
            Text(if (checking) "Check ho raha hai..." else "Add source")
        }
        if (message.isNotEmpty()) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        if (sources.isEmpty()) {
            Text(
                "Abhi koi source nahi. Upar link paste karke Add dabao.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(sources, key = { it.id }) { s ->
                Card(
                    onClick = { onOpen(s) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.name,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${s.items.size} items",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = { vm.removeSource(s.id) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@Composable
fun SourceItemsScreen(
    source: Source,
    vm: AppViewModel,
    onBack: () -> Unit,
    onItem: (Item) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = source.items.filter {
        query.isBlank() || it.title.contains(query, ignoreCase = true)
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back") }
            Text(
                source.name,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("Search") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${shown.size} items",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall
            )
            Button(onClick = { vm.download(source.items) }) { Text("Download all") }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.id }) { item ->
                ItemRow(item) { onItem(item) }
            }
        }
    }
}

@Composable
fun LibraryTab(sources: List<Source>, onItem: (Item) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(LibFilter.ALL) }
    val all = sources.flatMap { it.items }
    val shown = all.filter {
        when (filter) {
            LibFilter.ALL -> true
            LibFilter.FAV -> it.favourite
            LibFilter.LIKE -> it.liked
            LibFilter.PLAN -> it.tag == Tag.PLAN
            LibFilter.WATCH -> it.tag == Tag.WATCHING
            LibFilter.DONE -> it.tag == Tag.COMPLETED
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Library", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            LibFilter.entries.forEach { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.label) },
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            Text(
                "Yahan koi item nahi. Source ke item par tap karke tag ya favourite lagao.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.id }) { item ->
                ItemRow(item) { onItem(item) }
            }
        }
    }
}

@Composable
fun DownloadsTab(vm: AppViewModel) {
    val tasks by vm.downloads.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Downloads", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Row {
            OutlinedButton(onClick = { vm.stopDownloads() }) { Text("Stop") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { vm.clearFinished() }) { Text("Clear finished") }
        }
        Spacer(Modifier.height(8.dp))
        if (tasks.isEmpty()) {
            Text("Abhi koi download nahi.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(tasks, key = { it.id }) { t ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            t.title,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = t.progress,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        )
                        Text(
                            "${(t.progress * 100).toInt()}%  •  ${t.status}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsTab(vm: AppViewModel) {
    val parallel by vm.parallel.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Download speed", fontWeight = FontWeight.SemiBold)
                Text(
                    "Ek file ke liye ek saath kitne connections. Zyada = fast, par weak net par kam rakho.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { vm.setParallel(parallel - 1) },
                        enabled = parallel > 1
                    ) { Text("−") }
                    Text("  $parallel  ", fontWeight = FontWeight.Bold)
                    OutlinedButton(
                        onClick = { vm.setParallel(parallel + 1) },
                        enabled = parallel < 8
                    ) { Text("+") }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Download folder", fontWeight = FontWeight.SemiBold)
                Text(vm.downloadFolder(), style = MaterialTheme.typography.bodySmall)
                Text(
                    "Ye app ka private folder hai. File manager mein Android > data > com.m3u.app mein milegi.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Data", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Button(onClick = { vm.clearAll() }) { Text("Sab sources delete karo") }
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("About", fontWeight = FontWeight.SemiBold)
                Text(
                    "M3U Player v1.0. Player: ExoPlayer (Media3). Sirf bina login wale links chalte hain. DRM content support nahi hai.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
fun ItemRow(item: Item, onClick: () -> Unit) {
    val tags = buildList {
        if (item.tag != Tag.NONE) add(item.tag.label)
        if (item.favourite) add("★ Favourite")
        if (item.liked) add("♥ Liked")
        if (item.hls) add("HLS")
    }
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                item.title,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (tags.isEmpty()) "Tap karke options dekho" else tags.joinToString("  •  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemSheet(item: Item, vm: AppViewModel, onPlay: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onPlay, modifier = Modifier.fillMaxWidth()) { Text("▶  Play") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { vm.download(listOf(item)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("⬇  Download") }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = item.favourite,
                    onClick = { vm.updateItem(item.copy(favourite = !item.favourite)) },
                    label = { Text("★ Favourite") }
                )
                FilterChip(
                    selected = item.liked,
                    onClick = { vm.updateItem(item.copy(liked = !item.liked)) },
                    label = { Text("♥ Like") }
                )
            }
            Spacer(Modifier.height(16.dp))
            Text("Status", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Tag.entries.forEach { t ->
                    FilterChip(
                        selected = item.tag == t,
                        onClick = { vm.updateItem(item.copy(tag = t)) },
                        label = { Text(t.label) }
                    )
                }
            }
        }
    }
}

@Composable
fun PlayerScreen(item: Item, onClose: () -> Unit) {
    val context = LocalContext.current
    val exo = remember(item.url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(item.url))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(exo) {
        onDispose { exo.release() }
    }
    BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onClose) { Text("← Back", color = Color.White) }
            Text(
                item.title,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exo
                    useController = true
                }
            }
        )
    }
}
