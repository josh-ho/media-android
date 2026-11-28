package app.photopi.core

import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.UnrecoverableKeyException
import java.security.cert.CertPathValidator
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal

class IdentityException(val reason: Reason) : Exception(reason.message) {
    enum class Reason(val message: String) {
        WRONG_PASSWORD("That password is incorrect. Use the one printed by ./photopi add-device."),
        UNREADABLE("This file isn't a PhotoPi device certificate."),
        NO_KEY("The file doesn't contain a device key."),
        NO_CA("The file doesn't contain your Pi's certificate authority. Re-create it with ./photopi add-device."),
        CHAIN_INVALID("The device certificate wasn't issued by the included certificate authority, or it has expired."),
        MISMATCH("The certificate from the server doesn't match the setup code. Nothing was changed."),
        STORAGE("Couldn't store the certificate securely on this device."),
    }
}

/** A device identity read from a `.photopi` (PKCS#12) file. */
class ParsedIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    /** The PhotoPi CA bundled in the file: the only trust anchor the app uses. */
    val ca: X509Certificate,
)

object Certs {
    /**
     * Reads a `.photopi` file: the device key + certificate and the bundled
     * PhotoPi CA. Checks that the certificate really was issued by that CA.
     */
    fun parsePkcs12(data: ByteArray, password: CharArray): ParsedIdentity {
        if (data.isEmpty() || data.size > 256 * 1024) throw IdentityException(IdentityException.Reason.UNREADABLE)
        val store = KeyStore.getInstance("PKCS12")
        try {
            store.load(ByteArrayInputStream(data), password)
        } catch (e: IOException) {
            val wrongPassword = e.cause is UnrecoverableKeyException ||
                e.message?.contains("password", ignoreCase = true) == true
            throw IdentityException(
                if (wrongPassword) IdentityException.Reason.WRONG_PASSWORD else IdentityException.Reason.UNREADABLE,
            )
        } catch (e: Exception) {
            throw IdentityException(IdentityException.Reason.UNREADABLE)
        }
        val aliases = store.aliases().toList()
        val alias = aliases.firstOrNull { store.isKeyEntry(it) }
            ?: throw IdentityException(IdentityException.Reason.NO_KEY)
        val key = try {
            store.getKey(alias, password) as? PrivateKey
        } catch (e: GeneralSecurityException) {
            null
        } ?: throw IdentityException(IdentityException.Reason.NO_KEY)
        val chain = store.getCertificateChain(alias)?.filterIsInstance<X509Certificate>().orEmpty()
        val leaf = chain.firstOrNull() ?: throw IdentityException(IdentityException.Reason.NO_KEY)
        val candidates = chain.drop(1) +
            aliases.filter { store.isCertificateEntry(it) }.mapNotNull { store.getCertificate(it) as? X509Certificate }
        val ca = candidates.firstOrNull { it != leaf && isSelfSignedCA(it) }
            ?: throw IdentityException(IdentityException.Reason.NO_CA)
        try {
            validatePath(listOf(leaf), ca, requiredUsage = CLIENT_AUTH)
        } catch (e: CertificateException) {
            throw IdentityException(IdentityException.Reason.CHAIN_INVALID)
        }
        return ParsedIdentity(key, leaf, ca)
    }

    fun parseCertificate(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    const val SERVER_AUTH = "1.3.6.1.5.5.7.3.1"
    const val CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"
    private const val ANY_USAGE = "2.5.29.37.0"

    /**
     * Validates `chain` (leaf first) up to `anchor` with PKIX: signatures,
     * validity dates and CA constraints. The anchor itself may appear in the
     * chain; any other CA in it must be issued by the anchor.
     */
    fun validatePath(chain: List<X509Certificate>, anchor: X509Certificate, requiredUsage: String) {
        val path = chain.filterNot { it == anchor }
        if (path.isEmpty()) throw CertificateException("no end-entity certificate")
        try {
            val params = PKIXParameters(setOf(TrustAnchor(anchor, null))).apply { isRevocationEnabled = false }
            val certPath = CertificateFactory.getInstance("X.509").generateCertPath(path)
            CertPathValidator.getInstance("PKIX").validate(certPath, params)
        } catch (e: GeneralSecurityException) {
            throw CertificateException("not issued by your PhotoPi certificate authority", e)
        }
        val usage = path[0].extendedKeyUsage
        if (usage != null && requiredUsage !in usage && ANY_USAGE !in usage) {
            throw CertificateException("certificate not meant for this use")
        }
    }

    fun isSelfSignedCA(cert: X509Certificate): Boolean {
        if (cert.subjectX500Principal != cert.issuerX500Principal || cert.basicConstraints < 0) return false
        return try {
            cert.verify(cert.publicKey)
            true
        } catch (e: GeneralSecurityException) {
            false
        }
    }

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** SHA-256 of the DER certificate as "AB:CD:…", like `openssl x509 -fingerprint -sha256`. */
    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

    /** The certificate's CN (the device name given to `./photopi add-device`). */
    fun commonName(cert: X509Certificate): String? {
        val name = cert.subjectX500Principal.getName(X500Principal.RFC2253)
        return Regex("(?:^|,)CN=((?:\\\\.|[^,])+)").find(name)?.groupValues?.get(1)?.replace("\\", "")
    }
}
