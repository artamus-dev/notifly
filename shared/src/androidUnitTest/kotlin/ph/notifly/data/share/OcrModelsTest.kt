package ph.notifly.data.share

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OcrModelsTest {
    private fun connection(input: InputStream) = object : HttpURLConnection(URL("https://example.test/model")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = HTTP_OK
        override fun getInputStream(): InputStream = input
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun models(root: File, input: () -> InputStream, size: Long, hash: String): OcrModels =
        OcrModels(ApplicationProvider.getApplicationContext<Context>(), root,
            { connection(input()) }, size, hash)

    private class BlockingEofInputStream(
        private val entered: CountDownLatch,
        private val release: CountDownLatch,
    ) : InputStream() {
        override fun read(): Int = -1
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "test did not release the OCR read" }
            return -1
        }
    }

    @Test fun cancellationDuringReadDoesNotInstallVerifiedFileAndRemovesUniqueTemp() = runBlocking {
        val root = File.createTempFile("notifly-ocr", "test").also { it.delete(); it.mkdirs() }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val model = models(root, { BlockingEofInputStream(entered, release) }, 0L, digest(byteArrayOf()))
        try {
            val download = async(Dispatchers.IO) { model.download {} }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            val temporary = File(root, "best/tessdata").listFiles().orEmpty().single()
            assertTrue(temporary.name.matches(Regex("eng\\.traineddata\\.[0-9a-f-]{36}\\.part")))
            download.cancel()
            release.countDown()
            download.cancelAndJoin()
            assertFalse(File(root, "best/tessdata/eng.traineddata").exists())
            assertFalse(temporary.exists())
        } finally {
            release.countDown()
            root.deleteRecursively()
        }
    }

    @Test fun deleteWaitsForDownloadAndSequentialDownloadsUseDifferentTempFiles() = runBlocking {
        val root = File.createTempFile("notifly-ocr", "test").also { it.delete(); it.mkdirs() }
        val firstEntered = CountDownLatch(1)
        val firstRelease = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val secondRelease = CountDownLatch(1)
        var request = 0
        val model = models(root, {
            request++
            if (request == 1) BlockingEofInputStream(firstEntered, firstRelease)
            else BlockingEofInputStream(secondEntered, secondRelease)
        }, 0L, digest(byteArrayOf()))
        try {
            val download = async(Dispatchers.IO) { model.download {} }
            assertTrue(withContext(Dispatchers.IO) { firstEntered.await(5, TimeUnit.SECONDS) })
            val directory = File(root, "best/tessdata")
            val firstTemp = directory.listFiles().orEmpty().single()
            val deleteStarted = CompletableDeferred<Unit>()
            val deleteFinished = CompletableDeferred<Unit>()
            val delete = launch(Dispatchers.IO) {
                deleteStarted.complete(Unit)
                model.delete()
                deleteFinished.complete(Unit)
            }
            deleteStarted.await()
            assertFalse(deleteFinished.isCompleted)
            firstRelease.countDown()
            assertTrue(download.await())
            delete.join()
            assertTrue(deleteFinished.isCompleted)
            assertFalse(File(root, "best").exists())

            val secondDownload = async(Dispatchers.IO) { model.download {} }
            assertTrue(withContext(Dispatchers.IO) { secondEntered.await(5, TimeUnit.SECONDS) })
            val secondTemp = directory.listFiles().orEmpty().single()
            assertNotEquals(firstTemp.name, secondTemp.name)
            secondRelease.countDown()
            assertTrue(secondDownload.await())
            assertTrue(File(root, "best/tessdata/eng.traineddata").exists())
        } finally {
            firstRelease.countDown()
            secondRelease.countDown()
            root.deleteRecursively()
        }
    }

    @Test fun verificationFailureRemovesTemporaryFileAndDoesNotInstallModel() = runBlocking {
        val root = File.createTempFile("notifly-ocr", "test").also { it.delete(); it.mkdirs() }
        val model = models(root, { ByteArrayInputStream(byteArrayOf(1)) }, 1L, "0".repeat(64))
        try {
            assertFalse(model.download {})
            assertTrue(File(root, "best/tessdata").listFiles().orEmpty().isEmpty())
            assertFalse(File(root, "best/tessdata/eng.traineddata").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}