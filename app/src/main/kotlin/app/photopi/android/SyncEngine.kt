package app.photopi.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.photopi.core.ApiException
import app.photopi.core.Hashing
import app.photopi.core.PhotoPiApi
import app.photopi.core.UploadLedger
import app.photopi.core.UploadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

/** Connection state shown in the UI. */
sealed interface ServerState {
    data object Unknown : ServerState
    data object NotConfigured : ServerState
    data object Checking : ServerState
    data class Connected(val device: String) : ServerState
    /** Home-network-only mode and the phone isn't on the Pi's network. */
    data object Away : ServerState
    data class Unreachable(val message: String) : ServerState
    data class Rejected(val message: String) : ServerState
    data class Untrusted(val message: String) : ServerState
}

data class SyncState(
    val configured: Boolean = false,
    val identity: IdentitySummary? = null,
    val access: MediaAccess = MediaAccess.NONE,
    val total: Int = 0,
    val uploaded: Int = 0,
    val failed: Int = 0,
    val server: ServerState = ServerState.Unknown,
    val route: Route = Route.HOME,
    val running: Boolean = false,
    val currentName: String? = null,
    val currentFraction: Float = 0f,
    val lastBackup: Long? = null,
    val lastError: String? = null,
    val pausedReason: String? = null,
    val freeBytes: Long? = null,
    val totalBytes: Long? = null,
    val certExpires: Long? = null,
    val quarantined: Int = 0,
    val damaged: Int = 0,
) {
    val canRead: Boolean get() = access != MediaAccess.NONE
    val isReady: Boolean get() = configured && canRead
    val pending: Int get() = max(total - uploaded - failed, 0)
    val isAway: Boolean get() = route == Route.AWAY
    val fraction: Float get() = if (total == 0) 1f else min(uploaded.toFloat() / total, 1f)
    val needsAttention: Boolean get() = server is ServerState.Rejected || server is ServerState.Untrusted || pausedReason != null

    val headline: String
        get() = when {
            !configured -> "Finish setting up"
            !canRead -> "Photo access needed"
            isAway -> if (pending == 0) "Everything is backed up" else "Away from home"
            server is ServerState.Rejected -> "Device not authorized"
            server is ServerState.Untrusted -> "Server not trusted"
            server is ServerState.Unreachable -> if (pending > 0) "Waiting for your Pi" else "Your Pi is offline"
            pausedReason != null -> pausedReason
            running -> "Backing up…"
            pending == 0 -> "Everything is backed up"
            else -> "Ready to back up"
        }

    val subheadline: String
        get() = when {
            !configured -> "Scan the setup code from your Pi to connect."
            !canRead -> "Allow access to your photos and videos to start backing up."
            isAway -> if (pending == 0) {
                "You're away from home. New photos back up when you're back on your home Wi-Fi."
            } else {
                "Backups resume automatically when you're back on your home Wi-Fi."
            }
            server is ServerState.Rejected -> server.message
            server is ServerState.Untrusted -> server.message
            server is ServerState.Unreachable -> server.message
            running -> "Uploading ${currentName ?: "your photos"}"
            total == 0 -> "New photos and videos will upload automatically."
            else -> "%,d of %,d items safely on your Pi".format(uploaded, total)
        }

    val serverMessage: String
        get() = when (val s = server) {
            is ServerState.Connected -> if (route == Route.TAILSCALE) "Connected via Tailscale as ${s.device}" else "Connected as ${s.device}"
            ServerState.Away -> "Away from home: not connecting"
            is ServerState.Rejected -> s.message
            is ServerState.Untrusted -> s.message
            is ServerState.Unreachable -> s.message
            ServerState.Checking -> "Checking…"
            ServerState.NotConfigured -> "Not set up"
            ServerState.Unknown -> "Not checked yet"
        }
}

/** Progress of a running backup, for the notification. */
data class BackupProgress(val done: Int, val total: Int, val name: String?, val fraction: Float)

/**
 * Coordinates the photo library, the ledger and the Pi, and publishes
 * everything the UI and the widget show. Uploads run one at a time (a
 * Raspberry Pi 3B is happiest that way), newest first.
 */
