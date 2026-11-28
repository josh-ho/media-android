package app.photopi.android

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import app.photopi.core.UploadLedger
import java.io.File

class PhotoPiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        // Videos opened from the Pi are deleted after viewing; also clear any left by a crash.
        File(cacheDir, "play").deleteRecursively()
        Notifications.createChannels(this)
        BackupScheduler.schedule(this)
    }
}

/** The app's long-lived objects (one per process). They hold the Application context only, never an Activity. */
@SuppressLint("StaticFieldLeak")
object Graph {
    lateinit var context: Context
        private set
    lateinit var settings: Settings
        private set
    lateinit var identity: IdentityStore
        private set
    lateinit var ledger: UploadLedger
        private set
    lateinit var library: MediaLibrary
        private set
    lateinit var network: HomeNetwork
        private set
    lateinit var engine: SyncEngine
        private set

    fun init(app: Application) {
        if (::engine.isInitialized) return
        context = app
        settings = Settings(app)
        identity = IdentityStore()
        // App-private storage: encrypted with the device, excluded from backups.
        ledger = UploadLedger(File(app.filesDir, "ledger.json"))
        library = MediaLibrary(app)
        network = HomeNetwork(app, settings)
        engine = SyncEngine(app, settings, identity, ledger, library, network)
    }
}
