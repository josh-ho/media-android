package app.photopi.android

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import app.photopi.core.Certs
import app.photopi.core.DeviceKeyManager
import app.photopi.core.IdentityException
import app.photopi.core.ParsedIdentity
import app.photopi.core.PinnedTrustManager
import app.photopi.core.Tls
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/** What the UI shows about the installed device certificate. */
data class IdentitySummary(
    val deviceName: String,
    val deviceFingerprint: String,
    val caName: String,
    val caFingerprint: String,
    val expiresAt: Long,
)

/**
 * Keeps this device's identity in the Android Keystore:
 *  - the private key is imported into the hardware-backed keystore and can
 *    never be read back out; TLS only gets a reference to sign with;
 *  - it is never included in backups or moved to another phone;
 *  - the pinned PhotoPi CA sits next to it as a certificate entry.
 */
class IdentityStore {
    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private var cachedClient: OkHttpClient? = null

    @get:Synchronized
    val hasIdentity: Boolean
        get() = chain() != null && ca() != null

    @Synchronized
    fun install(parsed: ParsedIdentity) {
        try {
            remove()
            val protection = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                // TLS signs a digest it computed itself, so "NONE" is required.
                .setDigests(
                    KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512,
                )
                .build()
            keyStore.setEntry(KEY_ALIAS, KeyStore.PrivateKeyEntry(parsed.privateKey, arrayOf(parsed.certificate)), protection)
            keyStore.setCertificateEntry(CA_ALIAS, parsed.ca)
        } catch (e: Exception) {
            remove()
            throw IdentityException(IdentityException.Reason.STORAGE)
        }
    }

    @Synchronized
    fun remove() {
        runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        runCatching { keyStore.deleteEntry(CA_ALIAS) }
        cachedClient = null
    }

    @Synchronized
    fun ca(): X509Certificate? = keyStore.getCertificate(CA_ALIAS) as? X509Certificate

    @Synchronized
    private fun chain(): Array<X509Certificate>? =
        keyStore.getCertificateChain(KEY_ALIAS)?.mapNotNull { it as? X509Certificate }?.toTypedArray()?.takeIf { it.isNotEmpty() }

    /** A TLS 1.3 client that presents this device's certificate and trusts only the pinned CA. */
    @Synchronized
    fun client(): OkHttpClient? {
        cachedClient?.let { return it }
        val chain = chain() ?: return null
        val ca = ca() ?: return null
        val keys = DeviceKeyManager(chain) { keyStore.getKey(KEY_ALIAS, null) as? PrivateKey }
        return Tls.client(PinnedTrustManager(ca), keys).also { cachedClient = it }
    }

    @Synchronized
    fun summary(): IdentitySummary? {
        val leaf = chain()?.firstOrNull() ?: return null
        val ca = ca() ?: return null
        return IdentitySummary(
            deviceName = Certs.commonName(leaf)?.removePrefix("PhotoPi device ") ?: "This device",
            deviceFingerprint = Certs.fingerprint(leaf),
            caName = Certs.commonName(ca) ?: "PhotoPi CA",
            caFingerprint = Certs.fingerprint(ca),
            expiresAt = leaf.notAfter.time,
        )
    }

    private companion object {
        const val KEY_ALIAS = "photopi-device"
        const val CA_ALIAS = "photopi-ca"
    }
}
