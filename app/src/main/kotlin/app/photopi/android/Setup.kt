package app.photopi.android

import android.content.Context
import android.net.Uri
import app.photopi.core.ApiException
import app.photopi.core.Certs
import app.photopi.core.Enrollment
import app.photopi.core.IdentityException
import app.photopi.core.SetupLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SetupException(message: String) : Exception(message)

/** Connecting this phone to a Pi: by setup code (QR / link) or by certificate file. */
object Setup {
    /**
     * Exchanges a one-time setup code for this phone's certificate. Only on
     * the Pi's own network, and only with a server that proves it holds the
     * CA from the code. Nothing is replaced unless everything checks out.
     */
    suspend fun enroll(link: SetupLink): IdentitySummary = withContext(Dispatchers.IO) {
        if (Graph.network.status(link.host) != HomeNetwork.Status.HOME) {
            throw SetupException("Join the same Wi-Fi network as your Pi, then try again.")
        }
        val reply = Enrollment.claim(link)
        val parsed = Enrollment.identity(link, reply)
        Graph.identity.install(parsed)
        Graph.settings.update {
            it.copy(
                host = link.host,
                port = link.uploadPort,
                remoteHost = link.tailscaleHost ?: it.remoteHost,
                remoteUploads = it.remoteUploads || link.tailscaleHost != null,
            )
        }
        Graph.engine.identityChanged()
        Graph.identity.summary() ?: throw IdentityException(IdentityException.Reason.STORAGE)
    }

    /** Imports a `.photopi` file chosen in the system file picker. */
    suspend fun importFile(context: Context, uri: Uri, password: String, host: String): IdentitySummary = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                buffer.write(chunk, 0, n)
                if (buffer.size() > 256 * 1024) throw IdentityException(IdentityException.Reason.UNREADABLE)
            }
            buffer.toByteArray()
        } ?: throw IdentityException(IdentityException.Reason.UNREADABLE)
        val parsed = Certs.parsePkcs12(bytes, password.toCharArray())
        Graph.identity.install(parsed)
        if (host.isNotBlank()) Graph.settings.update { it.copy(host = host.trim()) }
        Graph.engine.identityChanged()
        Graph.identity.summary() ?: throw IdentityException(IdentityException.Reason.STORAGE)
    }

    /** CA fingerprint as shown by `./photopi add-device` ("AB:CD:…"), for comparing by eye. */
    fun formatFingerprint(hex: String): String = hex.uppercase().chunked(2).joinToString(":")

    fun message(error: Throwable): String = when (error) {
        is SetupException -> error.message.orEmpty()
        is IdentityException -> error.message.orEmpty()
        is ApiException.Untrusted -> "The server didn't prove it's your Pi (its certificate doesn't match the code). Nothing was changed."
        is ApiException.Unreachable -> "Couldn't reach your Pi. Is it on, and is this phone on the same Wi-Fi?"
        is ApiException.Http -> error.message.orEmpty().ifEmpty { "Your Pi returned an error." }
        is ApiException -> error.message.orEmpty()
        else -> "Something went wrong: ${error.message ?: error.javaClass.simpleName}"
    }
}
