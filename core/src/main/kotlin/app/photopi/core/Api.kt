package app.photopi.core

import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** Everything that can go wrong talking to the Pi, in terms a person can act on. */
sealed class ApiException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** The Pi refused this device's certificate (revoked, expired, or a different Pi). */
    class DeviceRejected(message: String = "Your Pi doesn't accept this device's certificate any more.") : ApiException(message)

    /** The server isn't your Pi (its certificate doesn't chain to the pinned CA). */
    class Untrusted(cause: Throwable?) :
        ApiException("The server's certificate doesn't match your PhotoPi. Uploads are paused to keep your photos safe.", cause)

    class Unreachable(cause: Throwable?) : ApiException("Can't reach your Pi.", cause)

    class Http(val code: Int, message: String) : ApiException(message)

    class BadResponse(message: String = "Unexpected response from your Pi.") : ApiException(message)

    companion object {
        /** Maps a low-level exception from OkHttp/TLS to an ApiException. */
        fun from(e: IOException): ApiException {
            if (e is ApiException) return e
            if (generateSequence(e as Throwable) { it.cause }.any { it is CertificateException }) return Untrusted(e)
            val text = generateSequence(e as Throwable) { it.cause }.joinToString(" ") { it.message.orEmpty() }.lowercase()
            if (e is SSLException && listOf("bad_certificate", "certificate_required", "unknown_ca", "access_denied", "certificate_unknown")
                    .any { it in text }
            ) {
                return DeviceRejected("Your Pi refused this device. Its certificate may have been revoked.")
            }
            return Unreachable(e)
        }
    }
}

enum class UploadResult { STORED, ALREADY_THERE }

/**
 * The upload API on the Pi (mutual TLS, port 8443 by default).
 * Calls block; run them off the main thread.
 */
