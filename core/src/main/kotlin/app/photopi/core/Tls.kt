package app.photopi.core

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Trusts only a server whose certificate chains to the pinned PhotoPi CA.
 * The phone's system certificate store is never consulted, so even a
 * publicly trusted certificate can't impersonate your Pi. OkHttp still
 * checks the address/hostname against the certificate.
 */
class PinnedTrustManager(private val ca: X509Certificate) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty()) throw CertificateException("no server certificate")
        Certs.validatePath(chain.toList(), ca, Certs.SERVER_AUTH)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("client certificates are not accepted here")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(ca)
}

/**
 * Used once, during QR setup: trusts only a server whose chain contains the
 * CA with the fingerprint from the setup code.
 */
class FingerprintTrustManager(private val fingerprintHex: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certs = chain?.toList().orEmpty()
        val anchor = certs.firstOrNull { Certs.sha256Hex(it.encoded) == fingerprintHex && Certs.isSelfSignedCA(it) }
            ?: throw CertificateException("this server isn't the Pi from the setup code")
        Certs.validatePath(certs, anchor, Certs.SERVER_AUTH)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("client certificates are not accepted here")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * Presents this device's certificate during the TLS handshake (mutual TLS).
 * On Android the key is a non-exportable Android Keystore reference.
 */
class DeviceKeyManager(
    private val chain: Array<X509Certificate>,
    private val key: () -> PrivateKey?,
) : X509ExtendedKeyManager() {
    private val alias = "photopi-device"

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
    override fun getCertificateChain(alias: String?): Array<X509Certificate>? = if (alias == this.alias) chain else null
    override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == this.alias) key() else null
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
}

object Tls {
    /** TLS 1.3 only, no redirects, no cookies, no cache. */
    fun client(trust: X509TrustManager, keys: X509ExtendedKeyManager?): OkHttpClient {
        val context = SSLContext.getInstance("TLS")
        context.init(keys?.let { arrayOf(it) }, arrayOf(trust), null)
        val spec = ConnectionSpec.Builder(ConnectionSpec.RESTRICTED_TLS)
            .tlsVersions(TlsVersion.TLS_1_3)
            .build()
        return OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, trust)
            .connectionSpecs(listOf(spec))
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
