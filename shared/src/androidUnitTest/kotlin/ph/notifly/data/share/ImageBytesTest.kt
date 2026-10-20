package ph.notifly.data.share

import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ImageBytesTest {
    @Test fun acceptsExactlyTheByteLimit() {
        val bytes = ByteArray(64) { it.toByte() }
        assertContentEquals(bytes, readImageBytes(bytes.inputStream(), 64))
    }
    @Test fun stopsAnUnboundedProviderWithoutTrustingItsMetadata() {
        var read = 0
        val stream = object : InputStream() {
            override fun read(): Int { read++; return 1 }
        }
        assertFailsWith<SharedImageRejected> { readImageBytes(stream, 100) }
        assertEquals(101, read)
    }
}