class PhotoPiApi(private val client: OkHttpClient, private val base: HttpUrl) {
    private val uploadClient: OkHttpClient = client.newBuilder()
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES) // the Pi hashes and fsyncs big videos before answering
        .build()

    fun ping(): Ping = call(get("api/v1/ping")) { body ->
        if (body.length > 64 * 1024) throw ApiException.BadResponse()
        json.decodeFromString<Ping>(body)
    }

    /** Does the Pi already have a file with this SHA-256? (Saves re-sending big videos.) */
    fun exists(sha: String): Boolean {
        require(isMediaId(sha))
        return execute(get("api/v1/exists/$sha")) { response ->
            when (response.code) {
                200 -> true
                404 -> false
                else -> throw failure(response)
            }
        }
    }

    /** Which of these SHA-256s the Pi has stored (exact same bytes). */
    fun verify(hashes: Collection<String>): Set<String> {
        val present = HashSet<String>()
        for (chunk in hashes.filter(::isMediaId).distinct().chunked(500)) {
            val body = json.encodeToString(VerifyRequest(chunk)).toRequestBody(JSON)
            val request = Request.Builder().url(url("api/v1/verify")).post(body).build()
            present += call(request) { json.decodeFromString<VerifyReply>(it).present }
        }
        return present
    }

    /**
     * Streams a file to the Pi. `open` is called once; the Pi checks the
     * bytes against `sha` and rejects the upload if they differ.
     */
    fun upload(
        sha: String,
        length: Long,
        createdAt: Instant?,
        filename: String,
        open: () -> InputStream,
        onProgress: (Long) -> Unit = {},
    ): UploadResult {
        require(isMediaId(sha) && length >= 0)
        val body = object : RequestBody() {
            override fun contentType() = OCTET
            override fun contentLength() = length
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                open().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    var sent = 0L
                    while (sent < length) {
                        val n = input.read(buffer, 0, minOf(buffer.size.toLong(), length - sent).toInt())
                        if (n < 0) break
                        sink.write(buffer, 0, n)
                        sent += n
                        onProgress(sent)
                    }
                    if (sent != length) throw IOException("the file changed while uploading")
                }
            }
        }
        val request = Request.Builder()
            .url(url("api/v1/upload"))
            .post(body)
            .header("X-Content-SHA256", sha)
            .header("X-Filename", encodeFilename(filename))
            .apply { createdAt?.let { header("X-Created-At", DateTimeFormatter.ISO_INSTANT.format(it)) } }
            .build()
        return execute(request, uploadClient) { response ->
            when (response.code) {
                201 -> UploadResult.STORED
                200 -> UploadResult.ALREADY_THERE
                else -> throw failure(response)
            }
        }
    }

    // ---- Library (read-only browsing with the device certificate) ----

    fun media(cursor: String?, limit: Int = 120): MediaPage {
        val url = url("api/v1/media").newBuilder()
            .addQueryParameter("limit", limit.toString())
            .apply { if (!cursor.isNullOrEmpty()) addQueryParameter("cursor", cursor) }
            .build()
        return call(Request.Builder().url(url).get().build()) { json.decodeFromString<MediaPage>(it) }
    }

    /** A thumbnail or preview JPEG (at most 20 MB). */
    fun mediaBytes(id: String, variant: String): ByteArray {
        require(isMediaId(id) && variant in setOf("thumb", "preview"))
        return execute(get("api/v1/m/$id/$variant")) { response ->
            if (response.code != 200) throw failure(response)
            val body = response.body
            if (body.contentLength() > MAX_IMAGE) throw ApiException.BadResponse()
            body.byteStream().use { readCapped(it, MAX_IMAGE) }
        }
    }

    /** Downloads an original (e.g. a video to play) into `dest`. */
    fun downloadOriginal(id: String, dest: File) {
        require(isMediaId(id))
        execute(get("api/v1/m/$id/original"), uploadClient) { response ->
            if (response.code != 200) throw failure(response)
            response.body.byteStream().use { input -> dest.outputStream().use { input.copyTo(it, 256 * 1024) } }
        }
    }

    // ---- Plumbing ----

    private fun url(path: String): HttpUrl = base.newBuilder().addPathSegments(path).build()

    private fun get(path: String): Request = Request.Builder().url(url(path)).get().header("Accept", "application/json").build()

    private fun <T> call(request: Request, parse: (String) -> T): T = execute(request) { response ->
        if (response.code != 200) throw failure(response)
        val text = response.body.string()
        try {
            parse(text)
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException.BadResponse()
        }
    }

    private fun <T> execute(request: Request, using: OkHttpClient = client, handle: (Response) -> T): T {
        try {
            using.newCall(request).execute().use { return handle(it) }
        } catch (e: IOException) {
            throw classify(e)
        }
    }

    /**
     * With TLS 1.3 the Pi checks this device's certificate *after* the phone
     * considers the handshake done, so a refusal often shows up as a plain
     * "connection reset". When a connection was made and then dropped, ask
     * again on a bare TLS connection to tell "refused" from "flaky Wi-Fi".
     */
    private fun classify(e: IOException): ApiException {
        val mapped = ApiException.from(e)
        if (mapped !is ApiException.Unreachable) return mapped
        val chain = generateSequence(e as Throwable) { it.cause }.toList()
        val neverConnected = chain.any {
            it is ConnectException || it is UnknownHostException || it is NoRouteToHostException ||
                (it is SocketTimeoutException && it.message.orEmpty().contains("connect", ignoreCase = true))
        }
        if (neverConnected || chain.any { it is ApiException }) return mapped
        return if (handshakeRefused()) ApiException.DeviceRejected("Your Pi refused this device. Its certificate may have been revoked.") else mapped
    }

    /** True if the Pi drops a freshly handshaken connection instead of waiting for a request. */
    fun handshakeRefused(): Boolean = try {
        client.socketFactory.createSocket().use { raw ->
            raw.connect(InetSocketAddress(base.host, base.port), 5_000)
            (client.sslSocketFactory.createSocket(raw, base.host, base.port, true) as SSLSocket).use { tls ->
                tls.enabledProtocols = arrayOf("TLSv1.3")
                tls.soTimeout = 3_000
                tls.startHandshake()
                try {
                    tls.inputStream.read() // -1: the Pi closed the connection
                    true
                } catch (timeout: SocketTimeoutException) {
                    false // still open and waiting for a request: the Pi accepted us
                } catch (closed: IOException) {
                    true // alert or reset right after the handshake
                }
            }
        }
    } catch (e: IOException) {
        false
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val MAX_IMAGE = 20L * 1024 * 1024

        fun baseUrl(host: String, port: Int): HttpUrl? {
            if (!Addresses.isValidHost(host) || port !in 1..65535) return null
            return HttpUrl.Builder().scheme("https").host(host).port(port).build() // never plain HTTP
        }

        /** IDs come from the server; only accept content hashes so they can't change the request path. */
        fun isMediaId(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }

        fun failure(response: Response): ApiException {
            val message = try {
                json.decodeFromString<ServerError>(response.peekBody(4096).string()).error
            } catch (e: Exception) {
                ""
            }
            return when (response.code) {
                403 -> if (message.contains("home network")) ApiException.Http(403, message) else ApiException.DeviceRejected()
                else -> ApiException.Http(response.code, message.ifEmpty { "Your Pi returned HTTP ${response.code}." })
            }
        }

        /** Percent-encodes everything except RFC 3986 unreserved characters (the Pi decodes it). */
        fun encodeFilename(name: String): String {
            val out = StringBuilder()
            for (byte in name.toByteArray(Charsets.UTF_8)) {
                val c = byte.toInt() and 0xFF
                val ch = c.toChar()
                if (ch.isLetterOrDigit() && c < 0x80 || ch in "-._~") out.append(ch) else out.append("%%%02X".format(c))
                if (out.length >= 400) break
            }
            return out.toString().take(400).replace(Regex("%[0-9A-F]?$"), "")
        }

        private fun readCapped(input: InputStream, max: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > max) throw ApiException.BadResponse()
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}

/** Exchanges a one-time setup code for this device's certificate. */
object Enrollment {
    fun claim(link: SetupLink): EnrollReply {
        val client = Tls.client(FingerprintTrustManager(link.caFingerprint), null)
        val url = HttpUrl.Builder().scheme("https").host(link.host).port(link.galleryPort)
            .addPathSegments("api/enroll").build()
        val body = json.encodeToString(EnrollRequest(link.token)).toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        try {
            client.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (response.code != 200) {
                    val message = try {
                        json.decodeFromString<ServerError>(text).error
                    } catch (e: Exception) {
                        ""
                    }
                    throw ApiException.Http(response.code, message.ifEmpty { "Your Pi returned HTTP ${response.code}." })
                }
                return try {
                    json.decodeFromString<EnrollReply>(text)
                } catch (e: Exception) {
                    throw ApiException.BadResponse()
                }
            }
        } catch (e: IOException) {
            throw ApiException.from(e)
        } finally {
            client.connectionPool.evictAll()
        }
    }

    /** Checks the Pi's reply against the setup code before anything is replaced. */
    fun identity(link: SetupLink, reply: EnrollReply): ParsedIdentity {
        val p12 = try {
            java.util.Base64.getDecoder().decode(reply.p12)
        } catch (e: IllegalArgumentException) {
            throw ApiException.BadResponse()
        }
        val parsed = Certs.parsePkcs12(p12, reply.password.toCharArray())
        if (Certs.sha256Hex(parsed.ca.encoded) != link.caFingerprint) {
            throw IdentityException(IdentityException.Reason.MISMATCH)
        }
        return parsed
    }
}
