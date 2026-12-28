package com.lootkanji

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.Activity.RESULT_OK
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var permissionStatusView: TextView
    private lateinit var permissionIconView: ImageView
    private lateinit var openSettingsButton: Button
    private lateinit var checkUpdateButton: ImageButton
    private lateinit var startButton: View
    private lateinit var stopButton: Button
    private lateinit var overlayBanner: View
    private lateinit var statTotalScansView: TextView
    private lateinit var statRepeatView: TextView
    private lateinit var statTodayCountView: TextView
    private lateinit var statTodayWordsContainer: LinearLayout
    private lateinit var statTodayEmptyView: TextView
    private lateinit var statUniqueCountView: TextView
    private lateinit var statUniqueWordsContainer: LinearLayout
    private lateinit var statUniqueEmptyView: TextView

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var checkingUpdate = false
    private var updateAnimator: ObjectAnimator? = null
    private var pendingUpdate: UpdateInfo? = null
    private var pendingInstallFile: File? = null
    private var downloadReceiverRegistered = false

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id <= 0L) return
            if (id == ApkUpdater.pendingDownloadId(this@MainActivity)) {
                handleDownloadFinished(id)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        permissionStatusView = findViewById(R.id.permissionStatus)
        permissionIconView = findViewById(R.id.permissionIcon)
        openSettingsButton = findViewById(R.id.openSettingsButton)
        checkUpdateButton = findViewById(R.id.checkUpdateButton)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        overlayBanner = findViewById(R.id.overlayBanner)
        statTotalScansView = findViewById(R.id.statTotalScans)
        statRepeatView = findViewById(R.id.statRepeatCount)
        statTodayCountView = findViewById(R.id.statTodayCount)
        statTodayWordsContainer = findViewById(R.id.statTodayWordsContainer)
        statTodayEmptyView = findViewById(R.id.statTodayEmpty)
        statUniqueCountView = findViewById(R.id.statUniqueCount)
        statUniqueWordsContainer = findViewById(R.id.statUniqueWordsContainer)
        statUniqueEmptyView = findViewById(R.id.statUniqueEmpty)

        findViewById<TextView>(R.id.versionText).text =
            getString(R.string.version_footer, BuildConfig.VERSION_NAME)

        openSettingsButton.setOnClickListener { openOverlaySettings() }
        startButton.setOnClickListener { startOverlayService() }
        stopButton.setOnClickListener { stopOverlayService() }
        checkUpdateButton.setOnClickListener { checkForUpdates(manual = true) }

        val whatsNewShown = showWhatsNewIfNeeded()
        if (!whatsNewShown && savedInstanceState == null) {
            checkForUpdates(manual = false)
        }
    }

    private fun showWhatsNewIfNeeded(): Boolean {
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val lastSeenVersionCode = preferences.getInt(KEY_LAST_SEEN_VERSION_CODE, 0)
        if (lastSeenVersionCode >= BuildConfig.VERSION_CODE) return false

        preferences.edit()
            .putInt(KEY_LAST_SEEN_VERSION_CODE, BuildConfig.VERSION_CODE)
            .apply()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.whats_new_title, BuildConfig.VERSION_NAME))
            .setMessage(R.string.whats_new_message_v020)
            .setPositiveButton(R.string.whats_new_ok) { _, _ ->
                checkForUpdates(manual = false)
            }
            .setCancelable(false)
            .show()
        return true
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
        updateStatsUi()
        registerDownloadReceiver()
        resumePendingUpdate()
        checkPendingDownload()
    }

    override fun onPause() {
        unregisterDownloadReceiver()
        super.onPause()
    }

    override fun onDestroy() {
        updateAnimator?.cancel()
        updateAnimator = null
        uiScope.cancel()
        super.onDestroy()
    }

    private fun updatePermissionUi() {
        val granted = OverlayPermission.canDraw(this)
        permissionStatusView.text = getString(
            if (granted) R.string.overlay_permission_granted else R.string.overlay_permission_missing
        )
        permissionIconView.setImageResource(
            if (granted) R.drawable.ic_check_circle else R.drawable.ic_warning_circle
        )
        permissionStatusView.setTextColor(
            ContextCompat.getColor(
                this,
                if (granted) R.color.success_on_dark else R.color.accent_gold
            )
        )
        openSettingsButton.visibility = if (granted) View.GONE else View.VISIBLE

        val running = OverlayService.isRunning
        overlayBanner.visibility = if (running) View.VISIBLE else View.GONE
        stopButton.visibility = if (running) View.VISIBLE else View.GONE
        startButton.isEnabled = !running
        startButton.alpha = if (running) 0.55f else 1f
    }

    private fun updateStatsUi() {
        uiScope.launch {
            val stats = withContext(Dispatchers.IO) {
                WordRepository.loadStats(this@MainActivity)
            }
            if (isFinishing || isDestroyed) return@launch
            statTotalScansView.text = stats.totalScans.toString()
            statRepeatView.text = stats.repeats.toString()
            statTodayCountView.text = stats.todayWords.toString()
            statUniqueCountView.text = stats.uniqueWords.toString()
            bindWordChips(
                container = statTodayWordsContainer,
                emptyView = statTodayEmptyView,
                words = stats.todayWordTexts,
                totalCount = stats.todayWords,
                maxChips = 3,
                chipLayout = R.layout.item_stat_chip
            )
            bindWordChips(
                container = statUniqueWordsContainer,
                emptyView = statUniqueEmptyView,
                words = stats.latestWordTexts,
                totalCount = stats.uniqueWords,
                maxChips = 4,
                chipLayout = R.layout.item_stat_chip_dark
            )
        }
    }

    private fun bindWordChips(
        container: LinearLayout,
        emptyView: TextView,
        words: List<String>,
        totalCount: Int,
        maxChips: Int,
        chipLayout: Int
    ) {
        container.removeAllViews()
        if (words.isEmpty()) {
            container.visibility = View.GONE
            emptyView.visibility = View.VISIBLE
            return
        }
        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE
        val shown = words.take(maxChips)
        for (word in shown) {
            val chip = layoutInflater.inflate(chipLayout, container, false) as TextView
            chip.text = word
            container.addView(chip)
        }
        val remaining = totalCount - shown.size
        if (remaining > 0) {
            val moreChip = layoutInflater.inflate(chipLayout, container, false) as TextView
            moreChip.text = getString(R.string.stat_more_words, remaining)
            container.addView(moreChip)
        }
    }

    // region Update checker

    private fun checkForUpdates(manual: Boolean) {
        if (checkingUpdate) {
            if (manual) Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
            return
        }
        checkingUpdate = true
        if (manual) setUpdateChecking(true)
        uiScope.launch {
            val result = UpdateChecker.check(this@MainActivity, force = manual)
            checkingUpdate = false
            if (manual) setUpdateChecking(false)

            when (result) {
                null -> Unit
                is UpdateCheckResult.Available -> showUpdateDialog(result.info)
                UpdateCheckResult.UpToDate -> if (manual) {
                    Toast.makeText(this@MainActivity, R.string.update_up_to_date, Toast.LENGTH_SHORT).show()
                }
                UpdateCheckResult.Failed -> if (manual) {
                    Toast.makeText(this@MainActivity, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun setUpdateChecking(checking: Boolean) {
        checkUpdateButton.isEnabled = !checking
        checkUpdateButton.alpha = if (checking) 0.5f else 1f
        updateAnimator?.cancel()
        updateAnimator = null
        checkUpdateButton.rotation = 0f
        if (checking) {
            updateAnimator = ObjectAnimator.ofFloat(checkUpdateButton, View.ROTATION, 0f, 360f)
                .apply {
                    duration = 900L
                    repeatCount = ObjectAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        val notes = info.releaseNotes.ifBlank { getString(R.string.update_no_notes) }
        val sizeLine = if (info.apkSizeBytes > 0L) {
            "\n\n" + getString(R.string.update_size, formatSize(info.apkSizeBytes))
        } else {
            ""
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available_title, info.versionName))
            .setMessage(notes + sizeLine)
            .setPositiveButton(R.string.update_download) { _, _ -> startUpdate(info) }
            .setNegativeButton(R.string.update_later, null)
            .setCancelable(true)
            .show()
    }

    private fun startUpdate(info: UpdateInfo) {
        if (!ApkUpdater.canInstallPackages(this)) {
            pendingUpdate = info
            val settingsIntent = ApkUpdater.unknownSourcesSettingsIntent(this)
            if (settingsIntent != null) {
                Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
                startActivity(settingsIntent)
            } else {
                pendingUpdate = null
                openDownloadInBrowser(info)
            }
            return
        }
        enqueueUpdateDownload(info)
    }

    private fun enqueueUpdateDownload(info: UpdateInfo) {
        if (info.downloadUrl == null) {
            if (!openDownloadInBrowser(info)) {
                Toast.makeText(this, R.string.update_open_browser_failed, Toast.LENGTH_SHORT).show()
            }
            return
        }
        val id = ApkUpdater.enqueueDownload(this, info)
        if (id == null) {
            if (!openDownloadInBrowser(info)) {
                Toast.makeText(this, R.string.update_open_browser_failed, Toast.LENGTH_SHORT).show()
            }
            return
        }
        Toast.makeText(this, R.string.update_downloading, Toast.LENGTH_SHORT).show()
    }

    private fun openDownloadInBrowser(info: UpdateInfo): Boolean =
        ApkUpdater.openUrl(this, info.downloadUrl ?: info.releaseUrl)

    private fun resumePendingUpdate() {
        val update = pendingUpdate
        if (update != null && ApkUpdater.canInstallPackages(this)) {
            pendingUpdate = null
            enqueueUpdateDownload(update)
        }
        val apkFile = pendingInstallFile ?: return
        if (ApkUpdater.canInstallPackages(this)) {
            pendingInstallFile = null
            installApk(apkFile)
        }
    }

    private fun checkPendingDownload() {
        val id = ApkUpdater.pendingDownloadId(this)
        if (id <= 0L) return
        when (ApkUpdater.downloadStatus(this, id)) {
            DownloadManager.STATUS_SUCCESSFUL -> handleDownloadFinished(id)
            DownloadManager.STATUS_FAILED -> {
                ApkUpdater.clearPendingDownload(this)
                Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
            }
            else -> Unit
        }
    }

    private fun handleDownloadFinished(downloadId: Long) {
        when (val result = ApkUpdater.completeDownload(this, downloadId)) {
            is ApkUpdater.DownloadResult.Ready -> {
                if (!ApkUpdater.canInstallPackages(this)) {
                    pendingInstallFile = result.file
                    val settingsIntent = ApkUpdater.unknownSourcesSettingsIntent(this)
                    if (settingsIntent != null) {
                        Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
                        startActivity(settingsIntent)
                    } else {
                        pendingInstallFile = null
                        Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                installApk(result.file)
            }
            ApkUpdater.DownloadResult.Failed ->
                Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
            ApkUpdater.DownloadResult.ChecksumMismatch ->
                Toast.makeText(this, R.string.update_checksum_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun installApk(apkFile: File) {
        if (!ApkUpdater.installApk(this, apkFile)) {
            Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun registerDownloadReceiver() {
        if (downloadReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
        downloadReceiverRegistered = true
    }

    private fun unregisterDownloadReceiver() {
        if (!downloadReceiverRegistered) return
        try {
            unregisterReceiver(downloadReceiver)
        } catch (_: IllegalArgumentException) {
        }
        downloadReceiverRegistered = false
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(
            Locale.US,
            "%.1f MB",
            bytes / (1024.0 * 1024.0)
        )
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    // endregion

    private fun openOverlaySettings() {
        if (OverlayPermission.canDraw(this)) {
            Toast.makeText(this, R.string.overlay_settings_granted, Toast.LENGTH_SHORT).show()
            return
        }
        val packageUri = Uri.parse("package:$packageName")
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        }
        startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun startOverlayService() {
        if (!OverlayPermission.canDraw(this)) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            openOverlaySettings()
            return
        }
        if (OverlayService.isRunning) {
            Toast.makeText(this, R.string.overlay_already_running, Toast.LENGTH_SHORT).show()
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(
            manager.createScreenCaptureIntent(),
            MEDIA_PROJECTION_REQUEST_CODE
        )
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != MEDIA_PROJECTION_REQUEST_CODE) return

        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, R.string.media_projection_denied, Toast.LENGTH_SHORT).show()
            return
        }

        requestNotificationPermissionIfNeeded()
        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            putExtra(OverlayService.EXTRA_RESULT_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        Toast.makeText(this, R.string.overlay_running, Toast.LENGTH_SHORT).show()
        window.decorView.postDelayed({ updatePermissionUi() }, SERVICE_UI_SETTLE_MS)
    }

    private fun stopOverlayService() {
        stopService(Intent(this, OverlayService::class.java))
        window.decorView.postDelayed({ updatePermissionUi() }, SERVICE_UI_SETTLE_MS)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
        }
    }

    companion object {
        private const val MEDIA_PROJECTION_REQUEST_CODE = 200
        private const val NOTIFICATION_PERMISSION_REQUEST = 100
        private const val SERVICE_UI_SETTLE_MS = 400L
        private const val PREFS_NAME = "lootkanji_preferences"
        private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"
    }
}
