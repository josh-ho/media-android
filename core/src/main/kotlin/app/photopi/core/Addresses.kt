package app.photopi.core

/** Address checks shared by setup links, settings and the home-network test. */
object Addresses {
    /** Parses a dotted-quad IPv4 address ("192.168.1.50") into an unsigned 32-bit value. */
    fun parseIPv4(text: String): Long? {
        val parts = text.split(".")
        if (parts.size != 4) return null
        var value = 0L
        for (part in parts) {
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null // no octal-looking forms like 010
            val byte = part.toInt()
            if (byte > 255) return null
            value = (value shl 8) or byte.toLong()
        }
        return value
    }

    fun formatIPv4(ip: Long): String =
        "${(ip shr 24) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 8) and 0xFF}.${ip and 0xFF}"

    /** 10/8, 172.16/12, 192.168/16: the ranges home routers hand out. */
    fun isPrivateIPv4(ip: Long): Boolean {
        val a = ip shr 24
        val b = (ip shr 16) and 0xFF
        return a == 10L || (a == 172L && b in 16..31) || (a == 192L && b == 168L)
    }

    /** Tailscale assigns addresses from 100.64.0.0/10. */
    fun isTailscaleIPv4(ip: Long): Boolean = ip and 0xFFC00000L == 0x64400000L

    fun isTailscale(host: String): Boolean = parseIPv4(host)?.let(::isTailscaleIPv4) ?: false

    private val hostname =
        Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")

    /** An IPv4 address or a DNS hostname: no scheme, path, port or spaces. */
    fun isValidHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (parseIPv4(host) != null) return true
        // All-numeric names like "1.2.3" are malformed addresses, not hostnames.
        return hostname.matches(host) && !host.all { it.isDigit() || it == '.' }
    }

    fun sameSubnet(a: Long, b: Long, prefixLength: Int): Boolean {
        if (prefixLength !in 1..32) return false
        val mask = (0xFFFFFFFFL shl (32 - prefixLength)) and 0xFFFFFFFFL
        return (a and mask) == (b and mask)
    }
}
