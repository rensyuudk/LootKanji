package com.lootkanji

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionName: String,
    val downloadUrl: String?,
    val sha256: String?,
    val apkSizeBytes: Long,
    val releaseNotes: String,
    val releaseUrl: String
)

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    object UpToDate : UpdateCheckResult()
    object Failed : UpdateCheckResult()
}

object UpdateChecker {

    private const val RELEASE_API_URL =
        "https://api.github.com/repos/rensyuudk/LootKanji/releases/latest"
    private const val PREFS_NAME = "lootkanji_preferences"
    private const val KEY_LAST_CHECK_AT = "update_last_check_at"
    private const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    /**
     * Cek rilis terbaru di GitHub.
     * Mengembalikan null jika pengecekan dilewati karena throttle (hanya untuk cek otomatis).
     */
    suspend fun check(context: Context, force: Boolean = false): UpdateCheckResult? =
        withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (!force) {
                val lastCheck = prefs.getLong(KEY_LAST_CHECK_AT, 0L)
                if (now - lastCheck in 0 until CHECK_INTERVAL_MS) return@withContext null
            }

            val result = try {
                fetchLatestRelease()
            } catch (_: Exception) {
                UpdateCheckResult.Failed
            }

            if (result !is UpdateCheckResult.Failed) {
                prefs.edit().putLong(KEY_LAST_CHECK_AT, now).apply()
            }
            result
        }

    private fun fetchLatestRelease(): UpdateCheckResult {
        val connection = (URL(RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "LootKanji")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return UpdateCheckResult.Failed
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)

            val tagName = json.optString("tag_name")
            val versionName = tagName.trim().removePrefix("v").removePrefix("V")
            if (versionName.isBlank()) return UpdateCheckResult.Failed
            if (!isNewerVersion(versionName, BuildConfig.VERSION_NAME)) {
                return UpdateCheckResult.UpToDate
            }

            var downloadUrl: String? = null
            var sha256: String? = null
            var apkSize = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (!name.endsWith(".apk", ignoreCase = true)) continue
                    downloadUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                    sha256 = parseSha256(asset.optString("digest"))
                    apkSize = asset.optLong("size", 0L)
                    break
                }
            }

            return UpdateCheckResult.Available(
                UpdateInfo(
                    versionName = versionName,
                    downloadUrl = downloadUrl,
                    sha256 = sha256,
                    apkSizeBytes = apkSize,
                    releaseNotes = json.optString("body").trim(),
                    releaseUrl = json.optString("html_url")
                )
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun parseSha256(digest: String): String? {
        val value = digest.trim()
        if (value.isEmpty()) return null
        val hex = if (value.startsWith("sha256:", ignoreCase = true)) {
            value.substringAfter(':')
        } else {
            value
        }
        return hex.takeIf { it.length == 64 }?.lowercase()
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val remoteParts = parseVersion(remote)
        val currentParts = parseVersion(current)
        val size = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until size) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersion(value: String): List<Int> =
        value.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .split('.')
            .map { it.trim().toIntOrNull() ?: 0 }
}
