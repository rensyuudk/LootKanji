package com.lootkanji

import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class TranslationTarget(
    val code: String,
    val mlKitLanguage: String,
    val titleRes: Int
) {
    INDONESIAN("ID", TranslateLanguage.INDONESIAN, R.string.translation_title_indonesian),
    ENGLISH("EN", TranslateLanguage.ENGLISH, R.string.translation_title_english);

    fun next(): TranslationTarget =
        if (this == INDONESIAN) ENGLISH else INDONESIAN
}

class JapaneseTranslator {

    private val locks = mutableMapOf<TranslationTarget, Mutex>()
    private val translators = mutableMapOf<TranslationTarget, Translator>()
    private val preparedTargets = mutableSetOf<TranslationTarget>()
    private val caches = mutableMapOf<TranslationTarget, MutableMap<String, String>>()

    suspend fun prepare(target: TranslationTarget) {
        lockFor(target).withLock {
            prepareLocked(target)
        }
    }

    suspend fun translate(text: String, target: TranslationTarget): String {
        val normalized = text.trim()
        if (normalized.isEmpty()) return ""
        return lockFor(target).withLock {
            val cache = caches.getOrPut(target) { mutableMapOf() }
            cache[normalized]?.let { return@withLock it }
            prepareLocked(target)
            val translated = translatorFor(target).translate(normalized).awaitResult().trim()
            cache[normalized] = translated
            translated
        }
    }

    fun close() {
        translators.values.forEach { translator ->
            try {
                translator.close()
            } catch (_: Exception) {
            }
        }
        translators.clear()
        preparedTargets.clear()
        caches.clear()
        locks.clear()
    }

    private suspend fun prepareLocked(target: TranslationTarget) {
        if (target in preparedTargets) return
        translatorFor(target).downloadModelIfNeeded().awaitResult()
        preparedTargets += target
    }

    private fun translatorFor(target: TranslationTarget): Translator =
        translators.getOrPut(target) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.JAPANESE)
                    .setTargetLanguage(target.mlKitLanguage)
                    .build()
            )
        }

    private fun lockFor(target: TranslationTarget): Mutex =
        synchronized(locks) {
            locks.getOrPut(target) { Mutex() }
        }
}

private suspend fun <T> Task<T>.awaitResult(): T =
    suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { result ->
            if (continuation.isActive) {
                continuation.resume(result)
            }
        }
        addOnFailureListener { error ->
            if (continuation.isActive) {
                continuation.resumeWithException(error)
            }
        }
        addOnCanceledListener {
            if (continuation.isActive) {
                continuation.cancel()
            }
        }
    }
