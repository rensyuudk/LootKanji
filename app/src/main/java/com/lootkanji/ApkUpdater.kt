package com.lootkanji

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

object ApkUpdater {

    const val APK_MIME = "application/vnd.android.package-archive"

    private const val PREFS_NAME = "lootkanji_update"
    private const val KEY_DOWNLOAD_ID = "pending_download_id"
    private const val KEY_DOWNLOAD_PATH = "pending_download_path"
    private const val KEY_DOWNLOAD_SHA256 = "pending_download_sha256"

    sealed class DownloadResult {
        data class Ready(val file: File) : DownloadResult()
        object Failed : DownloadResult()
        object ChecksumMismatch : DownloadResult()
    }

    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun unknownSourcesSettingsIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            null
        }

    fun enqueueDownload(context: Context, update: UpdateInfo): Long? {
        val downloadUrl = update.downloadUrl ?: return null
        val fileName = "LootKanji-v${update.versionName}.apk"
        val destination = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            fileName
        )
        try {
            destination.parentFile?.mkdirs()
            if (destination.exists()) destination.delete()
            val request = DownloadManager.Request(Uri.parse(downloadUrl))
                .setTitle("LootKanji v${update.versionName}")
                .setDescription("Mengunduh update")
                .setMimeType(APK_MIME)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    fileName
                )

            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = manager.enqueue(request)
            if (id <= 0) return null

            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_DOWNLOAD_ID, id)
                .putString(KEY_DOWNLOAD_PATH, destination.absolutePath)
                .putString(KEY_DOWNLOAD_SHA256, update.sha256)
                .apply()
            return id
        } catch (_: Exception) {
            // DownloadManager dinonaktifkan atau tujuan file tidak bisa dibuat.
            return null
        }
    }

    fun pendingDownloadId(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_DOWNLOAD_ID, -1L)

    /** Status unduhan menurut DownloadManager, atau null jika ID tidak dikenal. */
    fun downloadStatus(context: Context, downloadId: Long): Int? {
        if (downloadId <= 0) return null
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = try {
            manager.query(DownloadManager.Query().setFilterById(downloadId))
        } catch (_: Exception) {
            return null
        }
        cursor.use {
            if (!it.moveToFirst()) return null
            val column = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            return if (column >= 0) it.getInt(column) else null
        }
    }

    /**
     * Selesaikan unduhan: cek status, verifikasi SHA-256 jika tersedia, lalu kembalikan file APK.
     * State unduhan yang tertunda selalu dibersihkan.
     */
    fun completeDownload(context: Context, downloadId: Long): DownloadResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pendingId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        if (pendingId != downloadId) {
            val status = downloadStatus(context, downloadId)
            if (status != DownloadManager.STATUS_SUCCESSFUL) return DownloadResult.Failed
        }
        val path = prefs.getString(KEY_DOWNLOAD_PATH, null)
        val expectedSha = prefs.getString(KEY_DOWNLOAD_SHA256, null)
        prefs.edit()
            .remove(KEY_DOWNLOAD_ID)
            .remove(KEY_DOWNLOAD_PATH)
            .remove(KEY_DOWNLOAD_SHA256)
            .apply()

        val status = downloadStatus(context, downloadId)
        if (status != DownloadManager.STATUS_SUCCESSFUL) return DownloadResult.Failed
        val file = path?.let { File(it) } ?: return DownloadResult.Failed
        if (!file.exists() || file.length() == 0L) return DownloadResult.Failed

        if (!expectedSha.isNullOrBlank()) {
            val actual = sha256(file)
            if (actual == null || !actual.equals(expectedSha, ignoreCase = true)) {
                file.delete()
                return DownloadResult.ChecksumMismatch
            }
        }
        return DownloadResult.Ready(file)
    }

    fun clearPendingDownload(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_DOWNLOAD_ID)
            .remove(KEY_DOWNLOAD_PATH)
            .remove(KEY_DOWNLOAD_SHA256)
            .apply()
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun openUrl(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun sha256(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }
}
