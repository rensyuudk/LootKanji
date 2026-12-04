package com.lootkanji

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OcrProcessor {

    private val textRecognizer: TextRecognizer = TextRecognition.getClient(
        JapaneseTextRecognizerOptions.Builder().build()
    )

    suspend fun recognize(bitmap: Bitmap): String =
        suspendCancellableCoroutine { continuation ->
            val task = try {
                textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
            } catch (error: Exception) {
                bitmap.recycle()
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
                return@suspendCancellableCoroutine
            }

            task.addOnSuccessListener { result ->
                if (continuation.isActive) {
                    continuation.resume(result.text)
                }
            }.addOnFailureListener { error ->
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
            }.addOnCompleteListener {
                bitmap.recycle()
            }
        }

    fun close() {
        textRecognizer.close()
    }
}
