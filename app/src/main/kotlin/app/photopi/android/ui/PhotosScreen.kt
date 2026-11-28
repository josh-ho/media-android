package app.photopi.android.ui

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.photopi.android.Graph
import app.photopi.android.ServerState
import app.photopi.android.SyncState
import app.photopi.core.ApiException
import app.photopi.core.MediaItem
import app.photopi.core.PhotoPiApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Pages through the Pi's library (read-only, over the same mutual-TLS connection). */
class LibraryModel {
    val items = mutableStateListOf<MediaItem>()
    var next by mutableStateOf<String?>("")
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun load(reset: Boolean) {
        if (loading) return
        val cursor = if (reset) "" else next ?: return
        loading = true
        try {
            val api = Graph.engine.api() ?: throw ApiException.Unreachable(null)
            val page = withContext(Dispatchers.IO) { api.media(cursor.ifEmpty { null }) }
            if (reset) items.clear()
            items.addAll(page.items.filter { PhotoPiApi.isMediaId(it.id) })
            next = page.next.ifEmpty { null }
            error = null
        } catch (e: ApiException) {
            error = when {
                e is ApiException.Http && e.code == 404 -> "Browsing is turned off on your Pi (app_library_access in photopi.yaml)."
                e is ApiException.Http && e.code == 403 -> "Your library can only be browsed on your home network."
                e is ApiException.DeviceRejected -> "Your Pi doesn't accept this phone any more."
                else -> "Can't reach your Pi right now."
            }
        } finally {
            loading = false
        }
    }
}

private fun monthOf(item: MediaItem): String = runCatching {
    Instant.parse(item.takenAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMMM yyyy"))
}.getOrDefault("")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(library: LibraryModel, state: SyncState, padding: PaddingValues, onOpen: (Int) -> Unit, onShowBackup: () -> Unit) {
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    val connected = state.server is ServerState.Connected

    LaunchedEffect(connected) { if (connected && library.items.isEmpty()) library.load(reset = true) }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last > grid.layoutInfo.totalItemsCount - 40 && library.next != null && connected) library.load(reset = false)
        }
    }

    PullToRefreshBox(
        isRefreshing = library.loading && library.items.isNotEmpty(),
        onRefresh = { scope.launch { library.load(reset = true) } },
        modifier = Modifier.fillMaxSize().padding(padding),
    ) {
        if (library.items.isEmpty()) {
            EmptyLibrary(state, library, onShowBackup)
        } else {
            // Month headers, like Google Photos.
            val groups = remember(library.items.size) {
                library.items.withIndex().groupBy { monthOf(it.value) }.toList()
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(88.dp), state = grid,
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { BackupChip(state, onShowBackup) }
                for ((month, entries) in groups) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "h-$month") {
                        Text(
                            month, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 10.dp),
                        )
                    }
                    items(entries, key = { it.value.id }) { (index, item) ->
                        Box(Modifier.aspectRatio(1f).clickable { onOpen(index) }) {
                            PiImage(item.id, "thumb", ContentScale.Crop, Modifier.fillMaxSize())
                            if (item.isVideo) {
                                Text(
                                    duration(item.dur), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                                        .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                if (library.loading) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }
}

private fun duration(seconds: Double?): String {
    val total = (seconds ?: 0.0).toInt()
    return if (total >= 3600) "%d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60) else "%d:%02d".format(total / 60, total % 60)
}

/** A slim status line above the grid ("Backing up 12 items…"). */
@Composable
private fun BackupChip(state: SyncState, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackupRing(state, 26.dp)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(state.headline, style = MaterialTheme.typography.titleSmall)
            Text(state.subheadline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun EmptyLibrary(state: SyncState, library: LibraryModel, onShowBackup: () -> Unit) {
    val scope = rememberCoroutineScope()
    val (icon, title, text) = when {
        state.isAway -> Triple(Icons.Outlined.Home, "Your library is at home", "Your photos are on your Pi. Connect to your home Wi-Fi to browse them.")
        library.error != null -> Triple(Icons.Outlined.CloudOff, "Can't show your library", library.error!!)
        library.loading || state.server is ServerState.Checking -> Triple(Icons.Outlined.PhotoLibrary, "Loading…", "")
        else -> Triple(Icons.Outlined.PhotoLibrary, "No photos yet", "Photos and videos appear here once they're on your Pi.")
    }
    Column(
        Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.size(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (text.isNotEmpty()) {
            Spacer(Modifier.size(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.size(20.dp))
        if (library.error != null) {
            FilledTonalButton(onClick = { scope.launch { library.load(reset = true) } }) { Text("Try again") }
        } else if (!state.isAway) {
            FilledTonalButton(onClick = onShowBackup) { Text("See backup status") }
        }
    }
}

/** Full-screen viewer: swipe between items; videos are fetched from the Pi and played. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewerScreen(library: LibraryModel, start: Int, onBack: () -> Unit) {
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (library.items.size - 1).coerceAtLeast(0))) { library.items.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { library.items[it].id }) { page ->
            val item = library.items[page]
            if (item.isVideo) {
                VideoPage(item, active = pager.currentPage == page)
            } else {
                PiImage(item.id, if (item.preview) "preview" else "thumb", ContentScale.Fit, Modifier.fillMaxSize(), fallback = "thumb")
            }
        }
        val current = library.items.getOrNull(pager.currentPage)
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).statusBarsPadding().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            current?.let {
                Column {
                    val date = runCatching {
                        Instant.parse(it.takenAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
                    }.getOrDefault("")
                    Text(date, color = Color.White, style = MaterialTheme.typography.titleSmall)
                    it.name?.let { name -> Text(name, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun VideoPage(item: MediaItem, active: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember(item.id) { mutableStateOf<File?>(null) }
    var loading by remember(item.id) { mutableStateOf(false) }
    var failed by remember(item.id) { mutableStateOf(false) }

    DisposableEffect(item.id) {
        onDispose { file?.delete() } // played files never linger on the phone
    }
    LaunchedEffect(active) { if (!active) { file?.delete(); file = null } }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val playing = file
        if (playing != null) {
            AndroidView(factory = { ctx ->
                VideoView(ctx).apply {
                    setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                    setVideoPath(playing.path)
                    setOnPreparedListener { start() }
                }
            }, modifier = Modifier.fillMaxSize())
        } else {
            PiImage(item.id, if (item.preview) "preview" else "thumb", ContentScale.Fit, Modifier.fillMaxSize(), fallback = "thumb")
            if (loading) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.size(12.dp))
                    LinearProgressIndicator(Modifier.size(120.dp, 3.dp))
                }
            } else {
                IconButton(
                    onClick = {
                        loading = true
                        failed = false
                        scope.launch {
                            val ext = if (item.mime == "video/quicktime") "mov" else "mp4"
                            val dir = File(context.cacheDir, "play").apply { mkdirs() }
                            val dest = File(dir, "${item.id}.$ext")
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { Graph.engine.api()?.downloadOriginal(item.id, dest) != null }.getOrDefault(false)
                            }
                            if (ok) file = dest else { dest.delete(); failed = true }
                            loading = false
                        }
                    },
                    modifier = Modifier.size(72.dp).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(36.dp)),
                ) { Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(40.dp)) }
                if (failed) {
                    Text(
                        "Couldn't load this video from your Pi.", color = Color.White,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp),
                    )
                }
            }
        }
    }
}
