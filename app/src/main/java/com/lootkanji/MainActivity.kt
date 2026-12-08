package com.lootkanji

import android.Manifest
import android.app.Activity
import android.app.Activity.RESULT_OK
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var permissionStatusView: TextView
    private lateinit var openSettingsButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        permissionStatusView = findViewById(R.id.permissionStatus)
        openSettingsButton = findViewById(R.id.openSettingsButton)
        val startButton = findViewById<Button>(R.id.startButton)
        val stopButton = findViewById<Button>(R.id.stopButton)

        openSettingsButton.setOnClickListener { openOverlaySettings() }
        startButton.setOnClickListener { startOverlayService() }
        stopButton.setOnClickListener { stopOverlayService() }

        showWhatsNewIfNeeded()
    }

    private fun showWhatsNewIfNeeded() {
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val lastSeenVersionCode = preferences.getInt(KEY_LAST_SEEN_VERSION_CODE, 0)
        if (lastSeenVersionCode >= BuildConfig.VERSION_CODE) return

        preferences.edit()
            .putInt(KEY_LAST_SEEN_VERSION_CODE, BuildConfig.VERSION_CODE)
            .apply()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.whats_new_title, BuildConfig.VERSION_NAME))
            .setMessage(R.string.whats_new_message_v017)
            .setPositiveButton(R.string.whats_new_ok, null)
            .setCancelable(false)
            .show()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
    }

    private fun updatePermissionUi() {
        val granted = OverlayPermission.canDraw(this)
        permissionStatusView.text = getString(
            if (granted) R.string.overlay_permission_granted else R.string.overlay_permission_missing
        )
        openSettingsButton.isEnabled = !granted
    }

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
    }

    private fun stopOverlayService() {
        stopService(Intent(this, OverlayService::class.java))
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
        private const val PREFS_NAME = "lootkanji_preferences"
        private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"
    }
}
