package app.photopi.core

import java.io.InputStream
import java.security.MessageDigest

object Hashing {
    /** Streams through SHA-256 in 1 MB chunks (constant memory, even for big videos). Returns (hex, byte count). */
    fun sha256(input: InputStream): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            total += n
        }
        return digest.digest().joinToString("") { "%02x".format(it) } to total
    }
}
