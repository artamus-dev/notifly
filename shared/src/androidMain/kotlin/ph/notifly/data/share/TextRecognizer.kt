package ph.notifly.data.share

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import ph.notifly.domain.source.OcrLine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Engine boundary: a Tesseract implementation can replace [MlKitTextRecognizer] without touching callers. */
interface TextRecognizer {
    /** Coordinates are bitmap pixels; confidence is 0–1. */
    suspend fun recognize(bitmap: Bitmap): List<OcrLine>
}

class MlKitTextRecognizer : TextRecognizer {
    override suspend fun recognize(bitmap: Bitmap): List<OcrLine> {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val result = suspendCancellableCoroutine { continuation ->
                client.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { continuation.resume(it) }
                    .addOnFailureListener { continuation.resumeWithException(it) }
            }
            return result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                OcrLine(line.text, box.left, box.top, box.right, box.bottom, line.confidence)
            }
        } finally {
            client.close()
        }
    }
}
