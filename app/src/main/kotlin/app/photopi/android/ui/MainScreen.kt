package app.photopi.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.photopi.android.Graph

private sealed interface Overlay {
    data object Settings : Overlay
    data object FreeUp : Overlay
    data class Viewer(val index: Int) : Overlay
}

/** Two tabs, Google Photos-style: your library first, backup status second. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    val prefs by Graph.settings.flow.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    val library = remember { LibraryModel() }

    BackHandler(enabled = overlay != null) { overlay = null }
    when (val current = overlay) {
        Overlay.Settings -> return SettingsScreen(onBack = { overlay = null })
        Overlay.FreeUp -> return FreeUpSpaceScreen(onBack = { overlay = null })
        is Overlay.Viewer -> return ViewerScreen(library, current.index, onBack = { overlay = null })
        null -> Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (tab == 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(17.dp))
                            }
                            Spacer(Modifier.size(10.dp))
                            Text("PhotoPi", fontWeight = FontWeight.Medium)
                        }
                    } else {
                        Text("Backup")
                    }
                },
                actions = {
                    if (tab == 0) {
                        BackupRing(state, 30.dp, Modifier.padding(end = 12.dp).clip(CircleShape).clickable { tab = 1 })
                    } else {
                        IconButton(onClick = { overlay = Overlay.Settings }) { Icon(Icons.Outlined.Settings, "Settings") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 }, label = { Text("Photos") },
                    icon = { Icon(if (tab == 0) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary, null) },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 }, label = { Text("Backup") },
                    icon = {
                        BadgedBox(badge = { if (state.failed > 0) Badge { Text("${state.failed}") } }) {
                            Icon(if (tab == 1) Icons.Filled.Backup else Icons.Outlined.Backup, null)
                        }
                    },
                )
            }
        },
    ) { padding ->
        if (tab == 0) {
            PhotosScreen(library, state, padding, onOpen = { overlay = Overlay.Viewer(it) }, onShowBackup = { tab = 1 })
        } else {
            BackupScreen(state, prefs, padding, onFreeUp = { overlay = Overlay.FreeUp })
        }
    }
}
