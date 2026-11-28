package app.photopi.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.photopi.android.Graph
import app.photopi.android.ServerState
import app.photopi.android.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Icon + colour summarising the backup, like the account ring in Google Photos. */
@Composable
fun statusLook(s: SyncState): Pair<ImageVector, Color> {
    val scheme = MaterialTheme.colorScheme
    return when {
        !s.isReady -> Icons.Filled.Settings to scheme.onSurfaceVariant
        s.isAway -> Icons.Filled.Home to scheme.onSurfaceVariant
        s.server is ServerState.Rejected || s.server is ServerState.Untrusted || s.pausedReason != null ->
            Icons.Filled.PriorityHigh to Attention
        s.running -> Icons.Filled.ArrowUpward to scheme.primary
        s.pending == 0 -> Icons.Filled.Check to scheme.primary
        else -> Icons.Filled.ArrowUpward to scheme.onSurfaceVariant
    }
}

/** Backup progress as a ring around a status symbol. */
@Composable
fun BackupRing(s: SyncState, size: Dp, modifier: Modifier = Modifier) {
    val (icon, tint) = statusLook(s)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val progress by animateFloatAsState(if (s.isReady) s.fraction else 0f, label = "ring")
    Box(modifier.size(size).semantics { contentDescription = s.headline }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = (size.toPx() * 0.08f).coerceAtLeast(3.dp.toPx())
            val inset = stroke / 2
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            drawArc(tint, -90f, 360f * progress, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.42f))
    }
}

/** A soft rounded section, Google-style. */
@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 8.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** A rounded notice for things that need the user (permissions, errors). */
@Composable
fun Notice(icon: ImageVector, tint: Color, title: String, message: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(tint.copy(alpha = 0.10f)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Spacer(Modifier.size(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.let { Spacer(Modifier.size(8.dp)); it() }
        }
    }
}

/**
 * Thumbnails and previews from the Pi, kept in memory only (nothing is
 * written to disk), loaded a few at a time so a Pi 3B isn't swamped.
 */
object PiImages {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val gate = Semaphore(4)

    fun cached(id: String, variant: String): Bitmap? = cache.get("$variant/$id")

    suspend fun load(id: String, variant: String): Bitmap? {
        cached(id, variant)?.let { return it }
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                cached(id, variant) ?: runCatching {
                    val api = Graph.engine.api() ?: return@runCatching null
                    val bytes = api.mediaBytes(id, variant)
                    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, if (variant == "thumb") options else null)
                }.getOrNull()?.also { cache.put("$variant/$id", it) }
            }
        }
    }

    fun clear() = cache.evictAll()
}

@Composable
fun PiImage(id: String, variant: String, contentScale: ContentScale, modifier: Modifier = Modifier, fallback: String? = null) {
    val bitmap by produceState(PiImages.cached(id, variant) ?: fallback?.let { PiImages.cached(id, it) }, id, variant) {
        if (PiImages.cached(id, variant) == null) value = PiImages.load(id, variant) ?: value
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = contentScale, modifier = Modifier.matchParentSize())
        }
    }
}
