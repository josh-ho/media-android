package app.photopi.android.ui

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.photopi.android.Graph
import app.photopi.android.MediaAccess
import app.photopi.android.Notifications
import app.photopi.android.Setup
import app.photopi.core.SetupLink
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableIntStateOf(if (state.configured) 2 else 0) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(targetState = page, label = "onboarding") { current ->
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                when (current) {
                    0 -> Welcome { page = 1 }
                    1 -> Connect(onConnected = { page = 2 })
                    else -> Permissions(onDone)
                }
            }
        }
    }
}

@Composable
private fun AppBadge(size: Int = 88) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.28).dp)).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size((size * 0.5).dp))
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Welcome(next: () -> Unit) {
    Spacer(Modifier.height(32.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { AppBadge() }
    Spacer(Modifier.height(28.dp))
    Text(
        "Your photos, on your own Pi", style = MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    Text(
        "PhotoPi backs up every photo and video from this phone to the Raspberry Pi at home. Nothing goes to the cloud.",
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(28.dp))
    Feature(Icons.Outlined.Lock, "Private by design", "Only your Pi can receive your photos, and only phones you approve can send them.")
    Feature(Icons.Outlined.Home, "Backs up at home", "New photos upload automatically on your home Wi-Fi.")
    Feature(Icons.Outlined.VerifiedUser, "Checked end to end", "Every file is fingerprinted, so nothing is lost or changed on the way.")
    Spacer(Modifier.height(28.dp))
    Button(onClick = next, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Get started") }
}

/** Opens Google's code scanner (no camera permission needed: it runs in Play services). */
fun scanSetupCode(context: Context, onText: (String) -> Unit, onError: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { barcode -> barcode.rawValue?.let(onText) }
        .addOnFailureListener { onError("The code scanner isn't available on this phone. Paste the setup link instead.") }
}

@Composable
private fun Connect(onConnected: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = buttons, 1 = paste link, 2 = file
    var linkText by rememberSaveable { mutableStateOf("") }
    var fileUri by remember { mutableStateOf<Uri?>(null) }
    var password by remember { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf("") }

    fun enroll(text: String) {
        val link = SetupLink.parse(text)
        if (link == null) {
            error = "That isn't a PhotoPi setup code. Run ./photopi add-device on your Pi to get one."
            return
        }
        busy = true
        error = null
        scope.launch {
            runCatching { Setup.enroll(link) }
                .onSuccess { onConnected() }
                .onFailure { error = Setup.message(it) }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) fileUri = uri }

    Spacer(Modifier.height(24.dp))
    Text("Connect to your Pi", style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(8.dp))
    Text(
        "On your Pi, run  ./photopi add-device my-phone. It shows a QR code that works once, for 15 minutes.",
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(28.dp))
    Button(
        onClick = { error = null; scanSetupCode(context, ::enroll) { error = it; mode = 1 } },
        enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Icon(Icons.Outlined.QrCodeScanner, null)
        Spacer(Modifier.size(8.dp))
        Text("Scan setup code")
    }
    Spacer(Modifier.height(10.dp))
    OutlinedButton(onClick = { mode = 1 }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Icon(Icons.Outlined.Link, null)
        Spacer(Modifier.size(8.dp))
        Text("Paste setup link")
    }
    if (mode == 1) {
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = linkText, onValueChange = { linkText = it }, label = { Text("photopi://enroll?…") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { enroll(linkText) }, enabled = !busy && linkText.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Connect") }
    }
    Spacer(Modifier.height(6.dp))
    TextButton(onClick = { mode = 2 }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Use a certificate file instead") }
    if (mode == 2) {
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (fileUri == null) "Choose .photopi file" else "File chosen ✓")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it }, label = { Text("Password from ./photopi add-device") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = host, onValueChange = { host = it.trim() }, label = { Text("Pi address, e.g. 192.168.1.50") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val uri = fileUri ?: return@Button
                busy = true
                error = null
                scope.launch {
                    runCatching { Setup.importFile(context, uri, password, host) }
                        .onSuccess { password = ""; onConnected() }
                        .onFailure { error = Setup.message(it) }
                    busy = false
                }
            },
            enabled = !busy && fileUri != null && password.isNotEmpty() && host.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Import") }
        Text(
            "Delete the file from the Pi after importing. The key is moved into this phone's secure hardware and can't be copied out.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    if (busy) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(12.dp))
            Text("Connecting securely…")
        }
    }
    error?.let {
        Spacer(Modifier.height(16.dp))
        Notice(Icons.Outlined.Lock, MaterialTheme.colorScheme.error, "Couldn't connect", it)
    }
}

fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
}

@Composable
private fun Permissions(onDone: () -> Unit) {
    val context = LocalContext.current
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    val prefs by Graph.settings.flow.collectAsStateWithLifecycle()
    var notifications by remember { mutableStateOf(Notifications.canNotify(context)) }
    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Graph.engine.onAppVisible() }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifications = it }

    Spacer(Modifier.height(24.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
    }
    Spacer(Modifier.height(16.dp))
    Text("Connected to your Pi", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    state.identity?.let { id ->
        Text(
            "This phone is “${id.deviceName}”.\nPi certificate ${id.caFingerprint.take(23)}…",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), fontFamily = FontFamily.Monospace,
        )
    }
    Spacer(Modifier.height(28.dp))
    SectionCard {
        PermissionRow(
            Icons.Outlined.PhotoLibrary, "Photos and videos",
            when (state.access) {
                MediaAccess.FULL -> "Allowed"
                MediaAccess.PARTIAL -> "Only some photos are shared with PhotoPi"
                MediaAccess.NONE -> "Needed to back them up"
            },
            done = state.access == MediaAccess.FULL,
        ) { mediaLauncher.launch(mediaPermissions()) }
        if (Build.VERSION.SDK_INT >= 33) {
            PermissionRow(Icons.Outlined.Notifications, "Notifications", "Backup progress, and a heads-up if backups stall or your Pi fills up", notifications) {
                notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CloudUpload, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text("Back up photos I already have", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (prefs.backupExisting) "Your whole library, newest first" else "Only new photos and videos",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = prefs.backupExisting, onCheckedChange = { on -> Graph.settings.update { it.copy(backupExisting = on) } })
        }
    }
    Spacer(Modifier.height(28.dp))
    Button(onClick = { onDone(); Graph.engine.settingsChanged() }, enabled = state.canRead, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Text("Start backing up")
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, subtitle: String, done: Boolean, onAllow: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (done) {
            Icon(Icons.Outlined.CheckCircle, "Allowed", tint = MaterialTheme.colorScheme.primary)
        } else {
            Button(onClick = onAllow) { Text("Allow") }
        }
    }
}

/**
 * Confirms a setup link opened from outside the app (camera, browser).
 * Never connects silently: a web page could open such a link.
 */
@Composable
fun EnrollSheet(link: SetupLink, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val replacing = state.identity != null
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (replacing) "Switch to a different Pi?" else "Connect to this Pi?") },
        text = {
            Column {
                Text("Address: ${link.host}")
                Text("Pi certificate:", modifier = Modifier.padding(top = 8.dp))
                Text(Setup.formatFingerprint(link.caFingerprint), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text(
                    if (replacing) {
                        "This replaces your current connection. Only continue if you just ran ./photopi add-device on your own Pi."
                    } else {
                        "Only continue if you just ran ./photopi add-device on your own Pi."
                    },
                    modifier = Modifier.padding(top = 12.dp), fontWeight = if (replacing) FontWeight.Medium else null,
                )
                if (busy) CircularProgressIndicator(Modifier.padding(top = 12.dp).size(24.dp), strokeWidth = 2.dp)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    runCatching { Setup.enroll(link) }.onSuccess { onDismiss() }.onFailure { error = Setup.message(it) }
                    busy = false
                }
            }) { Text(if (replacing) "Switch" else "Connect") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
