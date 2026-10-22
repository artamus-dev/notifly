package ph.notifly.data.share

import java.io.InputStream

/** Provider metadata is advisory; enforce the cap on bytes actually read. Images stay in memory. */
internal fun readImageBytes(input: InputStream, maximum: Int = 20 * 1024 * 1024): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer, 0, minOf(buffer.size, maximum - output.size() + 1))
        if (count < 0) return output.toByteArray()
        if (output.size().toLong() + count > maximum) throw SharedImageRejected("That image is too large to import.")
        output.write(buffer, 0, count)
    }
}
