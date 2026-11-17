package ph.notifly.data.share

import android.graphics.Bitmap
import java.util.UUID

/**
 * The one shared loan image under review, held in memory only and never written to storage.
 * A new share replaces it; process death drops it. Released bitmaps are left to the garbage
 * collector rather than recycled, because a closing screen may still draw them.
 */
object ReviewImageStore {
    private var handle: String? = null
    private var bitmap: Bitmap? = null

    @Synchronized
    fun put(image: Bitmap): String {
        val next = UUID.randomUUID().toString()
        handle = next
        bitmap = image
        return next
    }

    @Synchronized
    fun get(handle: String): Bitmap? = bitmap?.takeIf { handle == this.handle && !it.isRecycled }

    @Synchronized
    fun release(handle: String) {
        if (handle != this.handle) return
        this.handle = null
        bitmap = null
    }
}
