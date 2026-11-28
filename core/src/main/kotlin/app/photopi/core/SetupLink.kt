package app.photopi.core

import java.net.URI
import java.net.URLDecoder

/**
 * A `photopi://enroll?h=…&u=…&g=…&t=…&f=…[&ts=…]` setup link, as printed
 * (and shown as a QR code) by `./photopi add-device` on the Pi.
 *
 * Only links pointing at a private home-network address are accepted, so a
 * code can't send this phone to a server on the internet.
 */
data class SetupLink(
    val host: String,
    val uploadPort: Int,
    val galleryPort: Int,
    /** One-time code (base64url, 43 characters). */
    val token: String,
    /** Lowercase hex SHA-256 of the PhotoPi CA certificate. */
    val caFingerprint: String,
    /** The Pi's Tailscale address, if it has one (for backups away from home). */
    val tailscaleHost: String?,
) {
    companion object {
        private val tokenChars = Regex("^[A-Za-z0-9_-]{43}$")
        private val hex64 = Regex("^[0-9a-f]{64}$")

        fun parse(text: String): SetupLink? {
            val trimmed = text.trim()
            if (trimmed.length > 1024) return null
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                return null
            }
            if (!uri.scheme.equals("photopi", ignoreCase = true) || uri.host != "enroll") return null
            if (uri.port != -1 || uri.rawUserInfo != null || (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/")) return null
            val query = parseQuery(uri.rawQuery ?: return null) ?: return null

            val host = query["h"] ?: return null
            val ip = Addresses.parseIPv4(host) ?: return null
            if (!Addresses.isPrivateIPv4(ip)) return null
            val upload = query["u"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val gallery = query["g"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = query["t"]?.takeIf { tokenChars.matches(it) } ?: return null
            val fingerprint = query["f"]?.lowercase()?.takeIf { hex64.matches(it) } ?: return null
            val tailscale = query["ts"]
            if (tailscale != null && !Addresses.isTailscale(tailscale)) return null
            return SetupLink(host, upload, gallery, token, fingerprint, tailscale)
        }

        /** Splits `a=1&b=2`; a repeated name makes the whole link invalid. */
        private fun parseQuery(raw: String): Map<String, String>? {
            val out = HashMap<String, String>()
            for (pair in raw.split("&")) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                if (eq <= 0) return null
                val name = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                if (out.put(name, value) != null) return null
            }
            return out
        }
    }
}
