package com.neonboox.ink.ink

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device handwriting recognition powered by Google ML Kit Digital Ink Recognition.
 * Supports downloading language models for offline use and recognizing selected or full-page strokes.
 */
class DigitalInkEngine(languageTag: String = "en-US") {
    private val modelIdentifier: DigitalInkRecognitionModelIdentifier =
        DigitalInkRecognitionModelIdentifier.fromLanguageTag(languageTag)
            ?: DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US")!!

    private val model: DigitalInkRecognitionModel =
        DigitalInkRecognitionModel.builder(modelIdentifier).build()

    private val recognizer: DigitalInkRecognizer =
        DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())

    private val modelManager: RemoteModelManager = RemoteModelManager.getInstance()

    suspend fun isModelDownloaded(): Boolean = suspendCancellableCoroutine { cont ->
        modelManager.isModelDownloaded(model)
            .addOnSuccessListener { downloaded -> cont.resume(downloaded) }
            .addOnFailureListener { cont.resume(false) }
    }

    suspend fun ensureModelDownloaded(): Result<Unit> = runCatching {
        if (isModelDownloaded()) return@runCatching
        suspendCancellableCoroutine { cont ->
            modelManager.download(model, DownloadConditions.Builder().build())
                .addOnSuccessListener { cont.resume(Unit) }
                .addOnFailureListener { e -> cont.resumeWithException(e) }
        }
    }

    suspend fun recognize(
        strokes: List<VectorStroke>,
        preContext: String = ""
    ): Result<List<String>> = runCatching {
        if (strokes.none { it.points.isNotEmpty() }) return@runCatching emptyList()
        if (!isModelDownloaded()) {
            ensureModelDownloaded().getOrThrow()
        }

        val (ink, context) = withContext(Dispatchers.Default) {
            val inkBuilder = Ink.builder()
            val ordered = strokes.filter { it.points.isNotEmpty() }.sortedBy { it.createdAt }
            val minX = ordered.minOf { stroke -> stroke.points.minOf { it.x } }
            val minY = ordered.minOf { stroke -> stroke.points.minOf { it.y } }
            val maxX = ordered.maxOf { stroke -> stroke.points.maxOf { it.x } }
            val maxY = ordered.maxOf { stroke -> stroke.points.maxOf { it.y } }
            // Use the same coordinate system for the ink and its writing area.
            val padding = 12f
            for (stroke in ordered) {
                val builder = Ink.Stroke.builder()
                for (point in stroke.points) {
                    builder.addPoint(Ink.Point.create(point.x - minX + padding, point.y - minY + padding, point.timestamp))
                }
                inkBuilder.addStroke(builder.build())
            }
            val area = WritingArea(maxX - minX + padding * 2, maxY - minY + padding * 2)
            inkBuilder.build() to RecognitionContext.builder()
                .setPreContext(preContext.takeLast(20))
                .setWritingArea(area)
                .build()
        }

        suspendCancellableCoroutine { cont ->
            recognizer.recognize(ink, context)
                .addOnSuccessListener { result ->
                    cont.resume(result.candidates.map { it.text }.filter { it.isNotBlank() })
                }
                .addOnFailureListener { e -> cont.resumeWithException(e) }
        }
    }

    fun close() {
        runCatching { recognizer.close() }
    }
}
