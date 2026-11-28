package app.photopi.android

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.InputStream

/** A photo or video on this phone. `key` is stable for the item; size + modified detect edits. */
data class LocalMedia(
    val key: String,
    val uri: Uri,
    val isVideo: Boolean,
    val name: String,
    val size: Long,
    val modified: Long,
    val takenAtMillis: Long,
    val favorite: Boolean,
)

enum class MediaAccess { FULL, PARTIAL, NONE }

/** Reads the phone's photos and videos through MediaStore (no file paths). */
class MediaLibrary(private val context: Context) {
    private val resolver = context.contentResolver

    fun access(): MediaAccess {
        fun granted(permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val full = if (Build.VERSION.SDK_INT >= 33) {
            granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (full) return MediaAccess.FULL
        if (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) return MediaAccess.PARTIAL
        if (Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES)) return MediaAccess.PARTIAL
        return MediaAccess.NONE
    }

    /** Without this, Android strips GPS data from what we read, so the backup wouldn't be the original. */
    fun hasOriginalAccess(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Every photo (and video) newest first, optionally only those added since `sinceSeconds`. */
    fun forEach(includeVideos: Boolean, sinceSeconds: Long?, each: (LocalMedia) -> Unit) {
        if (access() == MediaAccess.NONE) return
        val types = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE)
            if (includeVideos) add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        }.joinToString(",")
        val selection = buildString {
            append("${MediaStore.Files.FileColumns.MEDIA_TYPE} IN ($types) AND ${MediaStore.MediaColumns.SIZE} > 0")
            if (sinceSeconds != null) append(" AND ${MediaStore.MediaColumns.DATE_ADDED} >= ?")
        }
        val args = sinceSeconds?.let { arrayOf(it.toString()) }
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.IS_FAVORITE,
            MediaStore.MediaColumns.VOLUME_NAME,
        )
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        resolver.query(collection, projection, selection, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val type = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val taken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val added = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val favorite = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE)
            val volume = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
            while (c.moveToNext()) {
                val rowId = c.getLong(id)
                val video = c.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val vol = c.getString(volume) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val base = if (video) MediaStore.Video.Media.getContentUri(vol) else MediaStore.Images.Media.getContentUri(vol)
                val takenAt = if (c.isNull(taken)) c.getLong(added) * 1000 else c.getLong(taken)
                each(
                    LocalMedia(
                        key = "$vol/$rowId",
                        uri = ContentUris.withAppendedId(base, rowId),
                        isVideo = video,
                        name = c.getString(name) ?: "$rowId",
                        size = c.getLong(size),
                        modified = c.getLong(modified),
                        takenAtMillis = takenAt,
                        favorite = c.getInt(favorite) == 1,
                    ),
                )
            }
        }
    }

    /** The original bytes (with location data when allowed). */
    fun open(item: LocalMedia): InputStream {
        val uri = if (hasOriginalAccess()) MediaStore.setRequireOriginal(item.uri) else item.uri
        return resolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(item.name)
    }

    /** The real size of the file right now (MediaStore's SIZE column can lag behind). */
    fun currentSize(item: LocalMedia): Long {
        val uri = if (hasOriginalAccess()) MediaStore.setRequireOriginal(item.uri) else item.uri
        return resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
    }
}