@OptIn(FlowPreview::class)
class SyncEngine(
    private val context: Context,
    private val settings: Settings,
    private val identity: IdentityStore,
    private val ledger: UploadLedger,
    private val library: MediaLibrary,
    private val network: HomeNetwork,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val uploadLock = Mutex()
    private val countLock = Mutex()
    private var networkJob: Job? = null

    private val mutable = MutableStateFlow(
        SyncState(
            lastBackup = settings.getLong("lastBackup").takeIf { it > 0 },
            freeBytes = settings.getLong("server.free").takeIf { it > 0 },
            totalBytes = settings.getLong("server.total").takeIf { it > 0 },
            certExpires = settings.getLong("server.certExpires").takeIf { it > 0 },
        ),
    )
    val state: StateFlow<SyncState> = mutable.asStateFlow()

    init {
        refreshIdentity()
        scope.launch {
            state.debounce(1_500).collect { WidgetStatus.publish(context, it, settings.value) }
        }
        watchNetwork()
    }

    private fun set(change: (SyncState) -> SyncState) = mutable.update(change)

    fun refreshIdentity() {
        val summary = identity.summary()
        set { it.copy(identity = summary, configured = settings.value.isServerValid && summary != null) }
    }

    /** A TLS client for the current route, or null if not set up. */
    fun api(route: Route = state.value.route): PhotoPiApi? {
        val client = identity.client() ?: return null
        val prefs = settings.value
        val host = if (route == Route.TAILSCALE) prefs.remoteHost else prefs.host
        val base = PhotoPiApi.baseUrl(host, prefs.port) ?: return null
        return PhotoPiApi(client, base)
    }

    // ---- Status ----

    suspend fun refreshCounts() = withContext(Dispatchers.IO) {
        countLock.withLock {
            val access = library.access()
            val prefs = settings.value
            var total = 0
            var uploaded = 0
            var failed = 0
            library.forEach(prefs.includeVideos, prefs.effectiveSince) { item ->
                total++
                if (ledger.isUploaded(item.key, item.size, item.modified)) {
                    uploaded++
                } else if (ledger.isPermanentlyFailed(item.key)) {
                    failed++
                }
            }
            set { it.copy(access = access, total = total, uploaded = uploaded, failed = failed) }
        }
    }

    /** Picks the route and pings the Pi. True if uploads may go ahead. */
    suspend fun checkServer(): Boolean = withContext(Dispatchers.IO) {
        refreshIdentity()
        if (!state.value.configured) {
            set { it.copy(server = ServerState.NotConfigured) }
            return@withContext false
        }
        val route = network.route()
        set { it.copy(route = route) }
        if (route == Route.AWAY) {
            set { it.copy(server = ServerState.Away) }
            return@withContext false
        }
        val api = api(route) ?: return@withContext false.also { set { it.copy(server = ServerState.NotConfigured) } }
        set { it.copy(server = if (it.server is ServerState.Connected) it.server else ServerState.Checking) }
        try {
            val ping = api.ping()
            if (route == Route.HOME) network.rememberHome(settings.value.host)
            val expires = ping.certExpires?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            ping.freeBytes?.let { settings.putLong("server.free", it) }
            ping.totalBytes?.let { settings.putLong("server.total", it) }
            expires?.let { settings.putLong("server.certExpires", it) }
            set {
                it.copy(
                    server = ServerState.Connected(ping.device), pausedReason = null,
                    freeBytes = ping.freeBytes ?: it.freeBytes, totalBytes = ping.totalBytes ?: it.totalBytes,
                    certExpires = expires ?: it.certExpires, quarantined = ping.quarantined, damaged = ping.corrupt,
                )
            }
            // Self-healing: send fresh copies of damaged files this phone still has.
            if (ping.corruptIds.isNotEmpty() && ledger.forget(ping.corruptIds.toSet()) > 0) {
                ledger.save()
                refreshCounts()
            }
            Alerts.evaluate(context, state.value, settings)
            true
        } catch (e: ApiException) {
            set { it.copy(server = stateFor(e, route)) }
            false
        }
    }

    private fun stateFor(e: ApiException, route: Route): ServerState = when (e) {
        is ApiException.DeviceRejected ->
            ServerState.Rejected("Your Pi doesn't accept this device's certificate any more. Set it up again from your Pi.")
        is ApiException.Untrusted -> ServerState.Untrusted(
            if (route == Route.TAILSCALE) {
                "Your Pi's certificate doesn't include its Tailscale address. On the Pi, run ./photopi server-cert <its home IP> and ./photopi restart. Uploads are paused to keep your photos safe."
            } else {
                "The server's certificate doesn't match your PhotoPi. Uploads are paused to keep your photos safe."
            },
        )
        is ApiException.Unreachable -> ServerState.Unreachable(
            if (route == Route.TAILSCALE) "Can't reach your Pi through Tailscale." else "Can't reach your Pi. Are you on your home Wi-Fi?",
        )
        is ApiException.Http -> ServerState.Unreachable("Your Pi returned an error (HTTP ${e.code}).")
        is ApiException.BadResponse -> ServerState.Unreachable("Unexpected response from your Pi.")
    }

    // ---- Uploading ----

    /** Checks the Pi and the library. Returns how many items wait, or -1 if uploads can't run now. */
    suspend fun prepare(): Int {
        if (!checkServer()) return -1
        refreshCounts()
        return state.value.pending
    }

    /**
     * Uploads everything that's waiting, newest first, until done, stopped,
     * or the phone leaves the network it started on. Returns items uploaded.
     */
    suspend fun upload(isStopped: () -> Boolean, onProgress: (BackupProgress) -> Unit): Int = withContext(Dispatchers.IO) {
        if (!uploadLock.tryLock()) return@withContext 0
        var done = 0
        try {
            val route = state.value.route
            val api = api(route) ?: return@withContext 0
            if (state.value.server !is ServerState.Connected) return@withContext 0
            val prefs = settings.value
            val todo = ArrayList<LocalMedia>()
            library.forEach(prefs.includeVideos, prefs.effectiveSince) { item ->
                if (!ledger.isUploaded(item.key, item.size, item.modified) && ledger.canAttempt(item.key)) todo += item
            }
            if (todo.isEmpty()) return@withContext 0
            set { it.copy(running = true, lastError = null) }
            var lastTick = 0L
            for ((index, item) in todo.withIndex()) {
                if (isStopped() || network.route() != route) break
                onProgress(BackupProgress(index, todo.size, item.name, 0f))
                set { it.copy(currentName = item.name, currentFraction = 0f) }
                val outcome = uploadOne(api, item) { fraction ->
                    val now = System.currentTimeMillis()
                    if (now - lastTick > 500) {
                        lastTick = now
                        onProgress(BackupProgress(index, todo.size, item.name, fraction))
                        set { it.copy(currentFraction = fraction) }
                    }
                }
                when (outcome) {
                    Outcome.DONE -> {
                        done++
                        val now = System.currentTimeMillis()
                        settings.putLong("lastBackup", now)
                        set { it.copy(uploaded = it.uploaded + 1, lastBackup = now) }
                    }
                    Outcome.PERMANENT -> set { it.copy(failed = it.failed + 1) }
                    Outcome.SKIP -> Unit
                    Outcome.STOP -> break
                }
                if (index % 20 == 19) ledger.save()
            }
            done
        } finally {
            ledger.save()
            set { it.copy(running = false, currentName = null, currentFraction = 0f) }
            uploadLock.unlock()
        }
    }

    private enum class Outcome { DONE, PERMANENT, SKIP, STOP }

    private fun uploadOne(api: PhotoPiApi, item: LocalMedia, progress: (Float) -> Unit): Outcome {
        try {
            val size = library.currentSize(item)
            if (size <= 0) {
                ledger.recordFailure(item.key, UploadLedger.FailureKind.ITEM)
                return Outcome.SKIP
            }
            val original = library.hasOriginalAccess()
            val (sha, counted) = library.open(item).use { Hashing.sha256(it) }
            if (counted != size) { // still being written (e.g. a video recording)
                ledger.recordFailure(item.key, UploadLedger.FailureKind.ITEM)
                return Outcome.SKIP
            }
            if (!api.exists(sha)) {
                api.upload(sha, size, Instant.ofEpochMilli(item.takenAtMillis), item.name, { library.open(item) }) { sent ->
                    progress(sent.toFloat() / size)
                }.let { check(it == UploadResult.STORED || it == UploadResult.ALREADY_THERE) }
            }
            ledger.markUploaded(item.key, sha, item.size, item.modified, original)
            return Outcome.DONE
        } catch (e: ApiException) {
            return when (e) {
                is ApiException.DeviceRejected, is ApiException.Untrusted, is ApiException.Unreachable -> {
                    // Not this item's fault: try again later.
                    ledger.recordFailure(item.key, UploadLedger.FailureKind.NETWORK)
                    set { it.copy(server = stateFor(e, state.value.route)) }
                    Outcome.STOP
                }
                is ApiException.Http -> when (e.code) {
                    400, 411, 413, 415 -> {
                        ledger.recordFailure(item.key, UploadLedger.FailureKind.PERMANENT)
                        set { it.copy(lastError = "Your Pi refused ${item.name} (HTTP ${e.code}).") }
                        Outcome.PERMANENT
                    }
                    507 -> {
                        ledger.recordFailure(item.key, UploadLedger.FailureKind.NETWORK)
                        set { it.copy(pausedReason = "Your Pi's drive is full") }
                        Outcome.STOP
                    }
                    503 -> {
                        ledger.recordFailure(item.key, UploadLedger.FailureKind.NETWORK)
                        Outcome.STOP
                    }
                    else -> {
                        ledger.recordFailure(item.key, UploadLedger.FailureKind.ITEM)
                        set { it.copy(lastError = e.message) }
                        Outcome.SKIP
                    }
                }
                is ApiException.BadResponse -> {
                    ledger.recordFailure(item.key, UploadLedger.FailureKind.ITEM)
                    Outcome.SKIP
                }
            }
        } catch (e: SecurityException) {
            return Outcome.STOP // photo access was taken away
        } catch (e: IOException) {
            // Couldn't read the file (deleted or moved meanwhile).
            ledger.recordFailure(item.key, UploadLedger.FailureKind.ITEM)
            return Outcome.SKIP
        }
    }

    // ---- Actions from the UI ----

    /** The app came to the foreground. */
    fun onAppVisible() {
        scope.launch {
            refreshCounts()
            if (checkServer() && state.value.pending > 0) BackupScheduler.backUpNow(context)
        }
    }

    fun backUpNow() {
        ledger.clearBackoff()
        set { it.copy(pausedReason = null, lastError = null) }
        BackupScheduler.backUpNow(context)
    }

    fun identityChanged() {
        refreshIdentity()
        set { it.copy(pausedReason = null, server = ServerState.Unknown) }
        onAppVisible()
    }

    fun removeIdentity() {
        identity.remove()
        BackupScheduler.cancelRunning(context)
        refreshIdentity()
        set { it.copy(server = ServerState.NotConfigured) }
    }

    fun settingsChanged() {
        refreshIdentity()
        onAppVisible()
    }

    fun retryFailed() {
        ledger.retryFailed()
        scope.launch { ledger.save(); refreshCounts(); BackupScheduler.backUpNow(context) }
    }

    fun resetHistory() {
        ledger.reset()
        scope.launch { ledger.save(); refreshCounts(); BackupScheduler.backUpNow(context) }
    }

    /** React quickly when the phone joins (or leaves) a network while PhotoPi is in memory. */
    private fun watchNetwork() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed()
            override fun onLost(network: Network) = changed()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = Unit

            private fun changed() {
                networkJob?.cancel()
                networkJob = scope.launch {
                    delay(3_000)
                    if (!state.value.configured) return@launch
                    if (checkServer() && state.value.pending > 0) BackupScheduler.backUpNow(context)
                }
            }
        })
    }
}
