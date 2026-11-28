package app.photopi.android.ui

import android.app.Activity
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.photopi.android.Graph
import app.photopi.android.LocalMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Moves photos and videos to the phone's trash once each one is confirmed
 * on the Pi (by SHA-256, asked right before). Android asks for confirmation,
 * and trashed items can be restored for 30 days.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FreeUpSpaceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    var days by remember { mutableIntStateOf(30) }
    var keepFavorites by remember { mutableStateOf(true) }
    var phase by remember { mutableStateOf("idle") } // idle, checking, ready, confirming, done
    var verified by remember { mutableStateOf<List<LocalMedia>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }

    fun reset() {
        phase = "idle"
        verified = emptyList()
        message = null
    }

    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            message = "Moved %,d items to the trash on this phone. They're safe on your Pi.".format(verified.size)
            verified = emptyList()
            phase = "done"
            scope.launch { Graph.engine.refreshCounts() }
        } else {
            phase = "ready" // "Don't allow" in Android's prompt
        }
    }

    fun check() {
        phase = "checking"
        message = null
        scope.launch {
            val cutoff = if (days == 0) Long.MAX_VALUE else System.currentTimeMillis() - days * 86_400_000L
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val ledger = Graph.ledger
                    val candidates = ArrayList<Pair<LocalMedia, String>>()
                    Graph.library.forEach(includeVideos = true, sinceSeconds = null) { item ->
                        if (item.takenAtMillis >= cutoff || (keepFavorites && item.favorite)) return@forEach
                        if (!ledger.isUploaded(item.key, item.size, item.modified)) return@forEach
                        // Only exact originals: a copy without location data doesn't replace the photo.
                        ledger.entry(item.key)?.takeIf { it.original }?.let { candidates += item to it.sha }
                    }
                    val api = Graph.engine.api() ?: error("not connected")
                    val present = api.verify(candidates.map { it.second })
                    candidates.filter { it.second in present }.map { it.first }
                }
            }
            result.onSuccess {
                verified = it
                phase = "ready"
            }.onFailure {
                message = "Couldn't check with your Pi. Nothing will be deleted."
                phase = "idle"
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Free up space") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Older than", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7 to "1 week", 30 to "1 month", 90 to "3 months", 365 to "1 year", 0 to "Any age").forEach { (value, label) ->
                    FilterChip(selected = days == value, onClick = { days = value; reset() }, label = { Text(label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep favourites on this phone", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = keepFavorites, onCheckedChange = { keepFavorites = it; reset() })
            }
            Text(
                "Only items whose exact file is confirmed on your Pi are included.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            when (phase) {
                "checking" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(12.dp))
                    Text("Checking with your Pi…")
                }
                "ready", "confirming" -> if (verified.isEmpty()) {
                    Notice(Icons.Outlined.CloudDone, MaterialTheme.colorScheme.primary, "Nothing to free up", "No items match these settings.")
                } else {
                    Notice(Icons.Outlined.VerifiedUser, MaterialTheme.colorScheme.tertiary, "%,d items are safely on your Pi".format(verified.size),
                        "Each one was matched by its SHA-256 fingerprint just now.")
                    Button(
                        onClick = {
                            phase = "confirming"
                            val request = MediaStore.createTrashRequest(context.contentResolver, verified.map { it.uri }, true)
                            trash.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Icon(Icons.Outlined.Delete, null)
                        Spacer(Modifier.size(8.dp))
                        Text("Move %,d to trash".format(verified.size))
                    }
                }
                "done" -> Notice(Icons.Outlined.CloudDone, MaterialTheme.colorScheme.tertiary, "Done", message.orEmpty())
                else -> {
                    message?.let { Notice(Icons.Outlined.Info, Attention, "Not checked", it) }
                    Button(onClick = { check() }, enabled = !state.isAway, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Check what's safely on my Pi")
                    }
                    if (state.isAway) {
                        Text("Connect to your home Wi-Fi first: PhotoPi checks with your Pi before removing anything.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Trashed items can be restored for 30 days. If you also use Google Photos, deleting here doesn't remove its cloud copies.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            )
        }
    }
}
