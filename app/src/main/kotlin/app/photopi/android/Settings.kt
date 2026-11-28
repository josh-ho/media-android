package app.photopi.android

import android.content.Context
import app.photopi.core.Addresses
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Non-secret preferences. Secrets (device key, pinned CA) live in the Android Keystore. */
data class Prefs(
    val host: String = "",
    val port: Int = 8443,
    val includeVideos: Boolean = true,
    /** Only talk to the Pi on its own home network (on by default). */
    val homeOnly: Boolean = true,
    /** Used only when homeOnly is off: avoid mobile data. */
    val wifiOnly: Boolean = true,
    /** Also back up photos taken before the app was installed. */
    val backupExisting: Boolean = false,
    val onboarded: Boolean = false,
    val alerts: Boolean = true,
    /** The Pi's Tailscale address (100.x.y.z), used away from home. */
    val remoteHost: String = "",
    val remoteUploads: Boolean = false,
    val cellularWhenAway: Boolean = false,
    /** Items added before this moment (epoch seconds) are skipped unless backupExisting. */
    val backupSince: Long = 0,
) {
    val isServerValid: Boolean get() = Addresses.isValidHost(host.trim()) && port in 1..65535
    val displayAddress: String get() = if (host.isBlank()) "No server set" else "${host.trim()}:$port"
    val effectiveSince: Long? get() = if (backupExisting) null else backupSince
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<Prefs> = state.asStateFlow()
    val value: Prefs get() = state.value

    @Synchronized
    fun update(change: (Prefs) -> Prefs) {
        val next = change(state.value).let { it.copy(host = it.host.trim(), remoteHost = it.remoteHost.trim()) }
        prefs.edit()
            .putString("host", next.host)
            .putInt("port", next.port)
            .putBoolean("includeVideos", next.includeVideos)
            .putBoolean("homeOnly", next.homeOnly)
            .putBoolean("wifiOnly", next.wifiOnly)
            .putBoolean("backupExisting", next.backupExisting)
            .putBoolean("onboarded", next.onboarded)
            .putBoolean("alerts", next.alerts)
            .putString("remoteHost", next.remoteHost)
            .putBoolean("remoteUploads", next.remoteUploads)
            .putBoolean("cellularWhenAway", next.cellularWhenAway)
            .putLong("backupSince", next.backupSince)
            .apply()
        state.value = next
    }

    /** Small key/value scratch space for alerts and network memory. */
    fun getLong(key: String): Long = prefs.getLong("x.$key", 0)
    fun putLong(key: String, value: Long) = prefs.edit().putLong("x.$key", value).apply()

    private fun load(): Prefs {
        var since = prefs.getLong("backupSince", 0)
        if (since == 0L) {
            since = System.currentTimeMillis() / 1000
            prefs.edit().putLong("backupSince", since).apply()
        }
        val port = prefs.getInt("port", 8443)
        return Prefs(
            host = prefs.getString("host", "").orEmpty(),
            port = if (port in 1..65535) port else 8443,
            includeVideos = prefs.getBoolean("includeVideos", true),
            homeOnly = prefs.getBoolean("homeOnly", true),
            wifiOnly = prefs.getBoolean("wifiOnly", true),
            backupExisting = prefs.getBoolean("backupExisting", false),
            onboarded = prefs.getBoolean("onboarded", false),
            alerts = prefs.getBoolean("alerts", true),
            remoteHost = prefs.getString("remoteHost", "").orEmpty(),
            remoteUploads = prefs.getBoolean("remoteUploads", false),
            cellularWhenAway = prefs.getBoolean("cellularWhenAway", false),
            backupSince = since,
        )
    }
}
