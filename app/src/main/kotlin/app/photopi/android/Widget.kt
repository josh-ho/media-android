package app.photopi.android

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Date

/** What the home-screen widget shows; written by the app, read by the widget. */
data class WidgetStatus(
    val state: State,
    val headline: String,
    val detail: String,
    val pending: Int,
    val uploaded: Int,
    val failed: Int,
    val total: Int,
    val lastBackup: Long,
    val server: String,
    val serverStatus: String,
    val updatedAt: Long,
) {
    enum class State(val chip: String) {
        UP_TO_DATE("Backed up"), BACKING_UP("Backing up"), WAITING("Waiting"),
        AWAY("Away"), ATTENTION("Needs attention"), NOT_SET_UP("Set up"),
    }

    val fraction: Float get() = if (total == 0) 1f else (uploaded.toFloat() / total).coerceIn(0f, 1f)

    private fun sameContent(other: WidgetStatus?) = other != null && copy(updatedAt = 0) == other.copy(updatedAt = 0)

    companion object {
        val flow = MutableStateFlow<WidgetStatus?>(null)

        val notSetUp = WidgetStatus(State.NOT_SET_UP, "Finish setting up", "Open PhotoPi and scan the setup code from your Pi.",
            0, 0, 0, 0, 0, "No server yet", "", 0)

        fun from(s: SyncState, prefs: Prefs): WidgetStatus {
            val state = when {
                !s.isReady -> State.NOT_SET_UP
                s.isAway -> if (s.pending == 0) State.UP_TO_DATE else State.AWAY
                s.needsAttention -> State.ATTENTION
                s.running -> State.BACKING_UP
                s.pending == 0 -> State.UP_TO_DATE
                else -> State.WAITING
            }
            val serverStatus = when (s.server) {
                is ServerState.Connected -> if (s.route == Route.TAILSCALE) "Connected via Tailscale" else "Connected"
                ServerState.Away -> "Away from home"
                is ServerState.Unreachable -> "Not reachable"
                is ServerState.Rejected, is ServerState.Untrusted -> "Needs attention"
                ServerState.Checking -> "Checking…"
                else -> ""
            }
            return WidgetStatus(state, s.headline, s.subheadline, s.pending, s.uploaded, s.failed, s.total,
                s.lastBackup ?: 0, if (prefs.isServerValid) prefs.displayAddress else "No server yet", serverStatus,
                System.currentTimeMillis())
        }

        fun load(context: Context): WidgetStatus? {
            val p = context.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val state = p.getString("state", null)?.let { name -> State.entries.firstOrNull { it.name == name } } ?: return null
            return WidgetStatus(state, p.getString("headline", "").orEmpty(), p.getString("detail", "").orEmpty(),
                p.getInt("pending", 0), p.getInt("uploaded", 0), p.getInt("failed", 0), p.getInt("total", 0),
                p.getLong("lastBackup", 0), p.getString("server", "").orEmpty(), p.getString("serverStatus", "").orEmpty(),
                p.getLong("updatedAt", 0))
        }

        /** Saves and redraws the widget, only when something visible changed. */
        suspend fun publish(context: Context, s: SyncState, prefs: Prefs) {
            val status = from(s, prefs)
            if (status.sameContent(flow.value ?: load(context))) return
            context.getSharedPreferences("widget", Context.MODE_PRIVATE).edit()
                .putString("state", status.state.name).putString("headline", status.headline).putString("detail", status.detail)
                .putInt("pending", status.pending).putInt("uploaded", status.uploaded).putInt("failed", status.failed)
                .putInt("total", status.total).putLong("lastBackup", status.lastBackup).putString("server", status.server)
                .putString("serverStatus", status.serverStatus).putLong("updatedAt", status.updatedAt)
                .apply()
            flow.value = status
            runCatching { BackupWidget().updateAll(context) }
        }
    }
}

class BackupWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BackupWidget()
}

/** The widget's "Back up" button: runs in PhotoPi's own process. */
class BackUpNowAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Graph.init(context.applicationContext as android.app.Application)
        Graph.engine.backUpNow()
    }
}

