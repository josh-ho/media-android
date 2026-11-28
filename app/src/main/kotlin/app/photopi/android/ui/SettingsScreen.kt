package app.photopi.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.photopi.android.Graph
import app.photopi.android.Prefs
import app.photopi.android.Setup
import app.photopi.core.Addresses
import app.photopi.core.SetupLink
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val prefs by Graph.settings.flow.collectAsStateWithLifecycle()
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(prefs.host) }
    var port by remember { mutableStateOf(prefs.port.toString()) }
    var remoteHost by remember { mutableStateOf(prefs.remoteHost) }
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var replaceLink by remember { mutableStateOf<SetupLink?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun change(block: (Prefs) -> Prefs) {
        Graph.settings.update(block)
        Graph.engine.settingsChanged()
    }

    // Save the typed server details when leaving the screen.
    DisposableEffect(Unit) {
        onDispose {
            val p = port.toIntOrNull()
            val h = host.trim()
            val r = remoteHost.trim()
            Graph.settings.update {
                it.copy(
                    host = if (Addresses.isValidHost(h)) h else it.host,
                    port = if (p != null && p in 1..65535) p else it.port,
                    remoteHost = if (r.isEmpty() || Addresses.isTailscale(r)) r else it.remoteHost,
                )
            }
            Graph.engine.settingsChanged()
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                SectionTitle("Server")
                SectionCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        OutlinedTextField(
                            value = host, onValueChange = { host = it.trim() }, label = { Text("Pi address") },
                            isError = host.isNotEmpty() && !Addresses.isValidHost(host), singleLine = true,
                            supportingText = { Text("Just the IP address or hostname, no https:// and no port.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) }, label = { Text("Upload port") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                SectionTitle("Device certificate")
                SectionCard {
                    val id = state.identity
                    if (id != null) {
                        Info("This phone", id.deviceName)
                        Info("Pi certificate", id.caFingerprint, mono = true)
                        Info("Expires", DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(id.expiresAt)))
                    } else {
                        Info("Not set up", "Scan a setup code from your Pi.")
                    }
                    Action("Replace with setup code…") {
                        scanSetupCode(context, { text ->
                            val link = SetupLink.parse(text)
                            if (link == null) message = "That isn't a PhotoPi setup code." else replaceLink = link
                        }) { message = it }
                    }
                    if (id != null) Action("Remove certificate", destructive = true) { confirmRemove = true }
                    Hint("Kept in this phone's secure hardware: it can't be copied out, isn't backed up, and never leaves this phone. To block this phone, run ./photopi revoke-device on your Pi.")
                }
            }

            item {
                SectionTitle("Backup")
                SectionCard {
                    Toggle("Only back up at home", "PhotoPi only connects when this phone is on the same Wi-Fi as your Pi. Away from home it doesn't contact the server at all.", prefs.homeOnly) { on -> change { it.copy(homeOnly = on) } }
                    if (!prefs.homeOnly) Toggle("Upload on Wi-Fi only", null, prefs.wifiOnly) { on -> change { it.copy(wifiOnly = on) } }
                    Toggle("Include videos", null, prefs.includeVideos) { on -> change { it.copy(includeVideos = on) } }
                    Toggle(
                        "Also back up older items",
                        if (prefs.backupExisting) "Your whole library is uploaded, newest first."
                        else "Only photos and videos added after ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(prefs.backupSince * 1000))} are uploaded.",
                        prefs.backupExisting,
                    ) { on -> change { it.copy(backupExisting = on) } }
                }
            }

            item {
                SectionTitle("Away from home (Tailscale)")
                SectionCard {
                    Toggle("Back up away from home", "Uploads through Tailscale when you're away. Needs the Tailscale app connected on this phone. Your certificate and your Pi's pinned identity still protect every upload.", prefs.remoteUploads) { on -> change { it.copy(remoteUploads = on) } }
                    if (prefs.remoteUploads) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            OutlinedTextField(
                                value = remoteHost, onValueChange = { remoteHost = it.trim() }, label = { Text("Pi's Tailscale address (100.x.y.z)") },
                                isError = remoteHost.isNotEmpty() && !Addresses.isTailscale(remoteHost), singleLine = true,
                                supportingText = { Text("Run  tailscale ip -4  on the Pi.") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Toggle("Use mobile data", "Otherwise only on Wi-Fi.", prefs.cellularWhenAway) { on -> change { it.copy(cellularWhenAway = on) } }
                    }
                }
            }

            item {
                SectionTitle("Alerts")
                SectionCard {
                    Toggle("Notify me about problems", "If backups stall for 3 days at home, your Pi's drive is nearly full, files are held back or damaged, or this phone's certificate is about to expire.", prefs.alerts) { on -> change { it.copy(alerts = on) } }
                }
            }

            item {
                SectionTitle("Maintenance")
                SectionCard {
                    Action("Retry failed items") { Graph.engine.retryFailed(); message = "PhotoPi will try those items again." }
                    Action("Reset upload history…", destructive = true) { confirmReset = true }
                    Hint("PhotoPi checks every item again. Files already on your Pi are recognised and not uploaded twice.")
                }
            }

            item {
                SectionTitle("About")
                SectionCard {
                    Hint("Uploads use mutual TLS 1.3. The app trusts only your Pi's own certificate authority, and your Pi only accepts certificates it issued. Photos shown here are loaded straight from your Pi and never stored on this phone.")
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    replaceLink?.let { link -> EnrollSheet(link, onDismiss = { replaceLink = null }) }
    message?.let {
        AlertDialog(onDismissRequest = { message = null }, confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } }, text = { Text(it) })
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove certificate?") },
            text = { Text("Uploads stop until you set this phone up again.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; Graph.engine.removeIdentity(); onBack() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset upload history?") },
            text = { Text("PhotoPi will check every photo again. Nothing is uploaded twice.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; scope.launch { Graph.engine.resetHistory() } }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) { { Text(subtitle) } } else null,
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

@Composable
private fun Info(title: String, value: String, mono: Boolean = false) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(value, fontFamily = if (mono) FontFamily.Monospace else null, style = if (mono) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Action(title: String, destructive: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}
