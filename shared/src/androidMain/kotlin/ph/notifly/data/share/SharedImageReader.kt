package ph.notifly.data.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ph.notifly.domain.source.SharedImageMeta

/** The user-facing reason a shared image was refused; nothing about the image is attached. */
class SharedImageRejected(message: String) : Exception(message)

class ReadImage(val bitmap: Bitmap, val meta: SharedImageMeta)

/**
 * Reads a shared image into memory only. The URI is treated as hostile and is never kept: the
 * read grant ends with the receiving activity, and nothing here writes the image anywhere.
 */
class SharedImageReader(private val context: Context) {
    suspend fun read(uri: Uri): ReadImage = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") throw SharedImageRejected("Only images shared from another app can be imported.")
        val authority = uri.authority ?: throw SharedImageRejected("Couldn't open that image.")
        val provider = runCatching { context.packageManager.resolveContentProvider(authority, 0) }.getOrNull()
        // QUERY_ALL_PACKAGES makes every real provider resolvable; null means a forged authority such
        // as "0@<ours>", which ContentResolver still routes to our own provider.
        if (provider == null || provider.packageName == context.packageName) throw SharedImageRejected("Couldn't open that image.")
        // The sender's claimed type is ignored; the provider's own answer decides.
        if (context.contentResolver.getType(uri)?.startsWith("image/") != true) {
            throw SharedImageRejected("That file isn't an image.")
        }
        var name: String? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use
                name = c.getString(0)
                if (!c.isNull(1) && c.getLong(1) > MAX_BYTES) throw SharedImageRejected("That image is too large to import.")
            }
        }.onFailure { if (it is SharedImageRejected) throw it }
        val encoded = context.contentResolver.openInputStream(uri)?.use { readImageBytes(it) }
            ?: throw SharedImageRejected("Couldn't open that image.")
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw SharedImageRejected("That file isn't an image.")
            if (bounds.outWidth > MAX_SIDE || bounds.outHeight > MAX_SIDE) throw SharedImageRejected("That image is too large to import.")
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= TARGET_SIDE) sample *= 2
            while (bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > MAX_PIXELS) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: throw SharedImageRejected("Couldn't read that image.")
            if (bitmap.width.toLong() * bitmap.height > MAX_PIXELS) {
                bitmap.recycle()
                throw SharedImageRejected("That image is too large to import.")
            }
            ReadImage(bitmap, SharedImageMeta(displayName = name, providerPackage = provider.packageName.takeIf { it != "android" },
                imageTimeMillis = dateTaken(uri, authority)))
        } finally { encoded.fill(0) }
    }

    private fun dateTaken(uri: Uri, authority: String): Long? {
        if (authority != MediaStore.AUTHORITY) return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0).takeIf { it > 0 } else null
            }
        }.getOrNull()
    }

    private companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        const val MAX_SIDE = 16_000
        const val TARGET_SIDE = 2000
        const val MAX_PIXELS = 12_000_000L
    }
}