/** A clean, Google Photos-style 4x4 card. */
class BackupWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val stored = WidgetStatus.load(context)
        provideContent {
            val live by WidgetStatus.flow.collectAsState()
            GlanceTheme {
                Card(context, current(live ?: stored ?: WidgetStatus.notSetUp))
            }
        }
    }

    /** Don't claim "Backing up…" from a snapshot written long ago. */
    private fun current(status: WidgetStatus): WidgetStatus =
        if (status.state == WidgetStatus.State.BACKING_UP && System.currentTimeMillis() - status.updatedAt > 30 * 60_000) {
            status.copy(state = WidgetStatus.State.WAITING, headline = "Waiting to upload", detail = "Open PhotoPi to check on your backup.")
        } else {
            status
        }

    @Composable
    private fun Card(context: Context, status: WidgetStatus) {
        val colors = GlanceTheme.colors
        val attention = status.state == WidgetStatus.State.ATTENTION
        val accent = if (attention) ColorProvider(androidx.compose.ui.graphics.Color(0xFFE37400)) else colors.primary
        Column(
            modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(colors.widgetBackground)
                .padding(16.dp).clickable(actionStartActivity<MainActivity>()),
        ) {
            // Header: app badge, name, status chip.
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = GlanceModifier.size(26.dp).cornerRadius(7.dp).background(colors.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(ImageProvider(R.drawable.ic_stat_backup), null, GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(colors.onPrimary))
                }
                Spacer(GlanceModifier.width(8.dp))
                Text("PhotoPi", style = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                Spacer(GlanceModifier.defaultWeight())
                Box(
                    modifier = GlanceModifier.cornerRadius(12.dp).background(colors.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(status.state.chip, style = TextStyle(color = colors.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Medium))
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            // The number that matters.
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    if (status.state == WidgetStatus.State.UP_TO_DATE) "✓" else "%,d".format(status.pending),
                    style = TextStyle(color = accent, fontSize = 44.sp, fontWeight = FontWeight.Medium),
                )
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    if (status.state == WidgetStatus.State.UP_TO_DATE) "" else "to back up",
                    style = TextStyle(color = colors.onSurfaceVariant, fontSize = 13.sp),
                    modifier = GlanceModifier.padding(bottom = 9.dp),
                )
            }
            Text(status.headline, style = TextStyle(color = colors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(status.detail, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 13.sp), maxLines = 2)
            Spacer(GlanceModifier.height(10.dp))
            LinearProgressIndicator(
                progress = status.fraction,
                modifier = GlanceModifier.fillMaxWidth().height(6.dp).cornerRadius(3.dp),
                color = accent,
                backgroundColor = colors.surfaceVariant,
            )
            Spacer(GlanceModifier.height(12.dp))
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Tile("%,d".format(status.uploaded), "Backed up", GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                Tile("%,d".format(status.pending), "Waiting", GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                Tile("%,d".format(status.failed), "Didn't upload", GlanceModifier.defaultWeight())
            }
            Spacer(GlanceModifier.defaultWeight())
            // Footer: last backup, server, and a one-tap backup.
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        if (status.lastBackup > 0) "Last backup " + DateFormat.getTimeFormat(context).format(Date(status.lastBackup)).let { time ->
                            if (System.currentTimeMillis() - status.lastBackup < 86_400_000) time
                            else DateFormat.getMediumDateFormat(context).format(Date(status.lastBackup))
                        } else "No backups yet",
                        style = TextStyle(color = colors.onSurface, fontSize = 12.sp), maxLines = 1,
                    )
                    Text(
                        listOf(status.server, status.serverStatus).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1,
                    )
                }
                if (status.state != WidgetStatus.State.NOT_SET_UP && status.state != WidgetStatus.State.AWAY) {
                    Button(
                        text = "Back up",
                        onClick = actionRunCallback<BackUpNowAction>(),
                        colors = ButtonDefaults.buttonColors(backgroundColor = colors.primary, contentColor = colors.onPrimary),
                    )
                }
            }
        }
    }

    @Composable
    private fun Tile(value: String, label: String, modifier: GlanceModifier) {
        val colors = GlanceTheme.colors
        Column(modifier = modifier.cornerRadius(14.dp).background(colors.surfaceVariant).padding(10.dp)) {
            Text(value, style = TextStyle(color = colors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(label, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
        }
    }
}
