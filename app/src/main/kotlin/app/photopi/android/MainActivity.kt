package app.photopi.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.photopi.android.ui.EnrollSheet
import app.photopi.android.ui.MainScreen
import app.photopi.android.ui.OnboardingScreen
import app.photopi.android.ui.PhotoPiTheme
import app.photopi.core.SetupLink
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** A photopi://enroll link opened from the camera app or a browser. Always confirmed first. */
    private val incomingLink = MutableStateFlow<SetupLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent {
            PhotoPiTheme {
                val link by incomingLink.collectAsStateWithLifecycle()
                Root(link) { incomingLink.value = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        Graph.engine.onAppVisible()
    }

    private fun handle(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        incomingLink.value = intent.dataString?.let(SetupLink::parse)
        intent.data = null // don't act on it again after rotation
    }
}

@Composable
private fun Root(link: SetupLink?, clearLink: () -> Unit) {
    val prefs by Graph.settings.flow.collectAsStateWithLifecycle()
    val state by Graph.engine.state.collectAsStateWithLifecycle()
    var finishedOnboarding by remember { mutableStateOf(prefs.onboarded) }

    if (finishedOnboarding && state.configured) {
        MainScreen()
    } else {
        OnboardingScreen(onDone = {
            Graph.settings.update { it.copy(onboarded = true) }
            finishedOnboarding = true
        })
    }
    if (link != null) EnrollSheet(link, onDismiss = clearLink)
}
