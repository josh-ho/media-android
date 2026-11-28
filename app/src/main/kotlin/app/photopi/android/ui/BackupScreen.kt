package app.photopi.android.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import app.photopi.android.Graph
import app.photopi.android.MediaAccess
import app.photopi.android.Prefs
import app.photopi.android.ServerState
import app.photopi.android.SyncState

@Composable
fun BackupScreen(state: SyncState, prefs: Prefs, padding: PaddingValues, onFreeUp: () -> Unit) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Graph.engine.onAppVisible() }
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Hero(state) }

        // Things that need you.
        when (state.access) {
            MediaAccess.NONE -> item {
                Notice(Icons.Outlined.PhotoLibrary, MaterialTheme.colorScheme.primary, "Allow photo access", "PhotoPi needs access to your photos and videos to back them up.") {
                    Button(onClick = { permissions.launch(mediaPermissions()) }) { Text("Allow access") }
                }
            }
            MediaAccess.PARTIAL -> item {
                Notice(Icons.Outlined.PhotoLibrary, Attention, "Only some photos are shared", "PhotoPi can only back up the photos you picked. Allow all photos to back up everything.") {
                    TextButton(onClick = {
                        context.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }) { Text("Open settings") }
                }
            }
            MediaAccess.FULL -> Unit
        }
        if (state.canRead && !Graph.library.hasOriginalAccess()) {
            item {
                Notice(Icons.Outlined.WarningAmber, Attention, "Photo locations are left out",
                    "Android hides where photos were taken unless PhotoPi may read media locations, so backups wouldn't be exact originals.") {
                    Button(onClick = { permissions.launch(mediaPermissions()) }) { Text("Allow") }
                }
            }
        }
        (state.server as? ServerState.Untrusted)?.let { item { Notice(Icons.Outlined.GppBad, MaterialTheme.colorScheme.error, "Server not trusted", it.message) } }
        (state.server as? ServerState.Rejected)?.let { item { Notice(Icons.Outlined.GppBad, MaterialTheme.colorScheme.error, "This phone isn't allowed", it.message) } }
        state.lastError?.let { item { Notice(Icons.Outlined.ErrorOutline, Attention, "Something didn't upload", it) } }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(Icons.Outlined.CheckCircle, state.uploaded, "Backed up", Modifier.weight(1f))
                Stat(Icons.Outlined.Schedule, state.pending, "Waiting", Modifier.weight(1f))
                Stat(Icons.Outlined.ErrorOutline, state.failed, "Didn't upload", Modifier.weight(1f))
            }
        }

        item {
            SectionTitle("Your Pi")
            SectionCard {
                InfoRow(prefs.displayAddress, state.serverMessage)
                val free = state.freeBytes
                val total = state.totalBytes
                if (free != null && total != null && total > 0) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Storage", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { 1f - free.toFloat() / total },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "${Formatter.formatShortFileSize(context, free)} free of ${Formatter.formatShortFileSize(context, total)}",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.quarantined > 0) InfoRow("Held back for review", "${state.quarantined} file(s) failed the Pi's safety checks", Attention)
                if (state.damaged > 0) InfoRow("Damaged on the drive", "${state.damaged} file(s); re-uploading the ones on this phone", MaterialTheme.colorScheme.error)
                state.lastBackup?.let {
                    InfoRow("Last backup", DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString())
                }
            }
        }

        item {
            SectionTitle("On this phone")
            SectionCard {
                InfoRow("Photos and videos", "%,d %s".format(state.total, if (prefs.backupExisting) "in your library" else "since you started using PhotoPi"))
                ListItem(
                    headlineContent = { Text("Free up space") },
                    supportingContent = { Text("Remove photos that are safely on your Pi") },
                    leadingContent = { Icon(Icons.Outlined.CleaningServices, null) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable(onClick = onFreeUp),
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Hero(state: SyncState) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BackupRing(state, 132.dp)
        Spacer(Modifier.height(20.dp))
        Text(state.headline, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(state.subheadline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (state.running) {
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(progress = { state.currentFraction }, modifier = Modifier.fillMaxWidth(0.7f).clip(RoundedCornerShape(3.dp)))
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { Graph.engine.backUpNow() },
            enabled = state.isReady && !state.isAway && !state.running,
            modifier = Modifier.height(48.dp),
        ) {
            Text(if (state.running) "Backing up…" else "Back up now")
        }
    }
}

@Composable
private fun Stat(icon: ImageVector, value: Int, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(8.dp))
        Text("%,d".format(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoRow(title: String, value: String, tint: Color? = null) {
    ListItem(
        headlineContent = { Text(title, color = tint ?: Color.Unspecified) },
        supportingContent = { Text(value) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
