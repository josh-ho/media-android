package app.photopi.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.pow

/**
 * Remembers which photos and videos are already on the Pi (and their
 * SHA-256), plus retry back-off for failures. Only MediaStore IDs and
 * hashes are stored: no file names, no image data.
 */
class UploadLedger(private val file: File) {
    /**
     * `original` is false if Android withheld the photo's location when it was
     * read (no media-location permission): the Pi's copy then isn't the exact
     * original, so it must never be offered for deletion from the phone.
     */
    @Serializable
    data class Entry(val sha: String, val size: Long, val modified: Long, val original: Boolean = true)

    @Serializable
    data class Failure(val count: Int, val nextAttempt: Long, val permanent: Boolean)

    @Serializable
    private data class State(
        val version: Int = 1,
        val uploaded: Map<String, Entry> = emptyMap(),
        val failures: Map<String, Failure> = emptyMap(),
    )

    enum class FailureKind {
        /** Couldn't reach the Pi: not the item's fault. Retry soon; never counts as failed. */
        NETWORK,

        /** The Pi or the library had a problem with this item: back off. */
        ITEM,

        /** The Pi will never accept this file (e.g. an unsupported type). */
        PERMANENT,
    }

    private val uploaded = HashMap<String, Entry>()
    private val failures = HashMap<String, Failure>()
    private var dirty = false

    init {
        try {
            if (file.exists()) {
                val state = json.decodeFromString<State>(file.readText())
                uploaded.putAll(state.uploaded)
                failures.putAll(state.failures)
            }
        } catch (e: Exception) {
            // A damaged ledger only costs a re-check: the Pi recognises files it already has.
        }
    }

    /** True if this exact version (same size and modification time) is on the Pi. */
    @Synchronized
    fun isUploaded(key: String, size: Long, modified: Long): Boolean =
        uploaded[key]?.let { it.size == size && it.modified == modified } ?: false

    @Synchronized
    fun entry(key: String): Entry? = uploaded[key]

    @Synchronized
    fun markUploaded(key: String, sha: String, size: Long, modified: Long, original: Boolean = true) {
        uploaded[key] = Entry(sha, size, modified, original)
        failures.remove(key)
        dirty = true
    }

    @Synchronized
    fun isPermanentlyFailed(key: String) = failures[key]?.permanent == true

    @Synchronized
    fun canAttempt(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val failure = failures[key] ?: return true
        return !failure.permanent && failure.nextAttempt <= now
    }

    /** Item failures back off 2, 4, 8 … minutes (max 6 h) and stop after 8 tries until "Retry failed". */
    @Synchronized
    fun recordFailure(key: String, kind: FailureKind, now: Long = System.currentTimeMillis()) {
        val old = failures[key] ?: Failure(0, now, false)
        failures[key] = when (kind) {
            FailureKind.NETWORK -> old.copy(nextAttempt = now + 60_000)
            FailureKind.ITEM -> {
                val count = old.count + 1
                val delay = min(2.0.pow(count) * 60_000, 6 * 3600_000.0).toLong()
                Failure(count, now + delay, count >= 8)
            }
            FailureKind.PERMANENT -> Failure(old.count + 1, now, true)
        }
        dirty = true
    }

    @Synchronized
    fun failedCount(keys: Collection<String>) = keys.count { failures[it]?.permanent == true }

    @Synchronized
    fun clearBackoff() {
        for ((key, failure) in failures.entries.toList()) {
            if (!failure.permanent) failures[key] = failure.copy(nextAttempt = 0)
        }
        dirty = true
    }

    @Synchronized
    fun retryFailed() {
        failures.clear()
        dirty = true
    }

    @Synchronized
    fun reset() {
        uploaded.clear()
        failures.clear()
        dirty = true
    }

    /** The Pi found these files damaged: forget them so they're uploaded again. Returns how many. */
    @Synchronized
    fun forget(damaged: Set<String>): Int {
        val keys = uploaded.filterValues { it.sha in damaged }.keys
        keys.forEach { uploaded.remove(it) }
        if (keys.isNotEmpty()) dirty = true
        return keys.size
    }

    /** Keys whose files are on the Pi, with their SHA-256 (for "Free up space"). */
    @Synchronized
    fun snapshot(): Map<String, Entry> = HashMap(uploaded)

    /** Drops entries for items no longer on the device, so the ledger doesn't grow forever. */
    @Synchronized
    fun retainOnly(existing: Set<String>) {
        if (uploaded.keys.retainAll(existing) or failures.keys.retainAll(existing)) dirty = true
    }

    /** Writes atomically (temp file + fsync + rename) if anything changed. */
    fun save() {
        val text: String
        synchronized(this) {
            if (!dirty) return
            text = json.encodeToString(State(uploaded = HashMap(uploaded), failures = HashMap(failures)))
            dirty = false
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            synchronized(this) { dirty = true }
        }
    }
}
