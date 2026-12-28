package com.lootkanji

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class LearningStats(
    val totalScans: Int,
    val uniqueWords: Int,
    val repeats: Int,
    val todayWords: Int,
    val todayWordTexts: List<String>,
    val latestWordTexts: List<String>
)

object WordRepository {

    private const val PREFS_NAME = "lootkanji_statistics"
    private const val KEY_TOTAL_SCANS = "total_scans"
    private const val KEY_WORDS = "words"
    private const val MAX_RECENT_WORDS = 6
    private val lock = Any()

    private data class WordEntry(
        val key: String,
        var text: String,
        var furigana: String?,
        var meaning: String,
        var count: Int,
        val firstSeen: Long,
        var lastSeen: Long
    )

    fun recordScan(context: Context) {
        synchronized(lock) {
            val prefs = prefs(context)
            val total = prefs.getInt(KEY_TOTAL_SCANS, 0) + 1
            prefs.edit().putInt(KEY_TOTAL_SCANS, total).apply()
        }
    }

    fun recordWords(context: Context, meanings: List<WordMeaning>) {
        if (meanings.isEmpty()) return
        synchronized(lock) {
            val prefs = prefs(context)
            val words = loadWords(prefs)
            val now = System.currentTimeMillis()
            for (wordMeaning in meanings) {
                val token = wordMeaning.token
                val key = token.translationKey
                val existing = words[key]
                if (existing != null) {
                    existing.count += 1
                    existing.lastSeen = now
                    if (wordMeaning.meaning.isNotBlank()) {
                        existing.meaning = wordMeaning.meaning
                    }
                    if (token.furigana != null) {
                        existing.furigana = token.furigana
                    }
                    existing.text = token.text
                } else {
                    words[key] = WordEntry(
                        key = key,
                        text = token.text,
                        furigana = token.furigana,
                        meaning = wordMeaning.meaning,
                        count = 1,
                        firstSeen = now,
                        lastSeen = now
                    )
                }
            }
            saveWords(prefs, words)
        }
    }

    fun loadStats(context: Context): LearningStats = synchronized(lock) {
        val prefs = prefs(context)
        val totalScans = prefs.getInt(KEY_TOTAL_SCANS, 0)
        val entries = loadWords(prefs).values.toList()
        val startOfToday = startOfTodayMillis()
        val todayEntries = entries
            .filter { it.firstSeen >= startOfToday }
            .sortedByDescending { it.firstSeen }
        val latestEntries = entries.sortedByDescending { it.lastSeen }
        LearningStats(
            totalScans = totalScans,
            uniqueWords = entries.size,
            repeats = entries.sumOf { (it.count - 1).coerceAtLeast(0) },
            todayWords = todayEntries.size,
            todayWordTexts = todayEntries.take(MAX_RECENT_WORDS).map { it.text },
            latestWordTexts = latestEntries.take(MAX_RECENT_WORDS).map { it.text }
        )
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun startOfTodayMillis(): Long {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun loadWords(prefs: SharedPreferences): LinkedHashMap<String, WordEntry> {
        val map = LinkedHashMap<String, WordEntry>()
        val raw = prefs.getString(KEY_WORDS, null) ?: return map
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val key = obj.optString("key")
                if (key.isBlank()) continue
                map[key] = WordEntry(
                    key = key,
                    text = obj.optString("text"),
                    furigana = obj.optString("furigana")
                        .takeIf { it.isNotBlank() && it != "null" },
                    meaning = obj.optString("meaning"),
                    count = obj.optInt("count", 1).coerceAtLeast(1),
                    firstSeen = obj.optLong("firstSeen", 0L),
                    lastSeen = obj.optLong("lastSeen", 0L)
                )
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun saveWords(prefs: SharedPreferences, words: Map<String, WordEntry>) {
        val array = JSONArray()
        for (entry in words.values) {
            val obj = JSONObject()
            obj.put("key", entry.key)
            obj.put("text", entry.text)
            obj.put("furigana", entry.furigana ?: "")
            obj.put("meaning", entry.meaning)
            obj.put("count", entry.count)
            obj.put("firstSeen", entry.firstSeen)
            obj.put("lastSeen", entry.lastSeen)
            array.put(obj)
        }
        prefs.edit().putString(KEY_WORDS, array.toString()).apply()
    }
}
