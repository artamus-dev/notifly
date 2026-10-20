package ph.notifly.data.share

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ph.notifly.domain.source.OcrLine

/** Engine boundary: callers see only text lines, so the engine behind it can change without touching them. */
interface TextRecognizer {
    /** Coordinates are bitmap pixels; confidence is 0–1. */
    suspend fun recognize(bitmap: Bitmap): List<OcrLine>
}

/** On-device Tesseract. A new engine per call because [TessBaseAPI] is not thread-safe. */
class TesseractTextRecognizer(private val models: OcrModels) : TextRecognizer {
    override suspend fun recognize(bitmap: Bitmap): List<OcrLine> = withContext(Dispatchers.Default) {
        val initial = readLines(bitmap, models.dataPath(), TessBaseAPI.PageSegMode.PSM_AUTO)
        val text = OcrRows.toText(initial)
        if (text.length > 4096 || !ph.notifly.data.parser.LoanParser().isLoan(text)) return@withContext initial
        // Loan statements need sparse segmentation and larger glyphs; best misreads their peso signs.
        val scale = minOf(3.0, kotlin.math.sqrt(18_000_000.0 / (bitmap.width.toLong() * bitmap.height)))
        // Up to ~72 MB; low-RAM devices keep the first pass rather than crash the import.
        val enlarged = try {
            if (scale > 1.0) Bitmap.createScaledBitmap(bitmap,
                (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
        } catch (_: OutOfMemoryError) {
            return@withContext initial
        }
        try {
            readLines(enlarged, models.bundledPath(), TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT).map { line ->
                if (enlarged === bitmap) line else line.copy(left = (line.left / scale).toInt(), top = (line.top / scale).toInt(),
                    right = (line.right / scale).toInt(), bottom = (line.bottom / scale).toInt())
            }
        } finally {
            if (enlarged !== bitmap) enlarged.recycle()
        }
    }

    private fun readLines(bitmap: Bitmap, dataPath: String, pageSegMode: Int): List<OcrLine> {
        val api = TessBaseAPI()
        try {
            check(api.init(dataPath, "eng")) { "OCR model unavailable" }
            api.setPageSegMode(pageSegMode)
            api.setImage(bitmap)
            api.getUTF8Text()
            val iterator = api.getResultIterator() ?: return emptyList()
            try {
                val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                val lines = ArrayList<OcrLine>()
                iterator.begin()
                do {
                    val text = iterator.getUTF8Text(level)?.trim()
                    if (!text.isNullOrBlank()) {
                        val box = iterator.getBoundingRect(level)
                        lines += OcrLine(text, box.left, box.top, box.right, box.bottom, (iterator.confidence(level) / 100f).coerceIn(0f, 1f))
                    }
                } while (iterator.next(level))
                return lines
            } finally {
                iterator.delete()
            }
        } finally {
            api.recycle()
        }
    }
}

/**
 * Tesseract language data. The fast model ships in the APK and is copied out because Tesseract reads
 * from a file path; the accurate one is downloaded only when the user asks. Nothing here is logged,
 * and the download request carries no data from the app.
 */
class OcrModels private constructor(private val context: Context, private val config: Config) : AccurateOcrModel {
    constructor(context: Context) : this(context, Config(
        File(context.noBackupFilesDir, "ocr"),
        { URL(BEST_URL).openConnection() as HttpURLConnection },
        BEST_SIZE,
        BEST_SHA256,
    ))

    internal constructor(
        context: Context,
        root: File,
        connectionFactory: () -> HttpURLConnection,
        expectedSize: Long,
        expectedSha256: String,
    ) : this(context, Config(root, connectionFactory, expectedSize, expectedSha256))

    private val root = config.root
    private val bestFile = File(root, "best/tessdata/eng.traineddata")
    private val operations = Mutex()

    fun hasBest() = bestFile.length() == config.expectedSize

    /** The directory that contains `tessdata/`: the accurate model when it is downloaded, else the bundled one. */
    fun dataPath(): String = if (hasBest()) File(root, "best").path else bundledPath()

    @Synchronized
    internal fun bundledPath(): String {
        val target = File(root, "fast/tessdata/eng.traineddata")
        context.assets.openFd(ASSET).use { fd ->
            // ponytail: size check, not hash; switch to hash if a same-size model update ever ships
            if (target.length() != fd.length) {
                target.parentFile!!.mkdirs()
                val temp = File(target.parentFile, "eng.traineddata.part")
                fd.createInputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        return File(root, "fast").path
    }

    override suspend fun download(onProgress: (Int) -> Unit): Boolean = operations.withLock {
        withContext(Dispatchers.IO) {
        bestFile.parentFile!!.mkdirs()
        val temp = File(bestFile.parentFile, "eng.traineddata.${UUID.randomUUID()}.part")
        try {
            val connection = config.connectionFactory()
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext false
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                var shown = -1
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > config.expectedSize) return@withContext false
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            val percent = (total * 100 / config.expectedSize).toInt()
                            if (percent != shown) { shown = percent; onProgress(percent) }
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                if (total != config.expectedSize || hash != config.expectedSha256) return@withContext false
                coroutineContext.ensureActive()
                Files.move(temp.toPath(), bestFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            } finally {
                connection.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            temp.delete()
        }
        }
    }

    override suspend fun delete() {
        operations.withLock {
            withContext(Dispatchers.IO) { File(root, "best").deleteRecursively() }
        }
    }

    private data class Config(
        val root: File,
        val connectionFactory: () -> HttpURLConnection,
        val expectedSize: Long,
        val expectedSha256: String,
    )

    private companion object {
        const val ASSET = "tessdata/eng.traineddata"
        const val BEST_URL = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/9ddc24e750eec0994223a9edc3fcb434a2244f3b/eng.traineddata"
        const val BEST_SIZE = 15_400_601L
        const val BEST_SHA256 = "8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba"
    }
}
