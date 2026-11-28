package app.photopi.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** `GET /api/v1/ping`: who the Pi thinks we are, plus its health. */
@Serializable
data class Ping(
    val ok: Boolean = false,
    val device: String = "",
    val items: Int = 0,
    val freeBytes: Long? = null,
    val totalBytes: Long? = null,
    /** RFC 3339 expiry of this device's certificate. */
    val certExpires: String? = null,
    /** Files held back by the Pi's safety checks. */
    val quarantined: Int = 0,
    /** Files that failed an integrity check, and (some of) their IDs. */
    val corrupt: Int = 0,
    val corruptIds: List<String> = emptyList(),
)

/** One item in the Pi's library (`GET /api/v1/media`). */
@Serializable
data class MediaItem(
    val id: String,
    val kind: String,
    val takenAt: String,
    val w: Int = 0,
    val h: Int = 0,
    val dur: Double? = null,
    val thumb: Boolean = false,
    val preview: Boolean = false,
    val name: String? = null,
    val size: Long = 0,
    val mime: String = "",
) {
    val isVideo: Boolean get() = kind == "video"
}

@Serializable
data class MediaPage(val items: List<MediaItem> = emptyList(), val next: String = "")

@Serializable
internal data class VerifyRequest(val hashes: List<String>)

@Serializable
internal data class VerifyReply(val present: List<String> = emptyList())

@Serializable
internal data class EnrollRequest(val token: String)

/** The Pi's answer to a setup code: a PKCS#12 identity and its password. */
@Serializable
data class EnrollReply(val name: String, val p12: String, val password: String)

@Serializable
internal data class ServerError(val error: String = "")
