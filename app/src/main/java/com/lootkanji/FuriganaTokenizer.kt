package com.lootkanji

import com.atilika.kuromoji.ipadic.Token
import com.atilika.kuromoji.ipadic.Tokenizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FuriganaTokenizer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tokenizer: Deferred<Tokenizer> = scope.async { Tokenizer() }
    private val mutex = Mutex()

    suspend fun analyze(text: String): List<FuriganaToken> = withContext(Dispatchers.Default) {
        mutex.withLock {
            val tokenizer = tokenizer.await()
            tokenizer.tokenize(text).mapNotNull { token ->
                if (token.surface.isEmpty()) {
                    null
                } else {
                    FuriganaToken(
                        text = token.surface,
                        furigana = furiganaFor(token),
                        baseForm = token.baseForm
                            ?.takeUnless { it.isBlank() || it == "*" }
                            ?: token.surface,
                        partOfSpeech = token.partOfSpeechLevel1 ?: ""
                    )
                }
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    private fun furiganaFor(token: Token): String? {
        if (!hasKanji(token.surface)) return null
        val reading = token.reading?.takeIf { it.isNotEmpty() } ?: return null
        val hiragana = katakanaToHiragana(reading)
        return hiragana.takeIf { it != token.surface && isKanaText(it) }
    }

    private fun hasKanji(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' || it == '々' }

    private fun isKanaText(text: String): Boolean =
        text.all { it == 'ー' || it == '・' || it in '\u3041'..'\u309F' }

    private fun katakanaToHiragana(text: String): String {
        val builder = StringBuilder(text.length)
        for (char in text) {
            builder.append(
                when {
                    char in '\u30A1'..'\u30F6' -> (char.code - 0x60).toChar()
                    else -> char
                }
            )
        }
        return builder.toString()
    }

    data class FuriganaToken(
        val text: String,
        val furigana: String?,
        val baseForm: String,
        val partOfSpeech: String
    ) {
        val isContentWord: Boolean
            get() = partOfSpeech in CONTENT_PART_OF_SPEECH

        val translationKey: String
            get() = baseForm.takeUnless { it.isBlank() || it == "*" } ?: text

        private companion object {
            val CONTENT_PART_OF_SPEECH = setOf(
                "名詞",
                "動詞",
                "形容詞",
                "副詞",
                "接続詞",
                "連体詞",
                "感動詞"
            )
        }
    }
}
